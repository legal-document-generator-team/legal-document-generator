package com.cceased.legaldocuments.auth;

import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Functional guards using process-local H2. Real MySQL lock ordering/concurrency is a separate check. */
class JdbcAccountLocksTest {
    @Test
    void helpersRejectAutoCommitRatherThanPretendToRetainLocks() throws Exception {
        try (var fixture = new SessionFixture(); var c = fixture.open()) {
            assertTrue(c.getAutoCommit());
            assertThrows(IllegalStateException.class, () -> JdbcAccountLocks.lock(c, List.of(fixture.user)));
            assertThrows(IllegalStateException.class, () -> JdbcAccountLocks.lockSessionParticipants(c, "invalid", fixture.user));
            assertTrue(c.getAutoCommit());
        }
    }

    @Test
    void unknownAccountsAndMissingOrMalformedSessionsAreRejected() throws Exception {
        try (var fixture = new SessionFixture(); var c = fixture.open()) {
            String token = fixture.login();
            c.setAutoCommit(false);
            assertThrows(JdbcSessionService.Rejected.class, () -> JdbcAccountLocks.lock(c, List.of(UUID.randomUUID())));
            c.rollback();
            assertThrows(JdbcSessionService.Rejected.class, () -> JdbcAccountLocks.lockSessionParticipants(c, null, fixture.user));
            assertThrows(JdbcSessionService.Rejected.class, () -> JdbcAccountLocks.lockSessionParticipants(c, "invalid", fixture.user));
            assertThrows(JdbcSessionService.Rejected.class, () -> JdbcAccountLocks.lockSessionParticipants(c, "x".repeat(43), fixture.user));
            c.rollback();
            assertThrows(JdbcSessionService.Rejected.class, () -> JdbcAccountLocks.lockSessionParticipants(c, token, UUID.randomUUID()));
            c.rollback();
        }
    }

    @Test
    void resolvingAndLockingARevokedSessionOwnerDoesNotAuthenticateTheSession() throws Exception {
        try (var fixture = new SessionFixture(); var c = fixture.open()) {
            String token = fixture.login();
            c.setAutoCommit(false);
            // The actor may also be the other participant; duplicate IDs must be harmless.
            JdbcAccountLocks.lock(c, List.of(fixture.user, fixture.user));
            assertEquals(fixture.user, JdbcAccountLocks.lockSessionParticipants(c, token, fixture.user));
            assertEquals(fixture.user, fixture.service.authenticate(c, token).userId());
            c.commit();
            fixture.service.logout(token);
            assertEquals(fixture.user, JdbcAccountLocks.lockSessionParticipants(c, token, fixture.user));
            assertThrows(JdbcSessionService.Rejected.class, () -> fixture.service.authenticate(c, token));
            c.rollback();
        }
    }

    @Test
    void lockingDisabledAccountCannotRestoreAuthenticationOrChangeItsStatus() throws Exception {
        try (var fixture = new SessionFixture(); var c = fixture.open()) {
            String token = fixture.login();
            fixture.service.setAccountEnabled(fixture.user, false);
            c.setAutoCommit(false);
            assertEquals(fixture.user, JdbcAccountLocks.lockSessionParticipants(c, token, fixture.user));
            assertThrows(JdbcSessionService.Rejected.class, () -> fixture.service.authenticate(c, token));
            try (var s = c.prepareStatement("SELECT status FROM USER_ACCOUNT WHERE id=?")) {
                s.setString(1, fixture.user.toString());
                try (var row = s.executeQuery()) { assertTrue(row.next()); assertEquals("DISABLED", row.getString(1)); }
            }
            c.rollback();
        }
    }
}

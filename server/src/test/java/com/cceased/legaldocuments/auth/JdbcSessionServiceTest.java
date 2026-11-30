package com.cceased.legaldocuments.auth;

import org.junit.jupiter.api.Test;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class JdbcSessionServiceTest {
    @Test void passwordHashesAreSaltedAdaptiveAndRejectMalformedOrWrongValues() {
        char[] password = SessionFixture.PASSWORD.toCharArray();
        String a = PasswordHash.create(password), b = PasswordHash.create(password);
        assertNotEquals(a, b);
        assertTrue(PasswordHash.verify(password, a));
        assertFalse(PasswordHash.verify("wrong".toCharArray(), a));
        for (String bad : new String[]{"", "plaintext", "pbkdf2-sha256$1$x$x", "pbkdf2-sha256$999999999$x$x"}) {
            assertFalse(PasswordHash.verify(password, bad));
        }
        assertFalse(PasswordHash.verify(null, a));
    }

    @Test void loginStoresOnlyTokenDigestAndNeverExpiresAutomatically() throws Exception {
        try (var f = new SessionFixture()) {
            var login = f.service.login("synthetic-user", SessionFixture.PASSWORD.toCharArray());
            assertEquals("Bearer", login.tokenType()); assertNull(login.expiresAt());
            assertEquals(43, login.accessToken().length());
            assertFalse(login.toString().contains(login.accessToken()));
            try (var s = f.keepAlive.createStatement(); var r = s.executeQuery("SELECT token_hash,expires_at FROM LOGIN_SESSION")) {
                assertTrue(r.next()); assertEquals(64, r.getString(1).length());
                assertNotEquals(login.accessToken(), r.getString(1)); assertNull(r.getTimestamp(2));
            }
            var restarted = new JdbcSessionService(f::open,
                    Clock.fixed(Instant.parse("2046-01-01T00:00:00Z"), ZoneOffset.UTC));
            assertEquals(f.user, restarted.authenticate(login.accessToken()).userId());
        }
    }

    @Test void absentWrongAndDisabledAccountsShareRejectionAndCreateNoSession() throws Exception {
        try (var f = new SessionFixture()) {
            assertThrows(JdbcSessionService.Rejected.class, () -> f.service.login("missing", SessionFixture.PASSWORD.toCharArray()));
            assertThrows(JdbcSessionService.Rejected.class, () -> f.service.login("synthetic-user", "wrong".toCharArray()));
            f.service.setAccountEnabled(f.user, false);
            assertThrows(JdbcSessionService.Rejected.class, f::login);
            assertEquals(0, f.count("LOGIN_SESSION"));
        }
    }

    @Test void logoutRevokesOnlyCurrentSessionAndReplayedTokensAreRejected() throws Exception {
        try (var f = new SessionFixture()) {
            String a = f.login(), b = f.login(); assertNotEquals(a, b);
            f.service.logout(a);
            assertThrows(JdbcSessionService.Rejected.class, () -> f.service.authenticate(a));
            assertThrows(JdbcSessionService.Rejected.class, () -> f.service.logout(a));
            assertEquals(f.user, f.service.authenticate(b).userId());
        }
    }

    @Test void disableRevokesAllOldSessionsEvenAfterReenable() throws Exception {
        try (var f = new SessionFixture()) {
            String a = f.login(), b = f.login();
            f.service.setAccountEnabled(f.user, false);
            assertThrows(JdbcSessionService.Rejected.class, () -> f.service.authenticate(a));
            f.service.setAccountEnabled(f.user, true);
            for (String token : new String[]{a,b}) {
                assertThrows(JdbcSessionService.Rejected.class, () -> f.service.authenticate(token));
            }
            assertEquals(f.user, f.service.authenticate(f.login()).userId());
        }
    }

    @Test void everyAuthenticationReadsCurrentRoles() throws Exception {
        try (var f = new SessionFixture()) {
            String token = f.login(); assertEquals(Set.of(), f.service.authenticate(token).roles());
            UUID role = UUID.randomUUID();
            f.execute("INSERT INTO ROLE VALUES ('"+role+"','SYNTHETIC_INPUT')");
            f.execute("INSERT INTO USER_ROLE VALUES ('"+f.user+"','"+role+"')");
            assertEquals(Set.of("SYNTHETIC_INPUT"), f.service.authenticate(token).roles());
            f.execute("DELETE FROM USER_ROLE");
            assertEquals(Set.of(), f.service.authenticate(token).roles());
        }
    }

    @Test void malformedUnknownAndExplicitlyExpiredTokensAreDenied() throws Exception {
        try (var f = new SessionFixture()) {
            for (String token : new String[]{null,"", "A".repeat(43), "contains whitespace"}) {
                assertThrows(JdbcSessionService.Rejected.class, () -> f.service.authenticate(token));
            }
            String token = f.login();
            f.execute("UPDATE LOGIN_SESSION SET expires_at=TIMESTAMP '2000-01-01 00:00:00'");
            assertThrows(JdbcSessionService.Rejected.class, () -> f.service.authenticate(token));
        }
    }

    @Test void backendFailuresAreSanitizedAndNeverFallBackToLoginSuccess() {
        var service = new JdbcSessionService(() -> {throw new SQLException("sensitive-backend-value");}, Clock.systemUTC());
        var error = assertThrows(JdbcSessionService.Unavailable.class,
                () -> service.login("synthetic-user", SessionFixture.PASSWORD.toCharArray()));
        assertFalse(error.toString().contains("sensitive-backend-value")); assertNull(error.getCause());
    }

    @Test void creatorGrantsCommitOrRollbackWithDocumentAndCannotRestoreRevokedGrants() throws Exception {
        try (var f = new SessionFixture()) {
            String token = f.login(); UUID document = UUID.randomUUID();
            try (var c = f.open()) {
                assertThrows(IllegalStateException.class, () -> f.service.authenticate(c, token));
                c.setAutoCommit(false);
                f.service.authenticate(c, token);
                try (var s = c.prepareStatement("INSERT INTO DOCUMENT VALUES (?,?)")) {
                    s.setString(1, document.toString()); s.setString(2, f.user.toString()); s.executeUpdate();
                }
                f.service.insertInitialCreatorGrants(c, document, token);
                c.rollback();
                assertEquals(0, f.count("DOCUMENT")); assertEquals(0, f.count("DOCUMENT_GRANT"));
                f.service.authenticate(c, token);
                try (var s = c.prepareStatement("INSERT INTO DOCUMENT VALUES (?,?)")) {
                    s.setString(1, document.toString()); s.setString(2, f.user.toString()); s.executeUpdate();
                }
                f.service.insertInitialCreatorGrants(c, document, token); c.commit();
                assertEquals(4, f.count("DOCUMENT_GRANT"));
                try (var s = c.createStatement(); var r = s.executeQuery("SELECT action FROM DOCUMENT_GRANT")) {
                    var grants = new java.util.HashSet<String>(); while(r.next()) grants.add(r.getString(1));
                    assertEquals(Set.of("VIEW","EDIT","GENERATE","EXPORT"),grants);
                }
                f.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE action='EXPORT'");
                assertThrows(SQLException.class, () -> f.service.insertInitialCreatorGrants(c, document, token));
                c.rollback();
                try(var s=f.keepAlive.createStatement();var r=s.executeQuery("SELECT active FROM DOCUMENT_GRANT WHERE action='EXPORT'")) {
                    assertTrue(r.next()); assertFalse(r.getBoolean(1));
                }
            }
        }
    }

    @Test void failedGrantInsertCanRollbackTheWholeCreation() throws Exception {
        try (var f = new SessionFixture(); var c = f.open()) {
            String token=f.login();
            f.execute("ALTER TABLE DOCUMENT_GRANT ADD CONSTRAINT synthetic_failure CHECK (action <> 'GENERATE')");
            c.setAutoCommit(false); f.service.authenticate(c,token);
            UUID document=UUID.randomUUID();
            try(var s=c.createStatement()) {s.execute("INSERT INTO DOCUMENT VALUES ('"+document+"','"+f.user+"')");}
            assertThrows(SQLException.class, () -> f.service.insertInitialCreatorGrants(c,document,token));
            c.rollback(); assertEquals(0,f.count("DOCUMENT"));assertEquals(0,f.count("DOCUMENT_GRANT"));
        }
    }

    @Test void concurrentLoginAndDisableCannotLeaveAUsableOldToken() throws Exception {
        try (var f = new SessionFixture(); var executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch start=new CountDownLatch(1);
            Future<String> login=executor.submit(() -> {start.await();try{return f.login();}catch(JdbcSessionService.Rejected ex){return null;}});
            Future<?> disable=executor.submit(() -> {start.await();f.service.setAccountEnabled(f.user,false);return null;});
            start.countDown();String token=login.get(15,TimeUnit.SECONDS);disable.get(15,TimeUnit.SECONDS);
            f.service.setAccountEnabled(f.user,true);
            if(token!=null) assertThrows(JdbcSessionService.Rejected.class,()->f.service.authenticate(token));
            assertEquals(f.user,f.service.authenticate(f.login()).userId());
        }
    }
}

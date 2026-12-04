package com.cceased.legaldocuments.administration;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Grant;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Operation;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.auth.PasswordHash;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Tests real transaction behavior in the already approved isolated V4 database. */
class GrantAdministrationMySqlIT {
    private static final String URL = "jdbc:mysql://127.0.0.1:13306/legal_infra_verify_20261201"
            + "?sslMode=VERIFY_IDENTITY&serverTimezone=UTC";
    private static final String USER = "legal_infra_test";

    @Test
    void currentManagerCanGrantAndRevokeWithoutGainingViewAndAuditFailureRollsBack() throws Exception {
        UUID manager = UUID.randomUUID();
        UUID creator = UUID.randomUUID();
        UUID document = UUID.randomUUID();
        UUID otherDocument = UUID.randomUUID();
        String testPassword = UUID.randomUUID().toString();
        String hash = PasswordHash.create(testPassword.toCharArray());
        try (var connection = open()) {
            connection.setAutoCommit(false);
            for (UUID account : List.of(manager, creator)) {
                execute(connection, "INSERT INTO USER_ACCOUNT(id,login_name,password_hash,status) VALUES (?,?,?,'ENABLED')",
                        account.toString(), "grant-it-" + account, hash);
            }
            execute(connection, "INSERT INTO DOCUMENT(id,created_by) VALUES (?,?),(?,?)",
                    document.toString(), creator.toString(), otherDocument.toString(), creator.toString());
            execute(connection, "INSERT INTO DOCUMENT_GRANT(document_id,user_id,action,active,granted_by)"
                    + " VALUES (?,?,'MANAGE_GRANTS',TRUE,?),(?,?,'VIEW',TRUE,?)",
                    document.toString(), manager.toString(), manager.toString(),
                    document.toString(), creator.toString(), creator.toString());
            connection.commit();
        }
        var sessions = new JdbcSessionService(this::open, Clock.systemUTC());
        var authorization = new JdbcDocumentAuthorization(sessions,
                new JdbcDocumentAuthorization.RoleMapping(Set.of(), Set.of()));
        var administration = new JdbcGrantAdministration(this::open, authorization, Clock.systemUTC());
        String managerToken = sessions.login("grant-it-" + manager, testPassword.toCharArray()).accessToken();
        String creatorToken = sessions.login("grant-it-" + creator, testPassword.toCharArray()).accessToken();
        try (var connection = open()) {
            connection.setAutoCommit(false);
            assertEquals(Decision.NOT_FOUND, authorization.authorize(connection, managerToken, document, Operation.VIEW, null));
            connection.rollback();
        }
        assertEquals(Decision.ACTION_FORBIDDEN, administration.setActive(creatorToken, document, creator, Grant.EXPORT, true).decision());
        assertEquals(Decision.NOT_FOUND, administration.setActive(managerToken, otherDocument, creator, Grant.EXPORT, true).decision());
        assertEquals(Decision.NOT_FOUND, administration.setActive(managerToken, document, UUID.randomUUID(), Grant.EXPORT, true).decision());
        assertEquals(Decision.ACTION_FORBIDDEN, administration.setActive(creatorToken, document, UUID.randomUUID(), Grant.EXPORT, true).decision());
        assertEquals(new JdbcGrantAdministration.Result(Decision.ALLOW, true),
                administration.setActive(managerToken, document, creator, Grant.EXPORT, true));
        assertEquals(new JdbcGrantAdministration.Result(Decision.ALLOW, false),
                administration.setActive(managerToken, document, creator, Grant.EXPORT, true));

        var invalidAuditClock = new JdbcGrantAdministration(this::open, authorization,
                Clock.fixed(Instant.parse("2100-01-01T00:00:00Z"), ZoneOffset.UTC));
        assertThrows(SQLException.class, () -> invalidAuditClock.setActive(managerToken, document, creator, Grant.EXPORT, false));
        assertEquals(List.of(Arrays.asList(null, true)), audit(manager, document, creator));
        try (var connection = open()) {
            connection.setAutoCommit(false);
            assertTrue(authorization.readCurrentExportAccess(connection, creatorToken, document).grants().contains(Grant.EXPORT));
            connection.rollback();
        }
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<JdbcGrantAdministration.Result> revoke = () -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return administration.setActive(managerToken, document, creator, Grant.EXPORT, false);
            };
            var first = workers.submit(revoke);
            var second = workers.submit(revoke);
            start.countDown();
            var a = first.get(15, TimeUnit.SECONDS);
            var b = second.get(15, TimeUnit.SECONDS);
            assertEquals(Decision.ALLOW, a.decision());
            assertEquals(Decision.ALLOW, b.decision());
            assertNotEquals(a.changed(), b.changed(), "Exactly one revoke may change and audit the grant");
        }
        assertEquals(List.of(Arrays.asList(null, true), List.of(true, false)), audit(manager, document, creator));
        try (var connection = open()) {
            connection.setAutoCommit(false);
            assertFalse(authorization.readCurrentExportAccess(connection, creatorToken, document).grants().contains(Grant.EXPORT));
            connection.rollback();
        }
        sessions.logout(managerToken);
        assertEquals(Decision.UNAUTHENTICATED, administration.setActive(managerToken, document, creator, Grant.EXPORT, true).decision());
    }

    private List<List<Boolean>> audit(UUID manager, UUID document, UUID account) throws SQLException {
        var changes = new ArrayList<List<Boolean>>();
        try (var connection = open(); var select = connection.prepareStatement("SELECT actor_id,account_id,"
                + " previous_active,new_active FROM AUDIT_EVENT WHERE document_id=? AND action='DOCUMENT_GRANT_CHANGED'"
                + " AND grant_action='EXPORT' ORDER BY previous_active IS NOT NULL")) {
            select.setString(1, document.toString());
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    assertEquals(manager.toString(), rows.getString(1));
                    assertEquals(account.toString(), rows.getString(2));
                    boolean previous = rows.getBoolean(3);
                    changes.add(Arrays.asList(rows.wasNull() ? null : previous, rows.getBoolean(4)));
                }
            }
        }
        return changes;
    }

    private Connection open() throws SQLException {
        String password = System.getenv("LEGAL_MYSQL_TEST_PASSWORD");
        if (!URL.equals(System.getenv("LEGAL_MYSQL_TEST_URL")) || !USER.equals(System.getenv("LEGAL_MYSQL_TEST_USER"))
                || password == null || password.isBlank()) {
            throw new IllegalStateException("Approved isolated database settings required");
        }
        return DriverManager.getConnection(URL, USER, password);
    }

    private static void execute(Connection connection, String sql, String... arguments) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < arguments.length; i++) statement.setString(i + 1, arguments[i]);
            assertTrue(statement.executeUpdate() > 0);
        }
    }
}

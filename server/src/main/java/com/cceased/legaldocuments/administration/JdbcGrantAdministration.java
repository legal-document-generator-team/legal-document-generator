package com.cceased.legaldocuments.administration;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Grant;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Operation;
import com.cceased.legaldocuments.auth.JdbcAccountLocks;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** T13 document-scoped grant changes with the current session, common locks and typed audit. */
public final class JdbcGrantAdministration {
    public record Result(Decision decision, boolean changed) {}

    private final JdbcSessionService.Connections connections;
    private final JdbcDocumentAuthorization authorization;
    private final Clock clock;
    private final JdbcAuditStore audit = new JdbcAuditStore();

    public JdbcGrantAdministration(JdbcSessionService.Connections connections,
                                   JdbcDocumentAuthorization authorization, Clock clock) {
        this.connections = Objects.requireNonNull(connections);
        this.authorization = Objects.requireNonNull(authorization);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Sets one grant and records the transition. A repeat of the current state is idempotent. */
    public Result setActive(String token, UUID document, UUID account, Grant action, boolean active)
            throws SQLException {
        return setActive(token, document, account, action, active, null);
    }

    public Result setActiveByLogin(String token, UUID document, String loginName, Grant action, boolean active)
            throws SQLException {
        Objects.requireNonNull(loginName);
        UUID account;
        // Release the initial authorization locks before taking both participant locks in UUID order.
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                Decision decision = authorization.authorize(connection, token, document, Operation.MANAGE_GRANTS, null);
                if (decision != Decision.ALLOW) return new Result(decision, false);
                if (!isD01Document(connection, document)) return new Result(Decision.NOT_FOUND, false);
                try (var statement = connection.prepareStatement("SELECT id,login_name FROM USER_ACCOUNT WHERE login_name=?")) {
                    statement.setString(1, loginName);
                    try (var row = statement.executeQuery()) {
                        if (!row.next() || !loginName.equals(row.getString(2))) {
                            return new Result(Decision.NOT_FOUND, false);
                        }
                        account = UUID.fromString(row.getString(1));
                    }
                }
            } finally {
                connection.rollback();
            }
        }
        return setActive(token, document, account, action, active, loginName);
    }

    private Result setActive(String token, UUID document, UUID account, Grant action, boolean active,
                             String expectedLoginName) throws SQLException {
        Objects.requireNonNull(document);
        Objects.requireNonNull(account);
        Objects.requireNonNull(action);
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                UUID actor = JdbcAccountLocks.lockSessionParticipants(connection, token, account);
                Decision decision = authorization.authorize(connection, token, document, Operation.MANAGE_GRANTS, null);
                if (decision != Decision.ALLOW) {
                    connection.rollback();
                    return new Result(decision, false);
                }
                if (expectedLoginName != null
                        && (!isD01Document(connection, document)
                        || !matchesAccount(connection, account, expectedLoginName, active))) {
                    connection.rollback();
                    return new Result(Decision.NOT_FOUND, false);
                }
                Boolean previous = readActive(connection, document, account, action);
                boolean changed = !Objects.equals(previous, active);
                if (changed) {
                    save(connection, actor, document, account, action, active, previous == null);
                    audit.recordGrantChange(connection, new JdbcAuditStore.GrantChange(
                            actor, document, account, action, previous, active, clock.instant()));
                }
                connection.commit();
                return new Result(Decision.ALLOW, changed);
            } catch (JdbcSessionService.Rejected rejection) {
                // Resolve a missing participant separately after releasing any partial account locks.
                // A caller without current management rights cannot learn whether the target exists.
                connection.rollback();
                Decision decision = authorization.authorize(connection, token, document, Operation.MANAGE_GRANTS, null);
                connection.rollback();
                return new Result(decision == Decision.ALLOW ? Decision.NOT_FOUND : decision, false);
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        }
    }

    private static boolean isD01Document(Connection connection, UUID document) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT 1 FROM DOCUMENT_VERSION v JOIN TEMPLATE_VERSION tv ON tv.id=v.template_version_id
                JOIN TEMPLATE t ON t.id=tv.template_id
                WHERE v.document_id=? AND t.document_type='D01' LIMIT 1
                """)) {
            statement.setString(1, document.toString());
            try (var row = statement.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean matchesAccount(Connection connection, UUID account, String loginName, boolean active)
            throws SQLException {
        try (var statement = connection.prepareStatement("SELECT login_name,status FROM USER_ACCOUNT WHERE id=? FOR UPDATE")) {
            statement.setString(1, account.toString());
            try (var row = statement.executeQuery()) {
                return row.next() && loginName.equals(row.getString(1)) && (!active || "ENABLED".equals(row.getString(2)));
            }
        }
    }

    /** Inserts both grants for a new document after the deployment policy has checked the recipient. */
    public static void insertInitialReviewGrants(Connection connection, UUID creator, UUID document,
                                                 UUID reviewer, Instant occurredAt) throws SQLException {
        if (connection.getAutoCommit() || creator.equals(reviewer)) {
            throw new IllegalArgumentException("Initial reviewer requires a distinct account and transaction");
        }
        JdbcAuditStore audit = new JdbcAuditStore();
        for (Grant action : List.of(Grant.VIEW, Grant.REVIEW)) {
            save(connection, creator, document, reviewer, action, true, true);
            audit.recordGrantChange(connection, new JdbcAuditStore.GrantChange(
                    creator, document, reviewer, action, null, true, occurredAt));
        }
    }

    /** Extends the grants on a new document inside the creation transaction. */
    public static void insertInitialAdministratorGrants(Connection connection, UUID creator, UUID document,
                                                        UUID administrator, Instant occurredAt) throws SQLException {
        if (connection.getAutoCommit()) throw new IllegalArgumentException("Caller-owned transaction required");
        JdbcAuditStore audit = new JdbcAuditStore();
        for (Grant action : Grant.values()) {
            Boolean previous = readActive(connection, document, administrator, action);
            if (Boolean.TRUE.equals(previous)) continue;
            save(connection, creator, document, administrator, action, true, previous == null);
            audit.recordGrantChange(connection, new JdbcAuditStore.GrantChange(
                    creator, document, administrator, action, previous, true, occurredAt));
        }
    }

    private static Boolean readActive(Connection connection, UUID document, UUID account, Grant action)
            throws SQLException {
        try (var select = connection.prepareStatement("SELECT active FROM DOCUMENT_GRANT"
                + " WHERE document_id=? AND user_id=? AND action=? FOR UPDATE")) {
            select.setString(1, document.toString());
            select.setString(2, account.toString());
            select.setString(3, action.name());
            try (var row = select.executeQuery()) {
                return row.next() ? row.getBoolean(1) : null;
            }
        }
    }

    private static void save(Connection connection, UUID actor, UUID document, UUID account, Grant action,
                             boolean active, boolean insert) throws SQLException {
        String sql = insert
                ? "INSERT INTO DOCUMENT_GRANT(active,granted_by,document_id,user_id,action) VALUES (?,?,?,?,?)"
                : "UPDATE DOCUMENT_GRANT SET active=?,granted_by=? WHERE document_id=? AND user_id=? AND action=?";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setBoolean(1, active);
            statement.setString(2, actor.toString());
            statement.setString(3, document.toString());
            statement.setString(4, account.toString());
            statement.setString(5, action.name());
            if (statement.executeUpdate() != 1) throw new SQLException("Grant write failed");
        }
    }
}

package com.cceased.legaldocuments.administration;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Grant;
import com.cceased.legaldocuments.review.ReviewAudit;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Calendar;
import java.util.Objects;
import java.util.TimeZone;
import java.util.UUID;

/** T13: strict, transaction-bound append-only audit writer. No HTTP or read capability.
 * Implements the existing PR26 ReviewAudit port without changing the review owner's files.
 * A caller must roll back its whole business transaction if any append fails.
 * Physical V3 schema remains a reviewed deployment prerequisite; this class never provisions it.
 */
public final class JdbcAuditStore implements ReviewAudit {
    public record GrantChange(UUID actorId, UUID documentId, UUID accountId, Grant action,
                              Boolean previousActive, boolean active, Instant occurredAt) {
        public GrantChange {
            Objects.requireNonNull(actorId); Objects.requireNonNull(documentId);
            Objects.requireNonNull(accountId); Objects.requireNonNull(action); Objects.requireNonNull(occurredAt);
        }
    }

    @Override
    public void record(Connection connection, Event event) throws SQLException {
        transaction(connection);
        Objects.requireNonNull(event);
        if (!(event.decision().equals("APPROVED") || event.decision().equals("REJECTED"))
                || !event.outcome().equals("SUCCESS")) {
            throw new IllegalArgumentException("Unsupported review audit values");
        }
        // No opinions, document contents, arbitrary metadata or client-controlled action codes.
        // Event has no requestId: keep SQL NULL rather than inventing a request association.
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,result,request_id,"
                        + "occurred_at,document_id,version_id,review_task_id,decision) "
                        + "VALUES (?,?,'REVIEW_DECISION','REVIEW_TASK',?,'SUCCESS',NULL,?,?,?,?,?)")) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, event.actorId().toString());
            statement.setString(3, event.reviewTaskId().toString());
            statement.setTimestamp(4, Timestamp.from(event.occurredAt()), utc());
            statement.setString(5, event.documentId().toString());
            statement.setString(6, event.versionId().toString());
            statement.setString(7, event.reviewTaskId().toString());
            statement.setString(8, event.decision());
            if (statement.executeUpdate() != 1) throw new SQLException("Audit append failed");
        }
    }

    /** Caller authorizes and changes the existing DOCUMENT_GRANT in this same transaction.
     * This append does not grant rights, bootstrap a manager, or define an account lifecycle.
     * Null previousActive represents absence of a previous grant row, not a fabricated value.
     */
    public void recordGrantChange(Connection connection, GrantChange event) throws SQLException {
        transaction(connection);
        Objects.requireNonNull(event);
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,result,request_id,"
                        + "occurred_at,document_id,account_id,grant_action,previous_active,new_active) "
                        + "VALUES (?,?,'DOCUMENT_GRANT_CHANGED','DOCUMENT',?,'SUCCESS',NULL,?,?,?,?,?,?)")) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, event.actorId().toString());
            statement.setString(3, event.documentId().toString());
            statement.setTimestamp(4, Timestamp.from(event.occurredAt()), utc());
            statement.setString(5, event.documentId().toString());
            statement.setString(6, event.accountId().toString());
            statement.setString(7, event.action().name());
            if (event.previousActive() == null) statement.setNull(8, java.sql.Types.BOOLEAN);
            else statement.setBoolean(8, event.previousActive());
            statement.setBoolean(9, event.active());
            if (statement.executeUpdate() != 1) throw new SQLException("Audit append failed");
        }
    }

    private static void transaction(Connection connection) throws SQLException {
        Objects.requireNonNull(connection);
        if (connection.getAutoCommit()) throw new IllegalStateException("Caller-owned transaction required");
    }

    private static Calendar utc() { return Calendar.getInstance(TimeZone.getTimeZone("UTC")); }
}

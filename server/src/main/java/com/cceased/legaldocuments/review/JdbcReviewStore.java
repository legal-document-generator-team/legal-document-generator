package com.cceased.legaldocuments.review;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caller-owned JDBC persistence for review tasks and decisions (SPEC-07/08).
 * No method commits, rolls back or authenticates. The service locks in the documented order:
 * USER_ACCOUNT -> DOCUMENT -> DOCUMENT_VERSION -> REVIEW_TASK.
 *
 * <p>Proposed table contract for the shared migration owner (马, T07-D01):</p>
 * <pre>
 * REVIEW_TASK(id, version_id, reviewer_id, status, created_at,
 *             UNIQUE(version_id), FK version_id -> DOCUMENT_VERSION(id))
 * REVIEW_DECISION(id, review_task_id, decision, opinion, decided_by, decided_at,
 *                 UNIQUE(review_task_id), FK review_task_id -> REVIEW_TASK(id))
 * </pre>
 */
public final class JdbcReviewStore {
    public record Located(UUID reviewTaskId, UUID documentId, UUID versionId, UUID reviewerId,
                          ReviewTaskStatus status) {
    }

    public record Task(UUID reviewTaskId, UUID documentId, UUID versionId, UUID reviewerId,
                       ReviewTaskStatus status) {
    }

    public record Decision(UUID decisionId, ReviewDecisionValue decision, String opinion,
                           UUID decidedBy, Instant decidedAt) {
        @Override
        public String toString() {
            return "Decision[decisionId=" + decisionId + ", decision=" + decision + ", opinion=redacted]";
        }
    }

    public Located locate(Connection connection, UUID reviewTaskId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT t.id,t.version_id,v.document_id,t.reviewer_id,t.status "
                        + "FROM REVIEW_TASK t JOIN DOCUMENT_VERSION v ON v.id=t.version_id WHERE t.id=?")) {
            statement.setString(1, reviewTaskId.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                return new Located(UUID.fromString(result.getString(1)), UUID.fromString(result.getString(3)),
                        UUID.fromString(result.getString(2)), UUID.fromString(result.getString(4)),
                        ReviewTaskStatus.valueOf(result.getString(5)));
            }
        }
    }

    public Task lockTask(Connection connection, UUID reviewTaskId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT t.id,t.version_id,v.document_id,t.reviewer_id,t.status "
                        + "FROM REVIEW_TASK t JOIN DOCUMENT_VERSION v ON v.id=t.version_id "
                        + "WHERE t.id=? FOR UPDATE")) {
            statement.setString(1, reviewTaskId.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                return new Task(UUID.fromString(result.getString(1)), UUID.fromString(result.getString(3)),
                        UUID.fromString(result.getString(2)), UUID.fromString(result.getString(4)),
                        ReviewTaskStatus.valueOf(result.getString(5)));
            }
        }
    }

    public boolean taskExists(Connection connection, UUID versionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM REVIEW_TASK WHERE version_id=?")) {
            statement.setString(1, versionId.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    public void insertTask(Connection connection, UUID reviewTaskId, UUID versionId, UUID reviewerId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO REVIEW_TASK (id,version_id,reviewer_id,status) VALUES (?,?,?,?)")) {
            statement.setString(1, reviewTaskId.toString());
            statement.setString(2, versionId.toString());
            statement.setString(3, reviewerId.toString());
            statement.setString(4, ReviewTaskStatus.OPEN.name());
            statement.executeUpdate();
        }
    }

    public boolean hasDecision(Connection connection, UUID reviewTaskId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM REVIEW_DECISION WHERE review_task_id=?")) {
            statement.setString(1, reviewTaskId.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    public void insertDecision(Connection connection, UUID decisionId, UUID reviewTaskId,
                               ReviewDecisionValue decision, String opinion, UUID decidedBy,
                               Instant decidedAt) throws SQLException {
        Objects.requireNonNull(decidedAt, "decidedAt");
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO REVIEW_DECISION (id,review_task_id,decision,opinion,decided_by,decided_at) "
                        + "VALUES (?,?,?,?,?,?)")) {
            statement.setString(1, decisionId.toString());
            statement.setString(2, reviewTaskId.toString());
            statement.setString(3, decision.name());
            statement.setString(4, opinion);
            statement.setString(5, decidedBy.toString());
            statement.setTimestamp(6, Timestamp.from(decidedAt));
            statement.executeUpdate();
        }
    }

    /** Returns false when the task was no longer open, so the caller can fail closed. */
    public boolean markDecided(Connection connection, UUID reviewTaskId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE REVIEW_TASK SET status=? WHERE id=? AND status=?")) {
            statement.setString(1, ReviewTaskStatus.DECIDED.name());
            statement.setString(2, reviewTaskId.toString());
            statement.setString(3, ReviewTaskStatus.OPEN.name());
            return statement.executeUpdate() == 1;
        }
    }

    public Decision readDecision(Connection connection, UUID reviewTaskId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id,decision,opinion,decided_by,decided_at FROM REVIEW_DECISION WHERE review_task_id=?")) {
            statement.setString(1, reviewTaskId.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                Timestamp decidedAt = result.getTimestamp(5);
                return new Decision(UUID.fromString(result.getString(1)),
                        ReviewDecisionValue.valueOf(result.getString(2)), result.getString(3),
                        UUID.fromString(result.getString(4)),
                        decidedAt == null ? Instant.EPOCH : decidedAt.toInstant());
            }
        }
    }

    /**
     * Exact same-version decision projection for export (T14/T16-D01 contract §4). The decision
     * is reached only through the real {@code DOCUMENT_VERSION -> REVIEW_TASK -> REVIEW_DECISION}
     * relation and the task must already be decided. No opinion, latest-decision or request-based
     * inference is used. An absent same-version decision yields empty; an ambiguous join is
     * untrustworthy and fails loudly.
     */
    public record VersionDecision(UUID documentId, UUID versionId, UUID reviewTaskId,
                                  UUID decisionId, ReviewDecisionValue decision) {
        public VersionDecision {
            Objects.requireNonNull(documentId, "documentId");
            Objects.requireNonNull(versionId, "versionId");
            Objects.requireNonNull(reviewTaskId, "reviewTaskId");
            Objects.requireNonNull(decisionId, "decisionId");
            Objects.requireNonNull(decision, "decision");
        }

        @Override
        public String toString() {
            return "VersionDecision[documentId=" + documentId + ", versionId=" + versionId
                    + ", reviewTaskId=" + reviewTaskId + ", decision=" + decision + "]";
        }
    }

    public Optional<VersionDecision> readDecisionForVersion(Connection connection, UUID documentId, UUID versionId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT v.document_id,t.version_id,t.id,d.id,d.decision "
                        + "FROM DOCUMENT_VERSION v "
                        + "JOIN REVIEW_TASK t ON t.version_id=v.id "
                        + "JOIN REVIEW_DECISION d ON d.review_task_id=t.id "
                        + "WHERE v.document_id=? AND v.id=? AND t.status=?")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, versionId.toString());
            statement.setString(3, ReviewTaskStatus.DECIDED.name());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return Optional.empty();
                }
                VersionDecision decision = new VersionDecision(
                        UUID.fromString(result.getString(1)),
                        UUID.fromString(result.getString(2)),
                        UUID.fromString(result.getString(3)),
                        UUID.fromString(result.getString(4)),
                        ReviewDecisionValue.valueOf(result.getString(5)));
                if (result.next()) {
                    throw new SQLException("Review decision is ambiguous for one exact version");
                }
                return Optional.of(decision);
            }
        }
    }

    /** SQLState class 23 covers duplicate keys/constraints on both H2 and MySQL. */
    public static boolean integrityViolation(SQLException exception) {
        String state = exception.getSQLState();
        return state != null && state.startsWith("23");
    }
}

package com.cceased.legaldocuments.review;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Operation;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.document.DocumentCommandException;
import com.cceased.legaldocuments.document.DocumentCommandException.Code;
import com.cceased.legaldocuments.document.DocumentVersion;
import com.cceased.legaldocuments.document.DocumentVersionStatus;
import com.cceased.legaldocuments.document.JdbcDocumentStore;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

/**
 * T06-D01: assigned review tasks and approve/reject decisions (SPEC-07/08; AC07/08; D-17).
 *
 * <p>Eligibility requires a current enabled account, a review role and the document's current
 * VIEW + REVIEW grants, and the caller must be the task's current assignee. The decision,
 * task terminal state, version state and audit are written in one transaction; the unique
 * constraints on version/task and task/decision keep concurrency safe. A duplicate or stale
 * decision never produces a second effective result.</p>
 *
 * <p>Generation results enter review either through {@link #openReviewTask(Connection, UUID, UUID, UUID)}
 * inside 陈's task transaction, or through {@link #submitForReview} for an already confirmed
 * snapshot. Neither path grants document permission.</p>
 */
public final class JdbcReviewService {
    private final JdbcSessionService.Connections connections;
    private final JdbcSessionService sessions;
    private final JdbcDocumentAuthorization authorization;
    private final ReviewerEligibility eligibility;
    private final JdbcDocumentStore documents = new JdbcDocumentStore();
    private final JdbcReviewStore reviewStore = new JdbcReviewStore();
    private final ReviewAudit audit;
    private final Clock clock;

    public JdbcReviewService(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                             JdbcDocumentAuthorization.RoleMapping roles, ReviewAudit audit, Clock clock) {
        this.connections = Objects.requireNonNull(connections, "connections");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        Objects.requireNonNull(roles, "roles");
        this.authorization = new JdbcDocumentAuthorization(sessions, roles);
        this.eligibility = new ReviewerEligibility(roles);
        this.audit = Objects.requireNonNull(audit, "audit");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public record OpenedReviewTask(UUID reviewTaskId, UUID versionId, DocumentVersionStatus status, long revision) {
        @Override
        public String toString() {
            return "OpenedReviewTask[reviewTaskId=" + reviewTaskId + ", versionId=" + versionId
                    + ", status=" + status + ", revision=" + revision + "]";
        }
    }

    public record DecisionResult(UUID reviewTaskId, UUID decisionId, UUID versionId,
                                 DocumentVersionStatus status, long revision) {
        @Override
        public String toString() {
            return "DecisionResult[reviewTaskId=" + reviewTaskId + ", decisionId=" + decisionId
                    + ", versionId=" + versionId + ", status=" + status + ", revision=" + revision + "]";
        }
    }

    /**
     * Starts review for a saved CONFIRMED snapshot held by the caller's token. Used by the
     * manual review-submission path; D01 requires current VIEW, EDIT and GENERATE.
     */
    public OpenedReviewTask submitForReview(String token, UUID documentId, UUID versionId,
                                            long expectedRevision, UUID snapshotId, UUID reviewerId) {
        if (snapshotId == null || reviewerId == null) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        return inTransaction(connection -> {
            sessions.authenticate(connection, token);
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.SUBMIT_REVIEW, null));
            DocumentVersion version = documents.lockVersion(connection, documentId, versionId);
            if (version == null) {
                throw notFound();
            }
            if (version.revision() != expectedRevision) {
                throw conflict();
            }
            if (version.status() != DocumentVersionStatus.CONFIRMED) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "Version is not confirmed");
            }
            if (version.hasActiveGeneration()) {
                throw new DocumentCommandException(Code.ACTIVE_TASK_EXISTS, "An active generation task exists");
            }
            if (!snapshotId.equals(version.currentSnapshotId())) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "Snapshot is not the current confirmation");
            }
            if (!eligibility.eligible(connection, documentId, reviewerId)) {
                throw ineligibleReviewer();
            }
            if (reviewStore.taskExists(connection, versionId)) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "A review task already exists");
            }
            long revision = version.revision() + 1;
            documents.updateState(connection, versionId, DocumentVersionStatus.PENDING_REVIEW, revision);
            UUID reviewTaskId = UUID.randomUUID();
            insertTask(connection, reviewTaskId, versionId, reviewerId);
            return new OpenedReviewTask(reviewTaskId, versionId, DocumentVersionStatus.PENDING_REVIEW, revision);
        });
    }

    /**
     * Caller-owned primitive for 陈's generation handoff (T30-D01). Call it in the same
     * transaction that fixes the generated body and the reviewer decision. A CONFIRMED version
     * is moved to PENDING_REVIEW with a new revision; an already PENDING_REVIEW version keeps it.
     * The caller commits; any failure rolls back the task, state and body together.
     */
    public OpenedReviewTask openReviewTask(Connection connection, UUID documentId, UUID versionId,
                                           UUID reviewerId) throws SQLException {
        Objects.requireNonNull(connection, "connection");
        if (!eligibility.eligible(connection, documentId, reviewerId)) {
            throw ineligibleReviewer();
        }
        DocumentVersion version = documents.lockVersion(connection, documentId, versionId);
        if (version == null) {
            throw notFound();
        }
        if (version.status() != DocumentVersionStatus.CONFIRMED
                && version.status() != DocumentVersionStatus.PENDING_REVIEW) {
            throw new DocumentCommandException(Code.ILLEGAL_STATE, "Version cannot enter review");
        }
        if (reviewStore.taskExists(connection, versionId)) {
            throw new DocumentCommandException(Code.ILLEGAL_STATE, "A review task already exists");
        }
        long revision = version.revision();
        if (version.status() == DocumentVersionStatus.CONFIRMED) {
            revision++;
            documents.updateState(connection, versionId, DocumentVersionStatus.PENDING_REVIEW, revision);
        }
        UUID reviewTaskId = UUID.randomUUID();
        insertTask(connection, reviewTaskId, versionId, reviewerId);
        return new OpenedReviewTask(reviewTaskId, versionId, DocumentVersionStatus.PENDING_REVIEW, revision);
    }

    /**
     * Records the assigned reviewer's decision. {@code expectedRevision} is the pending
     * version's revision. REJECTED requires a non-blank opinion.
     */
    public DecisionResult decide(String token, UUID reviewTaskId, long expectedRevision,
                                 ReviewDecisionValue decision, String opinion) {
        if (reviewTaskId == null || decision == null) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        String normalizedOpinion = opinion == null ? null : opinion.strip();
        if (normalizedOpinion != null && normalizedOpinion.isEmpty()) {
            normalizedOpinion = null;
        }
        if (decision == ReviewDecisionValue.REJECTED && normalizedOpinion == null) {
            throw new DocumentCommandException(Code.REJECTION_REASON_REQUIRED, "A rejection opinion is required");
        }
        final String storedOpinion = normalizedOpinion;
        return inTransaction(connection -> {
            JdbcSessionService.Principal actor = sessions.authenticate(connection, token);
            JdbcReviewStore.Located located = reviewStore.locate(connection, reviewTaskId);
            if (located == null) {
                throw notFound();
            }
            // Reuses the shared policy: current account, review role, VIEW + REVIEW and assignment.
            requireAllowed(authorization.authorize(connection, token, located.documentId(),
                    Operation.REVIEW, located.reviewerId()));
            DocumentVersion version = documents.lockVersion(connection, located.documentId(), located.versionId());
            if (version == null) {
                throw notFound();
            }
            JdbcReviewStore.Task task = reviewStore.lockTask(connection, reviewTaskId);
            if (task == null) {
                throw notFound();
            }
            // A reassignment or a role/grant change observed under the locks must fail closed.
            if (!actor.userId().equals(task.reviewerId())) {
                throw new DocumentCommandException(Code.ACTION_FORBIDDEN, "Action forbidden");
            }
            if (task.status() != ReviewTaskStatus.OPEN) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "Review task is not open");
            }
            if (version.status() != DocumentVersionStatus.PENDING_REVIEW) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "Version is not pending review");
            }
            if (version.revision() != expectedRevision) {
                throw conflict();
            }
            if (reviewStore.hasDecision(connection, reviewTaskId)) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "Review task already decided");
            }

            UUID decisionId = UUID.randomUUID();
            java.time.Instant now = clock.instant();
            insertDecision(connection, decisionId, reviewTaskId, decision, storedOpinion, actor.userId(), now);
            if (!reviewStore.markDecided(connection, reviewTaskId)) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "Review task is not open");
            }
            DocumentVersionStatus next = decision == ReviewDecisionValue.APPROVED
                    ? DocumentVersionStatus.APPROVED : DocumentVersionStatus.REJECTED;
            long revision = version.revision() + 1;
            documents.updateState(connection, located.versionId(), next, revision);
            audit.record(connection, new ReviewAudit.Event(actor.userId(), located.documentId(),
                    located.versionId(), reviewTaskId, decision.name(), "SUCCESS", now));
            return new DecisionResult(reviewTaskId, decisionId, located.versionId(), next, revision);
        });
    }

    /** Read-only projection for the assigned reviewer or any current VIEW holder (SPEC-07/08). */
    public ReviewTaskView readTask(String token, UUID reviewTaskId) {
        if (reviewTaskId == null) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        return inTransaction(connection -> {
            sessions.authenticate(connection, token);
            JdbcReviewStore.Located located = reviewStore.locate(connection, reviewTaskId);
            if (located == null) {
                throw notFound();
            }
            requireAllowed(authorization.authorize(connection, token, located.documentId(), Operation.VIEW, null));
            DocumentVersion version = documents.readVersion(connection, located.documentId(), located.versionId());
            if (version == null) {
                throw notFound();
            }
            JdbcReviewStore.Decision decision = reviewStore.readDecision(connection, reviewTaskId);
            return new ReviewTaskView(reviewTaskId, located.documentId(), located.versionId(),
                    located.reviewerId(), located.status(), version.status(), version.revision(), decision);
        });
    }

    /** Minimal review assignment projection; opinion/body are only returned with current VIEW. */
    public record ReviewTaskView(UUID reviewTaskId, UUID documentId, UUID versionId, UUID reviewerId,
                                 ReviewTaskStatus taskStatus, DocumentVersionStatus versionStatus,
                                 long versionRevision, JdbcReviewStore.Decision decision) {
        @Override
        public String toString() {
            return "ReviewTaskView[reviewTaskId=" + reviewTaskId + ", versionId=" + versionId
                    + ", taskStatus=" + taskStatus + ", versionStatus=" + versionStatus
                    + ", versionRevision=" + versionRevision + "]";
        }
    }

    private void insertTask(Connection connection, UUID reviewTaskId, UUID versionId, UUID reviewerId)
            throws SQLException {
        try {
            reviewStore.insertTask(connection, reviewTaskId, versionId, reviewerId);
        } catch (SQLException ex) {
            if (JdbcReviewStore.integrityViolation(ex)) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "A review task already exists");
            }
            throw ex;
        }
    }

    private void insertDecision(Connection connection, UUID decisionId, UUID reviewTaskId,
                                ReviewDecisionValue decision, String opinion, UUID decidedBy,
                                java.time.Instant decidedAt) throws SQLException {
        try {
            reviewStore.insertDecision(connection, decisionId, reviewTaskId, decision, opinion, decidedBy, decidedAt);
        } catch (SQLException ex) {
            if (JdbcReviewStore.integrityViolation(ex)) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "Review task already decided");
            }
            throw ex;
        }
    }

    private static DocumentCommandException ineligibleReviewer() {
        return new DocumentCommandException(Code.REVIEWER_INELIGIBLE, "Reviewer is not eligible");
    }

    private static DocumentCommandException notFound() {
        return new DocumentCommandException(Code.NOT_FOUND, "Resource not found");
    }

    private static DocumentCommandException conflict() {
        return new DocumentCommandException(Code.REVISION_CONFLICT, "Revision conflict");
    }

    private static void requireAllowed(Decision decision) {
        switch (decision) {
            case ALLOW -> {
            }
            case UNAUTHENTICATED -> throw new DocumentCommandException(Code.UNAUTHENTICATED, "Authentication required");
            case NOT_FOUND -> throw notFound();
            case ACTION_FORBIDDEN -> throw new DocumentCommandException(Code.ACTION_FORBIDDEN, "Action forbidden");
            case ILLEGAL_STATE -> throw new DocumentCommandException(Code.ILLEGAL_STATE, "Illegal state");
        }
    }

    @FunctionalInterface
    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private <T> T inTransaction(Work<T> work) {
        Connection connection = null;
        try {
            connection = connections.open();
            connection.setAutoCommit(false);
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (DocumentCommandException ex) {
                rollback(connection);
                throw ex;
            } catch (JdbcSessionService.Rejected ex) {
                rollback(connection);
                throw new DocumentCommandException(Code.UNAUTHENTICATED, "Authentication required");
            } catch (JdbcSessionService.Unavailable ex) {
                rollback(connection);
                throw new DocumentCommandException(Code.SERVICE_UNAVAILABLE, "Authentication service unavailable");
            } catch (JdbcDocumentAuthorization.Forbidden ex) {
                rollback(connection);
                throw new DocumentCommandException(Code.ACTION_FORBIDDEN, "Action forbidden");
            } catch (SQLException ex) {
                rollback(connection);
                throw new DocumentCommandException(Code.INTERNAL_ERROR, "Request failed");
            } catch (RuntimeException ex) {
                rollback(connection);
                throw ex;
            }
        } catch (SQLException ex) {
            throw new DocumentCommandException(Code.SERVICE_UNAVAILABLE, "Service unavailable");
        } finally {
            close(connection);
        }
    }

    private static void rollback(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // The original failure is reported; rollback failure cannot become success.
        }
    }

    private static void close(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // Closing a failed connection has no success semantics.
        }
    }
}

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
import java.util.Map;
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
 * <p>Generation results enter review either through
 * {@link #openReviewTask(Connection, GenerationHandoff)} inside 陈's task transaction, or through
 * {@link #submitForReview} for an already confirmed snapshot. Neither path grants document
 * permission.</p>
 */
public final class JdbcReviewService {
    private final JdbcSessionService.Connections connections;
    private final JdbcSessionService sessions;
    private final JdbcDocumentAuthorization authorization;
    private final ReviewerEligibility eligibility;
    private final JdbcDocumentStore documents = new JdbcDocumentStore();
    private final JdbcReviewStore reviewStore = new JdbcReviewStore();
    private final JdbcReviewBodyStore reviewBodies = new JdbcReviewBodyStore();
    private final ReviewAudit audit;
    private final ReviewBodyMapper reviewBodyMapper;
    private final Clock clock;

    public JdbcReviewService(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                             JdbcDocumentAuthorization.RoleMapping roles, ReviewAudit audit, Clock clock) {
        this(connections, sessions, roles, audit, clock, D01ReviewBodyMapper.fixture());
    }

    public JdbcReviewService(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                             JdbcDocumentAuthorization.RoleMapping roles, ReviewAudit audit, Clock clock,
                             ReviewBodyMapper reviewBodyMapper) {
        this.connections = Objects.requireNonNull(connections, "connections");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        Objects.requireNonNull(roles, "roles");
        this.authorization = new JdbcDocumentAuthorization(sessions, roles);
        this.eligibility = new ReviewerEligibility(roles);
        this.audit = Objects.requireNonNull(audit, "audit");
        this.reviewBodyMapper = Objects.requireNonNull(reviewBodyMapper, "reviewBodyMapper");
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
        if (snapshotId == null || reviewerId == null || expectedRevision < 0) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        return inTransaction(connection -> {
            sessions.authenticate(connection, token);
            // Lock the candidate account/roles before DOCUMENT locks. The authoritative decision
            // is repeated with locking reads after the actor's own authorization below.
            eligibility.lockCandidate(connection, reviewerId);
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
            // Locking re-check: a disable, role change or REVIEW revocation cannot commit between
            // this decision and the REVIEW_TASK insert in this transaction.
            if (!eligibility.eligibleForAssignment(connection, documentId, reviewerId)) {
                throw ineligibleReviewer();
            }
            if (reviewStore.taskExists(connection, versionId)) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "A review task already exists");
            }
            long revision = version.revision() + 1;
            documents.updateState(connection, versionId, DocumentVersionStatus.PENDING_REVIEW, revision);
            UUID reviewTaskId = UUID.randomUUID();
            insertTask(connection, reviewTaskId, versionId, reviewerId);
            freezeConfirmedReviewBody(connection, version, reviewTaskId, snapshotId);
            return new OpenedReviewTask(reviewTaskId, versionId, DocumentVersionStatus.PENDING_REVIEW, revision);
        });
    }

    /**
     * Generation-result handoff guard. The caller passes the revision, confirmed snapshot and
     * generation attempt token it observed when the result was produced. A late result whose
     * version has advanced, whose confirmation pointer moved, or whose attempt token is no longer
     * the active one is rejected before any review task or version state is written.
     */
    public record GenerationHandoff(UUID documentId, UUID versionId, UUID snapshotId,
                                    UUID generationTaskId, long expectedRevision, UUID reviewerId) {
        public GenerationHandoff {
            Objects.requireNonNull(documentId, "documentId");
            Objects.requireNonNull(versionId, "versionId");
            Objects.requireNonNull(snapshotId, "snapshotId");
            Objects.requireNonNull(generationTaskId, "generationTaskId");
            Objects.requireNonNull(reviewerId, "reviewerId");
            if (expectedRevision < 0) {
                throw new IllegalArgumentException("expectedRevision must be non-negative");
            }
        }

        @Override
        public String toString() {
            return "GenerationHandoff[documentId=" + documentId + ", versionId=" + versionId
                    + ", expectedRevision=" + expectedRevision + ", snapshotAndTask=redacted]";
        }
    }

    /**
     * Legacy primitive retained for source compatibility with 陈's T30-D01 branch. It proves
     * version ownership, state, reviewer eligibility and the no-duplicate-task rule, but cannot
     * prove which generation attempt produced the result. New callers must use
     * {@link #openReviewTask(Connection, GenerationHandoff)}; this overload is rejected while an
     * active generation pointer is set.
     */
    @Deprecated(forRemoval = true)
    public OpenedReviewTask openReviewTask(Connection connection, UUID documentId, UUID versionId,
                                           UUID reviewerId) throws SQLException {
        return openReviewTask(connection, documentId, versionId, reviewerId, null, null, Map.of());
    }

    /**
     * Caller-owned guarded primitive for 陈's generation handoff (T30-D01). Call it in the same
     * transaction that fixes the generated body and clears the generation task. Validation and
     * writes happen under the locks below; the caller commits, and any exception rolls back the
     * body, version state, active pointer and review task together.
     *
     * <p>Lock order: USER_ACCOUNT(candidate) -> USER_ROLE -> DOCUMENT -> DOCUMENT_GRANT ->
     * DOCUMENT_VERSION -> REVIEW_TASK. The caller must additionally verify, in this transaction
     * and before calling, that the AI_TASK is still the current attempt, is not past its deadline
     * and may commit. The caller also writes the generated result through
     * {@link JdbcDocumentStore#writeGeneratedContent} before this call; DOCUMENT_VERSION proves
     * revision, snapshot, active-pointer and non-empty body consistency.</p>
     */
    public OpenedReviewTask openReviewTask(Connection connection, GenerationHandoff handoff)
            throws SQLException {
        return openReviewTask(connection, handoff, null);
    }

    /** Opens review and freezes sections already validated against the bound template. */
    public OpenedReviewTask openReviewTask(Connection connection, GenerationHandoff handoff,
                                           Map<String, String> validatedSections) throws SQLException {
        Objects.requireNonNull(handoff, "handoff");
        return openReviewTask(connection, handoff.documentId(), handoff.versionId(),
                handoff.reviewerId(), handoff, validatedSections, Map.of());
    }

    public OpenedReviewTask openCourtReviewTask(Connection connection, GenerationHandoff handoff,
            Map<String, tools.jackson.databind.JsonNode> values) throws SQLException {
        if (values.isEmpty()) throw new IllegalArgumentException("Court review body is empty");
        return openReviewTask(connection, handoff.documentId(), handoff.versionId(),
                handoff.reviewerId(), handoff, null, values);
    }

    private OpenedReviewTask openReviewTask(Connection connection, UUID documentId, UUID versionId,
                                            UUID reviewerId, GenerationHandoff guard,
                                            Map<String, String> validatedSections,
                                            Map<String, tools.jackson.databind.JsonNode> courtValues) throws SQLException {
        Objects.requireNonNull(connection, "connection");
        if (documentId == null || versionId == null || reviewerId == null) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        // Locking check: a candidate cannot be disabled or lose roles/grants between the
        // qualification decision and the REVIEW_TASK insert in this transaction.
        if (!eligibility.eligibleForAssignment(connection, documentId, reviewerId)) {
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
        if (guard != null) {
            if (version.revision() != guard.expectedRevision()) {
                throw conflict();
            }
            if (!guard.snapshotId().equals(version.currentSnapshotId())) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE,
                        "Generation result does not match the current confirmed snapshot");
            }
            UUID active = version.activeGenerationTaskId();
            if (active != null && !guard.generationTaskId().equals(active)) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE,
                        "Generation attempt is no longer current");
            }
        } else if (version.hasActiveGeneration()) {
            throw new DocumentCommandException(Code.ILLEGAL_STATE,
                    "An active generation result must identify its attempt");
        }
        if (reviewStore.taskExists(connection, versionId)) {
            throw new DocumentCommandException(Code.ILLEGAL_STATE, "A review task already exists");
        }
        if (guard != null && (version.elements() == null || version.elements().isEmpty())) {
            throw new DocumentCommandException(Code.VALIDATION_FAILED,
                    "Generated result must contain mappable elements");
        }
        long revision = version.revision();
        if (version.status() == DocumentVersionStatus.CONFIRMED) {
            revision++;
            documents.updateState(connection, versionId, DocumentVersionStatus.PENDING_REVIEW, revision);
        }
        if (guard != null && version.activeGenerationTaskId() != null
                && !documents.clearActiveGeneration(connection, versionId, guard.generationTaskId())) {
            throw new DocumentCommandException(Code.ILLEGAL_STATE,
                    "Generation attempt is no longer current");
        }
        UUID reviewTaskId = UUID.randomUUID();
        insertTask(connection, reviewTaskId, versionId, reviewerId);
        if (!courtValues.isEmpty()) {
            reviewBodies.insertValues(connection, UUID.randomUUID(), documentId, versionId, reviewTaskId,
                    version.templateVersionId(), version.revision(), courtValues, clock.instant());
        } else if (validatedSections == null) {
            freezeReviewBody(connection, documentId, versionId, reviewTaskId, version.templateVersionId(),
                    version.revision(), version.elements());
        } else {
            reviewBodies.insert(connection, UUID.randomUUID(), documentId, versionId, reviewTaskId,
                    version.templateVersionId(), version.revision(), validatedSections, clock.instant());
        }
        return new OpenedReviewTask(reviewTaskId, versionId, DocumentVersionStatus.PENDING_REVIEW, revision);
    }

    /**
     * Records the assigned reviewer's decision. {@code expectedRevision} is the pending
     * version's revision. REJECTED requires a non-blank opinion.
     */
    public DecisionResult decide(String token, UUID reviewTaskId, long expectedRevision,
                                 ReviewDecisionValue decision, String opinion) {
        if (reviewTaskId == null || decision == null || expectedRevision < 0) {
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

    /**
     * Reads the body fixed at submission for this review task. The assigned reviewer or any
     * current VIEW holder gets the exact six-section body that the decision covers and that
     * export later reads, so preview and download cannot diverge.
     */
    public JdbcReviewBodyStore.FrozenReviewBody readReviewBody(String token, UUID reviewTaskId) {
        if (reviewTaskId == null) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        return inTransaction(connection -> {
            sessions.authenticate(connection, token);
            JdbcReviewStore.Located located = reviewStore.locate(connection, reviewTaskId);
            if (located == null) {
                throw notFound();
            }
            requireAllowed(authorization.authorize(connection, token, located.documentId(),
                    Operation.VIEW, null));
            JdbcReviewBodyStore.FrozenReviewBody body = reviewBodies.findByTask(connection, reviewTaskId)
                    .orElse(null);
            if (body == null || !located.documentId().equals(body.documentId())
                    || !located.versionId().equals(body.versionId())) {
                throw notFound();
            }
            return body;
        });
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

    private void freezeConfirmedReviewBody(Connection connection, DocumentVersion version,
                                           UUID reviewTaskId, UUID snapshotId) throws SQLException {
        UUID documentId = version.documentId();
        UUID versionId = version.versionId();
        DocumentVersion.ConfirmedSnapshot snapshot = documents.readCurrentSnapshot(connection, documentId, versionId);
        if (snapshot == null || !snapshotId.equals(snapshot.snapshotId())) {
            throw new DocumentCommandException(Code.ILLEGAL_STATE, "Snapshot is not the current confirmation");
        }
        if (version.draftSections() != null) {
            var values = reviewBodyMapper.withDraftSections(connection, snapshot.templateVersionId(),
                    snapshot.elements(), version.draftSections());
            reviewBodies.insertValues(connection, UUID.randomUUID(), documentId, versionId, reviewTaskId,
                    snapshot.templateVersionId(), version.revision(), values, clock.instant());
            return;
        }
        freezeReviewBody(connection, documentId, versionId, reviewTaskId, snapshot.templateVersionId(),
                snapshot.sourceRevision(), snapshot.elements());
    }

    private void freezeReviewBody(Connection connection, UUID documentId, UUID versionId, UUID reviewTaskId,
                                  UUID templateVersionId, long sourceRevision,
                                  tools.jackson.databind.node.ArrayNode elements) throws SQLException {
        var structured = reviewBodyMapper.structured(connection, templateVersionId, elements);
        if (!structured.isEmpty()) {
            reviewBodies.insertValues(connection, UUID.randomUUID(), documentId, versionId, reviewTaskId,
                    templateVersionId, sourceRevision, structured, clock.instant());
            return;
        }
        Map<String, String> sections = reviewBodyMapper.map(connection, templateVersionId, elements);
        reviewBodies.insert(connection, UUID.randomUUID(), documentId, versionId, reviewTaskId,
                templateVersionId, sourceRevision, sections, clock.instant());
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

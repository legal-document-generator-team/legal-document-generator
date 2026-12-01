package com.cceased.legaldocuments.generation;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Persistable record of one model task — either EXTRACT or GENERATE (SPEC-05 / AC05).
 *
 * @param taskId              stable UUID assigned at creation
 * @param kind                EXTRACT or GENERATE
 * @param state               current lifecycle state
 * @param documentId          the document this task belongs to (for permission checks)
 * @param versionId           the document version that produced the snapshot
 * @param snapshotId          GENERATE tasks carry this; EXTRACT tasks carry sourceRevision instead
 * @param sourceRevision      EXTRACT revision; GENERATE is zero (revision bound to snapshot)
 * @param idempotencyKey      the Idempotency-Key header that created this row
 * @param predecessorTaskId   optional: for retries, the task being retried
 * @param failureCode         terminal failure code when state is not SUCCEEDED
 * @param createdAt           server time of creation
 * @param completedAt         server time the task moved into a terminal state; null while active
 */
public record GenerationTask(
        UUID taskId,
        Kind kind,
        GenerationTaskState state,
        UUID documentId,
        UUID versionId,
        UUID snapshotId,
        long sourceRevision,
        String idempotencyKey,
        UUID predecessorTaskId,
        String failureCode,
        Instant createdAt,
        Instant completedAt) {

    public enum Kind { EXTRACT, GENERATE }

    public GenerationTask {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(documentId, "documentId");
        Objects.requireNonNull(versionId, "versionId");
        if (sourceRevision < 0) {
            throw new IllegalArgumentException("sourceRevision must be non-negative");
        }
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        if (state.terminal()) {
            if (completedAt == null) {
                throw new IllegalArgumentException("terminal task must carry completedAt");
            }
            if (state != GenerationTaskState.SUCCEEDED
                    && (failureCode == null || failureCode.isBlank())) {
                throw new IllegalArgumentException("terminal failure must carry failureCode");
            }
        }
        if (kind == Kind.GENERATE && snapshotId == null) {
            throw new IllegalArgumentException("GENERATE tasks require snapshotId");
        }
    }

    /** Convenience for the common active check from the API contract (§1). */
    public boolean isActive() {
        return state.active();
    }

    /** Convenience: same task re-play detection — same key + same kind + same doc/version/snapshot. */
    public boolean matches(String key, Kind kind, UUID docId, UUID verId, UUID snapId) {
        return idempotencyKey.equals(key) && this.kind == kind
                && documentId.equals(docId) && versionId.equals(verId)
                && Objects.equals(snapshotId, snapId);
    }

    @Override
    public String toString() {
        return "GenerationTask[taskId=" + taskId + ", kind=" + kind + ", state=" + state
                + ", documentId=" + documentId + ", versionId=" + versionId
                + ", snapshotId=" + snapshotId + ", predecessor="
                + predecessorTaskId + "]";
    }
}

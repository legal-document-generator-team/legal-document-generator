package com.cceased.legaldocuments.generation;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence boundary for generation/extraction tasks (T30-D01). The concrete store is
 * intentionally hidden so that production JDBC (马 审核后) and an in-memory fixture for
 * tests share the same read path. Write methods fail fast on optimistic-stale access.
 */
public interface GenerationTaskRepository {

    /** Create and return a brand-new QUEUED row. Returns the persisted task. */
    GenerationTask insert(GenerationTask task);

    /** Latest task for the given idempotency key + request identity. Used by 幂等 create. */
    Optional<GenerationTask> findByIdempotency(String idempotencyKey, GenerationTask.Kind kind,
                                               UUID documentId, UUID versionId, UUID snapshotId);

    /** Current active task on a version — 同版本单活动任务 check. */
    Optional<GenerationTask> findActiveByVersion(UUID versionId);

    /** By task id. */
    Optional<GenerationTask> findById(UUID taskId);

    /**
     * Advance the task only if it is still in {@code fromState}. Returns true on success.
     * The optimistic check must never miss between rows.
     */
    boolean transition(UUID taskId, GenerationTaskState fromState, GenerationTaskState toState,
                       String failureCode, Instant completedAt);

    /**
     * Attach a generation result body hash / raw-result to a terminal task. Used for audit;
     * callers must never expose the raw body outside the transaction that wrote it.
     */
    boolean storeResult(UUID taskId, String rawOutputHash, String failureCode,
                        GenerationTaskState terminalState, Instant completedAt);
}

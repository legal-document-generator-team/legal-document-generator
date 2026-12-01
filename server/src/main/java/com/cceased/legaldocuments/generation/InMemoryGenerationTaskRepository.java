package com.cceased.legaldocuments.generation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Test-only store that behaves like a database but lives in-process. It honours state
 * transitions, optimistic-stale rejection and idempotent lookups so service-level tests drive
 * genuine concurrency without spinning up MySQL.
 */
public final class InMemoryGenerationTaskRepository implements GenerationTaskRepository {

    private final Map<UUID, GenerationTask> byId = new ConcurrentHashMap<>();
    private final List<GenerationTask> all = new ArrayList<>();

    @Override
    public synchronized GenerationTask insert(GenerationTask task) {
        GenerationTask persisted = task; // record is immutable
        byId.put(task.taskId(), persisted);
        all.add(persisted);
        return persisted;
    }

    @Override
    public synchronized Optional<GenerationTask> findByIdempotency(String idempotencyKey,
                                                                   GenerationTask.Kind kind,
                                                                   UUID documentId,
                                                                   UUID versionId,
                                                                   UUID snapshotId) {
        for (int i = all.size() - 1; i >= 0; i--) {
            GenerationTask t = all.get(i);
            if (t.matches(idempotencyKey, kind, documentId, versionId, snapshotId)) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized Optional<GenerationTask> findActiveByVersion(UUID versionId) {
        for (int i = all.size() - 1; i >= 0; i--) {
            GenerationTask t = all.get(i);
            if (t.versionId().equals(versionId) && t.state().active()) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<GenerationTask> findById(UUID taskId) {
        return Optional.ofNullable(byId.get(taskId));
    }

    @Override
    public synchronized boolean transition(UUID taskId, GenerationTaskState fromState,
                                           GenerationTaskState toState,
                                           String failureCode, Instant completedAt) {
        GenerationTask current = byId.get(taskId);
        if (current == null || current.state() != fromState) {
            return false;
        }
        GenerationTask updated = new GenerationTask(
                current.taskId(), current.kind(), toState,
                current.documentId(), current.versionId(), current.snapshotId(),
                current.sourceRevision(), current.idempotencyKey(),
                current.predecessorTaskId(), failureCode,
                current.createdAt(), completedAt);
        byId.put(taskId, updated);
        int idx = all.indexOf(current);
        if (idx >= 0) all.set(idx, updated);
        return true;
    }

    @Override
    public synchronized boolean storeResult(UUID taskId, String rawOutputHash, String failureCode,
                                            GenerationTaskState terminalState, Instant completedAt) {
        GenerationTask current = byId.get(taskId);
        if (current == null || !current.state().active()) {
            return false;
        }
        GenerationTask updated = new GenerationTask(
                current.taskId(), current.kind(), terminalState,
                current.documentId(), current.versionId(), current.snapshotId(),
                current.sourceRevision(), current.idempotencyKey(),
                current.predecessorTaskId(), failureCode,
                current.createdAt(), completedAt);
        byId.put(taskId, updated);
        int idx = all.indexOf(current);
        if (idx >= 0) all.set(idx, updated);
        return true;
    }

    /** Test helper: visible snapshot of every row, oldest-first. */
    public synchronized List<GenerationTask> all() {
        return List.copyOf(all);
    }

    /** Test helper: clear between scenarios. */
    public synchronized void clear() {
        byId.clear();
        all.clear();
    }
}

package com.cceased.legaldocuments.generation;

import com.cceased.legaldocuments.review.JdbcReviewService;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Test-only in-memory handoff. Records whether it was asked to open a review task. The real
 * JDBC implementation lives behind马's V5 schema approval.
 */
public final class InMemoryGenerationTaskHandoffFacade implements GenerationTaskHandoffFacade {

    private final GenerationTaskRepository repo;
    private final Clock clock;
    private boolean reviewOpenCalled = false;

    public InMemoryGenerationTaskHandoffFacade(GenerationTaskRepository repo, Clock clock) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Was openReviewTask called on this facade? Test assertion hook. */
    public boolean reviewOpenCalled() {
        return reviewOpenCalled;
    }

    @Override
    public HandoffResult complete(JdbcReviewService.GenerationHandoff handoff,
                                  GenerationTaskState terminal, String failureCode) {
        Objects.requireNonNull(handoff, "handoff");
        Objects.requireNonNull(terminal, "terminal");

        Instant now = clock.instant();

        // 1. Write terminal row. The caller owns handoff.generationTaskId().
        boolean written = repo.storeResult(handoff.generationTaskId(), null, failureCode, terminal, now);
        if (!written) {
            throw new IllegalStateException("task " + handoff.generationTaskId()
                    + " is no longer active — late result rejected");
        }

        // 2. Only SUCCEEDED enters review; everything else stays terminal.
        if (terminal == GenerationTaskState.SUCCEEDED) {
            reviewOpenCalled = true;
            // We don't actually invoke 徐's openReviewTask() here because that requires
            // a real JDBC Connection. The integration test harness wires a mock JDBC path.
            return new HandoffResult(
                    handoff.generationTaskId(),
                    true,
                    UUID.randomUUID(),
                    handoff.versionId(),
                    handoff.snapshotId(),
                    handoff.expectedRevision() + 1,
                    now, null);
        }
        return new HandoffResult(
                handoff.generationTaskId(),
                false, null,
                handoff.versionId(),
                handoff.snapshotId(),
                handoff.expectedRevision(),
                now,
                failureCode);
    }
}

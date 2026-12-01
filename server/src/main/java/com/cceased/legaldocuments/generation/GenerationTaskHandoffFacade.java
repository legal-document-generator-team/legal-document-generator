package com.cceased.legaldocuments.generation;

import com.cceased.legaldocuments.review.JdbcReviewService;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Transaction-boundary contract between 陈's T30 generation path and 徐's T06 review module.
 *
 * <p>The real implementation opens one JDBC transaction that writes the generation terminal
 * result, clears the version's active-generation pointer and invokes
 * {@link JdbcReviewService#openReviewTask} — all or nothing. The transaction must never commit
 * a generation row without also writing its matching review entry (or rolling both back).
 *
 * <p>Concrete production wiring is held back until马approves the V5 schema that backs
 * {@code generation_task}. This interface is the handoff point for that integration.</p>
 */
public interface GenerationTaskHandoffFacade {

    /**
     * Outcome of one generation completion transaction. Either a terminal write only (model
     * failure / rule check failed / structure error) or a terminal write plus an opened review
     * task (model succeeded + rule check passed).
     */
    record HandoffResult(UUID generationTaskId, boolean reviewOpened,
                         UUID reviewTaskId, UUID versionId, UUID snapshotId,
                         long newRevision, Instant completedAt, String failureCode) {
        public HandoffResult {
            Objects.requireNonNull(generationTaskId, "generationTaskId");
            Objects.requireNonNull(versionId, "versionId");
            Objects.requireNonNull(snapshotId, "snapshotId");
            Objects.requireNonNull(completedAt, "completedAt");
            if (newRevision < 0) throw new IllegalArgumentException("newRevision must be non-negative");
            if (reviewOpened && reviewTaskId == null) {
                throw new IllegalArgumentException("reviewOpened=true requires reviewTaskId");
            }
        }
    }

    /**
     * One-shot atomic terminal write + optional review open.
     *
     * @param handoff    the generation → review guard 徐 designed — carries snapshot / revision /
     *                   task identity that must still be the active generation on the version
     * @param terminal   the model's terminal status (SUCCESS → review eligible; anything else
     *                   stays terminal without entering review)
     * @param failureCode failure code when terminal is not SUCCEEDED; null otherwise
     */
    HandoffResult complete(JdbcReviewService.GenerationHandoff handoff,
                           GenerationTaskState terminal, String failureCode);
}

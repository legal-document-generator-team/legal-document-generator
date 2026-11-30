package com.cceased.legaldocuments.review;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Transaction-bound review audit handoff to the audit owner (马, T13). The review service calls
 * {@link #record} after writing the decision and version state but before commit, so a failure
 * rolls the whole decision back. Implementations must not log passwords, tokens, keys or the
 * full document body; the event only carries identifiers, the decision and the outcome.
 */
public interface ReviewAudit {
    void record(Connection connection, Event event) throws SQLException;

    record Event(UUID actorId, UUID documentId, UUID versionId, UUID reviewTaskId,
                 String decision, String outcome, Instant occurredAt) {
        public Event {
            Objects.requireNonNull(actorId, "actorId");
            Objects.requireNonNull(documentId, "documentId");
            Objects.requireNonNull(versionId, "versionId");
            Objects.requireNonNull(reviewTaskId, "reviewTaskId");
            Objects.requireNonNull(decision, "decision");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(occurredAt, "occurredAt");
        }

        @Override
        public String toString() {
            return "ReviewAuditEvent[documentId=" + documentId + ", versionId=" + versionId
                    + ", reviewTaskId=" + reviewTaskId + ", decision=" + decision
                    + ", outcome=" + outcome + "]";
        }
    }
}

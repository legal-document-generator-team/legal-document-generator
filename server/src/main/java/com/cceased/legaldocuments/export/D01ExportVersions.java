package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.ExportTarget;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

/**
 * Frozen T14 / T16-D01 read contract (v1.0) owned by 吕. Implementations read one exact
 * {@code (documentId, versionId)} on the caller's transaction; they never open, commit,
 * roll back or close connections and never select a newer version, parent or latest decision.
 */
public interface D01ExportVersions {
    Target readTarget(Connection connection, UUID documentId, UUID versionId) throws SQLException;

    Content readApprovedContent(Connection connection, UUID documentId, UUID versionId)
            throws SQLException, ApprovedContentException;

    record Target(ExportTarget authorization, int versionNo, UUID templateVersionId) {}

    record Content(UUID documentId, UUID versionId, int versionNo, UUID templateVersionId,
                   Map<String, String> sections) {
        public Content {
            sections = Map.copyOf(sections);
        }

        @Override
        public String toString() {
            return "D01ExportContent[redacted]";
        }
    }

    enum ContentFailure { BODY_NOT_FOUND, VERSION_MISMATCH }

    final class ApprovedContentException extends Exception {
        private final ContentFailure failure;

        public ApprovedContentException(ContentFailure failure) {
            super(failure.name());
            this.failure = failure;
        }

        public ContentFailure failure() {
            return failure;
        }
    }
}

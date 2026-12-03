package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.ExportTarget;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Internal handoff from the document and review owners for the D01 export transaction. */
public interface D01ExportVersions {
    /**
     * Metadata only. Read the current exact D01 version and its own approval decision,
     * or return null for a missing version, another document or another type.
     * The caller holds the account and document locks. Never read the body here.
     */
    Target readTarget(Connection connection, UUID documentId, UUID versionId) throws SQLException;

    /**
     * Read the immutable body reviewed for the requested version and its exact template UUID.
     * Runs only after authorization, in the same transaction as readTarget.
     */
    Content readApprovedContent(Connection connection, UUID documentId, UUID versionId)
            throws SQLException, ApprovedContentException;

    record Target(ExportTarget authorization, int versionNo, UUID templateVersionId) {
        public Target {
            Objects.requireNonNull(authorization);
            Objects.requireNonNull(templateVersionId);
            if (versionNo <= 0) throw new IllegalArgumentException("Invalid export version number");
        }
    }

    record Content(UUID documentId, UUID versionId, int versionNo, UUID templateVersionId,
                   Map<String, String> sections, Map<String, JsonNode> structured) {
        public Content(UUID documentId, UUID versionId, int versionNo, UUID templateVersionId,
                       Map<String, String> sections) {
            this(documentId, versionId, versionNo, templateVersionId, sections, Map.of());
        }

        public Content {
            Objects.requireNonNull(documentId);
            Objects.requireNonNull(versionId);
            Objects.requireNonNull(templateVersionId);
            if (versionNo <= 0) throw new IllegalArgumentException("Invalid export version number");
            sections = Map.copyOf(sections);
            structured = Map.copyOf(structured);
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

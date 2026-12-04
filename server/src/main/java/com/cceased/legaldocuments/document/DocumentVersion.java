package com.cceased.legaldocuments.document;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A read projection of one DOCUMENT_VERSION row (SPEC-02/08). Content fields are copied
 * defensively so callers cannot mutate a loaded value. {@code toString} never prints content.
 */
public record DocumentVersion(
        UUID documentId,
        UUID versionId,
        int versionNo,
        DocumentVersionStatus status,
        long revision,
        UUID templateVersionId,
        UUID parentVersionId,
        UUID currentSnapshotId,
        UUID activeGenerationTaskId,
        String factText,
        ArrayNode elements,
        String manualBody,
        ObjectNode draftSections) {

    public DocumentVersion(UUID documentId, UUID versionId, int versionNo, DocumentVersionStatus status,
                           long revision, UUID templateVersionId, UUID parentVersionId, UUID currentSnapshotId,
                           UUID activeGenerationTaskId, String factText, ArrayNode elements, String manualBody) {
        this(documentId, versionId, versionNo, status, revision, templateVersionId, parentVersionId,
                currentSnapshotId, activeGenerationTaskId, factText, elements, manualBody, null);
    }

    @Override
    public ObjectNode draftSections() {
        return draftSections == null ? null : draftSections.deepCopy();
    }

    public DocumentVersion {
        Objects.requireNonNull(documentId, "documentId");
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(templateVersionId, "templateVersionId");
        draftSections = draftSections == null ? null : draftSections.deepCopy();
        elements = elements == null ? null : elements.deepCopy();
    }

    @Override
    public ArrayNode elements() {
        return elements == null ? null : elements.deepCopy();
    }

    public boolean hasActiveGeneration() {
        return activeGenerationTaskId != null;
    }

    /** Content used by the D01 merge/compare component; always a copy. */
    DraftPatchMerger.DraftContent content() {
        return new DraftPatchMerger.DraftContent(factText, elements, manualBody);
    }

    @Override
    public String toString() {
        return "DocumentVersion[documentId=" + documentId + ", versionId=" + versionId
                + ", versionNo=" + versionNo + ", status=" + status + ", revision=" + revision
                + ", content=redacted]";
    }

    /** Public read view for GET /documents/{documentId}/versions/{versionId}. */
    public record View(UUID documentId, UUID versionId, int versionNo, long revision,
                       DocumentVersionStatus status, UUID templateVersionId,
                       UUID parentVersionId, UUID currentSnapshotId, UUID activeGenerationTaskId,
                       String factText, ArrayNode elements, String body, boolean courtForm, UUID reviewTaskId) {
        public View {
            elements = elements == null ? null : elements.deepCopy();
        }

        @Override
        public ArrayNode elements() {
            return elements == null ? null : elements.deepCopy();
        }

        @Override
        public String toString() {
            return "VersionView[documentId=" + documentId + ", versionId=" + versionId
                    + ", versionNo=" + versionNo + ", status=" + status + ", revision=" + revision
                    + ", content=redacted]";
        }

        static View of(DocumentVersion version) {
            return new View(version.documentId(), version.versionId(), version.versionNo(), version.revision(),
                    version.status(), version.templateVersionId(), version.parentVersionId(),
                    version.currentSnapshotId(), version.activeGenerationTaskId(), version.factText(), version.elements(), version.manualBody(), false, null);
        }

        View withReviewedContent(D01ReviewedContent reviewed, UUID taskId) {
            return new View(documentId, versionId, versionNo, revision, status, templateVersionId,
                    parentVersionId, currentSnapshotId, activeGenerationTaskId, factText, reviewed.elements(), reviewed.body(), courtForm, taskId);
        }

        View asCourtForm() {
            return new View(documentId, versionId, versionNo, revision, status, templateVersionId,
                    parentVersionId, currentSnapshotId, activeGenerationTaskId, factText, elements, body, true, reviewTaskId);
        }
    }

    /** Immutable confirmation snapshot (SPEC-03/04 / AC03/04). */
    public record ConfirmedSnapshot(UUID snapshotId, UUID documentId, UUID versionId,
                                    long sourceRevision, String factText, ArrayNode elements, String manualBody,
                                    UUID templateVersionId, String contentDigest,
                                    UUID confirmerId, Instant confirmedAt) {
        public ConfirmedSnapshot {
            Objects.requireNonNull(snapshotId, "snapshotId");
            Objects.requireNonNull(documentId, "documentId");
            Objects.requireNonNull(versionId, "versionId");
            Objects.requireNonNull(templateVersionId, "templateVersionId");
            Objects.requireNonNull(contentDigest, "contentDigest");
            Objects.requireNonNull(confirmerId, "confirmerId");
            Objects.requireNonNull(confirmedAt, "confirmedAt");
            elements = elements == null ? null : elements.deepCopy();
        }

        @Override
        public ArrayNode elements() {
            return elements == null ? null : elements.deepCopy();
        }

        @Override
        public String toString() {
            return "ConfirmedSnapshot[snapshotId=" + snapshotId + ", versionId=" + versionId
                    + ", sourceRevision=" + sourceRevision + ", content=redacted]";
        }
    }
}

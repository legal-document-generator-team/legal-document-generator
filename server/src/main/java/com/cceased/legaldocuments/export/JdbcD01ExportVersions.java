package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.ExportTarget;
import com.cceased.legaldocuments.document.DocumentVersion;
import com.cceased.legaldocuments.document.DocumentVersionStatus;
import com.cceased.legaldocuments.document.JdbcDocumentStore;
import com.cceased.legaldocuments.document.JdbcDocumentStore.ExportVersion;
import com.cceased.legaldocuments.review.JdbcReviewBodyStore;
import com.cceased.legaldocuments.review.JdbcReviewStore;
import com.cceased.legaldocuments.review.JdbcReviewStore.VersionDecision;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

/**
 * T07-D01 / T16-D01 formal read adapter (SPEC-09 / AC09; frozen contract §4, §7).
 *
 * <p>Every lookup is an exact {@code (documentId, versionId)} predicate on the caller's
 * connection. The adapter never opens, commits, rolls back or closes the connection, never
 * falls back to a newer/parent/current-draft version and never borrows another version's
 * approval. Database failures propagate as {@link SQLException}; they are never reported as
 * an absent resource.</p>
 *
 * <p>The reviewed body is the immutable content the reviewer saw on that version row. The
 * confirmed snapshot is used only when it is provably the same content (manual direct-submit
 * path); when the pointer holds a generation <em>input</em> snapshot with different content,
 * the version row's fixed generated result is used instead, so an input snapshot can never be
 * substituted for the reviewed result.</p>
 *
 * <p>Section keys are projected from a fixed structured {@code elements_json} shape
 * ({@code [{"section": "...", "value": "..."}]}) whose key set must equal the specified
 * published template's sections. This is a fixture-level contract pending 陈/吕 confirmation
 * of the production field/column boundary (contract §11); unprovable or lossy content is
 * refused with {@link ContentFailure#VERSION_MISMATCH} rather than guessed.</p>
 */
public final class JdbcD01ExportVersions implements D01ExportVersions {
    public static final String D01 = "D01";

    /** Trusted view of the specified published template version, supplied by the T14 owner. */
    public record PublishedTemplate(String documentType, List<String> sections) {
        public PublishedTemplate {
            Objects.requireNonNull(documentType, "documentType");
            Objects.requireNonNull(sections, "sections");
            sections = List.copyOf(sections);
            if (sections.isEmpty() || sections.stream().anyMatch(s -> s == null || s.isBlank())) {
                throw new IllegalArgumentException("Published template requires non-blank sections");
            }
        }
    }

    /** Consumer side of the T14 published-template read; must use the caller's transaction. */
    @FunctionalInterface
    public interface TemplateLookup {
        Optional<PublishedTemplate> find(Connection connection, UUID templateVersionId) throws SQLException;
    }

    private final JdbcDocumentStore documents = new JdbcDocumentStore();
    private final JdbcReviewStore reviews = new JdbcReviewStore();
    private final TemplateLookup templates;
    private final JdbcReviewBodyStore reviewBodies;
    private final boolean requireFrozenReviewBody;

    /** Legacy fixture constructor: keeps pre-V6 component tests on the historical read path. */
    public JdbcD01ExportVersions(TemplateLookup templates) {
        this(templates, null);
    }

    /** Formal constructor: production export reads the body frozen at submission and nothing else. */
    public JdbcD01ExportVersions(TemplateLookup templates, JdbcReviewBodyStore reviewBodies) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.reviewBodies = reviewBodies;
        this.requireFrozenReviewBody = reviewBodies != null;
    }

    @Override
    public Target readTarget(Connection connection, UUID documentId, UUID versionId) throws SQLException {
        Objects.requireNonNull(connection, "connection");
        requireIds(documentId, versionId);
        Optional<ExportVersion> found = documents.readExportVersion(connection, documentId, versionId);
        if (found.isEmpty()) {
            return null;
        }
        ExportVersion version = found.get();
        Optional<PublishedTemplate> template = templates.find(connection, version.templateVersionId());
        if (template.isEmpty() || !D01.equals(template.get().documentType())) {
            return null;
        }
        Optional<VersionDecision> decision = reviews.readDecisionForVersion(connection, documentId, versionId);
        boolean approved = version.status() == DocumentVersionStatus.APPROVED;
        boolean sameVersionApproval = decision.isPresent()
                && decision.get().decision() == ReviewDecisionValue.APPROVED
                && documentId.equals(decision.get().documentId())
                && versionId.equals(decision.get().versionId());
        UUID approvedDecisionVersionId = approved && sameVersionApproval ? versionId : null;
        return new Target(new ExportTarget(documentId, versionId, approved, approvedDecisionVersionId),
                version.versionNo(), version.templateVersionId());
    }

    @Override
    public Content readApprovedContent(Connection connection, UUID documentId, UUID versionId)
            throws SQLException, ApprovedContentException {
        Objects.requireNonNull(connection, "connection");
        requireIds(documentId, versionId);
        Optional<ExportVersion> found = documents.readExportVersion(connection, documentId, versionId);
        if (found.isEmpty()) {
            throw new ApprovedContentException(ContentFailure.BODY_NOT_FOUND);
        }
        ExportVersion version = found.get();
        PublishedTemplate template = templates.find(connection, version.templateVersionId())
                .filter(value -> D01.equals(value.documentType()))
                .orElseThrow(() -> new ApprovedContentException(ContentFailure.VERSION_MISMATCH));

        Optional<VersionDecision> decision = reviews.readDecisionForVersion(connection, documentId, versionId);
        boolean sameVersionApproval = decision.isPresent()
                && decision.get().decision() == ReviewDecisionValue.APPROVED
                && documentId.equals(decision.get().documentId())
                && versionId.equals(decision.get().versionId());
        if (version.status() != DocumentVersionStatus.APPROVED || !sameVersionApproval) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }

        if (requireFrozenReviewBody) {
            // Formal path: read the body fixed in the review-submission transaction. Do not
            // rebuild sections from the version row or borrow another version/snapshot.
            JdbcReviewBodyStore.FrozenReviewBody body = reviewBodies
                    .findByVersion(connection, documentId, versionId)
                    .orElseThrow(() -> new ApprovedContentException(ContentFailure.BODY_NOT_FOUND));
            if (!documentId.equals(body.documentId())
                    || !versionId.equals(body.versionId())
                    || !version.templateVersionId().equals(body.templateVersionId())
                    || !decision.get().reviewTaskId().equals(body.reviewTaskId())
                    || !body.sections().keySet().equals(new java.util.LinkedHashSet<>(template.sections()))) {
                throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
            }
            return new Content(documentId, versionId, version.versionNo(),
                    version.templateVersionId(), body.sections());
        }

        DocumentVersion row = documents.readVersion(connection, documentId, versionId);
        if (row == null) {
            throw new ApprovedContentException(ContentFailure.BODY_NOT_FOUND);
        }
        if (!documentId.equals(row.documentId()) || !versionId.equals(row.versionId())
                || row.versionNo() != version.versionNo()
                || !version.templateVersionId().equals(row.templateVersionId())) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }

        DocumentVersion.ConfirmedSnapshot snapshot = row.currentSnapshotId() == null
                ? null
                : documents.readCurrentSnapshot(connection, documentId, versionId);
        if (row.currentSnapshotId() != null && snapshot == null) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }
        if (snapshot != null && (!documentId.equals(snapshot.documentId())
                || !versionId.equals(snapshot.versionId())
                || !version.templateVersionId().equals(snapshot.templateVersionId()))) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }

        // Manual path: the fixed same-version snapshot is exactly the version content.
        // Generation path: the pointer still holds the input snapshot whose content differs,
        // so the version row's fixed generated result is the reviewed body.
        Body reviewed = snapshot != null && sameContent(snapshot, row) ? Body.of(snapshot) : Body.of(row);
        if (reviewed.isEmpty()) {
            throw new ApprovedContentException(ContentFailure.BODY_NOT_FOUND);
        }
        Map<String, String> sections = projectSections(reviewed.elements(), template.sections());
        return new Content(documentId, versionId, version.versionNo(), version.templateVersionId(), sections);
    }

    private static Map<String, String> projectSections(ArrayNode elements, List<String> templateSections)
            throws ApprovedContentException {
        if (elements == null) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }
        Map<String, String> sections = new LinkedHashMap<>();
        for (JsonNode element : elements) {
            if (!element.isObject() || element.size() != 2) {
                throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
            }
            JsonNode section = element.get("section");
            JsonNode value = element.get("value");
            if (section == null || value == null || !section.isString() || !value.isString()) {
                throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
            }
            if (sections.putIfAbsent(section.stringValue(), value.stringValue()) != null) {
                throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
            }
        }
        if (!sections.keySet().equals(new java.util.LinkedHashSet<>(templateSections))) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }
        return sections;
    }

    private static boolean sameContent(DocumentVersion.ConfirmedSnapshot snapshot, DocumentVersion row) {
        return Objects.equals(snapshot.factText(), row.factText())
                && Objects.equals(snapshot.elements(), row.elements())
                && Objects.equals(snapshot.manualBody(), row.manualBody());
    }

    private static void requireIds(UUID documentId, UUID versionId) {
        Objects.requireNonNull(documentId, "documentId");
        Objects.requireNonNull(versionId, "versionId");
    }

    /** Internal, non-readable carrier so section projection is shared by both paths. */
    private record Body(String factText, ArrayNode elements, String manualBody) {
        static Body of(DocumentVersion row) {
            return new Body(row.factText(), row.elements(), row.manualBody());
        }

        static Body of(DocumentVersion.ConfirmedSnapshot snapshot) {
            return new Body(snapshot.factText(), snapshot.elements(), snapshot.manualBody());
        }

        boolean isEmpty() {
            return factText == null && elements == null && manualBody == null;
        }
    }
}

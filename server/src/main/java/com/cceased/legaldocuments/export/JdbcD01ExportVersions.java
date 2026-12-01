package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.ExportTarget;
import com.cceased.legaldocuments.document.DocumentVersion;
import com.cceased.legaldocuments.document.DocumentVersionStatus;
import com.cceased.legaldocuments.document.JdbcDocumentStore;
import com.cceased.legaldocuments.document.JdbcDocumentStore.ExportVersion;
import com.cceased.legaldocuments.review.JdbcReviewStore;
import com.cceased.legaldocuments.review.JdbcReviewStore.VersionDecision;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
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
 * <p>Only a confirmed snapshot bound to the exact version is accepted as the reviewed body
 * (manual direct-submit path). A body that diverges from that snapshot, or a version with an
 * active generation attempt, is refused because the produced origin is not persisted; the
 * generation-source marker is a documented gap for 陈. Text equality is never treated as proof
 * of origin, only as a divergence guard.</p>
 *
 * <p>Section keys are projected from a fixed structured {@code elements_json} shape
 * ({@code [{"section": "...", "value": "..."}]}) whose key set must equal the specified
 * published template's sections. This is a fixture-level contract pending 陈/吕 confirmation
 * of the production field/column boundary (contract §11); unprovable or lossy content is
 * refused with {@link ContentFailure#VERSION_MISMATCH} rather than guessed.</p>
 */
public final class JdbcD01ExportVersions implements D01ExportVersions {
    public static final String D01 = "D01";

    private final JdbcDocumentStore documents = new JdbcDocumentStore();
    private final JdbcReviewStore reviews = new JdbcReviewStore();
    private final TemplatePublicationStore publications;

    public JdbcD01ExportVersions(TemplatePublicationStore publications) {
        this.publications = Objects.requireNonNull(publications, "publications");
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
        Optional<Publication> template = publications.find(connection, version.templateVersionId());
        if (template.isEmpty() || !D01.equals(template.get().configuration().documentType())) {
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
        Publication publication = publications.find(connection, version.templateVersionId())
                .filter(value -> version.templateVersionId().equals(value.templateVersionId()))
                .filter(value -> D01.equals(value.configuration().documentType()))
                .orElseThrow(() -> new ApprovedContentException(ContentFailure.VERSION_MISMATCH));
        List<String> templateSections = publication.configuration().sections();
        if (templateSections == null || templateSections.isEmpty()
                || templateSections.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }

        Optional<VersionDecision> decision = reviews.readDecisionForVersion(connection, documentId, versionId);
        boolean sameVersionApproval = decision.isPresent()
                && decision.get().decision() == ReviewDecisionValue.APPROVED
                && documentId.equals(decision.get().documentId())
                && versionId.equals(decision.get().versionId());
        if (version.status() != DocumentVersionStatus.APPROVED || !sameVersionApproval) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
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

        if (row.currentSnapshotId() == null) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }
        DocumentVersion.ConfirmedSnapshot snapshot =
                documents.readCurrentSnapshot(connection, documentId, versionId);
        if (snapshot == null) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }
        if (!documentId.equals(snapshot.documentId()) || !versionId.equals(snapshot.versionId())
                || !version.templateVersionId().equals(snapshot.templateVersionId())) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }
        // A generated body has no persisted origin marker yet (handoff to 陈). Refuse an active
        // generation and any body that diverges from its confirmed snapshot instead of guessing.
        if (row.hasActiveGeneration() || !sameContent(snapshot, row)) {
            throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
        }
        Body reviewed = Body.of(snapshot);
        if (reviewed.isEmpty()) {
            throw new ApprovedContentException(ContentFailure.BODY_NOT_FOUND);
        }
        Map<String, String> sections = projectSections(reviewed.elements(), templateSections);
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

    /** Internal, non-readable carrier for the snapshot-backed section projection. */
    private record Body(String factText, ArrayNode elements, String manualBody) {
        static Body of(DocumentVersion.ConfirmedSnapshot snapshot) {
            return new Body(snapshot.factText(), snapshot.elements(), snapshot.manualBody());
        }

        boolean isEmpty() {
            return factText == null && elements == null && manualBody == null;
        }
    }
}

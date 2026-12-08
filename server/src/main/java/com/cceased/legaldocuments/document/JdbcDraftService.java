package com.cceased.legaldocuments.document;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Calendar;
import java.util.TimeZone;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import com.cceased.legaldocuments.administration.JdbcGrantAdministration;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Operation;
import com.cceased.legaldocuments.auth.JdbcAccountLocks;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.review.JdbcReviewBodyStore;
import com.cceased.legaldocuments.review.JdbcReviewStore;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.review.ReviewerEligibility;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;

import static com.cceased.legaldocuments.document.DocumentCommandException.Code;

/**
 * T12-D01: D01 draft save/read, revision-based optimistic concurrency and immutable
 * confirmation snapshots (SPEC-02/03/08; AC02/03/08; D-22).
 *
 * <p>Each command owns one short transaction. It re-authenticates and re-checks current
 * VIEW/EDIT permission, version ownership, state, active generation and {@code expectedRevision}
 * while holding the DOCUMENT and DOCUMENT_VERSION locks. A failed command rolls back so the
 * previous content and confirmation pointer are never partially overwritten.</p>
 *
 * <p>SQL/Knox: this class does not open HTTP routes and does not write Flyway migrations. The
 * shared business schema and real MySQL verification are handed to 马 for T07-D01.</p>
 */
public final class JdbcDraftService {
    private final JdbcSessionService.Connections connections;
    private final JdbcSessionService sessions;
    private final JdbcDocumentAuthorization authorization;
    private final JdbcDocumentStore store = new JdbcDocumentStore();
    private final TemplateBinding templates;
    private final JdbcReviewBodyStore reviewBodies;
    private final DraftPatchMerger merger = new DraftPatchMerger();
    private final Clock clock;
    private final DefaultReviewer defaultReviewer;
    private final UUID documentAdministrator;
    private final ReviewerEligibility reviewerEligibility;

    record DefaultReviewer(UUID creator, UUID reviewer) {
        DefaultReviewer {
            if (creator.equals(reviewer)) throw new IllegalArgumentException("Default reviewer must be distinct");
        }
    }

    public JdbcDraftService(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                            JdbcDocumentAuthorization.RoleMapping roles,
                            TemplateBinding templates, Clock clock) {
        this(connections, sessions, roles, templates, clock, null);
    }

    JdbcDraftService(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                     JdbcDocumentAuthorization.RoleMapping roles, TemplateBinding templates, Clock clock,
                     JdbcReviewBodyStore reviewBodies) {
        this(connections, sessions, roles, templates, clock, reviewBodies, null);
    }

    JdbcDraftService(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                     JdbcDocumentAuthorization.RoleMapping roles, TemplateBinding templates, Clock clock,
                     JdbcReviewBodyStore reviewBodies, DefaultReviewer defaultReviewer) {
        this(connections, sessions, roles, templates, clock, reviewBodies, defaultReviewer, null);
    }

    JdbcDraftService(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                     JdbcDocumentAuthorization.RoleMapping roles, TemplateBinding templates, Clock clock,
                     JdbcReviewBodyStore reviewBodies, DefaultReviewer defaultReviewer, UUID documentAdministrator) {
        this.connections = Objects.requireNonNull(connections, "connections");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.authorization = new JdbcDocumentAuthorization(sessions, Objects.requireNonNull(roles, "roles"));
        this.templates = Objects.requireNonNull(templates, "templates");
        this.reviewBodies = reviewBodies;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.defaultReviewer = defaultReviewer;
        this.documentAdministrator = documentAdministrator;
        this.reviewerEligibility = new ReviewerEligibility(roles);
    }

    public record CreatedDocument(UUID documentId, UUID versionId, int versionNo,
                                  DocumentVersionStatus status, long revision, String title, Instant createdAt) {
        @Override
        public String toString() {
            return "CreatedDocument[documentId=" + documentId + ", versionId=" + versionId
                    + ", versionNo=" + versionNo + ", status=" + status + ", revision=" + revision + "]";
        }
    }

    public record SaveResult(UUID versionId, DocumentVersionStatus status, long revision,
                             boolean contentChanged) {
        @Override
        public String toString() {
            return "SaveResult[versionId=" + versionId + ", status=" + status
                    + ", revision=" + revision + ", contentChanged=" + contentChanged + "]";
        }
    }

    public record ConfirmationResult(UUID snapshotId, DocumentVersionStatus status, long revision) {
        @Override
        public String toString() {
            return "ConfirmationResult[snapshotId=" + snapshotId + ", status=" + status
                    + ", revision=" + revision + "]";
        }
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record FormField(String code, boolean required, String label, String hint,
                            String group, List<String> options) {}

    public record FormFields(UUID templateVersionId, List<FormField> fields) {}

    /** D-22: DOCUMENT, the first DRAFT version and the creator's four grants commit together. */
    public CreatedDocument createDocument(String token, UUID templateVersionId) {
        return createDocument(token, templateVersionId, null);
    }

    public CreatedDocument createDocument(String token, UUID templateVersionId, String requestedTitle) {
        String title = normalizeTitle(requestedTitle);
        if (templateVersionId == null) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        return inTransaction(connection -> {
            JdbcAccountLocks.lockNewDocumentParticipants(connection, token, documentAdministrator,
                    defaultReviewer == null ? null : defaultReviewer.creator(),
                    defaultReviewer == null ? null : defaultReviewer.reviewer());
            JdbcSessionService.Principal creator = sessions.authenticate(connection, token);
            if (!authorization.mayCreate(connection, token)) {
                throw new DocumentCommandException(Code.ACTION_FORBIDDEN, "Action forbidden");
            }
            if (!templates.isPublishedAndApplicable(connection, templateVersionId)) {
                throw new DocumentCommandException(Code.TEMPLATE_NOT_APPLICABLE, "Template not applicable");
            }
            boolean grantDefaultReview = defaultReviewer != null && defaultReviewer.creator().equals(creator.userId())
                    && reviewerEligibility.enabledReviewerForInitialGrant(connection, defaultReviewer.reviewer());
            CreatedDocument draft = insertDraft(connection, token, creator.userId(), templateVersionId, title);
            if (grantDefaultReview) {
                JdbcGrantAdministration.insertInitialReviewGrants(connection, creator.userId(), draft.documentId(),
                        defaultReviewer.reviewer(), draft.createdAt());
            }
            grantAdministrator(connection, creator.userId(), draft);
            return draft;
        });
    }

    private void grantAdministrator(Connection connection, UUID creator, CreatedDocument draft) throws SQLException {
        if (documentAdministrator != null) {
            JdbcGrantAdministration.insertInitialAdministratorGrants(connection, creator, draft.documentId(),
                    documentAdministrator, draft.createdAt());
        }
    }

    private static String normalizeTitle(String input) {
        if (input == null) return null;
        String title = input.strip();
        if (title.isEmpty()) return null;
        if (title.codePointCount(0, title.length()) > 80 || title.codePoints().anyMatch(Character::isISOControl)) {
            throw D01Http.invalid();
        }
        return title;
    }

    private CreatedDocument insertDraft(Connection connection, String token, UUID creator, UUID templateVersionId,
                                        String title)
            throws SQLException {
        UUID documentId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        Instant createdAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        store.insertDocument(connection, documentId, creator, title, createdAt);
        store.insertFirstVersion(connection, versionId, documentId, templateVersionId);
        authorization.insertInitialCreatorGrants(connection, token, documentId);
        return new CreatedDocument(documentId, versionId, 1, DocumentVersionStatus.DRAFT, 0L, title, createdAt);
    }

    public CreatedDocument copyToCourtDraft(String token, UUID sourceDocument, UUID sourceVersion,
                                             UUID targetTemplate, String key) {
        return copyToCourtDraft(token, sourceDocument, sourceVersion, targetTemplate, key, null);
    }

    public CreatedDocument copyToCourtDraft(String token, UUID sourceDocument, UUID sourceVersion,
                                            UUID targetTemplate, String key, Long expectedRevision) {
        String keyDigest = copyKeyDigest(key);
        return inTransaction(connection -> {
            // Lock both accounts before the idempotency lookup and the source document locks.
            JdbcAccountLocks.lockNewDocumentParticipants(connection, token, documentAdministrator, null, null);
            var creator = sessions.authenticate(connection, token);
            if (!authorization.mayCreate(connection, token)) {
                throw new DocumentCommandException(Code.ACTION_FORBIDDEN, "Action forbidden");
            }
            requireAllowed(authorization.authorize(connection, token, sourceDocument, Operation.VIEW, null));
            if (expectedRevision != null) {
                requireAllowed(authorization.authorize(connection, token, sourceDocument, Operation.EDIT, null));
            }
            try (var select = connection.prepareStatement("""
                    SELECT s.source_document_id,s.source_version_id,s.target_template_id,s.target_document_id,
                           s.target_version_id,d.title,d.created_at,s.source_revision
                    FROM D01_COURT_DRAFT_SOURCE s JOIN DOCUMENT d ON d.id=s.target_document_id
                    WHERE s.creator_id=? AND s.key_digest=? FOR UPDATE
                    """)) {
                select.setString(1, creator.userId().toString());
                select.setString(2, keyDigest);
                try (var row = select.executeQuery()) {
                    if (row.next()) {
                        if (!sourceDocument.toString().equals(row.getString(1))
                                || !sourceVersion.toString().equals(row.getString(2))
                                || !targetTemplate.toString().equals(row.getString(3))
                                || !Objects.equals(expectedRevision, row.getObject(8, Long.class))) {
                            throw new DocumentCommandException(Code.IDEMPOTENCY_KEY_REUSED, "Idempotency key reused");
                        }
                        UUID target = UUID.fromString(row.getString(4));
                        requireAllowed(authorization.authorize(connection, token, target, Operation.VIEW, null));
                        return new CreatedDocument(target, UUID.fromString(row.getString(5)), 1,
                                DocumentVersionStatus.DRAFT, expectedRevision == null ? 0L : 1L, row.getString(6),
                                row.getTimestamp(7, Calendar.getInstance(TimeZone.getTimeZone("UTC"))).toInstant());
                    }
                }
            }
            var template = templates.find(connection, targetTemplate).orElseThrow(() ->
                    new DocumentCommandException(Code.TEMPLATE_NOT_APPLICABLE, "Template not applicable"));
            if (!templates.isPublishedAndApplicable(connection, targetTemplate)
                    || template.layout() == null || template.layout().courtForm() == null) {
                throw new DocumentCommandException(Code.TEMPLATE_NOT_APPLICABLE, "Template not applicable");
            }
            DocumentVersion source = null;
            if (expectedRevision == null) {
                readApprovedLegacyBody(connection, sourceDocument, sourceVersion);
            } else {
                source = lockCompactCopySource(connection, sourceDocument, sourceVersion, expectedRevision, template);
            }
            CreatedDocument draft = insertDraft(connection, token, creator.userId(), targetTemplate, null);
            grantAdministrator(connection, creator.userId(), draft);
            if (source != null) {
                store.updateDraft(connection, draft.versionId(), source.factText(), source.elements(), null,
                        DocumentVersionStatus.DRAFT, null, 1L);
                draft = new CreatedDocument(draft.documentId(), draft.versionId(), 1,
                        DocumentVersionStatus.DRAFT, 1L, draft.title(), draft.createdAt());
            }
            try (var insert = connection.prepareStatement("""
                    INSERT INTO D01_COURT_DRAFT_SOURCE
                        (creator_id,key_digest,source_document_id,source_version_id,
                         target_template_id,target_document_id,target_version_id,source_revision)
                    VALUES (?,?,?,?,?,?,?,?)
                    """)) {
                insert.setString(1, creator.userId().toString());
                insert.setString(2, keyDigest);
                insert.setString(3, sourceDocument.toString());
                insert.setString(4, sourceVersion.toString());
                insert.setString(5, targetTemplate.toString());
                insert.setString(6, draft.documentId().toString());
                insert.setString(7, draft.versionId().toString());
                insert.setObject(8, expectedRevision, java.sql.Types.BIGINT);
                insert.executeUpdate();
            }
            return draft;
        });
    }

    private DocumentVersion lockCompactCopySource(Connection connection, UUID documentId, UUID versionId,
                                                 long expectedRevision, TemplateConfiguration target) throws SQLException {
        var source = store.lockVersion(connection, documentId, versionId);
        if (source == null) throw notFound();
        if (source.revision() != expectedRevision) throw conflict();
        if (!source.status().editable() || source.hasActiveGeneration()) {
            throw new DocumentCommandException(Code.ILLEGAL_STATE, "An editable source draft is required");
        }
        var original = templates.find(connection, source.templateVersionId()).orElseThrow(JdbcDraftService::notFound);
        if (!D01CourtContent.isCompact(target) || !"D01".equals(original.documentType())
                || original.layout() == null || original.layout().courtForm() == null || D01CourtContent.isCompact(original)
                || !original.templateId().equals(target.templateId()) || original.versionNo() >= target.versionNo()) {
            throw new DocumentCommandException(Code.TEMPLATE_NOT_APPLICABLE, "Template not applicable");
        }
        if (!D01CourtContent.issues(target, source.elements(), false).isEmpty()) {
            throw new DocumentCommandException(Code.VALIDATION_FAILED, "Source fields do not match the compact template");
        }
        return source;
    }

    public record CourtDraftSource(UUID versionId, int versionNo, String body) {
        @Override
        public String toString() {
            return "CourtDraftSource[versionId=" + versionId + ", versionNo=" + versionNo + "]";
        }
    }

    public CourtDraftSource courtDraftSource(String token, UUID documentId, UUID versionId) {
        return inTransaction(connection -> {
            sessions.authenticate(connection, token);
            UUID sourceDocument;
            UUID sourceVersion;
            try (var select = connection.prepareStatement("""
                    SELECT source_document_id,source_version_id FROM D01_COURT_DRAFT_SOURCE
                    WHERE target_document_id=? AND target_version_id=? AND source_revision IS NULL
                    """)) {
                select.setString(1, documentId.toString());
                select.setString(2, versionId.toString());
                try (var row = select.executeQuery()) {
                    if (!row.next()) throw notFound();
                    sourceDocument = UUID.fromString(row.getString(1));
                    sourceVersion = UUID.fromString(row.getString(2));
                }
            }
            // Copy and readback both lock the legacy source before the court draft.
            if (authorization.authorize(connection, token, sourceDocument, Operation.VIEW, null) != Decision.ALLOW
                    || authorization.authorize(connection, token, documentId, Operation.VIEW, null) != Decision.ALLOW) {
                throw notFound();
            }
            return readApprovedLegacyBody(connection, sourceDocument, sourceVersion);
        });
    }

    private CourtDraftSource readApprovedLegacyBody(Connection connection, UUID documentId, UUID versionId)
            throws SQLException {
        var source = store.readExportVersion(connection, documentId, versionId)
                .orElseThrow(JdbcDraftService::notFound);
        var template = templates.find(connection, source.templateVersionId())
                .orElseThrow(JdbcDraftService::notFound);
        var decision = new JdbcReviewStore().readDecisionForVersion(connection, documentId, versionId);
        if (!"D01".equals(template.documentType()) || source.status() != DocumentVersionStatus.APPROVED || decision.isEmpty()
                || decision.get().decision() != ReviewDecisionValue.APPROVED || template.layout().courtForm() != null) {
            throw new DocumentCommandException(Code.ILLEGAL_STATE, "Source is not an approved legacy version");
        }
        var frozen = (reviewBodies == null ? new JdbcReviewBodyStore() : reviewBodies)
                .findByVersion(connection, documentId, versionId)
                .orElseThrow(() -> new DocumentCommandException(Code.ILLEGAL_STATE, "Approved source body unavailable"));
        if (!source.templateVersionId().equals(frozen.templateVersionId())
                || !decision.get().reviewTaskId().equals(frozen.reviewTaskId())) {
            throw new DocumentCommandException(Code.ILLEGAL_STATE, "Approved source body unavailable");
        }
        return new CourtDraftSource(versionId, source.versionNo(),
                D01ReviewedContent.fromValues(template, frozen.values()).body());
    }

    private static String copyKeyDigest(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    public record DerivedVersion(UUID versionId, int versionNo, long revision) {}

    public DerivedVersion derive(String token, UUID documentId, UUID sourceId, long expectedRevision) {
        return inTransaction(connection -> {
            // The document authorization lock serializes new revisions for this document.
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.EDIT, null));
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.VIEW, null));
            var source = store.lockVersion(connection, documentId, sourceId);
            if (source == null) throw notFound();
            if (source.revision() != expectedRevision) throw conflict();
            if (!source.status().terminal()) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "A decided version is required");
            }
            UUID latest = store.latestVersion(connection, documentId);
            if (!sourceId.equals(latest)) {
                var existing = store.lockVersion(connection, documentId, latest);
                if (sourceId.equals(existing.parentVersionId()) && existing.status().editable()) {
                    return new DerivedVersion(existing.versionId(), existing.versionNo(), existing.revision());
                }
                throw conflict();
            }
            var snapshot = source.currentSnapshotId() == null ? null
                    : store.readCurrentSnapshot(connection, documentId, sourceId);
            if (source.currentSnapshotId() != null && snapshot == null) throw conflict();
            UUID id = UUID.randomUUID();
            store.insertRevision(connection, id, source, snapshot);
            return new DerivedVersion(id, source.versionNo() + 1, 0);
        });
    }

    /** Applies a parsed PATCH. Omitted fields stay unchanged; elements replace the whole set. */
    public SaveResult saveDraft(String token, UUID documentId, UUID versionId,
                                DraftPatchParser.ParsedPatch parsed) {
        Objects.requireNonNull(parsed, "parsed");
        DraftPatchMerger.DraftPatch patch = parsed.patch();
        if (parsed.draftSections() == null && !patch.factText().present()
                && !patch.elements().present() && !patch.manualBody().present()) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        return inTransaction(connection -> {
            sessions.authenticate(connection, token);
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.EDIT, null));
            DocumentVersion current = store.lockVersion(connection, documentId, versionId);
            if (current == null) {
                throw notFound();
            }
            if (current.hasActiveGeneration()) {
                throw new DocumentCommandException(Code.ACTIVE_TASK_EXISTS, "An active generation task exists");
            }
            if (!current.status().editable()) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "Version is not editable");
            }
            if (current.revision() != parsed.expectedRevision()) {
                throw conflict();
            }
            if (parsed.draftSections() != null) {
                if (current.status() != DocumentVersionStatus.CONFIRMED
                        || !parsed.draftSnapshotId().equals(current.currentSnapshotId())) {
                    throw new DocumentCommandException(Code.ILLEGAL_STATE, "Current confirmation required");
                }
                var template = templates.find(connection, current.templateVersionId()).orElseThrow(JdbcDraftService::notFound);
                String key = DraftSections.narrativeKey(template);
                if (key == null || parsed.draftSections().size() != 1
                        || !DraftSections.validText(parsed.draftSections().path(key))) {
                    throw new DocumentCommandException(Code.VALIDATION_FAILED, "Draft sections are invalid");
                }
                if (template.layout().courtForm() != null) {
                    DraftSections.apply(template, D01CourtContent.freeze(template, current.elements()), parsed.draftSections());
                }
                long revision = current.revision() + 1;
                store.saveDraftSections(connection, versionId, parsed.draftSections());
                store.updateState(connection, versionId, current.status(), revision);
                return new SaveResult(versionId, current.status(), revision, true);
            }
            requireManualBodyAllowed(connection, current, patch);

            DraftPatchMerger.MergeResult merged = merger.merge(current.content(), patch);
            if (patch.elements().present()) {
                var template = templates.find(connection, current.templateVersionId());
                if (template.isPresent() && template.get().layout() != null
                        && template.get().layout().courtForm() != null) {
                    var issues = D01CourtContent.issues(template.get(), merged.draft().elements(), false);
                    if (!issues.isEmpty()) {
                        throw new DocumentCommandException(Code.VALIDATION_FAILED,
                                D01CourtContent.draftIssueMessage(template.get(), issues));
                    }
                }
            }
            DocumentVersionStatus status = merged.contentChanged() ? DocumentVersionStatus.DRAFT : current.status();
            UUID snapshotId = merged.contentChanged() ? null : current.currentSnapshotId();
            long revision = current.revision() + 1;
            store.updateDraft(connection, versionId, merged.draft().factText(), merged.draft().elements(),
                    merged.draft().manualBody(), status, snapshotId, revision);
            if (merged.contentChanged() && current.draftSections() != null) {
                store.saveDraftSections(connection, versionId, null);
            }
            return new SaveResult(versionId, status, revision, merged.contentChanged());
        });
    }

    public FormFields formFields(String token, UUID documentId, UUID versionId) {
        return inTransaction(connection -> {
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.EDIT, null));
            var version = store.readVersion(connection, documentId, versionId);
            if (version == null) throw notFound();
            var template = templates.find(connection, version.templateVersionId()).orElseThrow(() ->
                    new DocumentCommandException(Code.TEMPLATE_NOT_APPLICABLE, "Template not applicable"));
            boolean contractLayout = template.layout() != null && template.layout().contractDocxSha256() != null;
            return new FormFields(version.templateVersionId(), template.fields().stream()
                    .map(field -> new FormField(field.key(), field.required(),
                            contractLayout ? template.layout().headings().get(field.key()) : null, field.hint(),
                            field.group(), field.options()))
                    .toList());
        });
    }

    public record CourtFields(List<CourtField> fields, List<D01CourtContent.Input> inputs) {}

    public CourtFields courtFormFields(String token, UUID documentId, UUID versionId) {
        return inTransaction(connection -> {
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.VIEW, null));
            var version = store.readVersion(connection, documentId, versionId);
            if (version == null) throw notFound();
            var template = templates.find(connection, version.templateVersionId()).orElseThrow(JdbcDraftService::notFound);
            var layout = template.layout();
            if (layout == null || layout.courtForm() == null) return new CourtFields(List.of(), List.of());
            return new CourtFields(layout.courtForm().fields(), version.status().editable()
                    ? D01CourtContent.draftInputs(template, version.elements()) : List.of());
        });
    }

    public DocumentVersion.View readVersion(String token, UUID documentId, UUID versionId) {
        return inTransaction(connection -> {
            sessions.authenticate(connection, token);
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.VIEW, null));
            DocumentVersion version = store.readVersion(connection, documentId, versionId);
            if (version == null) {
                throw notFound();
            }
            var view = DocumentVersion.View.of(version);
            var configuration = templates.find(connection, version.templateVersionId());
            if (configuration.isPresent() && configuration.get().layout() != null
                    && configuration.get().layout().courtForm() != null) view = view.asCourtForm();
            if (reviewBodies == null || version.status().editable()) return view;
            var frozen = reviewBodies.findByVersion(connection, documentId, versionId).orElse(null);
            if (frozen == null) return view; // Historical rows predate V6.
            if (!version.templateVersionId().equals(frozen.templateVersionId())) {
                throw new SQLException("Frozen body template differs from version");
            }
            var template = configuration.orElseThrow(
                    () -> new SQLException("Frozen body template is unavailable"));
            return view.withReviewedContent(D01ReviewedContent.fromValues(template, frozen.values()), frozen.reviewTaskId());
        });
    }

    public List<String> validate(String token, UUID documentId, UUID versionId, long expectedRevision) {
        return inTransaction(connection -> {
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.EDIT, null));
            DocumentVersion version = store.readVersion(connection, documentId, versionId);
            if (version == null) throw notFound();
            if (version.revision() != expectedRevision) throw conflict();
            return List.copyOf(templates.validateContent(connection, version.templateVersionId(), version.content()));
        });
    }

    /** Confirms the current saved DRAFT; snapshot, pointer, status and revision commit together. */
    public ConfirmationResult confirm(String token, UUID documentId, UUID versionId, long expectedRevision) {
        if (expectedRevision < 0) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        return inTransaction(connection -> {
            JdbcSessionService.Principal confirmer = sessions.authenticate(connection, token);
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.EDIT, null));
            DocumentVersion current = store.lockVersion(connection, documentId, versionId);
            if (current == null) {
                throw notFound();
            }
            if (current.revision() != expectedRevision) {
                throw conflict();
            }
            if (current.hasActiveGeneration()) {
                throw new DocumentCommandException(Code.ACTIVE_TASK_EXISTS, "An active generation task exists");
            }
            if (current.status() != DocumentVersionStatus.DRAFT) {
                throw new DocumentCommandException(Code.ILLEGAL_STATE, "Version is not a draft");
            }
            List<String> issues = templates.validateContent(connection, current.templateVersionId(), current.content());
            if (issues != null && !issues.isEmpty()) {
                throw new DocumentCommandException(Code.VALIDATION_FAILED,
                        "Content does not satisfy the bound template");
            }

            String digest = DocumentContentDigest.compute(current.templateVersionId(), current.factText(),
                    current.elements(), current.manualBody());
            DocumentVersion.ConfirmedSnapshot snapshot = new DocumentVersion.ConfirmedSnapshot(
                    UUID.randomUUID(), documentId, versionId, current.revision(), current.factText(),
                    current.elements(), current.manualBody(), current.templateVersionId(), digest,
                    confirmer.userId(), clock.instant());
            store.insertSnapshot(connection, snapshot);
            long revision = current.revision() + 1;
            store.updateDraft(connection, versionId, current.factText(), current.elements(), current.manualBody(),
                    DocumentVersionStatus.CONFIRMED, snapshot.snapshotId(), revision);
            return new ConfirmationResult(snapshot.snapshotId(), DocumentVersionStatus.CONFIRMED, revision);
        });
    }

    /** Read-only access to a historical snapshot; requires current VIEW of the document. */
    public DocumentVersion.ConfirmedSnapshot readSnapshot(String token, UUID documentId, UUID versionId,
                                                          UUID snapshotId) {
        if (snapshotId == null) {
            throw new DocumentCommandException(Code.INVALID_REQUEST, "Invalid request");
        }
        return inTransaction(connection -> {
            sessions.authenticate(connection, token);
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.VIEW, null));
            DocumentVersion.ConfirmedSnapshot snapshot = store.readSnapshot(connection, documentId, versionId,
                    snapshotId);
            if (snapshot == null) {
                throw notFound();
            }
            return snapshot;
        });
    }

    public DocumentVersion.ConfirmedSnapshot readCurrentSnapshot(String token, UUID documentId, UUID versionId) {
        return inTransaction(connection -> {
            sessions.authenticate(connection, token);
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.VIEW, null));
            DocumentVersion.ConfirmedSnapshot snapshot = store.readCurrentSnapshot(connection, documentId, versionId);
            if (snapshot == null) {
                throw notFound();
            }
            return snapshot;
        });
    }

    private void requireManualBodyAllowed(Connection connection, DocumentVersion current,
                                          DraftPatchMerger.DraftPatch patch) throws SQLException {
        if (!patch.manualBody().present()) {
            return;
        }
        if (current.parentVersionId() == null) {
            throw new DocumentCommandException(Code.INVALID_REQUEST,
                    "manualBody is only accepted for a draft derived from a terminal version");
        }
        DocumentVersionStatus parent = store.parentStatus(connection, current.documentId(),
                current.parentVersionId());
        if (parent == null || !parent.terminal()) {
            throw new DocumentCommandException(Code.INVALID_REQUEST,
                    "manualBody is only accepted for a draft derived from a terminal version");
        }
    }

    private static void requireAllowed(Decision decision) {
        switch (decision) {
            case ALLOW -> {
            }
            case UNAUTHENTICATED -> throw new DocumentCommandException(Code.UNAUTHENTICATED, "Authentication required");
            case NOT_FOUND -> throw notFound();
            case ACTION_FORBIDDEN -> throw new DocumentCommandException(Code.ACTION_FORBIDDEN, "Action forbidden");
            case ILLEGAL_STATE -> throw new DocumentCommandException(Code.ILLEGAL_STATE, "Illegal state");
        }
    }

    private static DocumentCommandException notFound() {
        return new DocumentCommandException(Code.NOT_FOUND, "Resource not found");
    }

    private static DocumentCommandException conflict() {
        return new DocumentCommandException(Code.REVISION_CONFLICT, "Revision conflict");
    }

    @FunctionalInterface
    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private <T> T inTransaction(Work<T> work) {
        Connection connection = null;
        try {
            connection = connections.open();
            connection.setAutoCommit(false);
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (DocumentCommandException ex) {
                rollback(connection);
                throw ex;
            } catch (JdbcSessionService.Rejected ex) {
                rollback(connection);
                throw new DocumentCommandException(Code.UNAUTHENTICATED, "Authentication required");
            } catch (JdbcSessionService.Unavailable ex) {
                rollback(connection);
                throw new DocumentCommandException(Code.SERVICE_UNAVAILABLE, "Authentication service unavailable");
            } catch (JdbcDocumentAuthorization.Forbidden ex) {
                rollback(connection);
                throw new DocumentCommandException(Code.ACTION_FORBIDDEN, "Action forbidden");
            } catch (SQLException ex) {
                rollback(connection);
                throw new DocumentCommandException(Code.INTERNAL_ERROR, "Request failed");
            } catch (RuntimeException ex) {
                rollback(connection);
                throw ex;
            }
        } catch (SQLException ex) {
            throw new DocumentCommandException(Code.SERVICE_UNAVAILABLE, "Service unavailable");
        } finally {
            close(connection);
        }
    }

    private static void rollback(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // The original failure is reported; a rollback failure cannot turn into success.
        }
    }

    private static void close(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // Closing a failed connection has no success semantics.
        }
    }
}

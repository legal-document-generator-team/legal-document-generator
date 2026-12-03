package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.review.JdbcReviewBodyStore;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtForm;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class D01CourtDraftCopyTest {
    @Test
    void copiesOneExactApprovedVersionIdempotentlyAndRechecksBothViewGrants() throws Exception {
        try (var db = new SyntheticDatabase()) {
            db.execute("""
                    CREATE TABLE D01_COURT_DRAFT_SOURCE (
                        creator_id VARCHAR(36), key_digest VARCHAR(64),
                        source_document_id VARCHAR(36), source_version_id VARCHAR(36),
                        target_template_id VARCHAR(36), target_document_id VARCHAR(36) UNIQUE,
                        target_version_id VARCHAR(36), PRIMARY KEY(creator_id,key_digest)
                    )
                    """);
            UUID legacy = UUID.randomUUID();
            UUID court = UUID.randomUUID();
            var format = new CourtForm("1".repeat(64), List.of("{{facts.evidenceList}}"),
                    List.of(new CourtField("facts.evidenceList", "证据清单", CourtFieldType.TEXT,
                                    false, List.of(), null, null),
                            new CourtField("facts.amount", "虚构借款金额", CourtFieldType.AMOUNT,
                                    false, List.of(), null, null)));
            var binding = new TestBinding(legacy, court, Map.of(
                    legacy, template("synthetic-legacy", null), court, template("synthetic-court", format)));
            var bodies = new JdbcReviewBodyStore();
            var drafts = new JdbcDraftService(db::open, db.sessions, db.roles, binding, db.clock, bodies);
            UUID doc = db.newDocument();
            db.grant(doc, db.user, "VIEW");
            UUID v1 = legacyVersion(db, legacy, doc, null, 1, DocumentVersionStatus.APPROVED);
            UUID v2 = legacyVersion(db, legacy, doc, v1, 2, DocumentVersionStatus.DRAFT);
            var reviewer = db.newUser("copy-reviewer");
            UUID task = db.insertDecision(v1, ReviewDecisionValue.APPROVED, null, reviewer);
            try (Connection c = db.open()) {
                c.setAutoCommit(false);
                bodies.insert(c, UUID.randomUUID(), doc, v1, task, legacy, 1,
                        Map.of("facts", "前一版已经审核的虚构事实"), db.clock.instant());
                c.commit();
            }
            String token = db.login();
            assertEquals(DocumentCommandException.Code.ILLEGAL_STATE, assertThrows(DocumentCommandException.class,
                    () -> drafts.copyToCourtDraft(token, doc, v2, court, "unapproved")).code());
            var created = drafts.copyToCourtDraft(token, doc, v1, court, "copy-v1");
            try (var pool = Executors.newFixedThreadPool(2)) {
                var first = pool.submit(() -> drafts.copyToCourtDraft(token, doc, v1, court, "concurrent"));
                var second = pool.submit(() -> drafts.copyToCourtDraft(token, doc, v1, court, "concurrent"));
                assertEquals(first.get(), second.get());
            }
            assertEquals(created, drafts.copyToCourtDraft(token, doc, v1, court, "copy-v1"));
            assertEquals(DocumentCommandException.Code.IDEMPOTENCY_KEY_REUSED,
                    assertThrows(DocumentCommandException.class,
                            () -> drafts.copyToCourtDraft(token, doc, v2, court, "copy-v1")).code());
            assertEquals(1, drafts.courtDraftSource(token, created.documentId(), created.versionId()).versionNo());
            assertTrue(drafts.courtDraftSource(token, created.documentId(), created.versionId()).body().contains("前一版"));
            var opened = drafts.readVersion(token, created.documentId(), created.versionId());
            assertTrue(opened.courtForm());
            assertEquals(court, opened.templateVersionId());
            assertNull(opened.elements());
            assertEquals(DocumentVersionStatus.DRAFT, opened.status());
            drafts.saveDraft(token, created.documentId(), created.versionId(), DraftPatchParser.parse("""
                    {"expectedRevision":0,"elements":[{"code":"facts","source":{"kind":"MANUAL"},
                    "value":{"amount":9007199254740993.17}}]}
                    """));
            assertEquals(List.of(new D01CourtContent.Input("facts.amount", "9007199254740993.17")),
                    drafts.courtFormFields(token, created.documentId(), created.versionId()).inputs());
            db.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE document_id='" + doc + "' AND action='VIEW'");
            assertEquals(DocumentCommandException.Code.NOT_FOUND, assertThrows(DocumentCommandException.class,
                    () -> drafts.courtDraftSource(token, created.documentId(), created.versionId())).code());
        }
    }

    private static UUID legacyVersion(SyntheticDatabase db, UUID template, UUID document, UUID parent,
                                      int number, DocumentVersionStatus status) throws Exception {
        return db.insertVersion(new SyntheticDatabase.VersionSpec(document, number, status, 1, template,
                parent, null, null, "未审核的虚构事实", null, null));
    }

    private static TemplateConfiguration template(String key, CourtForm form) {
        return new TemplateConfiguration(key, "D01", 1, "虚构来源", "虚构用途", List.of(), List.of("facts"),
                new TemplateConfiguration.Layout("虚构标题", Map.of("facts", "事实与理由"), form));
    }

    private record TestBinding(UUID legacy, UUID court, Map<UUID, TemplateConfiguration> templates)
            implements TemplateBinding {
        @Override public boolean isPublishedAndApplicable(UUID id) { return court.equals(id) || legacy.equals(id); }
        @Override public Optional<TemplateConfiguration> find(Connection connection, UUID id) {
            return Optional.ofNullable(templates.get(id));
        }
        @Override public List<String> validateContent(UUID id, DraftPatchMerger.DraftContent content) {
            return List.of();
        }
    }
}

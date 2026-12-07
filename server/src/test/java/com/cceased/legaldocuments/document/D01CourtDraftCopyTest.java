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
    void rejectedCourtDraftSaveNamesTheFieldWithoutEchoingTheInput() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID version = UUID.randomUUID();
            var date = new CourtField("claims.principal.asOfDate", "本金计算截止日期", CourtFieldType.DATE,
                    true, List.of(), null, null);
            var amount = new CourtField("claims.interest.amount", "利息", CourtFieldType.AMOUNT,
                    false, List.of(), null, null);
            var drafts = new JdbcDraftService(db::open, db.sessions, db.roles,
                    new TestBinding(version, version, Map.of(version, compactCopyConfig(3, List.of(date, amount)))),
                    db.clock);
            String token = db.login();
            var created = drafts.createDocument(token, version);
            var failure = assertThrows(DocumentCommandException.class, () -> drafts.saveDraft(
                    token, created.documentId(), created.versionId(), DraftPatchParser.parse("""
                    {"expectedRevision":0,"elements":[{"code":"claims","value":{"principal":{"asOfDate":"2026-12-1"}},
                     "source":{"kind":"MANUAL"}}]}
                    """)));
            assertEquals(DocumentCommandException.Code.VALIDATION_FAILED, failure.code());
            assertEquals("草稿未保存，请核对：本金计算截止日期。", failure.getMessage());
            assertEquals(0, drafts.readVersion(token, created.documentId(), created.versionId()).revision());
        }
    }

    @Test
    void copiesSavedCourtValuesIntoCompactDraftAndSerializesRetries() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID previous = UUID.randomUUID();
            UUID compact = UUID.randomUUID();
            var interest = new CourtField("claims.interest.amount", "利息", CourtFieldType.AMOUNT, false,
                    List.of(), null, null);
            var request = new CourtField("claims.interest.requested", "是否主张利息", CourtFieldType.CHOICE, true,
                    List.of("是", "否"), null, null);
            var conditional = new CourtField(interest.path(), interest.label(), interest.type(), true,
                    List.of(), request.path(), "是");
            var oldConfig = compactCopyConfig(2, List.of(interest));
            var newConfig = compactCopyConfig(3, List.of(request, conditional));
            var drafts = new JdbcDraftService(db::open, db.sessions, db.roles,
                    new TestBinding(previous, compact, Map.of(previous, oldConfig, compact, newConfig)), db.clock);
            String token = db.login();
            var source = drafts.createDocument(token, previous);
            var saved = drafts.saveDraft(token, source.documentId(), source.versionId(), DraftPatchParser.parse("""
                    {"expectedRevision":0,"factText":"虚构案情",
                     "elements":[{"code":"claims","value":{"interest":{"amount":9007199254740993.17}},
                                  "source":{"kind":"MANUAL"}}]}
                    """));
            var stale = assertThrows(DocumentCommandException.class, () -> drafts.copyToCourtDraft(
                    token, source.documentId(), source.versionId(), compact, "stale-key", 0L));
            assertEquals(DocumentCommandException.Code.REVISION_CONFLICT, stale.code());

            JdbcDraftService.CreatedDocument copy;
            try (var pool = Executors.newFixedThreadPool(2)) {
                var first = pool.submit(() -> drafts.copyToCourtDraft(token, source.documentId(), source.versionId(),
                        compact, "compact-copy", saved.revision()));
                var second = pool.submit(() -> drafts.copyToCourtDraft(token, source.documentId(), source.versionId(),
                        compact, "compact-copy", saved.revision()));
                copy = first.get();
                assertEquals(copy, second.get());
            }
            assertNotEquals(source.documentId(), copy.documentId());
            assertEquals(1, copy.revision());
            assertEquals("虚构案情", drafts.readVersion(token, copy.documentId(), copy.versionId()).factText());
            assertEquals(List.of(new D01CourtContent.Input("claims.interest.amount", "9007199254740993.17")),
                    drafts.courtFormFields(token, copy.documentId(), copy.versionId()).inputs());
            assertEquals(saved.revision(), drafts.readVersion(token, source.documentId(), source.versionId()).revision());
            assertEquals(DocumentCommandException.Code.IDEMPOTENCY_KEY_REUSED,
                    assertThrows(DocumentCommandException.class, () -> drafts.copyToCourtDraft(token,
                            source.documentId(), source.versionId(), compact, "compact-copy", 0L)).code());
            assertEquals(DocumentCommandException.Code.NOT_FOUND,
                    assertThrows(DocumentCommandException.class, () ->
                            drafts.courtDraftSource(token, copy.documentId(), copy.versionId())).code());
            db.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE document_id='" + source.documentId()
                    + "' AND action='EDIT'");
            assertEquals(DocumentCommandException.Code.ACTION_FORBIDDEN,
                    assertThrows(DocumentCommandException.class, () -> drafts.copyToCourtDraft(token,
                            source.documentId(), source.versionId(), compact, "compact-copy", saved.revision())).code());
        }
    }

    private static TemplateConfiguration compactCopyConfig(int version, List<CourtField> fields) {
        var layout = new CourtForm("1".repeat(64), List.of("{{claims.interest.amount}}"), fields);
        return new TemplateConfiguration("compact-copy", "D01", version, "虚构来源", "虚构用途",
                List.of(), List.of("claims"), new TemplateConfiguration.Layout("虚构标题", Map.of("claims", "请求"), layout));
    }

    @Test
    void copiesOneExactApprovedVersionIdempotentlyAndRechecksBothViewGrants() throws Exception {
        try (var db = new SyntheticDatabase()) {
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
            UUID later = legacyVersion(db, court, created.documentId(), created.versionId(), 2,
                    DocumentVersionStatus.DRAFT);
            assertEquals(DocumentCommandException.Code.NOT_FOUND, assertThrows(DocumentCommandException.class,
                    () -> drafts.courtDraftSource(token, created.documentId(), later)).code());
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

package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.export.JdbcD01ExportVersions;
import com.cceased.legaldocuments.review.JdbcReviewBodyStore;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.sql.Connection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class D01FrozenGenerationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ORIGINAL = """
            [{"code":"plaintiff","value":"虚构甲","sourceKind":"MANUAL","pending":false},
             {"code":"defendant","value":"虚构乙","sourceKind":"MANUAL","pending":false},
             {"code":"claims","value":"100 元","sourceKind":"MANUAL","pending":false},
             {"code":"facts","value":"虚构借款事实","sourceKind":"MANUAL","pending":false}]
            """;
    private static final String GENERATED = """
            {"title":"虚构民事起诉状","parties":"虚构甲、虚构乙","claims":"100 元",
             "facts":"虚构借款事实","evidence":"","signature":""}
            """;

    @Test
    void oneCommittedFrozenBodyFeedsReviewAndApprovedExport() throws Exception {
        try (var db = new SyntheticDatabase()) {
            Fixture fixture = prepare(db, false);
            fixture.modelTasks().complete(fixture.claim(), JSON.readTree(GENERATED), null);
            var task = fixture.modelTasks().read(fixture.author(), fixture.claim().task().id());
            assertEquals(D01ModelTaskStore.Status.SUCCEEDED, task.status());
            UUID review = UUID.fromString(task.result().path("reviewTaskId").stringValue());
            var viewed = fixture.drafts().readVersion(fixture.reviewer(), task.documentId(), task.versionId());
            assertEquals(DocumentVersionStatus.PENDING_REVIEW, viewed.status());
            assertTrue(viewed.body().contains("100 元"));
            assertEquals("signature", viewed.elements().get(5).path("section").stringValue());
            assertEquals("", viewed.elements().get(5).path("value").stringValue());
            try (var connection = db.open()) {
                var frozen = fixture.bodies().findByTask(connection, review).orElseThrow();
                assertEquals(fixture.templateId(), frozen.templateVersionId());
                assertEquals(task.sourceRevision(), frozen.sourceRevision());
                assertEquals(1, count(connection, "AUDIT_EVENT"));
                // A divergent version-row projection cannot accidentally satisfy the assertions below.
                D01ModelTaskStore.change(connection, "UPDATE DOCUMENT_VERSION SET manual_body=? WHERE id=?",
                        "untrusted preview placeholder", task.versionId());
                assertEquals(viewed.body(), fixture.drafts().readVersion(fixture.reviewer(), task.documentId(),
                        task.versionId()).body());
                fixture.reviews().decide(fixture.reviewer(), review, viewed.revision(), ReviewDecisionValue.APPROVED, null);
                var adapter = new JdbcD01ExportVersions((c, id) -> Optional.of(
                        new JdbcD01ExportVersions.PublishedTemplate("D01", fixture.claim().template().sections())),
                        fixture.bodies());
                var exported = adapter.readApprovedContent(connection, task.documentId(), task.versionId());
                assertEquals(frozen.sections(), exported.sections());
                for (var element : viewed.elements()) {
                    assertEquals(element.path("value").stringValue(),
                            exported.sections().get(element.path("section").stringValue()));
                }
            }
        }
    }

    @Test
    void auditFailureRollsBackTaskVersionAndPreviouslyWrittenFrozenBody() throws Exception {
        try (var db = new SyntheticDatabase()) {
            Fixture fixture = prepare(db, true);
            assertThrows(JdbcSessionService.Unavailable.class,
                    () -> fixture.modelTasks().complete(fixture.claim(), JSON.readTree(GENERATED), null));
            var task = fixture.modelTasks().read(fixture.author(), fixture.claim().task().id());
            assertEquals(D01ModelTaskStore.Status.RUNNING, task.status());
            assertNull(task.result());
            try (var connection = db.open()) {
                var version = new JdbcDocumentStore().readVersion(connection, task.documentId(), task.versionId());
                assertEquals(DocumentVersionStatus.CONFIRMED, version.status());
                assertEquals(task.sourceRevision(), version.revision());
                assertEquals(task.id(), version.activeGenerationTaskId());
                assertEquals(JSON.readTree(ORIGINAL), version.elements());
                assertNull(version.manualBody());
                assertEquals(0, count(connection, "REVIEW_TASK"));
                assertEquals(0, count(connection, "REVIEW_BODY"));
                assertEquals(0, count(connection, "AUDIT_EVENT"));
            }
        }
    }

    private static Fixture prepare(SyntheticDatabase db, boolean rejectAudit) throws Exception {
        db.execute("""
                CREATE TABLE AI_TASK(id VARCHAR(36) PRIMARY KEY,version_id VARCHAR(36),
                    requester_id VARCHAR(36),session_id VARCHAR(36),reviewer_id VARCHAR(36),snapshot_id VARCHAR(36),
                    previous_task_id VARCHAR(36),kind VARCHAR(8),status VARCHAR(10),idempotency_key VARCHAR(128),
                    request_digest VARCHAR(64),source_revision BIGINT,input_text CLOB,model_id VARCHAR(255),
                    deployment_id VARCHAR(128),attempt_token VARCHAR(36),failure_code VARCHAR(32),result_json CLOB,
                    started_at TIMESTAMP,deadline_at TIMESTAMP,finished_at TIMESTAMP)
                """);
        db.execute("""
                CREATE TABLE REVIEW_BODY(id VARCHAR(36) PRIMARY KEY,document_id VARCHAR(36),
                    version_id VARCHAR(36),review_task_id VARCHAR(36) UNIQUE,template_version_id VARCHAR(36),
                    source_revision BIGINT,sections_json CLOB,content_digest VARCHAR(64),created_at TIMESTAMP)
                """);
        db.execute("""
                CREATE TABLE AUDIT_EVENT(id VARCHAR(36) PRIMARY KEY,actor_id VARCHAR(36),action VARCHAR(32),
                    target_type VARCHAR(32),target_id VARCHAR(36),result VARCHAR(16),occurred_at TIMESTAMP,
                    document_id VARCHAR(36),version_id VARCHAR(36),review_task_id VARCHAR(36),ai_task_id VARCHAR(36))
                """);
        if (rejectAudit) db.execute("ALTER TABLE AUDIT_EVENT ADD CHECK (action<>'GENERATION_READY')");

        TemplateConfiguration template;
        try (var stream = D01FrozenGenerationTest.class.getResourceAsStream("/templates/D01-civil-complaint-v1.json")) {
            template = new TemplateConfigLoader().load(stream);
        }
        UUID templateId = UUID.randomUUID();
        db.publishedTemplates.add(templateId);
        String author = db.login();
        UUID reviewerId = db.newUser("frozen-reviewer");
        String reviewer = db.loginAs("frozen-reviewer");
        db.assignRole(reviewerId, SyntheticDatabase.REVIEWER_ROLE);
        var drafts = db.draftService();
        var created = drafts.createDocument(author, templateId);
        db.grant(created.documentId(), reviewerId, "VIEW");
        db.grant(created.documentId(), reviewerId, "REVIEW");
        var saved = drafts.saveDraft(author, created.documentId(), created.versionId(),
                DraftPatchParser.parse("{\"expectedRevision\":0,\"elements\":" + ORIGINAL + "}"));
        var confirmed = drafts.confirm(author, created.documentId(), created.versionId(), saved.revision());

        var published = new D01PublishedTemplate(new ReadOnlyPublication(
                new Publication(templateId, template, db.user, db.clock.instant())), templateId);
        var bodies = new JdbcReviewBodyStore();
        var reviews = db.reviewService((connection, event) -> { });
        var modelTasks = new D01ModelTasks(db::open, db.sessions, new JdbcDocumentAuthorization(db.sessions, db.roles),
                db.roles, reviews, bodies, published, new StandardEnvironment());
        var projected = new JdbcDraftService(db::open, db.sessions, db.roles, published, db.clock, bodies);
        var store = new D01ModelTaskStore();
        try (var connection = db.open()) {
            connection.setAutoCommit(false);
            var session = db.sessions.recordSession(connection, author);
            var task = new D01ModelTaskStore.Task(UUID.randomUUID(), created.documentId(), created.versionId(), db.user,
                    session.sessionId(), reviewerId, confirmed.snapshotId(), D01ModelTaskStore.Kind.GENERATE,
                    D01ModelTaskStore.Status.QUEUED, confirmed.revision(), null, "fictional", "fictional",
                    "1".repeat(64), null, false, null, null);
            UUID attempt = UUID.randomUUID();
            store.insert(connection, task, null, "fixture-key");
            store.start(connection, task.id(), attempt, 120);
            connection.commit();
            return new Fixture(author, reviewer, templateId, modelTasks, projected, bodies, reviews,
                    new D01ModelTasks.Claim(task, attempt, template, ""));
        }
    }

    private static int count(Connection connection, String table) throws Exception {
        try (var query = connection.createStatement(); var rows = query.executeQuery("SELECT COUNT(*) FROM " + table)) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }

    private record Fixture(String author, String reviewer, UUID templateId, D01ModelTasks modelTasks,
                           JdbcDraftService drafts, JdbcReviewBodyStore bodies,
                           com.cceased.legaldocuments.review.JdbcReviewService reviews, D01ModelTasks.Claim claim) {}

    private record ReadOnlyPublication(Publication publication) implements TemplatePublicationStore {
        @Override public void append(Connection c, Publication value, UUID requestId) {
            throw new UnsupportedOperationException();
        }
        @Override public Optional<Publication> find(Connection c, UUID id) {
            return id.equals(publication.templateVersionId()) ? Optional.of(publication) : Optional.empty();
        }
        @Override public Optional<Publication> find(Connection c, String type, String id, int versionNo) {
            throw new UnsupportedOperationException();
        }
        @Override public List<Publication> listHistory(Connection c, String type, String id) {
            throw new UnsupportedOperationException();
        }
    }
}

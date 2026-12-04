package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.export.DocxRenderer;
import com.cceased.legaldocuments.export.JdbcD01ExportVersions;
import com.cceased.legaldocuments.review.JdbcReviewBodyStore;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.review.ReviewTaskStatus;
import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.w3c.dom.Element;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

class D01GenerationHandoffTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void allThreeTypesPreviewEditFreezeAndDeriveWithoutChangingTheApprovedVersion() throws Exception {
        for (String resource : List.of("/templates/D01-civil-complaint-v1.json",
                "/templates/D09-industrial-goods-sale-candidate-v1.json",
                "/templates/D10-urban-home-lease-candidate-v1.json")) {
            try (var db = new SyntheticDatabase()) {
                var fixture = new Fixture(db, false, resource);
                var document = fixture.created.documentId();
                var version = fixture.created.versionId();
                var snapshot = fixture.confirmation.snapshotId();
                long revision = fixture.confirmation.revision();
                var manual = fixture.tasks.templatePreview(fixture.authorToken, document, version, revision, snapshot);
                assertEquals(0, db.count("AI_TASK"));
                assertEquals(0, db.count("D01_MODEL_BUDGET"));
                assertFalse(manual.sections().isEmpty());
                String key = DraftSections.narrativeKey(fixture.config);
                assertTrue(manual.sections().stream().anyMatch(section -> section.code().equals(key) && section.editable()));

                var command = new D01ModelTasks.Submission(D01ModelTaskStore.Kind.PREVIEW, document, version,
                        revision, snapshot, null, null, "v3-synthetic-preview-key");
                UUID taskId = fixture.tasks.submit(fixture.authorToken, command).id();
                assertEquals(taskId, fixture.tasks.submit(fixture.authorToken, command).id());
                assertEquals(1, db.count("AI_TASK"));
                assertThrows(DocumentCommandException.class, () ->
                        fixture.reviews.submitForReview(fixture.authorToken, document, version, revision, snapshot, fixture.reviewer));
                fixture.tasks.runNext((extract, template, input) -> JSON.createObjectNode().put(key, input + "，待核对。"));
                var candidate = fixture.tasks.read(fixture.authorToken, taskId);
                assertEquals(D01ModelTaskStore.Status.SUCCEEDED, candidate.status());
                assertEquals(snapshot.toString(), candidate.result().path("snapshotId").asString());
                assertEquals(0, db.count("REVIEW_TASK"));
                assertEquals(DocumentVersionStatus.CONFIRMED, fixture.version().status());

                var edit = JSON.createObjectNode().put("expectedRevision", revision).put("draftSnapshotId", snapshot.toString());
                edit.putObject("draftSections").put(key, "核对后的虚构约定");
                var saved = fixture.drafts.saveDraft(fixture.authorToken, document, version, DraftPatchParser.parse(edit));
                assertEquals(revision + 1, saved.revision());
                assertThrows(DocumentCommandException.class, () -> fixture.tasks.read(fixture.authorToken, taskId));
                assertEquals("核对后的虚构约定", fixture.tasks.templatePreview(fixture.authorToken, document, version,
                        saved.revision(), snapshot).sections().stream().filter(section -> section.code().equals(key))
                        .findFirst().orElseThrow().text());
                var review = fixture.reviews.submitForReview(fixture.authorToken, document, version,
                        saved.revision(), snapshot, fixture.reviewer);
                fixture.reviews.decide(fixture.reviewerToken, review.reviewTaskId(), review.revision(),
                        ReviewDecisionValue.APPROVED, null);
                var approved = fixture.version();
                assertTrue(approved.body().contains("核对后的虚构约定"));
                var derived = fixture.drafts.derive(fixture.authorToken, document, version, approved.revision());
                assertEquals(2, derived.versionNo());
                assertEquals(derived, fixture.drafts.derive(fixture.authorToken, document, version, approved.revision()));
                assertEquals(approved, fixture.version());
                try (Connection connection = db.open()) {
                    var exports = new JdbcD01ExportVersions((tx, id) -> fixture.templates.find(tx, id)
                            .map(config -> new JdbcD01ExportVersions.PublishedTemplate(config.documentType(),
                                    config.sections())), fixture.bodies);
                    var exported = exports.readApprovedContent(connection, document, version);
                    assertEquals("核对后的虚构约定", exported.sections().get(key));
                    var layout = new DocxRenderer.Layout(fixture.config.layout().title(), fixture.config.sections()
                            .stream().map(code -> new DocxRenderer.Section(code, fixture.config.layout().headings().get(code)))
                            .toList(), true);
                    byte[] docx = new DocxRenderer().render(layout,
                            new DocxRenderer.VersionContent(version.toString(), exported.sections()));
                    assertEquals(approved.body(), String.join("\n", paragraphs(docx)));
                }
            }
        }
    }

    @Test
    void contractExtractionAndFailedAiPreviewLeaveTheManualPathUsable() throws Exception {
        for (String resource : List.of("/templates/D09-industrial-goods-sale-candidate-v1.json",
                "/templates/D10-urban-home-lease-candidate-v1.json")) {
            try (var db = new SyntheticDatabase()) {
                var fixture = new Fixture(db, false, resource);
                UUID document = fixture.created.documentId();
                UUID version = fixture.created.versionId();
                UUID snapshot = fixture.confirmation.snapshotId();
                long revision = fixture.confirmation.revision();
                var extraction = fixture.tasks.submit(fixture.authorToken, new D01ModelTasks.Submission(
                        D01ModelTaskStore.Kind.EXTRACT, document, version, revision, null, null, null, "v3-extract-key"));
                fixture.tasks.runNext((extract, template, input) -> {
                    assertTrue(extract);
                    var response = JSON.createObjectNode();
                    template.fields().forEach(field -> response.put(field.key(), ""));
                    return response.put(template.fields().getFirst().key(), input);
                });
                var result = fixture.tasks.read(fixture.authorToken, extraction.id()).result();
                assertEquals("INPUT", result.path("elements").path(0).path("source").path("kind").asString());
                assertEquals(fixture.before, fixture.version());

                var preview = fixture.tasks.submit(fixture.authorToken, new D01ModelTasks.Submission(
                        D01ModelTaskStore.Kind.PREVIEW, document, version, revision, snapshot, null, null, "v3-fail-key"));
                fixture.tasks.runNext((extract, template, input) -> {
                    throw new com.cceased.legaldocuments.model.D01ModelClient.Failure("MODEL_TIMEOUT");
                });
                assertEquals(D01ModelTaskStore.Status.TIMED_OUT,
                        fixture.tasks.read(fixture.authorToken, preview.id()).status());
                assertEquals(fixture.before, fixture.version());
                assertFalse(fixture.tasks.templatePreview(fixture.authorToken, document, version, revision, snapshot)
                        .sections().isEmpty());

                var review = fixture.reviews.submitForReview(fixture.authorToken, document, version,
                        revision, snapshot, fixture.reviewer);
                fixture.reviews.decide(fixture.reviewerToken, review.reviewTaskId(), review.revision(),
                        ReviewDecisionValue.REJECTED, "虚构退回意见");
                var rejected = fixture.version();
                var derived = fixture.drafts.derive(fixture.authorToken, document, version, rejected.revision());
                var child = fixture.drafts.readVersion(fixture.authorToken, document, derived.versionId());
                assertEquals(DocumentVersionStatus.DRAFT, child.status());
                assertEquals(version, child.parentVersionId());
                assertEquals(rejected, fixture.version());
            }
        }
    }

    @Test
    void sixColumnsEnterReviewAndTheApprovedDocxReplaysTheReviewedBody() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db, false);
            UUID taskId = fixture.submit();
            fixture.complete(fixture.output);

            var task = fixture.tasks.read(fixture.authorToken, taskId);
            assertEquals(D01ModelTaskStore.Status.SUCCEEDED, task.status());
            UUID reviewId = UUID.fromString(task.result().path("reviewTaskId").stringValue());
            assertEquals(ReviewTaskStatus.OPEN, fixture.reviews.readTask(fixture.reviewerToken, reviewId).taskStatus());
            assertEquals(1, db.count("REVIEW_TASK"));
            assertEquals(1, db.count("REVIEW_BODY"));
            assertEquals(1, db.count("AUDIT_EVENT"));

            var pending = fixture.version();
            assertEquals(DocumentVersionStatus.PENDING_REVIEW, pending.status());
            assertEquals(fixture.confirmation.revision() + 1, pending.revision());
            assertEquals(fixture.confirmation.snapshotId(), pending.currentSnapshotId());
            assertEquals(fixture.templateId, pending.templateVersionId());
            var reviewed = new LinkedHashMap<String, String>();
            pending.elements().forEach(row -> reviewed.put(row.path("section").stringValue(),
                    row.path("value").stringValue()));
            assertEquals(fixture.config.sections(), List.copyOf(reviewed.keySet()));
            var reviewText = new StringBuilder(fixture.config.layout().title());
            reviewed.forEach((section, text) -> {
                assertEquals(fixture.output.path(section).stringValue(), text);
                String heading = fixture.config.layout().headings().get(section);
                reviewText.append("\n\n").append(heading).append('\n').append(text);
            });
            assertEquals(reviewText.toString(), pending.body());

            fixture.reviews.decide(fixture.reviewerToken, reviewId, pending.revision(),
                    ReviewDecisionValue.APPROVED, null);
            try (Connection connection = db.open()) {
                var exports = new JdbcD01ExportVersions((tx, id) -> fixture.templates.find(tx, id)
                        .map(config -> new JdbcD01ExportVersions.PublishedTemplate(config.documentType(),
                                config.sections())), fixture.bodies);
                var approved = exports.readApprovedContent(connection, fixture.created.documentId(),
                        fixture.created.versionId());
                assertEquals(fixture.templateId, approved.templateVersionId());
                assertEquals(reviewed, approved.sections());
                var layout = new DocxRenderer.Layout(fixture.config.layout().title(), fixture.config.sections()
                        .stream().map(key -> new DocxRenderer.Section(key, fixture.config.layout().headings().get(key)))
                        .toList(), true);
                byte[] docx = new DocxRenderer().render(layout,
                        new DocxRenderer.VersionContent(fixture.created.versionId().toString(), approved.sections()));
                assertEquals(pending.body(), String.join("\n", paragraphs(docx)));
                var input = new JdbcDocumentStore().readCurrentSnapshot(connection, fixture.created.documentId(),
                        fixture.created.versionId());
                assertEquals(fixture.before.elements(), input.elements());
                assertNull(input.manualBody());
            }
        }
    }

    @Test
    void extraCourtNameReturns422AndLeavesTheConfirmedVersionUntouched() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db, false);
            UUID id = fixture.submit();
            fixture.complete(fixture.output.deepCopy().put("courtName", "虚构受诉法院"));

            try (var app = new SpringApplicationBuilder(TaskHttp.class)
                    .initializers(context -> context.getBeanFactory().registerSingleton("testTasks", fixture.tasks))
                    .properties("server.address=127.0.0.1", "server.port=0", "spring.main.banner-mode=off")
                    .run("--legal.auth.enabled=true", "--legal.d01.flow.enabled=true");
                 var client = HttpClient.newHttpClient()) {
                var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"
                                + app.getEnvironment().getProperty("local.server.port") + "/api/v1/ai-tasks/" + id))
                        .header("Authorization", "Bearer " + fixture.authorToken).build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                assertEquals(422, response.statusCode());
                assertEquals("RESULT_VALIDATION_FAILED", JSON.readTree(response.body()).path("error")
                        .path("code").stringValue());
                assertFalse(response.body().contains("虚构受诉法院"));
            }
            var task = fixture.tasks.read(fixture.authorToken, id);
            assertEquals(D01ModelTaskStore.Status.FAILED, task.status());
            assertNull(task.result());
            assertEquals(fixture.before, fixture.version());
            assertEquals(0, db.count("REVIEW_TASK"));
            assertEquals(0, db.count("REVIEW_BODY"));
            assertEquals(0, db.count("AUDIT_EVENT"));
            try (Connection connection = db.open()) {
                assertNull(new JdbcDocumentStore().readVersion(connection, fixture.created.documentId(),
                        fixture.created.versionId()).activeGenerationTaskId());
            }
        }
    }

    @Test
    void failureAfterReviewInsertRollsBackTheFixedBodyAndReviewTogether() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db, false);
            UUID id = fixture.submit();
            var beforeCompletion = fixture.version();
            assertEquals(id, beforeCompletion.activeGenerationTaskId());
            db.execute("ALTER TABLE AUDIT_EVENT ADD CHECK (action <> 'GENERATION_READY')");

            assertThrows(JdbcSessionService.Unavailable.class, () -> fixture.complete(fixture.output));
            assertEquals(beforeCompletion, fixture.version());
            assertEquals(0, db.count("REVIEW_TASK"));
            assertEquals(0, db.count("REVIEW_BODY"));
            assertEquals(0, db.count("AUDIT_EVENT"));
            var task = fixture.tasks.read(fixture.authorToken, id);
            assertEquals(D01ModelTaskStore.Status.RUNNING, task.status());
            assertNull(task.result());
            try (Connection connection = db.open()) {
                assertEquals(id, new JdbcDocumentStore().readVersion(connection, fixture.created.documentId(),
                        fixture.created.versionId()).activeGenerationTaskId());
            }
        }
    }

    @Test
    void priorPreservationCourtUsesTheSeparateBoundTemplateField() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db, true);
            UUID taskId = fixture.submit();
            fixture.complete(fixture.output.deepCopy().put("preservation.court", "虚构保全法院"));

            assertEquals(D01ModelTaskStore.Status.SUCCEEDED, fixture.tasks.read(fixture.authorToken, taskId).status());
            var last = fixture.version().elements().get(6);
            assertEquals("preservation.court", last.path("section").stringValue());
            assertEquals("虚构保全法院", last.path("value").stringValue());
        }
    }

    @Test
    void priorPreservationCourtCannotBeReplacedOrAugmentedByModelOutput() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db, true);
            UUID taskId = fixture.submit();
            fixture.complete(fixture.output.deepCopy().put("preservation.court", "虚构保全法院（模型补写）"));

            assertEquals("RESULT_VALIDATION_FAILED", fixture.tasks.read(fixture.authorToken, taskId).failure());
            assertEquals(fixture.before, fixture.version());
            assertEquals(0, db.count("REVIEW_TASK"));
            assertEquals(0, db.count("REVIEW_BODY"));
        }
    }

    private static List<String> paragraphs(byte[] docx) throws Exception {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.getName().equals("word/document.xml")) continue;
                var dom = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder().parse(zip);
                var paragraphs = dom.getElementsByTagName("w:p");
                var texts = new ArrayList<String>();
                for (int i = 0; i < paragraphs.getLength(); i++) {
                    var runs = ((Element) paragraphs.item(i)).getElementsByTagName("w:r");
                    var text = new StringBuilder();
                    for (int j = 0; j < runs.getLength(); j++) {
                        for (var node = runs.item(j).getFirstChild(); node != null; node = node.getNextSibling()) {
                            switch (node.getNodeName()) {
                                case "w:t" -> text.append(node.getTextContent());
                                case "w:br" -> text.append('\n');
                                default -> { }
                            }
                        }
                    }
                    texts.add(text.toString());
                }
                return texts;
            }
        }
        throw new AssertionError("Missing word/document.xml");
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import({D01ModelController.class, D01HttpErrors.class})
    static class TaskHttp {}

    private static final class Fixture {
        final UUID templateId = UUID.randomUUID();
        final String authorToken;
        final String reviewerToken;
        final UUID reviewer;
        final TemplateConfiguration config;
        final D01PublishedTemplate templates;
        final JdbcDraftService drafts;
        final JdbcReviewService reviews;
        final JdbcReviewBodyStore bodies = new JdbcReviewBodyStore();
        final D01ModelTasks tasks;
        final JdbcDraftService.CreatedDocument created;
        final JdbcDraftService.ConfirmationResult confirmation;
        final DocumentVersion.View before;
        final ObjectNode output;

        Fixture(SyntheticDatabase db, boolean preservation) throws Exception {
            this(db, preservation, "/templates/D01-civil-complaint-v1.json");
        }

        Fixture(SyntheticDatabase db, boolean preservation, String resource) throws Exception {
            db.execute("""
                    CREATE TABLE AI_TASK (
                        id VARCHAR(36) PRIMARY KEY, version_id VARCHAR(36) NOT NULL, requester_id VARCHAR(36) NOT NULL,
                        session_id VARCHAR(36) NOT NULL, reviewer_id VARCHAR(36), snapshot_id VARCHAR(36),
                        previous_task_id VARCHAR(36), kind VARCHAR(8) NOT NULL, status VARCHAR(10) NOT NULL,
                        idempotency_key VARCHAR(128) NOT NULL, request_digest VARCHAR(64) NOT NULL,
                        source_revision BIGINT NOT NULL, input_text CLOB, model_id VARCHAR(255) NOT NULL,
                        deployment_id VARCHAR(128) NOT NULL, attempt_token VARCHAR(36), failure_code VARCHAR(32),
                        result_json CLOB, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        started_at TIMESTAMP, deadline_at TIMESTAMP, finished_at TIMESTAMP,
                        UNIQUE(requester_id, kind, idempotency_key))
                    """);
            db.execute("CREATE TABLE D01_MODEL_BUDGET (deployment_id VARCHAR(128) PRIMARY KEY,"
                    + " reserved_calls INT DEFAULT 0 NOT NULL)");
            db.execute("""
                    CREATE TABLE AUDIT_EVENT (
                        id VARCHAR(36) PRIMARY KEY, actor_id VARCHAR(36), action VARCHAR(32), target_type VARCHAR(32),
                        target_id VARCHAR(36), result VARCHAR(16), occurred_at TIMESTAMP,
                        document_id VARCHAR(36), version_id VARCHAR(36), review_task_id VARCHAR(36), ai_task_id VARCHAR(36))
                    """);
            authorToken = db.login();
            reviewer = db.newUser("synthetic-handoff-reviewer");
            db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
            reviewerToken = db.loginAs("synthetic-handoff-reviewer");
            var loader = new TemplateConfigLoader();
            try (var file = getClass().getResourceAsStream(resource)) {
                var sixColumns = loader.load(file);
                config = preservation ? withPreservation(sixColumns) : sixColumns;
            }
            var publication = new Publication(templateId, config, db.user, db.clock.instant());
            // Select a different version after creation and exercise lookup by the version's binding.
            var store = new FixturePublications(publication);
            var createTemplate = new D01PublishedTemplate(store, templateId);
            drafts = new JdbcDraftService(db::open, db.sessions, db.roles, createTemplate, db.clock, bodies);
            templates = new D01PublishedTemplate(store, UUID.randomUUID());
            reviews = new JdbcReviewService(db::open, db.sessions, db.roles, (connection, event) -> {}, db.clock,
                    new com.cceased.legaldocuments.review.D01ReviewBodyMapper(store));
            var environment = new StandardEnvironment();
            environment.getPropertySources().addFirst(new MapPropertySource("synthetic-model", Map.of(
                    "legal.d01.model.enabled", true, "legal.d01.model.endpoint", "https://example.invalid",
                    "legal.d01.model.id", "synthetic", "legal.d01.model.deployment-id", "synthetic",
                    "legal.d01.model.max-calls", 10, "legal.d01.model.max-input-characters", 2048,
                    "legal.d01.model.max-output-tokens", 2048, "legal.d01.model.timeout-seconds", 60,
                    "LEGAL_D01_MODEL_API_KEY", UUID.randomUUID().toString())));
            environment.getPropertySources().addFirst(new MapPropertySource("synthetic-contract-budgets", Map.of(
                    "legal.d09.model.max-calls", 4, "legal.d09.model.max-budget-fen", 100,
                    "legal.d10.model.max-calls", 4, "legal.d10.model.max-budget-fen", 100)));
            tasks = new D01ModelTasks(db::open, db.sessions, new JdbcDocumentAuthorization(db.sessions, db.roles),
                    db.roles, reviews, templates, environment);
            created = drafts.createDocument(authorToken, templateId);
            db.grant(created.documentId(), reviewer, "VIEW");
            db.grant(created.documentId(), reviewer, "REVIEW");
            JsonNode sample;
            try (var file = getClass().getResourceAsStream("/d01-generation-six-column.json")) {
                sample = JSON.readTree(file);
            }
            output = (ObjectNode) sample.path("output");
            var confirmed = (ObjectNode) sample.path("confirmed");
            if (!"D01".equals(config.documentType())) {
                confirmed.removeAll();
                config.fields().forEach(field -> confirmed.put(field.key(), "虚构测试内容"));
            }
            if (preservation) confirmed.put("preservation.court", "虚构保全法院");
            var patch = JSON.createObjectNode().put("expectedRevision", created.revision())
                    .put("factText", confirmed.path("facts").asString("虚构合同描述"));
            var elements = patch.putArray("elements");
            confirmed.properties().forEach(field -> elements.addObject().put("code", field.getKey())
                    .put("value", field.getValue().stringValue()).put("sourceKind", "MANUAL").put("pending", false));
            var saved = drafts.saveDraft(authorToken, created.documentId(), created.versionId(),
                    DraftPatchParser.parse(patch));
            confirmation = drafts.confirm(authorToken, created.documentId(), created.versionId(), saved.revision());
            before = version();
        }

        UUID submit() {
            return tasks.submit(authorToken, new D01ModelTasks.Submission(D01ModelTaskStore.Kind.GENERATE,
                    created.documentId(), created.versionId(), confirmation.revision(),
                    confirmation.snapshotId(), reviewer, null, "synthetic-generation-001")).id();
        }

        void complete(JsonNode result) {
            tasks.runNext((extract, template, input) -> {
                assertFalse(extract);
                assertEquals(config, template);
                assertEquals(output.path("facts"), JSON.readTree(input).path("facts"));
                return result;
            });
        }

        DocumentVersion.View version() {
            return drafts.readVersion(reviewerToken, created.documentId(), created.versionId());
        }

        private static TemplateConfiguration withPreservation(TemplateConfiguration base) {
            String court = "preservation.court";
            var headings = new LinkedHashMap<>(base.layout().headings());
            headings.put(court, "保全法院");
            var sections = new ArrayList<>(base.sections());
            sections.add(court);
            var fields = new ArrayList<>(base.fields());
            fields.add(new TemplateConfiguration.Field(court, false));
            return new TemplateConfiguration(base.templateId(), base.documentType(), 2, base.source(),
                    base.applicability(), fields, sections, new TemplateConfiguration.Layout(base.layout().title(),
                    headings));
        }
    }

    private record FixturePublications(Publication publication) implements TemplatePublicationStore {
        @Override
        public Optional<Publication> find(Connection connection, UUID id) {
            return publication.templateVersionId().equals(id) ? Optional.of(publication) : Optional.empty();
        }

        @Override
        public void append(Connection connection, Publication value, UUID requestId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Publication> find(Connection connection, String type, String id, int version) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Publication> listHistory(Connection connection, String type, String id) {
            throw new UnsupportedOperationException();
        }
    }
}

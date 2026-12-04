package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.model.D01ModelClient;
import com.cceased.legaldocuments.review.JdbcReviewBodyStore;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T30-D01 组件级验证：幂等重放、同版本单活动、模型失败保留输入、
 * 超时迟到不覆盖、非法结构不入待审。
 *
 * <p>这些用例在 D01GenerationHandoffTest 的 JDBC 集成基础上补齐 submit / runNext / complete
 * 的关键行为；不依赖真实模型或外部网络。
 */
class D01ModelTasksTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    // ===== 1. 同键重放返回原任务（SPEC-05 AC05-2） =====

    @Test
    void sameKeyAndSameRequestReplaysOriginalTask() throws Exception {
        try (var db = new SyntheticDatabase()) {
            Fixture f = prepare(db);

            // 第一次提交
            UUID taskId = f.submit();
            var task = f.tasks.read(f.authorToken, taskId);
            assertEquals(D01ModelTaskStore.Status.QUEUED, task.status());

            // 同键同请求再提交 — 应返回同一个 taskId
            UUID replayId = f.tasks.submit(f.authorToken, new D01ModelTasks.Submission(
                    D01ModelTaskStore.Kind.GENERATE, f.created.documentId(), f.created.versionId(),
                    f.confirmation.revision(), f.confirmation.snapshotId(), f.reviewer, null,
                    D01ModelTasksTest.Fixture.KEY)).id();
            assertEquals(taskId, replayId);

            // 再跑一次 complete — 应该只有一个 review task 和一个 audit event
            f.complete(f.output);
            assertEquals(1, db.count("REVIEW_TASK"));
            assertEquals(1, db.count("AUDIT_EVENT"));
        }
    }

    // ===== 2. 同版本不同键被 active task 阻塞（SPEC-05 AC05-2 / AC05） =====

    @Test
    void sameVersionWithDifferentKeyIsBlockedWhileActiveTaskExists() throws Exception {
        try (var db = new SyntheticDatabase()) {
            Fixture f = prepare(db);
            UUID taskId = f.submit();

            // 先手动把任务推进到 RUNNING，使 version.activeGenerationTaskId 非空
            try (Connection c = db.open()) {
                c.setAutoCommit(false);
                D01ModelTaskStore.change(c,
                        "UPDATE AI_TASK SET status='RUNNING', attempt_token=?, started_at=CURRENT_TIMESTAMP(6), "
                                + "deadline_at=TIMESTAMPADD(SECOND,300,CURRENT_TIMESTAMP(6)) WHERE id=?",
                        UUID.randomUUID().toString(), taskId.toString());
                c.commit();
            }

            // 用同一个快照但不同幂等键提交 — 应抛 ACTIVE_TASK_EXISTS
            DocumentCommandException active = assertThrows(DocumentCommandException.class, () ->
                    f.tasks.submit(f.authorToken, new D01ModelTasks.Submission(
                            D01ModelTaskStore.Kind.GENERATE, f.created.documentId(), f.created.versionId(),
                            f.confirmation.revision(), f.confirmation.snapshotId(), f.reviewer, null,
                            "different-key-002")));
            assertEquals(DocumentCommandException.Code.ACTIVE_TASK_EXISTS, active.code());
        }
    }

    // ===== 3. 模型失败保留输入（SPEC-05 AC05-3） =====

    @Test
    void modelFailurePreservesConfirmedInputAndDoesNotEnterReview() throws Exception {
        try (var db = new SyntheticDatabase()) {
            Fixture f = prepare(db);
            UUID taskId = f.submit();

            // 模型调用抛 Failure — 模拟 PROVIDER_ERROR
            f.tasks.runNext((extract, template, input) -> {
                assertFalse(extract);
                throw new D01ModelClient.Failure("PROVIDER_ERROR");
            });

            var task = f.tasks.read(f.authorToken, taskId);
            assertEquals(D01ModelTaskStore.Status.FAILED, task.status());
            assertEquals("PROVIDER_ERROR", task.failure());
            assertNull(task.result());

            // 版本状态不变
            var version = f.drafts.readVersion(f.reviewerToken, f.created.documentId(), f.created.versionId());
            assertEquals(DocumentVersionStatus.CONFIRMED, version.status());
            assertEquals(f.confirmation.revision(), version.revision());
            // active generation pointer 被清
            assertNull(version.activeGenerationTaskId());
            // elements 和 body 原样
            assertEquals(f.before.elements(), version.elements());
            assertEquals(f.before.body(), version.body());

            // 不入待审
            assertEquals(0, db.count("REVIEW_TASK"));
            assertEquals(0, db.count("AUDIT_EVENT"));
        }
    }

    @Test
    void modelTimeoutPreservesInputAndClearsActivePointer() throws Exception {
        try (var db = new SyntheticDatabase()) {
            Fixture f = prepare(db);
            UUID taskId = f.submit();

            // 注入 MODEL_TIMEOUT
            f.tasks.runNext((extract, template, input) -> {
                assertFalse(extract);
                throw new D01ModelClient.Failure("MODEL_TIMEOUT");
            });

            var task = f.tasks.read(f.authorToken, taskId);
            assertEquals(D01ModelTaskStore.Status.TIMED_OUT, task.status());
            assertEquals("MODEL_TIMEOUT", task.failure());

            // 版本保持 CONFIRMED，输入不变
            var version = f.drafts.readVersion(f.reviewerToken, f.created.documentId(), f.created.versionId());
            assertEquals(DocumentVersionStatus.CONFIRMED, version.status());
            assertEquals(f.before, version);
            assertNull(version.activeGenerationTaskId());
            assertEquals(0, db.count("REVIEW_TASK"));
        }
    }

    // ===== 4. 超时过期后迟到结果不覆盖（SPEC-05 AC05-4） =====

    @Test
    void expiredTaskIsTerminatedAndLateResultCannotOverride() throws Exception {
        try (var db = new SyntheticDatabase()) {
            Fixture f = prepare(db);
            UUID taskId = f.submit();

            // 手动把任务推进到 RUNNING 且 deadline 已过
            try (Connection c = db.open()) {
                c.setAutoCommit(false);
                D01ModelTaskStore.change(c,
                        "UPDATE AI_TASK SET status='RUNNING', attempt_token=?, started_at=?, deadline_at=? "
                                + "WHERE id=?",
                        UUID.randomUUID().toString(),
                        Timestamp.from(Instant.now().minusSeconds(600)),
                        Timestamp.from(Instant.now().minusSeconds(1)),
                        taskId.toString());
                c.commit();
            }

            // runNext 应在 claim 时发现 expired → terminate 为 TIMED_OUT
            f.tasks.runNext((extract, template, input) -> {
                throw new AssertionError("模型不应被调用，任务已过期");
            });

            var task = f.tasks.read(f.authorToken, taskId);
            assertEquals(D01ModelTaskStore.Status.TIMED_OUT, task.status());
            assertNotNull(task.failure());

            // 版本指针已清
            var version = f.drafts.readVersion(f.reviewerToken, f.created.documentId(), f.created.versionId());
            assertNull(version.activeGenerationTaskId());

            // 第二次 runNext 不应再触发任何模型调用（没有 QUEUED/RUNNING 任务了）
            f.tasks.runNext((extract, template, input) -> {
                throw new AssertionError("迟到结果不应触发模型调用");
            });

            // 终态仍为 TIMED_OUT，不会被覆盖
            var still = f.tasks.read(f.authorToken, taskId);
            assertEquals(D01ModelTaskStore.Status.TIMED_OUT, still.status());
        }
    }

    // ===== 5. 非法结构输出不入待审（SPEC-03/06） =====

    @Test
    void malformedModelOutputDoesNotEnterReview() throws Exception {
        try (var db = new SyntheticDatabase()) {
            Fixture f = prepare(db);
            UUID taskId = f.submit();

            // 模型返回缺少必需 section 的 JSON
            JsonNode malformed = JSON.createObjectNode()
                    .put("title", "虚构标题").put("parties", "甲,乙");
            f.tasks.runNext((extract, template, input) -> malformed);

            var task = f.tasks.read(f.authorToken, taskId);
            assertEquals(D01ModelTaskStore.Status.FAILED, task.status());
            assertEquals("RESULT_VALIDATION_FAILED", task.failure());
            assertNull(task.result());

            // 不入待审
            assertEquals(0, db.count("REVIEW_TASK"));
            assertEquals(0, db.count("AUDIT_EVENT"));
            var version = f.drafts.readVersion(f.reviewerToken, f.created.documentId(), f.created.versionId());
            assertEquals(DocumentVersionStatus.CONFIRMED, version.status());
            assertEquals(f.before.elements(), version.elements());
        }
    }

    // ===== 辅助 =====

    /** 可复用的六列 D01 生成测试夹具。 */
    static final class Fixture {
        static final String KEY = "test-generation-key-001";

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

        Fixture(SyntheticDatabase db) throws Exception {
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
            reviewer = db.newUser("d01-test-reviewer");
            db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
            reviewerToken = db.loginAs("d01-test-reviewer");

            var loader = new TemplateConfigLoader();
            try (var file = getClass().getResourceAsStream("/templates/D01-civil-complaint-v1.json")) {
                config = loader.load(file);
            }
            var publication = new Publication(templateId, config, db.user, db.clock.instant());
            var store = new FixturePublications(publication);
            templates = new D01PublishedTemplate(store, templateId);

            var environment = new StandardEnvironment();
            environment.getPropertySources().addFirst(new MapPropertySource("synthetic-model", Map.of(
                    "legal.d01.model.enabled", true, "legal.d01.model.endpoint", "https://example.invalid",
                    "legal.d01.model.id", "synthetic", "legal.d01.model.deployment-id", "synthetic",
                    "legal.d01.model.max-calls", 10, "legal.d01.model.max-input-characters", 2048,
                    "legal.d01.model.max-output-tokens", 2048, "legal.d01.model.timeout-seconds", 60,
                    "LEGAL_D01_MODEL_API_KEY", UUID.randomUUID().toString())));

            drafts = new JdbcDraftService(db::open, db.sessions, db.roles, templates, db.clock, bodies);
            reviews = db.reviewService((connection, event) -> { });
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
            var patch = JSON.createObjectNode().put("expectedRevision", created.revision())
                    .put("factText", confirmed.path("facts").stringValue());
            var elements = patch.putArray("elements");
            confirmed.properties().forEach(field -> elements.addObject().put("code", field.getKey())
                    .put("value", field.getValue().stringValue()).put("sourceKind", "MANUAL").put("pending", false));
            var saved = drafts.saveDraft(authorToken, created.documentId(), created.versionId(),
                    DraftPatchParser.parse(patch));
            confirmation = drafts.confirm(authorToken, created.documentId(), created.versionId(), saved.revision());
            before = drafts.readVersion(reviewerToken, created.documentId(), created.versionId());
        }

        UUID submit() {
            return tasks.submit(authorToken, new D01ModelTasks.Submission(D01ModelTaskStore.Kind.GENERATE,
                    created.documentId(), created.versionId(), confirmation.revision(),
                    confirmation.snapshotId(), reviewer, null, KEY)).id();
        }

        void complete(JsonNode result) {
            tasks.runNext((extract, template, input) -> {
                assertFalse(extract);
                assertEquals(config, template);
                return result;
            });
        }

        DocumentVersion.View version() {
            return drafts.readVersion(reviewerToken, created.documentId(), created.versionId());
        }
    }

    private static Fixture prepare(SyntheticDatabase db) throws Exception {
        return new Fixture(db);
    }

    private record FixturePublications(Publication publication) implements TemplatePublicationStore {
        @Override public Optional<Publication> find(Connection connection, UUID id) {
            return publication.templateVersionId().equals(id) ? Optional.of(publication) : Optional.empty();
        }
        @Override public void append(Connection connection, Publication value, UUID requestId) {
            throw new UnsupportedOperationException();
        }
        @Override public Optional<Publication> find(Connection connection, String type, String id, int version) {
            throw new UnsupportedOperationException();
        }
        @Override public List<Publication> listHistory(Connection connection, String type, String id) {
            throw new UnsupportedOperationException();
        }
    }
}

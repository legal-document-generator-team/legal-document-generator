package com.cceased.legaldocuments.generation;

import com.cceased.legaldocuments.model.ModelStructureValidator;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GenerationTaskServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T20:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private InMemoryGenerationTaskRepository repo;
    private GenerationTaskService service;
    private TemplateConfiguration tpl;

    private GenerationTaskService with(FakeModelAdapter adapter) {
        return new GenerationTaskService(repo, adapter,
                new ModelStructureValidator(new com.fasterxml.jackson.databind.ObjectMapper()),
                CLOCK);
    }

    @BeforeEach
    void setUp() {
        repo = new InMemoryGenerationTaskRepository();
        service = with(FakeModelAdapter.success());
        tpl = new TemplateConfiguration("tpl-1", "D01", 1, "虚构", "虚构",
                List.of(
                        new TemplateConfiguration.Field("plaintiff_name", true),
                        new TemplateConfiguration.Field("claim_amount", true),
                        new TemplateConfiguration.Field("optional_note", false)),
                List.of("事实"));
    }

    // ============================================================
    // Create: idempotency
    // ============================================================

    @Test
    void sameIdempotencyKeyReturnsExistingTask() {
        UUID docId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID verId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID snapId = UUID.fromString("00000000-0000-0000-0000-000000000003");
        var req = new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapId, 0, "key-1", null);
        GenerationTaskService.CreateResult r1 = service.create(req);
        assertFalse(r1.existing());
        assertFalse(r1.blocked());
        GenerationTaskService.CreateResult r2 = service.create(req);
        assertTrue(r2.existing());
        assertEquals(r1.task().taskId(), r2.task().taskId());
        assertEquals(1, repo.all().size());
    }

    @Test
    void differentIdempotencyKeyButSameVersionIsBlockedByActiveTask() {
        UUID docId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID verId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID snapIdA = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID snapIdB = UUID.fromString("00000000-0000-0000-0000-000000000004");
        var reqA = new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapIdA, 0, "key-A", null);
        var reqB = new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapIdB, 0, "key-B", null);
        service.create(reqA);
        // Different key, different snapshot — but same version still has active task → blocked.
        GenerationTaskService.CreateResult r2 = service.create(reqB);
        assertTrue(r2.blocked(), "同版本已有活跃任务时，不同幂等键也应被阻塞（AC05 禁止并行生成）");
        assertEquals(1, repo.all().size());
    }

    @Test
    void differentIdempotencyKeyDifferentVersionCreatesFreshTask() {
        UUID docId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID verA = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID verB = UUID.fromString("00000000-0000-0000-0000-000000000005");
        UUID snapIdA = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID snapIdB = UUID.fromString("00000000-0000-0000-0000-000000000004");
        var reqA = new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verA, snapIdA, 0, "key-A", null);
        var reqB = new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verB, snapIdB, 0, "key-B", null);
        service.create(reqA);
        GenerationTaskService.CreateResult r2 = service.create(reqB);
        assertFalse(r2.existing());
        assertFalse(r2.blocked());
        assertEquals(2, repo.all().size());
    }

    // ============================================================
    // Create: same-version single active
    // ============================================================

    @Test
    void versionWithActiveTaskBlocksReplacement() {
        UUID docId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID verId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID snapIdA = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID snapIdB = UUID.fromString("00000000-0000-0000-0000-000000000004");
        var reqA = new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapIdA, 0, "key-A", null);
        service.create(reqA);
        var reqB = new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapIdB, 0, "key-B", null);
        GenerationTaskService.CreateResult r2 = service.create(reqB);
        assertTrue(r2.blocked());
        assertEquals(repo.all().get(0).taskId(), r2.task().taskId());
        assertEquals(1, repo.all().size());
    }

    @Test
    void versionWithTerminalTaskAllowsNewGeneration() {
        UUID docId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID verId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID snapIdA = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID snapIdB = UUID.fromString("00000000-0000-0000-0000-000000000004");
        var reqA = new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapIdA, 0, "key-A", null);
        UUID taskId = service.create(reqA).task().taskId();
        repo.transition(taskId, GenerationTaskState.QUEUED,
                GenerationTaskState.FAILED, "OLD_FAILED", NOW);
        var reqB = new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapIdB, 0, "key-B", null);
        GenerationTaskService.CreateResult r2 = service.create(reqB);
        assertFalse(r2.blocked());
        assertEquals(2, repo.all().size());
    }

    @Test
    void generateRequiresSnapshotId() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        assertThrows(NullPointerException.class, () -> new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, null, 0, "k", null));
    }

    // ============================================================
    // Run: success path
    // ============================================================

    @Test
    void queuedTaskRunsToSuccess() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID snapId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        var created = service.create(new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapId, 0, "k", null));

        var runReq = new GenerationTaskService.RunRequest(created.task().taskId(),
                "任何事实文本", tplId, tpl);
        GenerationTaskService.RunResult result = service.run(runReq);

        assertNotNull(result.task());
        assertEquals(GenerationTaskState.SUCCEEDED, result.task().state());
        assertEquals(NOW, result.task().completedAt());
        assertNotNull(result.modelResult());
        assertTrue(result.modelResult().succeeded());
        assertNotNull(result.validationResult());
        assertTrue(result.validationResult().valid());
    }

    @Test
    void nonQueuedTaskDoesNotRun() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID snapId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        var created = service.create(new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapId, 0, "k", null));
        repo.transition(created.task().taskId(), GenerationTaskState.QUEUED,
                GenerationTaskState.FAILED, "PRE_FAIL", NOW);
        var runReq = new GenerationTaskService.RunRequest(created.task().taskId(),
                "fact", tplId, tpl);
        GenerationTaskService.RunResult result = service.run(runReq);
        assertEquals(GenerationTaskState.FAILED, result.task().state());
        assertNull(result.modelResult());
    }

    // ============================================================
    // Run: terminal model outcomes
    // ============================================================

    @Test
    void modelProviderFailureMarksTaskFailed() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID snapId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        var created = service.create(new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapId, 0, "k", null));
        service = with(FakeModelAdapter.failed("PROVIDER_ERROR"));

        var runReq = new GenerationTaskService.RunRequest(created.task().taskId(),
                "fact", tplId, tpl);
        GenerationTaskService.RunResult result = service.run(runReq);
        assertEquals(GenerationTaskState.FAILED, result.task().state());
        assertEquals("PROVIDER_ERROR", result.task().failureCode());
        assertNull(result.validationResult());
    }

    @Test
    void modelTimeoutMarksTaskTimedOut() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID snapId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        var created = service.create(new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapId, 0, "k", null));
        service = with(FakeModelAdapter.timeout());

        var runReq = new GenerationTaskService.RunRequest(created.task().taskId(),
                "fact", tplId, tpl);
        GenerationTaskService.RunResult result = service.run(runReq);
        assertEquals(GenerationTaskState.TIMED_OUT, result.task().state());
        assertEquals("MODEL_TIMEOUT", result.task().failureCode());
    }

    @Test
    void disabledProviderStopsTaskWithoutRetry() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID snapId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        var created = service.create(new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapId, 0, "k", null));
        service = with(FakeModelAdapter.disabled());

        var runReq = new GenerationTaskService.RunRequest(created.task().taskId(),
                "fact", tplId, tpl);
        GenerationTaskService.RunResult result = service.run(runReq);
        assertEquals(GenerationTaskState.PROVIDER_DISABLED, result.task().state());
        assertFalse(result.task().state().retryable());
    }

    @Test
    void modelStructureErrorHaltsFlow() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID snapId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        var created = service.create(new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapId, 0, "k", null));
        service = with(FakeModelAdapter.structureError());

        var runReq = new GenerationTaskService.RunRequest(created.task().taskId(),
                "fact", tplId, tpl);
        GenerationTaskService.RunResult result = service.run(runReq);
        assertEquals(GenerationTaskState.STRUCTURE_ERROR, result.task().state());
        assertEquals("INVALID_MODEL_OUTPUT", result.task().failureCode());
    }

    // ============================================================
    // Read
    // ============================================================

    @Test
    void readByIdReturnsRow() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID snapId = UUID.randomUUID();
        var created = service.create(new GenerationTaskService.CreateRequest(
                GenerationTask.Kind.GENERATE, docId, verId, snapId, 0, "k", null));
        Optional<GenerationTask> read = service.read(created.task().taskId());
        assertTrue(read.isPresent());
        assertEquals(GenerationTaskState.QUEUED, read.get().state());
    }
}

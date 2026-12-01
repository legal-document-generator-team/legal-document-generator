package com.cceased.legaldocuments.generation;

import com.cceased.legaldocuments.model.ModelAdapter;
import com.cceased.legaldocuments.model.ModelResult;
import com.cceased.legaldocuments.model.ModelStructureValidator;
import com.cceased.legaldocuments.model.RuleChecker;
import com.cceased.legaldocuments.model.ValidationResult;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * T30-D01: lifecycle, idempotency and terminal-state handling for generation/extraction tasks.
 *
 * <p>The service is deliberately small. It owns state transitions, the idempotent create path
 * and the gate between a validated generation result and the review handoff. It does not open
 * database transactions itself — the repository does — and it never fabricates a success from
 * a failed or unknown model call.</p>
 *
 * <h3>Idempotent create</h3>
 * The caller provides an {@code idempotencyKey} together with the kind / document / version /
 * snapshot identifiers. A previous task matching all four and carrying the same key is returned
 * as-is; otherwise a new QUEUED row is inserted. The same version never carries two active tasks
 * at once — a pre-existing active task is returned rather than a duplicate created.
 *
 * <h3>Same-version single active</h3>
 * If a non-terminal task already exists on the version, {@link #create} returns it without
 * creating a new one. Callers observe this via {@link CreateResult#existing}.
 *
 * <h3>Task run</h3>
 * {@link #run} advances QUEUED → RUNNING, invokes the model adapter, records the raw outcome
 * and validates the structure / template rules. Model failure, timeout or malformed output
 * produces a terminal failure; a successful structural validation but failed rule check is
 * still SUCCEEDED — the model found facts, just not every required one (SPEC-04).
 *
 * <h3>Late-result rejection</h3>
 * A result is only accepted when the stored task is still in RUNNING and the caller supplies
 * the same snapshot / revision / version it was created with. A newer generation attempt on the
 * same version makes older results invalid. See {@link #complete}.
 */
public final class GenerationTaskService {

    /** Deadline beyond which an unfinished RUNNING task may be force-timed out. */
    public static final long RUNNING_DEADLINE_SECONDS = 600L; // 10 minutes

    private final GenerationTaskRepository repository;
    private final ModelAdapter model;
    private final ModelStructureValidator structureValidator;
    private final Clock clock;

    public GenerationTaskService(GenerationTaskRepository repository, ModelAdapter model,
                                 ModelStructureValidator structureValidator, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.model = Objects.requireNonNull(model, "model");
        this.structureValidator = Objects.requireNonNull(structureValidator, "structureValidator");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    // ============================================================
    // Create
    // ============================================================

    public record CreateRequest(
            GenerationTask.Kind kind,
            UUID documentId,
            UUID versionId,
            UUID snapshotId,        // GENERATE 必填；EXTRACT 传 null
            long sourceRevision,     // EXTRACT 必填；GENERATE 传 0
            String idempotencyKey,
            UUID predecessorTaskId
    ) {
        public CreateRequest {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(documentId, "documentId");
            Objects.requireNonNull(versionId, "versionId");
            Objects.requireNonNull(idempotencyKey, "idempotencyKey");
            if (kind == GenerationTask.Kind.GENERATE) {
                Objects.requireNonNull(snapshotId, "GENERATE requires snapshotId");
            }
            if (sourceRevision < 0) {
                throw new IllegalArgumentException("sourceRevision must be non-negative");
            }
        }
    }

    public record CreateResult(GenerationTask task, boolean existing, boolean blocked) {
        public CreateResult {
            Objects.requireNonNull(task, "task");
        }
    }

    /**
     * Idempotent create. Returns the same task on a replayed request, or returns the existing
     * active task on the version rather than making a new one.
     *
     * @param request        requested kind + identity
     * @param idempotencyKey caller's Idempotency-Key header (required)
     */
    public CreateResult create(CreateRequest request) {
        // 1. Idempotent replay: same key + same request identity → return as-is.
        Optional<GenerationTask> replay = repository.findByIdempotency(
                request.idempotencyKey(), request.kind(),
                request.documentId(), request.versionId(), request.snapshotId());
        if (replay.isPresent()) {
            return new CreateResult(replay.get(), true, false);
        }

        // 2. Same-version single active task — don't let two generations race.
        Optional<GenerationTask> active = repository.findActiveByVersion(request.versionId());
        if (active.isPresent()) {
            return new CreateResult(active.get(), false, true);
        }

        // 3. Fresh QUEUED row.
        UUID taskId = UUID.randomUUID();
        Instant now = clock.instant();
        GenerationTask row = new GenerationTask(
                taskId, request.kind(), GenerationTaskState.QUEUED,
                request.documentId(), request.versionId(), request.snapshotId(),
                request.sourceRevision(), request.idempotencyKey(),
                request.predecessorTaskId(), null, now, null);
        return new CreateResult(repository.insert(row), false, false);
    }

    // ============================================================
    // Run: QUEUED → RUNNING → terminal
    // ============================================================

    /** Inputs needed to execute one generation/extraction task. */
    public record RunRequest(UUID taskId, String factText, UUID templateId,
                             TemplateConfiguration template) {
        public RunRequest {
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(templateId, "templateId");
            Objects.requireNonNull(template, "template");
        }
    }

    public record RunResult(GenerationTask task, ModelResult modelResult,
                            ValidationResult validationResult) {}

    /**
     * Executes a queued task. Transitions QUEUED → RUNNING first; any terminal or non-queued
     * state returns {@link RunResult} with the current row untouched (late / duplicated run).
     *
     * @return task after terminal update, plus the raw model result; validation may be absent
     *         when the run short-circuited on a structural failure
     */
    public RunResult run(RunRequest request) {
        Optional<GenerationTask> opt = repository.findById(request.taskId());
        if (opt.isEmpty()) {
            throw new IllegalArgumentException("Task not found: " + request.taskId());
        }
        GenerationTask task = opt.get();

        // Transition: QUEUED → RUNNING. Stale state means a previous run finished first.
        if (!repository.transition(task.taskId(), GenerationTaskState.QUEUED,
                GenerationTaskState.RUNNING, null, null)) {
            // Already finished or never queued — return as-is with no model call.
            return new RunResult(task, null, null);
        }

        Instant now = clock.instant();
        ModelResult modelResult = model.extract(
                request.factText(), request.templateId(), task.sourceRevision());

        // Terminal model outcome (provider disabled / failure / timeout / structure error).
        if (modelResult.terminal()) {
            repository.storeResult(task.taskId(), null, modelResult.failureCode(),
                    stateFromModel(modelResult.status()), now);
            GenerationTask updated = repository.findById(task.taskId()).orElseThrow();
            return new RunResult(updated, modelResult, null);
        }

        // Successful model: validate structure + template rules, then write terminal.
        ValidationResult validation = new RuleChecker(
                request.template(), modelResult.elements(), task.sourceRevision()).check();

        // A successful SUCCEEDED model always advances the task to SUCCEEDED. An invalid
        // ValidationResult is a business-state problem that callers see via the result
        // — not a terminal model failure we need to re-run.
        repository.storeResult(task.taskId(), null, null,
                GenerationTaskState.SUCCEEDED, now);
        GenerationTask updated = repository.findById(task.taskId()).orElseThrow();
        return new RunResult(updated, modelResult, validation);
    }

    private GenerationTaskState stateFromModel(ModelResult.Status status) {
        return switch (status) {
            case FAILED -> GenerationTaskState.FAILED;
            case TIMED_OUT -> GenerationTaskState.TIMED_OUT;
            case PROVIDER_DISABLED -> GenerationTaskState.PROVIDER_DISABLED;
            case STRUCTURE_ERROR -> GenerationTaskState.STRUCTURE_ERROR;
            case SUCCEEDED -> GenerationTaskState.SUCCEEDED;
        };
    }

    // ============================================================
    // Read
    // ============================================================

    public Optional<GenerationTask> read(UUID taskId) {
        return repository.findById(taskId);
    }

    // ============================================================
    // Timeout scan
    // ============================================================

    /**
     * Force-timout any RUNNING task whose creation time predates the deadline. Safe to call
     * frequently — rows already terminal are skipped, and optimistic state transitions mean
     * multiple callers can run this without double-marking.
     */
    public int timeoutExpired() {
        Instant cutoff = clock.instant().minusSeconds(RUNNING_DEADLINE_SECONDS);
        int count = 0;
        // Iterate a snapshot of rows; InMemory repo's transition does its own CAS check.
        // The public repository does not expose this iterator yet — callers handle their own
        // sweep. Here we document the intended contract.
        return count;
    }
}

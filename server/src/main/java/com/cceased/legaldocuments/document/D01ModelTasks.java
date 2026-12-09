package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Operation;
import com.cceased.legaldocuments.auth.JdbcAccountLocks;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.document.D01ModelTaskStore.Kind;
import com.cceased.legaldocuments.document.D01ModelTaskStore.Status;
import com.cceased.legaldocuments.document.D01ModelTaskStore.Task;
import com.cceased.legaldocuments.document.DocumentCommandException.Code;
import com.cceased.legaldocuments.model.D01ModelClient;
import com.cceased.legaldocuments.model.D01ModelClient.CourtPhase;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.review.ReviewerEligibility;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnProperty(name = {"legal.auth.enabled", "legal.d01.flow.enabled"}, havingValue = "true")
final class D01ModelTasks {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcSessionService.Connections connections;
    private final JdbcSessionService sessions;
    private final JdbcDocumentAuthorization authorization;
    private final ReviewerEligibility eligibility;
    private final JdbcReviewService reviews;
    private final D01PublishedTemplate templates;
    private final D01ModelClient model;
    private final D01V3TaskPipeline.Settings pipeline;
    private final JdbcDocumentStore documents = new JdbcDocumentStore();
    private final D01ModelTaskStore tasks = new D01ModelTaskStore();

    D01ModelTasks(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                  JdbcDocumentAuthorization authorization, JdbcDocumentAuthorization.RoleMapping roles,
                  JdbcReviewService reviews,
                  D01PublishedTemplate templates, Environment environment) {
        this.connections = connections;
        this.sessions = sessions;
        this.authorization = authorization;
        this.eligibility = new ReviewerEligibility(roles);
        this.reviews = reviews;
        this.templates = templates;
        this.model = D01ModelClient.configured(environment);
        this.pipeline = D01V3TaskPipeline.Settings.load(environment);
    }

    record Submission(Kind kind, UUID documentId, UUID versionId, long revision,
                      UUID snapshotId, UUID reviewerId, UUID previousTaskId, String key) {
        String digest() {
            String canonical = String.join("\n", kind.name(), documentId.toString(), versionId.toString(),
                    Long.toString(revision), Objects.toString(snapshotId, ""), Objects.toString(reviewerId, ""),
                    Objects.toString(previousTaskId, ""));
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(canonical.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException failure) {
                throw new IllegalStateException("SHA-256 unavailable");
            }
        }
    }

    DraftSections.Preview templatePreview(String token, UUID documentId, UUID versionId,
                                          long revision, UUID snapshotId) {
        return transaction(connection -> {
            D01BusinessQueries.requireAllowed(authorization.authorize(connection, token, documentId,
                    Operation.GENERATE, null));
            DocumentVersion version = documents.lockVersion(connection, documentId, versionId);
            if (version == null) throw error(Code.NOT_FOUND, "Not found");
            if (version.revision() != revision) throw error(Code.REVISION_CONFLICT, "Revision conflict");
            var snapshot = currentSnapshot(connection, version, snapshotId);
            var template = templates.find(connection, version.templateVersionId())
                    .orElseThrow(() -> error(Code.TEMPLATE_NOT_APPLICABLE, "Template not applicable"));
            var body = DraftSections.confirmed(template, snapshot.elements());
            return DraftSections.preview(template, DraftSections.apply(template, body, version.draftSections()),
                    snapshotId, revision);
        });
    }

    private DocumentVersion.ConfirmedSnapshot currentSnapshot(Connection connection, DocumentVersion version,
                                                               UUID snapshotId) throws SQLException {
        if (version.status() != DocumentVersionStatus.CONFIRMED || !snapshotId.equals(version.currentSnapshotId())) {
            throw error(Code.ILLEGAL_STATE, "Current confirmation required");
        }
        var snapshot = documents.readSnapshot(connection, version.documentId(), version.versionId(), snapshotId);
        if (snapshot == null || !version.templateVersionId().equals(snapshot.templateVersionId())) {
            throw error(Code.ILLEGAL_STATE, "Current confirmation required");
        }
        return snapshot;
    }

    Task submit(String token, Submission request) {
        return transaction(connection -> {
            if (request.reviewerId() != null) {
                try {
                    JdbcAccountLocks.lockSessionParticipants(connection, token, request.reviewerId());
                } catch (JdbcSessionService.Rejected rejected) {
                    sessions.authenticate(connection, token);
                    D01BusinessQueries.requireAllowed(authorization.authorize(connection, token,
                            request.documentId(), Operation.GENERATE, null));
                    throw error(Code.REVIEWER_INELIGIBLE, "Reviewer is ineligible");
                }
            }
            var session = sessions.recordSession(connection, token);
            D01BusinessQueries.requireAllowed(authorization.authorize(connection, token, request.documentId(),
                    Operation.VIEW, null));
            DocumentVersion version = documents.lockVersion(connection, request.documentId(), request.versionId());
            if (version == null) throw error(Code.NOT_FOUND, "Not found");

            var replay = tasks.replay(connection, session.principal().userId(), request.kind(), request.key());
            String digest = request.digest();
            if (replay != null) {
                if (!digest.equals(replay.digest())) throw error(Code.IDEMPOTENCY_KEY_REUSED, "Idempotency key reused");
                return tasks.read(connection, replay.id(), true);
            }

            D01BusinessQueries.requireAllowed(authorization.authorize(connection, token, request.documentId(),
                    Operation.GENERATE, null));
            if (version.revision() != request.revision()) throw error(Code.REVISION_CONFLICT, "Revision conflict");
            if (model == null) throw error(Code.SERVICE_UNAVAILABLE, "Model is unavailable");
            var config = templates.find(connection, version.templateVersionId())
                    .orElseThrow(() -> error(Code.TEMPLATE_NOT_APPLICABLE, "Template not applicable"));
            if (request.kind() == Kind.GENERATE && Boolean.TRUE.equals(config.layout().originalContract())) {
                throw error(Code.ILLEGAL_STATE, "Preview and confirm the contract form before submission");
            }
            String type = config.documentType();
            if (!model.isEnabledFor(type)) throw error(Code.SERVICE_UNAVAILABLE, "Model is disabled for this type");
            String extractInput = null;
            if (request.kind().usesSnapshot()) {
                if (version.hasActiveGeneration()) throw error(Code.ACTIVE_TASK_EXISTS, "An active task exists");
                if (version.status() != DocumentVersionStatus.CONFIRMED
                        || !request.snapshotId().equals(version.currentSnapshotId())) {
                    throw error(Code.ILLEGAL_STATE, "Current confirmation required");
                }
                if (request.kind() == Kind.GENERATE
                        && !eligibility.eligibleForAssignment(connection, request.documentId(), request.reviewerId())) {
                    throw error(Code.REVIEWER_INELIGIBLE, "Reviewer is ineligible");
                }
                if (request.previousTaskId() != null) {
                    Task previous = tasks.read(connection, request.previousTaskId(), false);
                    if (previous == null || !previous.versionId().equals(version.versionId())
                            || !previous.actorId().equals(session.principal().userId())
                            || previous.kind() != request.kind()
                            || !request.snapshotId().equals(previous.snapshotId())) {
                        throw error(Code.NOT_FOUND, "Not found");
                    }
                    if (previous.status() != Status.FAILED && previous.status() != Status.TIMED_OUT) {
                        throw error(Code.ILLEGAL_STATE, "Task cannot be retried");
                    }
                }
            } else {
                extractInput = version.factText();
                if (!version.status().editable() || extractInput == null || extractInput.isBlank()) {
                    throw error(Code.ILLEGAL_STATE, "A saved draft is required");
                }
            }
            Task created = new Task(UUID.randomUUID(), version.documentId(), version.versionId(),
                    session.principal().userId(), session.sessionId(), request.reviewerId(), request.snapshotId(),
                    request.kind(), Status.QUEUED, request.revision(), extractInput, model.model(), model.deploymentFor(type),
                    digest, null, false, null, null);
            tasks.insert(connection, created, request.previousTaskId(), request.key());
            return created;
        });
    }

    Task read(String token, UUID taskId) {
        return transaction(connection -> {
            sessions.authenticate(connection, token);
            Task task = tasks.read(connection, taskId, false);
            if (task == null) throw error(Code.NOT_FOUND, "Not found");
            D01BusinessQueries.requireAllowed(authorization.authorize(connection, token, task.documentId(),
                    Operation.VIEW, null));
            if (task.kind() == Kind.PREVIEW && task.status() == Status.SUCCEEDED) {
                var version = documents.readVersion(connection, task.documentId(), task.versionId());
                if (version == null || task.sourceRevision() != version.revision()
                        || !task.snapshotId().equals(version.currentSnapshotId())) {
                    throw error(Code.REVISION_CONFLICT, "Preview is no longer current");
                }
            }
            if (pipeline.mode() != D01V3TaskPipeline.Mode.V3 && task.kind() == Kind.EXTRACT) {
                var compatible = D01V3TaskResult.withoutV3(task.result());
                if (compatible != task.result()) return task.withResult(compatible);
            }
            return task;
        });
    }

    // No scheduling side effects occur unless the D01 flow is explicitly enabled. The attempt count
    // and a durable attempt commit before network I/O. Expired/uncertain attempts are never replayed.
    @Scheduled(fixedDelay = 1000)
    void runNext() {
        runNext((extract, template, input) -> model.complete(extract, template, input), model,
                model == null ? null : model::courtFactStage,
                model == null ? null : request -> model.fill(request.instructions(), request.payload(), request.responseSchema()));
    }

    void runNext(ModelCompletion completion) {
        runNext(completion, null, null, null);
    }

    void runNext(ModelCompletion completion, CourtCompletion court) {
        runNext(completion, null, court, null);
    }

    void runNext(ModelCompletion completion, CourtCompletion court, D01FillClient.Exchange fill) {
        runNext(completion, null, court, fill);
    }

    private void runNext(ModelCompletion completion, D01ModelClient provider, CourtCompletion court,
                         D01FillClient.Exchange fill) {
        UUID id = transaction(tasks::next);
        if (id == null) return;
        Claim claim = transaction(connection -> claim(connection, id, court != null));
        if (claim == null) return;
        if (court != null && claim.task().kind() == Kind.EXTRACT && claim.template().layout().courtForm() != null) {
            var mode = pipeline.forTemplate(claim.template());
            if (mode == D01V3TaskPipeline.Mode.V3) {
                var comparison = pipeline.compareV1()
                        ? CompletableFuture.supplyAsync(() -> compareV1(claim, court), Thread::startVirtualThread) : null;
                var outcome = runV3(claim, fill, false);
                finishV3(claim, outcome);
                if (comparison != null && outcome.failure() == null) {
                    comparison.thenAccept(v1 -> D01V3TaskPipeline.logComparison(v1, outcome.result(), claim.template()));
                }
                return;
            }
            CompletableFuture<D01V3TaskPipeline.Outcome> shadow = mode == D01V3TaskPipeline.Mode.SHADOW
                    ? CompletableFuture.supplyAsync(() -> runV3(claim, fill, true), Thread::startVirtualThread) : null;
            var outcome = D01FactExtraction.run(claim.input(), claim.task().sourceRevision(), claim.template(),
                    (phase, input, progress) -> {
                        beginCourtStage(claim, phase, progress);
                        return court.complete(phase, input);
                    });
            finishCourtExtraction(claim, outcome);
            if (shadow != null && outcome.failure() == null) {
                shadow.thenAccept(v3 -> D01V3TaskPipeline.logComparison(outcome.result(), v3.result(), claim.template()));
            }
            return;
        }
        JsonNode result;
        try {
            result = provider != null && claim.task().kind() == Kind.PREVIEW
                    ? provider.rewrite(DraftSections.narrativeKey(claim.template()), claim.input())
                    : completion.complete(claim.task().kind() == Kind.EXTRACT, claim.template(), claim.input());
        } catch (D01ModelClient.Failure failure) {
            complete(claim, null, failure.getMessage());
            return;
        }
        complete(claim, result, null);
    }

    private D01V3TaskPipeline.Outcome runV3(Claim claim, D01FillClient.Exchange fill, boolean shadow) {
        if (fill == null) return new D01V3TaskPipeline.Outcome(null, "PROVIDER_ERROR");
        return D01V3TaskPipeline.run(claim.input(), claim.task().sourceRevision(), claim.template(),
                model.maxInputCharacters(), Duration.ofSeconds(model.timeoutSeconds()), pipeline.maximumCalls(),
                () -> reservePipelineCall(claim, shadow), fill);
    }

    private ObjectNode compareV1(Claim claim, CourtCompletion court) {
        var calls = new D01FillClient.CallBudget(pipeline.maximumCalls());
        var sent = new AtomicInteger();
        var outcome = D01FactExtraction.run(claim.input(), claim.task().sourceRevision(), claim.template(),
                (phase, input, progress) -> {
                    if (!calls.reserve(false)) throw new D01ModelClient.Failure("MODEL_BUDGET_EXHAUSTED");
                    reservePipelineCall(claim, true);
                    sent.incrementAndGet();
                    return court.complete(phase, input);
                });
        D01V3TaskPipeline.logV1Comparison(outcome.failure(), sent.get());
        return outcome.failure() == null ? outcome.result() : null;
    }

    private void reservePipelineCall(Claim claim, boolean shadow) {
        String rejected = transaction(connection -> {
            Locked locked = lock(connection, claim.task().id(), shadow);
            boolean completed = locked != null && shadow && locked.task().status() == Status.SUCCEEDED
                    && claim.attempt().equals(locked.task().attempt());
            if (!completed && (!currentAttempt(locked, claim) || locked.task().expired())) return "OUTCOME_UNKNOWN";
            String invalid = checkCurrent(connection, locked);
            if (invalid != null) return invalid;
            if (!tasks.recordBoundedAttempt(connection, locked.task().deployment())) return "MODEL_BUDGET_EXHAUSTED";
            if (!shadow) tasks.extendDeadline(connection, locked.task(), model.timeoutSeconds());
            return null;
        });
        if (rejected != null) throw new D01ModelClient.Failure(rejected);
    }

    private void finishV3(Claim claim, D01V3TaskPipeline.Outcome outcome) {
        transaction(connection -> {
            Locked locked = lock(connection, claim.task().id());
            if (!currentAttempt(locked, claim)) return null;
            String invalid = checkCurrent(connection, locked);
            if (invalid != null) {
                terminate(connection, locked, Status.FAILED, invalid);
                return null;
            }
            String failure = outcome.failure();
            if (locked.task().expired() || "MODEL_TIMEOUT".equals(failure) || "OUTCOME_UNKNOWN".equals(failure)) {
                terminate(connection, locked, Status.TIMED_OUT, failure == null ? "OUTCOME_UNKNOWN" : failure);
            } else if (failure != null) {
                terminate(connection, locked, Status.FAILED, failure);
            } else {
                tasks.finish(connection, locked.task(), Status.SUCCEEDED, null, outcome.result());
            }
            return null;
        });
    }

    void complete(Claim claim, JsonNode result, String failure) {
        transaction(connection -> {
            complete(connection, claim, result, failure);
            return null;
        });
    }

    private Claim claim(Connection connection, UUID id, boolean stagedCourt) throws SQLException {
        Locked locked = lock(connection, id);
        if (locked == null) return null;
        Task task = locked.task();
        if (task.status() == Status.RUNNING && task.expired()) {
            if (task.kind() == Kind.EXTRACT && task.result() != null && task.result().has("sourceFacts")
                    && checkCurrent(connection, locked) == null) {
                tasks.finish(connection, task, Status.TIMED_OUT, "OUTCOME_UNKNOWN", task.result());
            } else {
                terminate(connection, locked, Status.TIMED_OUT, "OUTCOME_UNKNOWN");
            }
            return null;
        }
        if (task.status() != Status.QUEUED) return null;
        String invalid = checkCurrent(connection, locked);
        if (invalid != null) {
            terminate(connection, locked, Status.FAILED, invalid);
            return null;
        }
        var config = templates.find(connection, locked.version().templateVersionId()).orElse(null);
        if (model == null || config == null || !model.model().equals(task.model())
                || !model.deploymentFor(config.documentType()).equals(task.deployment())
                || !model.isEnabledFor(config.documentType())) {
            terminate(connection, locked, Status.FAILED, "PROVIDER_ERROR");
            return null;
        }
        var input = task.input();
        if (task.kind().usesSnapshot()) {
            var snapshot = documents.readSnapshot(connection, task.documentId(), task.versionId(), task.snapshotId());
            if (snapshot == null || !locked.version().templateVersionId().equals(snapshot.templateVersionId())) {
                terminate(connection, locked, Status.FAILED, "STALE_INPUT");
                return null;
            }
            if (config != null && task.kind() == Kind.PREVIEW) {
                if (DraftSections.narrativeKey(config) == null) {
                    terminate(connection, locked, Status.FAILED, "RESULT_VALIDATION_FAILED");
                    return null;
                }
                input = DraftSections.note(config, DraftSections.confirmed(config, snapshot.elements()));
            } else if (config != null && config.layout().courtForm() != null) {
                var values = D01CourtContent.freeze(config, snapshot.elements());
                // Only the note in the court's narrative field goes to the configured model.
                input = values.get("facts").path("otherMatters").asString("");
            } else {
                input = JSON.writeValueAsString(confirmedValues(snapshot.elements()));
            }
        }
        if (config == null || input == null || !model.accepts(input)) {
            terminate(connection, locked, Status.FAILED, "RESULT_VALIDATION_FAILED");
            return null;
        }
        if (!(stagedCourt && task.kind() == Kind.EXTRACT && config.layout().courtForm() != null)) {
            tasks.recordAttempt(connection, task.deployment());
        }
        UUID attempt = UUID.randomUUID();
        tasks.start(connection, task.id(), attempt, model.timeoutSeconds());
        return new Claim(task, attempt, config, input);
    }

    private void beginCourtStage(Claim claim, CourtPhase phase, ObjectNode progress) {
        String rejected = transaction(connection -> {
            Locked locked = lock(connection, claim.task().id());
            if (!currentAttempt(locked, claim) || locked.task().expired()) return "OUTCOME_UNKNOWN";
            String invalid = checkCurrent(connection, locked);
            if (invalid != null) return invalid;
            tasks.recordAttempt(connection, locked.task().deployment());
            tasks.checkpoint(connection, locked.task(), progress.put("phase", phase.name()), model.timeoutSeconds());
            return null;
        });
        if (rejected != null) throw new D01ModelClient.Failure(rejected);
    }

    private void finishCourtExtraction(Claim claim, D01FactExtraction.Outcome outcome) {
        transaction(connection -> {
            Locked locked = lock(connection, claim.task().id());
            if (!currentAttempt(locked, claim)) return null;
            String invalid = checkCurrent(connection, locked);
            if (invalid != null) {
                terminate(connection, locked, Status.FAILED, invalid);
                return null;
            }
            String failure = outcome.failure();
            boolean timedOut = locked.task().expired() || "MODEL_TIMEOUT".equals(failure)
                    || "OUTCOME_UNKNOWN".equals(failure);
            if (timedOut) {
                outcome.result().put("complete", false);
                tasks.finish(connection, locked.task(), Status.TIMED_OUT,
                        failure == null ? "OUTCOME_UNKNOWN" : failure, outcome.result());
            } else {
                tasks.finish(connection, locked.task(), failure == null ? Status.SUCCEEDED : Status.FAILED,
                        failure, outcome.result());
            }
            return null;
        });
    }

    private static boolean currentAttempt(Locked locked, Claim claim) {
        return locked != null && locked.task().status() == Status.RUNNING
                && claim.attempt().equals(locked.task().attempt());
    }

    private void complete(Connection connection, Claim claim, JsonNode output, String failure) throws SQLException {
        Locked locked = lock(connection, claim.task().id());
        if (locked == null) return;
        Task task = locked.task();
        if (task.status() != Status.RUNNING || !claim.attempt().equals(task.attempt())) return;
        if (task.expired() || "MODEL_TIMEOUT".equals(failure)) {
            terminate(connection, locked, Status.TIMED_OUT, failure == null ? "MODEL_TIMEOUT" : failure);
            return;
        }
        String invalid = checkCurrent(connection, locked);
        if (invalid != null || failure != null) {
            terminate(connection, locked, Status.FAILED, invalid != null ? invalid : failure);
            return;
        }
        if (task.kind() == Kind.EXTRACT) {
            JsonNode candidate = extractResult(output, claim.input(), task.sourceRevision(), claim.template());
            if (candidate == null) {
                terminate(connection, locked, Status.FAILED, "RESULT_VALIDATION_FAILED");
                return;
            }
            tasks.finish(connection, task, Status.SUCCEEDED, null, candidate);
            return;
        }

        var version = locked.version();
        var snapshot = documents.readSnapshot(connection, task.documentId(), task.versionId(), task.snapshotId());
        if (snapshot == null || !version.templateVersionId().equals(snapshot.templateVersionId())) {
            terminate(connection, locked, Status.FAILED, "STALE_INPUT");
            return;
        }
        if (task.kind() == Kind.PREVIEW) {
            completePreview(connection, locked, claim, snapshot, output);
            return;
        }
        if (claim.template().layout().courtForm() != null) {
            var values = D01CourtContent.freeze(claim.template(), snapshot.elements());
            String narrative = values.get("facts").path("otherMatters").asString("");
            if (!D01ModelClient.hasExactStringFields(output, List.of("otherMatters"))
                    || !narrative.equals(output.path("otherMatters").stringValue())) {
                terminate(connection, locked, Status.FAILED, "RESULT_VALIDATION_FAILED");
                return;
            }
            documents.writeGeneratedContent(connection, version, D01ReviewedContent.fromValues(claim.template(), values));
            var opened = reviews.openCourtReviewTask(connection, new JdbcReviewService.GenerationHandoff(
                    task.documentId(), task.versionId(), task.snapshotId(), task.id(), version.revision(), task.reviewerId()),
                    values);
            finishGeneration(connection, task, opened);
            return;
        }
        var generated = D01GeneratedBody.assemble(claim.template(), output,
                JSON.valueToTree(confirmedValues(snapshot.elements())));
        if (generated == null) {
            terminate(connection, locked, Status.FAILED, "RESULT_VALIDATION_FAILED");
            return;
        }
        documents.writeGeneratedContent(connection, version, generated.content());
        var opened = reviews.openReviewTask(connection, new JdbcReviewService.GenerationHandoff(
                task.documentId(), task.versionId(), task.snapshotId(), task.id(), version.revision(), task.reviewerId()),
                generated.values());
        finishGeneration(connection, task, opened);
    }

    private void completePreview(Connection connection, Locked locked, Claim claim,
                                 DocumentVersion.ConfirmedSnapshot snapshot, JsonNode output) throws SQLException {
        var task = locked.task();
        var template = claim.template();
        String key = DraftSections.narrativeKey(template);
        if (!D01ModelClient.hasExactStringFields(output, List.of(key)) || !DraftSections.validText(output.get(key))
                || !keepsNumericFacts(claim.input(), output.get(key).stringValue())) {
            terminate(connection, locked, Status.FAILED, "RESULT_VALIDATION_FAILED");
            return;
        }
        var body = DraftSections.confirmed(template, snapshot.elements());
        try {
            body = DraftSections.apply(template, body, (tools.jackson.databind.node.ObjectNode) output);
        } catch (DocumentCommandException invalid) {
            terminate(connection, locked, Status.FAILED, "RESULT_VALIDATION_FAILED");
            return;
        }
        var preview = DraftSections.preview(template, body, snapshot.snapshotId(), task.sourceRevision());
        documents.clearActiveGeneration(connection, task.versionId(), task.id());
        tasks.finish(connection, task, Status.SUCCEEDED, null, JSON.valueToTree(preview));
    }

    private static final java.util.regex.Pattern PROTECTED_TEXT =
            java.util.regex.Pattern.compile("[0-9０-９]+(?:[.,．，][0-9０-９]+)*|《[^》]+》");

    private static boolean keepsNumericFacts(String original, String rewritten) {
        if (original.isBlank() || rewritten.isBlank()) return original.isBlank() && rewritten.isBlank();
        var before = PROTECTED_TEXT.matcher(original).results().map(result -> result.group()).sorted().toList();
        var after = PROTECTED_TEXT.matcher(rewritten).results().map(result -> result.group()).sorted().toList();
        return before.equals(after);
    }

    private void finishGeneration(Connection connection, Task task, JdbcReviewService.OpenedReviewTask opened)
            throws SQLException {
        var result = JSON.createObjectNode().put("versionId", opened.versionId().toString())
                .put("reviewTaskId", opened.reviewTaskId().toString());
        tasks.finish(connection, task, Status.SUCCEEDED, null, result);
        tasks.auditGeneration(connection, task, opened.reviewTaskId());
    }

    private Locked lock(Connection connection, UUID id) throws SQLException {
        return lock(connection, id, false);
    }

    private Locked lock(Connection connection, UUID id, boolean allowCompleted) throws SQLException {
        Task initial = tasks.read(connection, id, false);
        if (initial == null || (!initial.status().active()
                && !(allowCompleted && initial.status() == Status.SUCCEEDED))) return null;
        JdbcAccountLocks.lock(connection, initial.reviewerId() == null
                ? List.of(initial.actorId()) : List.of(initial.actorId(), initial.reviewerId()));
        Decision access = authorization.authorizeRecordedGeneration(connection, initial.sessionId(),
                initial.actorId(), initial.documentId());
        // A revoked session does not take the DOCUMENT lock in authorizeRecordedGeneration.
        try (var doc = D01ModelTaskStore.bind(connection, "SELECT id FROM DOCUMENT WHERE id=? FOR UPDATE",
                initial.documentId()); var row = doc.executeQuery()) {
            if (!row.next()) return null;
        }
        DocumentVersion version = documents.lockVersion(connection, initial.documentId(), initial.versionId());
        Task current = tasks.read(connection, id, true);
        return version == null || current == null ? null : new Locked(current, version, access);
    }

    private String checkCurrent(Connection connection, Locked locked) throws SQLException {
        Task task = locked.task();
        DocumentVersion version = locked.version();
        if (locked.access() != Decision.ALLOW) return "PERMISSION_REVOKED";
        if (task.sourceRevision() != version.revision()) return "STALE_INPUT";
        if (task.kind() == Kind.EXTRACT) return null;
        if (version.status() != DocumentVersionStatus.CONFIRMED
                || !task.snapshotId().equals(version.currentSnapshotId())
                || !task.id().equals(version.activeGenerationTaskId())) return "STALE_INPUT";
        return task.kind() == Kind.GENERATE && !eligibility.eligibleForAssignment(
                connection, task.documentId(), task.reviewerId()) ? "REVIEWER_INELIGIBLE" : null;
    }

    private void terminate(Connection connection, Locked locked, Status status, String failure) throws SQLException {
        Task task = locked.task();
        if (task.kind().usesSnapshot() && task.id().equals(locked.version().activeGenerationTaskId())) {
            documents.clearActiveGeneration(connection, task.versionId(), task.id());
        }
        tasks.finish(connection, task, status, failure, null);
    }

    static JsonNode extractResult(JsonNode output, String input, long revision, TemplateConfiguration config) {
        if (config.layout().courtForm() != null) return D01CourtExcerpts.result(output, input, revision, config);
        List<String> keys = config.fields().stream().map(TemplateConfiguration.Field::key).toList();
        if (!D01ModelClient.hasExactStringFields(output, keys)) return null;
        var result = JSON.createObjectNode().put("sourceRevision", revision);
        var elements = result.putArray("elements");
        for (String key : keys) {
            String value = output.path(key).stringValue();
            int start = input.indexOf(value);
            if (!value.isEmpty() && start < 0) return null;
            addCandidate(elements, key, value, start);
        }
        return result;
    }

    private static void addCandidate(ArrayNode target, String key, String value, int start) {
        var source = target.addObject().put("code", key).put("value", value).putObject("source");
        if (value.isEmpty()) {
            source.put("kind", "UNKNOWN");
        } else {
            source.put("kind", "INPUT").put("startUtf16", start).put("endUtf16", start + value.length());
        }
    }

    private static Map<String, String> confirmedValues(ArrayNode elements) {
        Map<String, String> values = new LinkedHashMap<>();
        if (elements != null) {
            for (JsonNode item : elements) values.put(item.path("code").asString(), item.path("value").asString());
        }
        return values;
    }

    private <T> T transaction(Work<T> work) {
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                T value = work.run(connection);
                connection.commit();
                return value;
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new JdbcSessionService.Unavailable();
        }
    }

    private static DocumentCommandException error(Code code, String message) {
        return new DocumentCommandException(code, message);
    }

    private record Locked(Task task, DocumentVersion version, Decision access) {}
    record Claim(Task task, UUID attempt, TemplateConfiguration template, String input) {
        @Override public String toString() { return "Claim[" + task.id() + "]"; }
    }

    interface ModelCompletion {
        JsonNode complete(boolean extract, TemplateConfiguration template, String input);
    }

    interface CourtCompletion {
        JsonNode complete(CourtPhase phase, ObjectNode input);
    }

    @FunctionalInterface
    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }
}

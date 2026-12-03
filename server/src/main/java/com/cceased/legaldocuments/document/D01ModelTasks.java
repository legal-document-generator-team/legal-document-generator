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
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.review.ReviewerEligibility;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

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
            String extractInput = null;
            if (request.kind() == Kind.GENERATE) {
                if (version.hasActiveGeneration()) throw error(Code.ACTIVE_TASK_EXISTS, "An active task exists");
                if (version.status() != DocumentVersionStatus.CONFIRMED
                        || !request.snapshotId().equals(version.currentSnapshotId())) {
                    throw error(Code.ILLEGAL_STATE, "Current confirmation required");
                }
                if (!eligibility.eligibleForAssignment(connection, request.documentId(), request.reviewerId())) {
                    throw error(Code.REVIEWER_INELIGIBLE, "Reviewer is ineligible");
                }
                if (request.previousTaskId() != null) {
                    Task previous = tasks.read(connection, request.previousTaskId(), false);
                    if (previous == null || !previous.versionId().equals(version.versionId())
                            || !previous.actorId().equals(session.principal().userId())
                            || previous.kind() != Kind.GENERATE
                            || !request.snapshotId().equals(previous.snapshotId())) {
                        throw error(Code.NOT_FOUND, "Not found");
                    }
                    if (previous.status() != Status.FAILED && previous.status() != Status.TIMED_OUT) {
                        throw error(Code.ILLEGAL_STATE, "Task cannot be retried");
                    }
                }
            } else {
                var configuration = templates.find(connection, version.templateVersionId());
                if (configuration.isPresent() && configuration.get().layout().courtForm() != null) {
                    throw error(Code.ILLEGAL_STATE, "Enter court form fields directly");
                }
                extractInput = version.factText();
                if (!version.status().editable() || extractInput == null || extractInput.isBlank()) {
                    throw error(Code.ILLEGAL_STATE, "A saved draft is required");
                }
            }
            Task created = new Task(UUID.randomUUID(), version.documentId(), version.versionId(),
                    session.principal().userId(), session.sessionId(), request.reviewerId(), request.snapshotId(),
                    request.kind(), Status.QUEUED, request.revision(), extractInput, model.model(), model.deployment(),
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
            return task;
        });
    }

    // No scheduling side effects occur unless the D01 flow is explicitly enabled. A reservation
    // and a durable attempt commit before network I/O. Expired/uncertain attempts are never replayed.
    @Scheduled(fixedDelay = 1000)
    void runNext() {
        runNext((extract, template, input) -> model.complete(extract, template, input));
    }

    void runNext(ModelCompletion completion) {
        UUID id = transaction(tasks::next);
        if (id == null) return;
        Claim claim = transaction(connection -> claim(connection, id));
        if (claim == null) return;
        JsonNode result;
        try {
            result = completion.complete(claim.task().kind() == Kind.EXTRACT, claim.template(), claim.input());
        } catch (D01ModelClient.Failure failure) {
            complete(claim, null, failure.getMessage());
            return;
        }
        complete(claim, result, null);
    }

    void complete(Claim claim, JsonNode result, String failure) {
        transaction(connection -> {
            complete(connection, claim, result, failure);
            return null;
        });
    }

    private Claim claim(Connection connection, UUID id) throws SQLException {
        Locked locked = lock(connection, id);
        if (locked == null) return null;
        Task task = locked.task();
        if (task.status() == Status.RUNNING && task.expired()) {
            terminate(connection, locked, Status.TIMED_OUT, "OUTCOME_UNKNOWN");
            return null;
        }
        if (task.status() != Status.QUEUED) return null;
        String invalid = checkCurrent(connection, locked);
        if (invalid != null) {
            terminate(connection, locked, Status.FAILED, invalid);
            return null;
        }
        if (model == null || !model.model().equals(task.model()) || !model.deployment().equals(task.deployment())) {
            terminate(connection, locked, Status.FAILED, "PROVIDER_ERROR");
            return null;
        }
        var config = templates.find(connection, locked.version().templateVersionId()).orElse(null);
        var input = task.input();
        if (task.kind() == Kind.GENERATE) {
            var snapshot = documents.readSnapshot(connection, task.documentId(), task.versionId(), task.snapshotId());
            if (snapshot == null || !locked.version().templateVersionId().equals(snapshot.templateVersionId())) {
                terminate(connection, locked, Status.FAILED, "STALE_INPUT");
                return null;
            }
            if (config != null && config.layout().courtForm() != null) {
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
        if (!tasks.reserve(connection, model.deployment(), model.calls())) {
            terminate(connection, locked, Status.FAILED, "MODEL_QUOTA_EXHAUSTED");
            return null;
        }
        UUID attempt = UUID.randomUUID();
        tasks.start(connection, task.id(), attempt, model.timeoutSeconds());
        return new Claim(task, attempt, config, input);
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

    private void finishGeneration(Connection connection, Task task, JdbcReviewService.OpenedReviewTask opened)
            throws SQLException {
        var result = JSON.createObjectNode().put("versionId", opened.versionId().toString())
                .put("reviewTaskId", opened.reviewTaskId().toString());
        tasks.finish(connection, task, Status.SUCCEEDED, null, result);
        tasks.auditGeneration(connection, task, opened.reviewTaskId());
    }

    private Locked lock(Connection connection, UUID id) throws SQLException {
        Task initial = tasks.read(connection, id, false);
        if (initial == null || !initial.status().active()) return null;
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
        return eligibility.eligibleForAssignment(connection, task.documentId(), task.reviewerId())
                ? null : "REVIEWER_INELIGIBLE";
    }

    private void terminate(Connection connection, Locked locked, Status status, String failure) throws SQLException {
        Task task = locked.task();
        if (task.kind() == Kind.GENERATE && task.id().equals(locked.version().activeGenerationTaskId())) {
            documents.clearActiveGeneration(connection, task.versionId(), task.id());
        }
        tasks.finish(connection, task, status, failure, null);
    }

    private static JsonNode extractResult(JsonNode output, String input, long revision, TemplateConfiguration config) {
        var result = JSON.createObjectNode().put("sourceRevision", revision);
        var elements = result.putArray("elements");
        for (var field : config.fields()) {
            String value = output.path(field.key()).stringValue();
            var item = elements.addObject().put("code", field.key()).put("value", value);
            var source = item.putObject("source");
            if (value.isEmpty()) {
                source.put("kind", "UNKNOWN");
            } else {
                int start = input.indexOf(value);
                if (start < 0) return null;
                source.put("kind", "INPUT").put("startUtf16", start).put("endUtf16", start + value.length());
            }
        }
        return result;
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

    @FunctionalInterface
    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }
}

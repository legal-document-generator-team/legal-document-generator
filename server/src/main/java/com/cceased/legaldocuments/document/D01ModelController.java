package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.common.IdempotencyKey;
import com.cceased.legaldocuments.document.D01ModelTaskStore.Kind;
import com.cceased.legaldocuments.document.D01ModelTaskStore.Task;
import com.cceased.legaldocuments.document.DocumentCommandException.Code;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.cceased.legaldocuments.document.D01Http.*;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnProperty(name = {"legal.auth.enabled", "legal.d01.flow.enabled"}, havingValue = "true")
final class D01ModelController {
    private static final String VERSION = "/documents/{documentId}/versions/{versionId}";
    private final D01ModelTasks tasks;

    D01ModelController(D01ModelTasks tasks) { this.tasks = tasks; }

    @PostMapping(VERSION + "/extraction-tasks")
    ResponseEntity<?> extract(HttpServletRequest request, @PathVariable UUID documentId, @PathVariable UUID versionId) {
        String token = bearer(request);
        String key = idempotency(request);
        long expected = revision(body(request, Set.of("expectedRevision")));
        return submission(tasks.submit(token, new D01ModelTasks.Submission(
                Kind.EXTRACT, documentId, versionId, expected, null, null, null, key)));
    }

    @PostMapping(VERSION + "/generation-previews")
    ResponseEntity<?> templatePreview(HttpServletRequest request, @PathVariable UUID documentId,
                                      @PathVariable UUID versionId) {
        String token = bearer(request);
        JsonNode data = body(request, Set.of("expectedRevision", "snapshotId"));
        return ok(200, tasks.templatePreview(token, documentId, versionId, revision(data), uuid(data, "snapshotId")));
    }

    @PostMapping(VERSION + "/generation-tasks")
    ResponseEntity<?> generate(HttpServletRequest request, @PathVariable UUID documentId, @PathVariable UUID versionId) {
        return generate(request, documentId, versionId, null);
    }

    @PostMapping(VERSION + "/generation-tasks/{taskId}/retries")
    ResponseEntity<?> generate(HttpServletRequest request, @PathVariable UUID documentId, @PathVariable UUID versionId,
                               @PathVariable UUID taskId) {
        String token = bearer(request);
        String key = idempotency(request);
        JsonNode data = body(request, Set.of("expectedRevision", "snapshotId", "reviewerId", "mode"));
        boolean preview = data.has("mode");
        if (preview && (!"PREVIEW".equals(data.path("mode").asString()) || data.has("reviewerId"))) throw invalid();
        var result = tasks.submit(token, new D01ModelTasks.Submission(preview ? Kind.PREVIEW : Kind.GENERATE,
                documentId, versionId, revision(data), uuid(data, "snapshotId"),
                preview ? null : uuid(data, "reviewerId"), taskId, key));
        return submission(result);
    }

    @GetMapping("/ai-tasks/{taskId}")
    ResponseEntity<?> read(HttpServletRequest request, @PathVariable UUID taskId) {
        Task task = tasks.read(bearer(request), taskId);
        if (task.kind() == Kind.GENERATE && "RESULT_VALIDATION_FAILED".equals(task.failure())) {
            return error(422, task.failure(), "Generated content does not satisfy the bound template");
        }
        var data = response(task);
        data.put("documentId", task.documentId());
        data.put("versionId", task.versionId());
        if (task.failure() != null) data.put("failureCode", task.failure());
        if (task.result() != null) data.put("result", task.result());
        if (task.snapshotId() != null) data.put("snapshotId", task.snapshotId());
        return ok(200, data);
    }

    private static ResponseEntity<?> submission(Task task) {
        return ok(task.status().active() ? 202 : 200, response(task));
    }

    private static Map<String, Object> response(Task task) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("taskId", task.id());
        data.put("kind", task.kind());
        data.put("status", task.status());
        if (task.kind() != Kind.GENERATE) data.put("sourceRevision", task.sourceRevision());
        return data;
    }

    static String idempotency(HttpServletRequest request) {
        var values = request.getHeaders("Idempotency-Key");
        if (values == null || !values.hasMoreElements()) {
            throw new DocumentCommandException(Code.IDEMPOTENCY_KEY_REQUIRED, "Idempotency key required");
        }
        String key = values.nextElement();
        if (values.hasMoreElements() || !IdempotencyKey.isValid(key)) throw invalid();
        return key;
    }
}

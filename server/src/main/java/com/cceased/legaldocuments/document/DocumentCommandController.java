package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The five approved D01 business routes over the existing draft and review services. It adds no
 * authorization rule of its own: every command re-authenticates and re-checks the current grant
 * in its own transaction. Bodies are bounded and never logged.
 */
@RestController
@ConditionalOnProperty(name = "legal.auth.enabled", havingValue = "true")
@ConditionalOnProperty(name = "legal.d01.flow.enabled", havingValue = "false", matchIfMissing = true)
public final class DocumentCommandController {
    public static final String CREATE_PATH = "/api/v1/documents";
    public static final String VERSION_PATH = "/api/v1/documents/{documentId}/versions/{versionId}";
    public static final String DRAFT_PATH = "/api/v1/documents/{documentId}/versions/{versionId}/draft";
    public static final String CONFIRMATION_PATH =
            "/api/v1/documents/{documentId}/versions/{versionId}/confirmations";
    public static final String REVIEW_SUBMISSION_PATH =
            "/api/v1/documents/{documentId}/versions/{versionId}/review-submissions";
    public static final String DECISION_PATH = "/api/v1/review-tasks/{reviewTaskId}/decisions";

    private static final int MAX_BODY = 1_048_576;
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Set<String> CREATE_FIELDS = Set.of("templateVersionId");
    private static final Set<String> REVISION_FIELDS = Set.of("expectedRevision");
    private static final Set<String> SUBMISSION_FIELDS =
            Set.of("expectedRevision", "snapshotId", "reviewerId");
    private static final Set<String> DECISION_FIELDS = Set.of("expectedRevision", "decision", "opinion");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Logger LOG = LoggerFactory.getLogger(DocumentCommandController.class);

    private final JdbcDraftService drafts;
    private final JdbcReviewService reviews;
    private final JdbcSessionService sessions;

    public DocumentCommandController(JdbcDraftService drafts, JdbcReviewService reviews,
                                     JdbcSessionService sessions) {
        this.drafts = drafts;
        this.reviews = reviews;
        this.sessions = sessions;
    }

    @PostMapping(CREATE_PATH)
    public void create(HttpServletRequest request, HttpServletResponse response) throws IOException {
        respond(request, response, token -> {
            JsonNode body = object(request, CREATE_FIELDS);
            UUID templateVersionId = requiredUuid(body, "templateVersionId");
            JdbcDraftService.CreatedDocument created = drafts.createDocument(token, templateVersionId);
            return new Payload(201, Map.of(
                    "documentId", created.documentId().toString(),
                    "versionId", created.versionId().toString(),
                    "versionNo", created.versionNo(),
                    "status", created.status().name(),
                    "revision", created.revision()));
        });
    }

    @GetMapping(VERSION_PATH)
    public void readVersion(@PathVariable String documentId, @PathVariable String versionId,
                            HttpServletRequest request, HttpServletResponse response) throws IOException {
        respond(request, response, false, token -> new Payload(200,
                versionData(drafts.readVersion(token, uuid(documentId), uuid(versionId)))));
    }

    @PatchMapping(DRAFT_PATH)
    public void saveDraft(@PathVariable String documentId, @PathVariable String versionId,
                          HttpServletRequest request, HttpServletResponse response) throws IOException {
        respond(request, response, token -> {
            UUID document = uuid(documentId);
            UUID version = uuid(versionId);
            DraftPatchParser.ParsedPatch parsed = DraftPatchParser.parse(textBody(request));
            JdbcDraftService.SaveResult result = drafts.saveDraft(token, document, version, parsed);
            return new Payload(200, Map.of(
                    "versionId", result.versionId().toString(),
                    "status", result.status().name(),
                    "revision", result.revision()));
        });
    }

    @PostMapping(CONFIRMATION_PATH)
    public void confirm(@PathVariable String documentId, @PathVariable String versionId,
                        HttpServletRequest request, HttpServletResponse response) throws IOException {
        respond(request, response, token -> {
            UUID document = uuid(documentId);
            UUID version = uuid(versionId);
            long expectedRevision = requiredRevision(object(request, REVISION_FIELDS));
            JdbcDraftService.ConfirmationResult result =
                    drafts.confirm(token, document, version, expectedRevision);
            return new Payload(200, Map.of(
                    "snapshotId", result.snapshotId().toString(),
                    "status", result.status().name(),
                    "revision", result.revision()));
        });
    }

    @PostMapping(REVIEW_SUBMISSION_PATH)
    public void submitForReview(@PathVariable String documentId, @PathVariable String versionId,
                                HttpServletRequest request, HttpServletResponse response) throws IOException {
        respond(request, response, token -> {
            UUID document = uuid(documentId);
            UUID version = uuid(versionId);
            JsonNode body = object(request, SUBMISSION_FIELDS);
            long expectedRevision = requiredRevision(body);
            UUID snapshotId = requiredUuid(body, "snapshotId");
            UUID reviewerId = requiredUuid(body, "reviewerId");
            JdbcReviewService.OpenedReviewTask result = reviews.submitForReview(
                    token, document, version, expectedRevision, snapshotId, reviewerId);
            return new Payload(200, Map.of(
                    "reviewTaskId", result.reviewTaskId().toString(),
                    "versionId", result.versionId().toString(),
                    "status", result.status().name(),
                    "revision", result.revision()));
        });
    }

    @PostMapping(DECISION_PATH)
    public void decide(@PathVariable String reviewTaskId,
                       HttpServletRequest request, HttpServletResponse response) throws IOException {
        respond(request, response, token -> {
            UUID task = uuid(reviewTaskId);
            JsonNode body = object(request, DECISION_FIELDS);
            long expectedRevision = requiredRevision(body);
            ReviewDecisionValue decision = decision(body);
            String opinion = optionalText(body, "opinion");
            JdbcReviewService.DecisionResult result =
                    reviews.decide(token, task, expectedRevision, decision, opinion);
            return new Payload(200, Map.of(
                    "reviewTaskId", result.reviewTaskId().toString(),
                    "decisionId", result.decisionId().toString(),
                    "versionId", result.versionId().toString(),
                    "status", result.status().name(),
                    "revision", result.revision()));
        });
    }

    private void respond(HttpServletRequest request, HttpServletResponse response, Command command)
            throws IOException {
        respond(request, response, true, command);
    }

    private void respond(HttpServletRequest request, HttpServletResponse response, boolean requireJson,
                         Command command) throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        UUID requestId = UUID.randomUUID();
        String token = request.isSecure() ? bearer(request) : null;
        if (token == null) {
            error(response, requestId, 401, "UNAUTHENTICATED");
            return;
        }
        try {
            sessions.authenticate(token);
        } catch (JdbcSessionService.Rejected rejected) {
            error(response, requestId, 401, "UNAUTHENTICATED");
            return;
        } catch (JdbcSessionService.Unavailable unavailable) {
            error(response, requestId, 503, "SERVICE_UNAVAILABLE");
            return;
        }
        if (requireJson) {
            String contentType = request.getContentType();
            if (contentType == null
                    || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                error(response, requestId, 400, "INVALID_REQUEST");
                return;
            }
        }
        try {
            Payload payload = command.run(token);
            data(response, requestId, payload.status(), payload.data());
        } catch (DocumentCommandException failure) {
            error(response, requestId, status(failure.code()), failure.code().name());
        } catch (IllegalArgumentException invalid) {
            error(response, requestId, 400, "INVALID_REQUEST");
        } catch (RuntimeException failure) {
            LOG.warn("Document command failed, requestId={}", requestId);
            error(response, requestId, 500, "INTERNAL_ERROR");
        }
    }

    private static Map<String, Object> versionData(DocumentVersion.View view) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documentId", view.documentId().toString());
        data.put("versionId", view.versionId().toString());
        data.put("versionNo", view.versionNo());
        data.put("revision", view.revision());
        data.put("status", view.status().name());
        data.put("templateVersionId", view.templateVersionId().toString());
        data.put("parentVersionId", view.parentVersionId() == null ? null : view.parentVersionId().toString());
        data.put("currentSnapshotId",
                view.currentSnapshotId() == null ? null : view.currentSnapshotId().toString());
        data.put("factText", view.factText());
        data.put("elements", view.elements());
        data.put("body", view.body());
        return data;
    }

    private static JsonNode object(HttpServletRequest request, Set<String> allowed) throws IOException {
        final JsonNode root;
        try {
            root = JSON.readTree(textBody(request));
        } catch (JacksonException invalid) {
            throw invalid();
        }
        if (root == null || !root.isObject() || !allowed.containsAll(root.propertyNames())) {
            throw invalid();
        }
        return root;
    }

    private static String textBody(HttpServletRequest request) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (bytes.length > MAX_BODY) {
            throw invalid();
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static long requiredRevision(JsonNode body) {
        JsonNode revision = body.get("expectedRevision");
        if (revision == null || !revision.isIntegralNumber() || !revision.canConvertToLong()
                || revision.longValue() < 0) {
            throw invalid();
        }
        return revision.longValue();
    }

    private static UUID requiredUuid(JsonNode body, String name) {
        JsonNode node = body.get(name);
        if (node == null || !node.isString()) {
            throw invalid();
        }
        return uuid(node.stringValue());
    }

    private static UUID uuid(String text) {
        try {
            UUID id = UUID.fromString(text);
            if (!id.toString().equalsIgnoreCase(text)) {
                throw invalid();
            }
            return id;
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
    }

    private static ReviewDecisionValue decision(JsonNode body) {
        JsonNode node = body.get("decision");
        if (node == null || !node.isString()) {
            throw invalid();
        }
        try {
            return ReviewDecisionValue.valueOf(node.stringValue());
        } catch (IllegalArgumentException unsupported) {
            throw invalid();
        }
    }

    private static String optionalText(JsonNode body, String name) {
        if (!body.has(name)) {
            return null;
        }
        JsonNode node = body.get(name);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            throw invalid();
        }
        return node.stringValue();
    }

    private static String bearer(HttpServletRequest request) {
        var headers = request.getHeaders(HttpHeaders.AUTHORIZATION);
        if (headers == null || !headers.hasMoreElements()) {
            return null;
        }
        String value = headers.nextElement();
        if (headers.hasMoreElements() || !value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = value.substring(7);
        return TOKEN.matcher(token).matches() ? token : null;
    }

    private static void data(HttpServletResponse response, UUID requestId, int status,
                             Map<String, Object> data) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.getWriter().write(JSON.writeValueAsString(
                Map.of("requestId", requestId.toString(), "data", data)));
    }

    private static void error(HttpServletResponse response, UUID requestId, int status, String code)
            throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (status == 401) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        response.getWriter().write(JSON.writeValueAsString(Map.of("requestId", requestId.toString(),
                "error", Map.of("code", code, "message", message(code), "details", Map.of()))));
    }

    private static int status(DocumentCommandException.Code code) {
        return switch (code) {
            case INVALID_REQUEST, IDEMPOTENCY_KEY_REQUIRED -> 400;
            case UNAUTHENTICATED -> 401;
            case ACTION_FORBIDDEN -> 403;
            case NOT_FOUND -> 404;
            case REVISION_CONFLICT, ILLEGAL_STATE, ACTIVE_TASK_EXISTS, IDEMPOTENCY_KEY_REUSED -> 409;
            case VALIDATION_FAILED, TEMPLATE_NOT_APPLICABLE, REJECTION_REASON_REQUIRED,
                    REVIEWER_INELIGIBLE -> 422;
            case SERVICE_UNAVAILABLE -> 503;
            case INTERNAL_ERROR -> 500;
        };
    }

    private static String message(String code) {
        return switch (code) {
            case "INVALID_REQUEST" -> "Invalid request";
            case "UNAUTHENTICATED" -> "Authentication required";
            case "ACTION_FORBIDDEN" -> "Action forbidden";
            case "NOT_FOUND" -> "Resource not found";
            case "REVISION_CONFLICT" -> "Revision conflict";
            case "ILLEGAL_STATE" -> "Illegal state";
            case "ACTIVE_TASK_EXISTS" -> "An active generation task exists";
            case "VALIDATION_FAILED" -> "Content does not satisfy the bound template";
            case "TEMPLATE_NOT_APPLICABLE" -> "Template not applicable";
            case "REJECTION_REASON_REQUIRED" -> "A rejection opinion is required";
            case "REVIEWER_INELIGIBLE" -> "Reviewer is not eligible";
            case "SERVICE_UNAVAILABLE" -> "Service unavailable";
            default -> "Request failed";
        };
    }

    private static DocumentCommandException invalid() {
        return new DocumentCommandException(DocumentCommandException.Code.INVALID_REQUEST, "Invalid request");
    }

    private record Payload(int status, Map<String, Object> data) {
    }

    @FunctionalInterface
    private interface Command {
        Payload run(String token) throws IOException;
    }
}

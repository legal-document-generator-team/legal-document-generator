package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.administration.JdbcGrantAdministration;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Grant;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.cceased.legaldocuments.document.D01Http.*;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnProperty(name = {"legal.auth.enabled", "legal.d01.flow.enabled"}, havingValue = "true")
final class D01BusinessController {
    private static final String VERSION = "/documents/{documentId}/versions/{versionId}";
    private final JdbcDraftService drafts;
    private final JdbcReviewService reviews;
    private final D01BusinessQueries queries;
    private final JdbcGrantAdministration grants;
    private final ObjectProvider<JdbcDocumentPurge> purge;

    D01BusinessController(JdbcDraftService drafts, JdbcReviewService reviews,
                          D01BusinessQueries queries, JdbcGrantAdministration grants,
                          ObjectProvider<JdbcDocumentPurge> purge) {
        this.drafts = drafts;
        this.reviews = reviews;
        this.queries = queries;
        this.grants = grants;
        this.purge = purge;
    }

    @GetMapping("/templates")
    ResponseEntity<?> templates(HttpServletRequest request) {
        return ok(200, Map.of("templates", queries.templates(bearer(request))));
    }

    @PostMapping("/documents")
    ResponseEntity<?> create(HttpServletRequest request) {
        String token = bearer(request);
        JsonNode data = body(request, Set.of("templateVersionId", "title"));
        JsonNode title = data.path("title");
        if (!title.isMissingNode() && !title.isNull() && !title.isString()) throw invalid();
        return ok(201, drafts.createDocument(token, uuid(data, "templateVersionId"), title.asString(null)));
    }

    @GetMapping("/documents")
    ResponseEntity<?> list(HttpServletRequest request, @RequestParam(defaultValue = "") String cursor,
                           @RequestParam(defaultValue = "20") int limit) {
        return ok(200, queries.documents(bearer(request), cursor(cursor), limit(limit)));
    }

    @DeleteMapping("/documents/{documentId}")
    ResponseEntity<?> delete(HttpServletRequest request, @PathVariable UUID documentId) {
        var service = purge.getIfAvailable();
        if (service == null) return error(404, "NOT_FOUND", "Document unavailable");
        return switch (service.delete(bearer(request), documentId)) {
            case "DELETED" -> ResponseEntity.noContent().build();
            case "UNAUTHENTICATED" -> error(401, "UNAUTHENTICATED", "Authentication required");
            case "NOT_FOUND" -> error(404, "NOT_FOUND", "Document unavailable");
            case "ACTION_FORBIDDEN" -> error(403, "ACTION_FORBIDDEN", "Permanent deletion is not permitted");
            case "DOCUMENT_HAS_DERIVATIVES" -> error(409, "DOCUMENT_HAS_DERIVATIVES",
                    "Delete the derived documents first");
            case "DOCUMENT_BUSY" -> error(409, "DOCUMENT_BUSY", "Wait for generation or export to finish");
            default -> throw new JdbcSessionService.Unavailable();
        };
    }

    @GetMapping("/admin/documents")
    ResponseEntity<?> managedDocuments(HttpServletRequest request, @RequestParam(defaultValue = "") String cursor,
                                       @RequestParam(defaultValue = "20") int limit) {
        return ok(200, queries.managedDocuments(bearer(request), cursor(cursor), limit(limit)));
    }

    @GetMapping("/documents/{documentId}/versions")
    ResponseEntity<?> history(HttpServletRequest request, @PathVariable UUID documentId,
                              @RequestParam(defaultValue = "0") int beforeVersion) {
        if (beforeVersion < 0) throw invalid();
        return ok(200, Map.of("versions", queries.history(bearer(request), documentId, beforeVersion, 20)));
    }

    @PostMapping(VERSION + "/revisions")
    ResponseEntity<?> derive(HttpServletRequest request, @PathVariable UUID documentId, @PathVariable UUID versionId) {
        String token = bearer(request);
        long expected = revision(body(request, Set.of("expectedRevision")));
        return ok(200, drafts.derive(token, documentId, versionId, expected));
    }

    @GetMapping(VERSION)
    ResponseEntity<?> read(HttpServletRequest request, @PathVariable UUID documentId, @PathVariable UUID versionId) {
        return ok(200, drafts.readVersion(bearer(request), documentId, versionId));
    }

    @PostMapping(VERSION + "/court-form-drafts")
    ResponseEntity<?> copyToCourtDraft(HttpServletRequest request, @PathVariable UUID documentId,
                                        @PathVariable UUID versionId) {
        String token = bearer(request);
        String key = D01ModelController.idempotency(request);
        var supplied = body(request, Set.of("templateVersionId", "expectedRevision"));
        UUID target = uuid(supplied, "templateVersionId");
        Long expectedRevision = supplied.has("expectedRevision") ? revision(supplied) : null;
        return ok(201, drafts.copyToCourtDraft(token, documentId, versionId, target, key, expectedRevision));
    }

    @GetMapping(VERSION + "/court-form-source")
    ResponseEntity<?> courtDraftSource(HttpServletRequest request, @PathVariable UUID documentId,
                                       @PathVariable UUID versionId) {
        return ok(200, drafts.courtDraftSource(bearer(request), documentId, versionId));
    }

    @GetMapping(VERSION + "/form-fields")
    ResponseEntity<?> formFields(HttpServletRequest request, @PathVariable UUID documentId,
                                 @PathVariable UUID versionId) {
        return ok(200, drafts.formFields(bearer(request), documentId, versionId));
    }

    @GetMapping(VERSION + "/court-form-fields")
    ResponseEntity<?> courtFormFields(HttpServletRequest request, @PathVariable UUID documentId,
                                      @PathVariable UUID versionId) {
        return ok(200, drafts.courtFormFields(bearer(request), documentId, versionId));
    }

    @PatchMapping(VERSION + "/draft")
    ResponseEntity<?> save(HttpServletRequest request, @PathVariable UUID documentId, @PathVariable UUID versionId) {
        String token = bearer(request);
        var patch = DraftPatchParser.parse(body(request, Set.of("expectedRevision", "factText", "elements", "manualBody", "draftSections", "draftSnapshotId")));
        var saved = drafts.saveDraft(token, documentId, versionId, patch);
        return ok(200, Map.of("versionId", saved.versionId(), "revision", saved.revision(), "status", saved.status()));
    }

    @PostMapping(VERSION + "/validations")
    ResponseEntity<?> validate(HttpServletRequest request, @PathVariable UUID documentId, @PathVariable UUID versionId) {
        String token = bearer(request);
        long expected = revision(body(request, Set.of("expectedRevision")));
        var issues = drafts.validate(token, documentId, versionId, expected).stream()
                .map(code -> Map.of("code", code, "kind", "MISSING", "message", "请核对该字段"))
                .toList();
        return ok(200, Map.of("valid", issues.isEmpty(), "issues", issues, "revision", expected));
    }

    @PostMapping(VERSION + "/confirmations")
    ResponseEntity<?> confirm(HttpServletRequest request, @PathVariable UUID documentId, @PathVariable UUID versionId) {
        String token = bearer(request);
        return ok(200, drafts.confirm(token, documentId, versionId,
                revision(body(request, Set.of("expectedRevision")))));
    }

    @PostMapping(VERSION + "/review-submissions")
    ResponseEntity<?> submitForReview(HttpServletRequest request, @PathVariable UUID documentId,
                                      @PathVariable UUID versionId) {
        String token = bearer(request);
        JsonNode data = body(request, Set.of("expectedRevision", "snapshotId", "reviewerId"));
        return ok(200, reviews.submitForReview(token, documentId, versionId, revision(data),
                uuid(data, "snapshotId"), uuid(data, "reviewerId")));
    }

    @GetMapping("/documents/{documentId}/eligible-reviewers")
    ResponseEntity<?> reviewers(HttpServletRequest request, @PathVariable UUID documentId,
                                @RequestParam(defaultValue = "") String cursor,
                                @RequestParam(defaultValue = "20") int limit) {
        return ok(200, queries.reviewers(bearer(request), documentId, cursor(cursor), limit(limit)));
    }

    @PutMapping("/admin/documents/{documentId}/grants/{accountId}/{action}")
    ResponseEntity<?> grant(HttpServletRequest request, @PathVariable UUID documentId, @PathVariable UUID accountId,
                            @PathVariable Grant action) {
        String token = bearer(request);
        JsonNode active = body(request, Set.of("active")).path("active");
        if (!active.isBoolean()) throw invalid();
        try {
            var result = grants.setActive(token, documentId, accountId, action, active.booleanValue());
            D01BusinessQueries.requireAllowed(result.decision());
            return ok(200, Map.of("active", active.booleanValue()));
        } catch (SQLException failure) {
            throw new JdbcSessionService.Unavailable();
        }
    }

    @PutMapping("/admin/documents/{documentId}/grants/by-login/{action}")
    ResponseEntity<?> grantByLogin(HttpServletRequest request, @PathVariable UUID documentId,
                                   @PathVariable Grant action) {
        String token = bearer(request);
        JsonNode data = body(request, Set.of("loginName", "active"));
        JsonNode name = data.path("loginName");
        JsonNode active = data.path("active");
        if (!name.isString() || name.stringValue().isBlank()
                || name.stringValue().codePointCount(0, name.stringValue().length()) > 255 || !active.isBoolean()) {
            throw invalid();
        }
        try {
            var result = grants.setActiveByLogin(token, documentId, name.stringValue(), action, active.booleanValue());
            D01BusinessQueries.requireAllowed(result.decision());
            return ok(200, Map.of("active", active.booleanValue(), "changed", result.changed()));
        } catch (SQLException failure) {
            throw new JdbcSessionService.Unavailable();
        }
    }

    @GetMapping("/review-tasks")
    ResponseEntity<?> reviewTasks(HttpServletRequest request, @RequestParam(defaultValue = "OPEN") String status,
                                  @RequestParam(defaultValue = "") String cursor,
                                  @RequestParam(defaultValue = "20") int limit) {
        if (!Set.of("OPEN", "DECIDED").contains(status)) throw invalid();
        return ok(200, queries.reviewTasks(bearer(request), status, cursor(cursor), limit(limit)));
    }

    @GetMapping("/admin/audit-events")
    ResponseEntity<?> grantAudit(HttpServletRequest request, @RequestParam(defaultValue = "") String documentId,
                                 @RequestParam(defaultValue = "") String from,
                                 @RequestParam(defaultValue = "") String to,
                                 @RequestParam(defaultValue = "") String cursor,
                                 @RequestParam(defaultValue = "20") int limit) {
        String token = bearer(request);
        Instant start = auditDate(from);
        Instant end = auditDate(to);
        if (start != null && end != null && !start.isBefore(end)) throw invalid();
        return ok(200, queries.grantAudit(token, uuid(documentId), start, end, cursor(cursor), limit(limit)));
    }

    private static Instant auditDate(String value) {
        if (value.isEmpty()) return null;
        try {
            Instant date = Instant.parse(value);
            if (date.isBefore(Instant.EPOCH) || !date.isBefore(Instant.parse("9999-12-31T00:00:00Z"))) {
                throw invalid();
            }
            return date;
        } catch (DateTimeParseException failure) {
            throw invalid();
        }
    }

    @PostMapping("/review-tasks/{reviewTaskId}/decisions")
    ResponseEntity<?> decide(HttpServletRequest request, @PathVariable UUID reviewTaskId) {
        String token = bearer(request);
        JsonNode data = body(request, Set.of("expectedRevision", "decision", "opinion"));
        String decision = data.path("decision").asString("");
        if (!Set.of("APPROVED", "REJECTED").contains(decision)) throw invalid();
        JsonNode opinion = data.get("opinion");
        if (opinion != null && !opinion.isNull() && !opinion.isString()) throw invalid();
        return ok(200, reviews.decide(token, reviewTaskId, revision(data), ReviewDecisionValue.valueOf(decision),
                opinion == null || opinion.isNull() ? null : opinion.stringValue()));
    }
}

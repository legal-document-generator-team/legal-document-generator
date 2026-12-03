package com.cceased.legaldocuments.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cceased.legaldocuments.auth.FailClosedAuthenticationFilter;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.export.D01ExportConfiguration;
import com.cceased.legaldocuments.export.D01ExportController;
import com.cceased.legaldocuments.review.JdbcReviewService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DocumentCommandHttpTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String LOAN_FORM = "["
            + "{\"code\":\"plaintiffName\",\"value\":\"虚构原告张三\",\"source\":{\"kind\":\"MANUAL\"}},"
            + "{\"code\":\"defendantName\",\"value\":\"虚构被告李四\",\"source\":{\"kind\":\"MANUAL\"}},"
            + "{\"code\":\"claimAmount\",\"value\":\"100 元\",\"source\":{\"kind\":\"MANUAL\"}},"
            + "{\"code\":\"facts\",\"value\":\"虚构借款事实\","
            + "\"source\":{\"kind\":\"INPUT\",\"startUtf16\":0,\"endUtf16\":6}},"
            + "{\"code\":\"evidence\",\"value\":\"虚构借条一份\",\"source\":{\"kind\":\"UNKNOWN\"}}]";

    @EnableAutoConfiguration
    @Import({FailClosedAuthenticationFilter.class, DocumentCommandController.class,
            DocumentApiConfiguration.class, D01ExportConfiguration.class, D01ExportController.class,
            D01FlowConfiguration.class, D01BusinessController.class, D01BusinessQueries.class, D01HttpErrors.class})
    static class CommandTestApplication {
    }

    @TempDir
    Path temporary;

    @Test
    void readsBackTheSavedVersionSurvivingConfirmAndKeepsFailedReadsClosed() throws Exception {
        Path keys = temporary.resolve("read-back.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (var database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
                 var app = start(database, keys, keyPassword)) {
                String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
                String token = database.login();
                UUID template = database.publishD01Template(database.user);

                var created = create(client, base, token, template);
                UUID document = UUID.fromString(created.path("documentId").asString());
                UUID version = UUID.fromString(created.path("versionId").asString());
                String versionUrl = base + "/api/v1/documents/" + document + "/versions/" + version;

                assertEquals(200, send(client, versionUrl + "/draft", "PATCH", token,
                        patch(0, LOAN_FORM)).statusCode());

                var saved = send(client, versionUrl, "GET", token, null);
                assertEquals(200, saved.statusCode());
                var savedData = data(saved);
                assertEquals(document.toString(), savedData.path("documentId").asString());
                assertEquals(version.toString(), savedData.path("versionId").asString());
                assertEquals(template.toString(), savedData.path("templateVersionId").asString());
                assertEquals(1, savedData.path("revision").asLong());
                assertEquals("DRAFT", savedData.path("status").asString());
                assertEquals(5, savedData.path("elements").size());
                assertTrue(savedData.path("currentSnapshotId").isNull());

                var confirmed = confirm(client, base, token, document, version, 1);
                String snapshot = confirmed.path("snapshotId").asString();
                var confirmedRead = send(client, versionUrl, "GET", token, null);
                assertEquals(200, confirmedRead.statusCode());
                assertEquals(2, data(confirmedRead).path("revision").asLong());
                assertEquals("CONFIRMED", data(confirmedRead).path("status").asString());
                assertEquals(snapshot, data(confirmedRead).path("currentSnapshotId").asString());

                var unauthenticated = send(client, versionUrl, "GET", null, null);
                assertError(unauthenticated, 401, "UNAUTHENTICATED");
                var missing = send(client, base + "/api/v1/documents/" + UUID.randomUUID() + "/versions/"
                        + version, "GET", token, null);
                assertError(missing, 404, "NOT_FOUND");
            }
        }
    }

    @Test
    void formalPagesUseTitlesAndManageByExactLoginWithDocumentScopedPermissions() throws Exception {
        Path keys = temporary.resolve("titles-and-grants.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (var database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            UUID template = database.publishD01Template(database.user);
            UUID manager = database.newUser("test-manager");
            UUID reviewer = newReviewer(database);
            try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
                 var app = start(database, keys, keyPassword, "legal.d01.flow.enabled=true",
                         "legal.d01.template-version-id=" + template)) {
                String root = "https://localhost:" + app.getEnvironment().getProperty("local.server.port") + "/api/v1";
                String creator = database.login();
                String management = database.loginAs("test-manager");
                String reviewerToken = database.loginAs("synthetic-reviewer");
                String title = "虚构借款一案";
                var fields = JSON.createObjectNode().put("templateVersionId", template.toString()).put("title", "  " + title + "  ");
                var named = send(client, root + "/documents", "POST", creator, fields.toString());
                assertEquals(201, named.statusCode(), named.body());
                assertEquals(title, data(named).path("title").asString());
                assertTrue(data(named).path("createdAt").asString().endsWith("Z"));
                String doc = data(named).path("documentId").asString();
                String version = data(named).path("versionId").asString();
                var duplicate = send(client, root + "/documents", "POST", creator, fields.toString());
                assertEquals(201, duplicate.statusCode(), duplicate.body());
                UUID duplicateId = UUID.fromString(data(duplicate).path("documentId").asString());
                fields.remove("title");
                var legacy = send(client, root + "/documents", "POST", creator, fields.toString());
                assertEquals(201, legacy.statusCode(), legacy.body());
                assertTrue(data(legacy).path("title").isNull());
                assertError(send(client, root + "/documents", "POST", creator,
                        fields.put("title", "案".repeat(81)).toString()), 400, "INVALID_REQUEST");

                String admin = root + "/admin/documents";
                assertError(send(client, admin, "GET", null, null), 401, "UNAUTHENTICATED");
                assertEquals(0, data(send(client, admin, "GET", management, null)).path("documents").size());
                database.grant(UUID.fromString(doc), manager, "MANAGE_GRANTS");
                database.grant(duplicateId, manager, "MANAGE_GRANTS");
                database.grant(duplicateId, manager, "VIEW");
                var first = data(send(client, admin + "?limit=1", "GET", management, null));
                assertEquals(1, first.path("documents").size());
                var second = data(send(client, admin + "?limit=1&cursor=" + first.path("nextCursor").asString(),
                        "GET", management, null));
                assertEquals(1, second.path("documents").size());
                assertTrue(second.path("nextCursor").isNull());
                var rows = List.of(first.path("documents").get(0), second.path("documents").get(0));
                for (var row : rows) {
                    if (doc.equals(row.path("documentId").asString())) {
                        assertTrue(row.path("title").isNull());
                    } else {
                        assertEquals(title, row.path("title").asString());
                    }
                    assertTrue(row.path("versionId").isMissingNode());
                }
                assertError(send(client, root + "/documents/" + doc + "/versions/" + version, "GET", management, null),
                        404, "NOT_FOUND");
                String grants = admin + "/" + doc + "/grants/by-login/";
                var grant = JSON.createObjectNode().put("loginName", "synthetic-reviewer").put("active", true);
                assertError(send(client, grants + "VIEW", "PUT", creator, grant.toString()), 403, "ACTION_FORBIDDEN");
                assertError(send(client, grants + "VIEW", "PUT", management,
                        grant.put("loginName", "Synthetic-reviewer").toString()), 404, "NOT_FOUND");
                grant.put("loginName", "synthetic-reviewer");
                assertTrue(data(send(client, grants + "VIEW", "PUT", management, grant.toString())).path("changed").asBoolean());
                assertEquals(false, data(send(client, grants + "VIEW", "PUT", management, grant.toString())).path("changed").asBoolean());
                assertEquals(200, send(client, grants + "REVIEW", "PUT", management, grant.toString()).statusCode());
                assertEquals(200, send(client, root + "/documents/" + doc + "/versions/" + version,
                        "GET", reviewerToken, null).statusCode());

                String versionUrl = root + "/documents/" + doc + "/versions/" + version;
                assertEquals(200, send(client, versionUrl + "/draft", "PATCH", creator, patch(0, flowElements())).statusCode());
                var confirmed = confirm(client, root.substring(0, root.length() - "/api/v1".length()), creator,
                        UUID.fromString(doc), UUID.fromString(version), 1);
                var submission = JSON.createObjectNode().put("expectedRevision", 2)
                        .put("snapshotId", confirmed.path("snapshotId").asString()).put("reviewerId", reviewer.toString());
                assertEquals(200, send(client, versionUrl + "/review-submissions", "POST", creator, submission.toString()).statusCode());
                var pending = data(send(client, root + "/review-tasks", "GET", reviewerToken, null)).path("tasks").get(0);
                assertEquals(title, pending.path("title").asString());
                assertEquals("PENDING_REVIEW", pending.path("versionStatus").asString());
                assertEquals(version, pending.path("versionId").asString());

                String decision = root + "/review-tasks/" + pending.path("reviewTaskId").asString() + "/decisions";
                var rejection = JSON.createObjectNode().put("expectedRevision", pending.path("revision").asLong())
                        .put("decision", "REJECTED").put("opinion", "");
                assertError(send(client, decision, "POST", reviewerToken, rejection.toString()), 422, "REJECTION_REASON_REQUIRED");
                var rejected = send(client, decision, "POST", reviewerToken,
                        rejection.put("opinion", "请补充虚构还款日期").toString());
                assertEquals(200, rejected.statusCode(), rejected.body());
                assertEquals("REJECTED", data(rejected).path("status").asString());

                assertEquals(200, send(client, grants + "VIEW", "PUT", management, grant.put("active", false).toString()).statusCode());
                assertEquals(0, data(send(client, root + "/review-tasks", "GET", reviewerToken, null)).path("tasks").size());
                assertError(send(client, versionUrl, "GET", reviewerToken, null), 404, "NOT_FOUND");
                assertEquals(200, send(client, grants + "MANAGE_GRANTS", "PUT", management,
                        grant.put("loginName", "test-manager").toString()).statusCode());
                assertError(send(client, grants + "VIEW", "PUT", management, grant.toString()), 404, "NOT_FOUND");
                assertEquals(1, data(send(client, admin, "GET", management, null)).path("documents").size());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void ordinaryFormInputReachesExportedDocxThroughTheFrozenReviewBody(boolean flowEnabled) throws Exception {
        Path keys = temporary.resolve("ordinary-flow.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (var database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            UUID template = database.publishD01Template(database.user);
            try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
                 var app = start(database, keys, keyPassword, "legal.d01.flow.enabled=" + flowEnabled,
                         "legal.d01.template-version-id=" + template)) {
                String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
                String token = database.login();
                UUID reviewer = newReviewer(database);

                var created = create(client, base, token, template);
                UUID document = UUID.fromString(created.path("documentId").asString());
                UUID version = UUID.fromString(created.path("versionId").asString());
                assertEquals(1, created.path("versionNo").asInt());
                assertEquals("DRAFT", created.path("status").asString());
                String versionUrl = base + "/api/v1/documents/" + document + "/versions/" + version;
                String formUrl = versionUrl + "/form-fields";
                if (flowEnabled) {
                    assertError(send(client, formUrl, "GET", null, null), 401, "UNAUTHENTICATED");
                    assertError(send(client, formUrl.replace(version.toString(), UUID.randomUUID().toString()),
                            "GET", token, null), 404, "NOT_FOUND");
                    var form = data(send(client, formUrl, "GET", token, null));
                    assertEquals(template.toString(), form.path("templateVersionId").asString());
                    assertEquals(List.of("plaintiff", "defendant", "claims", "facts", "evidence"),
                            form.path("fields").valueStream().map(field -> field.path("code").asString()).toList());
                    assertTrue(form.path("fields").get(0).path("required").asBoolean());
                }

                var saved = send(client, base + "/api/v1/documents/" + document + "/versions/" + version
                        + "/draft", "PATCH", token, patch(0, flowEnabled ? flowElements() : LOAN_FORM));
                assertEquals(200, saved.statusCode());
                assertEquals(1, data(saved).path("revision").asLong());

                var confirmed = confirm(client, base, token, document, version, 1);
                UUID snapshot = UUID.fromString(confirmed.path("snapshotId").asString());
                assertEquals("CONFIRMED", confirmed.path("status").asString());
                assertEquals(2, confirmed.path("revision").asLong());

                database.grant(document, reviewer, "VIEW");
                database.grant(document, reviewer, "REVIEW");
                if (flowEnabled) {
                    assertError(send(client, formUrl, "GET", database.loginAs("synthetic-reviewer"), null),
                            403, "ACTION_FORBIDDEN");
                }
                String submission = "{\"expectedRevision\":2,\"snapshotId\":\"" + snapshot
                        + "\",\"reviewerId\":\"" + reviewer + "\"}";
                var submitted = send(client, versionUrl + "/review-submissions", "POST", token, submission);
                assertEquals(200, submitted.statusCode());
                assertEquals("PENDING_REVIEW", data(submitted).path("status").asString());
                assertEquals(3, data(submitted).path("revision").asLong());
                UUID task = UUID.fromString(data(submitted).path("reviewTaskId").asString());
                assertError(send(client, versionUrl + "/review-submissions", "POST", token, submission),
                        409, "REVISION_CONFLICT");
                if (flowEnabled) {
                    var read = data(send(client, versionUrl, "GET", token, null));
                    assertEquals(task.toString(), read.path("reviewTaskId").asString());
                }

                var approved = send(client, base + "/api/v1/review-tasks/" + task + "/decisions",
                        "POST", database.loginAs("synthetic-reviewer"),
                        "{\"expectedRevision\":3,\"decision\":\"APPROVED\",\"opinion\":\"虚构通过\"}");
                assertEquals(200, approved.statusCode());
                assertEquals("APPROVED", data(approved).path("status").asString());
                assertEquals(4, data(approved).path("revision").asLong());

                // The reviewer preview and the export both read this frozen six-section body.
                JdbcReviewService reviews = app.getBean(JdbcReviewService.class);
                var reviewed = reviews.readReviewBody(database.loginAs("synthetic-reviewer"), task);
                assertEquals(List.of("title", "parties", "claims", "facts", "evidence", "signature"),
                        List.copyOf(reviewed.sections().keySet()));
                assertEquals("民事起诉状", reviewed.sections().get("title"));
                assertEquals("虚构原告张三；虚构被告李四", reviewed.sections().get("parties"));
                assertTrue(reviewed.sections().get("parties").contains("虚构原告张三"));
                assertTrue(reviewed.sections().get("parties").contains("虚构被告李四"));
                assertEquals("100 元", reviewed.sections().get("claims"));
                assertEquals("虚构借款事实", reviewed.sections().get("facts"));
                assertEquals("虚构借条一份", reviewed.sections().get("evidence"));
                assertEquals("", reviewed.sections().get("signature"));

                // The original form elements remain saved in the ordinary client contract shape.
                String stored = database.readElementsJson(document, version);
                assertTrue(stored.contains(flowEnabled ? "\"code\":\"plaintiff\"" : "\"code\":\"plaintiffName\""));
                assertTrue(stored.contains(flowEnabled ? "\"code\":\"defendant\"" : "\"code\":\"defendantName\""));
                assertTrue(stored.contains(flowEnabled ? "\"sourceKind\"" : "\"source\""));

                var exported = export(client, base, token, document, version);
                assertEquals(200, exported.statusCode());
                assertEquals(DOCX, exported.headers().firstValue("Content-Type").orElseThrow());
                assertTrue(exported.headers().firstValue("Content-Disposition").orElseThrow()
                        .contains("D01-v1.docx"));
                List<String> paragraphs = documentParagraphs(exported.body());
                for (String value : reviewed.sections().values()) {
                    if (!value.isEmpty()) {
                        assertTrue(paragraphs.contains(value),
                                "DOCX must contain the reviewed section value");
                    }
                }
                assertTrue(paragraphs.contains("民事起诉状"));
                assertTrue(paragraphs.contains("当事人信息"));
                assertTrue(paragraphs.contains("诉讼请求"));
                assertTrue(paragraphs.contains("事实与理由"));
            }
        }
    }

    @Test
    void rejectsUnapprovedWrongVersionAndUnmappableBodies() throws Exception {
        Path keys = temporary.resolve("ordinary-rejections.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (var database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
                 var app = start(database, keys, keyPassword)) {
                String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
                String token = database.login();
                UUID template = database.publishD01Template(database.user);
                UUID reviewer = newReviewer(database);

                // A confirmed but unapproved version is still refused.
                var unapproved = create(client, base, token, template);
                UUID deniedDocument = UUID.fromString(unapproved.path("documentId").asString());
                UUID deniedVersion = UUID.fromString(unapproved.path("versionId").asString());
                assertEquals(200, send(client, base + "/api/v1/documents/" + deniedDocument
                        + "/versions/" + deniedVersion + "/draft", "PATCH", token,
                        patch(0, LOAN_FORM)).statusCode());
                confirm(client, base, token, deniedDocument, deniedVersion, 1);
                assertExportError(export(client, base, token, deniedDocument, deniedVersion),
                        409, "ILLEGAL_STATE");

                // A version belonging to another document is not an export target.
                var other = create(client, base, token, template);
                UUID otherDocument = UUID.fromString(other.path("documentId").asString());
                assertEquals(200, send(client, base + "/api/v1/documents/" + otherDocument
                        + "/versions/" + other.path("versionId").asString() + "/draft", "PATCH", token,
                        patch(0, LOAN_FORM)).statusCode());
                assertExportError(export(client, base, token, deniedDocument,
                        UUID.fromString(other.path("versionId").asString())), 404, "NOT_FOUND");

                // An unmappable client code is rejected at submission, before a task is created.
                var unmappable = create(client, base, token, template);
                UUID mappedDocument = UUID.fromString(unmappable.path("documentId").asString());
                UUID mappedVersion = UUID.fromString(unmappable.path("versionId").asString());
                String unknown = "[{\"code\":\"unknown\",\"value\":\"虚构值\","
                        + "\"source\":{\"kind\":\"MANUAL\"}}]";
                assertEquals(200, send(client, base + "/api/v1/documents/" + mappedDocument
                        + "/versions/" + mappedVersion + "/draft", "PATCH", token,
                        patch(0, unknown)).statusCode());
                var mappedConfirm = confirm(client, base, token, mappedDocument, mappedVersion, 1);
                database.grant(mappedDocument, reviewer, "VIEW");
                database.grant(mappedDocument, reviewer, "REVIEW");
                var rejected = send(client, base + "/api/v1/documents/" + mappedDocument
                        + "/versions/" + mappedVersion + "/review-submissions", "POST", token,
                        "{\"expectedRevision\":2,\"snapshotId\":\""
                                + mappedConfirm.path("snapshotId").asString() + "\",\"reviewerId\":\""
                                + reviewer + "\"}");
                assertError(rejected, 422, "VALIDATION_FAILED");
                assertEquals(DocumentVersionStatus.CONFIRMED,
                        app.getBean(JdbcDraftService.class)
                                .readVersion(token, mappedDocument, mappedVersion).status());
            }
        }
    }

    @Test
    void mapsConflictValidationForbiddenAndMissingTargets() throws Exception {
        Path keys = temporary.resolve("command-errors.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (var database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
                 var app = start(database, keys, keyPassword)) {
                String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
                String token = database.login();
                UUID template = database.publishD01Template(database.user);
                UUID outsider = database.newUser("synthetic-outsider");

                var created = create(client, base, token, template);
                UUID document = UUID.fromString(created.path("documentId").asString());
                UUID version = UUID.fromString(created.path("versionId").asString());

                var conflict = send(client, base + "/api/v1/documents/" + document + "/versions/" + version
                        + "/draft", "PATCH", token, patch(7, LOAN_FORM));
                assertError(conflict, 409, "REVISION_CONFLICT");

                String duplicateCodes = "["
                        + "{\"code\":\"party\",\"value\":\"甲\",\"source\":{\"kind\":\"MANUAL\"}},"
                        + "{\"code\":\"party\",\"value\":\"乙\",\"source\":{\"kind\":\"MANUAL\"}}]";
                var saved = send(client, base + "/api/v1/documents/" + document + "/versions/" + version
                        + "/draft", "PATCH", token, patch(0, duplicateCodes));
                assertEquals(200, saved.statusCode());
                var invalid = send(client, base + "/api/v1/documents/" + document + "/versions/" + version
                        + "/confirmations", "POST", token, "{\"expectedRevision\":1}");
                assertError(invalid, 422, "VALIDATION_FAILED");

                database.grant(document, outsider, "VIEW");
                var forbidden = send(client, base + "/api/v1/documents/" + document + "/versions/" + version
                        + "/draft", "PATCH", database.loginAs("synthetic-outsider"),
                        patch(1, LOAN_FORM));
                assertError(forbidden, 403, "ACTION_FORBIDDEN");

                var missing = send(client, base + "/api/v1/documents/" + UUID.randomUUID() + "/versions/"
                        + UUID.randomUUID() + "/draft", "PATCH", token, patch(0, LOAN_FORM));
                assertError(missing, 404, "NOT_FOUND");
            }
        }
    }

    @Test
    void readsGrantAuditOnlyWithTheSeparateRoleAndCurrentDocumentGrant() throws Exception {
        Path keys = temporary.resolve("grant-audit.p12");
        String keyPassword = UUID.randomUUID().toString();
        String auditRole = "SYNTHETIC_GRANT_AUDITOR";
        try (var database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            UUID template = database.publishD01Template(database.user);
            UUID manager = database.newUser("synthetic-auditor");
            UUID roleOnly = database.newUser("synthetic-auditor-without-grant");
            database.assignRole(manager, auditRole);
            database.assignRole(roleOnly, auditRole);
            try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
                 var app = start(database, keys, keyPassword, "legal.d01.flow.enabled=true",
                         "legal.d01.template-version-id=" + template, "legal.auth.grant-audit-role=" + auditRole)) {
                String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
                String creatorToken = database.login();
                String managerToken = database.loginAs("synthetic-auditor");
                String roleOnlyToken = database.loginAs("synthetic-auditor-without-grant");
                UUID document = UUID.fromString(create(client, base, creatorToken, template).path("documentId").asString());
                UUID other = UUID.fromString(create(client, base, creatorToken, template).path("documentId").asString());
                database.grant(document, database.user, "MANAGE_GRANTS");
                database.grant(document, manager, "MANAGE_GRANTS");
                database.grant(other, manager, "MANAGE_GRANTS");

                String root = base + "/api/v1/admin/audit-events?documentId=";
                String query = root + document;
                assertError(send(client, query, "GET", null, null), 401, "UNAUTHENTICATED");
                assertError(send(client, query, "GET", creatorToken, null), 403, "ACTION_FORBIDDEN");
                assertError(send(client, query, "GET", roleOnlyToken, null), 404, "NOT_FOUND");
                assertError(send(client, root, "GET", managerToken, null), 400, "INVALID_REQUEST");
                assertError(send(client, query + "&from=2026-12-03T00:00:00Z&to=2026-12-02T00:00:00Z",
                        "GET", managerToken, null), 400, "INVALID_REQUEST");

                String grant = base + "/api/v1/admin/documents/" + document + "/grants/" + roleOnly + "/";
                assertEquals(200, send(client, grant + "VIEW", "PUT", managerToken, "{\"active\":true}").statusCode());
                assertEquals(200, send(client, grant + "REVIEW", "PUT", managerToken, "{\"active\":true}").statusCode());
                var response = send(client, query + "&limit=1", "GET", managerToken, null);
                assertEquals(200, response.statusCode());
                assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
                var first = data(response);
                var event = first.path("events").get(0);
                assertEquals(manager.toString(), event.path("actorId").asString());
                assertEquals("synthetic-auditor", event.path("actorLoginName").asString());
                assertEquals(document.toString(), event.path("documentId").asString());
                assertEquals(roleOnly.toString(), event.path("accountId").asString());
                assertEquals("synthetic-auditor-without-grant", event.path("accountLoginName").asString());
                assertEquals("SUCCESS", event.path("result").asString());
                assertEquals(true, event.path("newActive").asBoolean());
                assertEquals(true, event.path("previousActive").isNull());
                assertEquals(true, event.path("occurredAt").isString());
                assertEquals(false, event.has("body"));
                String next = first.path("nextCursor").asString();
                assertEquals(event.path("eventId").asString(), next);
                var last = data(send(client, query + "&limit=1&cursor=" + next, "GET", managerToken, null));
                assertEquals(Set.of("VIEW", "REVIEW"),
                        Set.of(event.path("grantAction").asString(), last.path("events").get(0).path("grantAction").asString()));
                assertEquals(true, last.path("nextCursor").isNull());
                assertEquals(0, data(send(client, query + "&to=1971-01-01T00:00:00Z",
                        "GET", managerToken, null)).path("events").size());
                assertError(send(client, root + other + "&cursor=" + next, "GET", managerToken, null),
                        400, "INVALID_REQUEST");
                String revoke = base + "/api/v1/admin/documents/" + document + "/grants/" + manager + "/MANAGE_GRANTS";
                assertEquals(200, send(client, revoke, "PUT", creatorToken, "{\"active\":false}").statusCode());
                assertError(send(client, query + "&cursor=" + next, "GET", managerToken, null), 404, "NOT_FOUND");
            }
        }
    }

    private static String flowElements() {
        var elements = JSON.createArrayNode();
        for (JsonNode field : JSON.readTree(LOAN_FORM)) {
            String code = switch (field.path("code").asString()) {
                case "plaintiffName" -> "plaintiff";
                case "defendantName" -> "defendant";
                case "claimAmount" -> "claims";
                default -> field.path("code").asString();
            };
            elements.addObject().put("code", code)
                    .put("value", field.path("value").asString())
                    .put("sourceKind", "MANUAL").put("pending", false);
        }
        return elements.toString();
    }

    private static UUID newReviewer(SyntheticDatabase database) throws Exception {
        UUID reviewer = database.newUser("synthetic-reviewer");
        database.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
        return reviewer;
    }

    private static JsonNode create(HttpClient client, String base, String token, UUID template) throws Exception {
        var response = send(client, base + "/api/v1/documents", "POST", token,
                "{\"templateVersionId\":\"" + template + "\"}");
        assertEquals(201, response.statusCode());
        JsonNode data = data(response);
        assertNotNull(data.path("documentId").asString());
        assertNotNull(data.path("versionId").asString());
        return data;
    }

    private static JsonNode confirm(HttpClient client, String base, String token, UUID document,
                                    UUID version, long expectedRevision) throws Exception {
        var response = send(client, base + "/api/v1/documents/" + document + "/versions/" + version
                + "/confirmations", "POST", token,
                "{\"expectedRevision\":" + expectedRevision + "}");
        assertEquals(200, response.statusCode());
        return data(response);
    }

    private static String patch(long expectedRevision, String elements) {
        return "{\"expectedRevision\":" + expectedRevision + ",\"elements\":" + elements + '}';
    }

    private static HttpResponse<String> send(HttpClient client, String url, String method, String token,
                                             String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).method(method,
                body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<byte[]> export(HttpClient client, String base, String token,
                                               UUID document, UUID version) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + "/api/v1/documents/" + document
                        + "/versions/" + version + "/exports"))
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.noBody());
        return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static JsonNode data(HttpResponse<String> response) {
        return JSON.readTree(response.body()).path("data");
    }

    private static void assertError(HttpResponse<String> response, int status, String code) {
        assertEquals(status, response.statusCode());
        assertEquals(code, JSON.readTree(response.body()).path("error").path("code").asString());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
    }

    private static void assertExportError(HttpResponse<byte[]> response, int status, String code) {
        assertEquals(status, response.statusCode());
        assertEquals(code, JSON.readTree(new String(response.body(), StandardCharsets.UTF_8))
                .path("error").path("code").asString());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
    }

    private static ConfigurableApplicationContext start(SyntheticDatabase database, Path keys, String password,
                                                        String... properties) {
        JdbcSessionService sessions = new JdbcSessionService(database::open, Clock.systemUTC());
        return new SpringApplicationBuilder(CommandTestApplication.class)
                .initializers(context -> {
                    var beans = context.getBeanFactory();
                    beans.registerSingleton("syntheticConnections",
                            (JdbcSessionService.Connections) database::open);
                    beans.registerSingleton("syntheticSessionService", sessions);
                })
                .properties("server.port=0", "server.address=127.0.0.1", "spring.main.banner-mode=off",
                        "legal.auth.enabled=true",
                        "legal.auth.input-roles=" + SyntheticDatabase.INPUT_ROLE,
                        "legal.auth.reviewer-roles=" + SyntheticDatabase.REVIEWER_ROLE)
                .properties(properties)
                .run("--server.ssl.enabled=true", "--server.ssl.key-store=" + keys.toUri(),
                        "--server.ssl.key-store-type=PKCS12", "--server.ssl.key-store-password=" + password);
    }

    private static SSLContext testTls(Path keys, String password) throws Exception {
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        if (!Files.exists(keytool)) {
            keytool = keytool.resolveSibling("keytool.exe");
        }
        Process generator = new ProcessBuilder(keytool.toString(), "-genkeypair", "-noprompt", "-alias", "test",
                "-keyalg", "RSA", "-validity", "2", "-dname", "CN=localhost", "-ext", "SAN=dns:localhost",
                "-storetype", "PKCS12", "-keystore", keys.toString(), "-storepass", password)
                .redirectErrorStream(true).start();
        generator.getInputStream().readAllBytes();
        assertEquals(0, generator.waitFor(), "Temporary TLS certificate generation");
        var trust = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keys)) {
            trust.load(input, password.toCharArray());
        }
        var managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        var context = SSLContext.getInstance("TLS");
        context.init(null, managers.getTrustManagers(), null);
        return context;
    }

    private static List<String> documentParagraphs(byte[] docx) throws Exception {
        var factory = DocumentBuilderFactory.newDefaultNSInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var document = factory.newDocumentBuilder().parse(
                new ByteArrayInputStream(documentXml(docx).getBytes(StandardCharsets.UTF_8)));
        var paragraphs = document.getElementsByTagNameNS(
                "http://schemas.openxmlformats.org/wordprocessingml/2006/main", "p");
        List<String> text = new ArrayList<>();
        for (int i = 0; i < paragraphs.getLength(); i++) {
            text.add(paragraphs.item(i).getTextContent());
        }
        return text;
    }

    private static String documentXml(byte[] docx) throws IOException {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IOException("Missing DOCX document XML");
    }
}

package com.cceased.legaldocuments.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cceased.legaldocuments.auth.FailClosedAuthenticationFilter;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.model.D01ModelClient;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationService;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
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
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.node.ObjectNode;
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
    @EnabledIfEnvironmentVariable(named = "D01_COURT_NARRATIVE_CANDIDATE", matches = ".+")
    void confirmsAndDownloadsBothReviewedCourtStatements() throws Exception {
        Path folder = Path.of(System.getenv("D01_COURT_NARRATIVE_CANDIDATE"));
        TemplateConfiguration template;
        try (var input = Files.newInputStream(folder.resolve("D01-private-loan-candidate.json"))) {
            template = new TemplateConfigLoader().load(input);
        }
        UUID templateId = UUID.randomUUID();
        Path keys = temporary.resolve("court-statements.p12");
        String password = UUID.randomUUID().toString();
        try (var database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            database.createModelSchema();
            try (var connection = database.open()) {
                connection.setAutoCommit(false);
                new JdbcTemplatePublicationStore().append(connection,
                        new Publication(templateId, template, database.user, Instant.now()), UUID.randomUUID());
                connection.commit();
            }
            try (var client = HttpClient.newBuilder().sslContext(testTls(keys, password)).build();
                 var app = start(database, keys, password, "legal.d01.flow.enabled=true",
                         "legal.d01.template-version-id=" + templateId, "legal.d01.court-template-directory=" + folder)) {
                String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
                String owner = database.login();
                UUID reviewer = newReviewer(database);
                String reviewerToken = database.loginAs("synthetic-reviewer");
                var created = create(client, base, owner, templateId);
                UUID document = UUID.fromString(created.path("documentId").asString());
                UUID version = UUID.fromString(created.path("versionId").asString());
                String root = base + "/api/v1";
                String url = root + "/documents/" + document + "/versions/" + version;
                database.grant(document, reviewer, "VIEW");
                database.grant(document, reviewer, "REVIEW");
                var reviewedForm = (ObjectNode) JSON.readTree("""
                        {
                          "parties":{"plaintiff":[{"id":"p1","kind":"natural","name":"陈明","domicile":"示例市明德区清和路 12 号"}],
                                     "defendant":[{"id":"d1","kind":"natural","name":"周宁","domicile":"示例市明德区安平路 28 号"}]},
                          "claims":{"principal":{"asOfDate":"2026-12-07","amount":25000},"interest":{"requested":"否"},
                                    "totalAmount":25000,"totalCurrency":"人民币（CNY）"},
                          "facts":{"contract":{"lender":"陈明","borrower":"周宁","signDate":"2026-01-10"},
                                   "loan":{"agreedAmount":30000,"actualAmount":30000,"provisionMethod":"转账"},
                                   "term":{"endDate":"2026-06-30"},"provision":{"date":"2026-01-10","amount":30000},
                                   "repayment":{"principalPaid":5000},"overdue":{"exists":"是","since":"2026-07-01"},
                                   "evidenceList":"借条、借款转账记录、还款转账记录"},
                          "signatures":[{"signatory":"陈明","date":"2026-12-07"}]
                        }
                        """);
                String claims = "请求判令被告周宁偿还借款本金人民币 25,000 元。\n不主张利息。";
                String facts = "2026年1月10日，周宁向陈明借款人民币 30,000 元。陈明于当日转账交付。"
                        + "\n周宁于2026年7月15日归还本金 5,000 元。截至2026年12月7日尚欠本金 25,000 元。";
                ((ObjectNode) reviewedForm.path("claims")).put("statement", claims);
                ((ObjectNode) reviewedForm.path("facts")).put("statement", facts);
                var elements = JSON.createArrayNode();
                for (var section : reviewedForm.properties()) {
                    var item = elements.addObject().put("code", section.getKey());
                    item.set("value", section.getValue());
                    item.putObject("source").put("kind", "MANUAL");
                }
                var saved = send(client, url + "/draft", "PATCH", owner, patch(0, elements.toString()));
                assertEquals(200, saved.statusCode(), saved::body);
                var reopened = send(client, url + "/court-form-fields", "GET", owner, null);
                assertEquals(200, reopened.statusCode(), reopened::body);
                var inputs = data(reopened).path("inputs");
                assertTrue(inputs.valueStream().anyMatch(field -> "claims.statement".equals(field.path("path").asString())
                        && claims.equals(field.path("value").asString())));
                assertTrue(inputs.valueStream().anyMatch(field -> "facts.statement".equals(field.path("path").asString())
                        && facts.equals(field.path("value").asString())));
                var confirmed = confirm(client, base, owner, document, version, 1);
                long revision = confirmed.path("revision").asLong();
                UUID snapshot = UUID.fromString(confirmed.path("snapshotId").asString());
                var tasks = new D01ModelTasks(database::open, app.getBean(JdbcSessionService.class),
                        app.getBean(JdbcDocumentAuthorization.class), database.roles, app.getBean(JdbcReviewService.class),
                        app.getBean(D01PublishedTemplate.class), simulatedContractModel());
                var preview = tasks.templatePreview(owner, document, version, revision, snapshot);
                var text = preview.sections().stream().map(section -> section.text()).toList();
                assertTrue(text.stream().anyMatch(section -> section.contains(claims)));
                assertTrue(text.stream().anyMatch(section -> section.contains(facts)));
                var pending = contractReview(client, url, owner, revision, snapshot, reviewer);
                assertEquals("APPROVED", contractDecide(client, root, reviewerToken, pending, "APPROVED")
                        .path("status").asString());
                var exported = export(client, base, owner, document, version);
                assertEquals(200, exported.statusCode());
                String paragraphs = String.join("\n", documentParagraphs(exported.body()));
                for (String statement : List.of(claims, facts)) {
                    for (String line : statement.split("\n")) assertTrue(paragraphs.contains(line));
                }
                assertExportAudit(database, exported, version);
                Files.write(folder.resolve("d01-chen-zhou-https.docx"), exported.body());
            }
        }
    }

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

    @ParameterizedTest(name = "{0} 正式模板，移除补充条款={1}")
    @CsvSource({"D09, false", "D10, false", "D10, true"})
    void formalContractsUseTheirOwnTemplateAndExportOnlyTheFrozenApprovedVersion(String type,
                                                                                  boolean omitSupplement) throws Exception {
        var fixture = contract(type);
        var other = contract(type.equals("D09") ? "D10" : "D09");
        JsonNode d10NaturalRepro = null;
        if (type.equals("D10")) {
            try (var sample = getClass().getResourceAsStream("/contract-samples/D10-natural-repro.json")) {
                d10NaturalRepro = JSON.readTree(sample);
            }
        }
        Path keys = temporary.resolve(type + ".p12");
        String keyPassword = UUID.randomUUID().toString();
        try (var database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            database.createModelSchema();
            UUID defaultTemplate = database.publishD01Template(database.user);
            String deployment = "synthetic." + type;
            try (var connection = database.open()) {
                connection.setAutoCommit(false);
                try (var counter = connection.prepareStatement(
                        "INSERT INTO D01_MODEL_BUDGET(deployment_id,reserved_calls) VALUES(?,4)")) {
                    counter.setString(1, deployment);
                    counter.executeUpdate();
                }
                var store = new JdbcTemplatePublicationStore();
                for (var candidate : List.of(fixture, other)) {
                    store.append(connection, new Publication(candidate.id(), candidate.config(),
                            database.user, Instant.now()), UUID.randomUUID());
                }
                connection.commit();
            }

            try (var client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
                 var app = start(database, keys, keyPassword, "legal.d01.flow.enabled=true",
                         "legal.d01.template-version-id=" + defaultTemplate,
                         "legal." + type.toLowerCase(java.util.Locale.ROOT) + ".template-version-id=" + fixture.id())) {
                String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
                String root = base + "/api/v1";
                String owner = database.login();
                UUID reviewer = newReviewer(database);
                String reviewerToken = database.loginAs("synthetic-reviewer");
                var reviews = app.getBean(JdbcReviewService.class);
                var tasks = new D01ModelTasks(database::open, app.getBean(JdbcSessionService.class),
                        app.getBean(JdbcDocumentAuthorization.class), database.roles, reviews,
                        app.getBean(D01PublishedTemplate.class), simulatedContractModel());
                var contractChoices = data(send(client, root + "/templates", "GET", owner, null)).path("templates");
                assertEquals(List.of(defaultTemplate.toString(), fixture.id().toString()),
                        contractChoices.valueStream().map(choice -> choice.path("templateVersionId").asString()).toList());
                assertError(send(client, root + "/documents", "POST", owner,
                        JSON.createObjectNode().put("templateVersionId", other.id().toString()).toString()),
                        422, "TEMPLATE_NOT_APPLICABLE");
                try (var connection = database.open()) {
                    connection.setAutoCommit(false);
                    var swapped = new D01PublishedTemplate(new JdbcTemplatePublicationStore(), Map.of(type, other.id()));
                    assertFalse(swapped.isPublishedAndApplicable(connection, other.id()));
                }

                var paths = omitSupplement ? List.of("extraction-ai")
                        : List.of("extraction-ai", "manual-ai", "manual-template");
                for (String path : paths) {
                    var created = create(client, base, owner, fixture.id());
                    UUID document = UUID.fromString(created.path("documentId").asString());
                    UUID version = UUID.fromString(created.path("versionId").asString());
                    String docUrl = root + "/documents/" + document;
                    String versionUrl = docUrl + "/versions/" + version;
                    var form = data(send(client, versionUrl + "/form-fields", "GET", owner, null));
                    assertEquals(fixture.id().toString(), form.path("templateVersionId").asString());
                    assertEquals(fixture.config().fields().stream().map(TemplateConfiguration.Field::key).toList(),
                            form.path("fields").valueStream().map(field -> field.path("code").asString()).toList());
                    assertTrue(form.path("fields").valueStream().allMatch(
                            field -> field.path("label").isString() && field.path("hint").isString()));
                    database.grant(document, reviewer, "VIEW");
                    database.grant(document, reviewer, "REVIEW");
                    assertExportError(export(client, base, owner, document, version), 409, "ILLEGAL_STATE");
                    assertError(send(client, versionUrl + "/form-fields", "GET", reviewerToken, null),
                            403, "ACTION_FORBIDDEN");

                    boolean d10Natural = d10NaturalRepro != null && path.equals("extraction-ai");
                    ObjectNode values = d10Natural
                            ? (ObjectNode) d10NaturalRepro.path("elements").deepCopy()
                            : fixture.shortValues().deepCopy();
                    long revision = 0;
                    var elements = contractElements(values);
                    if (path.equals("extraction-ai")) {
                        String factText = d10Natural ? d10NaturalRepro.path("factText").stringValue()
                                : String.join("\n", values.valueStream().map(JsonNode::asString).toList());
                        if (omitSupplement) {
                            String supplement = values.remove("additionalTerms").stringValue();
                            assertTrue(factText.endsWith(supplement));
                            factText = factText.substring(0, factText.length() - supplement.length());
                        }
                        revision = contractSave(client, versionUrl, owner,
                                JSON.createObjectNode().put("expectedRevision", revision).put("factText", factText));
                        var extracted = extractContract(tasks, owner, document, version, revision, fixture.config(),
                                factText, values);
                        try (var connection = database.open();
                             var counter = connection.prepareStatement(
                                     "SELECT reserved_calls FROM D01_MODEL_BUDGET WHERE deployment_id=?")) {
                            counter.setString(1, deployment);
                            try (var result = counter.executeQuery()) {
                                assertTrue(result.next());
                                assertTrue(result.getInt(1) >= 7);
                            }
                        }
                        revision = contractSave(client, versionUrl, owner,
                                contractPatch(revision, contractElements(values)));
                        var replayKey = UUID.randomUUID().toString();
                        var request = new D01ModelTasks.Submission(D01ModelTaskStore.Kind.EXTRACT,
                                document, version, revision, null, null, null, replayKey);
                        var reused = tasks.submit(owner, request);
                        assertEquals(D01ModelTaskStore.Status.SUCCEEDED, reused.status());
                        assertEquals(revision, reused.result().path("sourceRevision").asLong());
                        assertEquals(extracted, reused.result().path("elements"));
                        assertEquals(reused.id(), tasks.submit(owner, request).id());
                        tasks.runNext((extract, bound, input) -> org.junit.jupiter.api.Assertions.fail("Reused result must not invoke the model"),
                                (phase, input) -> org.junit.jupiter.api.Assertions.fail("Reused result must not invoke the model"));
                        elements = JSON.createArrayNode();
                        for (var item : extracted) {
                            String code = item.path("code").asString();
                            String value = item.path("value").stringValue();
                            assertEquals(values.path(code).asString(""), value, code);
                            var source = item.path("source");
                            if (value.isEmpty()) {
                                assertEquals("UNKNOWN", source.path("kind").asString());
                                continue;
                            }
                            assertEquals("INPUT", source.path("kind").asString());
                            int start = source.path("startUtf16").asInt(-1);
                            int end = source.path("endUtf16").asInt(-1);
                            assertEquals(factText.indexOf(value), start, code);
                            assertEquals(start + value.length(), end, code);
                            assertEquals(value, factText.substring(start, end), code);
                            elements.addObject().put("code", code)
                                    .put("value", value).put("sourceKind", "INPUT")
                                    .put("pending", false);
                        }
                        assertEquals(values.size(), elements.size());
                    }
                    if (path.equals("manual-template")) {
                        String required = fixture.config().fields().stream().filter(TemplateConfiguration.Field::required)
                                .findFirst().orElseThrow().key();
                        var incomplete = values.deepCopy();
                        incomplete.remove(required);
                        revision = contractSave(client, versionUrl, owner, contractPatch(revision, contractElements(incomplete)));
                        assertContractIssue(client, versionUrl, owner, revision, required);
                        var unresolved = contractElements(values);
                        for (var element : unresolved) {
                            if (required.equals(element.path("code").asString())) ((ObjectNode) element).put("pending", true);
                        }
                        revision = contractSave(client, versionUrl, owner, contractPatch(revision, unresolved));
                        assertContractIssue(client, versionUrl, owner, revision, required);
                    }
                    revision = contractSave(client, versionUrl, owner, contractPatch(revision, elements));
                    var confirmed = confirm(client, base, owner, document, version, revision);
                    revision = confirmed.path("revision").asLong();
                    UUID snapshot = UUID.fromString(confirmed.path("snapshotId").asString());
                    if (path.equals("manual-ai")) {
                        UUID failedId = contractPreview(tasks, owner, document, version, revision, snapshot);
                        tasks.runNext((extract, bound, input) -> { throw new D01ModelClient.Failure("MODEL_TIMEOUT"); });
                        assertEquals(D01ModelTaskStore.Status.TIMED_OUT, tasks.read(owner, failedId).status());
                        var preserved = data(send(client, versionUrl, "GET", owner, null));
                        assertEquals(snapshot.toString(), preserved.path("currentSnapshotId").asString());
                        assertEquals(revision, preserved.path("revision").asLong());
                        assertEquals(values.size(), preserved.path("elements").size());
                    }
                    int callsBefore = database.count("AI_TASK");
                    if (path.endsWith("-ai") && !omitSupplement) {
                        UUID previewId = contractPreview(tasks, owner, document, version, revision, snapshot);
                        tasks.runNext((extract, bound, input) -> {
                            assertFalse(extract);
                            assertEquals(fixture.config(), bound);
                            assertEquals(values.path("additionalTerms").asString(), input);
                            return JSON.createObjectNode().put("additionalTerms", "经双方核对，" + input);
                        });
                        var preview = tasks.read(owner, previewId);
                        assertEquals(D01ModelTaskStore.Status.SUCCEEDED, preview.status());
                        String text = preview.result().path("sections").valueStream()
                                .filter(section -> section.path("editable").asBoolean()).findFirst().orElseThrow()
                                .path("text").asString();
                        assertEquals("经双方核对，" + values.path("additionalTerms").asString(), text);
                        var edit = JSON.createObjectNode().put("expectedRevision", revision)
                                .put("draftSnapshotId", snapshot.toString());
                        edit.putObject("draftSections").put("additionalTerms", text);
                        revision = contractSave(client, versionUrl, owner, edit);
                        values.put("additionalTerms", text);
                    } else {
                        assertEquals(fixture.config().sections(), tasks.templatePreview(owner, document, version, revision,
                                snapshot).sections().stream().map(DraftSections.Section::code).toList());
                        assertEquals(callsBefore, database.count("AI_TASK"));
                    }
                    if (d10Natural) {
                        var readBack = tasks.templatePreview(owner, document, version, revision, snapshot);
                        for (String key : List.of("handover", "additionalTerms")) {
                            String text = readBack.sections().stream().filter(section -> key.equals(section.code()))
                                    .findFirst().orElseThrow().text();
                            assertEquals(values.path(key).asString(""), text, key);
                        }
                    }
                    int decisionsBefore = database.count("REVIEW_TASK");
                    assertEquals("CONFIRMED", data(send(client, versionUrl, "GET", owner, null)).path("status").asString());
                    var pending = contractReview(client, versionUrl, owner, revision, snapshot, reviewer);
                    assertEquals(decisionsBefore + 1, database.count("REVIEW_TASK"));
                    assertExportError(export(client, base, owner, document, version), 409, "ILLEGAL_STATE");
                    int versionNo = 1;
                    if (path.equals("manual-template")) {
                        UUID rejectedVersion = version;
                        var rejected = contractDecide(client, root, reviewerToken, pending, "REJECTED");
                        assertExportError(export(client, base, owner, document, rejectedVersion), 409, "ILLEGAL_STATE");
                        var derived = data(send(client, versionUrl + "/revisions", "POST", owner,
                                JSON.createObjectNode().put("expectedRevision", rejected.path("revision").asLong()).toString()));
                        version = UUID.fromString(derived.path("versionId").asString());
                        versionNo = 2;
                        assertEquals(versionNo, derived.path("versionNo").asInt());
                        versionUrl = docUrl + "/versions/" + version;
                        values.setAll(fixture.longOverrides());
                        revision = contractSave(client, versionUrl, owner,
                                contractPatch(derived.path("revision").asLong(), contractElements(values)));
                        confirmed = confirm(client, base, owner, document, version, revision);
                        pending = contractReview(client, versionUrl, owner, confirmed.path("revision").asLong(),
                                UUID.fromString(confirmed.path("snapshotId").asString()), reviewer);
                        var history = data(send(client, docUrl + "/versions", "GET", owner, null)).path("versions");
                        assertEquals(List.of("PENDING_REVIEW", "REJECTED"),
                                history.valueStream().map(row -> row.path("status").asString()).toList());
                    }
                    UUID reviewTask = UUID.fromString(pending.path("reviewTaskId").asString());
                    assertError(send(client, root + "/review-tasks/" + reviewTask + "/decisions", "POST", owner,
                            contractDecision(pending, "APPROVED").toString()), 403, "ACTION_FORBIDDEN");
                    assertEquals("APPROVED", contractDecide(client, root, reviewerToken, pending, "APPROVED")
                            .path("status").asString());
                    assertExportError(export(client, base, reviewerToken, document, version), 403, "ACTION_FORBIDDEN");
                    assertExportError(export(client, base, owner, document, UUID.randomUUID()), 404, "NOT_FOUND");
                    var frozen = reviews.readReviewBody(reviewerToken, reviewTask);
                    assertEquals(fixture.config().sections(), List.copyOf(frozen.sections().keySet()));
                    var exported = export(client, base, owner, document, version);
                    assertEquals(200, exported.statusCode());
                    assertTrue(exported.headers().firstValue("Content-Disposition").orElseThrow()
                            .contains(type + "-v" + versionNo + ".docx"));
                    var paras = documentParagraphs(exported.body());
                    for (String key : fixture.config().sections()) {
                        String text = frozen.sections().get(key);
                        assertEquals(values.path(key).asString(""), text, key);
                        int heading = paras.indexOf(fixture.config().layout().headings().get(key));
                        assertTrue(heading >= 0, key);
                        assertEquals(text, paras.get(heading + 1), key);
                    }
                    assertTrue(paras.contains(fixture.config().layout().title()));
                    assertFalse(paras.contains(other.config().layout().title()));
                    assertExportAudit(database, exported, version);
                    if (!path.equals("extraction-ai")) {
                        Path evidence = Files.createDirectories(Path.of("target", "contract-evidence"));
                        Files.write(evidence.resolve(type + (versionNo == 1 ? "-short.docx" : "-long.docx")),
                                exported.body());
                    }
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"D09,p61x1,买受人自提,goods3c2,虚构第三行标的物,说明与提示,false",
            "D10,p110x1,合同成立之日,inventory2c1,123.45,房屋交割单,false",
            "D09,p61x1,买受人自提,goods25c2,虚构最后一行标的物,说明与提示,true",
            "D10,p110x1,合同成立之日,inventory83c1,虚构末行品牌,房屋交割单,true"})
    void originalContractReviewsAndDownloadsTheSameFilledPublicForm(
            String type, String choice, String selected, String cell, String detail, String fixedText,
            boolean longForm) throws Exception {
        TemplateConfiguration config;
        String candidate = type + ("D09".equals(type) ? "-original-v5.json" : "-original-v4.json");
        try (var resource = getClass().getResourceAsStream("/templates/" + candidate)) {
            config = new TemplateConfigLoader().load(resource);
        }
        com.cceased.legaldocuments.export.ContractDocx.verify(config);
        UUID templateId = UUID.randomUUID();
        Path keys = temporary.resolve(type + "-original.p12");
        String password = UUID.randomUUID().toString();
        try (var database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            database.createModelSchema();
            UUID defaultTemplate = database.publishD01Template(database.user);
            try (var connection = database.open()) {
                connection.setAutoCommit(false);
                new JdbcTemplatePublicationStore().append(connection,
                        new Publication(templateId, config, database.user, Instant.now()), UUID.randomUUID());
                connection.commit();
            }
            try (var client = HttpClient.newBuilder().sslContext(testTls(keys, password)).build();
                 var app = start(database, keys, password, "legal.d01.flow.enabled=true",
                         "legal.d01.template-version-id=" + defaultTemplate,
                         "legal." + type.toLowerCase(java.util.Locale.ROOT) + ".template-version-id=" + templateId)) {
                String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
                String root = base + "/api/v1";
                String owner = database.login();
                UUID reviewer = newReviewer(database);
                String reviewerToken = database.loginAs("synthetic-reviewer");
                var created = create(client, base, owner, templateId);
                UUID document = UUID.fromString(created.path("documentId").asString());
                UUID version = UUID.fromString(created.path("versionId").asString());
                String versionUrl = root + "/documents/" + document + "/versions/" + version;
                database.grant(document, reviewer, "VIEW");
                database.grant(document, reviewer, "REVIEW");
                var form = data(send(client, versionUrl + "/form-fields", "GET", owner, null));
                assertEquals(config.fields().size(), form.path("fields").size());
                assertTrue(form.path("fields").valueStream().anyMatch(field ->
                        choice.equals(field.path("code").asString()) && field.path("options").isArray()));

                var values = JSON.createObjectNode();
                config.fields().stream().filter(TemplateConfiguration.Field::required).forEach(field -> {
                    String label = config.layout().headings().get(field.key());
                    String value = field.options() != null ? field.options().getFirst()
                            : label.endsWith("年") ? "2026" : label.endsWith("月") ? "12"
                            : label.endsWith("日") ? "7" : label.contains("元") ? "3500" : "虚构" + label;
                    values.put(field.key(), value);
                });
                values.put(cell, detail).put(choice, "无效选项");
                if ("D09".equals(type)) values.put("tax7", "含税").put("tax8", "不含税")
                        .put("p62x1", "分批交付").put("p62f1", "首批于12月16日交付100只，第二批于12月23日交付100只");
                long revision = contractSave(client, versionUrl, owner, contractPatch(0, contractElements(values)));
                assertContractIssue(client, versionUrl, owner, revision, choice);
                String noteKey = config.layout().narrativeSection();
                String tail = "虚构补充约定，双方共同核对交接照片。";
                String note = longForm ? ("虚构的可分页补充约定。".repeat(10) + "\n").repeat(12) + tail : tail;
                values.put(choice, selected).put(noteKey, note);
                revision = contractSave(client, versionUrl, owner, contractPatch(revision, contractElements(values)));
                var confirmed = confirm(client, base, owner, document, version, revision);
                revision = confirmed.path("revision").asLong();
                UUID snapshot = UUID.fromString(confirmed.path("snapshotId").asString());
                var tasks = new D01ModelTasks(database::open, app.getBean(JdbcSessionService.class),
                        app.getBean(JdbcDocumentAuthorization.class), database.roles,
                        app.getBean(JdbcReviewService.class), app.getBean(D01PublishedTemplate.class),
                        simulatedContractModel());
                var preview = tasks.templatePreview(owner, document, version, revision, snapshot);
                assertTrue(preview.sections().stream().noneMatch(section -> section.text().contains("（示范文本）")
                        || section.text().contains(fixedText)));
                assertTrue(preview.sections().stream().anyMatch(section -> section.text().contains(detail)));
                assertTrue(preview.sections().stream().anyMatch(section -> section.text().contains(selected)));
                assertEquals(note, preview.sections().getLast().text());
                if (longForm) {
                    var aiPreview = contractPreview(tasks, owner, document, version, revision, snapshot);
                    tasks.runNext((extract, bound, input) -> {
                        assertFalse(extract);
                        assertEquals(config, bound);
                        assertEquals(note, input);
                        return JSON.createObjectNode().put(noteKey, note);
                    });
                    var result = tasks.read(owner, aiPreview);
                    assertEquals(D01ModelTaskStore.Status.SUCCEEDED, result.status());
                    var sections = result.result().path("sections");
                    assertEquals(note, sections.get(sections.size() - 1).path("text").asString());
                }

                var pending = contractReview(client, versionUrl, owner, revision, snapshot, reviewer);
                var review = data(send(client, versionUrl, "GET", reviewerToken, null));
                String reviewedBody = review.path("body").asString();
                assertTrue(reviewedBody.contains(fixedText) && reviewedBody.contains(detail) && reviewedBody.contains(note));
                assertExportError(export(client, base, owner, document, version), 409, "ILLEGAL_STATE");
                assertEquals("APPROVED", contractDecide(client, root, reviewerToken, pending, "APPROVED")
                        .path("status").asString());
                assertExportError(export(client, base, reviewerToken, document, version), 403, "ACTION_FORBIDDEN");
                var exported = export(client, base, owner, document, version);
                assertEquals(200, exported.statusCode());
                assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        exported.headers().firstValue("Content-Type").orElseThrow());
                assertTrue(exported.headers().firstValue("Content-Disposition").orElseThrow()
                        .contains(type + "-v1.docx"));
                var paragraphs = documentParagraphs(exported.body());
                assertTrue(paragraphs.contains(fixedText) && paragraphs.contains(detail));
                assertTrue(paragraphs.stream().anyMatch(text -> text.contains("☑" + selected)));
                assertTrue(paragraphs.stream().anyMatch(text -> text.contains(tail)));
                assertFalse(paragraphs.stream().anyMatch(text -> text.contains("{{")));
                if ("D09".equals(type)) {
                    String xml = documentXml(exported.body());
                    assertFalse(xml.contains("<w:cantSplit"));
                    var delivery = java.util.regex.Pattern.compile("<w:p(?: |>)((?:(?!<w:p(?: |>)|</w:p>).)*)</w:p>",
                                    java.util.regex.Pattern.DOTALL)
                            .matcher(xml).results().map(match -> match.group(1))
                            .filter(text -> text.contains("交付批次") && text.contains("首批于12月16日"))
                            .findFirst().orElseThrow();
                    assertTrue(delivery.contains("<w:keepLines w:val=\"1\""));
                    assertTrue(xml.contains("w:char=\"0052\"")
                            && xml.contains("w:char=\"0051\""));
                } else {
                    assertFalse(paragraphs.contains("（示范文本）"));
                }
                assertExportAudit(database, exported, version);
                Path evidence = Files.createDirectories(Path.of("target", "original-contract-evidence"));
                Files.write(evidence.resolve(type + (longForm ? "-long.docx" : "-short.docx")), exported.body());
            }
        }
    }

    private static JsonNode extractContract(D01ModelTasks tasks, String owner, UUID document, UUID version,
                                            long revision, TemplateConfiguration template, String factText,
                                            ObjectNode values) {
        var extraction = tasks.submit(owner, new D01ModelTasks.Submission(D01ModelTaskStore.Kind.EXTRACT,
                document, version, revision, null, null, null, UUID.randomUUID().toString()));
        var locations = new java.util.LinkedHashMap<String, String>();
        tasks.runNext((extract, bound, input) -> org.junit.jupiter.api.Assertions.fail("Expected shared fact extraction"), (phase, input) -> {
            var response = JSON.createObjectNode();
            if (phase == D01ModelClient.CourtPhase.EXTRACT) {
                var facts = response.putArray("facts");
                for (var segment : input.path("segments")) {
                    String id = segment.path("id").asString();
                    if (!input.path("targetSegmentIds").valueStream().anyMatch(target -> id.equals(target.asString()))) continue;
                    for (var field : values.properties()) {
                        String original = field.getValue().asString();
                        for (var part : original.split("(?<=[。！？；;])")) {
                            String quote = part.strip();
                            if (quote.isEmpty() || !segment.path("text").asString().contains(quote)) continue;
                            String label = field.getKey() + ":" + id;
                            if (locations.putIfAbsent(label, id) != null) continue;
                            facts.addObject().put("label", label).putArray("evidence").addObject()
                                    .put("segmentId", id).put("quote", quote);
                        }
                    }
                }
            } else if (phase == D01ModelClient.CourtPhase.AUDIT) {
                response.putArray("facts");
                var coverage = response.putArray("coverage");
                input.path("targetSegmentIds").forEach(id -> coverage.addObject().put("segmentId", id.asString())
                        .put("status", locations.containsValue(id.asString()) ? "FACTS" : "NO_FACTS"));
            } else {
                var mappings = response.putArray("mappings");
                for (var field : values.properties()) {
                    var refs = input.path("facts").valueStream().filter(fact ->
                            fact.path("label").asString().startsWith(field.getKey() + ":")).toList();
                    if (refs.isEmpty()) continue;
                    var ids = mappings.addObject().put("path", field.getKey()).put("value", field.getValue().asString())
                            .putArray("factIds");
                    refs.forEach(fact -> ids.add(fact.path("id").asString()));
                }
            }
            return response;
        });
        var extracted = tasks.read(owner, extraction.id());
        assertEquals(D01ModelTaskStore.Status.SUCCEEDED, extracted.status());
        assertEquals(revision, extracted.result().path("sourceRevision").asLong());
        var elements = extracted.result().path("elements");
        assertEquals(values.propertyNames().stream().collect(java.util.stream.Collectors.toSet()),
                elements.valueStream().map(item -> item.path("code").asString()).collect(java.util.stream.Collectors.toSet()));
        return elements;
    }

    private record ContractFixture(UUID id, TemplateConfiguration config,
                                   ObjectNode shortValues, ObjectNode longOverrides) {}

    private static ContractFixture contract(String type) throws Exception {
        try (var data = DocumentCommandHttpTest.class.getResourceAsStream("/contract-samples/" + type + ".json");
             var input = DocumentCommandHttpTest.class.getResourceAsStream("/templates/" + type + "-formal-v2.json")) {
            var json = JSON.readTree(data);
            var config = new TemplateConfigLoader().load(input);
            assertEquals(type, config.documentType());
            assertEquals(json.path("configurationDigest").asString(),
                    JdbcTemplatePublicationService.configurationDigest(config));
            assertEquals(json.path("resourceSha256").asString(), config.layout().contractDocxSha256());
            return new ContractFixture(UUID.fromString(json.path("templateVersionId").asString()), config,
                    (ObjectNode) json.path("short"), (ObjectNode) json.path("longOverrides"));
        }
    }

    private static StandardEnvironment simulatedContractModel() {
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("offline-stub", Map.ofEntries(
                Map.entry("legal.d01.model.enabled", true), Map.entry("legal.d01.model.endpoint", "https://example.invalid"),
                Map.entry("legal.d01.model.id", "synthetic"), Map.entry("legal.d01.model.deployment-id", "synthetic"),
                Map.entry("legal.d01.model.max-calls", 4), Map.entry("legal.d01.model.max-input-characters", 2048),
                Map.entry("legal.d01.model.max-output-tokens", 2048), Map.entry("legal.d01.model.timeout-seconds", 60),
                Map.entry("LEGAL_D01_MODEL_API_KEY", UUID.randomUUID().toString()),
                Map.entry("legal.d09.model.max-calls", 4), Map.entry("legal.d09.model.max-budget-fen", 100),
                Map.entry("legal.d10.model.max-calls", 4), Map.entry("legal.d10.model.max-budget-fen", 100))));
        return environment;
    }

    private static tools.jackson.databind.node.ArrayNode contractElements(ObjectNode values) {
        var elements = JSON.createArrayNode();
        values.properties().forEach(field -> elements.addObject().put("code", field.getKey())
                .put("value", field.getValue().asString()).put("sourceKind", "MANUAL").put("pending", false));
        return elements;
    }

    private static ObjectNode contractPatch(long revision, JsonNode elements) {
        ObjectNode patch = JSON.createObjectNode().put("expectedRevision", revision);
        patch.set("elements", elements);
        return patch;
    }

    private static long contractSave(HttpClient client, String url, String token, ObjectNode patch) throws Exception {
        var response = send(client, url + "/draft", "PATCH", token, patch.toString());
        assertEquals(200, response.statusCode(), response.body());
        return data(response).path("revision").asLong();
    }

    private static void assertContractIssue(HttpClient client, String url, String token, long revision, String key)
            throws Exception {
        String expected = JSON.createObjectNode().put("expectedRevision", revision).toString();
        var issues = data(send(client, url + "/validations", "POST", token, expected));
        assertFalse(issues.path("valid").asBoolean(true));
        assertTrue(issues.path("issues").valueStream().anyMatch(issue -> key.equals(issue.path("code").asString())));
        assertError(send(client, url + "/confirmations", "POST", token, expected), 422, "VALIDATION_FAILED");
    }

    private static UUID contractPreview(D01ModelTasks tasks, String token, UUID document, UUID version,
                                        long revision, UUID snapshot) {
        return tasks.submit(token, new D01ModelTasks.Submission(D01ModelTaskStore.Kind.PREVIEW, document, version,
                revision, snapshot, null, null, UUID.randomUUID().toString())).id();
    }

    private static JsonNode contractReview(HttpClient client, String url, String token, long revision,
                                           UUID snapshot, UUID reviewer) throws Exception {
        var body = JSON.createObjectNode().put("expectedRevision", revision).put("snapshotId", snapshot.toString())
                .put("reviewerId", reviewer.toString());
        var response = send(client, url + "/review-submissions", "POST", token, body.toString());
        assertEquals(200, response.statusCode(), response.body());
        return data(response);
    }

    private static ObjectNode contractDecision(JsonNode pending, String status) {
        return JSON.createObjectNode().put("expectedRevision", pending.path("revision").asLong())
                .put("decision", status).put("opinion", "虚构审查意见");
    }

    private static JsonNode contractDecide(HttpClient client, String root, String token, JsonNode pending, String status)
            throws Exception {
        var response = send(client, root + "/review-tasks/" + pending.path("reviewTaskId").asString() + "/decisions",
                "POST", token, contractDecision(pending, status).toString());
        assertEquals(200, response.statusCode(), response.body());
        return data(response);
    }

    private static void assertExportAudit(SyntheticDatabase database, HttpResponse<byte[]> export, UUID version)
            throws Exception {
        var requestId = export.headers().firstValue("X-Request-Id").orElseThrow();
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(export.body()));
        try (var connection = database.open();
             var query = connection.prepareStatement("""
                     SELECT e.docx_digest, e.status, e.version_id, a.docx_digest, a.export_status
                     FROM EXPORT_EVENT e JOIN AUDIT_EVENT a ON a.export_id=e.id AND a.request_id=e.request_id
                           AND a.export_status='WRITE_COMPLETED'
                     WHERE e.request_id=?
                     """)) {
            query.setString(1, requestId);
            try (var row = query.executeQuery()) {
                assertTrue(row.next());
                assertEquals(digest, row.getString(1));
                assertEquals("WRITE_COMPLETED", row.getString(2));
                assertEquals(version.toString(), row.getString(3));
                assertEquals(digest, row.getString(4));
                assertEquals("WRITE_COMPLETED", row.getString(5));
                assertFalse(row.next());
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
            var contents = new StringBuilder();
            appendWordText(paragraphs.item(i), contents);
            text.add(contents.toString());
        }
        return text;
    }

    private static void appendWordText(org.w3c.dom.Node node, StringBuilder text) {
        if ("br".equals(node.getLocalName())) text.append('\n');
        else if ("tab".equals(node.getLocalName())) text.append('\t');
        else if ("t".equals(node.getLocalName())) text.append(node.getTextContent());
        else {
            for (var child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                appendWordText(child, text);
            }
        }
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

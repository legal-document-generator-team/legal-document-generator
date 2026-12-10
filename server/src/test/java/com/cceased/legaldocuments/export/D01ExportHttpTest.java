package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.LegalDocumentApplication;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.ExportTarget;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.auth.PasswordHash;
import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipInputStream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.h2.tools.RunScript;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class D01ExportHttpTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MEDIA_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    @TempDir Path temporary;

    /** Isolated test application for the existing HTTP contract, without production routing. */
    @EnableAutoConfiguration
    @Import(D01ExportController.class)
    static class ExportTestApplication { }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_CANDIDATE", matches = ".+")
    void downloadsCourtTemplateAndAuditsItsBytesOverHttps() throws Exception {
        checkCourtDownload(Path.of(System.getenv("D01_COURT_CANDIDATE")));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_COMPACT_CANDIDATE", matches = ".+")
    void downloadsCompactCourtTemplateAndAuditsItsBytesOverHttps() throws Exception {
        checkCourtDownload(Path.of(System.getenv("D01_COURT_COMPACT_CANDIDATE")));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_NARRATIVE_CANDIDATE", matches = ".+")
    void downloadsOriginalCourtNarrativesAndAuditsItsBytesOverHttps() throws Exception {
        checkCourtDownload(Path.of(System.getenv("D01_COURT_NARRATIVE_CANDIDATE")));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_SIGNATURE_CANDIDATE", matches = ".+")
    void downloadsOriginalCourtSignatureTemplateAndAuditsItsBytesOverHttps() throws Exception {
        checkCourtDownload(Path.of(System.getenv("D01_COURT_SIGNATURE_CANDIDATE")));
    }

    private void checkCourtDownload(Path folder) throws Exception {
        TemplateConfiguration config;
        try (var input = Files.newInputStream(folder.resolve("D01-private-loan-candidate.json"))) {
            config = new TemplateConfigLoader().load(input);
        }
        Path keys = temporary.resolve("court-form-test.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
             var fixture = new Fixture(config, folder);
             var app = start(ExportTestApplication.class, fixture, keys, keyPassword)) {
            String token = fixture.sessions.login("synthetic-export-user", fixture.password.toCharArray()).accessToken();
            String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
            var downloaded = download(client, base, fixture, fixture.v1, token);
            assertEquals(200, downloaded.statusCode());
            assertTrue(documentXml(downloaded.body()).contains("虚构原告甲"));
            assertTrue(documentXml(downloaded.body()).contains("<w:tbl"));
            var audit = assertObservedWrite(fixture, downloaded);
            assertEquals(ExportEvent.Status.WRITE_COMPLETED, audit.status());
            assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(downloaded.body())),
                    audit.docxDigest());
            Files.write(folder.resolve("fictional-https-download.docx"), downloaded.body());
            fixture.afterFileReady = () -> fixture.setGrants(false, false);
            assertError(404, "NOT_FOUND", download(client, base, fixture, fixture.v1, token));
            assertTrue(fixture.events.snapshots().stream().anyMatch(
                    event -> event.failure() == ExportEvent.Failure.WRITE_DENIED));
        }
    }

    @Test
    void downloadsTheSelectedVersionOverHttpsAndRechecksTheCurrentGrantBeforeOutput() throws Exception {
        Path keys = temporary.resolve("export-test.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
             var fixture = new Fixture();
             var app = start(ExportTestApplication.class, fixture, keys, keyPassword)) {
            String token = fixture.sessions.login("synthetic-export-user", fixture.password.toCharArray()).accessToken();
            String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");

            assertError(401, "UNAUTHENTICATED", download(client, base, fixture, fixture.v1, null));
            assertError(401, "UNAUTHENTICATED", download(client, base, fixture, "invalid-id", "X".repeat(43)));
            assertError(400, "INVALID_REQUEST", download(client, base, fixture, "invalid-id", token));
            String path = downloadPath(fixture, fixture.v1.toString());
            assertError(400, "INVALID_REQUEST", request(client, base + path + "?format=docx", token,
                    HttpRequest.BodyPublishers.noBody()));
            assertError(400, "INVALID_REQUEST", request(client, base + path, token,
                    HttpRequest.BodyPublishers.ofString("{}")));
            assertError(404, "NOT_FOUND", download(client, base, fixture, UUID.randomUUID(), token));
            assertError(404, "NOT_FOUND", download(client, base, fixture, fixture.otherDocumentVersion, token));
            assertError(404, "NOT_FOUND", download(client, base, fixture, fixture.v2, token));

            fixture.setGrants(true, true);
            assertError(409, "ILLEGAL_STATE", download(client, base, fixture, fixture.v2, token));
            fixture.v2Approved = true;
            fixture.v2DecisionMatches = false;
            assertError(409, "ILLEGAL_STATE", download(client, base, fixture, fixture.v2, token));
            fixture.setGrants(false, true);
            assertError(404, "NOT_FOUND", download(client, base, fixture, fixture.v2, token));
            fixture.v2DecisionMatches = true;
            fixture.setGrants(true, false);
            assertError(403, "ACTION_FORBIDDEN", download(client, base, fixture, fixture.v1, token));
            assertEquals(0, fixture.bodyReads.get());
            assertTrue(fixture.events.snapshots().isEmpty());

            fixture.setGrants(false, true);
            assertDownload(fixture, fixture.v1, 1, download(client, base, fixture, fixture.v1, token));
            assertDownload(fixture, fixture.v2, 2, download(client, base, fixture, fixture.v2, token));
            assertDownload(fixture, fixture.v1, 1, download(client, base, fixture, fixture.v1, token));
            assertEquals(3, fixture.bodyReads.get());

            fixture.afterFileReady = () -> fixture.setGrants(false, false);
            assertError(404, "NOT_FOUND", download(client, base, fixture, fixture.v1, token));
            assertEquals(1, fixture.events.snapshots().stream()
                    .filter(event -> event.failure() == ExportEvent.Failure.WRITE_DENIED).count());
            assertError(404, "NOT_FOUND", download(client, base, fixture, fixture.v1, token));
            assertEquals(4, fixture.bodyReads.get());

            fixture.setGrants(false, true);
            fixture.failToCreateEvent = true;
            assertError(500, "INTERNAL_ERROR", download(client, base, fixture, fixture.v1, token));
            fixture.failToCreateEvent = false;
            fixture.failToRecordStatus = ExportEvent.Status.FILE_READY;
            var readinessFailure = download(client, base, fixture, fixture.v1, token);
            assertError(500, "INTERNAL_ERROR", readinessFailure);
            assertEquals(ExportEvent.Status.REQUESTED, fixture.eventFor(requestId(readinessFailure)).status());

            fixture.afterFileReady = () -> fixture.setGrants(false, false);
            fixture.failToRecordStatus = ExportEvent.Status.WRITE_FAILED;
            var denialAuditFailure = download(client, base, fixture, fixture.v1, token);
            assertError(500, "INTERNAL_ERROR", denialAuditFailure);
            assertEquals(ExportEvent.Status.FILE_READY, fixture.eventFor(requestId(denialAuditFailure)).status());
            fixture.setGrants(false, true);

            fixture.failToRecordStatus = ExportEvent.Status.WRITE_COMPLETED;
            var committed = download(client, base, fixture, fixture.v1, token);
            assertEquals(200, committed.statusCode());
            assertTrue(documentXml(committed.body()).contains("虚构样本｜民事起诉状 v1"));
            assertEquals(ExportEvent.Status.FILE_READY, assertObservedWrite(fixture, committed).status());

            fixture.failToRecordStatus = null;
            fixture.afterFileReady = () -> fixture.sessions.logout(token);
            var logoutDenied = download(client, base, fixture, fixture.v1, token);
            assertError(401, "UNAUTHENTICATED", logoutDenied);
            assertEquals(ExportEvent.Failure.WRITE_DENIED, fixture.eventFor(requestId(logoutDenied)).failure());
            assertError(401, "UNAUTHENTICATED", download(client, base, fixture, fixture.v1, token));

            String anotherToken = fixture.sessions.login("synthetic-export-user",
                    fixture.password.toCharArray()).accessToken();
            fixture.afterFileReady = () -> fixture.sessions.setAccountEnabled(fixture.actor, false);
            var disabled = download(client, base, fixture, fixture.v1, anotherToken);
            assertError(401, "UNAUTHENTICATED", disabled);
            assertEquals(ExportEvent.Failure.WRITE_DENIED, fixture.eventFor(requestId(disabled)).failure());
        }
    }

    @Test
    void refusesMismatchedContentBeforeOutputAndSharesTheServerRequestId() throws Exception {
        Path keys = temporary.resolve("export-bindings.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
             var fixture = new Fixture();
             var app = start(ExportTestApplication.class, fixture, keys, keyPassword)) {
            String token = fixture.sessions.login("synthetic-export-user", fixture.password.toCharArray()).accessToken();
            String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
            for (InputFault fault : InputFault.values()) {
                fixture.inputFault = fault;
                var response = download(client, base, fixture, fixture.v1, token);
                assertError(500, "INTERNAL_ERROR", response);
                UUID requestId = requestId(response);
                var event = fixture.eventFor(requestId);
                assertEquals(ExportEvent.Status.GENERATION_FAILED, event.status());
                assertEquals(ExportEvent.Failure.INPUT_UNAVAILABLE, event.failure());
            }
            assertEquals(InputFault.values().length, fixture.bodyReads.get());
        }
    }

    @Test
    void defaultApplicationKeepsTheExportRouteClosedEvenWithAnAuthenticatedFixture() throws Exception {
        Path keys = temporary.resolve("export-default-test.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
             var fixture = new Fixture();
             var app = start(LegalDocumentApplication.class, fixture, keys, keyPassword)) {
            String token = fixture.sessions.login("synthetic-export-user", fixture.password.toCharArray()).accessToken();
            String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
            assertError(401, "UNAUTHENTICATED", download(client, base, fixture, fixture.v1, token));
            assertEquals(0, fixture.bodyReads.get());
            assertTrue(fixture.events.snapshots().isEmpty());
        }
    }

    @Test
    void authenticatedOptInOpensOnlyTheApprovedRoutesToTheProductionBackend() throws Exception {
        Path keys = temporary.resolve("export-wiring-test.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
             var app = startProductionWiring(keys, keyPassword)) {
            String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
            String token = "A".repeat(43);
            String path = "/api/v1/documents/" + UUID.randomUUID() + "/versions/" + UUID.randomUUID()
                    + "/exports";
            // The formal Backend is present, so the request leaves the filter and reaches the real
            // adapter; the deliberately absent database makes it a sanitized 500, not a 401/503.
            assertError(500, "INTERNAL_ERROR", request(client, base + path, token,
                    HttpRequest.BodyPublishers.noBody()));
            // The approved create route is opened too; the absent database fails closed as 503.
            assertError(503, "SERVICE_UNAVAILABLE", request(client, base + "/api/v1/documents", token,
                    HttpRequest.BodyPublishers.ofString("{}")));
            // Every other business route stays denied even though authentication is enabled.
            String unapproved = "/api/v1/documents/" + UUID.randomUUID() + "/versions/" + UUID.randomUUID()
                    + "/extraction-tasks";
            assertError(401, "UNAUTHENTICATED", request(client, base + unapproved, token,
                    HttpRequest.BodyPublishers.ofString("{}")));
        }
    }

    private static ConfigurableApplicationContext startProductionWiring(Path keys, String password) {
        return new SpringApplicationBuilder(LegalDocumentApplication.class)
                .properties(Map.of("server.port", "0", "server.address", "127.0.0.1",
                        "spring.main.banner-mode", "off", "legal.auth.enabled", "true",
                        "LEGAL_DB_URL", "jdbc:mysql://127.0.0.1:1/synthetic?sslMode=VERIFY_IDENTITY",
                        "LEGAL_DB_USER", "synthetic", "LEGAL_DB_PASSWORD", UUID.randomUUID().toString()))
                .run("--server.ssl.enabled=true", "--server.ssl.key-store=" + keys.toUri(),
                        "--server.ssl.key-store-type=PKCS12", "--server.ssl.key-store-password=" + password);
    }

    private static ConfigurableApplicationContext start(Class<?> application, Fixture fixture, Path keys, String password) {
        return new SpringApplicationBuilder(application)
                .initializers(context -> {
                    var beans = context.getBeanFactory();
                    beans.registerSingleton("syntheticSessionService", fixture.sessions);
                    beans.registerSingleton("syntheticExportBackend", fixture.backend);
                })
                .properties("server.port=0", "server.address=127.0.0.1", "spring.main.banner-mode=off")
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

    private static HttpResponse<byte[]> download(HttpClient client, String base, Fixture fixture,
                                                UUID version, String token) throws Exception {
        return download(client, base, fixture, version.toString(), token);
    }

    private static HttpResponse<byte[]> download(HttpClient client, String base, Fixture fixture,
                                                String version, String token) throws Exception {
        return request(client, base + downloadPath(fixture, version), token, HttpRequest.BodyPublishers.noBody());
    }

    private static String downloadPath(Fixture fixture, String version) {
        return "/api/v1/documents/" + fixture.document + "/versions/" + version + "/exports";
    }

    private static HttpResponse<byte[]> request(HttpClient client, String url, String token,
                                                HttpRequest.BodyPublisher body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).POST(body)
                .header("Content-Type", "application/json")
                .header(D01ExportController.REQUEST_ID_HEADER, "caller-chosen-id");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static void assertError(int status, String code, HttpResponse<byte[]> response) {
        assertEquals(status, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Disposition").isEmpty());
        assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
        var json = JSON.readTree(response.body());
        assertEquals(code, json.path("error").path("code").asString());
        assertTrue(json.path("error").path("details").isEmpty());
        String requestId = json.path("requestId").asString();
        assertEquals(requestId, UUID.fromString(requestId).toString());
        response.headers().firstValue(D01ExportController.REQUEST_ID_HEADER)
                .ifPresent(header -> assertEquals(requestId, header));
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertFalse(new String(response.body(), StandardCharsets.UTF_8).contains("虚构样本"));
    }

    private static void assertDownload(Fixture fixture, UUID version, int number, HttpResponse<byte[]> response)
            throws Exception {
        assertEquals(200, response.statusCode());
        assertEquals(MEDIA_TYPE, response.headers().firstValue("Content-Type").orElseThrow());
        String filename = "D01-v" + number + ".docx";
        assertEquals("attachment; filename=\"" + filename + "\"", response.headers()
                .firstValue("Content-Disposition").orElseThrow());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(response.body().length, response.headers().firstValueAsLong("Content-Length").orElseThrow());
        List<String> expected = number == 1
                ? List.of("虚构样本｜民事起诉状 v1", "", "民事起诉状", "D01 共用样例 v1",
                        "", "当事人信息", "原告样本甲；被告样本乙", "", "诉讼请求", "样例金额 100 元",
                        "", "事实与理由", "样例事项 A", "", "证据", "虚构凭据 A",
                        "", "具状人及日期", "虚构签署甲｜2026-12-01")
                : List.of("虚构样本｜民事起诉状 v2 <修订>", "", "民事起诉状", "D01 共用样例 v2",
                        "", "当事人信息", "原告样本甲；被告样本乙", "", "诉讼请求", "样例金额 200 元",
                        "", "事实与理由（修订）", "样例事项 B & <仅 v2>", "", "证据", "",
                        "", "具状人及日期", "虚构签署乙｜2026-12-02");
        assertEquals(expected, documentParagraphs(response.body()));
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(response.body()));
        var event = assertObservedWrite(fixture, response);
        assertEquals(ExportEvent.Status.WRITE_COMPLETED, event.status());
        assertEquals(version, event.versionId());
        assertEquals(fixture.actor, event.actorId());
        assertEquals(digest, event.docxDigest());
        assertNotNull(event.writtenAt());
        if (Boolean.getBoolean("legal.test.exportSamples")) {
            Path directory = Files.createDirectories(Path.of("target", "export-evidence"));
            Files.write(directory.resolve(filename), response.body());
        }
    }

    private static List<String> documentParagraphs(byte[] docx) throws Exception {
        var factory = DocumentBuilderFactory.newDefaultNSInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        String xml = documentXml(docx);
        var document = factory.newDocumentBuilder().parse(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        var paragraphs = document.getElementsByTagNameNS(
                "http://schemas.openxmlformats.org/wordprocessingml/2006/main", "p");
        List<String> text = new ArrayList<>();
        for (int i = 0; i < paragraphs.getLength(); i++) {
            text.add(paragraphs.item(i).getTextContent());
        }
        return text;
    }

    private static ExportEvent assertObservedWrite(Fixture fixture, HttpResponse<byte[]> response)
            throws InterruptedException {
        var event = fixture.observedWrites.poll(5, TimeUnit.SECONDS);
        assertNotNull(event);
        assertEquals(requestId(response), event.requestId());
        return event;
    }

    private static UUID requestId(HttpResponse<byte[]> response) {
        return UUID.fromString(response.headers().firstValue(D01ExportController.REQUEST_ID_HEADER).orElseThrow());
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

    private enum InputFault {
        WRONG_DOCUMENT, WRONG_VERSION, WRONG_NUMBER, WRONG_TEMPLATE, MISSING_PUBLICATION, MISSING_SECTIONS,
        EXTRA_SECTION, MISSING_BODY, SQL_FAILURE
    }

    @FunctionalInterface
    private interface ReadyHook {
        void run() throws SQLException;
    }

    private record ReadOnlyTemplates(Map<UUID, Publication> publications) implements TemplatePublicationStore {
        @Override
        public Optional<Publication> find(Connection connection, UUID id) throws SQLException {
            assertFalse(connection.getAutoCommit());
            return Optional.ofNullable(publications.get(id));
        }

        @Override
        public void append(Connection connection, Publication publication, UUID requestId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Publication> find(Connection connection, String type, String id, int version) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Publication> listHistory(Connection connection, String type, String id) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class Fixture implements D01ExportVersions, ExportEventRecorder, AutoCloseable {
        private final String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;NON_KEYWORDS=ROLE";
        private final Clock clock = Clock.systemUTC();
        private final UUID actor = UUID.randomUUID();
        private final UUID document = UUID.randomUUID();
        private final UUID v1 = UUID.randomUUID();
        private final UUID v2 = UUID.randomUUID();
        private final UUID otherDocumentVersion = UUID.randomUUID();
        private final UUID templateV1 = UUID.randomUUID();
        private final UUID templateV2 = UUID.randomUUID();
        private final UUID unpublishedTemplate = UUID.randomUUID();
        private final String password = "synthetic-export-password";
        private final InMemoryExportEvents events = new InMemoryExportEvents();
        private final LinkedBlockingQueue<ExportEvent> observedWrites = new LinkedBlockingQueue<>();
        private final AtomicInteger bodyReads = new AtomicInteger();
        private final Connection keepAlive;
        private final JdbcSessionService sessions;
        private final D01ExportController.Backend backend;
        private final TemplateConfiguration courtConfig;
        private volatile boolean v2Approved;
        private volatile boolean v2DecisionMatches = true;
        private volatile ReadyHook afterFileReady;
        private volatile boolean failToCreateEvent;
        private volatile ExportEvent.Status failToRecordStatus;
        private volatile InputFault inputFault;

        Fixture() throws Exception {
            this(null, null);
        }

        Fixture(TemplateConfiguration courtConfig, Path courtDirectory) throws Exception {
            this.courtConfig = courtConfig;
            keepAlive = open();
            try (var script = new InputStreamReader(getClass().getResourceAsStream("/auth-schema.sql"),
                    StandardCharsets.UTF_8)) {
                RunScript.execute(keepAlive, script);
            }
            try (var insert = keepAlive.prepareStatement("INSERT INTO USER_ACCOUNT VALUES (?,?,?,?)")) {
                insert.setString(1, actor.toString());
                insert.setString(2, "synthetic-export-user");
                insert.setString(3, PasswordHash.create(password.toCharArray()));
                insert.setString(4, "ENABLED");
                insert.executeUpdate();
            }
            try (var statement = keepAlive.createStatement()) {
                statement.executeUpdate("INSERT INTO DOCUMENT VALUES ('" + document + "','" + actor + "')");
                for (String action : List.of("VIEW", "EXPORT")) {
                    statement.executeUpdate("INSERT INTO DOCUMENT_GRANT VALUES ('" + document + "','" + actor
                            + "','" + action + "',FALSE,'" + actor + "')");
                }
            }
            setGrants(false, true);
            sessions = new JdbcSessionService(this::open, clock);
            var authorization = new JdbcDocumentAuthorization(sessions,
                    new JdbcDocumentAuthorization.RoleMapping(Set.of(), Set.of()));
            ReadOnlyTemplates templates;
            try (var input = getClass().getResourceAsStream("/lu-template-example.json")) {
                var loader = new TemplateConfigLoader();
                var v1 = loader.load(input);
                var headings = new HashMap<>(v1.layout().headings());
                headings.put("facts", "事实与理由（修订）");
                var v2 = new TemplateConfiguration(v1.templateId(), v1.documentType(), 7, v1.source(),
                        v1.applicability(), v1.fields(), v1.sections(),
                        new TemplateConfiguration.Layout("虚构样本｜民事起诉状 v2 <修订>", headings));
                templates = new ReadOnlyTemplates(Map.of(
                        templateV1, new Publication(templateV1, courtConfig == null ? v1 : courtConfig,
                                actor, clock.instant()),
                        templateV2, new Publication(templateV2, v2, actor, clock.instant())));
            }
            backend = new D01ExportController.Backend(this::open, authorization, this, templates, this, courtDirectory);
        }

        private Connection open() throws SQLException {
            return DriverManager.getConnection(url);
        }

        private ExportEvent eventFor(UUID requestId) {
            return events.snapshots().stream().filter(event -> event.requestId().equals(requestId))
                    .findFirst().orElseThrow();
        }

        private void setGrants(boolean view, boolean export) throws SQLException {
            try (Connection connection = open(); var update = connection.prepareStatement(
                    "UPDATE DOCUMENT_GRANT SET active=? WHERE document_id=? AND user_id=? AND action=?")) {
                update.setString(2, document.toString());
                update.setString(3, actor.toString());
                update.setBoolean(1, view);
                update.setString(4, "VIEW");
                assertEquals(1, update.executeUpdate());
                update.setBoolean(1, export);
                update.setString(4, "EXPORT");
                assertEquals(1, update.executeUpdate());
            }
        }

        @Override
        public Target readTarget(Connection connection, UUID documentId, UUID versionId) throws SQLException {
            assertFalse(connection.getAutoCommit());
            assertEquals(document, documentId);
            if (v1.equals(versionId)) {
                UUID template = inputFault == InputFault.MISSING_PUBLICATION ? unpublishedTemplate : templateV1;
                return new Target(new ExportTarget(documentId, v1, true, v1), 1, template);
            }
            if (v2.equals(versionId)) {
                UUID decisionVersion = v2Approved && v2DecisionMatches ? v2 : v1;
                return new Target(new ExportTarget(documentId, v2, v2Approved, decisionVersion), 2, templateV2);
            }
            if (otherDocumentVersion.equals(versionId)) {
                return new Target(new ExportTarget(UUID.randomUUID(), otherDocumentVersion, true, otherDocumentVersion),
                        1, templateV1);
            }
            return null;
        }

        @Override
        public Content readApprovedContent(Connection connection, UUID documentId, UUID versionId)
                throws SQLException, ApprovedContentException {
            assertFalse(connection.getAutoCommit());
            int number = v1.equals(versionId) ? 1 : 2;
            assertTrue(number == 1 || (v2.equals(versionId) && v2Approved));
            bodyReads.incrementAndGet();
            if (number == 1 && courtConfig != null) {
                var values = new java.util.LinkedHashMap<String, tools.jackson.databind.JsonNode>();
                var rendered = new java.util.LinkedHashMap<String, String>();
                for (var entry : D01CourtDocxTest.fictionalValues(courtConfig).properties()) {
                    values.put(entry.getKey(), entry.getValue());
                    rendered.put(entry.getKey(), entry.getValue().toString());
                }
                return new Content(documentId, versionId, number, templateV1, rendered, values);
            }
            var sections = number == 1
                    ? Map.of("title", "D01 共用样例 v1", "parties", "原告样本甲；被告样本乙",
                            "claims", "样例金额 100 元", "facts", "样例事项 A", "evidence", "虚构凭据 A",
                            "signature", "虚构签署甲｜2026-12-01")
                    : Map.of("title", "D01 共用样例 v2", "parties", "原告样本甲；被告样本乙",
                            "claims", "样例金额 200 元", "facts", "样例事项 B & <仅 v2>", "evidence", "",
                            "signature", "虚构签署乙｜2026-12-02");
            UUID template = number == 1 ? templateV1 : templateV2;
            var fault = inputFault;
            if (fault == null) {
                return new Content(documentId, versionId, number, template, sections);
            }
            return switch (fault) {
                case WRONG_DOCUMENT -> new Content(UUID.randomUUID(), versionId, number, template, sections);
                case WRONG_VERSION -> new Content(documentId, UUID.randomUUID(), number, template, sections);
                case WRONG_NUMBER -> new Content(documentId, versionId, number + 1, template, sections);
                case WRONG_TEMPLATE -> new Content(documentId, versionId, number, templateV2, sections);
                case MISSING_PUBLICATION -> new Content(documentId, versionId, number, unpublishedTemplate, sections);
                case MISSING_SECTIONS -> new Content(documentId, versionId, number, template,
                        Map.of("title", "虚构样本"));
                case EXTRA_SECTION -> {
                    var extra = new HashMap<>(sections);
                    extra.put("unknown", "额外栏目");
                    yield new Content(documentId, versionId, number, template, extra);
                }
                case MISSING_BODY -> throw new ApprovedContentException(ContentFailure.BODY_NOT_FOUND);
                case SQL_FAILURE -> throw new SQLException("Synthetic input failure");
            };
        }

        @Override
        public void create(ExportEvent event) throws IOException {
            if (failToCreateEvent) {
                throw new IOException("Synthetic persistence failure");
            }
            events.create(event);
        }

        @Override
        public void update(ExportEvent expected, ExportEvent next) throws IOException {
            if (failToRecordStatus == next.status()) {
                if (next.status() == ExportEvent.Status.WRITE_COMPLETED) {
                    observedWrites.add(expected);
                }
                throw new IOException("Synthetic status update failure");
            }
            events.update(expected, next);
            if (next.status() == ExportEvent.Status.WRITE_COMPLETED) {
                observedWrites.add(next);
            }
            var hook = afterFileReady;
            if (hook != null && next.status() == ExportEvent.Status.FILE_READY) {
                afterFileReady = null;
                try {
                    hook.run();
                } catch (SQLException failure) {
                    throw new IOException("Synthetic state change failed", failure);
                }
            }
        }

        @Override
        public void close() throws SQLException {
            keepAlive.close();
        }
    }
    @Test
    void configuredApplicationOpensTheApprovedRoutesAndStillDefaultsToDenial() throws Exception {
        Path keys = temporary.resolve("export-wiring-test.p12");
        String keyPassword = UUID.randomUUID().toString();
        try (HttpClient client = HttpClient.newBuilder().sslContext(testTls(keys, keyPassword)).build();
             var app = new SpringApplicationBuilder(LegalDocumentApplication.class)
                     .properties("server.port=0", "server.address=127.0.0.1", "spring.main.banner-mode=off",
                             "legal.auth.enabled=true",
                             "LEGAL_DB_URL=jdbc:mysql://127.0.0.1:13306/synthetic"
                                     + "?sslMode=VERIFY_IDENTITY&serverTimezone=UTC",
                             "LEGAL_DB_USER=synthetic", "LEGAL_DB_PASSWORD=synthetic")
                     .run("--server.ssl.enabled=true", "--server.ssl.key-store=" + keys.toUri(),
                             "--server.ssl.key-store-type=PKCS12", "--server.ssl.key-store-password=" + keyPassword)) {
            String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
            String path = "/api/v1/documents/" + UUID.randomUUID() + "/versions/" + UUID.randomUUID() + "/exports";
            var opened = client.send(HttpRequest.newBuilder(URI.create(base + path))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(401, opened.statusCode());
            assertTrue(opened.headers().firstValue(D01ExportController.REQUEST_ID_HEADER).isPresent(),
                    "the configured application reaches the export controller");
            assertEquals("UNAUTHENTICATED", JSON.readTree(opened.body()).path("error").path("code").asString());

            var denied = client.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/documents"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(401, denied.statusCode());
            assertTrue(denied.headers().firstValue(D01ExportController.REQUEST_ID_HEADER).isEmpty(),
                    "unauthenticated command routes still fail closed");
        }
    }

}

package com.cceased.legaldocuments.administration;

import com.cceased.legaldocuments.LegalDocumentApplication;
import com.cceased.legaldocuments.auth.PasswordHash;
import com.cceased.legaldocuments.export.ExportEvent;
import com.cceased.legaldocuments.export.ExportEventRecorder;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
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
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;
import java.util.zip.ZipInputStream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** Full local HTTPS, production application wiring, and V4 MySQL with synthetic test rows. */
class D01HttpsMySqlIT {
    private static final String URL = "jdbc:mysql://127.0.0.1:13306/legal_infra_verify_20261201"
            + "?sslMode=VERIFY_IDENTITY&serverTimezone=UTC";
    private static final String USER = "legal_infra_test";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void downloadsExactApprovedVersionsAcrossAServiceRestartAndHonorsRevocation(@TempDir Path temporary)
            throws Exception {
        assertApprovedSettings();
        Fixture fixture = seed();
        var tls = localTls(temporary);
        try (var client = HttpClient.newBuilder().sslContext(tls.context())
                .connectTimeout(Duration.ofSeconds(5)).build()) {
            String token;
            UUID firstRequest;
            try (var app = start(tls, UnaryOperator.identity())) {
                String base = base(app);
                assertRejected(export(client, base, fixture, fixture.first(), null), 401, "UNAUTHENTICATED");
                token = login(client, base, fixture);
                firstRequest = assertDownload(export(client, base, fixture, fixture.first(), token),
                        fixture, fixture.first(), 1, "Historical fixture", "Current fixture");
                assertDownload(export(client, base, fixture, fixture.second(), token),
                        fixture, fixture.second(), 2, "Current fixture", "Historical fixture");
                assertRejected(export(client, base, fixture, UUID.randomUUID(), token), 404, "NOT_FOUND");
            }
            var revokeAfterReady = new AtomicBoolean();
            try (var restarted = start(tls, delegate -> recordThenRevoke(delegate, fixture, revokeAfterReady))) {
                String base = base(restarted);
                var response = export(client, base, fixture, fixture.first(), token);
                UUID secondRequest = assertDownload(response, fixture, fixture.first(), 1,
                        "Historical fixture", "Current fixture");
                assertNotEquals(firstRequest, secondRequest);
                assertEquals(3, auditStages(firstRequest).size(), "Prior request audit must survive restart");
                revokeAfterReady.set(true);
                var denied = export(client, base, fixture, fixture.first(), token);
                assertRejected(denied, 403, "ACTION_FORBIDDEN");
                assertWriteDenied(UUID.fromString(denied.headers().firstValue("X-Request-Id").orElseThrow()));
                assertFalse(revokeAfterReady.get(), "Request must have reached the committed FILE_READY state");
                assertRejected(export(client, base, fixture, fixture.first(), token), 403, "ACTION_FORBIDDEN");
                var logout = client.send(request(base, "/api/v1/sessions/current")
                        .header("Authorization", "Bearer " + token).DELETE().build(),
                        HttpResponse.BodyHandlers.discarding());
                assertEquals(204, logout.statusCode());
                assertRejected(export(client, base, fixture, fixture.first(), token), 401, "UNAUTHENTICATED");
            }
        }
    }

    private static void assertApprovedSettings() {
        for (var entry : Map.of("URL", URL, "USER", USER).entrySet()) {
            if (!entry.getValue().equals(System.getenv("LEGAL_MYSQL_TEST_" + entry.getKey()))) {
                throw new IllegalStateException("Approved isolated database settings required");
            }
        }
        for (String key : List.of("URL", "USER", "PASSWORD")) {
            String value = System.getenv("LEGAL_MYSQL_TEST_" + key);
            if (value == null || value.isBlank() || !value.equals(System.getenv("LEGAL_DB_" + key))) {
                throw new IllegalStateException("Application and isolated database settings must match");
            }
        }
    }

    private static Fixture seed() throws Exception {
        var fixture = new Fixture(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "fixture-https-" + UUID.randomUUID(), UUID.randomUUID().toString());
        UUID reviewer = UUID.randomUUID();
        String templateId = "fixture-https-" + UUID.randomUUID();
        try (var connection = connect()) {
            connection.setAutoCommit(false);
            execute(connection, "INSERT INTO USER_ACCOUNT(id,login_name,password_hash,status)"
                    + " VALUES (?,?,?,'ENABLED')", fixture.actor(), fixture.login(),
                    PasswordHash.create(fixture.password().toCharArray()));
            execute(connection, "INSERT INTO USER_ACCOUNT(id,login_name,password_hash,status)"
                    + " VALUES (?,?,?,'ENABLED')", reviewer, "fixture-reviewer-" + reviewer, "synthetic-non-login");
            execute(connection, "INSERT INTO DOCUMENT(id,created_by) VALUES (?,?)", fixture.document(), fixture.actor());
            for (String grant : List.of("VIEW", "EXPORT")) {
                execute(connection, "INSERT INTO DOCUMENT_GRANT(document_id,user_id,action,active,granted_by)"
                        + " VALUES (?,?,?,TRUE,?)", fixture.document(), fixture.actor(), grant, fixture.actor());
            }
            insertVersion(connection, fixture, reviewer, fixture.first(), 1, templateId, 4, "Historical fixture");
            insertVersion(connection, fixture, reviewer, fixture.second(), 2, templateId, 7, "Current fixture");
            connection.commit();
        }
        return fixture;
    }

    private static void insertVersion(Connection connection, Fixture fixture, UUID reviewer, UUID version,
                                      int versionNo, String templateId, int templateNo, String body) throws Exception {
        UUID templateVersion = UUID.randomUUID();
        var config = new TemplateConfiguration(templateId, "D01", templateNo, "synthetic", "synthetic",
                List.of(new TemplateConfiguration.Field("facts", true)), List.of("facts"),
                new TemplateConfiguration.Layout("Fixture layout " + templateNo, Map.of("facts", "Facts")));
        new JdbcTemplatePublicationStore().append(connection,
                new Publication(templateVersion, config, fixture.actor(), Instant.now()), UUID.randomUUID());
        String sections = JSON.writeValueAsString(List.of(Map.of("section", "facts", "value", body)));
        execute(connection, "INSERT INTO DOCUMENT_VERSION(id,document_id,version_no,template_version_id,status,revision,"
                + "elements_json) VALUES (?,?,?,?,'APPROVED',1,?)", version, fixture.document(), versionNo,
                templateVersion, sections);
        UUID task = UUID.randomUUID();
        execute(connection, "INSERT INTO REVIEW_TASK(id,version_id,reviewer_id,status) VALUES (?,?,?,'DECIDED')",
                task, version, reviewer);
        execute(connection, "INSERT INTO REVIEW_DECISION(id,review_task_id,decision,decided_by,decided_at)"
                + " VALUES (?,?,'APPROVED',?,CURRENT_TIMESTAMP(6))", UUID.randomUUID(), task, reviewer);
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(URL, USER, System.getenv("LEGAL_MYSQL_TEST_PASSWORD"));
    }

    private static void execute(Connection connection, String sql, Object... values) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                Object value = values[i];
                statement.setObject(i + 1, value instanceof UUID uuid ? uuid.toString() : value);
            }
            assertEquals(1, statement.executeUpdate());
        }
    }

    private static LocalTls localTls(Path directory) throws Exception {
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        if (!Files.exists(keytool)) keytool = keytool.resolveSibling("keytool.exe");
        Path keys = directory.resolve("d01-https.p12");
        String password = UUID.randomUUID().toString();
        var builder = new ProcessBuilder(keytool.toString(), "-genkeypair", "-noprompt", "-alias", "d01-test",
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=localhost",
                "-ext", "SAN=dns:localhost", "-storetype", "PKCS12", "-keystore", keys.toString(),
                "-storepass:env", "D01_TEST_KEYSTORE_PASSWORD");
        builder.environment().put("D01_TEST_KEYSTORE_PASSWORD", password);
        var generator = builder.redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            assertTrue(generator.waitFor(20, TimeUnit.SECONDS), "TLS fixture generation timed out");
            assertEquals(0, generator.exitValue(), "TLS fixture generation failed");
        } finally {
            if (generator.isAlive()) generator.destroyForcibly();
        }
        var trust = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keys)) {
            trust.load(input, password.toCharArray());
        }
        var managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        var context = SSLContext.getInstance("TLS");
        context.init(null, managers.getTrustManagers(), null);
        return new LocalTls(keys, password, context);
    }

    private static ConfigurableApplicationContext start(LocalTls tls, UnaryOperator<ExportEventRecorder> decorate) {
        var app = new SpringApplicationBuilder(LegalDocumentApplication.class)
                .initializers(context -> context.getBeanFactory().addBeanPostProcessor(new BeanPostProcessor() {
                    @Override
                    public Object postProcessAfterInitialization(Object bean, String name) {
                        return bean instanceof ExportEventRecorder recorder ? decorate.apply(recorder) : bean;
                    }
                }))
                .run("--server.port=0", "--server.address=127.0.0.1", "--spring.main.banner-mode=off",
                        "--legal.auth.enabled=true", "--server.ssl.enabled=true",
                        "--server.ssl.key-store=" + tls.keys().toUri(), "--server.ssl.key-store-type=PKCS12",
                        "--server.ssl.key-store-password=" + tls.password());
        for (String key : List.of("URL", "USER", "PASSWORD")) {
            if (!Objects.equals(System.getenv("LEGAL_MYSQL_TEST_" + key),
                    app.getEnvironment().getProperty("LEGAL_DB_" + key))) {
                app.close();
                throw new IllegalStateException("Effective application settings differ from the approved test database");
            }
        }
        return app;
    }

    private static ExportEventRecorder recordThenRevoke(ExportEventRecorder delegate, Fixture fixture,
                                                         AtomicBoolean revokeAfterReady) {
        return new ExportEventRecorder() {
            @Override
            public void create(ExportEvent event) throws IOException {
                delegate.create(event);
            }

            @Override
            public void update(ExportEvent expected, ExportEvent next) throws IOException {
                delegate.update(expected, next);
                if (next.status() == ExportEvent.Status.FILE_READY && revokeAfterReady.compareAndSet(true, false)) {
                    try (var connection = connect()) {
                        execute(connection, "UPDATE DOCUMENT_GRANT SET active=FALSE WHERE document_id=? AND user_id=?"
                                + " AND action='EXPORT'", fixture.document(), fixture.actor());
                    } catch (SQLException failure) {
                        throw new IOException("Could not revoke the synthetic grant after FILE_READY", failure);
                    }
                }
            }
        };
    }

    private static void assertWriteDenied(UUID request) throws SQLException {
        try (var connection = connect(); var select = connection.prepareStatement(
                "SELECT e.status,e.failure,e.docx_digest,e.written_at,a.result,a.failure"
                        + " FROM EXPORT_EVENT e JOIN AUDIT_EVENT a ON a.export_id=e.id AND a.export_status=e.status"
                        + " WHERE e.request_id=?")) {
            select.setString(1, request.toString());
            try (var rows = select.executeQuery()) {
                assertTrue(rows.next());
                assertEquals("WRITE_FAILED", rows.getString(1));
                assertEquals("WRITE_DENIED", rows.getString(2));
                assertTrue(rows.getString(3).matches("[0-9a-f]{64}"));
                assertNull(rows.getTimestamp(4));
                assertEquals("FAILURE", rows.getString(5));
                assertEquals("WRITE_DENIED", rows.getString(6));
                assertFalse(rows.next());
            }
        }
    }

    private static String base(ConfigurableApplicationContext app) {
        return "https://localhost:" + app.getEnvironment().getRequiredProperty("local.server.port");
    }

    private static HttpRequest.Builder request(String base, String path) {
        return HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(15));
    }

    private static String login(HttpClient client, String base, Fixture fixture) throws Exception {
        var response = client.send(request(base, "/api/v1/sessions").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(
                        Map.of("loginName", fixture.login(), "password", fixture.password())))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return JSON.readTree(response.body()).path("data").path("accessToken").asString();
    }

    private static HttpResponse<byte[]> export(HttpClient client, String base, Fixture fixture, UUID version,
                                                String token) throws Exception {
        var request = request(base, "/api/v1/documents/" + fixture.document() + "/versions/" + version + "/exports");
        if (token != null) request.header("Authorization", "Bearer " + token);
        return client.send(request.POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    private static void assertRejected(HttpResponse<byte[]> response, int status, String code) {
        assertEquals(status, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Disposition").isEmpty());
        var body = JSON.readTree(response.body());
        assertEquals(code, body.path("error").path("code").asString());
        assertEquals(response.headers().firstValue("X-Request-Id").orElseThrow(), body.path("requestId").asString());
    }

    private static UUID assertDownload(HttpResponse<byte[]> response, Fixture fixture, UUID version, int versionNo,
                                       String expected, String unexpected) throws Exception {
        assertEquals(200, response.statusCode());
        assertEquals(DOCX, response.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("attachment; filename=\"D01-v" + versionNo + ".docx\"",
                response.headers().firstValue("Content-Disposition").orElseThrow());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(response.body().length, response.headers().firstValueAsLong("Content-Length").orElseThrow());
        try (var archive = new ZipInputStream(new ByteArrayInputStream(response.body()))) {
            String document = null;
            for (var entry = archive.getNextEntry(); entry != null; entry = archive.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    document = new String(archive.readAllBytes(), StandardCharsets.UTF_8);
                    break;
                }
            }
            assertNotNull(document);
            assertTrue(document.contains(expected));
            assertFalse(document.contains(unexpected));
        }
        UUID request = UUID.fromString(response.headers().firstValue("X-Request-Id").orElseThrow());
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(response.body()));
        // The contract records WRITE_COMPLETED after the response bytes are flushed.
        awaitCompletedAudit(request);
        try (var connection = connect(); var select = connection.prepareStatement(
                "SELECT actor_id,version_id,status,docx_digest,written_at FROM EXPORT_EVENT WHERE request_id=?")) {
            select.setString(1, request.toString());
            try (var rows = select.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(fixture.actor().toString(), rows.getString(1));
                assertEquals(version.toString(), rows.getString(2));
                assertEquals("WRITE_COMPLETED", rows.getString(3));
                assertEquals(digest, rows.getString(4));
                assertNotNull(rows.getTimestamp(5));
                assertFalse(rows.next());
            }
        }
        var stages = auditStages(request);
        assertEquals(3, stages.size());
        assertTrue(stages.containsKey("REQUESTED"));
        assertNull(stages.get("REQUESTED"));
        assertEquals(digest, stages.get("FILE_READY"));
        assertEquals(digest, stages.get("WRITE_COMPLETED"));
        return request;
    }

    private static void awaitCompletedAudit(UUID request) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (auditStages(request).containsKey("WRITE_COMPLETED")) return;
            Thread.sleep(25);
        }
        fail("Successful HTTPS download did not persist its terminal audit within five seconds");
    }

    private static Map<String, String> auditStages(UUID request) throws SQLException {
        Map<String, String> stages = new HashMap<>();
        try (var connection = connect(); var select = connection.prepareStatement(
                "SELECT export_status,docx_digest,result FROM AUDIT_EVENT WHERE request_id=? AND action='EXPORT_STATE'")) {
            select.setString(1, request.toString());
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    String status = rows.getString(1);
                    assertFalse(stages.containsKey(status));
                    assertEquals("SUCCESS", rows.getString(3));
                    stages.put(status, rows.getString(2));
                }
            }
        }
        return stages;
    }

    private record Fixture(UUID actor, UUID document, UUID first, UUID second, String login, String password) {}
    private record LocalTls(Path keys, String password, SSLContext context) {}
}

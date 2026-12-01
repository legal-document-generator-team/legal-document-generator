package com.cceased.legaldocuments.administration;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.export.ExportEvent;
import com.cceased.legaldocuments.export.JdbcExportEventRecorder;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore.PublicationConflictException;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real MySQL 8.4 verification for the T14 publication store and T16-D01 event recorder.
 * Requires the separately approved isolated schema and legal_infra_test account; it never
 * provisions DDL, uses synthetic rows only, and does not claim HTTP or production wiring.
 */
class PublicationAndExportIT {
    private static final String URL = "jdbc:mysql://127.0.0.1:13306/legal_infra_verify_20261201"
            + "?sslMode=VERIFY_IDENTITY&serverTimezone=UTC";
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00.123456Z");
    private static final String DIGEST = "a".repeat(64);

    private final JdbcSessionService.Connections connections = this::connect;
    private final JdbcTemplatePublicationStore store = new JdbcTemplatePublicationStore();
    private final JdbcExportEventRecorder recorder =
            new JdbcExportEventRecorder(connections, Clock.fixed(NOW, java.time.ZoneOffset.UTC));
    private UUID actor;
    private UUID documentId;
    private UUID versionId;
    private String templateId;

    @BeforeEach
    void syntheticRows() throws Exception {
        actor = UUID.randomUUID();
        documentId = UUID.randomUUID();
        versionId = UUID.randomUUID();
        templateId = "infra-it-" + UUID.randomUUID();
        String supportTemplate = "infra-support-" + UUID.randomUUID();
        UUID supportVersion = UUID.randomUUID();
        try (Connection connection = connect()) {
            try (var insert = connection.prepareStatement(
                    "INSERT INTO USER_ACCOUNT(id,login_name,password_hash,status) VALUES (?,?,?,'ENABLED')")) {
                insert.setString(1, actor.toString());
                insert.setString(2, "it-" + actor);
                insert.setString(3, "synthetic-not-a-login-hash");
                insert.executeUpdate();
            }
            connection.setAutoCommit(false);
            store.append(connection, new Publication(supportVersion,
                    configuration(supportTemplate, 1), actor, NOW), UUID.randomUUID());
            connection.commit();
            try (var document = connection.prepareStatement(
                    "INSERT INTO DOCUMENT(id,created_by) VALUES (?,?)")) {
                document.setString(1, documentId.toString());
                document.setString(2, actor.toString());
                document.executeUpdate();
            }
            try (var version = connection.prepareStatement(
                    "INSERT INTO DOCUMENT_VERSION(id,document_id,version_no,template_version_id,status,revision)"
                            + " VALUES (?,?,1,?,'DRAFT',0)")) {
                version.setString(1, versionId.toString());
                version.setString(2, documentId.toString());
                version.setString(3, supportVersion.toString());
                version.executeUpdate();
            }
            connection.commit();
        }
    }

    @Test
    void publicationAndAuditCommitTogetherAndReadByExactKey() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            store.append(connection, publication(first, 1), request);
            store.append(connection, publication(second, 2), UUID.randomUUID());
            connection.commit();
        }
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            var loaded = store.find(connection, first).orElseThrow();
            assertEquals(1, loaded.configuration().versionNo());
            assertEquals(templateId, loaded.configuration().templateId());
            assertEquals("D01", loaded.configuration().documentType());
            assertEquals(List.of("facts", "signature"), loaded.configuration().sections());
            assertEquals("Synthetic", loaded.configuration().layout().title());
            assertEquals(NOW, loaded.publishedAt());
            assertEquals(second, store.find(connection, "D01", templateId, 2).orElseThrow().templateVersionId());
            assertEquals(2, store.listHistory(connection, "D01", templateId).size());

            try (var select = connection.prepareStatement(
                    "SELECT action,target_type,target_id,template_version_id,request_id,result,configuration_digest"
                            + " FROM AUDIT_EVENT WHERE template_version_id=?")) {
                select.setString(1, first.toString());
                try (var row = select.executeQuery()) {
                    assertTrue(row.next());
                    assertEquals("TEMPLATE_PUBLISHED", row.getString("action"));
                    assertEquals("TEMPLATE_VERSION", row.getString("target_type"));
                    assertEquals(first.toString(), row.getString("target_id"));
                    assertEquals(request.toString(), row.getString("request_id"));
                    assertEquals("SUCCESS", row.getString("result"));
                    assertEquals(64, row.getString("configuration_digest").length());
                    assertFalse(row.next());
                }
            }
        }
    }

    @Test
    void duplicateNaturalKeyAndUuidAreConflictsAndTypeIsFixed() throws Exception {
        UUID version = UUID.randomUUID();
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            store.append(connection, publication(version, 1), UUID.randomUUID());
            connection.commit();

            connection.setAutoCommit(false);
            assertThrows(PublicationConflictException.class,
                    () -> store.append(connection, publication(version, 2), UUID.randomUUID()));
            connection.rollback();

            connection.setAutoCommit(false);
            assertThrows(PublicationConflictException.class,
                    () -> store.append(connection, publication(UUID.randomUUID(), 1), UUID.randomUUID()));
            connection.rollback();

            var otherType = new TemplateConfiguration(templateId, "D02", 9, "synthetic", "synthetic",
                    List.of(new TemplateConfiguration.Field("facts", true)), List.of("facts"),
                    new TemplateConfiguration.Layout("Synthetic", Map.of("facts", "Facts")));
            connection.setAutoCommit(false);
            assertThrows(PublicationConflictException.class, () -> store.append(connection,
                    new Publication(UUID.randomUUID(), otherType, actor, NOW), UUID.randomUUID()));
            connection.rollback();
        }
    }

    @Test
    void concurrentPublicationsKeepBothVersionsAndRejectTheDuplicate() throws Exception {
        UUID firstVersion = UUID.randomUUID();
        UUID secondVersion = UUID.randomUUID();
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            Callable<String> distinct = successfulPublication(start, firstVersion, 1);
            Future<String> a = workers.submit(distinct);
            Future<String> b = workers.submit(successfulPublication(start, secondVersion, 2));
            start.countDown();
            assertEquals("committed", a.get(20, TimeUnit.SECONDS));
            assertEquals("committed", b.get(20, TimeUnit.SECONDS));
        }
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            assertEquals(2, store.listHistory(connection, "D01", templateId).size());
        }

        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            Future<String> a = workers.submit(successfulPublication(start, UUID.randomUUID(), 3));
            Future<String> b = workers.submit(successfulPublication(start, UUID.randomUUID(), 3));
            start.countDown();
            assertEquals(1, List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)).stream()
                    .filter("committed"::equals).count());
        }
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            assertEquals(1, store.listHistory(connection, "D01", templateId).stream()
                    .filter(publication -> publication.configuration().versionNo() == 3).count());
        }
    }

    @Test
    void exportEventsPersistLegalStagesWithAuditAndRejectStaleOrDuplicateAttempts() throws Exception {
        UUID request = UUID.randomUUID();
        ExportEvent requested = requested(request);
        recorder.create(requested);
        assertThrows(IOException.class, () -> recorder.create(requested(request)));

        ExportEvent ready = new ExportEvent(requested.id(), requested.versionId(), actor, request,
                ExportEvent.Status.FILE_READY, DIGEST, NOW, null, null);
        recorder.update(requested, ready);
        ExportEvent completed = new ExportEvent(requested.id(), requested.versionId(), actor, request,
                ExportEvent.Status.WRITE_COMPLETED, DIGEST, NOW, NOW.plusSeconds(1), null);
        recorder.update(ready, completed);
        assertThrows(IOException.class, () -> recorder.update(requested, completed));

        try (Connection connection = connect();
             var select = connection.prepareStatement(
                     "SELECT status,docx_digest,written_at FROM EXPORT_EVENT WHERE id=?")) {
            select.setString(1, requested.id().toString());
            try (var row = select.executeQuery()) {
                assertTrue(row.next());
                assertEquals("WRITE_COMPLETED", row.getString(1));
                assertEquals(DIGEST, row.getString(2));
                assertEquals(NOW.plusSeconds(1),
                        row.getTimestamp(3, java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")))
                                .toInstant());
            }
        }
        try (Connection connection = connect();
             var select = connection.prepareStatement(
                     "SELECT export_status,result,docx_digest FROM AUDIT_EVENT WHERE export_id=?")) {
            select.setString(1, requested.id().toString());
            try (var rows = select.executeQuery()) {
                java.util.Set<String> statuses = new java.util.HashSet<>();
                while (rows.next()) {
                    statuses.add(rows.getString(1));
                    assertEquals("SUCCESS", rows.getString(2));
                }
                assertEquals(java.util.Set.of("REQUESTED", "FILE_READY", "WRITE_COMPLETED"), statuses);
            }
        }
    }

    private Callable<String> successfulPublication(CountDownLatch start, UUID version, int number) {
        return () -> {
            start.await();
            try (Connection connection = connect()) {
                connection.setAutoCommit(false);
                try {
                    store.append(connection, publication(version, number), UUID.randomUUID());
                    connection.commit();
                    return "committed";
                } catch (PublicationConflictException conflict) {
                    connection.rollback();
                    return "conflict";
                } catch (SQLException failure) {
                    connection.rollback();
                    throw failure;
                }
            }
        };
    }

    private ExportEvent requested(UUID request) {
        return new ExportEvent(UUID.randomUUID(), version(), actor, request,
                ExportEvent.Status.REQUESTED, null, NOW, null, null);
    }

    private UUID version() {
        return versionId;
    }

    private Publication publication(UUID version, int number) {
        return new Publication(version, configuration(templateId, number), actor, NOW);
    }

    private static TemplateConfiguration configuration(String template, int number) {
        return new TemplateConfiguration(template, "D01", number,
                "synthetic source", "synthetic applicability",
                List.of(new TemplateConfiguration.Field("facts", true),
                        new TemplateConfiguration.Field("signature", false)),
                List.of("facts", "signature"),
                new TemplateConfiguration.Layout("Synthetic", Map.of("facts", "Facts", "signature", "Signature")));
    }

    private Connection connect() throws SQLException {
        if (!URL.equals(System.getenv("LEGAL_MYSQL_TEST_URL"))
                || !"legal_infra_test".equals(System.getenv("LEGAL_MYSQL_TEST_USER"))
                || System.getenv("LEGAL_MYSQL_TEST_PASSWORD") == null) {
            throw new IllegalStateException("Approved infra test environment required");
        }
        return DriverManager.getConnection(URL, System.getenv("LEGAL_MYSQL_TEST_USER"),
                System.getenv("LEGAL_MYSQL_TEST_PASSWORD"));
    }
}

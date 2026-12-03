package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.template.TemplatePublicationStore.PublicationConflictException;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Calendar;
import java.util.TimeZone;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** Process-local H2 contract tests for the T14 JDBC adapter; no MySQL deployment claim. */
class JdbcTemplatePublicationStoreTest {
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00.123456Z");

    private String url;
    private Connection keepAlive;
    private UUID actor;
    private JdbcTemplatePublicationStore store;

    @BeforeEach
    void setUp() throws Exception {
        url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        actor = UUID.randomUUID();
        keepAlive = open();
        try (var statement = keepAlive.createStatement()) {
            statement.execute("CREATE TABLE TEMPLATE (id VARBINARY(255) NOT NULL PRIMARY KEY,"
                    + " document_type CHAR(3) NOT NULL)");
            statement.execute("CREATE TABLE TEMPLATE_VERSION (id VARCHAR(36) NOT NULL PRIMARY KEY,"
                    + " template_id VARBINARY(255) NOT NULL, version_no INT NOT NULL, status VARCHAR(16) NOT NULL,"
                    + " source VARCHAR NOT NULL, applicability VARCHAR NOT NULL, fields_json VARCHAR NOT NULL,"
                    + " sections_json VARCHAR NOT NULL, layout_json VARCHAR NOT NULL, published_by VARCHAR(36) NOT NULL,"
                    + " published_at TIMESTAMP(6) NOT NULL,"
                    + " CONSTRAINT uq_template_publication UNIQUE(template_id,version_no))");
            statement.execute("CREATE TABLE AUDIT_EVENT (id VARCHAR(36) NOT NULL PRIMARY KEY,"
                    + " actor_id VARCHAR(36) NOT NULL, action VARCHAR(32) NOT NULL, target_type VARCHAR(32) NOT NULL,"
                    + " target_id VARCHAR(36) NOT NULL, result VARCHAR(16) NOT NULL, request_id VARCHAR(36),"
                    + " occurred_at TIMESTAMP(6) NOT NULL, document_id VARCHAR(36), version_id VARCHAR(36),"
                    + " review_task_id VARCHAR(36), decision VARCHAR(16), account_id VARCHAR(36),"
                    + " grant_action VARCHAR(32), previous_active BOOLEAN, new_active BOOLEAN,"
                    + " template_version_id VARCHAR(36), export_id VARCHAR(36), export_status VARCHAR(24),"
                    + " docx_digest CHAR(64), failure VARCHAR(24), configuration_digest CHAR(64),"
                    + " evidence_reference VARCHAR(255))");
        }
        store = new JdbcTemplatePublicationStore();
    }

    @AfterEach
    void close() throws SQLException {
        keepAlive.close();
    }

    @Test
    void appendWritesPublicationAndAuditOnlyOnCallerCommit() throws Exception {
        UUID version = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        try (Connection reader = open(); Connection writer = open()) {
            writer.setAutoCommit(false);
            store.append(writer, publication(version, 1), requestId);
            assertEquals(1, count(writer, "TEMPLATE_VERSION"));
            assertEquals(1, count(writer, "AUDIT_EVENT"));
            assertEquals(0, count(reader, "TEMPLATE_VERSION"));
            writer.rollback();
            assertEquals(0, count(reader, "TEMPLATE_VERSION"));
            assertEquals(0, count(reader, "AUDIT_EVENT"));

            writer.setAutoCommit(false);
            store.append(writer, publication(version, 1), requestId);
            writer.commit();
            assertEquals(1, count(reader, "TEMPLATE_VERSION"));
            assertEquals(1, count(reader, "TEMPLATE"));
            try (var statement = reader.createStatement();
                 var row = statement.executeQuery("SELECT * FROM AUDIT_EVENT")) {
                assertTrue(row.next());
                assertEquals("TEMPLATE_PUBLISHED", row.getString("action"));
                assertEquals("TEMPLATE_VERSION", row.getString("target_type"));
                assertEquals(version.toString(), row.getString("target_id"));
                assertEquals(version.toString(), row.getString("template_version_id"));
                assertEquals(actor.toString(), row.getString("actor_id"));
                assertEquals(requestId.toString(), row.getString("request_id"));
                assertEquals("SUCCESS", row.getString("result"));
                assertEquals(NOW, row.getTimestamp("occurred_at", utc()).toInstant());
                assertEquals(64, row.getString("configuration_digest").length());
            }
        }
    }

    @Test
    void recordsProjectApprovalSeparatelyAndRejectsMissingOrAmbiguousEvidence(@TempDir Path directory)
            throws Exception {
        UUID version = UUID.randomUUID();
        Publication candidate = publication(version, 2);
        var mapper = JsonMapper.builder().build();
        var registry = mapper.createObjectNode()
                .put("templateVersionId", version.toString())
                .put("publisherAccountId", actor.toString())
                .put("approvedBy", UUID.randomUUID().toString())
                .put("approvedAt", NOW.toString())
                .put("configurationDigest",
                        JdbcTemplatePublicationService.configurationDigest(candidate.configuration()))
                .put("configurationReference", "synthetic-config-v2");
        registry.set("configuration", mapper.valueToTree(candidate.configuration()));
        Path file = directory.resolve("registry.json");
        Files.write(file, mapper.writeValueAsBytes(registry));
        assertThrows(IllegalStateException.class, () -> D01PublicationRegistration.load(file, version));

        registry.put("professionalReviewReference", "synthetic-professional-review");
        Files.write(file, mapper.writeValueAsBytes(registry));
        var reviewed = D01PublicationRegistration.load(file, version);
        assertEquals("synthetic-professional-review", reviewed.findApproval(null, version)
                .orElseThrow().auditReference());

        registry.put("projectApprovalReference", "synthetic-project-decision");
        Files.write(file, mapper.writeValueAsBytes(registry));
        assertThrows(IllegalStateException.class, () -> D01PublicationRegistration.load(file, version));

        registry.remove("professionalReviewReference");
        Files.write(file, mapper.writeValueAsBytes(registry));
        var registration = D01PublicationRegistration.load(file, version);
        assertThrows(IllegalStateException.class, () -> D01PublicationRegistration.load(file, UUID.randomUUID()));
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            var registeredStore = new JdbcTemplatePublicationStore(registration);
            var wrongPublisher = new Publication(version, candidate.configuration(), UUID.randomUUID(), NOW);
            assertThrows(SQLException.class, () -> registeredStore.append(connection, wrongPublisher, UUID.randomUUID()));
            registeredStore.append(connection, candidate, UUID.randomUUID());
            connection.commit();
            try (var statement = connection.createStatement();
                 var row = statement.executeQuery("SELECT evidence_reference FROM AUDIT_EVENT")) {
                assertTrue(row.next());
                assertEquals("PROJECT_APPROVAL:synthetic-project-decision", row.getString(1));
                assertFalse(row.next());
            }
        }
    }

    @Test
    void duplicateUuidNaturalKeyAndChangedTypeAreConflictsNotGenericFailures() throws Exception {
        UUID version = UUID.randomUUID();
        try (Connection connection = open()) {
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

            var otherType = new TemplateConfiguration("template-A", "D02", 9, "synthetic", "synthetic",
                    List.of(new TemplateConfiguration.Field("facts", true)), List.of("facts"),
                    new TemplateConfiguration.Layout("Synthetic", Map.of("facts", "Facts")));
            connection.setAutoCommit(false);
            assertThrows(PublicationConflictException.class, () -> store.append(connection,
                    new Publication(UUID.randomUUID(), otherType, actor, NOW), UUID.randomUUID()));
            connection.rollback();

            connection.setAutoCommit(false);
            store.append(connection, publication(UUID.randomUUID(), 2), UUID.randomUUID());
            connection.commit();
            assertEquals(2, count(connection, "TEMPLATE_VERSION"));
            assertEquals(1, count(connection, "TEMPLATE"));
        }
    }

    @Test
    void readsExactVersionsAndHistoryByFrozenKey() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            store.append(connection, publication(first, 1), UUID.randomUUID());
            store.append(connection, publication(second, 2), UUID.randomUUID());
            connection.commit();

            var byId = store.find(connection, first).orElseThrow();
            assertEquals(1, byId.configuration().versionNo());
            assertEquals("template-A", byId.configuration().templateId());
            assertEquals("D01", byId.configuration().documentType());
            assertEquals(List.of("facts", "signature"), byId.configuration().sections());
            assertEquals("Synthetic", byId.configuration().layout().title());
            assertEquals(NOW, byId.publishedAt());

            var byKey = store.find(connection, "D01", "template-A", 2).orElseThrow();
            assertEquals(second, byKey.templateVersionId());
            assertEquals(2, store.listHistory(connection, "D01", "template-A").size());
            assertTrue(store.find(connection, "D01", "template-A", 3).isEmpty());
            assertTrue(store.find(connection, "D02", "template-A", 1).isEmpty());
        }
    }

    @Test
    void corruptMetadataIsReportedAsStorageFailureNotMissingRow() throws Exception {
        UUID version = UUID.randomUUID();
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            store.append(connection, publication(version, 1), UUID.randomUUID());
            connection.commit();
            try (var statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE TEMPLATE_VERSION SET fields_json='not-json' WHERE id='"
                        + version + "'");
            }
            connection.setAutoCommit(false);
            assertThrows(SQLException.class, () -> store.find(connection, version));
            connection.rollback();
        }
    }

    private Publication publication(UUID version, int number) {
        return new Publication(version, new TemplateConfiguration("template-A", "D01", number,
                "synthetic source", "synthetic applicability",
                List.of(new TemplateConfiguration.Field("facts", true),
                        new TemplateConfiguration.Field("signature", false)),
                List.of("facts", "signature"),
                new TemplateConfiguration.Layout("Synthetic", Map.of("facts", "Facts", "signature", "Signature"))),
                actor, NOW);
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url);
    }

    private static Calendar utc() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    }

    private static int count(Connection connection, String table) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rows.next();
            return rows.getInt(1);
        }
    }
}

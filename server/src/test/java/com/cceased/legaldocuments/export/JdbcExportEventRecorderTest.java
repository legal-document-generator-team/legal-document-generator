package com.cceased.legaldocuments.export;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Calendar;
import java.util.TimeZone;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Process-local H2 contract tests for the T16-D01 event recorder; no MySQL deployment claim. */
class JdbcExportEventRecorderTest {
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00.123456Z");
    private static final String DIGEST = "a".repeat(64);

    private String url;
    private Connection keepAlive;
    private JdbcExportEventRecorder recorder;
    private UUID actor;
    private UUID version;

    @BeforeEach
    void setUp() throws Exception {
        url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        keepAlive = DriverManager.getConnection(url);
        actor = UUID.randomUUID();
        version = UUID.randomUUID();
        try (var statement = keepAlive.createStatement()) {
            statement.execute("CREATE TABLE EXPORT_EVENT (id VARCHAR(36) NOT NULL PRIMARY KEY,"
                    + " version_id VARCHAR(36) NOT NULL, actor_id VARCHAR(36) NOT NULL,"
                    + " request_id VARCHAR(36) NOT NULL UNIQUE, status VARCHAR(24) NOT NULL,"
                    + " docx_digest CHAR(64), requested_at TIMESTAMP(6) NOT NULL,"
                    + " written_at TIMESTAMP(6), failure VARCHAR(24))");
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
        recorder = new JdbcExportEventRecorder(this::open, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void createAndLegalTransitionsAppendOneAuditFactPerState() throws Exception {
        UUID request = UUID.randomUUID();
        ExportEvent requested = requested(request);
        recorder.create(requested);
        assertEquals(1, count("EXPORT_EVENT"));
        assertEquals(1, count("AUDIT_EVENT"));

        ExportEvent ready = new ExportEvent(requested.id(), version, actor, request,
                ExportEvent.Status.FILE_READY, DIGEST, NOW, null, null);
        recorder.update(requested, ready);

        ExportEvent completed = new ExportEvent(requested.id(), version, actor, request,
                ExportEvent.Status.WRITE_COMPLETED, DIGEST, NOW, NOW.plusSeconds(1), null);
        recorder.update(ready, completed);

        try (var statement = keepAlive.createStatement();
             var row = statement.executeQuery("SELECT * FROM EXPORT_EVENT")) {
            assertTrue(row.next());
            assertEquals("WRITE_COMPLETED", row.getString("status"));
            assertEquals(DIGEST, row.getString("docx_digest"));
            assertEquals(NOW, row.getTimestamp("requested_at", utc()).toInstant());
            assertEquals(NOW.plusSeconds(1), row.getTimestamp("written_at", utc()).toInstant());
        }
        java.util.Set<String> audited = new java.util.HashSet<>();
        try (var statement = keepAlive.createStatement();
             var rows = statement.executeQuery("SELECT export_status,result,docx_digest FROM AUDIT_EVENT")) {
            while (rows.next()) {
                audited.add(rows.getString(1));
                assertEquals("SUCCESS", rows.getString(2));
                if (!"REQUESTED".equals(rows.getString(1))) {
                    assertEquals(DIGEST, rows.getString(3));
                }
            }
        }
        assertEquals(java.util.Set.of("REQUESTED", "FILE_READY", "WRITE_COMPLETED"), audited);
    }

    @Test
    void duplicateRequestIsRejectedAndLeavesOneAttempt() throws Exception {
        UUID request = UUID.randomUUID();
        recorder.create(requested(request));
        assertThrows(IOException.class, () -> recorder.create(requested(request)));
        assertEquals(1, count("EXPORT_EVENT"));
        assertEquals(1, count("AUDIT_EVENT"));
    }

    @Test
    void staleExpectedSnapshotAndIllegalTransitionChangeNothing() throws Exception {
        UUID request = UUID.randomUUID();
        ExportEvent requested = requested(request);
        recorder.create(requested);
        ExportEvent stale = new ExportEvent(requested.id(), version, actor, request,
                ExportEvent.Status.FILE_READY, DIGEST, NOW, null, null);
        assertThrows(IOException.class, () -> recorder.update(stale, new ExportEvent(requested.id(), version,
                actor, request, ExportEvent.Status.WRITE_COMPLETED, DIGEST, NOW, NOW, null)));
        assertEquals("REQUESTED", status());

        assertThrows(IOException.class, () -> recorder.update(requested, new ExportEvent(requested.id(), version,
                actor, request, ExportEvent.Status.WRITE_COMPLETED, DIGEST, NOW, NOW, null)));
        assertEquals("REQUESTED", status());
        assertEquals(1, count("AUDIT_EVENT"));
    }

    @Test
    void auditFailureRollsBackTheStateChange() throws Exception {
        UUID request = UUID.randomUUID();
        ExportEvent requested = requested(request);
        try (var statement = keepAlive.createStatement()) {
            statement.execute("DROP TABLE AUDIT_EVENT");
        }
        assertThrows(IOException.class, () -> recorder.create(requested));
        assertEquals(0, count("EXPORT_EVENT"));
    }

    private ExportEvent requested(UUID request) {
        return new ExportEvent(UUID.randomUUID(), version, actor, request,
                ExportEvent.Status.REQUESTED, null, NOW, null, null);
    }

    private String status() throws SQLException {
        try (var statement = keepAlive.createStatement();
             var row = statement.executeQuery("SELECT status FROM EXPORT_EVENT")) {
            row.next();
            return row.getString(1);
        }
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url);
    }

    private static Calendar utc() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    }

    private int count(String table) throws SQLException {
        try (var statement = keepAlive.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rows.next();
            return rows.getInt(1);
        }
    }
}

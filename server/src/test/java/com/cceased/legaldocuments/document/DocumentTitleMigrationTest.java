package com.cceased.legaldocuments.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.UUID;
import org.h2.tools.RunScript;
import org.junit.jupiter.api.Test;

class DocumentTitleMigrationTest {
    @Test
    void nullableTitleMigrationPreservesAnExistingDocument() throws Exception {
        try (var database = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
             var sql = database.createStatement()) {
            sql.execute("CREATE TABLE DOCUMENT(id VARCHAR(36) PRIMARY KEY, created_at TIMESTAMP NOT NULL)");
            sql.execute("CREATE TABLE USER_ACCOUNT(id CHAR(36) PRIMARY KEY)");
            sql.execute("CREATE TABLE DOCUMENT_VERSION(document_id CHAR(36), id CHAR(36), template_version_id CHAR(36), "
                    + "UNIQUE(document_id,id), UNIQUE(id,template_version_id))");
            sql.execute("INSERT INTO DOCUMENT VALUES ('old-document', TIMESTAMP '2026-12-01 10:00:00')");
            try (var migration = new InputStreamReader(
                    getClass().getResourceAsStream("/db/migration/V7__d01_title_and_court_draft_source.sql"), StandardCharsets.UTF_8)) {
                RunScript.execute(database, migration);
            }
            try (var row = sql.executeQuery("SELECT id, created_at, title FROM DOCUMENT")) {
                assertTrue(row.next());
                assertEquals("old-document", row.getString(1));
                assertEquals("2026-12-01 10:00:00.0", row.getTimestamp(2).toString());
                assertNull(row.getString(3));
            }
        }
    }
}

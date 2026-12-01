package com.cceased.legaldocuments.administration;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Grant;
import com.cceased.legaldocuments.document.DocumentCommandException;
import com.cceased.legaldocuments.document.DocumentVersionStatus;
import com.cceased.legaldocuments.document.SyntheticDatabase;
import com.cceased.legaldocuments.review.ReviewAudit;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.review.ReviewTaskStatus;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Calendar;
import java.util.TimeZone;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Process-local H2 contract tests; no configured MySQL URL, schema migration or concurrency claim. */
class JdbcAuditStoreTest {
    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");
    private static final String BODY = "synthetic document body excluded from audit";

    @Test
    void reviewAppendIsInvisibleUntilCallerCommitAndLaterRollbackDiscardsOnlyPendingAppend() throws Exception {
        try (var db = new SyntheticDatabase(); var writer = db.open(); var observer = db.open()) {
            auditSchema(db);
            var store = new JdbcAuditStore();
            var approved = reviewEvent(db.user, "APPROVED", "SUCCESS");
            writer.setAutoCommit(false);
            store.record(writer, approved);
            assertEquals(1, count(writer, "AUDIT_EVENT"));
            assertEquals(0, count(observer, "AUDIT_EVENT"));
            assertFalse(writer.getAutoCommit());
            writer.commit();
            assertEquals(1, count(observer, "AUDIT_EVENT"));
            store.record(writer, reviewEvent(db.user, "REJECTED", "SUCCESS"));
            assertEquals(2, count(writer, "AUDIT_EVENT"));
            assertEquals(1, count(observer, "AUDIT_EVENT"));
            writer.rollback();
            assertEquals(1, count(observer, "AUDIT_EVENT"));
            try (var s = observer.createStatement(); var row = s.executeQuery("SELECT * FROM AUDIT_EVENT")) {
                assertTrue(row.next());
                assertNotNull(UUID.fromString(row.getString("id")));
                assertEquals(approved.actorId().toString(), row.getString("actor_id"));
                assertEquals("REVIEW_DECISION", row.getString("action"));
                assertEquals("REVIEW_TASK", row.getString("target_type"));
                assertEquals(approved.reviewTaskId().toString(), row.getString("target_id"));
                assertEquals(approved.documentId().toString(), row.getString("document_id"));
                assertEquals(approved.versionId().toString(), row.getString("version_id"));
                assertEquals(approved.reviewTaskId().toString(), row.getString("review_task_id"));
                assertEquals("APPROVED", row.getString("decision"));
                assertEquals("SUCCESS", row.getString("result"));
                assertNull(row.getString("request_id"));
                assertEquals(NOW, row.getTimestamp("occurred_at", utc()).toInstant());
                assertFalse(row.next());
            }
        }
    }

    @Test
    void realReviewServicePersistsMinimalAuditTogetherWithRejectedDecisionWithoutOpinionBodyOrToken() throws Exception {
        try (var db = new SyntheticDatabase()) {
            auditSchema(db);
            var review = pendingReview(db);
            String opinion = "synthetic private rejection opinion excluded from audit";
            var service = db.reviewService(new JdbcAuditStore());
            var result = service.decide(review.token(), review.taskId(), 5, ReviewDecisionValue.REJECTED, opinion);
            assertEquals(DocumentVersionStatus.REJECTED, result.status());
            var task = service.readTask(review.token(), review.taskId());
            assertEquals(ReviewTaskStatus.DECIDED, task.taskStatus());
            assertEquals(opinion, task.decision().opinion());
            assertEquals(6, task.versionRevision());
            assertEquals(1, db.count("REVIEW_DECISION"));
            assertEquals(1, db.count("AUDIT_EVENT"));
            try (var c = db.open(); var s = c.createStatement(); var row = s.executeQuery("SELECT * FROM AUDIT_EVENT")) {
                assertTrue(row.next());
                assertEquals(review.reviewerId().toString(), row.getString("actor_id"));
                assertEquals(review.documentId().toString(), row.getString("document_id"));
                assertEquals(review.versionId().toString(), row.getString("version_id"));
                assertEquals(review.taskId().toString(), row.getString("review_task_id"));
                assertEquals("REJECTED", row.getString("decision"));
                assertEquals("SUCCESS", row.getString("result"));
                assertNull(row.getString("request_id"));
                var contents = new StringBuilder();
                for (int column = 1; column <= row.getMetaData().getColumnCount(); column++) {
                    contents.append(row.getString(column)).append('\n');
                }
                assertFalse(contents.toString().contains(opinion));
                assertFalse(contents.toString().contains(BODY));
                assertFalse(contents.toString().contains(review.token()));
                assertFalse(contents.toString().contains(SyntheticDatabase.PASSWORD));
                assertFalse(contents.toString().contains("pbkdf2"));
                assertFalse(row.next());
            }
        }
    }

    @Test
    void missingAuditTableOrRealSqlConstraintFailureRollsBackDecisionTaskAndVersion() throws Exception {
        for (boolean constrainedTable : new boolean[]{false, true}) {
            try (var db = new SyntheticDatabase()) {
                if (constrainedTable) {
                    auditSchema(db);
                    db.execute("ALTER TABLE AUDIT_EVENT ADD CONSTRAINT synthetic_reject_review CHECK (action='DOCUMENT_GRANT_CHANGED')");
                }
                var review = pendingReview(db);
                var service = db.reviewService(new JdbcAuditStore());
                var failure = assertThrows(DocumentCommandException.class, () -> service.decide(
                        review.token(), review.taskId(), 5, ReviewDecisionValue.APPROVED, null));
                assertEquals(DocumentCommandException.Code.INTERNAL_ERROR, failure.code());
                assertFalse(failure.getMessage().contains("AUDIT_EVENT"));
                assertEquals(0, db.count("REVIEW_DECISION"));
                var task = service.readTask(review.token(), review.taskId());
                assertEquals(ReviewTaskStatus.OPEN, task.taskStatus());
                assertEquals(DocumentVersionStatus.PENDING_REVIEW, task.versionStatus());
                assertEquals(5, task.versionRevision());
                assertNull(task.decision());
                if (constrainedTable) assertEquals(0, db.count("AUDIT_EVENT"));
            }
        }
    }

    @Test
    void unsupportedDecisionOrOutcomeCannotBecomeArbitraryAuditText() throws Exception {
        try (var db = new SyntheticDatabase(); var c = db.open()) {
            auditSchema(db);
            c.setAutoCommit(false);
            var store = new JdbcAuditStore();
            for (String[] values : new String[][]{
                    {"APPROVED\nsynthetic-body", "SUCCESS"}, {"APPROVED", "synthetic-token"}, {"REJECTED", "FAILED"}}) {
                assertThrows(IllegalArgumentException.class,
                        () -> store.record(c, reviewEvent(db.user, values[0], values[1])));
            }
            assertEquals(0, count(c, "AUDIT_EVENT"));
            c.rollback();
        }
    }

    @Test
    void grantChangeAuditTracksPreviousValuesAndRollsBackWithTheGrant() throws Exception {
        try (var db = new SyntheticDatabase(); var c = db.open(); var observer = db.open()) {
            auditSchema(db);
            UUID document = db.newDocument();
            UUID account = db.newUser("synthetic-grantee");
            db.grant(document, account, "EXPORT");
            var store = new JdbcAuditStore();
            c.setAutoCommit(false);
            setExport(c, document, account, false);
            store.recordGrantChange(c, new JdbcAuditStore.GrantChange(db.user, document, account, Grant.EXPORT, true, false, NOW));
            assertTrue(exportActive(observer, document, account));
            assertEquals(0, count(observer, "AUDIT_EVENT"));
            c.commit();
            assertFalse(exportActive(observer, document, account));
            assertEquals(1, count(observer, "AUDIT_EVENT"));
            setExport(c, document, account, true);
            store.recordGrantChange(c, new JdbcAuditStore.GrantChange(db.user, document, account, Grant.EXPORT, false, true, NOW));
            c.rollback();
            assertFalse(exportActive(observer, document, account));
            assertEquals(1, count(observer, "AUDIT_EVENT"));
            try (var s = observer.createStatement(); var row = s.executeQuery("SELECT * FROM AUDIT_EVENT")) {
                assertTrue(row.next());
                assertEquals("DOCUMENT_GRANT_CHANGED", row.getString("action"));
                assertEquals("DOCUMENT", row.getString("target_type"));
                assertEquals(document.toString(), row.getString("target_id"));
                assertEquals(account.toString(), row.getString("account_id"));
                assertEquals("EXPORT", row.getString("grant_action"));
                assertTrue(row.getBoolean("previous_active"));
                assertFalse(row.getBoolean("new_active"));
                assertNull(row.getString("decision"));
                assertNull(row.getString("request_id"));
                assertFalse(row.next());
            }
            // A newly inserted grant has no prior value; preserve SQL NULL instead of false.
            try (var s = c.prepareStatement("INSERT INTO DOCUMENT_GRANT VALUES (?,?,'VIEW',TRUE,?)")) {
                s.setString(1, document.toString()); s.setString(2, account.toString());
                s.setString(3, db.user.toString()); s.executeUpdate();
            }
            store.recordGrantChange(c, new JdbcAuditStore.GrantChange(db.user, document, account, Grant.VIEW, null, true, NOW));
            c.commit();
            try (var s = observer.createStatement(); var row = s.executeQuery("SELECT previous_active,new_active FROM AUDIT_EVENT WHERE grant_action='VIEW'")) {
                assertTrue(row.next()); assertNull(row.getObject(1)); assertTrue(row.getBoolean(2)); assertFalse(row.next());
            }
        }
    }

    @Test
    void auditWriterRequiresCallerOwnedTransactionsForBothEventTypes() throws Exception {
        try (var db = new SyntheticDatabase(); var c = db.open()) {
            auditSchema(db);
            var store = new JdbcAuditStore();
            assertTrue(c.getAutoCommit());
            assertThrows(IllegalStateException.class, () -> store.record(c, reviewEvent(db.user, "APPROVED", "SUCCESS")));
            assertThrows(IllegalStateException.class, () -> store.recordGrantChange(c,
                    new JdbcAuditStore.GrantChange(db.user, UUID.randomUUID(), db.user, Grant.VIEW, null, true, NOW)));
            assertEquals(0, count(c, "AUDIT_EVENT"));
        }
    }

    private static ReviewAudit.Event reviewEvent(UUID actor, String decision, String outcome) {
        return new ReviewAudit.Event(actor, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), decision, outcome, NOW);
    }

    private record PendingReview(UUID documentId, UUID versionId, UUID reviewerId, String token, UUID taskId) { }

    private static PendingReview pendingReview(SyntheticDatabase db) throws Exception {
        UUID document = db.newDocument();
        UUID version = db.insertVersion(new SyntheticDatabase.VersionSpec(document, 1,
                DocumentVersionStatus.PENDING_REVIEW, 5, UUID.randomUUID(), null, null, null, BODY, "[]", null));
        UUID reviewer = db.newUser("synthetic-audit-reviewer");
        db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
        db.grant(document, reviewer, "VIEW"); db.grant(document, reviewer, "REVIEW");
        return new PendingReview(document, version, reviewer, db.loginAs("synthetic-audit-reviewer"),
                db.insertTask(version, reviewer, ReviewTaskStatus.OPEN));
    }

    private static int count(Connection connection, String table) throws SQLException {
        try (var s = connection.createStatement(); var row = s.executeQuery("SELECT COUNT(*) FROM " + table)) {
            assertTrue(row.next()); return row.getInt(1);
        }
    }

    private static void setExport(Connection connection, UUID document, UUID account, boolean active) throws SQLException {
        try (var s = connection.prepareStatement("UPDATE DOCUMENT_GRANT SET active=? WHERE document_id=? AND user_id=? AND action='EXPORT'")) {
            s.setBoolean(1, active); s.setString(2, document.toString()); s.setString(3, account.toString());
            assertEquals(1, s.executeUpdate());
        }
    }

    private static boolean exportActive(Connection connection, UUID document, UUID account) throws SQLException {
        try (var s = connection.prepareStatement("SELECT active FROM DOCUMENT_GRANT WHERE document_id=? AND user_id=? AND action='EXPORT'")) {
            s.setString(1, document.toString()); s.setString(2, account.toString());
            try (var row = s.executeQuery()) { assertTrue(row.next()); return row.getBoolean(1); }
        }
    }

    private static Calendar utc() { return Calendar.getInstance(TimeZone.getTimeZone("UTC")); }

    private static void auditSchema(SyntheticDatabase db) throws SQLException {
        // Test-only projection of the writer's columns; not a production/Flyway schema approval.
        db.execute("CREATE TABLE AUDIT_EVENT (id VARCHAR(36) PRIMARY KEY,actor_id VARCHAR(36) NOT NULL,"
                + "action VARCHAR(64) NOT NULL,target_type VARCHAR(32) NOT NULL,target_id VARCHAR(36) NOT NULL,"
                + "result VARCHAR(16) NOT NULL,request_id VARCHAR(64),occurred_at TIMESTAMP NOT NULL,"
                + "document_id VARCHAR(36),version_id VARCHAR(36),review_task_id VARCHAR(36),decision VARCHAR(16),"
                + "account_id VARCHAR(36),grant_action VARCHAR(32),previous_active BOOLEAN,new_active BOOLEAN)");
    }
}

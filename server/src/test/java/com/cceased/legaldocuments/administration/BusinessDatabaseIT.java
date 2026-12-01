package com.cceased.legaldocuments.administration;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Grant;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Operation;
import com.cceased.legaldocuments.auth.JdbcAccountLocks;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.auth.PasswordHash;
import com.cceased.legaldocuments.document.DocumentCommandException;
import com.cceased.legaldocuments.document.DocumentVersionStatus;
import com.cceased.legaldocuments.document.DraftPatchMerger.DraftContent;
import com.cceased.legaldocuments.document.DraftPatchParser;
import com.cceased.legaldocuments.document.JdbcDraftService;
import com.cceased.legaldocuments.document.TemplateBinding;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.review.JdbcReviewStore;
import com.cceased.legaldocuments.review.ReviewAudit;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.review.ReviewTaskStatus;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Explicit mysql-integration/Failsafe execution only; normal Surefire does not discover *IT.
 * Requires separately approved V1/V2/V3 in the exact isolated schema below and a limited DML
 * account. Never provisions, migrates, cleans a schema or deletes fixture/history rows.
 * Every test creates only UUID-scoped synthetic accounts/documents. Template checks are an
 * explicit controlled double, not the real published catalogue or legal verification.
 *
 * The account-lock test covers the helper itself. PR26 service wiring and its candidate-role
 * REPEATABLE READ window remain separate integration concerns; these tests do not claim a fix.
 */
class BusinessDatabaseIT {
    private static final String SCHEMA = "legal_document_verify_20261201";
    private static final String URL = "jdbc:mysql://127.0.0.1:13306/" + SCHEMA
            + "?sslMode=VERIFY_IDENTITY&serverTimezone=UTC";
    private static final String ACCOUNT = "legal_document_test";
    private static final String DATA_DIRECTORY = "G:/mysql/legal-document-8.4.13-data";
    private static final String FIXTURE_PASSWORD = "synthetic-business-database-fixture";
    private static final String HASH = PasswordHash.create(FIXTURE_PASSWORD.toCharArray());
    private static final String FACTS = "fictional business database facts";

    private String password;
    private UUID actor;
    private UUID reviewer;
    private UUID template;
    private String actorToken;
    private String reviewerToken;
    private JdbcSessionService sessions;
    private JdbcDocumentAuthorization authorization;
    private JdbcDocumentAuthorization.RoleMapping roles;
    private JdbcDraftService drafts;
    private final JdbcAuditStore audit = new JdbcAuditStore();

    private Connection open() throws SQLException {
        if (!URL.equals(System.getenv("LEGAL_MYSQL_TEST_URL"))
                || !ACCOUNT.equals(System.getenv("LEGAL_MYSQL_TEST_USER"))
                || password == null || password.isEmpty()) {
            throw new IllegalStateException("Approved isolated business test configuration required");
        }
        Connection connection = DriverManager.getConnection(URL, ACCOUNT, password);
        if (!SCHEMA.equals(connection.getCatalog())) {
            connection.close();
            throw new IllegalStateException("Unexpected business test schema");
        }
        return connection;
    }

    @BeforeEach
    void approvedPhysicalTargetBeforeAnyFixtureWrites() throws Exception {
        password = System.getenv("LEGAL_MYSQL_TEST_PASSWORD");
        try (Connection c = open(); var statement = c.createStatement()) {
            try (var rows = statement.executeQuery("SELECT VERSION(),@@port,@@require_secure_transport,@@datadir,CURRENT_USER()")) {
                assertTrue(rows.next());
                assertEquals("8.4.13", rows.getString(1));
                assertEquals(13306, rows.getInt(2));
                assertTrue(rows.getBoolean(3));
                assertEquals(DATA_DIRECTORY, rows.getString(4).replace('\\', '/').replaceAll("/+$", ""));
                assertTrue(rows.getString(5).startsWith(ACCOUNT + "@"));
            }
            try (var rows = statement.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_cipher'")) {
                assertTrue(rows.next()); assertFalse(rows.getString(2).isBlank());
            }
        }
        actor = UUID.randomUUID(); reviewer = UUID.randomUUID(); template = UUID.randomUUID();
        String actorLogin = "fixture-actor-" + actor;
        String reviewerLogin = "fixture-reviewer-" + reviewer;
        String inputCode = "FIXTURE_I_" + actor;
        String reviewCode = "FIXTURE_R_" + reviewer;
        try (Connection c = open()) {
            account(c, actor, actorLogin); account(c, reviewer, reviewerLogin);
            role(c, actor, inputCode); role(c, reviewer, reviewCode);
        }
        roles = new JdbcDocumentAuthorization.RoleMapping(Set.of(inputCode), Set.of(reviewCode));
        sessions = new JdbcSessionService(this::open, Clock.systemUTC());
        authorization = new JdbcDocumentAuthorization(sessions, roles);
        drafts = new JdbcDraftService(this::open, sessions, roles, new ControlledTemplate(template), Clock.systemUTC());
        actorToken = sessions.login(actorLogin, FIXTURE_PASSWORD.toCharArray()).accessToken();
        reviewerToken = sessions.login(reviewerLogin, FIXTURE_PASSWORD.toCharArray()).accessToken();
    }

    @Test
    void actualMigrationsOneTwoAndThreeAreRecordedAndTestAccountHasNoDdlPower() throws Exception {
        try (Connection c = open(); var statement = c.createStatement()) {
            Set<String> versions = new HashSet<>();
            try (var rows = statement.executeQuery("SELECT version,success FROM flyway_schema_history WHERE version IS NOT NULL")) {
                while (rows.next()) { assertTrue(rows.getBoolean(2)); assertTrue(versions.add(rows.getString(1))); }
            }
            assertEquals(Set.of("1", "2", "3"), versions);
            try (var rows = statement.executeQuery("SHOW GRANTS")) {
                while (rows.next()) {
                    String grants = rows.getString(1).toUpperCase(Locale.ROOT);
                    assertFalse(grants.contains("ALL PRIVILEGES")); assertFalse(grants.contains("GRANT OPTION"));
                    assertFalse(grants.contains("CREATE ")); assertFalse(grants.contains("ALTER "));
                    assertFalse(grants.contains("DROP "));
                }
            }
        }
    }

    @Test
    void approvedReviewCommitsDecisionTaskVersionAndActualAuditTogether() throws Exception {
        Flow flow = openedFlow();
        var result = review(audit).decide(reviewerToken, flow.taskId(), flow.revision(), ReviewDecisionValue.APPROVED, null);
        assertEquals(DocumentVersionStatus.APPROVED, result.status());
        assertTerminal(flow, ReviewDecisionValue.APPROVED, flow.revision() + 1);
        assertMinimalReviewAudit(flow, "APPROVED", null);
    }

    @Test
    void rejectedReviewKeepsOpinionInDecisionButOnlyTypedMetadataInAudit() throws Exception {
        Flow flow = openedFlow();
        String opinion = "fictional rejection opinion not permitted in audit";
        review(audit).decide(reviewerToken, flow.taskId(), flow.revision(), ReviewDecisionValue.REJECTED, opinion);
        assertTerminal(flow, ReviewDecisionValue.REJECTED, flow.revision() + 1);
        assertEquals(opinion, review(audit).readTask(reviewerToken, flow.taskId()).decision().opinion());
        assertMinimalReviewAudit(flow, "REJECTED", opinion);
    }

    @Test
    void actualAuditForeignKeyFailureRollsBackTheWholeReviewDecision() throws Exception {
        Flow flow = openedFlow();
        AtomicReference<SQLException> failure = new AtomicReference<>();
        ReviewAudit invalidActor = (connection, event) -> {
            try {
                audit.record(connection, new ReviewAudit.Event(UUID.randomUUID(), event.documentId(),
                        event.versionId(), event.reviewTaskId(), event.decision(), event.outcome(), event.occurredAt()));
            } catch (SQLException ex) { failure.set(ex); throw ex; }
        };
        assertEquals(DocumentCommandException.Code.INTERNAL_ERROR, assertThrows(DocumentCommandException.class,
                () -> review(invalidActor).decide(reviewerToken, flow.taskId(), flow.revision(), ReviewDecisionValue.APPROVED, null)).code());
        assertNotNull(failure.get()); assertEquals(1452, failure.get().getErrorCode());
        assertPendingWithoutDecisionOrAudit(flow);
    }

    @Test
    void auditCheckFailureAfterARealAppendAlsoRollsBackThatAppendAndReview() throws Exception {
        Flow flow = openedFlow();
        AtomicReference<SQLException> failure = new AtomicReference<>();
        ReviewAudit checkFailure = (connection, event) -> {
            audit.record(connection, event); // A real append precedes the deliberate SQL fault.
            try (var s = connection.prepareStatement("INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,"
                    + "result,occurred_at,document_id,version_id,review_task_id,decision) "
                    + "VALUES (?,?,'REVIEW_DECISION','REVIEW_TASK',?,'FAILED',?,?,?,?,?)")) {
                s.setString(1, UUID.randomUUID().toString()); s.setString(2, event.actorId().toString());
                s.setString(3, event.reviewTaskId().toString()); s.setTimestamp(4, Timestamp.from(event.occurredAt()), utc());
                s.setString(5, event.documentId().toString()); s.setString(6, event.versionId().toString());
                s.setString(7, event.reviewTaskId().toString()); s.setString(8, event.decision());
                s.executeUpdate();
            } catch (SQLException ex) { failure.set(ex); throw ex; }
        };
        assertEquals(DocumentCommandException.Code.INTERNAL_ERROR, assertThrows(DocumentCommandException.class,
                () -> review(checkFailure).decide(reviewerToken, flow.taskId(), flow.revision(), ReviewDecisionValue.APPROVED, null)).code());
        assertNotNull(failure.get()); assertEquals(3819, failure.get().getErrorCode());
        assertPendingWithoutDecisionOrAudit(flow);
    }

    @Test
    void explicitlyAuthorizedGrantTransactionCommitsTypedBeforeAndAfterValues() throws Exception {
        Flow flow = openedFlow();
        grant(flow.documentId(), actor, "MANAGE_GRANTS"); // Explicit synthetic setup, never creator bootstrap.
        try (Connection c = open()) {
            c.setAutoCommit(false);
            authorizeGrantFixture(c, flow.documentId());
            try (var s = c.prepareStatement("INSERT INTO DOCUMENT_GRANT(document_id,user_id,action,active,granted_by) VALUES (?,?,'EXPORT',TRUE,?)")) {
                s.setString(1, flow.documentId().toString()); s.setString(2, reviewer.toString());
                s.setString(3, actor.toString()); s.executeUpdate();
            }
            audit.recordGrantChange(c, new JdbcAuditStore.GrantChange(actor, flow.documentId(), reviewer, Grant.EXPORT, null, true, Clock.systemUTC().instant()));
            c.commit();
            authorizeGrantFixture(c, flow.documentId());
            setExport(c, flow.documentId(), false);
            audit.recordGrantChange(c, new JdbcAuditStore.GrantChange(actor, flow.documentId(), reviewer, Grant.EXPORT, true, false, Clock.systemUTC().instant()));
            c.commit();
            assertFalse(exportActive(c, flow.documentId()));
            try (var s = c.prepareStatement("SELECT actor_id,target_type,target_id,account_id,grant_action,previous_active,new_active,request_id "
                    + "FROM AUDIT_EVENT WHERE document_id=? AND action='DOCUMENT_GRANT_CHANGED' ORDER BY previous_active IS NULL DESC")) {
                s.setString(1, flow.documentId().toString());
                try (var rows = s.executeQuery()) {
                    assertTrue(rows.next()); assertEquals(actor.toString(), rows.getString(1));
                    assertEquals("DOCUMENT", rows.getString(2)); assertEquals(flow.documentId().toString(), rows.getString(3));
                    assertEquals(reviewer.toString(), rows.getString(4)); assertEquals("EXPORT", rows.getString(5));
                    assertNull(rows.getObject(6)); assertTrue(rows.getBoolean(7)); assertNull(rows.getString(8));
                    assertTrue(rows.next()); assertTrue(rows.getBoolean(6)); assertFalse(rows.getBoolean(7));
                    assertFalse(rows.next());
                }
            }
            c.rollback();
        }
    }

    @Test
    void successfulAuditAppendAndGrantWriteBothDisappearWhenCallerRollsBack() throws Exception {
        Flow flow = openedFlow();
        grant(flow.documentId(), actor, "MANAGE_GRANTS");
        grant(flow.documentId(), reviewer, "EXPORT");
        try (Connection c = open(); Connection observer = open()) {
            c.setAutoCommit(false);
            authorizeGrantFixture(c, flow.documentId());
            setExport(c, flow.documentId(), false);
            audit.recordGrantChange(c, new JdbcAuditStore.GrantChange(actor, flow.documentId(), reviewer, Grant.EXPORT, true, false, Clock.systemUTC().instant()));
            assertEquals(1, count(c, "AUDIT_EVENT", "document_id", flow.documentId()));
            assertEquals(0, count(observer, "AUDIT_EVENT", "document_id", flow.documentId()));
            assertTrue(exportActive(observer, flow.documentId()));
            c.rollback();
            assertTrue(exportActive(observer, flow.documentId()));
            assertEquals(0, count(observer, "AUDIT_EVENT", "document_id", flow.documentId()));
        }
    }

    @Test
    void actualSnapshotAndAuditTriggersRejectUpdateAndDeleteWithSqlState45000() throws Exception {
        Flow flow = openedFlow();
        review(audit).decide(reviewerToken, flow.taskId(), flow.revision(), ReviewDecisionValue.APPROVED, null);
        try (Connection c = open()) {
            assertSignal(c, "UPDATE CONFIRMED_SNAPSHOT SET fact_text=fact_text WHERE id=?", flow.snapshotId());
            assertSignal(c, "DELETE FROM CONFIRMED_SNAPSHOT WHERE id=?", flow.snapshotId());
            assertSignal(c, "UPDATE AUDIT_EVENT SET result=result WHERE document_id=?", flow.documentId());
            assertSignal(c, "DELETE FROM AUDIT_EVENT WHERE document_id=?", flow.documentId());
            assertEquals(1, count(c, "CONFIRMED_SNAPSHOT", "id", flow.snapshotId()));
            assertEquals(1, count(c, "AUDIT_EVENT", "document_id", flow.documentId()));
        }
    }

    @Test
    void actualUniqueAndCompositeForeignKeysRejectDuplicateVersionsAndCrossDocumentPointers() throws Exception {
        Flow first = openedFlow(); Flow other = openedFlow();
        try (Connection c = open()) {
            SQLException duplicate = assertThrows(SQLException.class, () -> insertVersion(c, first.documentId(), 1, null));
            assertEquals(1062, duplicate.getErrorCode());
            SQLException crossParent = assertThrows(SQLException.class, () -> insertVersion(c, first.documentId(), 2, other.versionId()));
            assertEquals(1452, crossParent.getErrorCode());
            try (var s = c.prepareStatement("UPDATE DOCUMENT_VERSION SET current_snapshot_id=? WHERE id=?")) {
                s.setString(1, other.snapshotId().toString()); s.setString(2, first.versionId().toString());
                assertEquals(1452, assertThrows(SQLException.class, s::executeUpdate).getErrorCode());
            }
            assertEquals(1, count(c, "DOCUMENT_VERSION", "document_id", first.documentId()));
        }
        assertEquals(first.snapshotId(), drafts.readCurrentSnapshot(actorToken, first.documentId(), first.versionId()).snapshotId());
    }

    @Test
    void eachVersionAndTaskHaveOneReviewWhileANewDerivedVersionCanHaveItsOwnTask() throws Exception {
        Flow first = openedFlow(); var store = new JdbcReviewStore();
        try (Connection c = open()) {
            assertEquals(1062, assertThrows(SQLException.class, () -> store.insertTask(c, UUID.randomUUID(), first.versionId(), reviewer)).getErrorCode());
        }
        review(audit).decide(reviewerToken, first.taskId(), first.revision(), ReviewDecisionValue.APPROVED, null);
        UUID derived;
        try (Connection c = open()) {
            assertEquals(1062, assertThrows(SQLException.class, () -> store.insertDecision(c, UUID.randomUUID(),
                    first.taskId(), ReviewDecisionValue.APPROVED, null, reviewer, Clock.systemUTC().instant())).getErrorCode());
            // Only the test seeds the derived DRAFT; the production derivation endpoint is not claimed here.
            derived = insertVersion(c, first.documentId(), 2, first.versionId());
        }
        var saved = drafts.saveDraft(actorToken, first.documentId(), derived,
                DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional derived facts\"}"));
        var confirmed = drafts.confirm(actorToken, first.documentId(), derived, saved.revision());
        var opened = review(audit).submitForReview(actorToken, first.documentId(), derived,
                confirmed.revision(), confirmed.snapshotId(), reviewer);
        assertNotEquals(first.taskId(), opened.reviewTaskId());
        try (Connection c = open()) {
            assertEquals(1, count(c, "REVIEW_TASK", "version_id", derived));
            assertEquals(1, count(c, "REVIEW_DECISION", "review_task_id", first.taskId()));
            assertEquals(1, count(c, "AUDIT_EVENT", "document_id", first.documentId()));
        }
    }

    @Test
    void simultaneousSavesAndDecisionsAtOneRevisionEachHaveOnlyOneBusinessWinner() throws Exception {
        var created = drafts.createDocument(actorToken, template);
        List<Object> saves = together(
                () -> drafts.saveDraft(actorToken, created.documentId(), created.versionId(), DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional A\"}")),
                () -> drafts.saveDraft(actorToken, created.documentId(), created.versionId(), DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional B\"}")));
        assertEquals(1, saves.stream().filter(JdbcDraftService.SaveResult.class::isInstance).count());
        assertEquals(List.of(DocumentCommandException.Code.REVISION_CONFLICT), failures(saves));
        assertEquals(1, drafts.readVersion(actorToken, created.documentId(), created.versionId()).revision());
        var confirmed = drafts.confirm(actorToken, created.documentId(), created.versionId(), 1);
        grant(created.documentId(), reviewer, "VIEW"); grant(created.documentId(), reviewer, "REVIEW");
        var opened = review(audit).submitForReview(actorToken, created.documentId(), created.versionId(), confirmed.revision(), confirmed.snapshotId(), reviewer);
        var service = review(audit);
        List<Object> decisions = together(
                () -> service.decide(reviewerToken, opened.reviewTaskId(), opened.revision(), ReviewDecisionValue.APPROVED, null),
                () -> service.decide(reviewerToken, opened.reviewTaskId(), opened.revision(), ReviewDecisionValue.REJECTED, "fictional rejection"));
        assertEquals(1, decisions.stream().filter(JdbcReviewService.DecisionResult.class::isInstance).count());
        assertEquals(List.of(DocumentCommandException.Code.ILLEGAL_STATE), failures(decisions));
        try (Connection c = open()) {
            assertEquals(1, count(c, "REVIEW_DECISION", "review_task_id", opened.reviewTaskId()));
            assertEquals(1, count(c, "AUDIT_EVENT", "document_id", created.documentId()));
        }
    }

    @Test
    void oppositeParticipantInputOrdersSerializeThroughTheSharedAccountLockHelper() throws Exception {
        CountDownLatch firstLocked = new CountDownLatch(1), releaseFirst = new CountDownLatch(1), secondStarted = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                try (Connection c = open()) {
                    c.setAutoCommit(false); JdbcAccountLocks.lock(c, List.of(actor, reviewer)); firstLocked.countDown();
                    if (!releaseFirst.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Synthetic lock test timed out");
                    c.commit(); return true;
                }
            });
            try {
                assertTrue(firstLocked.await(10, TimeUnit.SECONDS));
                var second = workers.submit(() -> {
                    try (Connection c = open(); var settings = c.createStatement()) {
                        settings.execute("SET SESSION innodb_lock_wait_timeout=5");
                        c.setAutoCommit(false); secondStarted.countDown();
                        JdbcAccountLocks.lock(c, List.of(reviewer, actor)); c.commit(); return true;
                    }
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));
                try { assertThrows(TimeoutException.class, () -> second.get(250, TimeUnit.MILLISECONDS)); }
                finally { releaseFirst.countDown(); }
                assertTrue(first.get(15, TimeUnit.SECONDS)); assertTrue(second.get(15, TimeUnit.SECONDS));
            } finally { releaseFirst.countDown(); }
        }
    }

    private JdbcReviewService review(ReviewAudit sink) {
        return new JdbcReviewService(this::open, sessions, roles, sink, Clock.systemUTC());
    }

    private record Flow(UUID documentId, UUID versionId, UUID snapshotId, UUID taskId, long revision) { }

    private Flow openedFlow() throws Exception {
        var created = drafts.createDocument(actorToken, template);
        var saved = drafts.saveDraft(actorToken, created.documentId(), created.versionId(),
                DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"" + FACTS + "\"}"));
        var confirmed = drafts.confirm(actorToken, created.documentId(), created.versionId(), saved.revision());
        grant(created.documentId(), reviewer, "VIEW"); grant(created.documentId(), reviewer, "REVIEW");
        var opened = review(audit).submitForReview(actorToken, created.documentId(), created.versionId(),
                confirmed.revision(), confirmed.snapshotId(), reviewer);
        return new Flow(created.documentId(), created.versionId(), confirmed.snapshotId(), opened.reviewTaskId(), opened.revision());
    }

    private void assertTerminal(Flow flow, ReviewDecisionValue expected, long revision) {
        var task = review(audit).readTask(reviewerToken, flow.taskId());
        assertEquals(ReviewTaskStatus.DECIDED, task.taskStatus());
        assertEquals(DocumentVersionStatus.valueOf(expected.name()), task.versionStatus());
        assertEquals(revision, task.versionRevision()); assertEquals(expected, task.decision().decision());
        assertEquals(reviewer, task.decision().decidedBy());
    }

    private void assertMinimalReviewAudit(Flow flow, String decision, String opinion) throws SQLException {
        try (Connection c = open(); var s = c.prepareStatement("SELECT * FROM AUDIT_EVENT WHERE document_id=?")) {
            s.setString(1, flow.documentId().toString());
            try (var rows = s.executeQuery()) {
                assertTrue(rows.next()); assertEquals(reviewer.toString(), rows.getString("actor_id"));
                assertEquals("REVIEW_DECISION", rows.getString("action")); assertEquals("SUCCESS", rows.getString("result"));
                assertEquals(flow.versionId().toString(), rows.getString("version_id"));
                assertEquals(flow.taskId().toString(), rows.getString("target_id"));
                assertEquals(flow.taskId().toString(), rows.getString("review_task_id")); assertEquals(decision, rows.getString("decision"));
                assertNull(rows.getString("request_id")); assertNull(rows.getString("account_id")); assertNull(rows.getString("grant_action"));
                var content = new StringBuilder();
                for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) content.append(rows.getString(i)).append('\n');
                assertFalse(content.toString().contains(FACTS)); assertFalse(content.toString().contains(FIXTURE_PASSWORD));
                assertFalse(content.toString().contains(actorToken)); assertFalse(content.toString().contains(reviewerToken));
                assertFalse(content.toString().contains("pbkdf2"));
                if (opinion != null) assertFalse(content.toString().contains(opinion));
                assertFalse(rows.next());
            }
        }
    }

    private void assertPendingWithoutDecisionOrAudit(Flow flow) throws SQLException {
        var task = review(audit).readTask(reviewerToken, flow.taskId());
        assertEquals(ReviewTaskStatus.OPEN, task.taskStatus()); assertEquals(DocumentVersionStatus.PENDING_REVIEW, task.versionStatus());
        assertEquals(flow.revision(), task.versionRevision()); assertNull(task.decision());
        try (Connection c = open()) {
            assertEquals(0, count(c, "REVIEW_DECISION", "review_task_id", flow.taskId()));
            assertEquals(0, count(c, "AUDIT_EVENT", "document_id", flow.documentId()));
        }
    }

    private void authorizeGrantFixture(Connection c, UUID document) throws SQLException {
        JdbcAccountLocks.lockSessionParticipants(c, actorToken, reviewer);
        sessions.authenticate(c, actorToken);
        assertEquals(Decision.ALLOW, authorization.authorize(c, actorToken, document, Operation.MANAGE_GRANTS, null));
    }

    private void grant(UUID document, UUID account, String action) throws SQLException {
        try (Connection c = open(); var s = c.prepareStatement("INSERT INTO DOCUMENT_GRANT(document_id,user_id,action,active,granted_by) VALUES (?,?,?,TRUE,?)")) {
            s.setString(1, document.toString()); s.setString(2, account.toString()); s.setString(3, action);
            s.setString(4, actor.toString()); s.executeUpdate();
        }
    }

    private void setExport(Connection c, UUID document, boolean active) throws SQLException {
        try (var s = c.prepareStatement("UPDATE DOCUMENT_GRANT SET active=? WHERE document_id=? AND user_id=? AND action='EXPORT'")) {
            s.setBoolean(1, active); s.setString(2, document.toString()); s.setString(3, reviewer.toString()); assertEquals(1, s.executeUpdate());
        }
    }

    private boolean exportActive(Connection c, UUID document) throws SQLException {
        try (var s = c.prepareStatement("SELECT active FROM DOCUMENT_GRANT WHERE document_id=? AND user_id=? AND action='EXPORT'")) {
            s.setString(1, document.toString()); s.setString(2, reviewer.toString());
            try (var rows = s.executeQuery()) { assertTrue(rows.next()); return rows.getBoolean(1); }
        }
    }

    private static int count(Connection c, String table, String column, UUID id) throws SQLException {
        try (var s = c.prepareStatement("SELECT COUNT(*) FROM " + table + " WHERE " + column + "=?")) {
            s.setString(1, id.toString()); try (var rows = s.executeQuery()) { assertTrue(rows.next()); return rows.getInt(1); }
        }
    }

    private UUID insertVersion(Connection c, UUID document, int number, UUID parent) throws SQLException {
        UUID id = UUID.randomUUID();
        try (var s = c.prepareStatement("INSERT INTO DOCUMENT_VERSION(id,document_id,version_no,parent_version_id,template_version_id,status,revision) VALUES (?,?,?,?,?,'DRAFT',0)")) {
            s.setString(1, id.toString()); s.setString(2, document.toString()); s.setInt(3, number);
            s.setString(4, parent == null ? null : parent.toString()); s.setString(5, template.toString()); s.executeUpdate(); return id;
        }
    }

    private static void assertSignal(Connection c, String sql, UUID id) throws SQLException {
        try (var s = c.prepareStatement(sql)) {
            s.setString(1, id.toString()); assertEquals("45000", assertThrows(SQLException.class, s::executeUpdate).getSQLState());
        }
    }

    private static List<Object> together(Callable<Object> one, Callable<Object> two) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> commandResult(one, start));
            var second = workers.submit(() -> commandResult(two, start));
            start.countDown(); return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
        }
    }

    private static Object commandResult(Callable<Object> operation, CountDownLatch start) throws Exception {
        start.await();
        try { return operation.call(); } catch (DocumentCommandException failure) { return failure; }
    }

    private static List<DocumentCommandException.Code> failures(List<Object> results) {
        List<DocumentCommandException.Code> codes = new ArrayList<>();
        for (Object result : results) if (result instanceof DocumentCommandException failure) codes.add(failure.code());
        return codes;
    }

    private static void account(Connection c, UUID id, String login) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO USER_ACCOUNT(id,login_name,password_hash,status) VALUES (?,?,?,'ENABLED')")) {
            s.setString(1, id.toString()); s.setString(2, login); s.setString(3, HASH); s.executeUpdate();
        }
    }

    private static void role(Connection c, UUID user, String code) throws SQLException {
        UUID id = UUID.randomUUID();
        try (var s = c.prepareStatement("INSERT INTO ROLE(id,code) VALUES (?,?)")) {
            s.setString(1, id.toString()); s.setString(2, code); s.executeUpdate();
        }
        try (var s = c.prepareStatement("INSERT INTO USER_ROLE(user_id,role_id) VALUES (?,?)")) {
            s.setString(1, user.toString()); s.setString(2, id.toString()); s.executeUpdate();
        }
    }

    private static Calendar utc() { return Calendar.getInstance(TimeZone.getTimeZone("UTC")); }

    private static final class ControlledTemplate implements TemplateBinding {
        private final UUID id;
        ControlledTemplate(UUID id) { this.id = id; }
        @Override public boolean isPublishedAndApplicable(UUID templateVersionId) { return id.equals(templateVersionId); }
        @Override public List<String> validateContent(UUID templateVersionId, DraftContent content) {
            return id.equals(templateVersionId) && content.factText() != null && !content.factText().isBlank()
                    ? List.of() : List.of("SYNTHETIC_TEMPLATE_INPUT_REQUIRED");
        }
    }
}

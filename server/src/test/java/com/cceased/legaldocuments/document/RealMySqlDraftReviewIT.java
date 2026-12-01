package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.auth.PasswordHash;
import com.cceased.legaldocuments.document.DraftPatchMerger.DraftContent;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T07-D01 real-MySQL verification cases. Explicit execution only:
 * {@code -Dtest=RealMySqlDraftReviewIT}. Never provisions or cleans a schema, and is excluded
 * from ordinary Surefire discovery. Requires an approved isolated schema containing the V1
 * auth migration plus the DOCUMENT_VERSION / CONFIRMED_SNAPSHOT / REVIEW_TASK / REVIEW_DECISION
 * tables described in {@link JdbcDocumentStore} and {@link com.cceased.legaldocuments.review.JdbcReviewStore}.
 *
 * <p>Until 马 provides the schema and environment variables, this class is not a passing
 * database check and must not be reported as one.</p>
 */
class RealMySqlDraftReviewIT {
    private static final String SYNTHETIC_PASSWORD = "synthetic-real-mysql-document";

    private String url;
    private String account;
    private String password;
    private UUID creator;
    private UUID reviewer;
    private String creatorLogin;
    private String reviewerLogin;
    private String inputRole;
    private String reviewerRole;
    private JdbcSessionService sessions;
    private JdbcDocumentAuthorization.RoleMapping roles;

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url, account, password);
    }

    @BeforeEach
    void approvedIsolatedSchema() throws Exception {
        url = System.getenv("LEGAL_MYSQL_TEST_URL");
        account = System.getenv("LEGAL_MYSQL_TEST_USER");
        password = System.getenv("LEGAL_MYSQL_TEST_PASSWORD");
        if (url == null || account == null || password == null
                || !url.startsWith("jdbc:mysql://127.0.0.1:13306/legal_document_verify_")) {
            throw new IllegalStateException("Approved isolated document schema required");
        }
        assertTrue(url.contains("sslmode=VERIFY_IDENTITY"));
        try (Connection connection = open()) {
            assertTrue(connection.getCatalog().startsWith("legal_document_verify_"), "Unexpected schema");
        }
        String hash = PasswordHash.create(SYNTHETIC_PASSWORD.toCharArray());
        creator = UUID.randomUUID();
        reviewer = UUID.randomUUID();
        creatorLogin = "fixture-creator-" + creator;
        reviewerLogin = "fixture-reviewer-" + reviewer;
        inputRole = "FIXTURE_INPUT_" + creator;
        reviewerRole = "FIXTURE_REVIEW_" + reviewer;
        try (Connection connection = open()) {
            createAccount(connection, creator, creatorLogin, hash);
            createAccount(connection, reviewer, reviewerLogin, hash);
            createRole(connection, inputRole, creator);
            createRole(connection, reviewerRole, reviewer);
        }
        roles = new JdbcDocumentAuthorization.RoleMapping(Set.of(inputRole), Set.of(reviewerRole));
        sessions = new JdbcSessionService(this::open, Clock.systemUTC());
    }

    @Test
    void realDraftSaveConfirmAndReviewDecisionUseTransactions() throws Exception {
        var drafts = new JdbcDraftService(this::open, sessions, roles, new AlwaysValidTemplate(), Clock.systemUTC());
        String creatorToken = sessions.login(creatorLogin, SYNTHETIC_PASSWORD.toCharArray()).accessToken();
        String reviewerToken = sessions.login(reviewerLogin, SYNTHETIC_PASSWORD.toCharArray()).accessToken();

        var created = drafts.createDocument(creatorToken, UUID.randomUUID());
        drafts.saveDraft(creatorToken, created.documentId(), created.versionId(),
                DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional real mysql facts\"}"));
        var confirmed = drafts.confirm(creatorToken, created.documentId(), created.versionId(), 1);
        assertEquals(DocumentVersionStatus.CONFIRMED, confirmed.status());
        assertEquals("fictional real mysql facts", drafts.readSnapshot(creatorToken, created.documentId(),
                created.versionId(), confirmed.snapshotId()).factText());

        grant(created.documentId(), reviewer, "VIEW");
        grant(created.documentId(), reviewer, "REVIEW");
        var review = new JdbcReviewService(this::open, sessions, roles, (connection, event) -> { },
                Clock.systemUTC());
        var opened = review.submitForReview(creatorToken, created.documentId(), created.versionId(),
                confirmed.revision(), confirmed.snapshotId(), reviewer);
        var decision = review.decide(reviewerToken, opened.reviewTaskId(), opened.revision(),
                ReviewDecisionValue.APPROVED, "fictional real mysql approval");
        assertEquals(DocumentVersionStatus.APPROVED, decision.status());
        try (Connection connection = open();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM REVIEW_DECISION WHERE review_task_id=?")) {
            statement.setString(1, opened.reviewTaskId().toString());
            try (ResultSet result = statement.executeQuery()) {
                assertTrue(result.next());
                assertEquals(1, result.getInt(1));
            }
        }
    }

    @Test
    void realConcurrentSavesAllowOnlyOneWinnerAtTheSameRevision() throws Exception {
        var drafts = new JdbcDraftService(this::open, sessions, roles, new AlwaysValidTemplate(), Clock.systemUTC());
        String token = sessions.login(creatorLogin, SYNTHETIC_PASSWORD.toCharArray()).accessToken();
        var created = drafts.createDocument(token, UUID.randomUUID());

        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            var first = pool.submit(() -> save(drafts, token, created, "fictional A", start));
            var second = pool.submit(() -> save(drafts, token, created, "fictional B", start));
            start.countDown();
            Object one = first.get(30, java.util.concurrent.TimeUnit.SECONDS);
            Object two = second.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(1, (one instanceof JdbcDraftService.SaveResult ? 1 : 0)
                    + (two instanceof JdbcDraftService.SaveResult ? 1 : 0));
            var view = drafts.readVersion(token, created.documentId(), created.versionId());
            assertEquals(1, view.revision());
        } finally {
            pool.shutdownNow();
        }
    }

    private Object save(JdbcDraftService drafts, String token, JdbcDraftService.CreatedDocument created,
                        String facts, java.util.concurrent.CountDownLatch start) throws Exception {
        start.await();
        try {
            return drafts.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"" + facts + "\"}"));
        } catch (DocumentCommandException failure) {
            return failure;
        }
    }

    private void createAccount(Connection connection, UUID id, String loginName, String hash) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO USER_ACCOUNT(id,login_name,password_hash,status) VALUES (?,?,?,'ENABLED')")) {
            statement.setString(1, id.toString());
            statement.setString(2, loginName);
            statement.setString(3, hash);
            statement.executeUpdate();
        }
    }

    private void createRole(Connection connection, String code, UUID userId) throws SQLException {
        UUID roleId = UUID.randomUUID();
        try (PreparedStatement role = connection.prepareStatement("INSERT INTO ROLE(id,code) VALUES (?,?)");
             PreparedStatement link = connection.prepareStatement(
                     "INSERT INTO USER_ROLE(user_id,role_id) VALUES (?,?)")) {
            role.setString(1, roleId.toString());
            role.setString(2, code);
            role.executeUpdate();
            link.setString(1, userId.toString());
            link.setString(2, roleId.toString());
            link.executeUpdate();
        }
    }

    private void grant(UUID documentId, UUID userId, String action) throws SQLException {
        try (Connection connection = open(); PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO DOCUMENT_GRANT(document_id,user_id,action,active,granted_by) VALUES (?,?,?,TRUE,?)")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, userId.toString());
            statement.setString(3, action);
            statement.setString(4, creator.toString());
            statement.executeUpdate();
        }
    }

    private static final class AlwaysValidTemplate implements TemplateBinding {
        @Override
        public boolean isPublishedAndApplicable(UUID templateVersionId) {
            return true;
        }

        @Override
        public List<String> validateContent(UUID templateVersionId, DraftContent content) {
            return List.of();
        }
    }
}

package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.auth.PasswordHash;
import com.cceased.legaldocuments.document.DraftPatchMerger.DraftContent;
import com.cceased.legaldocuments.review.ReviewAudit;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.review.ReviewTaskStatus;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.h2.tools.RunScript;

/**
 * Synthetic, process-local H2 database for T12-D01/T06-D01 tests. Never connects to MySQL
 * and never contains real people or documents. Each instance uses a random in-memory URL.
 *
 * <p>The business tables here are a test-only proposal of the schema handed to 马 for T07-D01;
 * they are not an approved migration and are not written to {@code db/migration}.</p>
 */
public final class SyntheticDatabase implements AutoCloseable {
    public static final String PASSWORD = "synthetic-fixture-password";
    private static final String HASH = PasswordHash.create(PASSWORD.toCharArray());
    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");

    public static final String INPUT_ROLE = "SYNTHETIC_INPUT";
    public static final String REVIEWER_ROLE = "SYNTHETIC_REVIEWER";

    public final UUID user;
    public final JdbcSessionService sessions;
    public final JdbcDocumentAuthorization.RoleMapping roles =
            new JdbcDocumentAuthorization.RoleMapping(Set.of(INPUT_ROLE), Set.of(REVIEWER_ROLE));
    public final Set<UUID> publishedTemplates = new HashSet<>();
    public final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    public boolean contentValid = true;

    private final String url = "jdbc:h2:mem:" + UUID.randomUUID()
            + ";MODE=MySQL;NON_KEYWORDS=ROLE;LOCK_TIMEOUT=10000;DB_CLOSE_DELAY=-1";
    private final Connection keepAlive;

    public SyntheticDatabase() throws Exception {
        keepAlive = open();
        try (var input = new InputStreamReader(
                getClass().getResourceAsStream("/auth-schema.sql"), StandardCharsets.UTF_8)) {
            RunScript.execute(keepAlive, input);
        }
        execute("ALTER TABLE DOCUMENT ADD COLUMN created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL");
        for (String ddl : BUSINESS_SCHEMA) {
            execute(ddl);
        }
        try (var migration = new InputStreamReader(
                getClass().getResourceAsStream("/db/migration/V7__d01_title_and_court_draft_source.sql"), StandardCharsets.UTF_8)) {
            RunScript.execute(keepAlive, migration);
        }
        try (var migration = new InputStreamReader(
                getClass().getResourceAsStream("/db/migration/V10__d01_compact_draft_copy.sql"), StandardCharsets.UTF_8)) {
            RunScript.execute(keepAlive, migration);
        }
        user = newUser("synthetic-user");
        assignRole(user, INPUT_ROLE);
        sessions = new JdbcSessionService(this::open, clock);
    }

    public JdbcDraftService draftService() {
        return draftService(null);
    }

    JdbcDraftService draftService(JdbcDraftService.DefaultReviewer defaultReviewer) {
        return new JdbcDraftService(this::open, sessions, roles, new ControlledTemplateBinding(this), clock,
                null, defaultReviewer);
    }

    public com.cceased.legaldocuments.review.JdbcReviewService reviewService(ReviewAudit audit) {
        return new com.cceased.legaldocuments.review.JdbcReviewService(this::open, sessions, roles, audit, clock);
    }

    public Connection open() throws SQLException {
        return DriverManager.getConnection(url);
    }

    public String login() {
        return sessions.login("synthetic-user", PASSWORD.toCharArray()).accessToken();
    }

    public String loginAs(String loginName) {
        return sessions.login(loginName, PASSWORD.toCharArray()).accessToken();
    }

    public UUID newUser(String loginName) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement statement = keepAlive.prepareStatement(
                "INSERT INTO USER_ACCOUNT VALUES (?,?,?,?)")) {
            statement.setString(1, id.toString());
            statement.setString(2, loginName);
            statement.setString(3, HASH);
            statement.setString(4, "ENABLED");
            statement.executeUpdate();
        }
        return id;
    }

    public void assignRole(UUID userId, String code) throws SQLException {
        UUID roleId;
        try (PreparedStatement find = keepAlive.prepareStatement("SELECT id FROM ROLE WHERE code=?")) {
            find.setString(1, code);
            try (var result = find.executeQuery()) {
                if (result.next()) {
                    roleId = UUID.fromString(result.getString(1));
                } else {
                    roleId = UUID.randomUUID();
                    try (PreparedStatement insert = keepAlive.prepareStatement("INSERT INTO ROLE VALUES (?,?)")) {
                        insert.setString(1, roleId.toString());
                        insert.setString(2, code);
                        insert.executeUpdate();
                    }
                }
            }
        }
        try (PreparedStatement link = keepAlive.prepareStatement("INSERT INTO USER_ROLE VALUES (?,?)")) {
            link.setString(1, userId.toString());
            link.setString(2, roleId.toString());
            link.executeUpdate();
        }
    }

    public void grant(UUID documentId, UUID userId, String action) throws SQLException {
        try (PreparedStatement statement = keepAlive.prepareStatement(
                "INSERT INTO DOCUMENT_GRANT VALUES (?,?,?,TRUE,?)")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, userId.toString());
            statement.setString(3, action);
            statement.setString(4, userId.toString());
            statement.executeUpdate();
        }
    }

    public UUID newDocument() throws SQLException {
        UUID documentId = UUID.randomUUID();
        try (PreparedStatement statement = keepAlive.prepareStatement("INSERT INTO DOCUMENT(id,created_by) VALUES (?,?)")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, user.toString());
            statement.executeUpdate();
        }
        return documentId;
    }

    public record VersionSpec(UUID documentId, int versionNo, DocumentVersionStatus status, long revision,
                              UUID templateVersionId, UUID parentVersionId, UUID currentSnapshotId,
                              UUID activeGenerationTaskId, String factText, String elementsJson,
                              String manualBody) {
    }

    public static VersionSpec version(UUID documentId, int versionNo, DocumentVersionStatus status, long revision) {
        return new VersionSpec(documentId, versionNo, status, revision, UUID.randomUUID(), null, null, null,
                null, null, null);
    }

    public UUID insertVersion(VersionSpec spec) throws SQLException {
        UUID versionId = UUID.randomUUID();
        try (PreparedStatement statement = keepAlive.prepareStatement(
                "INSERT INTO DOCUMENT_VERSION (id,document_id,version_no,parent_version_id,template_version_id,"
                        + "status,revision,fact_text,elements_json,manual_body,current_snapshot_id,"
                        + "active_generation_task_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)")) {
            statement.setString(1, versionId.toString());
            statement.setString(2, spec.documentId().toString());
            statement.setInt(3, spec.versionNo());
            statement.setString(4, spec.parentVersionId() == null ? null : spec.parentVersionId().toString());
            statement.setString(5, spec.templateVersionId().toString());
            statement.setString(6, spec.status().name());
            statement.setLong(7, spec.revision());
            statement.setString(8, spec.factText());
            statement.setString(9, spec.elementsJson());
            statement.setString(10, spec.manualBody());
            statement.setString(11, spec.currentSnapshotId() == null ? null : spec.currentSnapshotId().toString());
            statement.setString(12,
                    spec.activeGenerationTaskId() == null ? null : spec.activeGenerationTaskId().toString());
            statement.executeUpdate();
        }
        return versionId;
    }

    public UUID insertTask(UUID versionId, UUID reviewerId, ReviewTaskStatus status) throws SQLException {
        UUID taskId = UUID.randomUUID();
        try (PreparedStatement statement = keepAlive.prepareStatement(
                "INSERT INTO REVIEW_TASK (id,version_id,reviewer_id,status) VALUES (?,?,?,?)")) {
            statement.setString(1, taskId.toString());
            statement.setString(2, versionId.toString());
            statement.setString(3, reviewerId.toString());
            statement.setString(4, status.name());
            statement.executeUpdate();
        }
        return taskId;
    }

    public UUID insertDecision(UUID versionId, ReviewDecisionValue decision, String opinion, UUID decidedBy)
            throws SQLException {
        UUID taskId;
        try (PreparedStatement task = keepAlive.prepareStatement(
                "INSERT INTO REVIEW_TASK (id,version_id,reviewer_id,status) VALUES (?,?,?,?)")) {
            taskId = UUID.randomUUID();
            task.setString(1, taskId.toString());
            task.setString(2, versionId.toString());
            task.setString(3, decidedBy.toString());
            task.setString(4, ReviewTaskStatus.DECIDED.name());
            task.executeUpdate();
        }
        UUID decisionId = UUID.randomUUID();
        try (PreparedStatement row = keepAlive.prepareStatement(
                "INSERT INTO REVIEW_DECISION (id,review_task_id,decision,opinion,decided_by,decided_at) "
                        + "VALUES (?,?,?,?,?,?)")) {
            row.setString(1, decisionId.toString());
            row.setString(2, taskId.toString());
            row.setString(3, decision.name());
            row.setString(4, opinion);
            row.setString(5, decidedBy.toString());
            row.setTimestamp(6, java.sql.Timestamp.from(NOW));
            row.executeUpdate();
        }
        return taskId;
    }

    public UUID insertSnapshot(UUID versionId, UUID templateVersionId, long sourceRevision, String factText,
                               String elementsJson, String manualBody, UUID confirmer) throws SQLException {
        UUID snapshotId = UUID.randomUUID();
        try (PreparedStatement statement = keepAlive.prepareStatement(
                "INSERT INTO CONFIRMED_SNAPSHOT (id,version_id,source_revision,fact_text,elements_json,"
                        + "manual_body,template_version_id,content_digest,confirmer_id,confirmed_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?)")) {
            statement.setString(1, snapshotId.toString());
            statement.setString(2, versionId.toString());
            statement.setLong(3, sourceRevision);
            statement.setString(4, factText);
            statement.setString(5, elementsJson);
            statement.setString(6, manualBody);
            statement.setString(7, templateVersionId.toString());
            statement.setString(8, "0".repeat(64));
            statement.setString(9, confirmer.toString());
            statement.setTimestamp(10, java.sql.Timestamp.from(NOW));
            statement.executeUpdate();
        }
        return snapshotId;
    }

    public UUID publishD01Template(UUID publisher) throws SQLException {
        return insertTemplateVersion("PUBLISHED", "D01", publisher);
    }

    /** Adds the T14/T16 tables to this isolated fixture; existing tests keep their own schema. */
    public void createPublicationSchema() throws SQLException {
        for (String ddl : PUBLICATION_SCHEMA) {
            execute(ddl);
        }
    }

    void createModelSchema() throws SQLException {
        execute("""
                CREATE TABLE AI_TASK (
                    id VARCHAR(36) PRIMARY KEY, version_id VARCHAR(36) NOT NULL, requester_id VARCHAR(36) NOT NULL,
                    session_id VARCHAR(36) NOT NULL, reviewer_id VARCHAR(36), snapshot_id VARCHAR(36),
                    previous_task_id VARCHAR(36), kind VARCHAR(8) NOT NULL, status VARCHAR(10) NOT NULL,
                    idempotency_key VARCHAR(128) NOT NULL, request_digest VARCHAR(64) NOT NULL,
                    source_revision BIGINT NOT NULL, input_text CLOB, model_id VARCHAR(255) NOT NULL,
                    deployment_id VARCHAR(128) NOT NULL, attempt_token VARCHAR(36), failure_code VARCHAR(32),
                    result_json CLOB, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    started_at TIMESTAMP, deadline_at TIMESTAMP, finished_at TIMESTAMP,
                    UNIQUE(requester_id, kind, idempotency_key))
                """);
        execute("CREATE TABLE D01_MODEL_BUDGET (deployment_id VARCHAR(128) PRIMARY KEY,"
                + " reserved_calls INT DEFAULT 0 NOT NULL)");
    }

    /** Test-only publication row; the real owner supplies the reviewed configuration. */
    public UUID insertTemplateVersion(String status, String documentType, UUID publisher) throws SQLException {
        UUID templateVersionId = UUID.randomUUID();
        byte[] templateKey = ("synthetic-" + templateVersionId)
                .getBytes(StandardCharsets.UTF_8);
        try (PreparedStatement template = keepAlive.prepareStatement(
                "INSERT INTO TEMPLATE VALUES (?,?)")) {
            template.setBytes(1, templateKey);
            template.setString(2, documentType);
            template.executeUpdate();
        }
        try (PreparedStatement version = keepAlive.prepareStatement(
                "INSERT INTO TEMPLATE_VERSION (id,template_id,version_no,status,source,applicability,"
                        + "fields_json,sections_json,layout_json,published_by,published_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
            version.setString(1, templateVersionId.toString());
            version.setBytes(2, templateKey);
            version.setInt(3, 1);
            version.setString(4, status);
            version.setString(5, "synthetic fixture");
            version.setString(6, "D01 synthetic fixture");
            version.setString(7, FIELDS_JSON);
            version.setString(8, SECTIONS_JSON);
            version.setString(9, LAYOUT_JSON);
            version.setString(10, publisher.toString());
            version.setTimestamp(11, Timestamp.from(NOW));
            version.executeUpdate();
        }
        return templateVersionId;
    }

    /** Reads the exact stored elements for assertions without going through the export adapter. */
    public String readElementsJson(UUID documentId, UUID versionId) throws SQLException {
        try (PreparedStatement statement = keepAlive.prepareStatement(
                "SELECT elements_json FROM DOCUMENT_VERSION WHERE document_id=? AND id=?")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, versionId.toString());
            try (var result = statement.executeQuery()) {
                return result.next() ? result.getString(1) : null;
            }
        }
    }

    public void execute(String sql) throws SQLException {
        try (Statement statement = keepAlive.createStatement()) {
            statement.execute(sql);
        }
    }

    public int count(String table) throws SQLException {
        try (Statement statement = keepAlive.createStatement();
             var result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            result.next();
            return result.getInt(1);
        }
    }

    @Override
    public void close() throws SQLException {
        keepAlive.close();
    }

    private static final String FIELDS_JSON = "[{\"key\":\"plaintiff\",\"required\":true},"
            + "{\"key\":\"defendant\",\"required\":true},{\"key\":\"claims\",\"required\":true},"
            + "{\"key\":\"facts\",\"required\":true},{\"key\":\"evidence\",\"required\":false}]";
    private static final String SECTIONS_JSON =
            "[\"title\",\"parties\",\"claims\",\"facts\",\"evidence\",\"signature\"]";
    private static final String LAYOUT_JSON = "{\"title\":\"民事起诉状\",\"headings\":{"
            + "\"title\":\"民事起诉状\",\"parties\":\"当事人信息\",\"claims\":\"诉讼请求\","
            + "\"facts\":\"事实与理由\",\"evidence\":\"证据\",\"signature\":\"具状人及日期\"}}";

    private static final String[] BUSINESS_SCHEMA = {
            "CREATE TABLE DOCUMENT_VERSION ("
                    + "id VARCHAR(36) PRIMARY KEY,"
                    + "document_id VARCHAR(36) NOT NULL REFERENCES DOCUMENT(id),"
                    + "version_no INT NOT NULL,"
                    + "parent_version_id VARCHAR(36),"
                    + "template_version_id VARCHAR(36) NOT NULL,"
                    + "status VARCHAR(16) NOT NULL,"
                    + "revision BIGINT NOT NULL,"
                    + "fact_text CLOB,"
                    + "elements_json CLOB,"
                    + "manual_body CLOB,draft_sections_json CLOB,"
                    + "current_snapshot_id VARCHAR(36),"
                    + "active_generation_task_id VARCHAR(36),"
                    + "CONSTRAINT uq_document_version_no UNIQUE(document_id, version_no),"
                    + "CONSTRAINT uq_document_version_owner UNIQUE(document_id, id),"
                    + "CONSTRAINT uq_document_version_template UNIQUE(id, template_version_id))",
            "CREATE TABLE CONFIRMED_SNAPSHOT ("
                    + "id VARCHAR(36) PRIMARY KEY,"
                    + "version_id VARCHAR(36) NOT NULL REFERENCES DOCUMENT_VERSION(id),"
                    + "source_revision BIGINT NOT NULL,"
                    + "fact_text CLOB,"
                    + "elements_json CLOB,"
                    + "manual_body CLOB,"
                    + "template_version_id VARCHAR(36) NOT NULL,"
                    + "content_digest VARCHAR(64) NOT NULL,"
                    + "confirmer_id VARCHAR(36) NOT NULL,"
                    + "confirmed_at TIMESTAMP NOT NULL)",
            "CREATE TABLE REVIEW_TASK ("
                    + "id VARCHAR(36) PRIMARY KEY,"
                    + "version_id VARCHAR(36) NOT NULL UNIQUE REFERENCES DOCUMENT_VERSION(id),"
                    + "reviewer_id VARCHAR(36) NOT NULL,"
                    + "status VARCHAR(16) NOT NULL,"
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
            "CREATE TABLE REVIEW_DECISION ("
                    + "id VARCHAR(36) PRIMARY KEY,"
                    + "review_task_id VARCHAR(36) NOT NULL UNIQUE REFERENCES REVIEW_TASK(id),"
                    + "decision VARCHAR(16) NOT NULL,"
                    + "opinion CLOB,"
                    + "decided_by VARCHAR(36) NOT NULL,"
                    + "decided_at TIMESTAMP)",
            "CREATE TABLE REVIEW_BODY ("
                    + "id VARCHAR(36) PRIMARY KEY,"
                    + "document_id VARCHAR(36) NOT NULL,"
                    + "version_id VARCHAR(36) NOT NULL,"
                    + "review_task_id VARCHAR(36) NOT NULL UNIQUE,"
                    + "template_version_id VARCHAR(36) NOT NULL,"
                    + "source_revision BIGINT NOT NULL,"
                    + "sections_json CLOB NOT NULL,"
                    + "content_digest VARCHAR(64) NOT NULL,"
                    + "created_at TIMESTAMP NOT NULL)"
    };

    /** Optional T14/T16 tables for publication, review audit and export tests. */
    private static final String[] PUBLICATION_SCHEMA = {
            "CREATE TABLE TEMPLATE ("
                    + "id VARBINARY(255) PRIMARY KEY,"
                    + "document_type CHAR(3) NOT NULL)",
            "CREATE TABLE TEMPLATE_VERSION ("
                    + "id VARCHAR(36) PRIMARY KEY,"
                    + "template_id VARBINARY(255) NOT NULL,"
                    + "version_no INT NOT NULL,"
                    + "status VARCHAR(16) NOT NULL,"
                    + "source CLOB NOT NULL,"
                    + "applicability CLOB NOT NULL,"
                    + "fields_json CLOB NOT NULL,"
                    + "sections_json CLOB NOT NULL,"
                    + "layout_json CLOB NOT NULL,"
                    + "published_by VARCHAR(36) NOT NULL,"
                    + "published_at TIMESTAMP NOT NULL)",
            "CREATE TABLE AUDIT_EVENT ("
                    + "id VARCHAR(36) PRIMARY KEY,"
                    + "actor_id VARCHAR(36) NOT NULL,"
                    + "action VARCHAR(32) NOT NULL,"
                    + "target_type VARCHAR(32) NOT NULL,"
                    + "target_id VARCHAR(36) NOT NULL,"
                    + "result VARCHAR(16) NOT NULL,"
                    + "request_id VARCHAR(36),"
                    + "occurred_at TIMESTAMP NOT NULL,"
                    + "document_id VARCHAR(36),"
                    + "version_id VARCHAR(36),"
                    + "review_task_id VARCHAR(36),"
                    + "decision VARCHAR(16),"
                    + "account_id VARCHAR(36),"
                    + "grant_action VARCHAR(32),"
                    + "previous_active BOOLEAN,"
                    + "new_active BOOLEAN,"
                    + "template_version_id VARCHAR(36),"
                    + "export_id VARCHAR(36),"
                    + "export_status VARCHAR(24),"
                    + "docx_digest VARCHAR(64),"
                    + "failure VARCHAR(24),"
                    + "configuration_digest VARCHAR(64),"
                    + "evidence_reference VARCHAR(255))",
            "CREATE TABLE EXPORT_EVENT ("
                    + "id VARCHAR(36) PRIMARY KEY,"
                    + "version_id VARCHAR(36) NOT NULL,"
                    + "actor_id VARCHAR(36) NOT NULL,"
                    + "request_id VARCHAR(36) NOT NULL UNIQUE,"
                    + "status VARCHAR(24) NOT NULL,"
                    + "docx_digest VARCHAR(64),"
                    + "requested_at TIMESTAMP NOT NULL,"
                    + "written_at TIMESTAMP,"
                    + "failure VARCHAR(24))"
    };

    /** Controlled template double: no real template is published or legally verified here. */
    private static final class ControlledTemplateBinding implements TemplateBinding {
        private final SyntheticDatabase database;

        private ControlledTemplateBinding(SyntheticDatabase database) {
            this.database = database;
        }

        @Override
        public boolean isPublishedAndApplicable(UUID templateVersionId) {
            return database.publishedTemplates.contains(templateVersionId);
        }

        @Override
        public List<String> validateContent(UUID templateVersionId, DraftContent content) {
            return database.contentValid ? List.of() : List.of("FIXTURE_MISSING_FIELD");
        }
    }
}

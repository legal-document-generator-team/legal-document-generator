package com.cceased.legaldocuments.document;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Calendar;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.node.ArrayNode;

/**
 * Caller-owned JDBC persistence for the D01 slice (SPEC-02/03/08). Every method uses the
 * caller's transaction and never commits or rolls back. The caller must lock the account first
 * (the auth adapter does so), then the DOCUMENT row (authorization), then DOCUMENT_VERSION.
 *
 * <p>Proposed table contract for the shared migration owner (马, T07-D01):</p>
 * <pre>
 * DOCUMENT(id, created_by)                                       -- existing fixture
 * DOCUMENT_VERSION(id, document_id, version_no, parent_version_id, template_version_id,
 *                  status, revision, fact_text, elements_json, manual_body,
 *                  current_snapshot_id, active_generation_task_id,
 *                  UNIQUE(document_id, version_no), FK document_id -> DOCUMENT(id))
 * CONFIRMED_SNAPSHOT(id, version_id, source_revision, fact_text, elements_json, manual_body,
 *                    template_version_id, content_digest, confirmer_id, confirmed_at,
 *                    FK version_id -> DOCUMENT_VERSION(id))          -- append-only
 * </pre>
 * Text columns may be TEXT/LONGTEXT in MySQL; the code treats them as opaque strings.
 */
public final class JdbcDocumentStore {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    public void insertDocument(Connection connection, UUID documentId, UUID createdBy, String title,
                               Instant createdAt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO DOCUMENT (id,created_by,title,created_at) VALUES (?,?,?,?)")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, createdBy.toString());
            statement.setString(3, title);
            statement.setTimestamp(4, Timestamp.from(createdAt), Calendar.getInstance(TimeZone.getTimeZone("UTC")));
            statement.executeUpdate();
        }
    }

    public void insertFirstVersion(Connection connection, UUID versionId, UUID documentId,
                                   UUID templateVersionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO DOCUMENT_VERSION (id,document_id,version_no,parent_version_id,"
                        + "template_version_id,status,revision,fact_text,elements_json,manual_body,"
                        + "current_snapshot_id,active_generation_task_id) "
                        + "VALUES (?,?,?,NULL,?,?,?,NULL,NULL,NULL,NULL,NULL)")) {
            statement.setString(1, versionId.toString());
            statement.setString(2, documentId.toString());
            statement.setInt(3, 1);
            statement.setString(4, templateVersionId.toString());
            statement.setString(5, DocumentVersionStatus.DRAFT.name());
            statement.setLong(6, 0L);
            statement.executeUpdate();
        }
    }

    UUID latestVersion(Connection connection, UUID documentId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id FROM DOCUMENT_VERSION WHERE document_id=? ORDER BY version_no DESC LIMIT 1 FOR UPDATE")) {
            statement.setString(1, documentId.toString());
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? UUID.fromString(rows.getString(1)) : null;
            }
        }
    }

    void insertRevision(Connection connection, UUID newVersion, DocumentVersion source,
                        DocumentVersion.ConfirmedSnapshot snapshot) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO DOCUMENT_VERSION (id,document_id,version_no,parent_version_id,template_version_id,
                    status,revision,fact_text,elements_json,draft_sections_json)
                VALUES (?,?,?,?,?,'DRAFT',0,?,?,?)
                """)) {
            insert.setString(1, newVersion.toString());
            insert.setString(2, source.documentId().toString());
            insert.setInt(3, Math.addExact(source.versionNo(), 1));
            insert.setString(4, source.versionId().toString());
            insert.setString(5, source.templateVersionId().toString());
            insert.setString(6, snapshot == null ? source.factText() : snapshot.factText());
            var elements = snapshot == null ? source.elements() : snapshot.elements();
            insert.setString(7, elements == null ? null : elements.toString());
            var sections = source.draftSections();
            insert.setString(8, sections == null ? null : sections.toString());
            insert.executeUpdate();
        }
    }

    public DocumentVersion lockVersion(Connection connection, UUID documentId, UUID versionId) throws SQLException {
        return readVersion(connection, documentId, versionId, true);
    }

    public DocumentVersion readVersion(Connection connection, UUID documentId, UUID versionId) throws SQLException {
        return readVersion(connection, documentId, versionId, false);
    }

    private DocumentVersion readVersion(Connection connection, UUID documentId, UUID versionId,
                                        boolean lock) throws SQLException {
        String sql = "SELECT document_id,id,version_no,template_version_id,parent_version_id,status,revision,"
                + "current_snapshot_id,active_generation_task_id,fact_text,elements_json,manual_body,draft_sections_json "
                + "FROM DOCUMENT_VERSION WHERE document_id=? AND id=?" + (lock ? " FOR UPDATE" : "");
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, documentId.toString());
            statement.setString(2, versionId.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                return new DocumentVersion(
                        UUID.fromString(result.getString(1)),
                        UUID.fromString(result.getString(2)),
                        result.getInt(3),
                        DocumentVersionStatus.valueOf(result.getString(6)),
                        result.getLong(7),
                        UUID.fromString(result.getString(4)),
                        uuidOrNull(result.getString(5)),
                        uuidOrNull(result.getString(8)),
                        uuidOrNull(result.getString(9)),
                        result.getString(10),
                        arrayOrNull(result.getString(11)),
                        result.getString(12),
                        objectOrNull(result.getString(13)));
            }
        }
    }

    /**
     * Metadata-only projection for export targeting (T14/T16-D01 contract §4). Reads no body
     * columns, so authorization checks and the second pre-write check never touch content.
     * An absent exact {@code (documentId, versionId)} row yields empty; a duplicate or
     * non-positive version number is untrustworthy metadata and fails loudly.
     */
    public record ExportVersion(UUID documentId, UUID versionId, int versionNo,
                                UUID templateVersionId, DocumentVersionStatus status) {
        public ExportVersion {
            java.util.Objects.requireNonNull(documentId, "documentId");
            java.util.Objects.requireNonNull(versionId, "versionId");
            java.util.Objects.requireNonNull(templateVersionId, "templateVersionId");
            java.util.Objects.requireNonNull(status, "status");
            if (versionNo <= 0) {
                throw new IllegalArgumentException("versionNo must be positive");
            }
        }

        @Override
        public String toString() {
            return "ExportVersion[documentId=" + documentId + ", versionId=" + versionId
                    + ", versionNo=" + versionNo + ", status=" + status + "]";
        }
    }

    public Optional<ExportVersion> readExportVersion(Connection connection, UUID documentId, UUID versionId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT document_id,id,version_no,template_version_id,status "
                        + "FROM DOCUMENT_VERSION WHERE document_id=? AND id=?")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, versionId.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return Optional.empty();
                }
                int versionNo = result.getInt(3);
                if (versionNo <= 0) {
                    throw new SQLException("Stored DOCUMENT_VERSION has a non-positive version number");
                }
                ExportVersion version = new ExportVersion(
                        UUID.fromString(result.getString(1)),
                        UUID.fromString(result.getString(2)),
                        versionNo,
                        UUID.fromString(result.getString(4)),
                        DocumentVersionStatus.valueOf(result.getString(5)));
                if (result.next()) {
                    throw new SQLException("DOCUMENT_VERSION metadata is ambiguous for one version key");
                }
                return Optional.of(version);
            }
        }
    }

    /** Parent lookup scoped to the same document; a parent from another document is not valid. */
    public DocumentVersionStatus parentStatus(Connection connection, UUID documentId, UUID parentVersionId)
            throws SQLException {
        if (parentVersionId == null) {
            return null;
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT status FROM DOCUMENT_VERSION WHERE document_id=? AND id=?")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, parentVersionId.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? DocumentVersionStatus.valueOf(result.getString(1)) : null;
            }
        }
    }

    /** Writes merged draft content and the resulting state atomically with the caller's transaction. */
    public void updateDraft(Connection connection, UUID versionId, String factText, ArrayNode elements,
                            String manualBody, DocumentVersionStatus status, UUID currentSnapshotId,
                            long revision) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE DOCUMENT_VERSION SET fact_text=?,elements_json=?,manual_body=?,status=?,"
                        + "current_snapshot_id=?,revision=? WHERE id=?")) {
            statement.setString(1, factText);
            statement.setString(2, elements == null ? null : elements.toString());
            statement.setString(3, manualBody);
            statement.setString(4, status.name());
            statement.setString(5, currentSnapshotId == null ? null : currentSnapshotId.toString());
            statement.setLong(6, revision);
            statement.setString(7, versionId.toString());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Version update affected no row");
            }
        }
    }

    /**
     * Writes the generated result body at the generation handoff. Only the content columns are
     * changed: status, revision, confirmation pointer and the bound template UUID stay as they
     * are, so the transition and revision increment remain owned by the review handoff. The
     * caller must hold the DOCUMENT_VERSION lock and commit this write together with the
     * REVIEW_TASK and REVIEW_BODY inserts.
     */
    public void writeGeneratedContent(Connection connection, UUID versionId, String factText,
                                      ArrayNode elements, String manualBody) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE DOCUMENT_VERSION SET fact_text=?,elements_json=?,manual_body=? WHERE id=?")) {
            statement.setString(1, factText);
            statement.setString(2, elements == null ? null : elements.toString());
            statement.setString(3, manualBody);
            statement.setString(4, versionId.toString());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Version update affected no row");
            }
        }
    }

    /** Writes only the generated body. The review handoff owns the state and revision transition. */
    void writeGeneratedContent(Connection connection, DocumentVersion version, D01ReviewedContent body)
            throws SQLException {
        try (var statement = connection.prepareStatement("""
                UPDATE DOCUMENT_VERSION SET elements_json=?,manual_body=?
                WHERE document_id=? AND id=? AND status='CONFIRMED' AND revision=?
                  AND current_snapshot_id=? AND active_generation_task_id=?
                """)) {
            statement.setString(1, body.elements().toString());
            statement.setString(2, body.body());
            statement.setString(3, version.documentId().toString());
            statement.setString(4, version.versionId().toString());
            statement.setLong(5, version.revision());
            statement.setString(6, version.currentSnapshotId().toString());
            statement.setString(7, version.activeGenerationTaskId().toString());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Generated content write affected no row");
            }
        }
    }

    void saveDraftSections(Connection connection, UUID versionId, tools.jackson.databind.node.ObjectNode sections)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE DOCUMENT_VERSION SET draft_sections_json=? WHERE id=?")) {
            statement.setString(1, sections == null ? null : sections.toString());
            statement.setString(2, versionId.toString());
            statement.executeUpdate();
        }
    }

    private static tools.jackson.databind.node.ObjectNode objectOrNull(String value) throws SQLException {
        if (value == null) return null;
        try {
            if (MAPPER.readTree(value) instanceof tools.jackson.databind.node.ObjectNode object) {
                return object;
            }
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new SQLException("Invalid draft sections");
        }
        throw new SQLException("Invalid draft sections");
    }

    /** Status-only transition used by the review slice; content columns are untouched. */
    public void updateState(Connection connection, UUID versionId, DocumentVersionStatus status,
                            long revision) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE DOCUMENT_VERSION SET status=?,revision=? WHERE id=?")) {
            statement.setString(1, status.name());
            statement.setLong(2, revision);
            statement.setString(3, versionId.toString());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Version update affected no row");
            }
        }
    }

    /**
     * Clears the active generation pointer only when it still names the completing attempt.
     * Returns false when the pointer changed, so the caller can fail closed instead of
     * overwriting a newer attempt.
     */
    public boolean clearActiveGeneration(Connection connection, UUID versionId, UUID generationTaskId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE DOCUMENT_VERSION SET active_generation_task_id=NULL "
                        + "WHERE id=? AND active_generation_task_id=?")) {
            statement.setString(1, versionId.toString());
            statement.setString(2, generationTaskId.toString());
            return statement.executeUpdate() == 1;
        }
    }

    public void insertSnapshot(Connection connection, DocumentVersion.ConfirmedSnapshot snapshot) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO CONFIRMED_SNAPSHOT (id,version_id,source_revision,fact_text,elements_json,"
                        + "manual_body,template_version_id,content_digest,confirmer_id,confirmed_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?)")) {
            statement.setString(1, snapshot.snapshotId().toString());
            statement.setString(2, snapshot.versionId().toString());
            statement.setLong(3, snapshot.sourceRevision());
            statement.setString(4, snapshot.factText());
            statement.setString(5, snapshot.elements() == null ? null : snapshot.elements().toString());
            statement.setString(6, snapshot.manualBody());
            statement.setString(7, snapshot.templateVersionId().toString());
            statement.setString(8, snapshot.contentDigest());
            statement.setString(9, snapshot.confirmerId().toString());
            statement.setTimestamp(10, Timestamp.from(snapshot.confirmedAt()));
            statement.executeUpdate();
        }
    }

    /** Snapshot rows are append-only; this is the only read used by the first slice. */
    public DocumentVersion.ConfirmedSnapshot readSnapshot(Connection connection, UUID documentId, UUID versionId,
                                                          UUID snapshotId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT s.id,v.document_id,s.version_id,s.source_revision,s.fact_text,s.elements_json,"
                        + "s.manual_body,s.template_version_id,s.content_digest,s.confirmer_id,s.confirmed_at "
                        + "FROM CONFIRMED_SNAPSHOT s JOIN DOCUMENT_VERSION v ON v.id=s.version_id "
                        + "WHERE v.document_id=? AND s.version_id=? AND s.id=?")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, versionId.toString());
            statement.setString(3, snapshotId.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                Timestamp confirmedAt = result.getTimestamp(11);
                Instant instant = confirmedAt == null ? Instant.EPOCH : confirmedAt.toInstant();
                return new DocumentVersion.ConfirmedSnapshot(
                        UUID.fromString(result.getString(1)),
                        UUID.fromString(result.getString(2)),
                        UUID.fromString(result.getString(3)),
                        result.getLong(4),
                        result.getString(5),
                        arrayOrNull(result.getString(6)),
                        result.getString(7),
                        UUID.fromString(result.getString(8)),
                        result.getString(9),
                        UUID.fromString(result.getString(10)),
                        instant);
            }
        }
    }

    public DocumentVersion.ConfirmedSnapshot readCurrentSnapshot(Connection connection, UUID documentId,
                                                                 UUID versionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT current_snapshot_id FROM DOCUMENT_VERSION WHERE document_id=? AND id=?")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, versionId.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                String snapshotId = result.getString(1);
                return snapshotId == null ? null
                        : readSnapshot(connection, documentId, versionId, UUID.fromString(snapshotId));
            }
        }
    }

    private static UUID uuidOrNull(String value) {
        return value == null ? null : UUID.fromString(value);
    }

    private static ArrayNode arrayOrNull(String json) {
        if (json == null) {
            return null;
        }
        try {
            tools.jackson.databind.JsonNode node = MAPPER.readTree(json);
            if (!node.isArray()) {
                throw new IllegalStateException("Stored elements are not a JSON array");
            }
            return (ArrayNode) node;
        } catch (JacksonException ex) {
            throw new IllegalStateException("Stored elements are not a JSON array");
        }
    }
}

package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * T14 JDBC adapter for the frozen publication port. The caller owns connection and transaction.
 *
 * <p>Publication rows are append-only: the database rejects UPDATE and DELETE, and a duplicate
 * template UUID, natural key or changed template type is reported as
 * {@link PublicationConflictException}. Any other database failure propagates as {@link SQLException}
 * so the use case can roll back the business write and its audit together.
 */
public final class JdbcTemplatePublicationStore implements TemplatePublicationStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_TEMPLATE_KEY_BYTES = 255;
    private final D01PublicationRegistration registration;

    public JdbcTemplatePublicationStore() {
        this(null);
    }

    public JdbcTemplatePublicationStore(D01PublicationRegistration registration) {
        this.registration = registration;
    }

    @Override
    public void append(Connection connection, Publication publication, UUID requestId)
            throws SQLException, PublicationConflictException {
        try {
            appendOnce(connection, publication, requestId);
        } catch (SQLException failure) {
            // MySQL reports a same-version race as deadlock (1213) instead of duplicate key.
            // That race is exactly the conflict the caller must resolve by re-reading, so it is
            // reported as a conflict; lock timeouts and every other failure stay database errors.
            if (failure.getErrorCode() == 1213) {
                throw new PublicationConflictException();
            }
            throw failure;
        }
    }

    private void appendOnce(Connection connection, Publication publication, UUID requestId)
            throws SQLException, PublicationConflictException {
        requireTransaction(connection);
        Objects.requireNonNull(publication);
        Objects.requireNonNull(requestId);
        var configuration = publication.configuration();
        byte[] templateKey = templateKey(configuration.templateId());
        var evidence = registration == null ? null : registration.requireEvidence(connection, publication);

        // Insert first: two concurrent publishers of the same template must not take a gap lock
        // on a missing identity row, which would deadlock. The loser waits for the winner, sees
        // the duplicate key, then current-reads the committed fixed type.
        String storedType;
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO TEMPLATE(id,document_type) VALUES (?,?)")) {
            insert.setBytes(1, templateKey);
            insert.setString(2, configuration.documentType());
            insert.executeUpdate();
            storedType = configuration.documentType();
        } catch (SQLIntegrityConstraintViolationException concurrentInsert) {
            storedType = lockTemplate(connection, templateKey);
            if (storedType == null) {
                throw concurrentInsert;
            }
        }
        if (!configuration.documentType().equals(storedType)) {
            throw new PublicationConflictException();
        }

        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO TEMPLATE_VERSION(id,template_id,version_no,status,source,applicability,"
                        + "fields_json,sections_json,layout_json,published_by,published_at) "
                        + "VALUES (?,?,?,'PUBLISHED',?,?,?,?,?,?,?)")) {
            insert.setString(1, publication.templateVersionId().toString());
            insert.setBytes(2, templateKey);
            insert.setInt(3, configuration.versionNo());
            insert.setString(4, configuration.source());
            insert.setString(5, configuration.applicability());
            insert.setString(6, JSON.writeValueAsString(configuration.fields()));
            insert.setString(7, JSON.writeValueAsString(configuration.sections()));
            insert.setString(8, JSON.writeValueAsString(configuration.layout()));
            insert.setString(9, publication.publishedBy().toString());
            insert.setTimestamp(10, Timestamp.from(publication.publishedAt()), utc());
            insert.executeUpdate();
        } catch (SQLIntegrityConstraintViolationException duplicate) {
            // Duplicate UUID or (template_id, version_no); the database is the arbiter.
            throw new PublicationConflictException();
        }
        String digest = evidence == null
                ? JdbcTemplatePublicationService.configurationDigest(configuration) : evidence.configurationDigest();
        appendAudit(connection, publication, requestId, digest,
                evidence == null ? null : evidence.professionalReviewReference());
    }

    @Override
    public Optional<Publication> find(Connection connection, UUID templateVersionId) throws SQLException {
        requireTransaction(connection);
        Objects.requireNonNull(templateVersionId);
        try (PreparedStatement select = connection.prepareStatement(
                selectSql() + " WHERE v.id=? AND v.status='PUBLISHED'")) {
            select.setString(1, templateVersionId.toString());
            return readOne(select);
        }
    }

    @Override
    public Optional<Publication> find(Connection connection, String documentType, String templateId, int versionNo)
            throws SQLException {
        requireTransaction(connection);
        requireKey(documentType, templateId);
        try (PreparedStatement select = connection.prepareStatement(
                selectSql() + " WHERE t.document_type=? AND v.template_id=? AND v.version_no=?")) {
            select.setString(1, documentType);
            select.setBytes(2, templateKey(templateId));
            select.setInt(3, versionNo);
            return readOne(select);
        }
    }

    @Override
    public List<Publication> listHistory(Connection connection, String documentType, String templateId)
            throws SQLException {
        requireTransaction(connection);
        requireKey(documentType, templateId);
        try (PreparedStatement select = connection.prepareStatement(
                selectSql() + " WHERE t.document_type=? AND v.template_id=? ORDER BY v.version_no")) {
            select.setString(1, documentType);
            select.setBytes(2, templateKey(templateId));
            try (ResultSet rows = select.executeQuery()) {
                List<Publication> history = new ArrayList<>();
                while (rows.next()) {
                    history.add(read(rows));
                }
                return List.copyOf(history);
            }
        }
    }

    private static String lockTemplate(Connection connection, byte[] templateKey) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT document_type FROM TEMPLATE WHERE id=? FOR UPDATE")) {
            select.setBytes(1, templateKey);
            try (ResultSet rows = select.executeQuery()) {
                return rows.next() ? rows.getString(1) : null;
            }
        }
    }

    private static String selectSql() {
        return "SELECT t.id AS template_key,t.document_type,v.id AS version_id,v.version_no,v.source,"
                + "v.applicability,v.fields_json,v.sections_json,v.layout_json,v.published_by,v.published_at "
                + "FROM TEMPLATE_VERSION v JOIN TEMPLATE t ON t.id=v.template_id";
    }

    private static Optional<Publication> readOne(PreparedStatement select) throws SQLException {
        try (ResultSet rows = select.executeQuery()) {
            return rows.next() ? Optional.of(read(rows)) : Optional.empty();
        }
    }

    private static Publication read(ResultSet row) throws SQLException {
        String templateId = new String(row.getBytes("template_key"), StandardCharsets.UTF_8);
        String documentType = row.getString("document_type");
        int versionNo = row.getInt("version_no");
        String source = row.getString("source");
        String applicability = row.getString("applicability");
        List<TemplateConfiguration.Field> fields = List.of(parse(row.getString("fields_json"),
                TemplateConfiguration.Field[].class, "fields"));
        List<String> sections = List.of(parse(row.getString("sections_json"), String[].class, "sections"));
        TemplateConfiguration.Layout layout = parse(row.getString("layout_json"),
                TemplateConfiguration.Layout.class, "layout");
        return new Publication(UUID.fromString(row.getString("version_id")),
                new TemplateConfiguration(templateId, documentType, versionNo, source, applicability,
                        fields, sections, layout),
                UUID.fromString(row.getString("published_by")),
                row.getTimestamp("published_at", utc()).toInstant());
    }

    private static <T> T parse(String json, Class<T> type, String column) throws SQLException {
        try {
            T value = JSON.readValue(json, type);
            if (value == null) {
                throw new SQLException("Corrupt publication metadata: " + column);
            }
            return value;
        } catch (RuntimeException invalid) {
            throw new SQLException("Corrupt publication metadata: " + column, invalid);
        }
    }

    private static void appendAudit(Connection connection, Publication publication, UUID requestId,
                                    String digest, String evidenceReference) throws SQLException {
        try (PreparedStatement audit = connection.prepareStatement(
                "INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,result,request_id,"
                        + "occurred_at,template_version_id,configuration_digest,evidence_reference) "
                        + "VALUES (?,?,'TEMPLATE_PUBLISHED','TEMPLATE_VERSION',?,'SUCCESS',?,?,?,?,?)")) {
            audit.setString(1, UUID.randomUUID().toString());
            audit.setString(2, publication.publishedBy().toString());
            audit.setString(3, publication.templateVersionId().toString());
            audit.setString(4, requestId.toString());
            audit.setTimestamp(5, Timestamp.from(publication.publishedAt()), utc());
            audit.setString(6, publication.templateVersionId().toString());
            audit.setString(7, digest);
            audit.setString(8, evidenceReference);
            if (audit.executeUpdate() != 1) {
                throw new SQLException("Publication audit append failed");
            }
        }
    }

    private static byte[] templateKey(String templateId) {
        Objects.requireNonNull(templateId);
        byte[] key = templateId.getBytes(StandardCharsets.UTF_8);
        if (key.length == 0 || key.length > MAX_TEMPLATE_KEY_BYTES) {
            throw new IllegalArgumentException("Invalid template identifier");
        }
        return key;
    }

    private static void requireKey(String documentType, String templateId) {
        Objects.requireNonNull(documentType);
        templateKey(templateId);
    }

    private static void requireTransaction(Connection connection) throws SQLException {
        Objects.requireNonNull(connection);
        if (connection.getAutoCommit()) {
            throw new IllegalStateException("Caller-owned transaction required");
        }
    }

    private static Calendar utc() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    }
}

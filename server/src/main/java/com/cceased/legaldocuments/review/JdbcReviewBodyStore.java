package com.cceased.legaldocuments.review;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Caller-owned persistence for the body frozen at review submission. It never commits or rolls
 * back. The row is tied to the exact document version, review task and template version; the
 * export adapter reads this row instead of rebuilding sections from the version at download time.
 */
public final class JdbcReviewBodyStore {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private static final String COLUMNS =
            "id,document_id,version_id,review_task_id,template_version_id,source_revision,"
                    + "sections_json,content_digest,created_at";

    public record FrozenReviewBody(UUID id, UUID documentId, UUID versionId, UUID reviewTaskId,
                                   UUID templateVersionId, long sourceRevision,
                                   Map<String, JsonNode> values, String contentDigest, Instant createdAt) {
        public FrozenReviewBody {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(documentId, "documentId");
            Objects.requireNonNull(versionId, "versionId");
            Objects.requireNonNull(reviewTaskId, "reviewTaskId");
            Objects.requireNonNull(templateVersionId, "templateVersionId");
            Objects.requireNonNull(values, "values");
            Objects.requireNonNull(contentDigest, "contentDigest");
            Objects.requireNonNull(createdAt, "createdAt");
            if (sourceRevision < 0) {
                throw new IllegalArgumentException("sourceRevision must be non-negative");
            }
            values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        }

        public Map<String, String> sections() {
            Map<String, String> text = new LinkedHashMap<>();
            values.forEach((key, value) -> text.put(key, value.isString() ? value.stringValue() : value.toString()));
            return Collections.unmodifiableMap(text);
        }

        @Override
        public String toString() {
            return "FrozenReviewBody[documentId=" + documentId + ", versionId=" + versionId
                    + ", reviewTaskId=" + reviewTaskId + ", content=redacted]";
        }
    }

    public void insert(Connection connection, UUID id, UUID documentId, UUID versionId,
                       UUID reviewTaskId, UUID templateVersionId, long sourceRevision,
                       Map<String, String> sections, Instant createdAt) throws SQLException {
        Map<String, JsonNode> values = new LinkedHashMap<>();
        sections.forEach((key, value) -> values.put(key, JSON.getNodeFactory().stringNode(value)));
        insertValues(connection, id, documentId, versionId, reviewTaskId, templateVersionId, sourceRevision,
                values, createdAt);
    }

    void insertValues(Connection connection, UUID id, UUID documentId, UUID versionId,
                      UUID reviewTaskId, UUID templateVersionId, long sourceRevision,
                      Map<String, JsonNode> sections, Instant createdAt) throws SQLException {
        if (connection.getAutoCommit()) {
            throw new SQLException("Review body insert requires an active transaction");
        }
        String json = serialize(sections);
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO REVIEW_BODY (" + COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?)")) {
            statement.setString(1, id.toString());
            statement.setString(2, documentId.toString());
            statement.setString(3, versionId.toString());
            statement.setString(4, reviewTaskId.toString());
            statement.setString(5, templateVersionId.toString());
            statement.setLong(6, sourceRevision);
            statement.setString(7, json);
            statement.setString(8, digest(json));
            statement.setTimestamp(9, Timestamp.from(createdAt));
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Unexpected review body insert count");
            }
        }
    }

    public Optional<FrozenReviewBody> findByVersion(Connection connection, UUID documentId,
                                                    UUID versionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT " + COLUMNS + " FROM REVIEW_BODY WHERE document_id=? AND version_id=?")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, versionId.toString());
            return readOne(statement);
        }
    }

    public Optional<FrozenReviewBody> findByTask(Connection connection, UUID reviewTaskId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT " + COLUMNS + " FROM REVIEW_BODY WHERE review_task_id=?")) {
            statement.setString(1, reviewTaskId.toString());
            return readOne(statement);
        }
    }

    private static Optional<FrozenReviewBody> readOne(PreparedStatement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                return Optional.empty();
            }
            String json = result.getString(7);
            String storedDigest = result.getString(8);
            if (!digest(json).equals(storedDigest)) {
                throw new SQLException("Review body digest does not match its content");
            }
            FrozenReviewBody body = new FrozenReviewBody(
                    UUID.fromString(result.getString(1)),
                    UUID.fromString(result.getString(2)),
                    UUID.fromString(result.getString(3)),
                    UUID.fromString(result.getString(4)),
                    UUID.fromString(result.getString(5)),
                    result.getLong(6),
                    parse(json),
                    storedDigest,
                    result.getTimestamp(9).toInstant());
            if (result.next()) {
                throw new SQLException("Duplicate review body");
            }
            return Optional.of(body);
        }
    }

    private static String serialize(Map<String, JsonNode> sections) {
        ArrayNode array = JSON.createArrayNode();
        for (Map.Entry<String, JsonNode> section : sections.entrySet()) {
            ObjectNode element = JSON.createObjectNode();
            element.put("section", section.getKey());
            element.set("value", section.getValue());
            array.add(element);
        }
        return JSON.writeValueAsString(array);
    }

    private static Map<String, JsonNode> parse(String json) throws SQLException {
        final JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (RuntimeException invalid) {
            throw new SQLException("Review body is unreadable");
        }
        if (root == null || !root.isArray()) {
            throw new SQLException("Review body is not an array");
        }
        Map<String, JsonNode> sections = new LinkedHashMap<>();
        for (JsonNode element : root) {
            if (!element.isObject() || element.size() != 2) {
                throw new SQLException("Review body element is invalid");
            }
            JsonNode section = element.get("section");
            JsonNode value = element.get("value");
            if (section == null || !section.isString() || value == null || value.isNull()) {
                throw new SQLException("Review body element is invalid");
            }
            if (sections.putIfAbsent(section.stringValue(), value) != null) {
                throw new SQLException("Review body has duplicate sections");
            }
        }
        return sections;
    }

    private static String digest(String json) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Content digest unavailable");
        }
    }
}

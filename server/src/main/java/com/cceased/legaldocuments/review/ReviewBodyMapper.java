package com.cceased.legaldocuments.review;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.JsonNode;

/**
 * Builds the six-section review body from the confirmed client elements. The production
 * implementation reads the exact published template on the caller's connection; a test
 * fixture keeps the existing review tests independent of the template tables.
 */
public interface ReviewBodyMapper {
    Map<String, String> map(Connection connection, UUID templateVersionId, ArrayNode elements)
            throws SQLException;

    default Map<String, JsonNode> withDraftSections(Connection connection, UUID templateVersionId,
                                                   ArrayNode elements, tools.jackson.databind.node.ObjectNode edits)
            throws SQLException {
        throw new SQLException("Draft section mapping is unavailable");
    }

    default Map<String, JsonNode> structured(Connection connection, UUID templateVersionId, ArrayNode elements)
            throws SQLException {
        return Map.of();
    }
}

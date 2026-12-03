package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class D01Http {
    private static final int MAX_JSON_BYTES = 1_048_576;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private D01Http() {}

    public static String bearer(HttpServletRequest request) {
        var headers = request.getHeaders(HttpHeaders.AUTHORIZATION);
        if (headers == null || !headers.hasMoreElements()) throw new JdbcSessionService.Rejected();
        String header = headers.nextElement();
        if (headers.hasMoreElements() || header.length() != 50
                || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new JdbcSessionService.Rejected();
        }
        return header.substring(7);
    }

    public static JsonNode body(HttpServletRequest request, Set<String> allowed) {
        String type = request.getContentType();
        if (type == null || !type.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) throw invalid();
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_JSON_BYTES + 1);
            if (bytes.length > MAX_JSON_BYTES) throw invalid();
            JsonNode value = JSON.readTree(bytes);
            if (value == null || !value.isObject() || !allowed.containsAll(value.propertyNames())) throw invalid();
            return value;
        } catch (IOException | JacksonException failure) {
            throw invalid();
        }
    }

    public static long revision(JsonNode body) {
        JsonNode value = body.path("expectedRevision");
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) throw invalid();
        return value.longValue();
    }

    public static UUID uuid(JsonNode body, String field) {
        JsonNode value = body.path(field);
        if (!value.isString()) throw invalid();
        return uuid(value.stringValue());
    }

    static UUID uuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) return id;
        } catch (IllegalArgumentException ignored) {
            // Emit the same non-disclosing error as other invalid input.
        }
        throw invalid();
    }

    static String cursor(String value) {
        return value.isEmpty() ? "" : uuid(value).toString();
    }

    static int limit(int value) {
        if (value < 1 || value > 100) throw invalid();
        return value;
    }

    public static DocumentCommandException invalid() {
        return new DocumentCommandException(DocumentCommandException.Code.INVALID_REQUEST, "Invalid request");
    }

    public static ResponseEntity<Map<String, Object>> ok(int status, Object body) {
        String id = UUID.randomUUID().toString();
        return ResponseEntity.status(status).header("X-Request-Id", id)
                .body(Map.of("requestId", id, "data", body));
    }

    static ResponseEntity<Map<String, Object>> error(int status, String code, String message) {
        String id = UUID.randomUUID().toString();
        var response = ResponseEntity.status(status).header("X-Request-Id", id);
        if (status == 401) response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return response.body(Map.of("requestId", id,
                "error", Map.of("code", code, "message", message, "details", Map.of())));
    }
}

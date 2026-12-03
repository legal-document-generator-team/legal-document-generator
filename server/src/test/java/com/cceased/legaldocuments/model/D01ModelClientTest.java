package com.cceased.legaldocuments.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class D01ModelClientTest {
    @Test
    void geminiSchemaRequiresAStringForEveryBoundField() {
        var fields = List.of("facts", "evidence");
        var json = JsonMapper.builder().build();
        var format = json.valueToTree(D01ModelClient.geminiResponseFormat(fields));
        var schema = format.path("json_schema").path("schema");
        assertEquals("json_schema", format.path("type").asString());
        assertEquals("object", schema.path("type").asString());
        assertEquals(fields, schema.path("required").valueStream().map(field -> field.asString()).toList());
        assertEquals("string", schema.path("properties").path("facts").path("type").asString());
        assertEquals("string", schema.path("properties").path("evidence").path("type").asString());
        assertTrue(D01ModelClient.hasExactStringFields(json.readTree("""
                {"facts":"虚构事实","evidence":""}
                """), fields));
        assertFalse(D01ModelClient.hasExactStringFields(json.readTree("""
                {"facts":"虚构事实","evidence":"","extra":"应当拒绝"}
                """), fields));
    }
}

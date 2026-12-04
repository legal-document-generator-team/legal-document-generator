package com.cceased.legaldocuments.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.json.JsonMapper;

class D01ModelClientTest {
    @Test
    void officialDeepSeekEndpointsRequestBoundedJsonWithoutThinking() {
        var json = JsonMapper.builder().build();
        for (String url : List.of("https://api.deepseek.com/chat/completions",
                "https://api.deepseek.com/v1/chat/completions")) {
            var client = D01ModelClient.configured(environment(url, "LEGAL_D01_DEEPSEEK_API_KEY"));
            var fields = List.of("facts", "evidence");
            var request = json.readTree(client.requestPayload(true, fields, "虚构原文"));
            assertEquals("deepseek-flash", request.path("model").asString());
            assertEquals(1024, request.path("max_tokens").asInt());
            assertEquals("json_object", request.path("response_format").path("type").asString());
            assertEquals("disabled", request.path("thinking").path("type").asString());
            assertTrue(request.path("messages").path(0).path("content").asString()
                    .contains("{\"facts\":\"\",\"evidence\":\"\"}"));
            var supplied = json.readTree(request.path("messages").path(1).path("content").asString());
            assertEquals("虚构原文", supplied.path("input").asString());
            assertEquals(fields, supplied.path("keys").valueStream().map(field -> field.asString()).toList());
            assertEquals(4, client.callsFor("D01"));
        }
    }

    @Test
    void courtRequestSendsOnlyTheNarrativeInDeepSeekJsonMode() {
        var json = JsonMapper.builder().build();
        var client = D01ModelClient.configured(environment("https://api.deepseek.com/chat/completions",
                "LEGAL_D01_DEEPSEEK_API_KEY"));
        var keys = List.of("otherMatters");
        var note = "  Synthetic note.\n";
        var request = json.readTree(client.requestPayload(false, keys, note, true));
        var messages = request.path("messages");
        var supplied = json.readTree(messages.path(1).path("content").asString());
        assertTrue(messages.path(0).path("content").asString().contains("Copy the supplied text exactly"));
        assertEquals(keys, supplied.path("keys").valueStream().map(field -> field.asString()).toList());
        assertEquals(note, supplied.path("input").asString());
        assertEquals("json_object", request.path("response_format").path("type").asString());
        assertEquals("disabled", request.path("thinking").path("type").asString());
    }

    @Test
    void deepSeekCannotReuseTheGenericProviderCredential() {
        var environment = environment("https://api.deepseek.com/chat/completions", "LEGAL_D01_MODEL_API_KEY");
        assertThrows(IllegalStateException.class, () -> D01ModelClient.configured(environment));
    }

    private static StandardEnvironment environment(String url, String keyName) {
        var environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "legal.d01.model.enabled", "true",
                "legal.d01.model.endpoint", url,
                keyName, "fictional-test-value",
                "legal.d01.model.id", "deepseek-flash",
                "legal.d01.model.deployment-id", "test-consumer",
                "legal.d01.model.max-calls", "4",
                "legal.d01.model.max-input-characters", "12000",
                "legal.d01.model.max-output-tokens", "1024",
                "legal.d01.model.timeout-seconds", "45")));
        return environment;
    }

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

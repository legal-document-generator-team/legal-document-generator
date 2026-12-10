package com.cceased.legaldocuments.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.support.ResourcePropertySource;
import tools.jackson.databind.json.JsonMapper;

class D01ModelClientTest {
    @Test
    void courtStagesKeepTheTemplateOutOfExtractionAndAudit() {
        var json = JsonMapper.builder().build();
        var client = D01ModelClient.configured(environment("https://api.deepseek.com/chat/completions",
                "LEGAL_D01_DEEPSEEK_API_KEY"));
        for (var phase : List.of(D01ModelClient.CourtPhase.EXTRACT, D01ModelClient.CourtPhase.AUDIT)) {
            var input = json.createObjectNode();
            input.putArray("segments").addObject().put("id", "s1").put("text", "虚构案情。");
            input.putArray("targetSegmentIds").add("s1");
            var messages = json.readTree(client.courtFactPayload(phase, input)).path("messages");
            assertEquals(input, json.readTree(messages.path(1).path("content").stringValue()));
            assertFalse(messages.path(0).path("content").stringValue().contains("fields"));
        }
        var mapping = json.createObjectNode();
        mapping.putArray("fields").addObject().put("path", "facts.testOnlyNewField");
        var request = json.readTree(client.courtFactPayload(D01ModelClient.CourtPhase.MAP, mapping));
        assertEquals("facts.testOnlyNewField", json.readTree(request.path("messages").path(1).path("content")
                .stringValue()).path("fields").path(0).path("path").stringValue());
    }

    @Test
    void mapsContractTermsUsingTheSameEvidenceProtocolAsCourtFields() {
        var json = JsonMapper.builder().build();
        var client = D01ModelClient.configured(environment("https://api.deepseek.com/chat/completions",
                "LEGAL_D01_DEEPSEEK_API_KEY"));
        var input = json.createObjectNode();
        input.putArray("fields").addObject().put("path", "handover").put("label", "交接");
        var messages = json.readTree(client.courtFactPayload(D01ModelClient.CourtPhase.MAP, input)).path("messages");
        assertEquals(input, json.readTree(messages.get(1).path("content").asString()));
        assertTrue(messages.get(0).path("content").asString().contains("区分交付流程和单独约定"));
    }

    @Test
    void officialDeepSeekEndpointsRequestBoundedJsonWithoutThinking() {
        var json = JsonMapper.builder().build();
        for (String url : List.of("https://api.deepseek.com/chat/completions",
                "https://api.deepseek.com/v1/chat/completions")) {
            var client = D01ModelClient.configured(environment(url, "LEGAL_D01_DEEPSEEK_API_KEY"));
            var fields = List.of("facts", "evidence");
            var request = json.readTree(client.requestPayload(fields, "虚构原文", false));
            assertEquals("deepseek-flash", request.path("model").asString());
            assertEquals(1024, request.path("max_tokens").asInt());
            assertEquals("json_object", request.path("response_format").path("type").asString());
            assertEquals("disabled", request.path("thinking").path("type").asString());
            assertTrue(request.path("messages").path(0).path("content").asString()
                    .contains("{\"facts\":\"\",\"evidence\":\"\"}"));
            var supplied = json.readTree(request.path("messages").path(1).path("content").asString());
            assertEquals("虚构原文", supplied.path("input").asString());
            assertEquals(fields, supplied.path("keys").valueStream().map(field -> field.asString()).toList());
            assertTrue(client.isEnabledFor("D01"));
        }
    }

    @Test
    void courtRequestSendsOnlyTheNarrativeInDeepSeekJsonMode() {
        var json = JsonMapper.builder().build();
        var client = D01ModelClient.configured(environment("https://api.deepseek.com/chat/completions",
                "LEGAL_D01_DEEPSEEK_API_KEY"));
        var keys = List.of("otherMatters");
        var note = "  Synthetic note.\n";
        var request = json.readTree(client.requestPayload(keys, note, true));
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

    @Test
    void backendProfileEnablesEachSupportedTypeWithItsOwnDeploymentId() throws IOException {
        var client = D01ModelClient.configured(backendProfile(Map.of(
                "LEGAL_D01_DEEPSEEK_API_KEY", "fictional-test-value",
                "D01_MODEL_DEPLOYMENT_ID", "test-consumer")));

        assertNotNull(client);
        assertTrue(client.isEnabledFor("D01"));
        assertTrue(client.isEnabledFor("D09"));
        assertTrue(client.isEnabledFor("D10"));
        assertFalse(client.isEnabledFor("D11"));
        assertEquals("test-consumer", client.deploymentFor("D01"));
        assertEquals("test-consumer.D09", client.deploymentFor("D09"));
        assertEquals("test-consumer.D10", client.deploymentFor("D10"));
    }

    @Test
    void backendProfileSupportsManualOperationWithoutModelCredentialsAndHonorsExplicitDisable() throws IOException {
        assertNull(D01ModelClient.configured(backendProfile(Map.of())));
        assertNull(D01ModelClient.configured(backendProfile(Map.of("D01_MODEL_DEPLOYMENT_ID", "test-consumer"))));
        assertNull(D01ModelClient.configured(backendProfile(Map.of(
                "LEGAL_D01_DEEPSEEK_API_KEY", "fictional-test-value",
                "D01_MODEL_DEPLOYMENT_ID", "test-consumer",
                "D01_MODEL_ENABLED", "false"))));
    }

    @Test
    void backendProfileKeepsLegacyDisableAndHonorsExplicitTypeSwitch() throws IOException {
        var client = D01ModelClient.configured(backendProfile(Map.of(
                "LEGAL_D01_DEEPSEEK_API_KEY", "fictional-test-value",
                "D01_MODEL_DEPLOYMENT_ID", "test-consumer",
                "D09_MODEL_MAX_CALLS", "0",
                "D10_MODEL_MAX_CALLS", "0",
                "D10_MODEL_MAX_BUDGET_FEN", "0",
                "D10_MODEL_ENABLED", "true")));

        assertNotNull(client);
        assertTrue(client.isEnabledFor("D01"));
        assertFalse(client.isEnabledFor("D09"));
        assertTrue(client.isEnabledFor("D10"));
    }

    @Test
    void backendProfileIgnoresTheNumericCallAndFeeLimitsForEnabledTypes() throws IOException {
        var environment = backendProfile(Map.of(
                "LEGAL_D01_DEEPSEEK_API_KEY", "fictional-test-value",
                "D01_MODEL_DEPLOYMENT_ID", "test-consumer",
                "D09_MODEL_MAX_CALLS", "4",
                "D09_MODEL_MAX_BUDGET_FEN", "1"));

        assertTrue(D01ModelClient.configured(environment).isEnabledFor("D09"));
    }

    @Test
    void backendProfileDoesNotEnableContractTypesByDefaultForAnotherProvider() throws IOException {
        var client = D01ModelClient.configured(backendProfile(Map.of(
                "LEGAL_D01_MODEL_API_KEY", "fictional-test-value",
                "D01_MODEL_DEPLOYMENT_ID", "test-consumer",
                "D01_MODEL_ENDPOINT", "https://example.invalid/chat/completions")));

        assertNotNull(client);
        assertTrue(client.isEnabledFor("D01"));
        assertFalse(client.isEnabledFor("D09"));
        assertFalse(client.isEnabledFor("D10"));
    }

    private static StandardEnvironment backendProfile(Map<String, Object> overrides) throws IOException {
        var environment = isolatedEnvironment();
        environment.getPropertySources().addFirst(new ResourcePropertySource("classpath:application-d01-backend.properties"));
        environment.getPropertySources().addFirst(new MapPropertySource("profile-test", overrides));
        return environment;
    }

    private static StandardEnvironment environment(String url, String keyName) {
        var environment = isolatedEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "legal.d01.model.enabled", "true",
                "legal.d01.model.endpoint", url,
                keyName, "fictional-test-value",
                "legal.d01.model.id", "deepseek-flash",
                "legal.d01.model.deployment-id", "test-consumer",
                "legal.d01.model.max-input-characters", "12000",
                "legal.d01.model.max-output-tokens", "1024",
                "legal.d01.model.timeout-seconds", "45")));
        return environment;
    }

    private static StandardEnvironment isolatedEnvironment() {
        var environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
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

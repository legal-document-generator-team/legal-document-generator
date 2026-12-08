package com.cceased.legaldocuments.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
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
    void courtExtractionSendsTheBoundFieldSchemaAndAllowsFreeExcerpts() {
        var json = JsonMapper.builder().build();
        var client = D01ModelClient.configured(environment("https://api.deepseek.com/chat/completions",
                "LEGAL_D01_DEEPSEEK_API_KEY"));
        var field = new TemplateConfiguration.CourtField(
                "facts.testOnlyNewField", "新发布模板的附加字段", TemplateConfiguration.CourtFieldType.TEXT,
                false, List.of(), null, null);
        var form = new TemplateConfiguration.CourtForm("1".repeat(64), List.of("{{facts.testOnlyNewField}}"),
                List.of(field));
        var template = new TemplateConfiguration("synthetic-court", "D01", 4, "虚构来源", "虚构用途", List.of(),
                List.of("facts"), new TemplateConfiguration.Layout("测试起诉状", Map.of("facts", "案情"), form));
        var messages = json.readTree(client.courtExtractionPayload(template, "虚构案情。")).path("messages");
        var input = json.readTree(messages.path(1).path("content").asString());
        assertEquals("虚构案情。", input.path("input").asString());
        assertEquals("facts.testOnlyNewField", input.path("fields").path(0).path("path").asString());
        assertEquals("新发布模板的附加字段", input.path("fields").path(0).path("label").asString());
        assertTrue(messages.path(0).path("content").asString().contains("只给出 quote"));
    }

    @Test
    void d10ExtractionExplainsFieldBoundariesAndChecksTheFinalSentence() throws IOException {
        var json = JsonMapper.builder().build();
        var client = D01ModelClient.configured(environment("https://api.deepseek.com/chat/completions",
                "LEGAL_D01_DEEPSEEK_API_KEY"));
        try (var configuration = getClass().getResourceAsStream("/templates/D10-formal-v2.json");
             var sample = getClass().getResourceAsStream("/contract-samples/D10-natural-repro.json")) {
            var template = new TemplateConfigLoader().load(configuration);
            String input = json.readTree(sample).path("factText").stringValue();
            var fields = template.fields().stream().map(TemplateConfiguration.Field::key).toList();
            var messages = json.readTree(client.contractExtractionPayload(template, fields, input)).path("messages");
            String instructions = messages.path(0).path("content").stringValue();
            assertTrue(instructions.contains(template.layout().headings().get("handover")));
            assertTrue(instructions.contains(template.layout().headings().get("additionalTerms")));
            assertTrue(template.fields().stream().allMatch(field -> instructions.contains(field.hint())),
                    "The D10 prompt must include the template's field hints");
            assertTrue(instructions.contains("最后一句"));
            assertTrue(instructions.contains("handover 用于"));
            assertTrue(instructions.contains("additionalTerms 用于"));
            assertTrue(instructions.contains("共同核对房屋状态照片"));
            assertTrue(instructions.contains("exact contiguous quotations"));
            var supplied = json.readTree(messages.path(1).path("content").stringValue());
            assertEquals(input, supplied.path("input").stringValue());
            assertEquals(fields, supplied.path("keys").valueStream().map(field -> field.stringValue()).toList());
        }
    }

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

    @Test
    void sparseOriginalFormExtractionRestoresEmptyFieldsAndRejectsUnexpectedValues() {
        var json = JsonMapper.builder().build();
        var fields = List.of("p46f1", "inventory2c1");
        var result = D01ModelClient.expandSparseFields(json.readTree("{\"p46f1\":\"虚构出租人\"}"), fields);
        assertTrue(D01ModelClient.hasExactStringFields(result, fields));
        assertEquals("", result.path("inventory2c1").asString());
        assertThrows(D01ModelClient.Failure.class,
                () -> D01ModelClient.expandSparseFields(json.readTree("{\"unknown\":\"虚构条款\"}"), fields));
        assertThrows(D01ModelClient.Failure.class,
                () -> D01ModelClient.expandSparseFields(json.readTree("{\"inventory2c1\":10}"), fields));
    }
}

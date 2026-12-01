package com.cceased.legaldocuments.template;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class TemplateConfigLoaderTest {
    private static final String CONFIG = """
            {
              "templateId": "fictional-alpha",
              "documentType": "fictional-type-a",
              "versionNo": 1,
              "source": "fictional fixture, not a legal template",
              "applicability": "testing only",
              "fields": [
                {"key": "party", "required": true},
                {"key": "note", "required": false}
              ],
              "sections": ["opening", "details"]
            }
            """;

    @Test
    void loadsTheTypeVersionSourceAndOrderedStructureOfAFictionalConfiguration() throws IOException {
        TemplateConfiguration loaded = load(CONFIG);

        assertNotNull(loaded);
        assertEquals("fictional-alpha", loaded.templateId());
        assertEquals("fictional-type-a", loaded.documentType());
        assertEquals(1, loaded.versionNo());
        assertEquals("fictional fixture, not a legal template", loaded.source());
        assertEquals("testing only", loaded.applicability());
        assertEquals(new TemplateConfiguration.Field("party", true), loaded.fields().get(0));
        assertEquals(new TemplateConfiguration.Field("note", false), loaded.fields().get(1));
        assertEquals(List.of("opening", "details"), loaded.sections());
        assertNull(loaded.layout());
    }

    @Test
    void loadsHeadingsByKeyWhilePreservingTheSectionOrder() throws IOException {
        String layout = """
                "layout": {"title":"Fixture","headings":{"details":"Details","opening":"Opening"}},
                """;
        var configuration = load(CONFIG.replace("\"sections\":", layout + "\"sections\":"));

        assertEquals("Fixture", configuration.layout().title());
        assertEquals("Opening", configuration.layout().headings().get("opening"));
        assertEquals(List.of("opening", "details"), configuration.sections());
        assertThrows(UnsupportedOperationException.class, () -> configuration.layout().headings().clear());
    }

    @Test
    void historicalInputWithoutLayoutRetainsTheOriginalIdentifiersAndMayHaveNoSections() throws IOException {
        var configuration = load(CONFIG.replace("fictional-alpha", " old identifier ")
                .replace("[\"opening\", \"details\"]", "[]"));
        assertEquals(" old identifier ", configuration.templateId());
        assertTrue(configuration.sections().isEmpty());
        assertNull(configuration.layout());
    }

    @ParameterizedTest(name = "rejects {0}")
    @MethodSource("invalidConfigurations")
    void rejectsIncompleteMalformedOrAmbiguousConfigurations(String description, String json) {
        assertThrows(IllegalArgumentException.class, () -> load(json));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "null",
            "{\"title\":\"Fixture\",\"headings\":{\"opening\":\"Opening\"}}",
            "{\"title\":\"Fixture\",\"headings\":{\"opening\":\"Opening\",\"details\":\"Details\",\"extra\":\"Extra\"}}",
            "{\"title\":\"Fixture\",\"headings\":{\"opening\":\"Opening\",\"details\":\"Details\"},\"other\":true}",
            "{\"title\":\"Fixture\",\"headings\":{\"opening\":\"Opening\",\"details\":\" \"}}",
            "{\"title\":\"Fixture\",\"headings\":[]}",
            "{\"title\":\"Fixture\",\"headings\":{\"opening\":\"Opening\",\"details\":3}}",
            "{\"title\":\"Fixture\",\"headings\":{\"opening\":\"Opening\",\"opening\":\"Duplicate\",\"details\":\"Details\"}}",
            "{\"title\":\"\\uD800\",\"headings\":{\"opening\":\"Opening\",\"details\":\"Details\"}}",
            "{\"title\":\"\\u0000\",\"headings\":{\"opening\":\"Opening\",\"details\":\"Details\"}}"
    })
    void rejectsInvalidLayouts(String layout) {
        String config = CONFIG.replace("\"sections\":", "\"layout\":" + layout + ",\"sections\":");
        assertThrows(IllegalArgumentException.class, () -> load(config));
    }

    @Test
    void rejectsLayoutOnAnEmptySectionList() {
        String config = CONFIG.replace("\"sections\": [\"opening\", \"details\"]",
                "\"sections\": [], \"layout\": {\"title\":\"Fixture\", \"headings\":{}}");
        assertThrows(IllegalArgumentException.class, () -> load(config));
    }

    private static Stream<Arguments> invalidConfigurations() {
        return Stream.of(
                Arguments.of("an absent configuration", "null"),
                Arguments.of("a non-object configuration", "[]"),
                Arguments.of("missing source", CONFIG.replace("\"source\": \"fictional fixture, not a legal template\",", "")),
                Arguments.of("blank applicability", CONFIG.replace("\"testing only\"", "\"  \"")),
                Arguments.of("missing template id", CONFIG.replace("\"templateId\": \"fictional-alpha\",", "")),
                Arguments.of("missing document type", CONFIG.replace("\"documentType\": \"fictional-type-a\",", "")),
                Arguments.of("a string version", CONFIG.replace("\"versionNo\": 1", "\"versionNo\": \"1\"")),
                Arguments.of("a fractional version", CONFIG.replace("\"versionNo\": 1", "\"versionNo\": 1.5")),
                Arguments.of("version outside integer range", CONFIG.replace("\"versionNo\": 1", "\"versionNo\": 2147483648")),
                Arguments.of("zero version", CONFIG.replace("\"versionNo\": 1", "\"versionNo\": 0")),
                Arguments.of("missing fields", CONFIG.replace("\"fields\": [", "\"otherFields\": [")),
                Arguments.of("non-array sections", CONFIG.replace("\"sections\": [\"opening\", \"details\"]", "\"sections\": {}")),
                Arguments.of("missing field required flag", CONFIG.replace(
                        "{\"key\": \"party\", \"required\": true}", "{\"key\": \"party\"}")),
                Arguments.of("non-boolean required flag", CONFIG.replace("\"required\": true", "\"required\": \"true\"")),
                Arguments.of("duplicate field keys", CONFIG.replace("\"key\": \"note\"", "\"key\": \"party\"")),
                Arguments.of("duplicate section keys", CONFIG.replace("\"opening\", \"details\"", "\"opening\", \"opening\"")),
                Arguments.of("unsupported template rules", CONFIG.replace("\"sections\": [", "\"rules\": [\"fixture-rule\"], \"sections\": [")),
                Arguments.of("unsupported field condition", CONFIG.replace("\"key\": \"party\",",
                        "\"key\": \"party\", \"condition\": \"fixture-condition\",")),
                Arguments.of("duplicate JSON keys", CONFIG.replace("\"templateId\": \"fictional-alpha\",",
                        "\"templateId\": \"fictional-alpha\", \"templateId\": \"other\",")),
                Arguments.of("trailing content", CONFIG + "{}"),
                Arguments.of("invalid JSON", "{ malformed"));
    }

    @Test
    void cannotChangeConfigurationThroughTheInputListsOrReturnedLists() {
        var fields = new ArrayList<>(List.of(new TemplateConfiguration.Field("first", true)));
        var sections = new ArrayList<>(List.of("opening"));
        var config = new TemplateConfiguration("fake", "fake-type", 1, "fixture", "testing", fields, sections);
        fields.clear();
        sections.clear();

        assertEquals(List.of(new TemplateConfiguration.Field("first", true)), config.fields());
        assertEquals(List.of("opening"), config.sections());
        assertThrows(UnsupportedOperationException.class, () -> config.fields().clear());
        assertThrows(UnsupportedOperationException.class, () -> config.sections().clear());
    }

    @Test
    void reportsAnInputReadFailureInsteadOfReturningAPartialConfiguration() {
        InputStream input = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("fixture read failure");
            }
        };
        assertThrows(IOException.class, () -> new TemplateConfigLoader().load(input));
    }

    private static TemplateConfiguration load(String json) throws IOException {
        return new TemplateConfigLoader().load(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }
}

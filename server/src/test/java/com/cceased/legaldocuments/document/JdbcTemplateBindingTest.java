package com.cceased.legaldocuments.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cceased.legaldocuments.template.JdbcTemplatePublicationStore;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

class JdbcTemplateBindingTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void bindsOnlyTheExactPublishedD01Version() throws Exception {
        try (SyntheticDatabase database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            TemplateBinding binding = new JdbcTemplateBinding(database::open, new JdbcTemplatePublicationStore());
            UUID published = database.publishD01Template(database.user);
            assertTrue(binding.isPublishedAndApplicable(published));
            assertFalse(binding.isPublishedAndApplicable(UUID.randomUUID()));
            assertFalse(binding.isPublishedAndApplicable(
                    database.insertTemplateVersion("DRAFT", "D01", database.user)));
            assertFalse(binding.isPublishedAndApplicable(
                    database.insertTemplateVersion("PUBLISHED", "D02", database.user)));
        }
    }

    @Test
    void acceptsBothClientAndFrozenExportElementShapes() throws Exception {
        try (SyntheticDatabase database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            TemplateBinding binding = new JdbcTemplateBinding(database::open, new JdbcTemplatePublicationStore());
            UUID template = database.publishD01Template(database.user);

            assertEquals(List.of(), binding.validateContent(template, content(
                    "[{\"code\":\"party\",\"value\":\"虚构原告\",\"source\":{\"kind\":\"MANUAL\"}}]")));
            assertEquals(List.of(), binding.validateContent(template, content(
                    "[{\"section\":\"title\",\"value\":\"虚构标题\"},"
                            + "{\"section\":\"parties\",\"value\":\"虚构当事人\"}]")));
            assertEquals(List.of(), binding.validateContent(template, content(null)));
        }
    }

    @Test
    void reportsStructuralIssuesWithoutMappingFieldsToSections() throws Exception {
        try (SyntheticDatabase database = new SyntheticDatabase()) {
            database.createPublicationSchema();
            TemplateBinding binding = new JdbcTemplateBinding(database::open, new JdbcTemplatePublicationStore());
            UUID template = database.publishD01Template(database.user);

            assertTrue(binding.validateContent(template, content(
                    "[{\"code\":\"party\",\"value\":\"甲\",\"source\":{\"kind\":\"MANUAL\"}},"
                            + "{\"code\":\"party\",\"value\":\"乙\",\"source\":{\"kind\":\"MANUAL\"}}]"))
                    .contains("ELEMENT_CODE_DUPLICATE"));
            assertTrue(binding.validateContent(template, content(
                    "[{\"code\":\"party\",\"value\":\"甲\",\"source\":{\"kind\":\"GUESS\"}}]"))
                    .contains("ELEMENT_SOURCE_INVALID"));
            assertTrue(binding.validateContent(template, content(
                    "[{\"code\":\"party\",\"value\":\"甲\","
                            + "\"source\":{\"kind\":\"INPUT\",\"startUtf16\":5,\"endUtf16\":2}}]"))
                    .contains("ELEMENT_SOURCE_INVALID"));
            assertTrue(binding.validateContent(template, content(
                    "[{\"code\":\"party\",\"value\":\"甲\","
                            + "\"source\":{\"kind\":\"INPUT\",\"startUtf16\":-1}}]"))
                    .contains("ELEMENT_SOURCE_INVALID"));
            assertTrue(binding.validateContent(template, content(
                    "[{\"code\":\"party\",\"value\":7,\"source\":{\"kind\":\"MANUAL\"}}]"))
                    .contains("ELEMENT_SHAPE_INVALID"));
            assertTrue(binding.validateContent(template, content(
                    "[{\"section\":\"title\"}]")).contains("ELEMENT_SHAPE_INVALID"));
        }
    }

    private static DraftPatchMerger.DraftContent content(String elementsJson) {
        ArrayNode elements = elementsJson == null ? null : (ArrayNode) JSON.readTree(elementsJson);
        return new DraftPatchMerger.DraftContent(null, elements, null);
    }
}

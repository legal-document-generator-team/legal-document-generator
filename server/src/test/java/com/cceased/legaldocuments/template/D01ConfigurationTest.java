package com.cceased.legaldocuments.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Verifies the陶-owned D01 configuration parses with the shared T14 loader.
 * The configuration is a candidate scope from SRS, not a legally verified template.
 */
class D01ConfigurationTest {
    private static final String RESOURCE = "/templates/D01-civil-complaint-v1.json";

    @Test
    void theD01ConfigurationLoadsWithTheSharedLoader() throws Exception {
        TemplateConfiguration loaded = load();

        assertEquals("d01-civil-complaint", loaded.templateId());
        assertEquals("D01", loaded.documentType());
        assertEquals(1, loaded.versionNo());
        assertNotNull(loaded.layout(), "D01 configuration now carries the required layout");
        assertTrue(loaded.source().contains("未经专业核验"), "source must state the missing verification");
        assertTrue(loaded.applicability().contains("待专业核验"), "applicability must state the missing verification");
    }

    @Test
    void theD01ConfigurationKeepsOrderedSectionsAndUniqueFields() throws Exception {
        TemplateConfiguration loaded = load();

        assertEquals(List.of("title", "parties", "claims", "facts", "evidence", "signature"), loaded.sections());
        assertEquals(5, loaded.fields().size());
        Set<String> keys = new HashSet<>();
        for (TemplateConfiguration.Field field : loaded.fields()) {
            assertTrue(keys.add(field.key()), "duplicate field " + field.key());
        }
    }

    @Test
    void requiredFieldsFollowTheCandidateScopeOnly() throws Exception {
        TemplateConfiguration loaded = load();

        List<String> required = loaded.fields().stream()
                .filter(TemplateConfiguration.Field::required)
                .map(TemplateConfiguration.Field::key)
                .toList();
        assertEquals(List.of("plaintiff", "defendant", "claims", "facts"), required);
    }

    @Test
    void theD01LayoutCoversExactlyTheOrderedSections() throws Exception {
        TemplateConfiguration loaded = load();
        TemplateConfiguration.Layout layout = loaded.layout();

        assertNotNull(layout, "D01 configuration must carry an explicit layout");
        assertEquals("民事起诉状", layout.title());
        // headings must cover exactly the sections; section order comes from `sections`.
        assertEquals(new HashSet<>(loaded.sections()), layout.headings().keySet());
        assertEquals(loaded.sections().size(), layout.headings().size());
        for (String section : loaded.sections()) {
            assertTrue(layout.headings().containsKey(section), "missing heading for " + section);
            assertFalse(layout.headings().get(section).isBlank(), "blank heading for " + section);
        }
    }

    private TemplateConfiguration load() throws Exception {
        try (InputStream input = D01ConfigurationTest.class.getResourceAsStream(RESOURCE)) {
            assertNotNull(input, "missing " + RESOURCE);
            return new TemplateConfigLoader().load(input);
        }
    }
}

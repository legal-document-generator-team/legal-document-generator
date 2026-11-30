package com.cceased.legaldocuments.template;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class TemplateCatalogTest {
    @Test
    void selectsExactTypeTemplateAndVersionWithoutFallingBack() throws IOException {
        var alphaV1 = fixture("alpha", "type-a", 1, "first", true, "old");
        var alphaV2 = fixture("alpha", "type-a", 2, "second", false, "new");
        var betaV1 = fixture("beta", "type-b", 1, "third", true, "other");
        var supplied = new ArrayList<>(List.of(alphaV1, alphaV2, betaV1));
        var catalog = new TemplateCatalog(supplied);
        supplied.clear();

        var old = catalog.find("type-a", "alpha", 1);
        assertTrue(old.isPresent());
        assertEquals(List.of(new TemplateConfiguration.Field("first", true)), old.orElseThrow().fields());
        assertEquals(List.of("old"), old.orElseThrow().sections());
        assertEquals("fictional alpha version 1", old.orElseThrow().source());
        assertEquals(List.of(new TemplateConfiguration.Field("second", false)),
                catalog.find("type-a", "alpha", 2).orElseThrow().fields());
        assertEquals("fictional alpha version 2", catalog.find("type-a", "alpha", 2).orElseThrow().source());
        assertEquals(List.of("new"), catalog.find("type-a", "alpha", 2).orElseThrow().sections());
        assertEquals(List.of("other"), catalog.find("type-b", "beta", 1).orElseThrow().sections());
        assertTrue(catalog.find("type-b", "alpha", 1).isEmpty());
        assertTrue(catalog.find("type-a", "alpha", 3).isEmpty());
        assertTrue(catalog.find("type-a", "missing", 1).isEmpty());
    }

    @Test
    void rejectsOverwritingTheSameTemplateVersion() throws IOException {
        var original = fixture("alpha", "type-a", 1, "first", true, "old");
        var conflicting = fixture("alpha", "type-a", 1, "second", true, "new");
        assertThrows(IllegalArgumentException.class, () -> new TemplateCatalog(List.of(original, conflicting)));
    }

    @Test
    void rejectsDifferentDocumentTypesForTheSameTemplateId() throws IOException {
        var first = fixture("alpha", "type-a", 1, "first", true, "old");
        var wrongType = fixture("alpha", "type-b", 2, "second", true, "new");
        assertThrows(IllegalArgumentException.class, () -> new TemplateCatalog(List.of(first, wrongType)));
    }

    @Test
    void addsVersionsWhileRetainingTheExactHistoryAcrossTypesAndTemplates() throws IOException {
        var alphaV1 = fixture("alpha", "type-a", 1, "first", true, "old");
        var betaV1 = fixture("beta", "type-b", 1, "other", true, "beta");
        var catalog = new TemplateCatalog(List.of(alphaV1, betaV1));
        var alphaV2 = fixture("alpha", "type-a", 2, "second", false, "new");
        var gammaV1 = fixture("gamma", "type-a", 1, "third", true, "gamma");
        var additions = new ArrayList<>(List.of(alphaV2, gammaV1));

        var expanded = catalog.withNewVersions(additions);
        additions.clear();

        assertEquals(alphaV1, expanded.find("type-a", "alpha", 1).orElseThrow());
        assertEquals(alphaV2, expanded.find("type-a", "alpha", 2).orElseThrow());
        assertEquals(betaV1, expanded.find("type-b", "beta", 1).orElseThrow());
        assertEquals(gammaV1, expanded.find("type-a", "gamma", 1).orElseThrow());
        assertTrue(expanded.find("type-b", "alpha", 1).isEmpty());
        assertTrue(expanded.find("type-a", "alpha", 3).isEmpty());
        assertTrue(expanded.find("type-b", "beta", 2).isEmpty());
        assertTrue(catalog.find("type-a", "alpha", 2).isEmpty());
    }

    @ParameterizedTest(name = "rejects a change to {0} history")
    @ValueSource(strings = {"published", "referenced"})
    void preservesRetainedVersionsWhenABatchAttemptsAnOverwrite(String history) throws IOException {
        var retained = fixture("alpha", "type-a", 1, "original", true, history);
        var catalog = new TemplateCatalog(List.of(retained));
        var next = fixture("alpha", "type-a", 2, "second", true, "new");
        var overwrite = fixture("alpha", "type-a", 1, "changed", false, "replacement");

        assertThrows(IllegalArgumentException.class, () -> catalog.withNewVersions(List.of(next, overwrite)));

        assertEquals(retained, catalog.find("type-a", "alpha", 1).orElseThrow());
        assertTrue(catalog.find("type-a", "alpha", 2).isEmpty());
        assertEquals(next, catalog.withNewVersions(List.of(next)).find("type-a", "alpha", 2).orElseThrow());
    }

    @Test
    void rejectsDuplicateVersionsWithinAnAdditionBatch() throws IOException {
        var catalog = new TemplateCatalog(List.of());
        var next = fixture("alpha", "type-a", 1, "first", true, "new");

        assertThrows(IllegalArgumentException.class, () -> catalog.withNewVersions(List.of(next, next)));
        assertTrue(catalog.find("type-a", "alpha", 1).isEmpty());
    }

    @Test
    void rejectsChangingATemplateTypeAcrossSnapshots() throws IOException {
        var first = fixture("alpha", "type-a", 1, "first", true, "old");
        var catalog = new TemplateCatalog(List.of(first));
        var wrongType = fixture("alpha", "type-b", 2, "second", true, "new");

        assertThrows(IllegalArgumentException.class, () -> catalog.withNewVersions(List.of(wrongType)));
        assertEquals(first, catalog.find("type-a", "alpha", 1).orElseThrow());
        assertTrue(catalog.find("type-b", "alpha", 2).isEmpty());
    }

    private static TemplateConfiguration fixture(String id, String type, int version, String field, boolean required,
                                                 String section)
            throws IOException {
        String json = """
                {"templateId":"%s","documentType":"%s","versionNo":%d,
                 "source":"fictional %s version %d", "applicability":"testing only",
                 "fields":[{"key":"%s","required":%s}], "sections":["%s"]}
                """.formatted(id, type, version, id, version, field, required, section);
        return new TemplateConfigLoader().load(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }
}

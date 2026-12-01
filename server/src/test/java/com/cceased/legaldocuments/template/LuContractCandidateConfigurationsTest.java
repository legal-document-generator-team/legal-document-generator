package com.cceased.legaldocuments.template;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LuContractCandidateConfigurationsTest {
    @Test
    void loadsThreeIndependentFictionalContractConfigurations() throws IOException {
        var sale = load("D09-goods-sale-v1.json");
        var lease = load("D10-residential-lease-v1.json");
        var employment = load("D11-general-employment-v1.json");
        var configurations = List.of(sale, lease, employment);
        var catalog = new TemplateCatalog(configurations);

        assertEquals(List.of("D09", "D10", "D11"),
                configurations.stream().map(TemplateConfiguration::documentType).toList());
        assertEquals(List.of("seller", "buyer", "goods", "price", "delivery", "signature"), sale.sections());
        assertEquals(List.of("lessor", "lessee", "dwelling", "term", "rent", "signature"), lease.sections());
        assertEquals(List.of("employer", "employee", "term", "work", "pay", "conditions", "signature"),
                employment.sections());
        for (var config : configurations) {
            assertEquals(config, catalog.find(config.documentType(), config.templateId(), 1).orElseThrow());
            assertTrue(catalog.find("D01", config.templateId(), 1).isEmpty());
            assertTrue(catalog.find(config.documentType(), config.templateId(), 2).isEmpty());
            assertEquals(Set.copyOf(config.sections()), config.layout().headings().keySet());
            assertTrue(config.templateId().startsWith("fictional-"));
            assertTrue(config.applicability().contains("仅用于虚构样例结构测试"));
            assertTrue(config.fields().stream().noneMatch(TemplateConfiguration.Field::required));
        }
        assertTrue(catalog.find("D10", sale.templateId(), 1).isEmpty());
        assertTrue(catalog.find("D11", lease.templateId(), 1).isEmpty());
        assertTrue(catalog.find("D09", employment.templateId(), 1).isEmpty());
    }

    private static TemplateConfiguration load(String filename) throws IOException {
        try (var input = LuContractCandidateConfigurationsTest.class
                .getResourceAsStream("/lu-candidates/" + filename)) {
            assertNotNull(input, filename);
            return new TemplateConfigLoader().load(input);
        }
    }
}

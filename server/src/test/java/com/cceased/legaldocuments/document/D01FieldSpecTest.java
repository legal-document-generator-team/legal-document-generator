package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.JdbcTemplatePublicationService;
import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class D01FieldSpecTest {
    static final String V2 = "047346a6969053c4099603cf74e8bcc746f66c47e78494315e8188735e6ba162";
    static final String V3 = "cc7ced89d53dac5cdbbe42a25f48f7d4244b9926f71dd66dc0fa412f5b4afefb";

    static TemplateConfiguration template(int version) throws IOException {
        String file = "/golden/d01/templates/court-v" + version + ".json";
        try (var source = Objects.requireNonNull(D01FieldSpecTest.class.getResourceAsStream(file), file)) {
            return new TemplateConfigLoader().load(source);
        }
    }

    static D01FieldSpec spec(int version) throws IOException {
        var template = template(version);
        if (version == 3) return D01FieldSpec.load(template);
        // v2 is a separately bound comparison fixture. It has no separate interest-claim option.
        return load(template, V2, """
                {"facts.loan.provisionMethod":{"aliases":{"转账":["银行转账"]}},
                 "claims.litigationCosts":{"ask":true},
                 "mediation.willingness":{"ask":true}}
                """);
    }

    static D01FieldSpec load(TemplateConfiguration template, String digest, String fields) throws IOException {
        String document = "{\"templateDigest\":\"" + digest + "\",\"fields\":" + fields + "}";
        return D01FieldSpec.load(template, new ByteArrayInputStream(document.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_NARRATIVE_CANDIDATE", matches = ".+")
    void derivesTheExplicitNextDayOnlyWhenThePublishedV5DependenciesAreGrounded() throws Exception {
        var configPath = Path.of(System.getenv("D01_COURT_NARRATIVE_CANDIDATE"), "D01-private-loan-candidate.json");
        TemplateConfiguration config;
        try (var input = Files.newInputStream(configPath)) {
            config = new TemplateConfigLoader().load(input);
        }
        var spec = D01FieldSpec.load(config);
        assertTrue(spec.resolve("facts.overdue.since").field().rules().derive().enabled());
        assertTrue(D01Derivations.fields(config).containsKey("facts.statement"));
        assertFalse(D01Derivations.fields(config).containsKey("claims.statement"));
        var json = JsonMapper.builder().build();
        String source = "双方约定2026年6月30日前归还。截至2026年12月7日尚欠本金25,000元。";
        var witness = new CaseFactExtraction.Reference("s1", source, 0, source.length());
        var facts = java.util.Map.of("f1", new CaseFactExtraction.Fact("f1", "到期日及本金余额", List.of(witness)));
        var candidates = List.<tools.jackson.databind.JsonNode>of(
                json.createObjectNode().put("code", "facts.term.endDate").put("value", "2026年6月30日")
                        .set("factIds", json.createArrayNode().add("f1")),
                json.createObjectNode().put("code", "claims.principal.asOfDate").put("value", "2026年12月7日")
                        .set("factIds", json.createArrayNode().add("f1")),
                json.createObjectNode().put("code", "claims.principal.amount").put("value", "25,000元")
                        .set("factIds", json.createArrayNode().add("f1")));
        var suggestions = D01Derivations.derive(config, candidates, facts, source, spec, java.util.Set.of());
        var since = suggestions.stream().filter(item -> item.path("code").asString().equals("facts.overdue.since"))
                .findFirst().orElseThrow();
        assertEquals("2026-07-01", since.path("value").asString());
        for (String change : List.of("双方同意展期。", "被告称已经还清。")) {
            assertFalse(D01Derivations.derive(config, candidates, facts, source + change, spec, java.util.Set.of())
                    .stream().anyMatch(item -> item.path("code").asString().startsWith("facts.overdue.")));
        }
        assertFalse(D01Derivations.derive(config, candidates, facts, source, spec, java.util.Set.of("facts.term.endDate"))
                .stream().anyMatch(item -> item.path("code").asString().equals("facts.overdue.since")));
    }

    @Test
    void bindsTheActualVersionsAndReadsLiveTemplateMetadata() throws Exception {
        assertEquals(V2, JdbcTemplatePublicationService.configurationDigest(template(2)));
        var primary = spec(3);
        var comparison = spec(2);
        assertEquals(V3, primary.digest());
        assertEquals(148, primary.fields().size());
        assertEquals(147, comparison.fields().size());
        assertTrue(primary.resolve("claims.totalCurrency").field().definition().required());
        assertFalse(primary.resolve("claims.principal.currencyNote").field().definition().required());
        assertEquals(List.of("有约定利率", "无约定利率"),
                primary.resolve("facts.interest.hasAgreedRate").field().definition().options());
        assertNull(comparison.resolve("claims.interest.requested"));
        assertNull(comparison.resolve("claims.interest.amount").field().definition().when());
        assertEquals("claims.interest.requested", primary.resolve("claims.interest.amount").field().definition().when());
        assertEquals(1, primary.resolve("parties.defendant.1.name").row());
        assertNull(primary.resolve("parties.defendant.01.name"));
        assertNull(primary.resolve("parties.defendant.25.name"));
        assertNull(primary.resolve("parties.defendant.*.name"));
        assertNull(primary.resolve("parties.defendant.0.id"));
        assertFalse(primary.resolve("facts.overdue.since").field().rules().derive().enabled());
        assertFalse(primary.resolve("facts.guarantee.signed").field().rules().defaultValue().enabled());
    }

    @Test
    void rejectsAnUnmatchedDigestRatherThanFallingBack() throws Exception {
        var older = template(2);
        var failure = assertThrows(D01FieldSpec.Failure.class, () -> D01FieldSpec.load(older));
        assertEquals("TEMPLATE_DIGEST_MISMATCH", failure.code());
        assertEquals("规格需要重新绑定", failure.getMessage());
    }

    @Test
    void rejectsUnknownPathsCyclesUnsafeOperationsAndDefaultsOnRequiredFields() throws Exception {
        var template = template(3);
        for (String rules : List.of(
                "{\"facts.overdue.days\":{\"ask\":true}}",
                "{\"facts.term.startDate\":{\"derive\":{\"rule\":\"SELF\",\"operation\":\"sum\","
                        + "\"dependsOn\":[\"facts.term.startDate\"]}}}",
                "{\"facts.term.startDate\":{\"derive\":{\"rule\":\"SCRIPT\",\"operation\":\"eval\","
                        + "\"dependsOn\":[\"facts.term.endDate\"]}}}",
                "{\"claims.interest.requested\":{\"defaultValue\":{\"value\":\"否\",\"enabled\":true}}}",
                "{\"facts.loan.provisionMethod\":{\"aliases\":{\"外币\":[\"现钞\"]}}}",
                "{\"facts.loan.provisionMethod\":{\"aliases\":{\"转账\":[\"现金\"]}}}")) {
            var failure = assertThrows(D01FieldSpec.Failure.class, () -> load(template, V3, rules));
            assertEquals("INVALID_FIELD_SPEC", failure.code());
        }
    }
}

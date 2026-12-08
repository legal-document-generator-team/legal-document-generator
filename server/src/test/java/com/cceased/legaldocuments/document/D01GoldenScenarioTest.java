package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.model.D01ModelClient.CourtPhase;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtForm;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType.*;
import static org.junit.jupiter.api.Assertions.*;

class D01GoldenScenarioTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> TYPES = List.of("A", "B", "C", "D", "E");
    private static final TemplateConfiguration TEMPLATE = template();
    private static final Map<Noise, String> REPORT = new ConcurrentHashMap<>();
    private static JsonNode scenarios;

    private enum Noise {
        NONE, NO_SPACES, FULLWIDTH_DIGITS, FULLWIDTH_COMMAS, EXTRA_PUNCTUATION;

        String apply(String value) {
            return switch (this) {
                case NONE -> value;
                case NO_SPACES -> value.replaceAll("\\s", "");
                case FULLWIDTH_DIGITS -> value.chars().collect(StringBuilder::new,
                        (out, code) -> out.append((char) (code >= '0' && code <= '9' ? '０' + code - '0' : code)),
                        StringBuilder::append).toString();
                case FULLWIDTH_COMMAS -> value.replace(',', '，');
                case EXTRA_PUNCTUATION -> "【" + value + "】";
            };
        }
    }

    @BeforeAll
    static void loadFixtures() throws IOException {
        try (var input = D01GoldenScenarioTest.class.getResourceAsStream("/golden/d01/scenarios.json")) {
            assertNotNull(input);
            scenarios = JSON.readTree(input);
        }
    }

    @ParameterizedTest
    @EnumSource(Noise.class)
    void measuresFieldRecallWithNoisyModelResponses(Noise noise) {
        var hits = new LinkedHashMap<String, Integer>();
        var totals = new LinkedHashMap<String, Integer>();
        for (var fixture : scenarios) {
            String id = fixture.path("id").asString();
            if (id.startsWith("unsupported-")) continue;
            var actual = review(fixture, noise);
            for (var expected : fixture.path("expected")) {
                String type = expected.path("type").asString();
                assertTrue(TYPES.contains(type), id + " has an unknown field type");
                totals.merge(type, 1, Integer::sum);
                if (expected.path("value").asString().equals(actual.get(expected.path("path").asString()))) {
                    hits.merge(type, 1, Integer::sum);
                }
            }
        }
        var row = new StringBuilder("| " + noise + " |");
        for (String type : TYPES) {
            row.append(' ').append(hits.getOrDefault(type, 0)).append('/').append(totals.get(type)).append(" |");
        }
        REPORT.put(noise, row.toString());
    }

    @AfterAll
    static void printRecall() {
        System.out.println("D01 golden fixtures (model substitute; matching fields / annotated fields)");
        System.out.println("| Noise | A | B | C | D | E |");
        System.out.println("| --- | ---: | ---: | ---: | ---: | ---: |");
        for (var noise : Noise.values()) {
            if (REPORT.containsKey(noise)) System.out.println(REPORT.get(noise));
        }
    }

    @Test
    @Disabled("已知缺口：金额解析不支持大写中文金额")
    void uppercaseYuan() {
        assertExpected("unsupported-uppercase-amount");
    }

    @Test
    @Disabled("已知缺口：日期解析不支持点分日期")
    void dottedDate() {
        assertExpected("unsupported-dotted-date");
    }

    private static void assertExpected(String id) {
        var fixture = scenarios.valueStream().filter(item -> id.equals(item.path("id").asString())).findFirst().orElseThrow();
        var actual = review(fixture, Noise.NONE);
        for (var expected : fixture.path("expected")) {
            assertEquals(expected.path("value").asString(), actual.get(expected.path("path").asString()));
        }
    }

    private static Map<String, String> review(JsonNode fixture, Noise noise) {
        String source = fixture.path("source").asString();
        var phases = new ArrayList<CourtPhase>();
        var repairs = new LinkedHashSet<String>();
        var result = D01FactExtraction.run(source, 7, TEMPLATE, (phase, input, checkpoint) -> {
            phases.add(phase);
            return switch (phase) {
                case EXTRACT -> facts(fixture, input, noise, Set.of());
                case AUDIT -> {
                    assertFalse(input.has("fields"));
                    var rejected = new LinkedHashSet<String>();
                    input.path("rejected").forEach(item -> rejected.add(item.path("label").asString()));
                    repairs.addAll(rejected);
                    var output = facts(fixture, input, Noise.NONE, rejected);
                    var covered = new LinkedHashSet<String>();
                    for (var list : List.of(input.path("facts"), output.path("facts"))) {
                        for (var fact : list) fact.path("evidence").forEach(ref -> covered.add(ref.path("segmentId").asString()));
                    }
                    var coverage = output.putArray("coverage");
                    for (var segment : input.path("targetSegmentIds")) {
                        String id = segment.asString();
                        coverage.addObject().put("segmentId", id).put("status", covered.contains(id) ? "FACTS" : "NO_FACTS");
                    }
                    yield output;
                }
                case MAP -> mappings(fixture, input, noise);
            };
        });
        assertNull(result.failure(), fixture.path("id").asString());
        assertTrue(result.result().path("complete").asBoolean());
        assertEquals(List.of(CourtPhase.EXTRACT, CourtPhase.AUDIT, CourtPhase.MAP), phases);
        if (noise == Noise.EXTRA_PUNCTUATION) assertFalse(repairs.isEmpty());
        else assertTrue(repairs.isEmpty());
        var seenFacts = result.result().path("sourceFacts");
        assertEquals(fixture.path("facts").size(), seenFacts.size());
        for (var fact : seenFacts) {
            for (var ref : fact.path("evidence")) assertOriginal(source, ref.path("quote").asString(), ref);
        }
        var values = new LinkedHashMap<String, String>();
        var fields = D01Derivations.fields(TEMPLATE);
        for (String list : List.of("elements", "courtPrefillElements")) {
            for (var candidate : result.result().path(list)) {
                String path = candidate.path("code").asString();
                assertOriginal(source, candidate.path("value").asString(), candidate.path("source"));
                var value = D01CourtContent.candidateValue(fields.get(path.replaceFirst("\\.[0-9]+\\.", ".*.")), candidate);
                if (value != null) values.put(path, value.isNumber() ? value.decimalValue().toPlainString() : value.asString());
            }
        }
        for (var item : result.result().path("derivedElements")) {
            values.put(item.path("code").asString(), item.path("value").asString());
        }
        for (var item : result.result().path("gaps")) {
            values.putIfAbsent(item.path("path").asString(), item.path("reason").asString()
                    + (item.has("defaultValue") ? ":" + item.path("defaultValue").asString() : ""));
        }
        return values;
    }

    private static ObjectNode facts(JsonNode fixture, ObjectNode input, Noise noise, Set<String> repair) {
        boolean audit = input.has("facts");
        var response = JSON.createObjectNode();
        var facts = response.putArray("facts");
        for (var item : fixture.path("facts")) {
            String label = item.path("label").asString();
            if (audit && !repair.contains(label)) continue;
            String quote = item.path("quote").asString();
            String anchor = item.path("context").asString(quote);
            var segments = input.path("segments").valueStream().filter(segment ->
                    segment.path("text").asString().contains(anchor)).toList();
            assertEquals(1, segments.size(), label);
            facts.addObject().put("label", label).putArray("evidence").addObject()
                    .put("segmentId", segments.getFirst().path("id").asString()).put("quote", noise.apply(quote));
        }
        return response;
    }

    private static ObjectNode mappings(JsonNode fixture, ObjectNode input, Noise noise) {
        var ids = new LinkedHashMap<String, String>();
        input.path("facts").forEach(item -> ids.put(item.path("label").asString(), item.path("id").asString()));
        var response = JSON.createObjectNode();
        var mappings = response.putArray("mappings");
        for (var item : fixture.path("mappings")) {
            var mapping = mappings.addObject().put("path", item.path("path").asString());
            var factIds = mapping.putArray("factIds");
            for (var label : item.path("factLabels")) {
                String id = ids.get(label.asString());
                assertNotNull(id, label.asString());
                factIds.add(id);
            }
            if (item.has("value")) mapping.put("value", noise.apply(item.path("value").asString()));
            if (item.has("options")) mapping.set("options", item.path("options"));
            if (item.has("parts")) {
                var parts = mapping.putArray("parts");
                item.path("parts").forEach(part -> parts.add(noise.apply(part.asString())));
            }
        }
        return response;
    }

    private static void assertOriginal(String source, String quote, JsonNode range) {
        assertEquals(quote, source.substring(range.path("startUtf16").asInt(), range.path("endUtf16").asInt()));
    }

    private static TemplateConfiguration template() {
        var sections = Map.of("parties", "当事人", "claims", "诉讼请求", "facts", "事实",
                "mediation", "调解", "signatures", "签署");
        var fields = List.of(
                field("parties.plaintiff.*.name", TEXT), field("parties.defendant.*.name", TEXT),
                field("parties.plaintiff.*.domicile", TEXT), field("parties.defendant.*.domicile", TEXT),
                field("parties.plaintiff.*.kind", CHOICE, "natural", "organization"),
                field("parties.defendant.*.kind", CHOICE, "natural", "organization"),
                field("facts.contract.lender", TEXT), field("facts.contract.borrower", TEXT),
                field("facts.loan.agreedAmount", AMOUNT), field("facts.loan.actualAmount", AMOUNT),
                field("facts.provision.date", DATE), field("facts.term.startDate", DATE), field("facts.term.endDate", DATE),
                field("facts.term.isDue", CHOICE, "是", "否"), field("facts.overdue.exists", CHOICE, "是", "否"),
                field("facts.interest.hasAgreedRate", CHOICE, "有约定利率", "无约定利率"),
                field("facts.repayment.principalPaid", AMOUNT), field("facts.repayment.interestPaid", AMOUNT),
                field("facts.evidenceList", TEXT), field("facts.guarantee.signed", CHOICE, "是", "否"),
                field("claims.principal.asOfDate", DATE), field("claims.principal.amount", AMOUNT),
                field("claims.interest.requested", CHOICE, "是", "否"), field("claims.totalAmount", AMOUNT),
                field("claims.litigationCosts", CHOICE, "是", "否"),
                field("mediation.willingness", CHOICE, "是", "否", "暂不确定"), field("signatures.*.date", DATE));
        var form = new CourtForm("1".repeat(64), List.of("{{facts.evidenceList}}"), fields);
        return new TemplateConfiguration("d01-golden-fixture", "D01", 3, "虚构来源", "离线回归", List.of(),
                List.copyOf(sections.keySet()), new TemplateConfiguration.Layout("起诉状", sections, form));
    }

    private static CourtField field(String path, CourtFieldType type, String... options) {
        boolean required = Set.of("facts.provision.date", "signatures.*.date").contains(path);
        return new CourtField(path, path, type, required, List.of(options), null, null);
    }
}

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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType.*;
import static org.junit.jupiter.api.Assertions.*;

class D01GoldenScenarioTest {
    @Test
    void keepsTheExactCitationAndGroundsNewTypesAfterPunctuationNoise() {
        String source = "虚构甲实付3万5千元，到账日期二〇二六年十二月七日，另提到二万五千元。";
        var fixture = JSON.createObjectNode().put("id", "new-forms-with-competing-amounts").put("source", source);
        var facts = fixture.putArray("facts");
        facts.addObject().put("label", "实付").put("quote", "实付3万5千元");
        facts.addObject().put("label", "交付日").put("quote", "二〇二六年十二月七日");
        facts.addObject().put("label", "干扰金额").put("quote", "二万五千元");
        var mappings = fixture.putArray("mappings");
        mappings.addObject().put("path", "facts.loan.actualAmount").put("value", "3万5千元")
                .putArray("factLabels").add("实付");
        mappings.addObject().put("path", "facts.provision.date").put("value", "二〇二六年十二月七日")
                .putArray("factLabels").add("交付日");
        mappings.addObject().put("path", "claims.principal.amount").put("value", "五千元")
                .putArray("factLabels").add("干扰金额");
        var run = run(fixture, D01GoldenNoise.EXTRA_PUNCTUATION);
        assertNull(run.outcome().failure());
        var result = run.outcome().result();
        var values = observations(source, result);
        assertEquals(new Observed("EXTRACTED", "35000"), values.get("facts.loan.actualAmount"));
        assertEquals(new Observed("EXTRACTED", "2026-12-07"), values.get("facts.provision.date"));
        assertFalse(values.containsKey("claims.principal.amount"));
        for (var item : result.path("courtPrefillElements")) {
            assertOriginal(source, item.path("value").asString(), item.path("source"));
            assertFalse(item.path("suggestedValue").asString().isBlank());
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> TYPES = List.of("A", "B", "C", "D", "E");
    private static final TemplateConfiguration TEMPLATE = template();
    private static final Map<D01GoldenNoise, String> REPORT = new ConcurrentHashMap<>();
    private static final Map<D01GoldenNoise, List<String>> FOUNDATION_REPORT = new ConcurrentHashMap<>();
    private static JsonNode scenarios;
    private static List<JsonNode> foundation;

    private record Observed(String status, String value) {
        boolean filled() { return status.equals("EXTRACTED") || status.equals("DERIVED"); }
    }
    private record Run(CaseFactExtraction.Outcome outcome, List<CourtPhase> phases, Set<String> repairs) {}

    @BeforeAll
    static void loadFixtures() throws IOException {
        scenarios = fixtures("scenarios.json");
        foundation = new ArrayList<>(scenarios.valueStream().toList());
        fixtures("foundation.json").forEach(foundation::add);
    }

    private static JsonNode fixtures(String name) throws IOException {
        try (var input = D01GoldenScenarioTest.class.getResourceAsStream("/golden/d01/" + name)) {
            assertNotNull(input);
            return JSON.readTree(input);
        }
    }

    @ParameterizedTest
    @EnumSource(value = D01GoldenNoise.class, names = {"NONE", "NO_SPACES", "FULLWIDTH_DIGITS",
            "FULLWIDTH_COMMAS", "EXTRA_PUNCTUATION"})
    void measuresFieldRecallWithNoisyModelResponses(D01GoldenNoise noise) {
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

    @ParameterizedTest
    @EnumSource(D01GoldenNoise.class)
    void reportsV1FoundationWithoutQualityThresholds(D01GoldenNoise noise) {
        assertTrue(foundation.size() >= 20);
        assertEquals(foundation.size(), foundation.stream().map(item -> item.path("id").asString()).distinct().count());
        var rows = new ArrayList<String>();
        var scores = new LinkedHashMap<String, Score>();
        TYPES.forEach(type -> scores.put(type, new Score()));
        int calls = 0;
        int incomplete = 0;
        int rejectedFabrications = 0;
        for (var fixture : foundation) {
            var run = run(fixture, noise);
            calls += run.phases().size();
            if (!run.outcome().result().path("complete").asBoolean()) incomplete++;
            if (run.repairs().contains("编造的诉讼费请求")) rejectedFabrications++;
            var actual = observations(fixture.path("source").asString(), run.outcome().result());
            var paths = new LinkedHashSet<String>();
            for (var expected : fixture.path("expected")) {
                String path = expected.path("path").asString();
                String type = expected.path("type").asString();
                String status = expected.path("status").asString();
                assertTrue(paths.add(path), path);
                assertTrue(scores.containsKey(type), type);
                assertTrue(Set.of("EXTRACTED", "DERIVED", "DEFAULT", "ASK", "CONFLICT",
                        "NOT_APPLICABLE").contains(status), path + ": " + status);
                scores.get(type).record(new Observed(status, expected.path("value").asString()), actual.get(path));
            }
        }
        rows.add("| %s | %d | %d | %d | %d |".formatted(noise, foundation.size(), calls, incomplete, rejectedFabrications));
        for (var score : scores.entrySet()) rows.add(score.getValue().row(noise, score.getKey()));
        FOUNDATION_REPORT.put(noise, rows);
    }

    private static final class Score {
        int fields;
        int matched;
        int filled;
        int correctFilled;
        int shouldBeEmpty;
        int hallucinations;
        int silent;

        void record(Observed expected, Observed actual) {
            fields++;
            boolean correct = expected.equals(actual);
            if (correct) matched++;
            boolean empty = expected.status().equals("ASK") || expected.status().equals("NOT_APPLICABLE");
            if (empty) shouldBeEmpty++;
            if (actual == null) {
                silent++;
            } else if (actual.filled()) {
                filled++;
                if (correct) correctFilled++;
                if (empty) hallucinations++;
            }
        }

        String row(D01GoldenNoise noise, String type) {
            return "| %s | %s | %d/%d | %d/%d | %d/%d | %d |".formatted(noise, type,
                    matched, fields, correctFilled, filled, hallucinations, shouldBeEmpty, silent);
        }
    }

    @AfterAll
    static void printRecall() {
        System.out.println("D01 golden fixtures (model substitute; matching fields / annotated fields)");
        System.out.println("| Noise | A | B | C | D | E |");
        System.out.println("| --- | ---: | ---: | ---: | ---: | ---: |");
        for (var noise : D01GoldenNoise.values()) {
            if (REPORT.containsKey(noise)) System.out.println(REPORT.get(noise));
        }
        System.out.println("D01 v1 foundation (model substitute)");
        System.out.println("| Noise | Scenarios | Model calls | Incomplete | Fabrications reported |");
        System.out.println("| --- | ---: | ---: | ---: | ---: |");
        FOUNDATION_REPORT.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> System.out.println(entry.getValue().getFirst()));
        System.out.println("| Noise | Type | State recall | Fill precision | Hallucination rate | Silent losses |");
        System.out.println("| --- | --- | ---: | ---: | ---: | ---: |");
        FOUNDATION_REPORT.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> entry.getValue().stream().skip(1).forEach(System.out::println));
    }

    @Test
    void uppercaseYuan() {
        assertExpected("unsupported-uppercase-amount");
        assertSuggestion("unsupported-uppercase-amount", "叁万元整", "30000");
    }

    @Test
    void dottedDate() {
        assertExpected("unsupported-dotted-date");
        assertSuggestion("unsupported-dotted-date", "2026.1.10", "2026-01-10");
    }

    private static void assertExpected(String id) {
        var fixture = scenarios.valueStream().filter(item -> id.equals(item.path("id").asString())).findFirst().orElseThrow();
        var actual = review(fixture, D01GoldenNoise.NONE);
        for (var expected : fixture.path("expected")) {
            assertEquals(expected.path("value").asString(), actual.get(expected.path("path").asString()));
        }
    }

    private static void assertSuggestion(String id, String original, String normalized) {
        var fixture = scenarios.valueStream().filter(item -> id.equals(item.path("id").asString()))
                .findFirst().orElseThrow();
        var result = run(fixture, D01GoldenNoise.NONE).outcome().result();
        var item = result.path("courtPrefillElements").path(0);
        assertEquals(original, item.path("value").asString());
        assertEquals(normalized, item.path("suggestedValue").asString());
        assertOriginal(fixture.path("source").asString(), original, item.path("source"));
    }

    @Test
    void eachPartMustBeLocatedWithinALinkedCitation() {
        var fixture = foundation.stream().filter(item -> item.path("id").asString().equals("multiple-evidence-mentions"))
                .findFirst().orElseThrow();
        String source = fixture.path("source").asString();
        var result = run(fixture, D01GoldenNoise.NONE).outcome().result();
        var candidate = result.path("courtPrefillElements").path(0);
        assertEquals("借条\n借款记录\n还款记录", candidate.path("suggestedValue").asString());
        assertEquals(source.indexOf("证据包括"), candidate.path("source").path("startUtf16").asInt());
        assertOriginal(source, "证据包括借条、借款记录和还款记录", candidate.path("source"));

        var invalid = (ObjectNode) fixture.deepCopy();
        invalid.put("source", source + "其他说明包括签署日期。");
        ((ObjectNode) invalid.path("mappings").path(0)).putArray("parts").add("借条").add("签署日期");
        var rejected = run(invalid, D01GoldenNoise.NONE).outcome();
        var fallback = rejected.result().path("courtPrefillElements");
        assertEquals(1, fallback.size());
        assertEquals("借条、借款记录和还款记录", fallback.get(0).path("value").asString());
        assertFalse(fallback.get(0).has("suggestedValue"));
        assertOriginal(source, "借条、借款记录和还款记录", fallback.get(0).path("source"));
    }

    private static Map<String, String> review(JsonNode fixture, D01GoldenNoise noise) {
        String source = fixture.path("source").asString();
        var run = run(fixture, noise);
        var result = run.outcome();
        assertNull(result.failure(), fixture.path("id").asString());
        assertTrue(result.result().path("complete").asBoolean());
        assertEquals(List.of(CourtPhase.EXTRACT, CourtPhase.AUDIT, CourtPhase.MAP), run.phases().subList(0, 3));
        assertTrue(run.phases().size() <= 4);
        if (run.phases().size() == 4) assertEquals(CourtPhase.MAP, run.phases().getLast());
        if (noise == D01GoldenNoise.EXTRA_PUNCTUATION) assertFalse(run.repairs().isEmpty());
        else assertTrue(run.repairs().isEmpty());
        assertEquals(fixture.path("facts").size(), result.result().path("sourceFacts").size());
        var values = new LinkedHashMap<String, String>();
        observations(source, result.result()).forEach((path, observation) -> values.put(path, observation.value()));
        return values;
    }

    private static Run run(JsonNode fixture, D01GoldenNoise noise) {
        String source = fixture.path("source").asString();
        var phases = new ArrayList<CourtPhase>();
        var repairs = new LinkedHashSet<String>();
        var result = CaseFactExtraction.run(source, 7, TEMPLATE, (phase, input, checkpoint) -> {
            phases.add(phase);
            return switch (phase) {
                case EXTRACT -> facts(fixture, input, noise, Set.of());
                case AUDIT -> {
                    assertFalse(input.has("fields"));
                    var rejected = new LinkedHashSet<String>();
                    input.path("rejected").forEach(item -> rejected.add(item.path("label").asString()));
                    repairs.addAll(rejected);
                    var output = facts(fixture, input, D01GoldenNoise.NONE, rejected);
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
        return new Run(result, phases, repairs);
    }

    private static Map<String, Observed> observations(String source, JsonNode result) {
        var seenFacts = result.path("sourceFacts");
        for (var fact : seenFacts) {
            for (var ref : fact.path("evidence")) assertOriginal(source, ref.path("quote").asString(), ref);
        }
        var values = new LinkedHashMap<String, Observed>();
        var fields = D01Derivations.fields(TEMPLATE);
        for (String list : List.of("elements", "courtPrefillElements")) {
            for (var candidate : result.path(list)) {
                String path = candidate.path("code").asString();
                assertOriginal(source, candidate.path("value").asString(), candidate.path("source"));
                var value = D01CourtContent.candidateValue(fields.get(path.replaceFirst("\\.[0-9]+\\.", ".*.")), candidate);
                if (value != null) values.put(path, new Observed("EXTRACTED",
                        value.isNumber() ? value.decimalValue().toPlainString() : value.asString()));
            }
        }
        for (var item : result.path("derivedElements")) {
            values.put(item.path("code").asString(), new Observed("DERIVED", item.path("value").asString()));
        }
        for (var item : result.path("gaps")) {
            String reason = item.path("reason").asString();
            var observation = item.has("defaultValue")
                    ? new Observed("DEFAULT", reason + ":" + item.path("defaultValue").asString())
                    : new Observed("ASK", reason);
            values.putIfAbsent(item.path("path").asString(), observation);
        }
        return values;
    }

    private static ObjectNode facts(JsonNode fixture, ObjectNode input, D01GoldenNoise noise, Set<String> repair) {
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
            var reference = facts.addObject().put("label", label).putArray("evidence").addObject()
                    .put("segmentId", segments.getFirst().path("id").asString()).put("quote", noise.text(quote));
            if (item.has("context")) reference.put("context", noise.text(anchor));
        }
        if (!audit && noise == D01GoldenNoise.FABRICATED_QUOTE && fixture.path("fabricateLitigationCosts").asBoolean()) {
            facts.addObject().put("label", "编造的诉讼费请求").putArray("evidence").addObject()
                    .put("segmentId", input.path("targetSegmentIds").path(0).asString()).put("quote", "请求对方承担诉讼费");
        }
        return response;
    }

    private static ObjectNode mappings(JsonNode fixture, ObjectNode input, D01GoldenNoise noise) {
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
            if (item.has("value")) mapping.put("value", noise.text(item.path("value").asString()));
            if (noise == D01GoldenNoise.OPTION_ALIAS && item.has("optionAlias")) {
                mapping.putArray("options").add(item.path("optionAlias").asString());
            } else if (item.has("options")) mapping.set("options", item.path("options"));
            if (item.has("parts")) {
                var parts = mapping.putArray("parts");
                item.path("parts").forEach(part -> parts.add(noise.text(part.asString())));
            }
        }
        String fabricatedId = ids.get("编造的诉讼费请求");
        if (fabricatedId != null) {
            var fabricated = mappings.addObject().put("path", "claims.litigationCosts");
            fabricated.putArray("factIds").add(fabricatedId);
            fabricated.putArray("options").add("是");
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
                field("facts.provision.date", DATE), field("facts.provision.method", CHOICE, "现金", "转账", "其他"),
                field("facts.term.startDate", DATE), field("facts.term.endDate", DATE),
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

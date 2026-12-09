package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.model.D01ModelClient.CourtPhase;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static com.cceased.legaldocuments.document.D01FillClientTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** Runs the same fictional sources and perturbations with the actual v2 and v3 field definitions. */
class D01V3BoundGoldenTest {
    private static final String COSTS = "claims.litigationCosts";
    private static final String FABRICATED = "虚构的未记载诉讼费请求";
    private record Value(String state, String value) {}
    private record Run(Map<String, Value> before, Map<String, Value> after, int calls, int rejections, int silentBefore) {}

    @ParameterizedTest
    @ValueSource(ints = {3, 2})
    void comparesV1AndTheV3GateWithinEachPublishedVersion(int version) throws Exception {
        var spec = comparisonSpec(version);
        var scenarios = new ArrayList<JsonNode>();
        for (String file : List.of("scenarios.json", "foundation.json")) {
            try (var stream = java.util.Objects.requireNonNull(getClass().getResourceAsStream("/golden/d01/" + file))) {
                JSON.readTree(stream).forEach(scenarios::add);
            }
        }
        assertEquals(26, scenarios.size());
        System.out.printf("D01_GOLDEN template=v%d digest=%s%n", version, spec.digest());
        for (var noise : D01GoldenNoise.values()) {
            var before = new Score();
            var after = new Score();
            int calls = 0;
            int rejections = 0;
            int silentBefore = 0;
            for (var fixture : scenarios) {
                var run = run(fixture, spec, noise);
                calls += run.calls();
                rejections += run.rejections();
                silentBefore += run.silentBefore();
                for (var expected : fixture.path("expected")) {
                    String path = path(expected.path("path").asString());
                    if (spec.resolve(path) == null) continue;
                    before.record(expected, run.before().get(path));
                    after.record(expected, run.after().get(path));
                }
            }
            System.out.printf("D01_GOLDEN %s scenarios=%d calls=%d reasons=%d silentBefore=%d silentAfter=0%n",
                    noise, scenarios.size(), calls, rejections, silentBefore);
            for (String type : List.of("A", "B", "C", "D", "E")) {
                System.out.printf("D01_GOLDEN %s %s before=%s after=%s%n", noise, type,
                        before.row(type), after.row(type));
            }
            if (noise == D01GoldenNoise.NONE || noise == D01GoldenNoise.FABRICATED_QUOTE) {
                assertEquals(0, after.counts("E")[5], "The specifically targeted wrong-field fixture must be rejected");
            }
        }
    }

    private static D01FieldSpec comparisonSpec(int version) throws Exception {
        var primary = D01FieldSpecTest.spec(3);
        if (version == 3) return primary;
        var template = D01FieldSpecTest.template(2);
        var fields = D01Derivations.fields(template);
        var settings = JSON.createObjectNode();
        for (var field : primary.fields()) {
            if (!fields.containsKey(field.path())) continue;
            var override = settings.putObject(field.path());
            if (!field.rules().aliases().isEmpty()) override.set("aliases", JSON.valueToTree(field.rules().aliases()));
            if (field.rules().ask()) override.put("ask", true);
            if (field.rules().derive() != null && fields.keySet().containsAll(field.rules().derive().dependsOn())) {
                override.set("derive", JSON.valueToTree(field.rules().derive()));
            }
        }
        return D01FieldSpecTest.load(template, D01FieldSpecTest.V2, settings.toString());
    }

    static String path(String path) {
        return "facts.provision.method".equals(path) ? "facts.loan.provisionMethod" : path;
    }

    private static Run run(JsonNode fixture, D01FieldSpec spec, D01GoldenNoise noise) {
        String source = fixture.path("source").asString();
        var before = D01FactExtraction.run(source, 1, spec.template(), (phase, input, checkpoint) ->
                phase == CourtPhase.MAP ? mapV1(fixture, input, noise) : factReply(fixture, input, phase, noise));
        var proposals = proposals(fixture, spec, noise);
        var client = D01V3GateTest.stub(request -> {
            if (request.repair()) return reply(request);
            return reply(request, proposals.entrySet().stream().filter(entry ->
                    spec.resolve(entry.getKey()).field().group() == request.group()).map(Map.Entry::getValue)
                    .toArray(ObjectNode[]::new));
        });
        var validated = D01V3Gate.run(source, spec, client, 6, List.of());
        assertEquals(validated.rejections().size(), validated.reasonCounts().values().stream().mapToInt(Integer::intValue).sum());
        var after = new LinkedHashMap<String, Value>();
        validated.extracted().forEach((path, value) -> {
            value.evidence().forEach(ref -> assertEquals(ref.quote(), source.substring(ref.startUtf16(), ref.endUtf16())));
            after.put(path, new Value("EXTRACTED", value(value.value())));
        });
        validated.derived().forEach((path, value) -> after.put(path, new Value("DERIVED", value(value.value()))));
        validated.defaults().forEach((path, value) -> after.put(path, new Value("DEFAULT", value)));
        validated.ask().forEach(path -> after.putIfAbsent(path, new Value("ASK", "")));
        var previous = projectV1(before.result(), spec);
        var rejectedPaths = validated.rejections().stream().map(D01V3Gate.Rejection::path)
                .collect(java.util.stream.Collectors.toSet());
        for (String path : proposals.keySet()) {
            assertTrue(validated.extracted().containsKey(path) || validated.derived().containsKey(path)
                    || rejectedPaths.contains(path), () -> "Missing rejection for " + path);
        }
        var legacyPaths = fixture.path("mappings").valueStream().map(item -> path(item.path("path").asString()))
                .filter(path -> spec.resolve(path) != null).distinct().toList();
        int silentBefore = (int) legacyPaths.stream().filter(path -> !previous.containsKey(path)).count();
        return new Run(previous, after, validated.calls(), validated.rejections().size(), silentBefore);
    }

    private static Map<String, ObjectNode> proposals(JsonNode fixture, D01FieldSpec spec, D01GoldenNoise noise) {
        String source = fixture.path("source").asString();
        var out = new LinkedHashMap<String, ObjectNode>();
        var facts = index(fixture.path("facts"), "label");
        for (var mapping : fixture.path("mappings")) {
            String path = path(mapping.path("path").asString());
            var target = spec.resolve(path);
            if (target == null) continue;
            var item = answer(path);
            var proof = facts.get(mapping.path("factLabels").path(0).asString());
            if (mapping.has("parts")) {
                var parts = mapping.path("parts").valueStream().map(JsonNode::asString).toList();
                String context = java.util.Arrays.stream(source.split("[。！？\n]")).filter(sentence ->
                        parts.stream().allMatch(part -> !QuoteLocator.find(sentence, part).isEmpty())).findFirst().orElse(source);
                item.put("context", noise.text(context));
                var array = item.putArray("parts");
                parts.forEach(part -> array.add(noise.text(part)));
            } else {
                String quote = mapping.path("value").asString(proof.path("quote").asString());
                if (mapping.has("options")) {
                    String option = mapping.path("options").path(0).asString();
                    quote = optionQuote(target.field(), option, quote);
                    item.put("option", noise == D01GoldenNoise.OPTION_ALIAS
                            ? mapping.path("optionAlias").asString(option) : option);
                }
                item.put("quote", noise.text(quote));
                item.put("context", noise.text(context(source, proof, quote)));
            }
            out.put(path, item);
        }
        if (facts.containsKey("借款日") && source.contains("借款当日") && !out.containsKey("facts.provision.date")) {
            var date = facts.get("借款日");
            out.put("facts.contract.signDate", answer("facts.contract.signDate").put("quote", noise.text(date.path("quote").asString())));
            var relative = answer("facts.provision.date");
            relative.putObject("relative").put("quote", noise.text("借款当日")).put("anchor", "facts.contract.signDate");
            out.put("facts.provision.date", relative);
        }
        if (noise == D01GoldenNoise.FABRICATED_QUOTE && fixture.path("fabricateLitigationCosts").asBoolean()) {
            out.put(COSTS, answer(COSTS).put("quote", FABRICATED).put("option", "是"));
        }
        return out;
    }

    private static String optionQuote(D01FieldSpec.Field field, String option, String evidence) {
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(option),
                        field.rules().aliases().getOrDefault(option, List.of()).stream())
                .filter(term -> term.length() > 1 && !QuoteLocator.find(evidence, term).isEmpty())
                .max(java.util.Comparator.comparingInt(String::length)).orElse(evidence);
    }

    private static String context(String source, JsonNode fact, String quote) {
        String anchor = fact.path("context").asString(fact.path("quote").asString());
        if (!QuoteLocator.find(anchor, quote).isEmpty()) return anchor;
        return java.util.Arrays.stream(source.split("[。！？\n]"))
                .filter(sentence -> sentence.contains(anchor) && !QuoteLocator.find(sentence, quote).isEmpty())
                .findFirst().orElse(anchor);
    }

    private static ObjectNode factReply(JsonNode fixture, ObjectNode input, CourtPhase phase, D01GoldenNoise noise) {
        boolean audit = phase == CourtPhase.AUDIT;
        var rejected = new LinkedHashSet<String>();
        input.path("rejected").forEach(item -> rejected.add(item.path("label").asString()));
        var result = JSON.createObjectNode();
        var facts = result.putArray("facts");
        for (var item : fixture.path("facts")) {
            String label = item.path("label").asString();
            if (audit && !rejected.contains(label)) continue;
            String anchor = item.path("context").asString(item.path("quote").asString());
            var segment = input.path("segments").valueStream().filter(s -> s.path("text").asString().contains(anchor))
                    .findFirst().orElseThrow();
            D01GoldenNoise effect = audit ? D01GoldenNoise.NONE : noise;
            facts.addObject().put("label", label).putArray("evidence").addObject()
                    .put("segmentId", segment.path("id").asString()).put("quote", effect.text(item.path("quote").asString()))
                    .put("context", effect.text(anchor));
        }
        if (!audit && noise == D01GoldenNoise.FABRICATED_QUOTE && fixture.path("fabricateLitigationCosts").asBoolean()) {
            facts.addObject().put("label", "编造引用").putArray("evidence").addObject()
                    .put("segmentId", input.path("targetSegmentIds").path(0).asString()).put("quote", FABRICATED);
        }
        if (audit) {
            var covered = new LinkedHashSet<String>();
            for (var list : List.of(input.path("facts"), facts)) list.forEach(item ->
                    item.path("evidence").forEach(ref -> covered.add(ref.path("segmentId").asString())));
            var coverage = result.putArray("coverage");
            for (var segment : input.path("targetSegmentIds")) coverage.addObject().put("segmentId", segment.asString())
                    .put("status", covered.contains(segment.asString()) ? "FACTS" : "NO_FACTS");
        }
        return result;
    }

    private static ObjectNode mapV1(JsonNode fixture, ObjectNode input, D01GoldenNoise noise) {
        var byLabel = index(input.path("facts"), "label");
        var response = JSON.createObjectNode();
        var mapped = response.putArray("mappings");
        for (var mapping : fixture.path("mappings")) {
            if (!mapping.path("factLabels").valueStream().allMatch(label -> byLabel.containsKey(label.asString()))) continue;
            var item = mapped.addObject().put("path", path(mapping.path("path").asString()));
            var ids = item.putArray("factIds");
            mapping.path("factLabels").forEach(label -> ids.add(byLabel.get(label.asString()).path("id").asString()));
            if (mapping.has("value")) item.put("value", noise.text(mapping.path("value").asString()));
            if (mapping.has("options")) {
                if (noise == D01GoldenNoise.OPTION_ALIAS && mapping.has("optionAlias")) {
                    item.putArray("options").add(mapping.path("optionAlias").asString());
                } else item.set("options", mapping.path("options"));
            }
            if (mapping.has("parts")) {
                var parts = item.putArray("parts");
                mapping.path("parts").forEach(part -> parts.add(noise.text(part.asString())));
            }
        }
        return response;
    }

    private static Map<String, JsonNode> index(JsonNode list, String name) {
        var rows = new LinkedHashMap<String, JsonNode>();
        list.forEach(row -> rows.put(row.path(name).asString(), row));
        return rows;
    }

    private static Map<String, Value> projectV1(JsonNode result, D01FieldSpec spec) {
        var values = new LinkedHashMap<String, Value>();
        for (String group : List.of("elements", "courtPrefillElements")) {
            for (var candidate : result.path(group)) {
                String path = candidate.path("code").asString();
                var field = spec.resolve(path);
                if (field == null) continue;
                JsonNode normalized = D01CourtContent.candidateValue(field.field().definition(), candidate);
                if (normalized != null) values.put(path, new Value("EXTRACTED", value(normalized)));
            }
        }
        result.path("derivedElements").forEach(item ->
                values.put(item.path("code").asString(), new Value("DERIVED", item.path("value").asString())));
        result.path("gaps").forEach(item -> {
            String path = item.path("path").asString();
            values.putIfAbsent(path, item.has("defaultValue") ? new Value("DEFAULT", item.path("defaultValue").asString())
                    : new Value("ASK", ""));
        });
        return values;
    }

    private static String value(JsonNode value) {
        return value.isNumber() ? value.decimalValue().toPlainString() : value.asString();
    }

    private static final class Score {
        private final Map<String, int[]> byType = new LinkedHashMap<>();
        int[] counts(String type) { return byType.computeIfAbsent(type, ignored -> new int[7]); }

        void record(JsonNode expected, Value value) {
            var a = counts(expected.path("type").asString());
            String expectedState = expected.path("status").asString();
            boolean explicit = "EXTRACTED".equals(expectedState);
            if (explicit) a[1]++;
            if (value != null && "EXTRACTED".equals(value.state())) {
                a[2]++;
                if (explicit && expected.path("value").asString().equals(value.value())) a[0]++;
                if ("ASK".equals(expectedState) || "DEFAULT".equals(expectedState)) a[5]++;
            }
            if (value != null && "DEFAULT".equals(value.state())) a[3]++;
            if (value != null && "DERIVED".equals(value.state())) a[4]++;
            if (value != null && "ASK".equals(value.state())) a[6]++;
        }

        String row(String type) {
            var a = counts(type);
            return "%d/%d/%d,%d,%d,%d,%d".formatted(a[0], a[1], a[2], a[3], a[4], a[5], a[6]);
        }
    }
}

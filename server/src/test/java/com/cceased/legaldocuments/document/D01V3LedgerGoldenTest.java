package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.D01FactExtraction.Fact;
import com.cceased.legaldocuments.document.D01V3Ledger.Status;
import com.cceased.legaldocuments.model.D01ModelClient.CourtPhase;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static com.cceased.legaldocuments.document.D01FillClientTest.JSON;
import static com.cceased.legaldocuments.document.D01V3BoundGoldenTest.*;
import static com.cceased.legaldocuments.document.D01V3Ledger.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class D01V3LedgerGoldenTest {
    private static final Set<String> SECURITY_DEFAULTS = Set.of("claims.securityRights.presence",
            "facts.securityContract.signed", "facts.maximumSecurity.isMaximum", "facts.registration.registered",
            "facts.guarantee.signed", "facts.otherSecurity.exists");
    private static final List<Status> REPORTED = List.of(EXTRACTED, DERIVED, DEFAULT, ASK, CONFLICT);
    private record Measured(Status status, String value) {}

    @ParameterizedTest
    @ValueSource(ints = {3, 2})
    void comparesLegacyWithCompletionAndChecksTheRuleMigration(int version) throws Exception {
        var spec = comparison(version);
        var scenarios = cases();
        assertEquals(26, scenarios.size());
        int parity = 0;
        for (var noise : D01GoldenNoise.values()) {
            var before = new EnumMap<Status, int[]>(Status.class);
            var after = new EnumMap<Status, int[]>(Status.class);
            var counts = new EnumMap<D01FillClient.Reason, Integer>(D01FillClient.Reason.class);
            int unused = 0;
            int calls = 0;
            for (var fixture : scenarios) {
                String source = fixture.path("source").asString();
                var mappings = new ArrayList<JsonNode>();
                var previous = D01FactExtraction.run(source, 1, spec.template(), (phase, input, checkpoint) -> {
                    if (phase != CourtPhase.MAP) return factReply(fixture, input, phase, noise);
                    var reply = mapV1(fixture, input, noise);
                    reply.path("mappings").forEach(mappings::add);
                    return reply;
                }).result();
                verifyMigration(spec, source, mappings, previous);
                parity++;

                var proposals = proposals(fixture, spec, noise);
                var sent = new java.util.LinkedHashSet<String>();
                var client = D01V3GateTest.stub(request -> {
                    if (request.repair()) return D01FillClientTest.reply(request);
                    var answers = proposals.entrySet().stream()
                            .filter(row -> spec.resolve(row.getKey()).field().group() == request.group())
                            .filter(row -> request.fields().stream().anyMatch(field ->
                                    field.path().equals(spec.resolve(row.getKey()).field().path())))
                            .map(Map.Entry::getValue).toArray(ObjectNode[]::new);
                    for (var answer : answers) sent.add(answer.path("path").asString());
                    return D01FillClientTest.reply(request, answers);
                });
                var ledger = D01V3Completion.run(true, previous, source, spec, client, 6).ledger().orElseThrow();
                assertTrue(ledger.calls() <= 6);
                for (String path : sent) {
                    var entry = ledger.entries().get(path);
                    assertTrue((entry != null && (entry.status() == EXTRACTED || entry.status() == DERIVED))
                            || ledger.rejections().stream().anyMatch(rejection -> path.equals(rejection.path())), path);
                }
                ledger.reasonCounts().forEach((reason, count) -> counts.merge(reason, count, Integer::sum));
                calls += ledger.calls();
                unused += ledger.unusedEntities().size();
                assertEquals(ledger.rejections().size(), ledger.reasonCounts().values().stream().mapToInt(Integer::intValue).sum());
                var projected = legacy(previous, spec);
                var completed = new LinkedHashMap<String, Measured>();
                ledger.entries().forEach((path, entry) -> completed.put(path, new Measured(entry.status(),
                        entry.status() == DEFAULT ? "CONFIRM_DEFAULT:" + entry.value().asString()
                                : entry.status() == ASK ? Objects.toString(entry.gapReason(), "") : display(entry.value()))));
                for (var expected : fixture.path("expected")) {
                    String path = path(expected.path("path").asString());
                    if (spec.resolve(path) == null) continue;
                    var status = Status.valueOf(expected.path("status").asString());
                    if (status == DEFAULT && SECURITY_DEFAULTS.contains(path)) status = ASK;
                    String value = status == ASK && SECURITY_DEFAULTS.contains(path) ? "" : expected.path("value").asString();
                    score(before, status, value, projected.get(path));
                    score(after, status, value, completed.get(path));
                }
                if (fixture.path("fabricateLitigationCosts").asBoolean() && noise == D01GoldenNoise.FABRICATED_QUOTE) {
                    assertEquals(ASK, ledger.entries().get("claims.litigationCosts").status());
                    assertTrue(ledger.entries().get("claims.litigationCosts").rejections()
                            .contains(D01FillClient.Reason.QUOTE_NOT_FOUND));
                }
            }
            System.out.printf("D01_LEDGER v%d %s scenarios=%d calls=%d unused=%d reasons=%s%n",
                    version, noise, scenarios.size(), calls, unused, counts);
            for (var status : REPORTED) {
                System.out.printf("D01_LEDGER v%d %s %s before=%s after=%s%n", version, noise, status,
                        row(before.get(status)), row(after.get(status)));
            }
        }
        assertEquals(182, parity);
    }

    private static void verifyMigration(D01FieldSpec spec, String source, List<JsonNode> mappings, JsonNode previous) {
        var facts = new LinkedHashMap<String, Fact>();
        previous.path("sourceFacts").forEach(item -> {
            var fact = JSON.treeToValue(item, Fact.class);
            facts.put(fact.id(), fact);
        });
        var candidates = D01CourtExcerpts.mapped(mappings, facts, source, spec.template());
        var originalDerived = D01Derivations.derive(spec.template(), candidates, facts, source);
        var derived = D01Derivations.review(spec, candidates, facts, source, Set.of()).suggestions();
        assertEquals(originalDerived, derived);

        var extracted = candidates.stream().filter(item -> {
            String path = item.path("code").asString();
            return !Set.of(D01Derivations.LENDER, D01Derivations.BORROWER).contains(path);
        }).toList();
        var originalGaps = D01CourtGaps.analyze(spec.template(), extracted, originalDerived);
        if (previous.path("complete").asBoolean()) {
            assertEquals(previous.path("derivedElements").valueStream().toList(), originalDerived);
            assertEquals(previous.path("gaps").valueStream().toList(), originalGaps.valueStream().toList());
        }
        var before = originalGaps.valueStream().filter(gap ->
                !("CONFIRM_DEFAULT".equals(gap.path("reason").asString()) &&
                        SECURITY_DEFAULTS.contains(gap.path("path").asString()))).toList();
        var after = D01CourtGaps.analyze(spec, extracted, derived).valueStream().toList();
        assertEquals(before, after);
    }

    private D01FieldSpec comparison(int version) throws Exception {
        if (version == 3) return D01FieldSpecTest.spec(3);
        var target = comparisonSpec(2);
        var settings = JSON.createObjectNode();
        for (var field : D01FieldSpecTest.spec(3).fields()) {
            var v2 = target.fields().stream().filter(candidate -> field.path().equals(candidate.path()))
                    .findFirst().orElse(null);
            if (v2 == null) continue;
            var override = settings.putObject(field.path());
            var rules = field.rules();
            if (!rules.aliases().isEmpty()) override.set("aliases", JSON.valueToTree(rules.aliases()));
            if (rules.ask()) override.put("ask", true);
            if (rules.defaultValue() != null && !v2.definition().required()) {
                override.set("defaultValue", JSON.valueToTree(rules.defaultValue()));
            }
            if (rules.derive() != null) {
                var derive = (ObjectNode) JSON.valueToTree(rules.derive());
                var dependsOn = derive.putArray("dependsOn");
                rules.derive().dependsOn().stream().filter(path -> !"claims.interest.requested".equals(path))
                        .forEach(dependsOn::add);
                override.set("derive", derive);
            }
        }
        return D01FieldSpecTest.load(target.template(), target.digest(), settings.toString());
    }

    private static Map<String, Measured> legacy(JsonNode result, D01FieldSpec spec) {
        var values = new LinkedHashMap<String, Measured>();
        for (String group : List.of("elements", "courtPrefillElements")) {
            for (var candidate : result.path(group)) {
                String path = candidate.path("code").asString();
                var target = spec.resolve(path);
                if (target == null) continue;
                var value = D01CourtContent.candidateValue(target.field().definition(), candidate);
                if (value != null) values.put(path, new Measured(EXTRACTED, display(value)));
            }
        }
        for (var row : result.path("derivedElements")) {
            values.put(row.path("code").asString(), new Measured(DERIVED, row.path("value").asString()));
        }
        for (var row : result.path("gaps")) {
            String reason = row.path("reason").asString();
            var value = "CONFIRM_DEFAULT".equals(reason)
                    ? new Measured(DEFAULT, reason + ":" + row.path("defaultValue").asString())
                    : new Measured(ASK, reason);
            values.putIfAbsent(row.path("path").asString(), value);
        }
        return values;
    }

    private List<JsonNode> cases() throws Exception {
        var scenarios = new ArrayList<JsonNode>();
        for (String file : List.of("scenarios.json", "foundation.json")) {
            try (var stream = Objects.requireNonNull(getClass().getResourceAsStream("/golden/d01/" + file))) {
                JSON.readTree(stream).forEach(scenarios::add);
            }
        }
        return scenarios;
    }

    // Each row reports correct answers, expected answers, and suggestions of that status.
    private static void score(Map<Status, int[]> metrics, Status status, String value, Measured actual) {
        var expected = metrics.computeIfAbsent(status, ignored -> new int[3]);
        expected[1]++;
        if (actual == null) return;
        metrics.computeIfAbsent(actual.status(), ignored -> new int[3])[2]++;
        if (actual.status() == status && actual.value().equals(value)) expected[0]++;
    }

    private static String row(int[] score) {
        return score == null ? "0/0/0" : score[0] + "/" + score[1] + "/" + score[2];
    }

    private static String display(JsonNode value) {
        if (value == null) return "";
        if (value.isNumber()) return value.decimalValue().toPlainString();
        if (value.isArray()) return String.join("\n", value.valueStream().map(JsonNode::asString).toList());
        return value.asString();
    }
}

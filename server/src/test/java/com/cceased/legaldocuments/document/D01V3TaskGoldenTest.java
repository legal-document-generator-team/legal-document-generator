package com.cceased.legaldocuments.document;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static com.cceased.legaldocuments.document.D01FillClientTest.*;
import static org.junit.jupiter.api.Assertions.*;

class D01V3TaskGoldenTest {
    @Test
    void publishedV3RunsTheGoldenSetThroughTheTaskResultBoundary() throws Exception {
        var spec = D01FieldSpecTest.spec(3);
        var scenarios = new ArrayList<JsonNode>();
        for (String file : List.of("scenarios.json", "foundation.json")) {
            try (var stream = Objects.requireNonNull(getClass().getResourceAsStream("/golden/d01/" + file))) {
                JSON.readTree(stream).forEach(scenarios::add);
            }
        }
        assertEquals(26, scenarios.size());

        for (var noise : D01GoldenNoise.values()) {
            int correct = 0;
            int expected = 0;
            int defaults = 0;
            int rejections = 0;
            for (var fixture : scenarios) {
                String source = fixture.path("source").asString();
                var proposals = D01V3BoundGoldenTest.proposals(fixture, spec, noise);
                Set<String> sent = ConcurrentHashMap.newKeySet();
                var outcome = D01V3TaskPipeline.run(source, 1, spec.template(), 12000, Duration.ofSeconds(3),
                        D01FillClient.MAX_CALLS, () -> {}, request -> {
                            if (request.repair()) return reply(request);
                            var accepted = request.fields().stream().map(D01FillClient.Field::path)
                                    .collect(java.util.stream.Collectors.toSet());
                            var items = proposals.entrySet().stream().filter(item ->
                                    accepted.contains(spec.resolve(item.getKey()).field().path()))
                                    .map(java.util.Map.Entry::getValue).toArray(ObjectNode[]::new);
                            for (var item : items) sent.add(item.path("path").asString());
                            return reply(request, items);
                        });
                assertNull(outcome.failure());
                var result = outcome.result();
                D01V3TaskTest.assertInvariant(result);
                var entries = result.at("/ledger/entries");
                var rows = new java.util.LinkedHashMap<String, JsonNode>();
                entries.forEach(row -> rows.put(row.path("path").asString(), row));
                for (String path : sent) {
                    var row = rows.get(path);
                    assertTrue((row != null && Set.of("EXTRACTED", "DERIVED").contains(row.path("state").asString()))
                            || result.path("rejections").valueStream().anyMatch(r -> path.equals(r.path("path").asString())), path);
                }
                for (var item : fixture.path("expected")) {
                    String path = D01V3BoundGoldenTest.path(item.path("path").asString());
                    if (spec.resolve(path) == null || !"EXTRACTED".equals(item.path("status").asString())) continue;
                    expected++;
                    var row = rows.get(path);
                    if (row != null && "EXTRACTED".equals(row.path("state").asString())
                            && display(row.path("value")).equals(item.path("value").asString())) correct++;
                }
                defaults += result.at("/ledger/summary/defaultPending").asInt();
                rejections += result.path("rejections").size();
                entries.forEach(row -> row.path("evidence").forEach(ref -> D01V3TaskTest.assertProof(result, ref, source)));
            }
            assertEquals(46, expected);
            assertEquals(expected, correct);
            System.out.printf("D01_V3_TASK_GOLDEN noise=%s extracted=%d/%d defaultPending=%d rejections=%d silentLoss=0%n",
                    noise, correct, expected, defaults, rejections);
        }
    }

    private static String display(JsonNode value) {
        if (value.isNumber()) return value.decimalValue().toPlainString();
        if (value.isArray()) return String.join("\n", value.valueStream().map(JsonNode::asString).toList());
        return value.asString();
    }
}

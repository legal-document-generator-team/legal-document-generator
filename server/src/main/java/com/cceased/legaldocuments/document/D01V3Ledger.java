package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.D01FillClient.Reason;
import com.cceased.legaldocuments.document.D01V3Gate.Evidence;
import com.cceased.legaldocuments.document.D01V3Gate.Rejection;
import com.cceased.legaldocuments.document.D01V3Gate.Value;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Internal review data. No serialization into the AI task response at this stage. */
final class D01V3Ledger {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    enum Status { EXTRACTED, DERIVED, DEFAULT, ASK, CONFLICT, NOT_APPLICABLE }

    record Decision(String rule, String asOf, boolean inferred, List<String> fieldDependencies) {}
    record Entry(Status status, JsonNode value, List<Evidence> evidence, List<String> basedOn,
                 Decision decision, String gapReason, List<Value> alternatives, List<Reason> rejections) {
        @Override public String toString() { return "Entry[status=" + status + "]"; }
    }

    private final Map<String, Entry> entries;
    private final Map<String, String> labels;
    private final Map<String, Evidence> facts;
    private final Map<D01EntityScanner.Key, List<String>> destinations;
    private final List<D01EntityScanner.Entity> unusedEntities;
    private final List<Rejection> rejections;
    private final int calls;

    D01V3Ledger(Map<String, Entry> entries, Map<String, String> labels, Map<String, Evidence> facts,
                Map<D01EntityScanner.Key, List<String>> destinations, List<D01EntityScanner.Entity> unusedEntities,
                List<Rejection> rejections, int calls) {
        this.entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        this.labels = Map.copyOf(labels);
        this.facts = Map.copyOf(facts);
        this.destinations = Map.copyOf(destinations);
        this.unusedEntities = List.copyOf(unusedEntities);
        this.rejections = List.copyOf(rejections);
        this.calls = calls;
    }

    Map<String, Entry> entries() { return entries; }
    Map<String, Evidence> facts() { return facts; }
    Map<D01EntityScanner.Key, List<String>> destinations() { return destinations; }
    List<D01EntityScanner.Entity> unusedEntities() { return unusedEntities; }
    List<Rejection> rejections() { return rejections; }
    int calls() { return calls; }

    Map<Reason, Integer> reasonCounts() { return D01V3Gate.countReasons(rejections); }

    List<ObjectNode> derivedElements() {
        return entries.entrySet().stream().filter(row -> row.getValue().status() == Status.DERIVED)
                .map(row -> {
                    var item = row.getValue();
                    var decision = item.decision();
                    var value = item.value();
                    String display = value.isNumber() ? value.decimalValue().toPlainString() : value.asString();
                    var node = JSON.createObjectNode().put("code", row.getKey()).put("value", display)
                            .put("origin", "DERIVED").put("rule", decision.rule());
                    node.set("basedOn", JSON.valueToTree(item.basedOn()));
                    if (decision.asOf() != null) node.put("asOf", decision.asOf());
                    if (decision.inferred()) node.put("inferred", true);
                    return node;
                }).toList();
    }

    ArrayNode gaps() {
        var gaps = JSON.createArrayNode();
        entries.forEach((path, item) -> {
            if (item.gapReason() == null) return;
            var gap = gaps.addObject().put("path", path).put("label", labels.get(path))
                    .put("reason", item.gapReason());
            if (item.status() == Status.DEFAULT) {
                gap.put("defaultValue", item.value().asString()).put("origin", "DEFAULT");
            }
        });
        return gaps;
    }

    Map<String, JsonNode> prefillForEmptyFields(Set<String> emptyPaths) {
        var values = new LinkedHashMap<String, JsonNode>();
        entries.forEach((path, item) -> {
            if (item.status() == Status.EXTRACTED && emptyPaths.contains(path)) {
                values.put(path, item.value().deepCopy());
            }
        });
        return Map.copyOf(values);
    }
}

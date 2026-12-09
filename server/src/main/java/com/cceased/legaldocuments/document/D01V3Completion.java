package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.D01EntityScanner.Entity;
import com.cceased.legaldocuments.document.D01EntityScanner.Key;
import com.cceased.legaldocuments.document.D01EntityScanner.Mention;
import com.cceased.legaldocuments.document.D01FillClient.Reason;
import com.cceased.legaldocuments.document.D01V3Gate.Evidence;
import com.cceased.legaldocuments.document.D01V3Gate.Rejection;
import com.cceased.legaldocuments.document.D01V3Gate.Value;
import com.cceased.legaldocuments.document.D01V3Ledger.Decision;
import com.cceased.legaldocuments.document.D01V3Ledger.Entry;
import com.cceased.legaldocuments.document.D01V3Ledger.Status;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.ObjectNode;

/** Opt-in completion for the isolated pipeline. The existing task result is passed through as-is. */
final class D01V3Completion {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(D01V3Completion.class);
    private static final Set<String> ROLES = Set.of(D01Derivations.LENDER, D01Derivations.BORROWER);

    record Run(JsonNode taskResult, Optional<D01V3Ledger> ledger) {
        @Override public String toString() { return "Completion[enabled=" + ledger.isPresent() + "]"; }
    }

    private final String source;
    private final D01FieldSpec spec;
    private final List<Entity> entities;
    private final Map<Evidence, String> ids = new LinkedHashMap<>();
    private final Map<String, Evidence> proofs = new LinkedHashMap<>();
    private final Map<String, D01FactExtraction.Fact> facts = new LinkedHashMap<>();
    private final Map<String, CourtField> fields;

    private D01V3Completion(String source, D01FieldSpec spec) {
        this.source = source;
        this.spec = spec;
        fields = D01Derivations.fields(spec.template());
        entities = D01EntityScanner.scan(source);
    }

    static Run run(JsonNode taskResult, String source, D01FieldSpec spec, D01FillClient client, int callBudget) {
        return run(false, taskResult, source, spec, client, callBudget);
    }

    static Run run(boolean enabled, JsonNode taskResult, String source, D01FieldSpec spec,
                   D01FillClient client, int callBudget) {
        if (!enabled) return new Run(taskResult, Optional.empty());
        client.checkSource(source);
        return new Run(taskResult, Optional.of(new D01V3Completion(source, spec).complete(client, callBudget)));
    }

    private D01V3Ledger complete(D01FillClient client, int callBudget) {
        var supplied = entities.stream().map(entity -> {
            var mentions = entity.mentions().stream().map(mention ->
                    new D01FillClient.Entity(source.substring(mention.startUtf16(), mention.endUtf16()),
                            mention.startUtf16(), mention.endUtf16())).toList();
            return new D01V3Gate.Unused(mentions.getFirst(), List.of(), mentions);
        }).toList();
        var computed = spec.fields().stream().filter(field -> {
            var rule = field.rules().derive();
            return rule != null && rule.enabled() && rule.operation() != null;
        }).map(D01FieldSpec.Field::path).collect(Collectors.toSet());
        var validated = D01V3Gate.run(source, spec, client, callBudget, supplied, computed);
        var ledger = assemble(validated);
        LOG.debug("D01_V3_COMPLETION rejectionCounts={}", ledger.reasonCounts());
        return ledger;
    }

    private D01V3Ledger assemble(D01V3Gate.Result validated) {
        var rejections = new ArrayList<>(validated.rejections());
        var conflicts = new LinkedHashSet<>(validated.conflicts().keySet());
        rejections.stream().filter(item -> item.reason() == Reason.VALUE_MISMATCH)
                .map(Rejection::path).filter(path -> spec.resolve(path) != null)
                .filter(path -> !validated.extracted().containsKey(path) && !validated.derived().containsKey(path))
                .forEach(conflicts::add);
        var accepted = new LinkedHashMap<>(validated.extracted());
        conflicts.forEach(accepted::remove);
        var cues = new LinkedHashMap<>(validated.derived());
        cues.entrySet().removeIf(row -> {
            if (!conflicts.contains(row.getKey()) && accepted.containsKey(row.getValue().anchor())) return false;
            rejections.add(new Rejection(row.getKey(), Reason.ANCHOR_UNRESOLVED));
            return true;
        });
        var verified = Stream.concat(accepted.values().stream(), cues.values().stream())
                .flatMap(value -> value.evidence().stream());
        var scanned = entities.stream().flatMap(entity -> entity.mentions().stream())
                .map(mention -> new Evidence(mention.startUtf16(), mention.endUtf16(),
                        source.substring(mention.startUtf16(), mention.endUtf16())));
        Stream.concat(verified, scanned).distinct()
                .sorted(Comparator.comparingInt(Evidence::startUtf16).thenComparingInt(Evidence::endUtf16))
                .forEach(this::reference);

        var rows = new LinkedHashSet<>(accepted.keySet());
        rows.addAll(conflicts);
        var derivations = new LinkedHashMap<String, ObjectNode>();
        var review = D01Derivations.review(spec, candidates(accepted), facts, source, conflicts);
        rejections.addAll(review.rejections());
        for (var item : review.suggestions()) {
            String path = item.path("code").asString();
            if (!accepted.containsKey(path) || ROLES.contains(path)) derivations.put(path, item);
        }
        cues.forEach((path, value) -> derivations.putIfAbsent(path, relative(path, value)));
        for (String role : ROLES) {
            if (accepted.remove(role) != null && !derivations.containsKey(role)) {
                rejections.add(new Rejection(role, Reason.ROLE_UNVERIFIED));
            }
        }

        var values = new LinkedHashMap<String, JsonNode>();
        accepted.forEach((path, value) -> values.put(path, value.value()));
        derivations.forEach((path, item) -> values.put(path, derivedValue(path, item)));
        accepted.keySet().removeIf(path -> rejectInactive(path, values, rejections));
        derivations.keySet().removeIf(path -> rejectInactive(path, values, rejections));
        values.keySet().retainAll(Stream.concat(accepted.keySet().stream(), derivations.keySet().stream())
                .collect(Collectors.toSet()));

        var gaps = new LinkedHashMap<String, JsonNode>();
        D01CourtGaps.analyze(spec, candidates(accepted), List.copyOf(derivations.values()), rows)
                .forEach(gap -> gaps.put(gap.path("path").asString(), gap));
        var reasonsByPath = rejections.stream().collect(Collectors.groupingBy(Rejection::path,
                Collectors.mapping(Rejection::reason, Collectors.toList())));
        var entries = new LinkedHashMap<String, Entry>();
        var labels = new LinkedHashMap<String, String>();
        for (var target : D01CourtGaps.targets(fields.values(), rows)) {
            String path = target.path();
            labels.put(path, target.field().label());
            entries.put(path, entry(path, applies(path, values), accepted, derivations, cues, conflicts,
                    validated.conflicts().getOrDefault(path, List.of()), gaps.get(path),
                    List.copyOf(reasonsByPath.getOrDefault(path, List.of()))));
        }

        var destinations = new LinkedHashMap<Key, List<String>>();
        var unused = new ArrayList<Entity>();
        for (var entity : entities) {
            var covered = destinations(entity, entries);
            if (covered.isEmpty()) unused.add(entity);
            else destinations.put(entity.key(), covered);
        }
        var events = new ArrayList<>(validated.events());
        rejections.subList(events.size(), rejections.size()).forEach(rejection ->
                events.add(new D01V3Gate.RejectionEvent(rejection, D01V3Gate.Stage.COMPLETION, false)));
        return new D01V3Ledger(entries, labels, proofs, destinations, unused, events, validated.calls());
    }

    private Entry entry(String path, boolean applies, Map<String, Value> accepted, Map<String, ObjectNode> derivations,
                        Map<String, Value> cues, Set<String> conflicts, List<Value> alternatives,
                        JsonNode gap, List<Reason> rejections) {
        if (!applies) return empty(Status.NOT_APPLICABLE, null, rejections);
        if (conflicts.contains(path)) {
            var evidence = alternatives.stream().flatMap(value -> value.evidence().stream()).distinct().toList();
            return new Entry(Status.CONFLICT, null, evidence, references(evidence), null, null, alternatives, rejections);
        }
        var extracted = accepted.get(path);
        if (extracted != null) {
            return new Entry(Status.EXTRACTED, extracted.value(), extracted.evidence(), references(extracted.evidence()),
                    null, null, List.of(), rejections);
        }
        var derived = derivations.get(path);
        if (derived != null) {
            var basedOn = derived.path("basedOn").valueStream().map(JsonNode::asString).toList();
            var evidence = basedOn.stream().map(proofs::get).toList();
            var dependencies = spec.resolve(path).field().rules().derive().dependsOn();
            var applicable = accepted.entrySet().stream().filter(row ->
                    dependencies.contains(spec.resolve(row.getKey()).field().path())
                    && row.getValue().evidence().stream().anyMatch(ref -> evidence.stream().anyMatch(ref::equals)))
                    .map(Map.Entry::getKey).sorted().toList();
            var anchor = cues.get(path);
            if (applicable.isEmpty() && anchor != null && evidence.containsAll(anchor.evidence())) {
                applicable = List.of(anchor.anchor());
            }
            var decision = new Decision(derived.path("rule").asString(), derived.path("asOf").asString(null),
                    derived.path("inferred").asBoolean(), applicable);
            return new Entry(Status.DERIVED, derivedValue(path, derived), evidence, basedOn,
                    decision, null, List.of(), rejections);
        }
        String gapReason = gap == null ? null : gap.path("reason").asString();
        if ("CONFIRM_DEFAULT".equals(gapReason)) {
            return new Entry(Status.DEFAULT, gap.path("defaultValue"), List.of(), List.of(), null,
                    gapReason, List.of(), rejections);
        }
        return empty(Status.ASK, gapReason, rejections);
    }

    private static Entry empty(Status status, String gapReason, List<Reason> rejections) {
        return new Entry(status, null, List.of(), List.of(), null, gapReason, List.of(), rejections);
    }

    private List<String> references(List<Evidence> evidence) {
        return evidence.stream().map(this::reference).distinct().toList();
    }

    private String reference(Evidence proof) {
        return ids.computeIfAbsent(proof, checked -> {
            String id = "F" + (ids.size() + 1);
            proofs.put(id, checked);
            var ref = new D01FactExtraction.Reference("source", checked.quote(), checked.startUtf16(), checked.endUtf16());
            facts.put(id, new D01FactExtraction.Fact(id, "案情原文", List.of(ref)));
            return id;
        });
    }

    private List<JsonNode> candidates(Map<String, Value> accepted) {
        return accepted.entrySet().stream().<JsonNode>map(row -> {
            var item = D01V3Gate.projection(row.getKey(), row.getValue());
            item.set("factIds", JSON.valueToTree(references(row.getValue().evidence())));
            return item;
        }).toList();
    }

    private ObjectNode relative(String path, Value value) {
        var rule = spec.resolve(path).field().rules().derive();
        var result = JSON.createObjectNode().put("code", path).put("value", value.value().asString())
                .put("origin", "DERIVED").put("rule", rule.rule()).put("inferred", true);
        result.set("basedOn", JSON.valueToTree(references(value.evidence())));
        return result;
    }

    private JsonNode derivedValue(String path, ObjectNode item) {
        var field = spec.resolve(path).field().definition();
        if (field.type() == CourtFieldType.AMOUNT) {
            // The existing projection preserves the computed scale, e.g. two places for the total.
            return JSON.getNodeFactory().numberNode(new BigDecimal(item.path("value").asString()));
        }
        return D01CourtContent.candidateValue(field, item);
    }

    private boolean rejectInactive(String path, Map<String, JsonNode> values, List<Rejection> rejections) {
        if (applies(path, values)) return false;
        rejections.add(new Rejection(path, Reason.FIELD_NOT_APPLICABLE));
        return true;
    }

    private boolean applies(String path, Map<String, JsonNode> values) {
        var target = spec.resolve(path);
        return D01CourtContent.applies(target.field().definition(), target.row(), key -> {
            var value = values.get(key);
            return value == null || !applies(key, values) ? MissingNode.getInstance() : value;
        });
    }

    private List<String> destinations(Entity entity, Map<String, Entry> entries) {
        return entries.entrySet().stream().filter(row -> {
            var item = row.getValue();
            if (item.status() != Status.EXTRACTED && item.status() != Status.DERIVED) return false;
            if (item.evidence().stream().anyMatch(ref -> entity.mentions().stream()
                    .anyMatch(new Mention(ref.startUtf16(), ref.endUtf16())::contains))) return true;
            var field = spec.resolve(row.getKey()).field().definition();
            String value = item.value().asString();
            // For shortened amount quotes, require an overlapping source mention with the same typed value.
            return switch (field.type()) {
                case AMOUNT -> entity.key().kind() == D01EntityScanner.Kind.AMOUNT
                        && TypeNormalizers.amount(value).equals(entity.key().value()) && overlaps(entity, item.evidence());
                case RATE -> entity.key().kind() == D01EntityScanner.Kind.RATE
                        && D01EntityScanner.rate(value).equals(entity.key().value()) && overlaps(entity, item.evidence());
                default -> false;
            };
        }).map(Map.Entry::getKey).toList();
    }

    private static boolean overlaps(Entity entity, List<Evidence> evidence) {
        return entity.mentions().stream().anyMatch(mention -> evidence.stream()
                .anyMatch(ref -> ref.startUtf16() < mention.endUtf16() && ref.endUtf16() > mention.startUtf16()));
    }
}

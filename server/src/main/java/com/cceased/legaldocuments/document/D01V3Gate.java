package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.D01FillClient.Batch;
import com.cceased.legaldocuments.document.D01FillClient.Entity;
import com.cceased.legaldocuments.document.D01FillClient.Item;
import com.cceased.legaldocuments.document.D01FillClient.Reason;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.ObjectNode;

/** Internal FILL validation, with one targeted repair and no task-layer side effects. */
final class D01V3Gate {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> RELATIVE = Set.of("借款当日", "借款当天", "当日", "当天");

    record Evidence(int startUtf16, int endUtf16, String quote) {
        @Override public String toString() { return "Evidence[" + startUtf16 + "," + endUtf16 + "]"; }
    }
    record Value(JsonNode value, List<Evidence> evidence, String anchor) {
        @Override public String toString() { return "Value[evidence=" + evidence.size() + "]"; }
    }
    record Rejection(String path, Reason reason) {}
    enum Stage { FILL, GATE, REPAIR, COMPLETION }
    record RejectionEvent(Rejection rejection, Stage stage, boolean repaired) {}
    record Unused(Entity evidence, List<String> candidatePaths, List<Entity> mentions) {
        Unused(Entity evidence, List<String> candidatePaths) { this(evidence, candidatePaths, List.of(evidence)); }
    }
    record Result(Map<String, Value> extracted, Map<String, Value> derived, Map<String, List<Value>> conflicts,
                  Map<String, String> defaults,
                  Set<String> ask, List<RejectionEvent> events, List<Entity> unused, int calls) {
        List<Rejection> rejections() { return events.stream().map(RejectionEvent::rejection).toList(); }
        Map<Reason, Integer> reasonCounts() { return countReasons(rejections()); }
    }

    static Map<Reason, Integer> countReasons(List<Rejection> rejections) {
        var counts = new EnumMap<Reason, Integer>(Reason.class);
        rejections.forEach(item -> counts.merge(item.reason(), 1, Integer::sum));
        return Map.copyOf(counts);
    }

    private record Pass(Map<String, Value> extracted, Map<String, Value> derived, Set<String> required,
                        Set<String> ask, Map<String, String> defaults, List<Rejection> rejections) {}
    private static final class Rejected extends RuntimeException {
        final Reason reason;
        Rejected(Reason reason) { super(reason.name(), null, false, false); this.reason = reason; }
    }

    private final D01FieldSpec spec;
    private final String source;
    private final QuoteLocator locator;
    private final Set<String> computed;

    private D01V3Gate(D01FieldSpec spec, String source, Set<String> computed) {
        this.spec = spec;
        this.source = source;
        this.computed = Set.copyOf(computed);
        locator = new QuoteLocator(source);
    }

    static Result run(String source, D01FieldSpec spec, D01FillClient client, int maximumCalls,
                      List<Unused> entities) {
        return run(source, spec, client, maximumCalls, entities, Set.of());
    }

    static Result run(String source, D01FieldSpec spec, D01FillClient client, int maximumCalls,
                      List<Unused> entities, Set<String> computed) {
        return new D01V3Gate(spec, source, computed).run(client, maximumCalls, entities);
    }

    private Result run(D01FillClient client, int maximumCalls, List<Unused> supplied) {
        var budget = new D01FillClient.CallBudget(maximumCalls);
        Batch initial = client.fill(source, spec, budget, computed);
        var proposals = new LinkedHashMap<String, Item>();
        initial.items().forEach(item -> proposals.put(item.path(), item));
        var history = new ArrayList<Rejection>();
        initial.issues().forEach(issue -> history.add(new Rejection(issue.path(), issue.reason())));
        int fillIssues = history.size();
        var entities = new ArrayList<Unused>();
        for (var item : supplied) {
            if (!verified(item.evidence()) || item.mentions().stream().anyMatch(ref -> !verified(ref))) {
                history.add(new Rejection("$ENTITY", Reason.INVALID_ENTITY));
            } else entities.add(item);
        }
        Pass pass = validate(proposals);
        history.addAll(pass.rejections());
        var conflicts = conflicts(initial, pass, history);
        var unused = unused(pass, entities);
        var repairPaths = new LinkedHashSet<>(pass.required());
        for (String path : pass.required()) {
            var item = proposals.get(path);
            var rule = spec.resolve(path).field().rules().derive();
            if (item != null && item.relative() != null && rule != null) {
                String anchor = item.relative().anchor();
                var dependency = spec.resolve(anchor);
                if (dependency != null && rule.dependsOn().contains(dependency.field().path())
                        && !pass.extracted().containsKey(anchor)) repairPaths.add(anchor);
            }
        }
        for (var item : unused) {
            item.candidatePaths().stream().filter(D01FillClient::modelField)
                    .filter(path -> spec.resolve(path) != null && !pass.extracted().containsKey(path)
                            && !pass.derived().containsKey(path))
                    .forEach(repairPaths::add);
        }
        repairPaths.removeAll(computed);
        repairPaths.removeAll(conflicts.keySet());
        int repairStart = history.size();
        var repairedPaths = new LinkedHashSet<String>();
        if (!repairPaths.isEmpty() || !unused.isEmpty()) {
            var reasons = new LinkedHashMap<String, List<String>>();
            for (var path : repairPaths) {
                var codes = history.stream().filter(item -> item.path().equals(path))
                        .map(item -> item.reason().name()).distinct().toList();
                if (!codes.isEmpty()) reasons.put(path, codes);
            }
            Batch repaired = client.repair(source, spec, repairPaths, unused.stream().map(Unused::evidence).toList(),
                    reasons, budget);
            repaired.issues().forEach(issue -> history.add(new Rejection(issue.path(), issue.reason())));
            if (repaired.items().stream().anyMatch(Item::found) || !repaired.competing().isEmpty()) {
                repaired.items().stream().filter(Item::found).forEach(item -> proposals.put(item.path(), item));
                var checked = validate(proposals);
                conflicts.putAll(conflicts(repaired, checked, history));
                if (conflicts.keySet().stream().anyMatch(proposals.keySet()::contains)) {
                    conflicts.keySet().forEach(proposals::remove);
                    checked = validate(proposals);
                }
                history.addAll(checked.rejections());
                for (var item : repaired.items()) {
                    if (checked.extracted().containsKey(item.path()) || checked.derived().containsKey(item.path())) {
                        repairedPaths.add(item.path());
                    }
                }
                return result(checked, conflicts, unused(checked, entities), history, budget,
                        fillIssues, repairStart, repairedPaths);
            }
        }
        return result(pass, conflicts, unused, history, budget, fillIssues, repairStart, repairedPaths);
    }

    private Map<String, List<Value>> conflicts(Batch batch, Pass pass, List<Rejection> history) {
        var competing = new LinkedHashMap<String, List<Value>>();
        for (var item : batch.competing()) {
            try {
                if (!applies(item.path(), pass.extracted())) throw fail(Reason.FIELD_NOT_APPLICABLE);
                var value = item.relative() == null ? literal(item, spec.resolve(item.path()).field())
                        : relative(item, pass.extracted());
                competing.computeIfAbsent(item.path(), ignored -> new ArrayList<>()).add(value);
            } catch (Rejected rejection) {
                history.add(new Rejection(item.path(), rejection.reason));
            }
        }
        competing.values().removeIf(values -> values.stream().map(Value::value).distinct().count() < 2);
        competing.replaceAll((path, values) -> List.copyOf(values));
        return competing;
    }

    private static Result result(Pass pass, Map<String, List<Value>> conflicts, List<Unused> unused,
                                 List<Rejection> history, D01FillClient.CallBudget budget,
                                 int fillIssues, int repairStart, Set<String> repairedPaths) {
        var events = new ArrayList<RejectionEvent>();
        for (int i = 0; i < history.size(); i++) {
            var stage = i < fillIssues ? Stage.FILL : i < repairStart ? Stage.GATE : Stage.REPAIR;
            var rejection = history.get(i);
            events.add(new RejectionEvent(rejection, stage, i < repairStart && repairedPaths.contains(rejection.path())));
        }
        return new Result(Map.copyOf(pass.extracted()), Map.copyOf(pass.derived()), Map.copyOf(conflicts),
                Map.copyOf(pass.defaults()), Set.copyOf(pass.ask()), List.copyOf(events),
                unused.stream().map(Unused::evidence).toList(), budget.used());
    }

    private boolean verified(Entity ref) {
        return ref.startUtf16() >= 0 && ref.endUtf16() > ref.startUtf16() && ref.endUtf16() <= source.length()
                && source.substring(ref.startUtf16(), ref.endUtf16()).equals(ref.quote());
    }

    private static List<Unused> unused(Pass pass, List<Unused> entities) {
        var spans = java.util.stream.Stream.concat(pass.extracted().values().stream(), pass.derived().values().stream())
                .flatMap(value -> value.evidence().stream()).toList();
        return entities.stream().filter(item -> item.mentions().stream().noneMatch(mention ->
                spans.stream().anyMatch(ref -> ref.startUtf16() <= mention.startUtf16()
                        && ref.endUtf16() >= mention.endUtf16()))).toList();
    }

    private Pass validate(Map<String, Item> proposals) {
        var extracted = new LinkedHashMap<String, Value>();
        var derived = new LinkedHashMap<String, Value>();
        var rejected = new ArrayList<Rejection>();
        for (var item : proposals.values()) {
            if (item.found() && item.relative() == null) {
                try {
                    extracted.put(item.path(), literal(item, spec.resolve(item.path()).field()));
                } catch (Rejected rejection) {
                    rejected.add(new Rejection(item.path(), rejection.reason));
                }
            }
        }
        var applicable = new LinkedHashMap<>(extracted);
        for (String path : extracted.keySet()) {
            if (!applies(path, extracted)) {
                applicable.remove(path);
                rejected.add(new Rejection(path, Reason.FIELD_NOT_APPLICABLE));
            }
        }
        for (var item : proposals.values()) {
            if (item.found() && item.relative() != null) {
                try {
                    derived.put(item.path(), relative(item, applicable));
                } catch (Rejected rejection) {
                    rejected.add(new Rejection(item.path(), rejection.reason));
                }
            }
        }
        return gaps(applicable, derived, rejected);
    }

    private Value literal(Item item, D01FieldSpec.Field binding) {
        CourtField field = binding.definition();
        if (item.parts() != null) {
            if (item.parts().isEmpty()) throw fail(Reason.INVALID_TYPE_VALUE);
            var evidence = parts(item.parts(), item.context());
            if (field.type() == CourtFieldType.MULTIPLE) return choice(item, binding, evidence);
            if (field.type() != CourtFieldType.TEXT || item.option() != null || item.options() != null) {
                throw fail(Reason.INVALID_TYPE_VALUE);
            }
            String value = evidence.stream().map(Evidence::quote).collect(java.util.stream.Collectors.joining("\n"));
            return checked(field, new Value(JSON.getNodeFactory().textNode(value), evidence, null), item.value());
        }
        var evidence = quote(item.quote(), item.context());
        if (field.type() == CourtFieldType.CHOICE || field.type() == CourtFieldType.MULTIPLE) {
            return choice(item, binding, List.of(evidence));
        }
        if (item.option() != null || item.options() != null) throw fail(Reason.INVALID_TYPE_VALUE);
        if (field.type() == CourtFieldType.AMOUNT && cutsAmount(evidence)) throw fail(Reason.AMOUNT_UNPARSEABLE);
        var value = D01CourtContent.candidateValue(field, JSON.createObjectNode().put("value", evidence.quote()));
        if (value == null) throw fail(switch (field.type()) {
            case AMOUNT -> Reason.AMOUNT_UNPARSEABLE;
            case DATE, PARTIAL_DATE -> Reason.DATE_UNPARSEABLE;
            default -> Reason.INVALID_TYPE_VALUE;
        });
        return checked(field, new Value(value, List.of(evidence), null), item.value());
    }

    private boolean cutsAmount(Evidence evidence) {
        int end = evidence.endUtf16();
        int next = end;
        while (next < source.length() && QuoteLocator.ignored(source.charAt(next))) next++;
        return D01CourtExcerpts.cutsDigits(source, evidence.startUtf16(), end - evidence.startUtf16())
                || TypeNormalizers.cutsChineseAmount(source, evidence.startUtf16(), end, next)
                || (Character.isDigit(source.charAt(end - 1)) && next < source.length()
                    && "万亿".indexOf(source.charAt(next)) >= 0);
    }

    private Value choice(Item item, D01FieldSpec.Field binding, List<Evidence> evidence) {
        var grounds = new LinkedHashSet<String>();
        for (var proof : evidence) {
            String grounded = canonicalOption(binding, proof.quote());
            // Stand-alone “是/否” cannot identify which question an excerpt answers.
            if (grounded == null || Set.of("是", "否", "有", "无").contains(D01FieldSpec.optionKey(proof.quote()))) {
                throw fail(Reason.EVIDENCE_FIELD_MISMATCH);
            }
            grounds.add(grounded);
        }
        var proposed = item.options() != null ? item.options()
                : item.option() == null ? List.copyOf(grounds) : List.of(item.option());
        var chosen = new LinkedHashSet<String>();
        for (String candidate : proposed) {
            String canonical = canonicalOption(binding, candidate);
            if (canonical == null || !chosen.add(canonical)) throw fail(Reason.OPTION_MISMATCH);
        }
        if (chosen.isEmpty() || (binding.definition().type() == CourtFieldType.CHOICE && chosen.size() != 1)) {
            throw fail(Reason.OPTION_MISMATCH);
        }
        if (!chosen.equals(grounds)) throw fail(Reason.EVIDENCE_FIELD_MISMATCH);
        var array = JSON.createArrayNode();
        chosen.forEach(array::add);
        boolean single = binding.definition().type() == CourtFieldType.CHOICE;
        JsonNode value = single ? array.get(0) : array;
        if (single && item.value() != null && !value.asString().equals(canonicalOption(binding, item.value()))) {
            throw fail(Reason.VALUE_MISMATCH);
        }
        return checked(binding.definition(), new Value(value, evidence, null), single ? null : item.value());
    }

    static String canonicalOption(D01FieldSpec.Field binding, String raw) {
        if (raw == null) return null;
        String key = D01FieldSpec.optionKey(raw);
        for (String option : binding.definition().options()) {
            if (D01FieldSpec.optionKey(option).equals(key) || binding.rules().aliases().getOrDefault(option, List.of())
                    .stream().map(D01FieldSpec::optionKey).anyMatch(key::equals)) return option;
        }
        return null;
    }

    private static Value checked(CourtField field, Value value, String proposed) {
        if (!D01CourtContent.validValue(field, value.value())) throw fail(Reason.INVALID_TYPE_VALUE);
        if (proposed != null) {
            var node = JSON.createObjectNode().put("value", proposed);
            var normalized = D01CourtContent.candidateValue(field, node);
            if (normalized == null || !normalized.equals(value.value())) throw fail(Reason.VALUE_MISMATCH);
        }
        return value;
    }

    private Value relative(Item item, Map<String, Value> extracted) {
        var target = spec.resolve(item.path());
        if (!applies(item.path(), extracted)) throw fail(Reason.FIELD_NOT_APPLICABLE);
        var anchor = spec.resolve(item.relative().anchor());
        var dependency = extracted.get(item.relative().anchor());
        var rule = target.field().rules().derive();
        if (anchor == null || dependency == null || anchor.field().definition().type() != CourtFieldType.DATE
                || target.field().definition().type() != CourtFieldType.DATE || rule == null || !rule.enabled()
                || !"PROVISION_ON_LOAN_DATE".equals(rule.rule()) || !rule.dependsOn().contains(anchor.field().path())) {
            throw fail(Reason.ANCHOR_UNRESOLVED);
        }
        var evidence = quote(item.relative().quote(), item.context());
        if (!RELATIVE.contains(D01FieldSpec.optionKey(evidence.quote()))) throw fail(Reason.ANCHOR_UNRESOLVED);
        var sources = new ArrayList<>(dependency.evidence());
        sources.add(evidence);
        return checked(target.field().definition(),
                new Value(dependency.value(), List.copyOf(sources), item.relative().anchor()), item.value());
    }

    private List<Evidence> parts(List<String> parts, String context) {
        var anchors = locator.find(context == null ? "" : context);
        if (anchors.size() != 1) throw fail(Reason.CONTEXT_NOT_UNIQUE);
        var evidence = new ArrayList<Evidence>();
        for (String part : parts) {
            if (part == null) throw fail(Reason.INVALID_TYPE_VALUE);
            var hits = locator.findWithin(part, anchors.getFirst()::contains);
            if (hits.isEmpty()) throw fail(Reason.PART_OUTSIDE_CONTEXT);
            if (hits.size() != 1) throw fail(Reason.QUOTE_AMBIGUOUS);
            evidence.add(evidence(hits.getFirst()));
        }
        return evidence;
    }

    private Evidence quote(String quote, String context) {
        var match = locator.locate(quote == null ? "" : quote, context == null ? "" : context);
        if (match.hit() == null) throw fail(switch (match.problem()) {
            case NOT_FOUND -> Reason.QUOTE_NOT_FOUND;
            case AMBIGUOUS -> Reason.QUOTE_AMBIGUOUS;
            case CONTEXT_NOT_UNIQUE -> Reason.CONTEXT_NOT_UNIQUE;
        });
        return evidence(match.hit());
    }

    private Evidence evidence(QuoteLocator.Hit hit) {
        return new Evidence(hit.start(), hit.end(), source.substring(hit.start(), hit.end()));
    }

    private boolean applies(String path, Map<String, Value> values) {
        var target = spec.resolve(path);
        var definition = target.field().definition();
        return D01CourtContent.applies(definition, target.row(), key -> {
            // Completion checks this condition again once the code-only parent has been calculated.
            if (computed.contains(key)) return JSON.getNodeFactory().textNode(definition.equalsValue());
            var parent = values.get(key);
            return parent == null || !applies(key, values) ? MissingNode.getInstance() : parent.value();
        });
    }

    private Pass gaps(Map<String, Value> extracted, Map<String, Value> derived, List<Rejection> rejected) {
        var required = new LinkedHashSet<String>();
        var ask = new LinkedHashSet<String>();
        var defaults = new LinkedHashMap<String, String>();
        var candidates = extracted.entrySet().stream().<JsonNode>map(entry -> projection(entry.getKey(), entry.getValue())).toList();
        var derivations = derived.entrySet().stream().map(entry -> JSON.createObjectNode().put("code", entry.getKey())
                .set("value", entry.getValue().value())).map(ObjectNode.class::cast).toList();
        for (var gap : D01CourtGaps.analyze(spec, candidates, derivations)) {
            String path = gap.path("path").asString();
            if (!D01FillClient.modelField(path)) continue;
            if ("REQUIRED_MISSING".equals(gap.path("reason").asString())) required.add(path);
            fallback(path, extracted, derived, ask, defaults);
        }
        for (var failure : rejected) {
            if (spec.resolve(failure.path()) != null) fallback(failure.path(), extracted, derived, ask, defaults);
        }
        for (var field : spec.fields()) {
            if (field.rules().ask() && !field.path().contains("*")) {
                fallback(field.path(), extracted, derived, ask, defaults);
            }
        }
        return new Pass(extracted, derived, required, ask, defaults, rejected);
    }

    private void fallback(String path, Map<String, Value> extracted, Map<String, Value> derived,
                          Set<String> ask, Map<String, String> defaults) {
        if (!D01FillClient.modelField(path) || extracted.containsKey(path) || derived.containsKey(path)
                || !applies(path, extracted)) return;
        var value = spec.resolve(path).field().rules().defaultValue();
        if (value != null && value.enabled()) defaults.put(path, value.value());
        else ask.add(path);
    }

    static ObjectNode projection(String path, Value value) {
        String suggestion = value.value().isArray()
                ? value.value().valueStream().map(JsonNode::asString).collect(java.util.stream.Collectors.joining("\n"))
                : value.value().asString();
        return JSON.createObjectNode().put("code", path).put("value", value.evidence().getFirst().quote())
                .put("suggestedValue", suggestion);
    }

    private static Rejected fail(Reason reason) { return new Rejected(reason); }
}

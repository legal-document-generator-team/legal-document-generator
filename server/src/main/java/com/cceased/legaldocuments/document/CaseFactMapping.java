package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.model.D01ModelClient;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.Field;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.ObjectNode;

/** Validates field suggestions against facts and projects the current review state. */
final class CaseFactMapping {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> DERIVED_ROLES = Set.of(D01Derivations.BORROWER, D01Derivations.LENDER);
    private static final Pattern ROW = Pattern.compile("\\.([0-9]+)\\.");
    private final TemplateConfiguration template;
    private final Map<String, CaseFactExtraction.Fact> facts;
    private final Map<String, CourtField> courtFields;
    private final Map<String, Field> fields = new LinkedHashMap<>();
    private final Map<String, Map<JsonNode, ObjectNode>> candidates = new LinkedHashMap<>();
    private final QuoteLocator locator;
    private final String source;
    private final D01FieldSpec spec;
    private final ArrayNode catalog = JSON.createArrayNode();

    CaseFactMapping(String source, TemplateConfiguration template, Map<String, CaseFactExtraction.Fact> facts) {
        this.source = source;
        this.template = template;
        this.facts = facts;
        locator = new QuoteLocator(source);
        courtFields = template.layout().courtForm() == null ? Map.of() : D01Derivations.fields(template);
        spec = courtFields.isEmpty() || template.versionNo() != 3 ? null : loadSpec(template);
        for (var field : courtFields.values()) {
            var item = catalog.addObject().put("path", field.path()).put("label", field.label())
                    .put("type", field.type().name());
            if (!field.options().isEmpty()) item.set("options", JSON.valueToTree(field.options()));
            if (field.when() != null) item.put("when", field.when()).put("equalsValue", field.equalsValue());
        }
        if (courtFields.isEmpty()) {
            for (var field : template.fields()) {
                fields.put(field.key(), field);
                var item = catalog.addObject().put("path", field.key())
                        .put("label", template.layout().headings().get(field.key()));
                if (field.hint() != null) item.put("hint", field.hint());
                if (field.group() != null) item.put("group", field.group());
                if (field.options() != null) item.set("options", JSON.valueToTree(field.options()));
            }
        }
    }

    private static D01FieldSpec loadSpec(TemplateConfiguration template) {
        try {
            return D01FieldSpec.load(template);
        } catch (IOException error) {
            throw new D01ModelClient.Failure("RESULT_VALIDATION_FAILED");
        } catch (D01FieldSpec.Failure error) {
            if ("TEMPLATE_DIGEST_MISMATCH".equals(error.code())) return null;
            throw new D01ModelClient.Failure(error.code());
        }
    }

    ArrayNode fields() {
        return catalog;
    }

    boolean accept(JsonNode mappings, Set<String> targets) {
        boolean valid = true;
        for (JsonNode suggestion : mappings) {
            String path = suggestion.path("path").asString("");
            var ids = suggestion.path("factIds").valueStream().map(id -> id.asString("")).distinct().toList();
            if (ids.isEmpty() || !facts.keySet().containsAll(ids) || ids.stream().noneMatch(targets::contains)) {
                valid = false;
                continue;
            }
            var field = courtFields.get(ROW.matcher(path).replaceFirst(".*."));
            var node = field == null ? contractCandidate(path, suggestion, ids)
                    : D01CourtExcerpts.mapped(List.of(suggestion), facts, source, template, spec).stream()
                            .findFirst().map(ObjectNode.class::cast).orElse(null);
            JsonNode value = node == null ? null : field == null
                    ? JSON.getNodeFactory().textNode(node.path("suggestedValue").asString(node.path("value").asString()))
                    : D01CourtContent.candidateValue(field, node);
            if (value == null || !roleSupported(path, node)) {
                valid = false;
                continue;
            }
            var existing = candidates.computeIfAbsent(path, ignored -> new LinkedHashMap<>()).putIfAbsent(value, node);
            if (existing != null) {
                var all = new LinkedHashSet<String>();
                existing.path("factIds").forEach(id -> all.add(id.asString()));
                all.addAll(ids);
                existing.set("factIds", JSON.valueToTree(all));
            }
        }
        return valid;
    }

    private ObjectNode contractCandidate(String path, JsonNode item, List<String> ids) {
        var field = fields.get(path);
        if (field == null) return null;
        var proof = ids.stream().flatMap(id -> facts.get(id).evidence().stream()).toList();
        var parts = item.path("parts").isArray()
                ? item.path("parts").valueStream().map(part -> part.asString("")).toList()
                : List.of(item.path("value").asString(""));
        if (parts.isEmpty()) return null;
        var pieces = new LinkedHashSet<String>();
        QuoteLocator.Hit first = null;
        for (String part : parts) {
            var matches = locator.findWithin(part, hit -> covers(hit, proof));
            if (matches.size() != 1) return null;
            var hit = matches.getFirst();
            String text = source.substring(hit.start(), hit.end());
            if (D01CourtExcerpts.cutsDigits(source, hit.start(), text.length())) return null;
            if (first == null) first = hit;
            pieces.add(text);
        }
        String value = String.join("\n", pieces);
        if (!DraftSections.validText(JSON.getNodeFactory().textNode(value))
                || (field.options() != null && !field.options().contains(value))) return null;
        var candidate = JSON.createObjectNode().put("code", path)
                .put("value", source.substring(first.start(), first.end()));
        if (pieces.size() > 1) {
            candidate.put("suggestedValue", value);
            candidate.set("parts", JSON.valueToTree(pieces));
        }
        candidate.set("factIds", JSON.valueToTree(ids));
        candidate.putObject("source").put("kind", "INPUT").put("startUtf16", first.start()).put("endUtf16", first.end());
        return candidate;
    }

    private boolean covers(QuoteLocator.Hit hit, List<CaseFactExtraction.Reference> proof) {
        int covered = hit.start();
        for (var ref : proof.stream().sorted(java.util.Comparator.comparingInt(
                CaseFactExtraction.Reference::startUtf16)).toList()) {
            if (ref.endUtf16() <= covered || ref.startUtf16() >= hit.end()) continue;
            if (ref.startUtf16() > covered && !source.substring(covered, ref.startUtf16()).isBlank()) return false;
            covered = ref.endUtf16();
            if (covered >= hit.end()) return true;
        }
        return false;
    }

    private boolean roleSupported(String path, ObjectNode candidate) {
        var roles = Map.of("parties.plaintiff.", "原告", "parties.defendant.", "被告",
                "parties.thirdParty.", "第三人", "parties.agents.", "代理人");
        for (var entry : roles.entrySet()) {
            if (!path.startsWith(entry.getKey())) continue;
            var range = candidate.path("source");
            int start = range.path("startUtf16").asInt();
            int end = range.path("endUtf16").asInt();
            String quote = source.substring(start, end);
            if (path.endsWith(".0.kind") && quote.startsWith("两人均为") && source.contains("原告")
                    && source.contains("被告") && (entry.getValue().equals("原告") || entry.getValue().equals("被告"))) {
                return true;
            }
            int begin = start;
            while (begin > 0 && "。！？；;\n".indexOf(source.charAt(begin - 1)) < 0) begin--;
            int finish = end;
            while (finish < source.length() && "。！？；;，,\n".indexOf(source.charAt(finish)) < 0) finish++;
            String left = source.substring(begin, start);
            String right = source.substring(end, finish);
            String nearest = roles.values().stream().filter(left::contains)
                    .max(java.util.Comparator.comparingInt(left::lastIndexOf)).orElse("");
            if (!nearest.isEmpty() && !nearest.equals(entry.getValue())) return false;
            if (nearest.equals(entry.getValue())) return true;
            return right.stripLeading().matches("^(?:[（(]\\s*|(?:系|是|为)\\s*)" + entry.getValue() + ".*");
        }
        return true;
    }

    void project(ObjectNode result, List<CaseFactExtraction.Fact> orderedFacts) {
        String narrative = DraftSections.narrativeKey(template);
        if (narrative != null) result.put("narrativePath", courtFields.isEmpty() ? narrative : "facts." + narrative);
        var accepted = new ArrayList<JsonNode>();
        var conflicts = result.putArray("fieldConflicts");
        var used = new LinkedHashSet<String>();
        var available = new LinkedHashMap<String, JsonNode>();
        candidates.forEach((path, choices) -> {
            if (choices.size() == 1) available.put(path, choices.keySet().iterator().next());
        });
        candidates.forEach((path, choices) -> {
            if (!applies(path, available, new LinkedHashSet<>())) return;
            if (choices.size() == 1) {
                accepted.add(choices.values().iterator().next());
            } else if (!DERIVED_ROLES.contains(path)) {
                conflicts.addObject().put("path", path).set("candidates", JSON.valueToTree(choices.values()));
                choices.values().forEach(node -> node.path("factIds").forEach(id -> used.add(id.asString())));
            }
        });
        var elements = result.putArray("elements");
        var courtPrefill = result.putArray("courtPrefillElements");
        if (courtFields.isEmpty()) {
            accepted.forEach(elements::add);
            var gaps = result.putArray("gaps");
            fields.values().stream().filter(Field::required).filter(field -> !candidates.containsKey(field.key()))
                    .forEach(field -> gaps.addObject().put("path", field.key()).put("reason", "REQUIRED_MISSING")
                            .put("label", template.layout().headings().get(field.key())));
        } else {
            Set<String> conflicted = new LinkedHashSet<>();
            conflicts.forEach(node -> conflicted.add(node.path("path").asString()));
            var derived = result.path("complete").asBoolean()
                    ? D01Derivations.derive(template, accepted, facts, source, spec, conflicted)
                    : List.<ObjectNode>of();
            accepted.stream().filter(node -> !DERIVED_ROLES.contains(node.path("code").asString()))
                    .forEach(courtPrefill::add);
            result.set("derivedElements", JSON.valueToTree(derived));
            var gaps = spec == null ? D01CourtGaps.analyze(template, accepted, derived)
                    : D01CourtGaps.analyze(spec, accepted, derived, conflicted);
            gaps.removeIf(node -> conflicted.contains(node.path("path").asString()));
            result.set("gaps", gaps);
            derived.forEach(node -> node.path("basedOn").forEach(id -> used.add(id.asString())));
        }
        for (var fields : List.of(elements, courtPrefill)) {
            fields.forEach(node -> node.path("factIds").forEach(id -> used.add(id.asString())));
        }
        result.set("unmappedFactIds", JSON.valueToTree(orderedFacts.stream().map(CaseFactExtraction.Fact::id)
                .filter(id -> !used.contains(id)).toList()));
    }

    private boolean applies(String path, Map<String, JsonNode> available, Set<String> visited) {
        if (!visited.add(path)) return false;
        var matcher = ROW.matcher(path);
        var field = courtFields.get(matcher.replaceFirst(".*."));
        if (field == null) return true;
        int index = matcher.reset().find() ? Integer.parseInt(matcher.group(1)) : -1;
        return D01CourtContent.applies(field, index, parent -> applies(parent, available, visited)
                ? available.getOrDefault(parent, MissingNode.getInstance()) : MissingNode.getInstance());
    }
}

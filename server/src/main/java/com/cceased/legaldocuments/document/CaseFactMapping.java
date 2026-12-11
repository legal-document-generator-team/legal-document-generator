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
    private final Map<String, ObjectNode> contractDerived = new LinkedHashMap<>();
    private final QuoteLocator locator;
    private final String source;
    private final D01FieldSpec spec;
    private final List<CourtPartyEvidence.Party> parties;
    private final ArrayNode catalog = JSON.createArrayNode();

    CaseFactMapping(String source, TemplateConfiguration template, Map<String, CaseFactExtraction.Fact> facts) {
        this.source = source;
        this.template = template;
        this.facts = facts;
        locator = new QuoteLocator(source);
        courtFields = template.layout().courtForm() == null ? Map.of() : D01Derivations.fields(template);
        parties = courtFields.isEmpty() ? List.of() : CourtPartyEvidence.find(source);
        spec = courtFields.isEmpty() || !Set.of(3, 5, 6, 7).contains(template.versionNo())
                ? null : loadSpec(template);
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
            var resolved = withConcretePartyPath(path, suggestion, ids);
            path = resolved.path("path").asString();
            var field = courtFields.get(ROW.matcher(path).replaceFirst(".*."));
            var node = field == null ? contractCandidate(path, resolved, ids)
                    : D01CourtExcerpts.mapped(List.of(resolved), facts, source, template, spec).stream()
                            .findFirst().map(ObjectNode.class::cast).orElse(null);
            JsonNode value = node == null ? null : field == null
                    ? JSON.getNodeFactory().textNode(node.path("suggestedValue").asString(node.path("value").asString()))
                    : D01CourtContent.candidateValue(field, node);
            if (value == null || !roleSupported(path, node)) {
                valid = false;
                continue;
            }
            add(path, value, node, ids);
        }
        return valid;
    }

    private void add(String path, JsonNode value, ObjectNode node, List<String> ids) {
        var existing = candidates.computeIfAbsent(path, ignored -> new LinkedHashMap<>()).putIfAbsent(value, node);
        if (existing != null) {
            var all = new LinkedHashSet<String>();
            existing.path("factIds").forEach(id -> all.add(id.asString()));
            all.addAll(ids);
            existing.set("factIds", JSON.valueToTree(all));
        }
    }

    private JsonNode withConcretePartyPath(String path, JsonNode item, List<String> ids) {
        if (!path.startsWith("parties.") || !path.contains(".*.")) return item;
        String[] components = path.split("\\.");
        if (components.length != 4) return item;
        var witnesses = ids.stream().flatMap(id -> facts.get(id).evidence().stream()).toList();
        var matching = parties.stream().filter(party -> party.group().equals(components[1])
                && witnesses.stream().anyMatch(ref -> ref.startUtf16() < party.end()
                    && party.start() < ref.endUtf16())).toList();
        if (matching.size() != 1) return item;
        return ((ObjectNode) item).deepCopy().put("path", matching.getFirst().path(components[3]));
    }

    List<CourtPartyEvidence.Party> parties() { return parties; }

    boolean isCourt() { return !courtFields.isEmpty(); }

    String explicitContractLabel(String quote) {
        String path = ContractFieldEvidence.match(template.documentType(), quote);
        return fields.containsKey(path) ? template.layout().headings().getOrDefault(path, path) : "";
    }

    boolean canRecoverCourt(String path, boolean exactPartyField) {
        return courtFields.containsKey(ROW.matcher(path).replaceFirst(".*."))
                && (exactPartyField || !candidates.containsKey(path));
    }

    void linkDetail(String id, CaseFactExtraction.Reference ref) {
        candidates.values().forEach(choices -> choices.values().forEach(candidate -> {
            var range = candidate.path("source");
            if (range.path("startUtf16").asInt() >= ref.startUtf16()
                    && range.path("endUtf16").asInt() <= ref.endUtf16()) {
                candidate.withArray("factIds").add(id);
            }
        }));
    }

    void explicitCourt(String path, CaseFactExtraction.Reference ref, String option, String id, boolean exactPartyField) {
        var field = courtFields.get(ROW.matcher(path).replaceFirst(".*."));
        if (field == null || (!exactPartyField && candidates.containsKey(path))) return;
        var candidate = JSON.createObjectNode().put("code", path).put("value", ref.quote());
        candidate.putArray("factIds").add(id);
        candidate.putObject("source").put("kind", "INPUT")
                .put("startUtf16", ref.startUtf16()).put("endUtf16", ref.endUtf16());
        if (!option.isEmpty()) candidate.put("suggestedValue", option);
        var value = D01CourtContent.candidateValue(field, candidate);
        if (value == null) return;
        if (field.type() == TemplateConfiguration.CourtFieldType.AMOUNT
                || field.type() == TemplateConfiguration.CourtFieldType.DATE) {
            candidate.put("suggestedValue", value.asString());
        }
        if (exactPartyField) {
            var current = candidates.get(path);
            if (current != null) current.entrySet().removeIf(entry -> {
                var range = entry.getValue().path("source");
                int start = range.path("startUtf16").asInt(), end = range.path("endUtf16").asInt();
                boolean contains = start <= ref.startUtf16() && ref.endUtf16() <= end;
                boolean contained = ref.startUtf16() <= start && end <= ref.endUtf16();
                return (contains || contained) && !entry.getKey().equals(value);
            });
        }
        add(path, value, candidate, List.of(id));
    }

    void recoverContract() {
        if (!courtFields.isEmpty()) return;
        if (Boolean.TRUE.equals(template.layout().originalContract())) {
            recoverOriginalContract();
            return;
        }
        var unmatched = new LinkedHashMap<String, List<CaseFactExtraction.Fact>>();
        for (var fact : facts.values()) {
            var paths = fact.evidence().stream().map(ref -> ContractFieldEvidence.match(template.documentType(), ref.quote()))
                    .filter(fields::containsKey).distinct().toList();
            if (paths.size() == 1) {
                unmatched.computeIfAbsent(paths.getFirst(), ignored -> new ArrayList<>()).add(fact);
            }
        }
        for (var entry : unmatched.entrySet()) {
            if (entry.getValue().size() > 1) {
                recoverContractParts(entry.getKey(), entry.getValue());
                continue;
            }
            var fact = entry.getValue().getFirst();
            if (fact.evidence().size() != 1) continue;
            String path = entry.getKey();
            var existing = candidates.get(path);
            if (existing != null) {
                existing.entrySet().removeIf(choice ->
                        ContractFieldEvidence.supplementary(template.documentType(), path, choice.getKey().asString())
                        || compositeWithSupplement(path, choice.getValue()));
                if (!existing.isEmpty()) continue;
                candidates.remove(path);
            }
            var item = JSON.createObjectNode().put("value", fact.evidence().getFirst().quote());
            var ids = List.of(fact.id());
            var candidate = contractCandidate(path, item, ids);
            if (candidate != null) add(path, candidate.path("value"), candidate, ids);
        }
    }

    private void recoverContractParts(String path, List<CaseFactExtraction.Fact> matched) {
        if (!"D09".equals(template.documentType())
                || (!"packaging".equals(path) && !"settlement".equals(path))
                || matched.stream().anyMatch(fact -> fact.evidence().size() != 1)) return;
        var pieces = matched.stream().map(fact -> fact.evidence().getFirst()).sorted(java.util.Comparator
                .comparingInt(CaseFactExtraction.Reference::startUtf16)).toList();
        if ("settlement".equals(path)) {
            if (pieces.size() != 2 || !OriginalContractEvidence.PREPAYMENT.matcher(pieces.getFirst().quote()).find()
                    || !OriginalContractEvidence.REMAINDER.matcher(pieces.getLast().quote()).find()) return;
        } else {
            long restrictions = pieces.stream().filter(piece -> piece.quote().matches("^(?:不得|禁止|不能)使用.*")).count();
            if (restrictions == 0 || pieces.size() - restrictions != 1) return;
        }
        for (int i = 1; i < pieces.size(); i++) {
            int previous = pieces.get(i - 1).endUtf16();
            int next = pieces.get(i).startUtf16();
            if (previous > next || ("packaging".equals(path)
                    && !source.substring(previous, next).matches("[\\s。；;，,]*"))) return;
        }
        var first = pieces.getFirst();
        var last = pieces.getLast();
        var existing = candidates.get(path);
        if (existing != null && existing.values().stream().anyMatch(candidate -> {
            var range = candidate.path("source");
            return range.path("startUtf16").asInt() < first.startUtf16()
                    || range.path("endUtf16").asInt() > last.endUtf16();
        })) return;
        var ids = matched.stream().map(CaseFactExtraction.Fact::id).toList();
        String combined = "settlement".equals(path) ? first.quote() + "\n" + last.quote()
                : source.substring(first.startUtf16(), last.endUtf16());
        var candidate = JSON.createObjectNode().put("code", path).put("value", first.quote())
                .put("suggestedValue", combined);
        var item = candidate.putArray("parts");
        pieces.forEach(piece -> item.add(piece.quote()));
        candidate.set("factIds", JSON.valueToTree(ids));
        candidate.putObject("source").put("kind", "INPUT").put("startUtf16", first.startUtf16())
                .put("endUtf16", first.endUtf16());
        candidates.remove(path);
        add(path, candidate.path("suggestedValue"), candidate, ids);
    }

    private void recoverOriginalContract() {
        var witnesses = facts.values().stream().flatMap(fact -> fact.evidence().stream()).toList();
        var supplemental = new java.util.TreeMap<Integer, Integer>();
        String narrative = template.layout().narrativeSection();
        OriginalContractEvidence.recover(template.documentType(), source, new OriginalContractEvidence.Output() {
            @Override
            public boolean supported(int start, int end) {
                return covers(new QuoteLocator.Hit(start, end), witnesses);
            }

            @Override
            public void text(String field, int start, int end) {
                if (!supported(start, end) || !fields.containsKey(field)) return;
                String quote = source.substring(start, end);
                var ids = evidenceIds(start, end);
                var candidate = JSON.createObjectNode().put("code", field).put("value", quote);
                candidate.set("factIds", JSON.valueToTree(ids));
                candidate.putObject("source").put("kind", "INPUT").put("startUtf16", start).put("endUtf16", end);
                candidates.remove(field);
                add(field, candidate.path("value"), candidate, ids);
            }

            @Override
            public void normalized(String field, String value, String rule, int... ranges) {
                var definition = fields.get(field);
                if (definition == null || !DraftSections.validText(JSON.getNodeFactory().textNode(value))
                        || (definition.options() != null && !definition.options().contains(value))) return;
                var ids = new LinkedHashSet<String>();
                for (int i = 0; i < ranges.length; i += 2) {
                    if (!supported(ranges[i], ranges[i + 1])) return;
                    ids.addAll(evidenceIds(ranges[i], ranges[i + 1]));
                }
                var candidate = JSON.createObjectNode().put("code", field).put("value", value)
                        .put("origin", "DERIVED").put("rule", rule);
                candidate.set("basedOn", JSON.valueToTree(ids));
                if (!field.equals(narrative)) candidates.remove(field);
                contractDerived.put(field, candidate);
            }

            @Override
            public void supplemental(int start, int end) {
                if (supported(start, end)) supplemental.put(start, end);
            }

            @Override
            public void omit(String field) {
                candidates.remove(field);
            }
        });
        if (narrative == null || supplemental.isEmpty()) return;
        var calculated = contractDerived.get(narrative);
        var ids = new LinkedHashSet<String>();
        var clauses = new LinkedHashSet<String>();
        if (calculated != null) {
            calculated.path("basedOn").forEach(id -> ids.add(id.asString()));
            clauses.add(calculated.path("value").asString());
        }
        var original = candidates.remove(narrative);
        if (original != null) {
            original.values().forEach(item -> {
                item.path("factIds").forEach(id -> ids.add(id.asString()));
                candidateParts(item).forEach(part -> addClause(clauses, part));
            });
        }
        supplemental.forEach((start, end) -> {
            ids.addAll(evidenceIds(start, end));
            addClause(clauses, source.substring(start, end));
        });
        String value = String.join("\n", clauses);
        if (DraftSections.validText(JSON.getNodeFactory().textNode(value))) {
            var proposal = JSON.createObjectNode().put("code", narrative).put("value", value).put("origin", "DERIVED")
                    .put("rule", calculated == null ? "CONTRACT_SUPPLEMENTAL_TERMS" : calculated.path("rule").asString());
            proposal.set("basedOn", JSON.valueToTree(ids));
            contractDerived.put(narrative, proposal);
        } else if (original != null) {
            candidates.put(narrative, original);
        }
    }

    private static void addClause(Set<String> clauses, String part) {
        String clause = part.strip().replaceFirst("[。；;]$", "");
        if (!clause.isEmpty() && clauses.stream().noneMatch(existing -> existing.contains(clause))) clauses.add(clause);
    }

    private static List<String> candidateParts(ObjectNode item) {
        return item.path("parts").isEmpty()
                ? List.of(item.path("value").asString())
                : item.path("parts").valueStream().map(JsonNode::asString).toList();
    }

    private List<String> evidenceIds(int start, int end) {
        return facts.values().stream().filter(fact -> fact.evidence().stream().anyMatch(ref ->
                ref.startUtf16() < end && start < ref.endUtf16())).map(CaseFactExtraction.Fact::id).toList();
    }

    private boolean compositeWithSupplement(String path, JsonNode candidate) {
        var parts = candidate.path("parts").valueStream().map(JsonNode::asString).toList();
        return parts.stream().anyMatch(part -> path.equals(ContractFieldEvidence.match(template.documentType(), part)))
                && parts.stream().anyMatch(part -> ContractFieldEvidence.supplementary(template.documentType(), path, part))
                && parts.stream().allMatch(part -> path.equals(ContractFieldEvidence.match(template.documentType(), part))
                        || ContractFieldEvidence.supplementary(template.documentType(), path, part));
    }

    void recoverEvidenceList(CaseFactExtraction.Reference ref, List<CaseFactExtraction.Reference> proof,
                             List<String> ids) {
        String path = "facts.evidenceList";
        if (!courtFields.containsKey(path)) return;
        var choices = candidates.get(path);
        if (choices != null) {
            if (choices.size() == 1 && choices.keySet().iterator().next().asString()
                    .replaceAll("[、，,；;\\r\\n]+|以及|和|及", "、")
                    .equals(ref.quote().replaceAll("[、，,；;\\r\\n]+|以及|和|及", "、"))) return;
            if (choices.values().stream().anyMatch(item -> {
                var range = item.path("source");
                return proof.stream().noneMatch(witness -> range.path("startUtf16").asInt() >= witness.startUtf16()
                        && range.path("endUtf16").asInt() <= witness.endUtf16());
            })) return;
            candidates.remove(path);
        }
        var candidate = JSON.createObjectNode().put("code", path).put("value", ref.quote());
        candidate.set("factIds", JSON.valueToTree(ids));
        candidate.putObject("source").put("kind", "INPUT").put("startUtf16", ref.startUtf16())
                .put("endUtf16", ref.endUtf16());
        var value = D01CourtContent.candidateValue(courtFields.get(path), candidate);
        if (value != null) add(path, value, candidate, ids);
    }

    private ObjectNode contractCandidate(String path, JsonNode item, List<String> ids) {
        var field = fields.get(path);
        if (field == null) return null;
        var proof = ids.stream().flatMap(id -> facts.get(id).evidence().stream()).toList();
        var parts = item.path("parts").isArray() && !item.path("parts").isEmpty()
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
            if (path.endsWith(".name")) {
                var knownName = parties.stream().filter(party -> party.path("name").equals(path)).findFirst();
                if (knownName.isPresent()) return start == knownName.get().start() && end == knownName.get().end();
                // Without a parsed name, a slice in the middle of an uninterrupted identity is unsafe.
                if (start > 0 && Character.isLetter(source.charAt(start - 1))
                        && !source.substring(0, start).endsWith(entry.getValue())) return false;
            }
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
            if (D01CourtContent.FACTS_STATEMENT.equals(path) && choices.size() > 1) {
                accepted.add(mergeNarrative(path, choices));
                return;
            }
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
            if (!contractDerived.isEmpty()) {
                result.set("derivedElements", JSON.valueToTree(contractDerived.values()));
                contractDerived.values().forEach(node -> node.path("basedOn").forEach(id -> used.add(id.asString())));
            }
            var gaps = result.putArray("gaps");
            fields.values().stream().filter(Field::required).filter(field -> !candidates.containsKey(field.key())
                            && !contractDerived.containsKey(field.key()))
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

    private ObjectNode mergeNarrative(String path, Map<JsonNode, ObjectNode> choices) {
        var ids = new LinkedHashSet<String>();
        var parts = new java.util.TreeMap<Integer, QuoteLocator.Hit>();
        for (var item : choices.values()) {
            var witnesses = new ArrayList<CaseFactExtraction.Reference>();
            item.path("factIds").forEach(id -> {
                ids.add(id.asString());
                witnesses.addAll(facts.get(id.asString()).evidence());
            });
            for (String part : item.path("suggestedValue").asString(item.path("value").asString()).split("\n")) {
                var hits = locator.findWithin(part, hit -> covers(hit, witnesses));
                if (hits.size() == 1) {
                    var hit = hits.getFirst();
                    parts.merge(hit.start(), hit, (a, b) -> a.end() >= b.end() ? a : b);
                }
            }
        }
        if (parts.isEmpty()) return choices.values().iterator().next();
        var excerpts = new ArrayList<String>();
        int start = -1, end = -1;
        for (var hit : parts.values()) {
            if (hit.start() > end && start >= 0) {
                excerpts.add(source.substring(start, end));
                start = -1;
            }
            if (start < 0) start = hit.start();
            end = Math.max(end, hit.end());
        }
        excerpts.add(source.substring(start, end));
        var first = parts.firstEntry().getValue();
        var candidate = JSON.createObjectNode().put("code", path)
                .put("value", source.substring(first.start(), first.end()))
                .put("suggestedValue", String.join("\n", excerpts));
        candidate.set("factIds", JSON.valueToTree(ids));
        candidate.putObject("source").put("kind", "INPUT")
                .put("startUtf16", first.start()).put("endUtf16", first.end());
        return candidate;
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

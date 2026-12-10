package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.model.D01ModelClient;
import com.cceased.legaldocuments.model.D01ModelClient.CourtPhase;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Comparator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Extracts evidence once, then maps the verified facts to the draft’s bound template. */
final class CaseFactExtraction {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int TARGET_CHARS = 2200;
    private static final int FACTS_PER_MAPPING = 32;
    private static final int MAX_RESULT_BYTES = 1_048_576;
    private static final Pattern ABSENT_INFORMATION = Pattern.compile("未载明|未写明|未提供|未说明|未提及|未提出");
    private static final Pattern LIST_SEPARATOR = Pattern.compile("[\\s、，,；;]+|以及|和|及");
    private static final Pattern UNRELATED_GOODS_PAYMENT = Pattern.compile(
            "^(?:账单[^。；]{0,32}打印[，,])?另(?:外)?一笔货款(?:为|是)[^。；]*[。；]?$");
    private static final Pattern MISSING_FROM_INPUT = Pattern.compile(
            "^(?:案情(?:材料)?|原文|材料|文本)(?:中)?(?:未|没有)(?:写明|注明|载明|提供|说明)[^。；]*[。；]?$");

    interface Exchange {
        JsonNode request(CourtPhase phase, ObjectNode request, ObjectNode checkpoint);
    }

    record Outcome(ObjectNode result, String failure) {}
    record Reference(String segmentId, String quote, int startUtf16, int endUtf16) {}
    record Fact(String id, String label, List<Reference> evidence) {}
    private record Segment(String id, String text, int offset) {}
    private record Citation(String label, Set<Reference> evidence) {}
    private enum RejectionReason { NOT_FOUND, AMBIGUOUS }
    private record Rejection(String segmentId, String label, RejectionReason reason) {}
    private record Verification(Reference reference, RejectionReason reason) {}
    private record CheckedFacts(Set<Rejection> rejected, Set<Citation> accepted) {
        boolean repairs(Rejection rejection) {
            return accepted.stream().anyMatch(citation -> citation.label().equals(rejection.label())
                    && citation.evidence().stream().anyMatch(ref -> ref.segmentId().equals(rejection.segmentId())));
        }
    }

    private final String source;
    private final Map<String, Segment> segments;
    private final long revision;
    private final int segmentLimit;
    private CaseFactMapping mapping;
    private String documentType;
    private final Set<String> pendingFactIds = new LinkedHashSet<>();
    private final Map<String, Fact> facts = new LinkedHashMap<>();
    private final Set<Citation> cited = new LinkedHashSet<>();
    private final Map<String, String> coverage = new LinkedHashMap<>();


    private CaseFactExtraction(String source, long revision, int modelInputLimit) {
        this.source = source;
        this.revision = revision;
        this.segmentLimit = Math.max(1, Math.min(TARGET_CHARS, modelInputLimit / 4));
        this.segments = segments(source, segmentLimit);
        segments.keySet().forEach(id -> coverage.put(id, "PENDING"));
    }

    static Outcome run(String source, long revision, TemplateConfiguration template, Exchange exchange) {
        return run(source, revision, template, 12_000, exchange);
    }

    static Outcome run(String source, long revision, TemplateConfiguration template, int modelInputLimit, Exchange exchange) {
        return new CaseFactExtraction(source, revision, modelInputLimit).run(template, exchange);
    }

    private Outcome run(TemplateConfiguration template, Exchange exchange) {
        try {
            mapping = new CaseFactMapping(source, template, facts);
            documentType = template.documentType();
            if (mapping.isCourt()) {
                segments.values().stream().filter(segment -> excludedCourtClause(segment.text()))
                        .forEach(segment -> coverage.put(segment.id(), "NO_FACTS"));
            }
        } catch (D01ModelClient.Failure error) {
            return new Outcome(JSON.createObjectNode().put("sourceRevision", revision).put("complete", false)
                    .set("elements", JSON.createArrayNode()), error.getMessage());
        }
        String failure = null;
        try {
            for (var batch : batches()) {
                Set<Rejection> rejected = Set.of();
                try {
                    var extracted = exchange.request(CourtPhase.EXTRACT, sourcePayload(batch), snapshot());
                    rejected = recordFacts(requiredArray(extracted, "facts"), batch, false).rejected();
                } catch (D01ModelClient.Failure error) {
                    if (!recoverable(error)) throw error;
                }
                try {
                    rejected = audit(batch, rejected, exchange);
                } catch (D01ModelClient.Failure error) {
                    if (!recoverable(error)) throw error;
                }
                var pending = batch.stream().filter(id -> "PENDING".equals(coverage.get(id))).toList();
                if (!pending.isEmpty()) {
                    try {
                        audit(pending, rejected.stream().filter(item -> pending.contains(item.segmentId()))
                                .collect(Collectors.toSet()), exchange);
                    } catch (D01ModelClient.Failure error) {
                        if (!recoverable(error)) throw error;
                        failure = error.getMessage();
                    }
                }
            }
            recoverExplicitFacts();
            recoverIdentityCoverage();
            var ids = List.copyOf(facts.keySet());
            for (int start = 0; start < ids.size(); start += FACTS_PER_MAPPING) {
                var targets = ids.subList(start, Math.min(start + FACTS_PER_MAPPING, ids.size()));
                try {
                    if (map(targets, exchange, false)) continue;
                } catch (D01ModelClient.Failure error) {
                    if (!recoverable(error)) throw error;
                }
                try {
                    map(targets, exchange, true);
                } catch (D01ModelClient.Failure error) {
                    if (!recoverable(error)) throw error;
                    failure = error.getMessage();
                }
            }
        } catch (D01ModelClient.Failure error) {
            failure = error.getMessage();
        }
        recoverExplicitFields();
        recoverFactDetails();
        boolean complete = failure == null && !coverage.containsValue("PENDING") && pendingFactIds.isEmpty();
        ObjectNode result;
        try {
            result = snapshot(complete);
        } catch (D01ModelClient.Failure error) {
            return new Outcome(null, error.getMessage());
        }
        return new Outcome(result, complete ? null : failure == null ? "INCOMPLETE_COVERAGE" : failure);
    }

    private void recoverExplicitFacts() {
        for (var segment : segments.values()) {
            if (!"NO_FACTS".equals(coverage.get(segment.id()))) continue;
            String quote = segment.text().strip();
            String label = mapping.isCourt()
                    ? CourtTypedEvidence.directlyTransferredLoan(quote) ? "银行转账交付借款"
                      : CourtFactDetails.directlySubmittedDocument(quote) ? "提交的证据" : ""
                    : mapping.explicitContractLabel(quote);
            if (label.isEmpty()) continue;
            int start = segment.offset() + segment.text().indexOf(quote);
            var ref = new Reference(segment.id(), quote, start, start + quote.length());
            String id = "f" + (facts.size() + 1);
            facts.put(id, new Fact(id, label, List.of(ref)));
            pendingFactIds.add(id);
            coverage.put(segment.id(), "FACTS");
        }
    }

    private void recoverIdentityCoverage() {
        if (!mapping.isCourt()) return;
        var verified = facts.values().stream().flatMap(fact -> fact.evidence().stream()).toList();
        for (var segment : segments.values()) {
            if (!"PENDING".equals(coverage.get(segment.id()))) continue;
            int start = segment.offset();
            int end = start + segment.text().length();
            var parties = mapping.parties().stream().filter(party -> start <= party.start() && party.end() <= end)
                    .sorted(Comparator.comparingInt(CourtPartyEvidence.Party::start)).toList();
            if (parties.isEmpty() || parties.stream().anyMatch(party -> verified.stream().noneMatch(ref ->
                    ref.startUtf16() <= party.start() && party.end() <= ref.endUtf16()))) continue;
            var remainder = new StringBuilder();
            int covered = start;
            for (var party : parties) {
                if (party.start() < covered) continue;
                remainder.append(source, covered, party.start());
                covered = party.end();
            }
            remainder.append(source, covered, end);
            // This narrowly covers declarations containing only verified names, labels, and separators.
            if (remainder.toString().matches("(?:原告|被告|第三人|代理人|诉讼代理人|[\\s\\p{Z}：:。；;，,、与和及])+")) {
                coverage.put(segment.id(), "FACTS");
            }
        }
    }

    private boolean map(List<String> targets, Exchange exchange, boolean finalAttempt) {
        var request = JSON.createObjectNode();
        request.set("facts", JSON.valueToTree(targets.stream().map(facts::get).toList()));
        request.set("targetFactIds", JSON.valueToTree(targets));
        request.set("fields", mapping.fields());
        if (finalAttempt) request.put("retry", true);
        var response = exchange.request(CourtPhase.MAP, request, snapshot());
        if (!mapping.accept(requiredArray(response, "mappings"), Set.copyOf(targets)) && !finalAttempt) return false;
        pendingFactIds.removeAll(targets);
        return true;
    }

    private void recoverExplicitFields() {
        mapping.recoverContract();
        for (var party : mapping.parties()) {
            retainCourtField(party.path("name"), party.start(), party.end(), "", true);
            var address = CourtPartyEvidence.domicile(source, party);
            if (address != null) retainCourtField(party.path("domicile"), address.start(), address.end(), "", true);
        }
        if (!mapping.isCourt()) return;
        var byPath = CourtTypedEvidence.find(source, mapping.parties()).stream()
                .collect(Collectors.groupingBy(CourtTypedEvidence.Cue::path, LinkedHashMap::new, Collectors.toList()));
        for (var entry : byPath.entrySet()) {
            var cues = entry.getValue();
            // Multiple different assertions must be matched with their roles and dates by the model.
            if (cues.size() != 1) continue;
            var cue = cues.getFirst();
            if ("facts.evidenceList".equals(cue.path())) recoverEvidenceList(cue);
            else retainCourtField(cue.path(), cue.start(), cue.end(), cue.option(), false);
        }
    }

    private void recoverEvidenceList(CourtTypedEvidence.Cue cue) {
        var relevant = facts.values().stream().filter(fact -> fact.evidence().stream().anyMatch(ref ->
                ref.startUtf16() < cue.end() && cue.start() < ref.endUtf16())).toList();
        var proof = relevant.stream().flatMap(fact -> fact.evidence().stream())
                .filter(ref -> ref.startUtf16() < cue.end() && cue.start() < ref.endUtf16())
                .sorted(Comparator.comparingInt(Reference::startUtf16)).toList();
        int covered = cue.start();
        String segmentId = null;
        for (var ref : proof) {
            if (ref.endUtf16() <= covered) continue;
            if (ref.startUtf16() > covered
                    && !LIST_SEPARATOR.matcher(source.substring(covered, ref.startUtf16())).matches()) return;
            if (segmentId == null) segmentId = ref.segmentId();
            if (!segmentId.equals(ref.segmentId())) return;
            covered = ref.endUtf16();
            if (covered >= cue.end()) break;
        }
        if (covered < cue.end()) return;
        var list = new Reference(segmentId, source.substring(cue.start(), cue.end()), cue.start(), cue.end());
        mapping.recoverEvidenceList(list, proof, relevant.stream().map(Fact::id).toList());
    }

    private void retainCourtField(String path, int start, int end, String option, boolean exactPartyField) {
        if (!mapping.canRecoverCourt(path, exactPartyField)) return;
        var segment = segments.values().stream().filter(value -> value.offset() <= start
                && end <= value.offset() + value.text().length()).findFirst().orElse(null);
        if (segment == null) return;
        var evidence = new Reference(segment.id(), source.substring(start, end), start, end);
        var id = facts.values().stream().filter(fact -> fact.evidence().stream().anyMatch(ref ->
                ref.startUtf16() <= start && end <= ref.endUtf16())).map(Fact::id).findFirst().orElse(null);
        if (id != null) {
            mapping.explicitCourt(path, evidence, option, id, exactPartyField);
        }
    }

    private void recoverFactDetails() {
        if (!mapping.isCourt()) return;
        var original = List.copyOf(facts.values());
        var grouped = new LinkedHashMap<CourtFactDetails.Detail, Reference>();
        for (var group : CourtFactDetails.groups(source, mapping.parties())) {
            int start = group.stream().mapToInt(CourtFactDetails.Detail::start).min().orElseThrow();
            int end = group.stream().mapToInt(CourtFactDetails.Detail::end).max().orElseThrow();
            original.stream().flatMap(fact -> fact.evidence().stream())
                    .filter(ref -> ref.startUtf16() <= start && end <= ref.endUtf16()).findFirst()
                    .ifPresent(ref -> group.stream().filter(detail -> grouped.keySet().stream().noneMatch(existing ->
                            existing.start() == detail.start() && existing.end() == detail.end()))
                            .forEach(detail -> grouped.put(detail, ref)));
        }
        if (grouped.isEmpty()) return;
        var claimed = new LinkedHashMap<String, CourtFactDetails.Detail>();
        var found = new LinkedHashSet<CourtFactDetails.Detail>();
        for (var detail : grouped.keySet()) {
            if (matchDetail(detail, original, claimed, new LinkedHashSet<>())) found.add(detail);
        }
        grouped.forEach((detail, witness) -> {
            if (found.contains(detail)) return;
            String id = "f" + (facts.size() + 1);
            var ref = new Reference(witness.segmentId(), source.substring(detail.start(), detail.end()),
                    detail.start(), detail.end());
            facts.put(id, new Fact(id, detail.label(), List.of(ref)));
            mapping.linkDetail(id, ref);
        });
    }

    private static boolean matchDetail(CourtFactDetails.Detail detail, List<Fact> facts,
                                       Map<String, CourtFactDetails.Detail> claimed, Set<String> seen) {
        for (var fact : facts) {
            if (fact.evidence().stream().noneMatch(ref -> ref.startUtf16() <= detail.start()
                    && detail.end() <= ref.endUtf16()) || !seen.add(fact.id())) continue;
            var previous = claimed.get(fact.id());
            if (previous != null && !matchDetail(previous, facts, claimed, seen)) continue;
            claimed.put(fact.id(), detail);
            return true;
        }
        return false;
    }

    private static boolean recoverable(D01ModelClient.Failure error) {
        return Set.of("MODEL_RESPONSE_TRUNCATED", "RESULT_VALIDATION_FAILED").contains(error.getMessage());
    }

    private Set<Rejection> audit(List<String> targets, Set<Rejection> rejected, Exchange exchange) {
        var payload = sourcePayload(targets);
        var present = new LinkedHashSet<String>();
        payload.path("segments").forEach(segment -> present.add(segment.path("id").asString()));
        payload.set("facts", JSON.valueToTree(facts.values().stream()
                .filter(fact -> fact.evidence().stream().anyMatch(ref -> present.contains(ref.segmentId())))
                .map(fact -> Map.of("id", fact.id(), "label", fact.label(), "evidence", fact.evidence().stream()
                        .filter(ref -> present.contains(ref.segmentId()))
                        .map(ref -> Map.of("segmentId", ref.segmentId(), "quote", ref.quote())).toList()))
                .toList()));
        var anchors = payload.putArray("sourceMentions");
        for (String id : targets) {
            var segment = segments.get(id);
            for (var entity : D01EntityScanner.scan(segment.text())) {
                for (var mention : entity.mentions()) {
                    if (anchors.size() >= 64) break;
                    anchors.addObject().put("segmentId", id).put("kind", entity.key().kind().name())
                            .put("quote", segment.text().substring(mention.startUtf16(), mention.endUtf16()));
                }
            }
        }
        if (!rejected.isEmpty()) {
            payload.set("rejected", JSON.valueToTree(rejected));
            payload.set("repairSegmentIds", JSON.valueToTree(rejected.stream().map(Rejection::segmentId).distinct().toList()));
        }
        var response = exchange.request(CourtPhase.AUDIT, payload, snapshot());
        var checked = recordFacts(requiredArray(response, "facts"), targets, true);
        var unresolved = new LinkedHashSet<>(checked.rejected());
        rejected.stream().filter(item -> !checked.repairs(item)).forEach(unresolved::add);
        var invalid = unresolved.stream().map(Rejection::segmentId).collect(Collectors.toSet());
        recordCoverage(requiredArray(response, "coverage"), targets, invalid);
        return unresolved;
    }

    private ObjectNode snapshot() {
        return snapshot(false);
    }

    private ObjectNode snapshot(boolean complete) {
        var result = JSON.createObjectNode().put("sourceRevision", revision).put("complete", complete);
        var progress = result.putArray("coverage");
        for (var segment : segments.values()) {
            progress.addObject().put("segmentId", segment.id()).put("status", coverage.get(segment.id()))
                    .put("startUtf16", segment.offset()).put("endUtf16", segment.offset() + segment.text().length());
        }
        var ordered = facts.values().stream()
                .sorted(Comparator.comparingInt(fact -> fact.evidence().getFirst().startUtf16())).toList();
        result.set("sourceFacts", JSON.valueToTree(ordered));
        result.set("pendingFactIds", JSON.valueToTree(pendingFactIds));
        mapping.project(result, ordered);
        if (JSON.writeValueAsBytes(result).length > MAX_RESULT_BYTES) {
            throw new D01ModelClient.Failure("RESULT_VALIDATION_FAILED");
        }
        return result;
    }

    private ObjectNode sourcePayload(List<String> targets) {
        var payload = JSON.createObjectNode().put("documentType", documentType);
        var original = payload.putArray("segments");
        var ids = List.copyOf(segments.keySet());
        for (int i = Math.max(0, ids.indexOf(targets.getFirst()) - 1);
                i <= Math.min(ids.size() - 1, ids.indexOf(targets.getLast()) + 1); i++) {
            var segment = segments.get(ids.get(i));
            if (mapping.isCourt() && excludedCourtClause(segment.text())) continue;
            original.addObject().put("id", segment.id()).put("text", segment.text());
        }
        payload.set("targetSegmentIds", JSON.valueToTree(targets));
        return payload;
    }

    private CheckedFacts recordFacts(JsonNode output, List<String> targets, boolean audited) {
        var rejected = new LinkedHashSet<Rejection>();
        var accepted = new LinkedHashSet<Citation>();
        for (var item : output) {
            var references = item.path("evidence");
            var citedSegments = references.valueStream().map(reference -> reference.path("segmentId").asString(""))
                    .filter(segments::containsKey).distinct().toList();
            // A citation with no usable segment has to be repaired within the current targets.
            var targeted = citedSegments.isEmpty() ? targets : citedSegments.stream().filter(targets::contains).toList();
            if (targeted.isEmpty()) continue;
            var evidence = new LinkedHashSet<Reference>();
            var issues = new LinkedHashSet<RejectionReason>();
            for (var reference : references) {
                var verified = verify(reference, audited);
                if (verified.reference() != null) evidence.add(verified.reference());
                else issues.add(verified.reason());
            }
            if (evidence.isEmpty() && issues.isEmpty()) issues.add(RejectionReason.NOT_FOUND);
            String label = item.path("label").asString("").strip();
            if (label.isEmpty() || label.length() > 160) {
                label = "";
                issues.add(RejectionReason.NOT_FOUND);
            }
            if (!issues.isEmpty()) {
                for (String segmentId : targeted) {
                    for (var issue : issues) rejected.add(new Rejection(segmentId, label, issue));
                }
                continue;
            }
            if (ABSENT_INFORMATION.matcher(label).find()
                    && evidence.stream().noneMatch(ref -> ABSENT_INFORMATION.matcher(ref.quote()).find())) continue;
            if (mapping.isCourt() && evidence.stream().allMatch(ref -> excludedCourtClause(
                    segments.get(ref.segmentId()).text()))) continue;
            String key = label;
            if (mapping.isCourt() && (label.contains("身份") || label.contains("自然人"))
                    && evidence.stream().allMatch(ref -> ref.quote().contains("均为自然人"))) {
                key = "当事人均为自然人";
            } else if (mapping.isCourt() && evidence.size() == 1) {
                String quote = evidence.getFirst().quote();
                if (CourtFactDetails.isSingleQuotedAssertion(quote)) key = quote;
            }
            var spans = Set.copyOf(evidence);
            accepted.add(new Citation(label, spans));
            if (!cited.add(new Citation(key, spans))) continue;
            String id = "f" + (facts.size() + 1);
            facts.put(id, new Fact(id, label, List.copyOf(evidence)));
            pendingFactIds.add(id);
            for (var reference : evidence) {
                if ("NO_FACTS".equals(coverage.get(reference.segmentId()))) {
                    coverage.put(reference.segmentId(), "PENDING");
                }
            }
        }
        return new CheckedFacts(rejected, accepted);
    }

    private static boolean excludedCourtClause(String source) {
        String text = source.strip();
        return UNRELATED_GOODS_PAYMENT.matcher(text).matches() || MISSING_FROM_INPUT.matcher(text).matches();
    }

    private Verification verify(JsonNode reference, boolean audited) {
        var segment = segments.get(reference.path("segmentId").asString(""));
        String quote = reference.path("quote").asString("");
        if (segment == null) return new Verification(null, RejectionReason.NOT_FOUND);
        String text = segment.text();
        var locator = new QuoteLocator(text);
        String context = reference.path("context").asString("");
        var located = audited ? locator.locate(quote, context) : locator.locateStrict(quote, context);
        if (located.hit() == null) return new Verification(null,
                located.problem() == QuoteLocator.Problem.NOT_FOUND ? RejectionReason.NOT_FOUND : RejectionReason.AMBIGUOUS);
        var hit = located.hit();
        return new Verification(new Reference(segment.id(), text.substring(hit.start(), hit.end()),
                segment.offset() + hit.start(), segment.offset() + hit.end()), null);
    }

    private void recordCoverage(JsonNode output, List<String> targets, Set<String> invalid) {
        targets.forEach(id -> coverage.put(id, "PENDING"));
        var counts = new LinkedHashMap<String, Integer>();
        for (var result : output) {
            String id = result.path("segmentId").asString("");
            if (!targets.contains(id)) continue;
            int count = counts.merge(id, 1, Integer::sum);
            boolean hasEvidence = facts.values().stream().anyMatch(fact ->
                    fact.evidence().stream().anyMatch(reference -> reference.segmentId().equals(id)));
            String status = result.path("status").asString("");
            if (count == 1 && !invalid.contains(id)
                    && ((hasEvidence && "FACTS".equals(status)) || (!hasEvidence && "NO_FACTS".equals(status)))) {
                coverage.put(id, status);
            } else {
                coverage.put(id, "PENDING");
            }
        }
    }

    private List<List<String>> batches() {
        var batches = new ArrayList<List<String>>();
        var current = new ArrayList<String>();
        int length = 0;
        for (var segment : segments.values()) {
            if (mapping.isCourt() && excludedCourtClause(segment.text())) continue;
            if (!current.isEmpty() && (length + segment.text().length() > segmentLimit || current.size() >= 12)) {
                batches.add(List.copyOf(current));
                current.clear();
                length = 0;
            }
            current.add(segment.id());
            length += segment.text().length();
        }
        if (!current.isEmpty()) batches.add(List.copyOf(current));
        return batches;
    }

    private static Map<String, Segment> segments(String input, int limit) {
        var result = new LinkedHashMap<String, Segment>();
        int start = 0;
        for (int at = 0; at < input.length(); at++) {
            char character = input.charAt(at);
            if ("。！？；;\n".indexOf(character) >= 0 || (at - start + 1 >= limit
                    && !Character.isHighSurrogate(character))) {
                addSegment(result, input, start, at + 1);
                start = at + 1;
            }
        }
        addSegment(result, input, start, input.length());
        return result;
    }

    private static void addSegment(Map<String, Segment> result, String input, int start, int end) {
        String text = input.substring(start, end);
        if (text.isBlank()) return;
        String id = "s" + (result.size() + 1);
        result.put(id, new Segment(id, text, start));
    }

    private static JsonNode requiredArray(JsonNode output, String key) {
        if (output == null || !output.path(key).isArray()) {
            throw new D01ModelClient.Failure("RESULT_VALIDATION_FAILED");
        }
        return output.path(key);
    }
}

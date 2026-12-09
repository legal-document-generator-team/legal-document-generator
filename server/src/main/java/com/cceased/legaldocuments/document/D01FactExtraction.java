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
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Extracts and audits source facts before providing any court template information to the model. */
final class D01FactExtraction {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int TARGET_CHARS = 2200;
    private static final int FACTS_PER_MAPPING = 40;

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
    private final Map<String, Fact> facts = new LinkedHashMap<>();
    private final Set<Citation> cited = new LinkedHashSet<>();
    private final Map<String, String> coverage = new LinkedHashMap<>();
    private final List<JsonNode> mappings = new ArrayList<>();

    private D01FactExtraction(String source, long revision) {
        this.source = source;
        this.revision = revision;
        this.segments = segments(source);
        segments.keySet().forEach(id -> coverage.put(id, "PENDING"));
    }

    static Outcome run(String source, long revision, TemplateConfiguration template, Exchange exchange) {
        return new D01FactExtraction(source, revision).run(template, exchange);
    }

    private Outcome run(TemplateConfiguration template, Exchange exchange) {
        var batches = batches();
        try {
            var extractRejections = new LinkedHashMap<List<String>, Set<Rejection>>();
            for (var batch : batches) {
                var payload = sourcePayload(batch);
                var extracted = exchange.request(CourtPhase.EXTRACT, payload, snapshot());
                // Keep v1's first pass literal. Its existing audit handles lossy matches and repair.
                extractRejections.put(batch, recordFacts(requiredArray(extracted, "facts"), batch, false).rejected());
            }
            var repair = new LinkedHashSet<Rejection>();
            for (var batch : batches) {
                var rejected = extractRejections.get(batch);
                var retried = rejected.stream().map(Rejection::segmentId).collect(Collectors.toSet());
                // The normal audit also repairs failed extracts, so those targets get no extra attempt.
                audit(batch, rejected, exchange).stream()
                        .filter(item -> !retried.contains(item.segmentId())).forEach(repair::add);
            }
            if (!repair.isEmpty()) {
                var targets = repair.stream().map(Rejection::segmentId).distinct().toList();
                audit(targets, repair, exchange);
            }
            if (coverage.containsValue("PENDING")) return incomplete("INCOMPLETE_COVERAGE");
            var ids = List.copyOf(facts.keySet());
            for (int start = 0; start < ids.size(); start += FACTS_PER_MAPPING) {
                var targets = ids.subList(start, Math.min(start + FACTS_PER_MAPPING, ids.size()));
                var payload = JSON.createObjectNode();
                payload.set("facts", JSON.valueToTree(facts.values()));
                payload.set("targetFactIds", JSON.valueToTree(targets));
                payload.set("fields", JSON.valueToTree(D01CourtContent.extractionFields(template)));
                var mapped = exchange.request(CourtPhase.MAP, payload, snapshot());
                for (var mapping : requiredArray(mapped, "mappings")) {
                    var idsNode = mapping.path("factIds");
                    if (idsNode.isArray() && idsNode.valueStream().anyMatch(id -> targets.contains(id.asString("")))) {
                        mappings.add(mapping);
                    }
                }
            }
            var result = snapshot();
            var candidates = D01CourtExcerpts.mapped(mappings, facts, source, template);
            var derived = D01Derivations.derive(template, candidates, facts, source);
            if (!derived.isEmpty()) result.set("derivedElements", JSON.valueToTree(derived));
            var extracted = candidates.stream().filter(candidate -> {
                String path = candidate.path("code").asString("");
                return !D01Derivations.LENDER.equals(path) && !D01Derivations.BORROWER.equals(path);
            }).toList();
            var gaps = D01CourtGaps.analyze(template, extracted, derived);
            if (!gaps.isEmpty()) result.set("gaps", gaps);
            for (var candidate : extracted) {
                String path = candidate.path("code").asString("");
                result.withArray(path.startsWith("facts.") && !candidate.has("suggestedValue")
                        ? "elements" : "courtPrefillElements").add(candidate);
            }
            result.put("complete", true);
            return new Outcome(result, null);
        } catch (D01ModelClient.Failure failure) {
            return incomplete(failure.getMessage());
        }
    }

    private Set<Rejection> audit(List<String> targets, Set<Rejection> rejected, Exchange exchange) {
        var payload = sourcePayload(targets);
        payload.set("facts", JSON.valueToTree(facts.values()));
        if (!rejected.isEmpty()) {
            payload.set("rejected", JSON.valueToTree(rejected));
            payload.set("repairSegmentIds", JSON.valueToTree(rejected.stream().map(Rejection::segmentId).distinct().toList()));
        }
        var response = exchange.request(CourtPhase.AUDIT, payload, snapshot());
        var checked = recordFacts(requiredArray(response, "facts"), targets, true);
        var invalid = checked.rejected().stream().map(Rejection::segmentId).collect(Collectors.toSet());
        rejected.stream().filter(item -> !checked.repairs(item)).map(Rejection::segmentId).forEach(invalid::add);
        recordCoverage(requiredArray(response, "coverage"), targets, invalid);
        return checked.rejected();
    }

    private Outcome incomplete(String failure) {
        return new Outcome(snapshot(), failure);
    }

    private ObjectNode snapshot() {
        var result = JSON.createObjectNode().put("sourceRevision", revision).put("complete", false);
        result.putArray("elements");
        result.putArray("courtPrefillElements");
        result.set("sourceFacts", JSON.valueToTree(facts.values()));
        var progress = result.putArray("coverage");
        for (var segment : segments.values()) {
            progress.addObject().put("segmentId", segment.id()).put("status", coverage.get(segment.id()))
                    .put("startUtf16", segment.offset()).put("endUtf16", segment.offset() + segment.text().length());
        }
        return result;
    }

    private ObjectNode sourcePayload(List<String> targets) {
        var payload = JSON.createObjectNode();
        var original = payload.putArray("segments");
        segments.values().forEach(segment ->
                original.addObject().put("id", segment.id()).put("text", segment.text()));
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
            if (evidence.isEmpty()) issues.add(RejectionReason.NOT_FOUND);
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
            var citation = new Citation(label, Set.copyOf(evidence));
            accepted.add(citation);
            if (!cited.add(citation)) continue;
            String id = "f" + (facts.size() + 1);
            facts.put(id, new Fact(id, label, List.copyOf(evidence)));
            for (var reference : evidence) {
                if ("NO_FACTS".equals(coverage.get(reference.segmentId()))) {
                    coverage.put(reference.segmentId(), "PENDING");
                }
            }
        }
        return new CheckedFacts(rejected, accepted);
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
            if (!current.isEmpty() && length + segment.text().length() > TARGET_CHARS) {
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

    private static Map<String, Segment> segments(String input) {
        var result = new LinkedHashMap<String, Segment>();
        int start = 0;
        for (int at = 0; at < input.length(); at++) {
            char character = input.charAt(at);
            if ("。！？；;\n".indexOf(character) >= 0
                    || (at - start >= TARGET_CHARS && "，、".indexOf(character) >= 0
                    && !(at > 0 && at + 1 < input.length() && Character.isDigit(input.charAt(at - 1))
                    && Character.isDigit(input.charAt(at + 1))))) {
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

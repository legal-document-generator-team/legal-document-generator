package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.D01V3Gate.Evidence;
import com.cceased.legaldocuments.document.D01V3Ledger.Entry;
import com.cceased.legaldocuments.document.D01V3Ledger.Status;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Projects the ledger and both compatibility arrays from the same terminal decisions. */
final class D01V3TaskResult {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final int MAX_RESULT_BYTES = 1_048_576;
    private static final String CURRENCIES = "人民币|美元|欧元|港元|港币|日元|英镑|[¥￥]";
    private static final Pattern LEADING_CURRENCY = Pattern.compile("(" + CURRENCIES + ")\\s*$");
    private static final Pattern TRAILING_CURRENCY = Pattern.compile("^\\s*(" + CURRENCIES + ")");

    record Projection(ObjectNode result, ObjectNode summary) {}

    static final class Invalid extends RuntimeException {
        Invalid(String reason) { super(reason); }
    }

    private static final java.util.List<String> V3_PROPERTIES = java.util.List.of("ledger", "unusedEntities", "rejections");

    private final D01V3Ledger ledger;
    private final String source;
    private final Map<Evidence, String> ids = new LinkedHashMap<>();

    private D01V3TaskResult(D01V3Ledger ledger, String source) {
        this.ledger = ledger;
        this.source = source;
    }

    static JsonNode withoutV3(JsonNode result) {
        if (result instanceof ObjectNode object && V3_PROPERTIES.stream().anyMatch(object::has)) {
            var compatible = object.deepCopy();
            compatible.remove(V3_PROPERTIES);
            return compatible;
        }
        return result;
    }

    static Projection project(D01V3Ledger ledger, D01FieldSpec spec, String source, long revision) {
        return new D01V3TaskResult(ledger, source).project(spec, revision);
    }

    private Projection project(D01FieldSpec spec, long revision) {
        var paths = ledger.entries().keySet();
        var expected = D01CourtGaps.targets(D01Derivations.fields(spec.template()).values(), paths).stream()
                .map(D01CourtGaps.Target::path).collect(Collectors.toSet());
        if (!expected.equals(paths) || ledger.entries().values().stream().anyMatch(entry -> entry.status() == null)) {
            throw new Invalid("MISSING_TERMINAL_STATE");
        }
        var result = JSON.createObjectNode().put("sourceRevision", revision).put("complete", true);
        result.putArray("elements");
        var prefill = result.putArray("courtPrefillElements");
        var facts = result.putArray("sourceFacts");
        ledger.facts().entrySet().stream().sorted(Comparator.comparingInt(row -> number(row.getKey())))
                .forEach(row -> {
                    var ref = row.getValue();
                    requireProof(ref);
                    ids.put(ref, row.getKey());
                    facts.addObject().put("id", row.getKey()).put("label", "案情原文").putArray("evidence")
                            .addObject().put("segmentId", "source").put("quote", ref.quote())
                            .put("startUtf16", ref.startUtf16()).put("endUtf16", ref.endUtf16());
                });
        result.putArray("coverage").addObject().put("segmentId", "source")
                .put("status", facts.isEmpty() ? "NO_FACTS" : "FACTS").put("startUtf16", 0)
                .put("endUtf16", source.length());
        result.set("derivedElements", JSON.valueToTree(ledger.derivedElements()));
        result.set("gaps", ledger.gaps());

        var wire = result.putObject("ledger").put("schemaVersion", 1).put("templateVersion", "v3")
                .put("templateDigest", spec.digest()).put("asOfDate", asOfDate());
        var counts = new java.util.EnumMap<Status, Integer>(Status.class);
        var summary = wire.putObject("summary");
        var rows = wire.putArray("entries");
        ledger.entries().forEach((path, entry) -> {
            counts.merge(entry.status(), 1, Integer::sum);
            rows.add(toEntry(path, entry));
            if (entry.status() == Status.EXTRACTED) {
                var candidate = D01V3Gate.projection(path, new D01V3Gate.Value(entry.value(), entry.evidence(), null));
                var ref = entry.evidence().getFirst();
                candidate.set("factIds", JSON.valueToTree(entry.basedOn()));
                candidate.putObject("source").put("kind", "INPUT")
                        .put("startUtf16", ref.startUtf16()).put("endUtf16", ref.endUtf16());
                prefill.add(candidate);
            }
        });
        summary.put("extracted", counts.getOrDefault(Status.EXTRACTED, 0))
                .put("derived", counts.getOrDefault(Status.DERIVED, 0))
                .put("defaultPending", counts.getOrDefault(Status.DEFAULT, 0))
                .put("needsInput", counts.getOrDefault(Status.ASK, 0))
                .put("conflict", counts.getOrDefault(Status.CONFLICT, 0));

        var unused = result.putArray("unusedEntities");
        for (var entity : ledger.unusedEntities()) {
            var ref = entity.mentions().getFirst();
            var proof = new Evidence(ref.startUtf16(), ref.endUtf16(), source.substring(ref.startUtf16(), ref.endUtf16()));
            boolean amount = entity.key().kind() == D01EntityScanner.Kind.AMOUNT;
            String normalized = amount ? new BigDecimal(entity.key().value()).setScale(2).toPlainString()
                    : entity.key().value();
            var item = unused.addObject().put("type", entity.key().kind().name()).put("normalized", normalized);
            if (amount) {
                String currency = currency(proof);
                if (currency != null) item.put("currency", currency);
            }
            item.set("evidence", evidence(proof));
        }
        var rejections = result.putArray("rejections");
        ledger.events().forEach(event -> rejections.addObject().put("path", event.rejection().path())
                .put("stage", event.stage().name()).put("reasonCode", event.rejection().reason().name())
                .put("repaired", event.repaired()));
        if (JSON.writeValueAsBytes(result).length > MAX_RESULT_BYTES) throw new Invalid("RESULT_TOO_LARGE");
        return new Projection(result, summary);
    }

    private ObjectNode toEntry(String path, Entry entry) {
        var status = entry.status();
        var decision = entry.decision();
        if (((status == Status.EXTRACTED || status == Status.DERIVED) && entry.basedOn().isEmpty())
                || (status == Status.DERIVED && decision == null)) {
            throw new Invalid("MISSING_TERMINAL_EVIDENCE");
        }
        var node = JSON.createObjectNode().put("path", path).put("state", status.name());
        node.set("value", entry.value());
        node.put("needsConfirmation", status == Status.DERIVED || status == Status.DEFAULT);
        var refs = node.putArray("evidence");
        entry.evidence().forEach(ref -> refs.add(evidence(ref)));
        node.set("basedOnFacts", JSON.valueToTree(entry.basedOn().stream().map(id -> {
            if (!ledger.facts().containsKey(id)) throw new Invalid("UNKNOWN_FACT");
            return number(id);
        }).toList()));
        node.set("basedOnPaths", JSON.valueToTree(decision == null ? java.util.List.of() : decision.fieldDependencies()));
        String rule = decision == null ? null : decision.rule();
        node.put("rule", "OVERDUE_NEXT_DAY".equals(rule) ? "overdue.since.nextDay" : rule);
        node.put("askKey", status == Status.ASK && entry.gapReason() != null ? path : null);
        node.put("reasonCode", switch (status) {
            case EXTRACTED, DERIVED, DEFAULT, NOT_APPLICABLE -> null;
            case ASK, CONFLICT -> entry.rejections().isEmpty() ? entry.gapReason() : entry.rejections().getLast().name();
        });
        if (entry.alternatives().isEmpty()) node.putNull("candidates");
        else node.set("candidates", JSON.valueToTree(entry.alternatives().stream()
                .map(D01V3Gate.Value::value).distinct().toList()));
        return node;
    }

    private String asOfDate() {
        var values = new LinkedHashMap<String, D01Derivations.Answer>();
        var conflicts = new LinkedHashSet<String>();
        ledger.entries().forEach((path, entry) -> {
            if (entry.status() == Status.EXTRACTED) {
                values.put(path, new D01Derivations.Answer(entry.value(), entry.basedOn()));
            } else if (entry.status() == Status.CONFLICT) {
                conflicts.add(path);
            }
        });
        var asOf = D01Derivations.asOf(values, values.keySet(), conflicts);
        return asOf == null ? null : asOf.text();
    }

    private ObjectNode evidence(Evidence ref) {
        var id = ids.get(ref);
        if (id == null) throw new Invalid("UNKNOWN_FACT");
        return JSON.createObjectNode().put("factId", number(id))
                .put("start", ref.startUtf16()).put("end", ref.endUtf16());
    }

    private void requireProof(Evidence ref) {
        if (ref.startUtf16() < 0 || ref.endUtf16() <= ref.startUtf16() || ref.endUtf16() > source.length()
                || !source.substring(ref.startUtf16(), ref.endUtf16()).equals(ref.quote())) {
            throw new Invalid("INVALID_FACT_SPAN");
        }
    }

    private static int number(String id) {
        if (!id.matches("F[1-9][0-9]{0,8}")) throw new Invalid("INVALID_FACT_ID");
        return Integer.parseInt(id.substring(1));
    }

    private String currency(Evidence ref) {
        var before = source.substring(Math.max(0, ref.startUtf16() - 8), ref.startUtf16());
        var after = source.substring(ref.endUtf16(), Math.min(source.length(), ref.endUtf16() + 8));
        var prefix = LEADING_CURRENCY.matcher(before);
        var suffix = TRAILING_CURRENCY.matcher(after);
        var inside = TRAILING_CURRENCY.matcher(ref.quote());
        if (inside.find()) return currencyCode(inside.group(1));
        if (suffix.find()) return currencyCode(suffix.group(1));
        if (prefix.find()) return currencyCode(prefix.group(1));
        return ref.quote().contains("元") || ref.quote().contains("圆") ? "CNY" : null;
    }

    private static String currencyCode(String marker) {
        return switch (marker) {
            case "人民币", "¥", "￥" -> "CNY";
            case "美元" -> "USD";
            case "欧元" -> "EUR";
            case "港元", "港币" -> "HKD";
            case "日元" -> "JPY";
            case "英镑" -> "GBP";
            default -> null;
        };
    }
}

package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Validates the evidence and optional form mapping of each model-selected excerpt. */
final class D01CourtExcerpts {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ROW = Pattern.compile("\\.([0-9]{1,2})\\.");

    private D01CourtExcerpts() {}

    static List<JsonNode> mapped(List<JsonNode> mappings, Map<String, D01FactExtraction.Fact> facts,
                                 String input, TemplateConfiguration config) {
        var fields = D01CourtContent.extractionFields(config).stream()
                .collect(Collectors.toMap(CourtField::path, field -> field));
        var candidates = new ArrayList<JsonNode>();
        var quotes = new QuoteLocator(input);
        for (var item : mappings) {
            String path = item.path("path").asString("");
            var field = fields.get(ROW.matcher(path).replaceFirst(".*."));
            if (field == null || !validRow(path)) continue;
            var ids = item.path("factIds").valueStream().map(id -> id.asString("")).distinct().toList();
            if (ids.isEmpty() || !facts.keySet().containsAll(ids)) continue;
            var evidence = ids.stream().flatMap(id -> facts.get(id).evidence().stream()).distinct().toList();
            var located = evidence.getFirst();
            String suggested;
            if (field.type() == CourtFieldType.CHOICE || field.type() == CourtFieldType.MULTIPLE) {
                suggested = selection(field, item.path("options"), located.quote());
                if (suggested == null) continue;
            } else if (field.type() == CourtFieldType.TEXT && item.path("parts").isArray()) {
                var parts = item.path("parts").valueStream()
                        .map(value -> locate(quotes, evidence, value.asString(""), input)).toList();
                if (parts.isEmpty() || parts.contains(null)) continue;
                suggested = parts.stream().map(D01FactExtraction.Reference::quote).distinct()
                        .collect(Collectors.joining("\n"));
            } else {
                located = locate(quotes, evidence, item.path("value").asString(""), input);
                if (located == null || cutsNumber(field, input, located.startUtf16(), located.quote().length())) {
                    continue;
                }
                suggested = supplementaryTypeValue(field.type(), located.quote());
            }
            var candidate = JSON.createObjectNode().put("code", path).put("value", located.quote());
            candidate.set("factIds", JSON.valueToTree(ids));
            if (!suggested.isEmpty()) candidate.put("suggestedValue", suggested);
            candidate.putObject("source").put("kind", "INPUT")
                    .put("startUtf16", located.startUtf16()).put("endUtf16", located.endUtf16());
            candidates.add(candidate);
        }
        return candidates;
    }

    private static String supplementaryTypeValue(CourtFieldType type, String quote) {
        return switch (type) {
            case AMOUNT -> TypeNormalizers.additionalAmount(quote);
            case DATE, PARTIAL_DATE -> TypeNormalizers.additionalDate(quote, type == CourtFieldType.PARTIAL_DATE);
            default -> "";
        };
    }

    private static D01FactExtraction.Reference locate(QuoteLocator locator, List<D01FactExtraction.Reference> evidence,
                                                       String value, String input) {
        var hits = locator.findWithin(value, hit -> evidence.stream().anyMatch(reference -> contains(reference, hit)));
        if (hits.size() != 1) return null;
        var hit = hits.getFirst();
        var witness = evidence.stream().filter(reference -> contains(reference, hit)).findFirst().orElseThrow();
        return new D01FactExtraction.Reference(witness.segmentId(), input.substring(hit.start(), hit.end()),
                hit.start(), hit.end());
    }

    private static boolean contains(D01FactExtraction.Reference reference, QuoteLocator.Hit hit) {
        return hit.start() >= reference.startUtf16() && hit.end() <= reference.endUtf16();
    }

    static JsonNode result(JsonNode output, String input, long revision, TemplateConfiguration config) {
        if (output == null || !output.isObject() || output.size() != 1
                || !output.path("excerpts").isArray()) return null;
        var fields = D01CourtContent.extractionFields(config).stream()
                .collect(Collectors.toMap(CourtField::path, field -> field));
        var result = JSON.createObjectNode().put("sourceRevision", revision);
        var elements = result.putArray("elements");
        var candidates = result.putArray("courtPrefillElements");
        var seen = new HashSet<Excerpt>();
        for (JsonNode item : output.path("excerpts")) {
            if (!item.path("quote").isString()) continue;
            String quote = item.path("quote").stringValue();
            int first = quote.isBlank() ? -1 : input.indexOf(quote);
            if (first < 0) continue;
            int start = evidenceStart(input, quote, first, item.path("context").asString(""));
            String path = item.path("path").asString("");
            var row = ROW.matcher(path);
            var field = fields.get(row.replaceFirst(".*."));
            String selection = selection(field, item.path("options"), quote);
            if (start < 0 || field == null || !validRow(path) || selection == null
                    || cutsNumber(field, input, start, quote.length())) {
                path = "";
                selection = "";
            }
            if (start < 0) start = first;
            if (!seen.add(new Excerpt(path, start, quote, selection))) continue;
            var target = path.startsWith("facts.") && selection.isEmpty() ? elements : candidates;
            var candidate = target.addObject().put("code", path).put("value", quote);
            if (!selection.isEmpty()) candidate.put("suggestedValue", selection);
            candidate.putObject("source").put("kind", "INPUT")
                    .put("startUtf16", start).put("endUtf16", start + quote.length());
        }
        return result;
    }

    private static boolean validRow(String path) {
        if (path.contains("*")) return false;
        var row = ROW.matcher(path);
        if (!row.find()) return true;
        String index = row.group(1);
        return (index.length() == 1 || !index.startsWith("0"))
                && Integer.parseInt(index) < D01CourtContent.MAX_ROWS;
    }

    private static int evidenceStart(String input, String quote, int first, String context) {
        if (input.indexOf(quote, first + 1) < 0) return first;
        int contextStart = context.isBlank() ? -1 : input.indexOf(context);
        int quoteStart = context.indexOf(quote);
        return contextStart >= 0 && quoteStart >= 0 && input.indexOf(context, contextStart + 1) < 0
                && context.indexOf(quote, quoteStart + 1) < 0 ? contextStart + quoteStart : -1;
    }

    private static String selection(CourtField field, JsonNode options, String quote) {
        if (field == null) return null;
        if (field.type() != CourtFieldType.CHOICE && field.type() != CourtFieldType.MULTIPLE) return "";
        if (options.isMissingNode()) return field.options().contains(quote) ? quote : null;
        if (!options.isArray() || options.isEmpty() || (field.type() == CourtFieldType.CHOICE && options.size() != 1)) {
            return null;
        }
        var chosen = options.valueStream().map(node -> node.isString() ? node.stringValue() : "").toList();
        return new HashSet<>(chosen).size() == chosen.size() && field.options().containsAll(chosen)
                ? String.join("\n", chosen) : null;
    }

    private static boolean cutsNumber(CourtField field, String input, int start, int length) {
        return switch (field.type()) {
            case DATE, PARTIAL_DATE, AMOUNT, RATE -> {
                int end = start + length;
                int next = end;
                while (next < input.length() && QuoteLocator.ignored(input.charAt(next))) next++;
                yield cutsDigits(input, start, length) || (field.type() == CourtFieldType.AMOUNT
                        && ((Character.isDigit(input.charAt(end - 1)) && next < input.length()
                        && "万亿".indexOf(input.charAt(next)) >= 0)
                        || TypeNormalizers.cutsChineseAmount(input, start, end, next)));
            }
            default -> false;
        };
    }

    static boolean cutsDigits(String input, int start, int length) {
        int end = start + length;
        return (start > 0 && Character.isDigit(input.charAt(start))
                && (Character.isDigit(input.charAt(start - 1))
                || (start > 1 && ".,，．".indexOf(input.charAt(start - 1)) >= 0
                && Character.isDigit(input.charAt(start - 2)))))
                || (end < input.length() && Character.isDigit(input.charAt(end - 1))
                && (Character.isDigit(input.charAt(end))
                || (end + 1 < input.length() && ".,，．".indexOf(input.charAt(end)) >= 0
                && Character.isDigit(input.charAt(end + 1)))));
    }

    private record Excerpt(String path, int start, String quote, String selection) {}
}

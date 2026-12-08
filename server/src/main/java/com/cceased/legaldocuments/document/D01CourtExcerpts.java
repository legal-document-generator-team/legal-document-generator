package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.util.HashSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Validates the evidence and optional form mapping of each model-selected excerpt. */
final class D01CourtExcerpts {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ROW = Pattern.compile("\\.([0-9]{1,2})\\.");

    private D01CourtExcerpts() {}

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
                String after = input.substring(end);
                yield (start > 0 && Character.isDigit(input.charAt(start))
                        && (Character.isDigit(input.charAt(start - 1))
                        || (start > 1 && ".,，．".indexOf(input.charAt(start - 1)) >= 0
                        && Character.isDigit(input.charAt(start - 2)))))
                        || (end < input.length() && Character.isDigit(input.charAt(end - 1))
                        && (Character.isDigit(input.charAt(end)) || after.matches("(?s)^[.,，][0-9].*")
                        || (field.type() == CourtFieldType.AMOUNT && after.matches("(?s)^\\s*[万亿].*"))));
            }
            default -> false;
        };
    }

    private record Excerpt(String path, int start, String quote, String selection) {}
}

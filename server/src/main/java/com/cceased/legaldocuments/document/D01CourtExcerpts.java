package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Validates the evidence and optional form mapping of each model-selected excerpt. */
final class D01CourtExcerpts {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ROW = Pattern.compile("\\.([0-9]{1,2})\\.");

    private D01CourtExcerpts() {}

    static List<JsonNode> mapped(List<JsonNode> mappings, Map<String, CaseFactExtraction.Fact> facts,
                                 String input, TemplateConfiguration config, D01FieldSpec spec) {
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
                var proposed = item.path("options");
                if ((!proposed.isArray() || proposed.isEmpty()) && item.path("value").isString()) {
                    proposed = JSON.createArrayNode().add(item.path("value").asString());
                }
                suggested = selection(field, spec, path, proposed, located.quote());
                if (suggested != null && !groundedChoice(field, spec, path, suggested, evidence)) suggested = null;
                if (suggested == null) continue;
            } else if (field.type() == CourtFieldType.TEXT && item.path("parts").isArray() && !item.path("parts").isEmpty()) {
                var parts = item.path("parts").valueStream()
                        .map(value -> locate(quotes, evidence, value.asString(""), input)).toList();
                if (parts.isEmpty() || parts.contains(null)) continue;
                if (D01CourtContent.FACTS_STATEMENT.equals(path)) located = parts.getFirst();
                suggested = parts.stream().map(CaseFactExtraction.Reference::quote).distinct()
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

    private static CaseFactExtraction.Reference locate(QuoteLocator locator, List<CaseFactExtraction.Reference> evidence,
                                                       String value, String input) {
        var hits = locator.findWithin(value, hit -> evidence.stream().anyMatch(reference -> contains(reference, hit)));
        if (hits.size() != 1) return null;
        var hit = hits.getFirst();
        var witness = evidence.stream().filter(reference -> contains(reference, hit)).findFirst().orElseThrow();
        return new CaseFactExtraction.Reference(witness.segmentId(), input.substring(hit.start(), hit.end()),
                hit.start(), hit.end());
    }

    private static boolean contains(CaseFactExtraction.Reference reference, QuoteLocator.Hit hit) {
        return hit.start() >= reference.startUtf16() && hit.end() <= reference.endUtf16();
    }

    private static boolean groundedChoice(CourtField field, D01FieldSpec spec, String path, String selection,
                                          List<CaseFactExtraction.Reference> evidence) {
        var binding = spec == null ? null : spec.resolve(path);
        return List.of(selection.split("\n")).stream().allMatch(option -> {
            var choices = new HashSet<String>();
            if (binding != null) choices.addAll(binding.field().rules().aliases().getOrDefault(option, List.of()));
            if (!Set.of("是", "否", "有", "无").contains(option)) choices.add(option);
            if ("claims.interest.requested".equals(field.path())) {
                choices.addAll("否".equals(option)
                        ? List.of("不主张利息", "不请求利息", "放弃利息请求")
                        : List.of("主张利息", "请求支付利息"));
            }
            if ("facts.interest.hasAgreedRate".equals(field.path()) && "无约定利率".equals(option)) {
                choices.addAll(List.of("未约定利率", "未约定利息", "没有约定利息"));
            }
            if (field.path().endsWith(".kind") && "natural".equals(option)) choices.add("自然人");
            if (field.path().endsWith(".kind") && "organization".equals(option)) choices.add("法人");
            return evidence.stream().anyMatch(ref -> choices.stream().map(D01FieldSpec::optionKey)
                    .anyMatch(alias -> asserted(D01FieldSpec.optionKey(ref.quote()), alias)));
        });
    }

    private static boolean asserted(String quote, String alias) {
        if (alias.isEmpty()) return false;
        for (int index = quote.indexOf(alias); index >= 0; index = quote.indexOf(alias, index + 1)) {
            String prefix = quote.substring(0, index);
            if (List.of("不", "未", "没", "没有", "从未", "并非", "否认", "禁止", "无").stream()
                    .noneMatch(prefix::endsWith)) return true;
        }
        return false;
    }

    private static boolean validRow(String path) {
        if (path.contains("*")) return false;
        var row = ROW.matcher(path);
        if (!row.find()) return true;
        String index = row.group(1);
        return (index.length() == 1 || !index.startsWith("0"))
                && Integer.parseInt(index) < D01CourtContent.MAX_ROWS;
    }

    private static String selection(CourtField field, D01FieldSpec spec, String path, JsonNode options, String quote) {
        if (options.isMissingNode() && field.options().contains(quote)) return quote;
        if (!options.isArray() || options.isEmpty() || (field.type() == CourtFieldType.CHOICE && options.size() != 1)) {
            return null;
        }
        var binding = spec == null ? null : spec.resolve(path);
        var chosen = new java.util.LinkedHashSet<String>();
        for (var proposed : options) {
            String value = D01FieldSpec.optionKey(proposed.asString(""));
            var matches = field.options().stream().filter(option -> D01FieldSpec.optionKey(option).equals(value)
                    || (binding != null && binding.field().rules().aliases().getOrDefault(option, List.of()).stream()
                        .map(D01FieldSpec::optionKey).anyMatch(value::equals))
                    || (path.endsWith(".kind") && (("natural".equals(option) && "自然人".equals(value))
                        || ("organization".equals(option) && (value.equals("法人") || value.equals("组织")))))).toList();
            if (matches.size() != 1 || !chosen.add(matches.getFirst())) return null;
        }
        return String.join("\n", chosen);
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

}

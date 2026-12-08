package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.ObjectNode;

/** Advisory questions and optional defaults for the bound court form. */
final class D01CourtGaps {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> DEFAULTS = Set.of(
            "claims.accelerationOrTermination.presence", "claims.securityRights.presence",
            "claims.enforcementCosts.presence", "jurisdiction.hasAgreement", "preservation.hasPriorPreservation",
            "facts.securityContract.signed", "facts.maximumSecurity.isMaximum", "facts.registration.registered",
            "facts.guarantee.signed", "facts.otherSecurity.exists");
    private static final Set<String> ASK_WHEN_OPTIONAL = Set.of("claims.litigationCosts", "mediation.willingness");
    private static final Set<String> REQUIRED_GROUPS = Set.of("parties.plaintiff", "parties.defendant", "signatures");

    private D01CourtGaps() {}

    static ArrayNode analyze(TemplateConfiguration template, List<JsonNode> extracted, List<ObjectNode> derived) {
        var fields = D01Derivations.fields(template);
        var values = new LinkedHashMap<String, JsonNode>();
        D01Derivations.answers(fields, extracted).forEach((path, answer) -> values.put(path, answer.value()));
        for (var suggestion : derived) values.put(suggestion.path("code").asString(), suggestion.path("value"));
        var mapped = extracted.stream().map(item -> item.path("code").asString()).collect(Collectors.toSet());
        boolean needsAsOf = values.containsKey("facts.term.endDate") && !values.containsKey("claims.principal.asOfDate")
                && values.keySet().stream().noneMatch(path -> path.matches("signatures\\.[0-9]+\\.date"));

        var gaps = JSON.createArrayNode();
        for (var field : fields.values()) {
            int wildcard = field.path().indexOf(".*.");
            if (wildcard < 0) {
                add(gaps, field, field.path(), -1, values, mapped, needsAsOf);
                continue;
            }
            String group = field.path().substring(0, wildcard);
            IntStream.range(0, D01CourtContent.MAX_ROWS)
                    .filter(row -> (row == 0 && REQUIRED_GROUPS.contains(group))
                            || mapped.stream().anyMatch(path -> path.startsWith(group + "." + row + ".")))
                    .forEach(row -> add(gaps, field, field.path().replace(".*.", "." + row + "."), row, values, mapped,
                            needsAsOf));
        }
        return gaps;
    }

    private static void add(ArrayNode gaps, CourtField field, String path, int row,
                            LinkedHashMap<String, JsonNode> values, Set<String> mapped, boolean needsAsOf) {
        if (values.containsKey(path) || !D01CourtContent.applies(field, row,
                key -> values.getOrDefault(key, MissingNode.getInstance()))) return;
        if (field.required()) {
            gap(gaps, field, path, "REQUIRED_MISSING");
        } else if (ASK_WHEN_OPTIONAL.contains(path) || (needsAsOf && "claims.principal.asOfDate".equals(path))) {
            gap(gaps, field, path, "NOT_MENTIONED");
        } else if (!mapped.contains(path) && DEFAULTS.contains(path) && field.type() == CourtFieldType.CHOICE
                && Set.copyOf(field.options()).equals(Set.of("是", "否"))) {
            gap(gaps, field, path, "CONFIRM_DEFAULT").put("defaultValue", "否").put("origin", "DEFAULT");
        }
    }

    private static ObjectNode gap(ArrayNode gaps, CourtField field, String path, String reason) {
        return gaps.addObject().put("path", path).put("label", field.label()).put("reason", reason);
    }
}

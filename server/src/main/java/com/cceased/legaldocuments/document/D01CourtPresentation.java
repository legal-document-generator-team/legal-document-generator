package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/** Human-readable projection of the court form. The structured source remains available for Word export. */
final class D01CourtPresentation {
    private static final Map<String, String> PARTY_ROLES = Map.of(
            "plaintiff", "原告", "defendant", "被告", "thirdParty", "第三人", "agents", "委托诉讼代理人");
    private static final String OTHER_MATTERS = "facts.otherMatters";

    private D01CourtPresentation() {}

    record Group(String code, String title, String text) {}

    private record Lines(String title, StringJoiner text) {}

    static List<Group> groups(TemplateConfiguration template, JsonNode values, boolean omitEditableNote) {
        var definitions = new LinkedHashMap<String, CourtField>();
        template.layout().courtForm().fields().forEach(field -> definitions.put(field.path(), field));
        var partyNames = new LinkedHashMap<String, String>();
        var parties = values.path("parties");
        for (String role : List.of("plaintiff", "defendant", "thirdParty")) {
            var rows = parties.path(role);
            for (int index = 0; index < rows.size(); index++) {
                var party = rows.path(index);
                String heading = rowTitle(PARTY_ROLES.get(role), rows.size(), index);
                String name = party.path("name").asString("");
                partyNames.put(party.path("id").asString(""), name.isBlank() ? heading : heading + "「" + name + "」");
            }
        }

        var groups = new LinkedHashMap<String, Lines>();
        for (var input : D01CourtContent.inputs(template, values)) {
            String path = input.path();
            if (path.endsWith(".id") || input.value().isBlank() || omitEditableNote && OTHER_MATTERS.equals(path)) {
                continue;
            }
            var field = definitions.get(path.replaceAll("\\.[0-9]+\\.", ".*."));
            String[] parts = path.split("\\.");
            String key = parts[0];
            String title = template.layout().headings().get(key);
            if ("parties".equals(key) && parts.length == 4 && PARTY_ROLES.containsKey(parts[1])) {
                int index = Integer.parseInt(parts[2]);
                title = rowTitle(PARTY_ROLES.get(parts[1]), parties.path(parts[1]).size(), index);
                key = String.join(".", parts[0], parts[1], parts[2]);
            } else if ("signatures".equals(key) && parts.length == 3) {
                int index = Integer.parseInt(parts[1]);
                title = rowTitle(title, values.path(key).size(), index);
                key += "." + parts[1];
            }
            String text = displayValue(field, input.value(), partyNames);
            String heading = title;
            groups.computeIfAbsent(key, ignored -> new Lines(heading, new StringJoiner("\n")))
                    .text().add(field.label() + "：" + text);
        }
        return groups.entrySet().stream()
                .map(entry -> new Group(entry.getKey(), entry.getValue().title(), entry.getValue().text().toString()))
                .toList();
    }

    private static String rowTitle(String role, int count, int index) {
        return count > 1 ? role + " " + (index + 1) : role;
    }

    private static String displayValue(CourtField field, String value, Map<String, String> partyNames) {
        if (field.path().startsWith("parties.") && field.path().endsWith(".kind")) {
            return switch (value) {
                case "natural" -> "自然人";
                case "organization" -> "法人或非法人组织";
                default -> value;
            };
        }
        return switch (field.type()) {
            case REFERENCES -> Arrays.stream(value.split("\n"))
                    .map(id -> partyNames.getOrDefault(id, "当事人信息不可用")).collect(Collectors.joining("、"));
            case MULTIPLE -> value.replace("\n", "、");
            default -> value;
        };
    }
}

package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.sql.SQLException;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

/** Projects the immutable sections to the existing version response shape. */
record D01ReviewedContent(ArrayNode elements, String body) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static D01ReviewedContent from(TemplateConfiguration template, Map<String, String> sections)
            throws SQLException {
        Map<String, JsonNode> values = new LinkedHashMap<>();
        sections.forEach((key, value) -> values.put(key, JSON.getNodeFactory().stringNode(value)));
        return fromValues(template, values);
    }

    static D01ReviewedContent fromValues(TemplateConfiguration template, Map<String, JsonNode> values)
            throws SQLException {
        if (template.layout() == null || !values.keySet().equals(Set.copyOf(template.sections()))) {
            throw new SQLException("Reviewed sections do not match the bound template");
        }
        var elements = JSON.createArrayNode();
        var body = new StringBuilder(template.layout().title());
        if (template.layout().courtForm() != null) {
            var structured = JSON.valueToTree(values);
            if (!D01CourtContent.matchesFrozen(template, structured)) {
                throw new SQLException("Structured review body does not match the bound template");
            }
            var labels = template.layout().courtForm().fields().stream().collect(Collectors.toMap(
                    field -> field.path(), field -> field.label()));
            for (String key : template.sections()) elements.addObject().put("section", key).set("value", values.get(key));
            for (var input : D01CourtContent.inputs(template, structured)) {
                String path = input.path();
                String label = labels.get(path.replaceAll("\\.[0-9]+\\.", ".*."));
                String prefix = path.substring(0, path.lastIndexOf('.'));
                body.append("\n").append(template.layout().headings().get(path.split("\\.")[0]))
                        .append(" · ").append(reviewGroup(prefix)).append(label).append("：").append(input.value());
            }
            return new D01ReviewedContent(elements, body.toString());
        }
        for (String key : template.sections()) {
            JsonNode value = values.get(key);
            if (!value.isString()) throw new SQLException("Legacy review section is not textual");
            elements.addObject().put("section", key).set("value", value);
            body.append("\n\n").append(template.layout().headings().get(key)).append('\n')
                    .append(value.stringValue());
        }
        if (Boolean.TRUE.equals(template.layout().originalContract())) {
            try {
                return new D01ReviewedContent(elements, DraftSections.contractBody(template, values));
            } catch (DocumentCommandException failure) {
                throw new SQLException("Reviewed contract form is unavailable", failure);
            }
        }
        return new D01ReviewedContent(elements, body.toString());
    }

    private static String reviewGroup(String path) {
        String[] parts = path.split("\\.");
        if (parts.length < 2) return "";
        String role = switch (parts[1]) {
            case "plaintiff" -> "原告";
            case "defendant" -> "被告";
            case "thirdParty" -> "第三人";
            case "agents" -> "委托诉讼代理人";
            default -> "";
        };
        if (!role.isEmpty() && parts.length == 3) return role + " " + (Integer.parseInt(parts[2]) + 1) + " · ";
        return "signatures".equals(parts[0]) ? (Integer.parseInt(parts[1]) + 1) + " · " : "";
    }
}

package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.sql.SQLException;
import java.util.Map;
import java.util.LinkedHashMap;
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
            for (String key : template.sections()) elements.addObject().put("section", key).set("value", values.get(key));
            for (var group : D01CourtPresentation.groups(template, structured, false)) {
                body.append("\n\n").append(group.title()).append('\n').append(group.text());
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

}

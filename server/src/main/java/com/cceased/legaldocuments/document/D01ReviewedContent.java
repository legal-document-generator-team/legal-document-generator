package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/** Projects the immutable sections to the existing version response shape. */
record D01ReviewedContent(ArrayNode elements, String body) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static D01ReviewedContent from(TemplateConfiguration template, Map<String, String> sections)
            throws SQLException {
        if (template.layout() == null || !sections.keySet().equals(Set.copyOf(template.sections()))) {
            throw new SQLException("Reviewed sections do not match the bound template");
        }
        var elements = JSON.createArrayNode();
        var body = new StringBuilder(template.layout().title());
        for (String key : template.sections()) {
            String value = sections.get(key);
            elements.addObject().put("section", key).put("value", value);
            body.append("\n\n").append(template.layout().headings().get(key)).append('\n').append(value);
        }
        return new D01ReviewedContent(elements, body.toString());
    }
}

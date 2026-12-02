package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.model.D01ModelClient;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/** Builds the fixed review and DOCX content from the ordered sections of the bound template. */
record D01GeneratedBody(ArrayNode sections, String reviewText) {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, String> PARTY_SECTIONS = Map.of("plaintiff", "parties", "defendant", "parties");
    private static final String PRESERVATION_COURT = "preservation.court";

    static D01GeneratedBody assemble(TemplateConfiguration template, JsonNode output, JsonNode confirmed) {
        if (!D01ModelClient.hasExactStringFields(output, template.sections()) || !preservesConfirmed(output, confirmed)) {
            return null;
        }

        ArrayNode sections = JSON.createArrayNode();
        var reviewed = new StringBuilder(template.layout().title());
        for (String key : template.sections()) {
            String value = output.path(key).stringValue();
            sections.addObject().put("section", key).put("value", value);
            reviewed.append("\n\n").append(template.layout().headings().get(key)).append('\n').append(value);
        }
        return new D01GeneratedBody(sections, reviewed.toString());
    }

    private static boolean preservesConfirmed(JsonNode output, JsonNode confirmed) {
        for (var field : confirmed.properties()) {
            String key = field.getKey();
            String value = field.getValue().stringValue();
            if (value.isBlank() || key.equals(PRESERVATION_COURT)) continue;
            String section = PARTY_SECTIONS.getOrDefault(key, key);
            if (!output.path(section).asString().contains(value)) return false;
        }
        String confirmedCourt = confirmed.path(PRESERVATION_COURT).asString();
        String generatedCourt = output.path(PRESERVATION_COURT).asString();
        boolean preservesCourt = confirmedCourt.isBlank() ? generatedCourt.isBlank() : confirmedCourt.equals(generatedCourt);
        return preservesCourt
                && (!confirmed.path("evidence").asString().isBlank() || output.path("evidence").asString().isBlank());
    }

    @Override
    public String toString() {
        return "D01GeneratedBody[redacted]";
    }
}

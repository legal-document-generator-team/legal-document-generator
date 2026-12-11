package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.export.ContractDocx;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Projects confirmed material and applies only the template's editable narrative. */
public final class DraftSections {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String COURT_NOTE = "otherMatters";
    private static final int MAX_SECTION_LENGTH = 12_000;

    private DraftSections() {}

    public record Section(String code, String title, String text, boolean editable) {
        @Override public String toString() { return "Section[" + code + "]"; }
    }

    public record Preview(UUID snapshotId, long sourceRevision, List<Section> sections) {}

    public static String narrativeKey(TemplateConfiguration template) {
        if (template.layout().courtForm() != null) return COURT_NOTE;
        if ("D01".equals(template.documentType())) return "facts";
        return template.layout().narrativeSection();
    }

    public static Map<String, JsonNode> confirmed(TemplateConfiguration template,
                                                  tools.jackson.databind.node.ArrayNode elements) {
        if (template.layout().courtForm() != null) return D01CourtContent.freeze(template, elements);
        return textValues(com.cceased.legaldocuments.review.D01ReviewBodyMapper.mapValues(template, elements));
    }

    private static Map<String, JsonNode> textValues(Map<String, String> values) {
        Map<String, JsonNode> result = new LinkedHashMap<>();
        values.forEach((key, value) -> result.put(key, JSON.getNodeFactory().stringNode(value)));
        return result;
    }

    public static Map<String, JsonNode> apply(TemplateConfiguration template, Map<String, JsonNode> confirmed,
                                                ObjectNode edits) {
        if (edits == null || edits.isEmpty()) return confirmed;
        String key = narrativeKey(template);
        if (key == null || edits.size() != 1 || !validText(edits.path(key))) throw invalid();
        var result = new LinkedHashMap<>(confirmed);
        if (template.layout().courtForm() != null) {
            ObjectNode facts = (ObjectNode) confirmed.get("facts").deepCopy();
            facts.set(COURT_NOTE, edits.get(key));
            result.put("facts", facts);
            if (!D01CourtContent.matchesFrozen(template, JSON.valueToTree(result))) throw invalid();
        } else {
            result.put(key, edits.get(key));
        }
        return result;
    }

    public static String note(TemplateConfiguration template, Map<String, JsonNode> confirmed) {
        String key = narrativeKey(template);
        if (key == null) return "";
        return template.layout().courtForm() == null ? confirmed.get(key).asString("")
                : confirmed.get("facts").path(COURT_NOTE).asString("");
    }

    public static boolean validText(JsonNode candidate) {
        return candidate.isString() && candidate.stringValue().length() <= MAX_SECTION_LENGTH
                && candidate.stringValue().codePoints()
                        .noneMatch(code -> Character.isISOControl(code) && code != '\n' && code != '\t' && code != '\r');
    }

    public static Preview preview(TemplateConfiguration template, Map<String, JsonNode> values,
                                   UUID snapshotId, long revision) {
        String editable = narrativeKey(template);
        var sections = new ArrayList<Section>();
        if (template.layout().courtForm() != null) {
            for (var group : D01CourtPresentation.groups(template, JSON.valueToTree(values), true)) {
                sections.add(new Section(group.code(), group.title(), group.text(), false));
            }
            String noteLabel = template.layout().courtForm().fields().stream()
                    .filter(field -> field.path().equals("facts." + COURT_NOTE)).findFirst()
                    .map(TemplateConfiguration.CourtField::label).orElse("其他事项");
            sections.add(new Section(COURT_NOTE, noteLabel, note(template, values), true));
        } else if (Boolean.TRUE.equals(template.layout().originalContract())) {
            sections.addAll(contractPreviewGroups(template, values, editable));
            if (editable != null) {
                sections.add(new Section(editable, template.layout().headings().get(editable),
                        note(template, values), true));
            }
        } else {
            for (String key : template.sections()) {
                sections.add(new Section(key, template.layout().headings().get(key),
                        values.get(key).asString(""), Objects.equals(editable, key)));
            }
        }
        return new Preview(snapshotId, revision, List.copyOf(sections));
    }

    private static List<Section> contractPreviewGroups(TemplateConfiguration template, Map<String, JsonNode> values,
                                                       String editable) {
        var groups = new LinkedHashMap<String, List<String>>();
        for (var field : template.fields()) {
            if (Objects.equals(editable, field.key())) continue;
            String value = values.getOrDefault(field.key(), JSON.getNodeFactory().missingNode()).asString("");
            if (value.isBlank()) continue;
            String group = field.group() == null || field.group().isBlank() ? "合同内容" : field.group();
            String label = template.layout().headings().get(field.key());
            groups.computeIfAbsent(group, ignored -> new ArrayList<>()).add(label + "：" + value);
        }
        var result = new ArrayList<Section>();
        groups.forEach((group, lines) ->
                result.add(new Section("contractGroup" + result.size(), group, String.join("\n", lines), false)));
        return result;
    }

    static String contractBody(TemplateConfiguration template, Map<String, JsonNode> values) {
        var fields = new LinkedHashMap<String, String>();
        for (var entry : values.entrySet()) {
            if (!entry.getValue().isString()) throw invalid();
            fields.put(entry.getKey(), entry.getValue().stringValue());
        }
        try {
            return ContractDocx.preview(template, fields);
        } catch (IOException failure) {
            throw new DocumentCommandException(DocumentCommandException.Code.TEMPLATE_NOT_APPLICABLE,
                    "Contract form is unavailable");
        }
    }

    private static DocumentCommandException invalid() {
        return new DocumentCommandException(DocumentCommandException.Code.VALIDATION_FAILED,
                "Draft sections do not match the bound template");
    }
}

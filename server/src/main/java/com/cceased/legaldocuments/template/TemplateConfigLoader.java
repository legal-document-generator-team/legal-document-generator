package com.cceased.legaldocuments.template;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Parses versioned template JSON. Publication is a separate management action. */
public final class TemplateConfigLoader {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Set<String> TEMPLATE_PROPERTIES = Set.of(
            "templateId", "documentType", "versionNo", "source", "applicability", "fields", "sections", "layout");
    private static final Set<String> LAYOUT_PROPERTIES = Set.of(
            "title", "headings", "courtForm", "narrativeSection", "contractDocxSha256", "originalContract");
    private static final Set<String> FIELD_PROPERTIES = Set.of("key", "required", "hint", "group", "options");

    public TemplateConfiguration load(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        final JsonNode root;
        try {
            root = MAPPER.readTree(input);
        } catch (JacksonException ex) {
            if (ex.getCause() instanceof IOException io) {
                throw io;
            }
            throw new IllegalArgumentException("Invalid template configuration");
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("Invalid template configuration");
        }
        rejectUnsupportedProperties(root, TEMPLATE_PROPERTIES);

        JsonNode version = root.get("versionNo");
        if (version == null || !version.isIntegralNumber() || !version.canConvertToInt()) {
            throw new IllegalArgumentException("Invalid template configuration");
        }
        JsonNode fieldsNode = root.get("fields");
        JsonNode sectionsNode = root.get("sections");
        if (fieldsNode == null || !fieldsNode.isArray() || sectionsNode == null || !sectionsNode.isArray()) {
            throw new IllegalArgumentException("Invalid template configuration");
        }

        List<TemplateConfiguration.Field> fields = new ArrayList<>();
        for (JsonNode field : fieldsNode) {
            if (!field.isObject() || field.get("required") == null || !field.get("required").isBoolean()) {
                throw new IllegalArgumentException("Invalid template configuration");
            }
            rejectUnsupportedProperties(field, FIELD_PROPERTIES);
            var options = field.get("options");
            if (options != null && !options.isArray()) throw new IllegalArgumentException("Invalid field options");
            var choices = options == null ? null : new ArrayList<String>();
            if (options != null) options.forEach(option -> choices.add(text(option)));
            fields.add(new TemplateConfiguration.Field(text(field.get("key")), field.get("required").booleanValue(),
                    field.has("hint") ? text(field.get("hint")) : null,
                    field.has("group") ? text(field.get("group")) : null, choices));
        }
        List<String> sections = new ArrayList<>();
        for (JsonNode section : sectionsNode) {
            sections.add(text(section));
        }
        return new TemplateConfiguration(text(root.get("templateId")), text(root.get("documentType")),
                version.intValue(), text(root.get("source")), text(root.get("applicability")),
                fields, sections, layout(root.get("layout")));
    }

    private static TemplateConfiguration.Layout layout(JsonNode node) {
        if (node == null) {
            return null;
        }
        if (!node.isObject() || !node.path("headings").isObject()) {
            throw new IllegalArgumentException("Invalid template configuration");
        }
        rejectUnsupportedProperties(node, LAYOUT_PROPERTIES);
        Map<String, String> headings = new HashMap<>();
        for (var heading : node.get("headings").properties()) {
            headings.put(heading.getKey(), text(heading.getValue()));
        }
        String narrative = node.has("narrativeSection") ? text(node.get("narrativeSection")) : null;
        String contractDigest = node.has("contractDocxSha256") ? text(node.get("contractDocxSha256")) : null;
        var originalContract = node.get("originalContract");
        if (originalContract != null && !originalContract.isBoolean()) {
            throw new IllegalArgumentException("Invalid contract layout mode");
        }
        return new TemplateConfiguration.Layout(text(node.get("title")), headings,
                courtForm(node.get("courtForm")), narrative, contractDigest,
                originalContract == null ? null : originalContract.booleanValue());
    }

    private static TemplateConfiguration.CourtForm courtForm(JsonNode node) {
        if (node == null) return null;
        if (!node.isObject() || !node.path("slots").isArray() || !node.path("fields").isArray()) {
            throw new IllegalArgumentException("Invalid court document template configuration");
        }
        rejectUnsupportedProperties(node, Set.of("sha256", "slots", "fields", "preservePartyTypeRows"));
        var preservePartyTypeRows = node.get("preservePartyTypeRows");
        if (preservePartyTypeRows != null && !preservePartyTypeRows.isBoolean()) {
            throw new IllegalArgumentException("Invalid party row layout rule");
        }
        List<String> slots = new ArrayList<>();
        for (JsonNode slot : node.get("slots")) slots.add(text(slot));
        List<TemplateConfiguration.CourtField> fields = new ArrayList<>();
        for (JsonNode field : node.get("fields")) {
            rejectUnsupportedProperties(field, Set.of("path", "label", "type", "required", "options", "when", "equalsValue"));
            if (!field.path("required").isBoolean() || !field.path("options").isArray()) {
                throw new IllegalArgumentException("Invalid court document field");
            }
            List<String> options = new ArrayList<>();
            for (JsonNode option : field.get("options")) options.add(text(option));
            fields.add(new TemplateConfiguration.CourtField(text(field.get("path")), text(field.get("label")),
                    TemplateConfiguration.CourtFieldType.valueOf(text(field.get("type"))),
                    field.get("required").booleanValue(), options,
                    field.path("when").isNull() || !field.has("when") ? null : text(field.get("when")),
                    field.path("equalsValue").isNull() || !field.has("equalsValue") ? null : text(field.get("equalsValue"))));
        }
        return new TemplateConfiguration.CourtForm(text(node.get("sha256")), slots, fields,
                preservePartyTypeRows == null ? null : preservePartyTypeRows.booleanValue());
    }

    private static String text(JsonNode node) {
        if (node == null || !node.isString()) {
            throw new IllegalArgumentException("Invalid template configuration");
        }
        return node.stringValue();
    }

    private static void rejectUnsupportedProperties(JsonNode node, Set<String> allowed) {
        if (!allowed.containsAll(node.propertyNames())) {
            throw new IllegalArgumentException("Invalid template configuration");
        }
    }
}

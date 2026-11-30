package com.cceased.legaldocuments.template;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Loads a caller-supplied JSON value. This local input shape is for component development,
 * not an approved shared configuration format. Loading does not publish a template or
 * establish its legal applicability.
 */
public final class TemplateConfigLoader {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Set<String> TEMPLATE_PROPERTIES = Set.of(
            "templateId", "documentType", "versionNo", "source", "applicability", "fields", "sections");
    private static final Set<String> FIELD_PROPERTIES = Set.of("key", "required");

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
            fields.add(new TemplateConfiguration.Field(text(field.get("key")), field.get("required").booleanValue()));
        }
        List<String> sections = new ArrayList<>();
        for (JsonNode section : sectionsNode) {
            sections.add(text(section));
        }
        return new TemplateConfiguration(text(root.get("templateId")), text(root.get("documentType")),
                version.intValue(), text(root.get("source")), text(root.get("applicability")), fields, sections);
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

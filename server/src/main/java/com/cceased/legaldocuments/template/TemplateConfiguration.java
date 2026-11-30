package com.cceased.legaldocuments.template;

import java.util.List;
import java.util.HashSet;
import java.util.Set;

/** A local configuration value; publication and legal applicability are decided elsewhere. */
public record TemplateConfiguration(String templateId, String documentType, int versionNo,
                                    String source, String applicability,
                                    List<Field> fields, List<String> sections) {
    public TemplateConfiguration {
        requireText(templateId);
        requireText(documentType);
        requireText(source);
        requireText(applicability);
        if (versionNo <= 0 || fields == null || sections == null) {
            throw new IllegalArgumentException("Invalid template configuration");
        }
        Set<String> fieldKeys = new HashSet<>();
        for (Field field : fields) {
            if (field == null || !fieldKeys.add(field.key())) {
                throw new IllegalArgumentException("Invalid template configuration");
            }
        }
        Set<String> sectionKeys = new HashSet<>();
        for (String section : sections) {
            requireText(section);
            if (!sectionKeys.add(section)) {
                throw new IllegalArgumentException("Invalid template configuration");
            }
        }
        fields = List.copyOf(fields);
        sections = List.copyOf(sections);
    }

    public record Field(String key, boolean required) {
        public Field {
            requireText(key);
        }
    }

    private static void requireText(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Invalid template configuration");
        }
    }
}

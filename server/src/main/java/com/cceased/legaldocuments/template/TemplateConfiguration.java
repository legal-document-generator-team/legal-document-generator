package com.cceased.legaldocuments.template;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Versioned configuration shared by the twelve document types. */
public record TemplateConfiguration(String templateId, String documentType, int versionNo,
                                    String source, String applicability, List<Field> fields,
                                    List<String> sections, Layout layout) {
    public TemplateConfiguration(String templateId, String documentType, int versionNo, String source,
                                 String applicability, List<Field> fields, List<String> sections) {
        this(templateId, documentType, versionNo, source, applicability, fields, sections, null);
    }

    public TemplateConfiguration {
        requireNonBlank(templateId);
        requireNonBlank(documentType);
        requireNonBlank(source);
        requireNonBlank(applicability);
        if (versionNo <= 0 || fields == null || sections == null) {
            throw invalid();
        }
        Set<String> fieldKeys = new HashSet<>();
        for (Field field : fields) {
            if (field == null || !fieldKeys.add(field.key())) {
                throw invalid();
            }
        }
        Set<String> sectionKeys = new HashSet<>();
        for (String section : sections) {
            requireNonBlank(section);
            if (!sectionKeys.add(section)) {
                throw invalid();
            }
        }
        if (layout != null) {
            requireKey(templateId);
            requireKey(documentType);
            requireText(source);
            requireText(applicability);
            fields.forEach(field -> requireKey(field.key()));
            if (sectionKeys.isEmpty() || !sectionKeys.equals(layout.headings().keySet())) {
                throw invalid();
            }
        }
        fields = List.copyOf(fields);
        sections = List.copyOf(sections);
    }

    public record Field(String key, boolean required) {
        public Field {
            requireNonBlank(key);
        }
    }

    /** Headings are resolved by key. Only the configuration's sections list controls output order. */
    public record Layout(String title, Map<String, String> headings) {
        public Layout {
            requireText(title);
            if (headings == null) {
                throw invalid();
            }
            headings.forEach((key, heading) -> {
                requireKey(key);
                requireText(heading);
            });
            headings = Map.copyOf(headings);
        }
    }

    static void requireKey(String value) {
        requireText(value);
        if (!value.equals(value.strip()) || value.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid();
        }
    }

    private static void requireText(String value) {
        requireNonBlank(value);
        if (!value.codePoints().allMatch(TemplateConfiguration::validText)) {
            throw invalid();
        }
    }

    private static void requireNonBlank(String value) {
        if (value == null || value.isBlank()) {
            throw invalid();
        }
    }

    private static boolean validText(int codePoint) {
        return codePoint == 0x9 || codePoint == 0xa || codePoint == 0xd
                || (codePoint >= 0x20 && codePoint <= 0xd7ff)
                || (codePoint >= 0xe000 && codePoint <= 0xfffd)
                || codePoint >= 0x10000;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid template configuration");
    }
}

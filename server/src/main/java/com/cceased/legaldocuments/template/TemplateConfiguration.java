package com.cceased.legaldocuments.template;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.HashSet;
import java.util.HashMap;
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
            if (layout.courtForm() != null && !"D01".equals(documentType)) throw invalid();
            if (layout.contractDocxSha256() != null && (!Set.of("D09", "D10").contains(documentType)
                    || fields.stream().anyMatch(field -> !sectionKeys.contains(field.key())))) throw invalid();
            if (Boolean.TRUE.equals(layout.originalContract())
                    && (layout.contractDocxSha256() == null || !fieldKeys.equals(sectionKeys))) throw invalid();
        }
        fields = List.copyOf(fields);
        sections = List.copyOf(sections);
    }

    public static boolean supportsDocumentType(String documentType) {
        return Set.of("D01", "D09", "D10").contains(documentType);
    }

    public record Field(String key, boolean required, @JsonInclude(JsonInclude.Include.NON_NULL) String hint,
                        @JsonInclude(JsonInclude.Include.NON_NULL) String group,
                        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> options) {
        public Field(String key, boolean required) {
            this(key, required, null);
        }
        public Field(String key, boolean required, String hint) {
            this(key, required, hint, null, null);
        }

        public Field {
            requireNonBlank(key);
            if (hint != null) requireText(hint);
            if (group != null) requireText(group);
            if (options != null) {
                options = List.copyOf(options);
                options.forEach(TemplateConfiguration::requireNonBlank);
                if (options.isEmpty() || new HashSet<>(options).size() != options.size()) throw invalid();
            }
        }
    }

    /** Headings are resolved by key. Only the configuration's sections list controls output order. */
    public record Layout(String title, Map<String, String> headings,
                         @JsonInclude(JsonInclude.Include.NON_NULL) CourtForm courtForm,
                         @JsonInclude(JsonInclude.Include.NON_NULL) String narrativeSection,
                         @JsonInclude(JsonInclude.Include.NON_NULL) String contractDocxSha256,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Boolean originalContract) {
        public Layout(String title, Map<String, String> headings, CourtForm courtForm, String narrativeSection,
                      String contractDocxSha256) {
            this(title, headings, courtForm, narrativeSection, contractDocxSha256, null);
        }

        public Layout(String title, Map<String, String> headings, CourtForm courtForm, String narrativeSection) {
            this(title, headings, courtForm, narrativeSection, null);
        }

        public Layout(String title, Map<String, String> headings, CourtForm courtForm) {
            this(title, headings, courtForm, null);
        }
        public Layout(String title, Map<String, String> headings) {
            this(title, headings, null);
        }

        public Layout {
            requireText(title);
            if (headings == null) {
                throw invalid();
            }
            headings.forEach((key, heading) -> {
                requireKey(key);
                requireText(heading);
            });
            if (narrativeSection != null && (courtForm != null || !headings.containsKey(narrativeSection))) {
                throw invalid();
            }
            if (contractDocxSha256 != null
                    && (courtForm != null || !contractDocxSha256.matches("[0-9a-f]{64}"))) throw invalid();
            headings = Map.copyOf(headings);
        }
    }

    /** The file is addressed by digest within the deployment's approved template directory. */
    public record CourtForm(String sha256, List<String> slots, List<CourtField> fields,
                            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean preservePartyTypeRows) {
        public CourtForm(String sha256, List<String> slots, List<CourtField> fields) {
            this(sha256, slots, fields, null);
        }

        public CourtForm {
            if (sha256 == null || !sha256.matches("[0-9a-f]{64}") || slots == null || slots.isEmpty()
                    || !slots.stream().allMatch(slot -> slot != null && slot.matches(
                            "\\{\\{[#.a-zA-Z0-9_]+(?:=[^{}]+)?}}"))
                    || new HashSet<>(slots).size() != slots.size()) {
                throw invalid();
            }
            slots = List.copyOf(slots);
            fields = List.copyOf(fields);
            Map<String, CourtField> byPath = new HashMap<>();
            for (CourtField field : fields) {
                if (byPath.putIfAbsent(field.path(), field) != null) throw invalid();
            }
            for (CourtField field : fields) {
                Set<String> chain = new HashSet<>();
                while (field.when() != null) {
                    if (!chain.add(field.path())) throw invalid();
                    CourtField parent = byPath.get(field.when());
                    if (parent == null || !parent.options().contains(field.equalsValue())) throw invalid();
                    field = parent;
                }
            }
        }
    }

    public enum CourtFieldType { TEXT, DATE, PARTIAL_DATE, AMOUNT, RATE, CHOICE, MULTIPLE, REFERENCES }

    public record CourtField(String path, String label, CourtFieldType type, boolean required,
                             List<String> options, String when, String equalsValue) {
        public CourtField {
            if (path == null || !path.matches("[a-zA-Z][a-zA-Z0-9_]*(?:\\.(?:[a-zA-Z][a-zA-Z0-9_]*|\\*))*")
                    || type == null || options == null || (when == null) != (equalsValue == null)) throw invalid();
            requireText(label);
            options.forEach(TemplateConfiguration::requireText);
            if ((type == CourtFieldType.CHOICE || type == CourtFieldType.MULTIPLE) != !options.isEmpty()) throw invalid();
            options = List.copyOf(options);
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

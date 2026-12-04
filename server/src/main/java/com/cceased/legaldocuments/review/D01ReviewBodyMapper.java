package com.cceased.legaldocuments.review;

import com.cceased.legaldocuments.document.DocumentCommandException;
import com.cceased.legaldocuments.document.D01CourtContent;
import com.cceased.legaldocuments.document.DraftSections;
import com.cceased.legaldocuments.document.DocumentCommandException.Code;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

/**
 * Confirmed D01 mapping (徐, 2026-12-02): party -> parties, claim -> claims, facts -> facts,
 * evidence -> evidence. The title comes from the exact published layout; signature stays an
 * empty string so the reviewed section is present without inventing content. Unknown codes,
 * duplicate targets, a missing/non-D01 publication or an empty body are rejected with the
 * existing safe 422 validation responses.
 */
public final class D01ReviewBodyMapper implements ReviewBodyMapper {
    public static final Map<String, String> CODE_TO_SECTION = Map.ofEntries(
            Map.entry("party", "parties"),
            Map.entry("plaintiff", "parties"),
            Map.entry("plaintiffName", "parties"),
            Map.entry("defendant", "parties"),
            Map.entry("defendantName", "parties"),
            Map.entry("claim", "claims"),
            Map.entry("claims", "claims"),
            Map.entry("claimAmount", "claims"),
            Map.entry("facts", "facts"),
            Map.entry("evidence", "evidence"));

    private final TemplatePublicationStore publications;

    public D01ReviewBodyMapper(TemplatePublicationStore publications) {
        this.publications = Objects.requireNonNull(publications, "publications");
    }

    /** Test/legacy fixture: maps known codes and section-shaped elements, ignoring other shapes. */
    public static ReviewBodyMapper fixture() {
        return (connection, templateVersionId, elements) -> {
            Map<String, String> sections = new LinkedHashMap<>();
            if (elements == null) {
                return sections;
            }
            for (JsonNode element : elements) {
                if (!element.isObject()) {
                    continue;
                }
                String section = null;
                JsonNode sectionNode = element.get("section");
                if (sectionNode != null && sectionNode.isString()) {
                    section = sectionNode.stringValue();
                } else {
                    JsonNode code = element.get("code");
                    if (code != null && code.isString()) {
                        section = CODE_TO_SECTION.get(code.stringValue());
                    }
                }
                JsonNode value = element.get("value");
                if (section == null || value == null || !value.isString()) {
                    continue;
                }
                append(sections, section, value.stringValue());
            }
            return sections;
        };
    }

    @Override
    public Map<String, JsonNode> structured(Connection connection, UUID templateVersionId, ArrayNode elements)
            throws SQLException {
        var template = publications.find(connection, templateVersionId)
                .orElseThrow(D01ReviewBodyMapper::notApplicable).configuration();
        return template.layout() != null && template.layout().courtForm() != null
                ? D01CourtContent.freeze(template, elements) : Map.of();
    }

    @Override
    public Map<String, String> map(Connection connection, UUID templateVersionId, ArrayNode elements)
            throws SQLException {
        Publication publication = publications.find(connection, templateVersionId)
                .orElseThrow(D01ReviewBodyMapper::notApplicable);
        return mapValues(publication.configuration(), elements);
    }

    public static Map<String, String> mapValues(TemplateConfiguration configuration, ArrayNode elements) {
        if (!TemplateConfiguration.supportsDocumentType(configuration.documentType())) {
            throw notApplicable();
        }
        boolean legacyComplaint = "D01".equals(configuration.documentType());
        List<String> sections = configuration.sections();
        Map<String, String> values = new LinkedHashMap<>();
        for (String section : sections) {
            values.put(section, "");
        }
        if (sections.contains("title")) {
            String title = configuration.layout() == null ? "" : configuration.layout().title();
            values.put("title", title);
        }
        if (elements == null || elements.isEmpty()) {
            throw invalid();
        }
        for (JsonNode element : elements) {
            if (!element.isObject()) {
                throw invalid();
            }
            String section;
            JsonNode sectionNode = element.get("section");
            if (sectionNode != null) {
                // Exact section-shaped generated/legacy bodies are accepted only for a real
                // published section; they are not a code -> section mapping.
                if (!sectionNode.isString()) {
                    throw invalid();
                }
                section = sectionNode.stringValue();
            } else {
                JsonNode code = element.get("code");
                if (code == null || !code.isString()) {
                    throw invalid();
                }
                section = legacyComplaint ? CODE_TO_SECTION.get(code.stringValue()) : code.stringValue();
            }
            if (section == null || !values.containsKey(section)) {
                throw invalid();
            }
            String value = value(element);
            if (value.isEmpty()) {
                continue;
            }
            if ("title".equals(section)) {
                values.put("title", value);
            } else {
                // Several ordinary codes may legitimately target the same section, notably
                // plaintiff/defendant -> parties. Combine in input order instead of rejecting.
                append(values, section, value);
            }
        }
        return Collections.unmodifiableMap(values);
    }

    @Override
    public Map<String, JsonNode> withDraftSections(Connection connection, UUID templateVersionId,
                                                   ArrayNode elements, tools.jackson.databind.node.ObjectNode edits)
            throws SQLException {
        var template = publications.find(connection, templateVersionId)
                .orElseThrow(D01ReviewBodyMapper::notApplicable).configuration();
        return DraftSections.apply(template, DraftSections.confirmed(template, elements), edits);
    }

    private static void append(Map<String, String> sections, String section, String value) {
        if (value.isEmpty()) {
            return;
        }
        String current = sections.get(section);
        sections.put(section, current == null || current.isEmpty() ? value : current + "；" + value);
    }

    private static String value(JsonNode element) {
        JsonNode node = element.get("value");
        if (node == null || !node.isString()) {
            throw invalid();
        }
        return node.stringValue();
    }

    private static DocumentCommandException invalid() {
        return new DocumentCommandException(Code.VALIDATION_FAILED,
                "Element cannot be mapped to a reviewed section");
    }

    private static DocumentCommandException notApplicable() {
        return new DocumentCommandException(Code.TEMPLATE_NOT_APPLICABLE, "Template not applicable");
    }
}

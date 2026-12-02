package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

/**
 * T14/T16-D01 runtime binding: the exact published template version is read through the
 * existing publication port. Content checks are structural only; this class does not decide
 * legal fields or map client {@code code} values to export sections.
 */
public final class JdbcTemplateBinding implements TemplateBinding {
    private static final String D01 = "D01";
    private static final Set<String> SOURCE_KINDS = Set.of("INPUT", "MANUAL", "UNKNOWN");

    private final JdbcSessionService.Connections connections;
    private final TemplatePublicationStore publications;

    public JdbcTemplateBinding(JdbcSessionService.Connections connections, TemplatePublicationStore publications) {
        this.connections = Objects.requireNonNull(connections, "connections");
        this.publications = Objects.requireNonNull(publications, "publications");
    }

    @Override
    public boolean isPublishedAndApplicable(UUID templateVersionId) {
        if (templateVersionId == null) {
            return false;
        }
        Publication publication = find(templateVersionId);
        return publication != null && applicable(publication);
    }

    @Override
    public List<String> validateContent(UUID templateVersionId, DraftPatchMerger.DraftContent content) {
        Publication publication = find(templateVersionId);
        if (publication == null || !applicable(publication)) {
            return List.of("TEMPLATE_NOT_APPLICABLE");
        }
        if (content == null) {
            return List.of();
        }
        ArrayNode elements = content.elements();
        if (elements == null) {
            return List.of();
        }
        Set<String> issues = new LinkedHashSet<>();
        Set<String> codes = new HashSet<>();
        Set<String> sections = new HashSet<>();
        for (JsonNode element : elements) {
            if (!element.isObject()) {
                issues.add("ELEMENT_SHAPE_INVALID");
                continue;
            }
            JsonNode value = element.get("value");
            if (value == null || !value.isString()) {
                issues.add("ELEMENT_SHAPE_INVALID");
                continue;
            }
            JsonNode code = element.get("code");
            JsonNode section = element.get("section");
            if (code != null && section != null) {
                issues.add("ELEMENT_SHAPE_INVALID");
                continue;
            }
            if (code != null) {
                if (!text(code)) {
                    issues.add("ELEMENT_SHAPE_INVALID");
                } else if (!codes.add(code.stringValue())) {
                    issues.add("ELEMENT_CODE_DUPLICATE");
                }
                validateSource(element.get("source"), issues);
            } else if (section != null) {
                if (!text(section) || !sections.add(section.stringValue())) {
                    issues.add("ELEMENT_SHAPE_INVALID");
                }
            } else {
                issues.add("ELEMENT_SHAPE_INVALID");
            }
        }
        return List.copyOf(issues);
    }

    private Publication find(UUID templateVersionId) {
        Connection connection = null;
        try {
            connection = connections.open();
            connection.setAutoCommit(false);
            Optional<Publication> found = publications.find(connection, templateVersionId);
            connection.rollback();
            return found.orElse(null);
        } catch (SQLException failure) {
            throw new IllegalStateException("Template binding lookup failed", failure);
        } finally {
            close(connection);
        }
    }

    private static boolean applicable(Publication publication) {
        return D01.equals(publication.configuration().documentType())
                && !publication.configuration().sections().isEmpty();
    }

    private static void validateSource(JsonNode source, Set<String> issues) {
        if (source == null || !source.isObject()) {
            issues.add("ELEMENT_SOURCE_INVALID");
            return;
        }
        JsonNode kind = source.get("kind");
        if (kind == null || !kind.isString() || !SOURCE_KINDS.contains(kind.stringValue())) {
            issues.add("ELEMENT_SOURCE_INVALID");
        }
        Long start = offset(source, "startUtf16", issues);
        Long end = offset(source, "endUtf16", issues);
        if (start != null && end != null && start > end) {
            issues.add("ELEMENT_SOURCE_INVALID");
        }
    }

    private static Long offset(JsonNode source, String name, Set<String> issues) {
        if (!source.has(name)) {
            return null;
        }
        JsonNode node = source.get(name);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0) {
            issues.add("ELEMENT_SOURCE_INVALID");
            return null;
        }
        return node.longValue();
    }

    private static boolean text(JsonNode node) {
        return node.isString() && !node.stringValue().isBlank();
    }

    private static void close(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // The lookup result or its failure has already been decided.
        }
    }
}

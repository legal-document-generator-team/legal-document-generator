package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Uses the deployment-selected publication for new documents, and the bound publication for existing ones. */
public final class D01PublishedTemplate implements TemplateBinding {
    private final TemplatePublicationStore publications;
    private final Map<String, UUID> selectedVersions;

    D01PublishedTemplate(TemplatePublicationStore publications, UUID selectedVersionId) {
        this(publications, Map.of("D01", selectedVersionId));
    }

    D01PublishedTemplate(TemplatePublicationStore publications, Map<String, UUID> selectedVersions) {
        this.publications = publications;
        this.selectedVersions = new LinkedHashMap<>(selectedVersions);
    }

    List<UUID> selectedVersionIds() {
        return selectedVersions.values().stream().distinct().toList();
    }

    Optional<TemplateConfiguration> findSelected(Connection connection, UUID versionId) throws SQLException {
        return find(connection, versionId)
                .filter(configuration -> versionId.equals(selectedVersions.get(configuration.documentType())));
    }

    @Override
    public Optional<TemplateConfiguration> find(Connection connection, UUID versionId) throws SQLException {
        return publications.find(connection, versionId)
                .map(publication -> publication.configuration())
                .filter(configuration -> TemplateConfiguration.supportsDocumentType(configuration.documentType()) && configuration.layout() != null);
    }

    @Override
    public boolean isPublishedAndApplicable(UUID versionId) {
        throw new IllegalStateException("Publication lookup requires the caller's transaction");
    }

    @Override
    public List<String> validateContent(UUID versionId, DraftPatchMerger.DraftContent content) {
        throw new IllegalStateException("Publication lookup requires the caller's transaction");
    }

    @Override
    public boolean isPublishedAndApplicable(Connection connection, UUID versionId) throws SQLException {
        return findSelected(connection, versionId).isPresent();
    }

    @Override
    public List<String> validateContent(Connection connection, UUID versionId, DraftPatchMerger.DraftContent content)
            throws SQLException {
        TemplateConfiguration configuration = find(connection, versionId).orElseThrow(() ->
                new DocumentCommandException(DocumentCommandException.Code.TEMPLATE_NOT_APPLICABLE,
                        "Template not applicable"));
        if (configuration.layout().courtForm() != null) {
            return D01CourtContent.issues(configuration, content.elements(), true);
        }
        Map<String, TemplateConfiguration.Field> fields = new HashMap<>();
        for (var field : configuration.fields()) fields.put(field.key(), field);
        Map<String, JsonNode> saved = new HashMap<>();
        List<String> issues = new ArrayList<>();
        if (content.elements() != null) {
            for (JsonNode element : content.elements()) {
                String code = element.path("code").asString("");
                String sourceKind = element.path("sourceKind").asString("");
                if (!fields.containsKey(code) || !element.path("value").isString()
                        || !element.path("pending").isBoolean()
                        || !List.of("INPUT", "MANUAL", "UNKNOWN").contains(sourceKind)) {
                    issues.add("elements");
                } else if (saved.putIfAbsent(code, element) != null) {
                    issues.add(code);
                }
            }
        }
        for (var field : configuration.fields()) {
            JsonNode element = saved.get(field.key());
            boolean empty = element == null || element.path("value").asString().isBlank();
            if ((field.required() && empty) || (!empty && (element.path("pending").asBoolean()
                    || element.path("sourceKind").asString().equals("UNKNOWN")
                    || (field.options() != null && !field.options().contains(element.path("value").asString()))))) {
                issues.add(field.key());
            }
        }
        return issues.stream().distinct().toList();
    }
}

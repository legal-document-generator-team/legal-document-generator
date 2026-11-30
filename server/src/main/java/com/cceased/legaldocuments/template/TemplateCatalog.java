package com.cceased.legaldocuments.template;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A snapshot of supplied configurations. A lookup alone does not establish that a
 * template is published, applicable or authorized for the caller.
 */
public final class TemplateCatalog {
    private final Map<Key, TemplateConfiguration> configurations;

    public TemplateCatalog(Collection<TemplateConfiguration> configurations) {
        Objects.requireNonNull(configurations, "configurations");
        Map<Key, TemplateConfiguration> byVersion = new HashMap<>();
        Map<String, String> templateTypes = new HashMap<>();
        for (TemplateConfiguration configuration : configurations) {
            Objects.requireNonNull(configuration, "configuration");
            String knownType = templateTypes.putIfAbsent(configuration.templateId(), configuration.documentType());
            if (knownType != null && !knownType.equals(configuration.documentType())) {
                throw new IllegalArgumentException("Conflicting template types");
            }
            var key = new Key(configuration.templateId(), configuration.versionNo());
            if (byVersion.putIfAbsent(key, configuration) != null) {
                throw new IllegalArgumentException("Duplicate template version");
            }
        }
        this.configurations = Map.copyOf(byVersion);
    }

    public Optional<TemplateConfiguration> find(String documentType, String templateId, int versionNo) {
        if (documentType == null || templateId == null || versionNo <= 0) {
            return Optional.empty();
        }
        return Optional.ofNullable(configurations.get(new Key(templateId, versionNo)))
                .filter(configuration -> configuration.documentType().equals(documentType));
    }

    private record Key(String templateId, int versionNo) { }
}

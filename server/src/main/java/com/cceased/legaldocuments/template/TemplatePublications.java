package com.cceased.legaldocuments.template;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Metadata shared by the publication use case and its persistence adapters. */
public final class TemplatePublications {
    private static final Pattern DOCUMENT_TYPE = Pattern.compile("D(?:0[1-9]|1[0-2])");

    private TemplatePublications() {}

    public record Publication(UUID templateVersionId, TemplateConfiguration configuration,
                              UUID publishedBy, Instant publishedAt) {
        public Publication {
            Objects.requireNonNull(templateVersionId);
            requirePublishable(configuration);
            Objects.requireNonNull(publishedBy);
            publishedAt = Objects.requireNonNull(publishedAt).truncatedTo(ChronoUnit.MICROS);
        }
    }

    static void requirePublishable(TemplateConfiguration configuration) {
        if (configuration == null || configuration.layout() == null) {
            throw new IllegalArgumentException("Template configuration is incomplete for publication");
        }
        requireTemplateKey(configuration.documentType(), configuration.templateId());
    }

    static void requireTemplateKey(String documentType, String templateId) {
        if (documentType == null || !DOCUMENT_TYPE.matcher(documentType).matches()) {
            throw new IllegalArgumentException("Invalid document type");
        }
        TemplateConfiguration.requireKey(templateId);
        if (templateId.getBytes(StandardCharsets.UTF_8).length > 255) {
            throw new IllegalArgumentException("Invalid template identifier");
        }
    }
}

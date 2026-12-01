package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Publication and trusted internal queries. External callers require their own authorized entry point. */
public interface TemplatePublicationService {
    record PublishRequest(UUID templateVersionId, TemplateConfiguration configuration) {}

    Publication publish(String bearerToken, PublishRequest request);
    Optional<Publication> find(UUID templateVersionId);
    Optional<Publication> find(String documentType, String templateId, int versionNo);
    List<Publication> listHistory(String documentType, String templateId);
}

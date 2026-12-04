package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.auth.JdbcSessionService.Principal;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationService.ApprovalEvidence;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationService.ApprovalPolicy;
import com.cceased.legaldocuments.template.TemplatePublicationService.PublishRequest;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One deployment-supplied immutable approval and its exact publication candidate. */
public final class D01PublicationRegistration implements ApprovalPolicy {
    private static final Set<String> NONCOMMERCIAL_MVP_TYPES = Set.of("D09", "D10");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private record RegistryFile(UUID templateVersionId, UUID publisherAccountId, UUID approvedBy,
                                String approvedAt, String configurationDigest, String configurationReference,
                                String professionalReviewReference, String projectApprovalReference,
                                JsonNode configuration) {}

    private final UUID publisherAccountId;
    private final TemplateConfiguration configuration;
    private final ApprovalEvidence evidence;

    private D01PublicationRegistration(RegistryFile file, UUID selectedVersionId, boolean projectPublication)
            throws IOException {
        configuration = new TemplateConfigLoader().load(
                new ByteArrayInputStream(JSON.writeValueAsBytes(file.configuration())));
        publisherAccountId = file.publisherAccountId();
        evidence = new ApprovalEvidence(file.templateVersionId(), configuration.documentType(),
                configuration.templateId(), configuration.versionNo(), file.configurationDigest(),
                file.configurationReference(), file.approvedBy(), Instant.parse(file.approvedAt()),
                file.professionalReviewReference(), file.projectApprovalReference());
        String type = configuration.documentType();
        boolean validPublicationScope = "D01".equals(type) || projectPublication
                && (NONCOMMERCIAL_MVP_TYPES.contains(type) || file.professionalReviewReference() != null);
        if (publisherAccountId == null || !validPublicationScope
                || !selectedVersionId.equals(evidence.templateVersionId())
                || evidence.approvedAt().isAfter(Instant.now())
                || !evidence.configurationDigest().equals(
                        JdbcTemplatePublicationService.configurationDigest(configuration))
                || !evidence.auditReference().matches("[\\x21-\\x7E]{1,255}")) {
            throw new IllegalArgumentException("Invalid template publication registration");
        }
    }

    public static D01PublicationRegistration load(Path path, UUID selectedVersionId) {
        return load(path, selectedVersionId, false);
    }

    static D01PublicationRegistration loadForProject(Path path, UUID selectedVersionId) {
        return load(path, selectedVersionId, true);
    }

    private static D01PublicationRegistration load(Path path, UUID selectedVersionId, boolean projectPublication) {
        try (var input = Files.newInputStream(path)) {
            return new D01PublicationRegistration(JSON.readValue(input, RegistryFile.class), selectedVersionId,
                    projectPublication);
        } catch (IOException | RuntimeException failure) {
            // Configuration and approval details are kept out of application logs.
            throw new IllegalStateException("Template publication registration is missing or invalid");
        }
    }

    public PublishRequest request(UUID templateVersionId) {
        return new PublishRequest(templateVersionId, configuration);
    }

    @Override
    public boolean mayPublish(Connection connection, Principal principal, String documentType, String templateId) {
        return publisherAccountId.equals(principal.userId()) && evidence.documentType().equals(documentType)
                && evidence.templateId().equals(templateId);
    }

    @Override
    public Optional<ApprovalEvidence> findApproval(Connection connection, UUID templateVersionId) {
        return evidence.templateVersionId().equals(templateVersionId) ? Optional.of(evidence) : Optional.empty();
    }

    ApprovalEvidence requireEvidence(Connection connection, Publication publication) throws SQLException {
        return findApproval(connection, publication.templateVersionId())
                .filter(entry -> publisherAccountId.equals(publication.publishedBy())
                        && configuration.equals(publication.configuration()))
                .orElseThrow(() -> new SQLException("Template publication approval does not match"));
    }
}

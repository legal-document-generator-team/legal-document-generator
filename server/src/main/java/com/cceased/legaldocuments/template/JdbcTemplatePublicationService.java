package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.document.DocumentCommandException;
import com.cceased.legaldocuments.template.TemplatePublicationStore.PublicationConflictException;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static com.cceased.legaldocuments.document.DocumentCommandException.Code.*;

/** Transactional T14 use cases. Deployment must supply an approved qualification and evidence provider. */
public final class JdbcTemplatePublicationService implements TemplatePublicationService {
    /**
     * Trusted deployment input. Qualification must explicitly cover the authenticated principal
     * and exact template scope. Document grants and ordinary input/review roles confer no
     * publication qualification. The evidence lookup must use this transaction and a registration
     * immutable for the candidate UUID, or locked against change until transaction completion.
     * The provider must verify the approver, approval time and immutable configuration and
     * publication-evidence references against that trusted registration. The publication store
     * must be able to resolve the same registration when it appends audit.
     */
    public interface ApprovalPolicy {
        boolean mayPublish(Connection connection, JdbcSessionService.Principal principal,
                           String documentType, String templateId) throws SQLException;
        Optional<ApprovalEvidence> findApproval(Connection connection, UUID templateVersionId) throws SQLException;
    }

    public record ApprovalEvidence(UUID templateVersionId, String documentType, String templateId, int versionNo,
                                   String configurationDigest, String configurationReference, UUID approvedBy,
                                   Instant approvedAt, String professionalReviewReference,
                                   String projectApprovalReference) {
        public ApprovalEvidence(UUID templateVersionId, String documentType, String templateId, int versionNo,
                                String configurationDigest, String configurationReference, UUID approvedBy,
                                Instant approvedAt, String professionalReviewReference) {
            this(templateVersionId, documentType, templateId, versionNo, configurationDigest, configurationReference,
                    approvedBy, approvedAt, professionalReviewReference, null);
        }

        public ApprovalEvidence {
            Objects.requireNonNull(templateVersionId);
            TemplatePublications.requireTemplateKey(documentType, templateId);
            Objects.requireNonNull(approvedBy);
            Objects.requireNonNull(approvedAt);
            if (versionNo <= 0 || configurationDigest == null || !configurationDigest.matches("[0-9a-f]{64}")
                    || configurationReference == null || configurationReference.isBlank()
                    || (professionalReviewReference == null) == (projectApprovalReference == null)
                    || (professionalReviewReference != null && professionalReviewReference.isBlank())
                    || (projectApprovalReference != null && projectApprovalReference.isBlank())) {
                throw new IllegalArgumentException("Invalid template approval evidence");
            }
        }

        String auditReference() {
            return projectApprovalReference == null ? professionalReviewReference
                    : "PROJECT_APPROVAL:" + projectApprovalReference;
        }

        private boolean matches(PublishRequest request) {
            var config = request.configuration();
            return templateVersionId.equals(request.templateVersionId())
                    && documentType.equals(config.documentType()) && templateId.equals(config.templateId())
                    && versionNo == config.versionNo()
                    && configurationDigest.equals(JdbcTemplatePublicationService.configurationDigest(config));
        }

        @Override
        public String toString() {
            return "ApprovalEvidence[redacted]";
        }
    }

    private static final ApprovalPolicy PUBLICATION_DISABLED = new ApprovalPolicy() {
        @Override
        public boolean mayPublish(Connection connection, JdbcSessionService.Principal principal,
                                  String documentType, String templateId) {
            return false;
        }

        @Override
        public Optional<ApprovalEvidence> findApproval(Connection connection, UUID templateVersionId) {
            return Optional.empty();
        }
    };

    private static final JsonMapper CANONICAL_CONFIGURATION = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final JdbcSessionService.Connections connections;
    private final JdbcSessionService sessions;
    private final TemplatePublicationStore store;
    private final ApprovalPolicy approvals;
    private final Clock clock;

    /** Internal history remains available while deployment has no approved publication policy. */
    public static JdbcTemplatePublicationService withoutApprovalPolicy(JdbcSessionService.Connections connections,
            JdbcSessionService sessions, TemplatePublicationStore store, Clock clock) {
        return new JdbcTemplatePublicationService(connections, sessions, store, PUBLICATION_DISABLED, clock);
    }

    public JdbcTemplatePublicationService(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                                          TemplatePublicationStore store, ApprovalPolicy approvals, Clock clock) {
        this.connections = Objects.requireNonNull(connections);
        this.sessions = Objects.requireNonNull(sessions);
        this.store = Objects.requireNonNull(store);
        this.approvals = Objects.requireNonNull(approvals);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public Publication publish(String bearerToken, PublishRequest request) {
        return publish(bearerToken, request, UUID.randomUUID());
    }

    /** Trusted management entries may propagate their server-generated request ID. */
    public Publication publish(String bearerToken, PublishRequest request, UUID requestId) {
        if (request == null || request.templateVersionId() == null || requestId == null) {
            throw invalidRequest();
        }
        var configuration = request.configuration();
        try {
            TemplatePublications.requirePublishable(configuration);
        } catch (IllegalArgumentException invalid) {
            throw invalidRequest();
        }
        return inTransaction(connection -> {
            var principal = sessions.authenticate(connection, bearerToken);
            if (!approvals.mayPublish(connection, principal, configuration.documentType(),
                    configuration.templateId())) {
                throw new DocumentCommandException(ACTION_FORBIDDEN, "Action forbidden");
            }
            var evidence = approvals.findApproval(connection, request.templateVersionId());
            if (evidence.isEmpty() || !evidence.get().matches(request)) {
                throw new DocumentCommandException(ILLEGAL_STATE, "Template approval is unavailable");
            }

            var publication = new Publication(request.templateVersionId(), configuration,
                    principal.userId(), clock.instant());
            store.append(connection, publication, requestId);
            return publication;
        });
    }

    @Override
    public Optional<Publication> find(UUID templateVersionId) {
        if (templateVersionId == null) {
            throw invalidRequest();
        }
        return inTransaction(connection -> store.find(connection, templateVersionId));
    }

    @Override
    public Optional<Publication> find(String documentType, String templateId, int versionNo) {
        validateKey(documentType, templateId);
        if (versionNo <= 0) {
            throw invalidRequest();
        }
        return inTransaction(connection -> store.find(connection, documentType, templateId, versionNo));
    }

    @Override
    public List<Publication> listHistory(String documentType, String templateId) {
        validateKey(documentType, templateId);
        return inTransaction(connection -> store.listHistory(connection, documentType, templateId).stream()
                .sorted(Comparator.comparingInt(publication -> publication.configuration().versionNo()))
                .toList());
    }

    /** SHA-256 of compact UTF-8 JSON with sorted object keys and original array order. */
    public static String configurationDigest(TemplateConfiguration configuration) {
        TemplatePublications.requirePublishable(configuration);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(CANONICAL_CONFIGURATION.writeValueAsBytes(configuration)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }

    private static void validateKey(String documentType, String templateId) {
        try {
            TemplatePublications.requireTemplateKey(documentType, templateId);
        } catch (IllegalArgumentException invalid) {
            throw invalidRequest();
        }
    }

    private <T> T inTransaction(Transaction<T> operation) {
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                T result = operation.apply(connection);
                connection.commit();
                return result;
            } catch (SQLException | PublicationConflictException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        } catch (JdbcSessionService.Rejected rejected) {
            throw new DocumentCommandException(UNAUTHENTICATED, "Authentication required");
        } catch (PublicationConflictException conflict) {
            throw new DocumentCommandException(ILLEGAL_STATE, "Template publication conflicts with an existing record");
        } catch (SQLException failure) {
            throw new DocumentCommandException(INTERNAL_ERROR, "Template publication storage failed");
        }
    }

    private static DocumentCommandException invalidRequest() {
        return new DocumentCommandException(INVALID_REQUEST, "Invalid template request");
    }

    @FunctionalInterface
    private interface Transaction<T> {
        T apply(Connection connection) throws SQLException, PublicationConflictException;
    }
}

package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.review.JdbcReviewBodyStore;
import com.cceased.legaldocuments.template.D01PublicationRegistration;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import java.time.Clock;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * The single formal T14 / T16-D01 backend assembly. It exists only when authentication is
 * explicitly enabled; the default application keeps the export route closed at the filter.
 *
 * <p>The export backend is unique: the controller accepts exactly this one wired instance and
 * still re-checks the bearer session and current export grants on every request and again before
 * writing bytes. Role codes configured here are the same deployment-reviewed mapping used for
 * document creation and review; they do not grant template publication.</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "legal.auth.enabled", havingValue = "true")
public class D01ExportConfiguration {
    private static final Clock CLOCK = Clock.systemUTC();

    /** The V4 publication store reads the exact published template version in the caller's transaction. */
    @Bean
    TemplatePublicationStore templatePublicationStore(ObjectProvider<D01PublicationRegistration> registrations) {
        return new JdbcTemplatePublicationStore(registrations.getIfAvailable());
    }

    /** Formal exact-version read adapter supplied by the document and review owners. */
    @Bean
    D01ExportVersions d01ExportVersions(TemplatePublicationStore publications,
                                        ObjectProvider<JdbcReviewBodyStore> reviewBodies) {
        return new JdbcD01ExportVersions((connection, templateVersionId) -> publications
                .find(connection, templateVersionId)
                .map(publication -> {
                    TemplateConfiguration configuration = publication.configuration();
                    return new JdbcD01ExportVersions.PublishedTemplate(
                            configuration.documentType(), configuration.sections());
                }), reviewBodies.getIfAvailable(JdbcReviewBodyStore::new));
    }

    @Bean
    JdbcDocumentAuthorization.RoleMapping businessRoles(Environment environment) {
        return new JdbcDocumentAuthorization.RoleMapping(
                roleCodes(environment, "legal.auth.input-roles"),
                roleCodes(environment, "legal.auth.reviewer-roles"));
    }

    @Bean
    JdbcDocumentAuthorization documentAuthorization(JdbcSessionService sessions,
                                                      JdbcDocumentAuthorization.RoleMapping roles) {
        return new JdbcDocumentAuthorization(sessions, roles);
    }

    @Bean
    ExportEventRecorder exportEventRecorder(JdbcSessionService.Connections connections) {
        return new JdbcExportEventRecorder(connections, CLOCK);
    }

    @Bean
    D01ExportController.Backend d01ExportBackend(JdbcSessionService.Connections connections,
                                                 JdbcDocumentAuthorization authorization,
                                                 D01ExportVersions versions,
                                                 TemplatePublicationStore templates,
                                                 ExportEventRecorder recorder, Environment environment) {
        String directory = environment.getProperty("legal.d01.court-template-directory", "");
        return new D01ExportController.Backend(connections, authorization, versions, templates, recorder,
                directory.isBlank() ? null : java.nio.file.Path.of(directory));
    }

    /** Comma-separated deployment role codes; an absent value yields no granted role, never a guess. */
    static Set<String> roleCodes(Environment environment, String key) {
        String raw = environment.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(code -> !code.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }
}

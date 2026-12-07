package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.administration.JdbcAuditStore;
import com.cceased.legaldocuments.administration.JdbcGrantAdministration;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.review.D01ReviewBodyMapper;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.review.JdbcReviewBodyStore;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import java.time.Clock;
import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Opt-in D01 business routes. Existing session and export deployments can stay unchanged. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = {"legal.auth.enabled", "legal.d01.flow.enabled"}, havingValue = "true")
public class D01FlowConfiguration {
    @Bean
    D01PublishedTemplate d01PublishedTemplate(TemplatePublicationStore publications, Environment environment) {
        var selected = new LinkedHashMap<String, UUID>();
        selected.put("D01", UUID.fromString(environment.getRequiredProperty("legal.d01.template-version-id")));
        for (String type : new String[]{"D09", "D10"}) {
            String configured = environment.getProperty("legal." + type.toLowerCase(Locale.ROOT) + ".template-version-id", "");
            if (!configured.isBlank()) selected.put(type, UUID.fromString(configured));
        }
        return new D01PublishedTemplate(publications, selected);
    }

    @Bean
    JdbcReviewBodyStore d01ReviewBodies() {
        return new JdbcReviewBodyStore();
    }

    @Bean
    JdbcDraftService d01Drafts(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                                JdbcDocumentAuthorization.RoleMapping roles, D01PublishedTemplate template,
                                JdbcReviewBodyStore reviewBodies, Environment environment) {
        String creator = environment.getProperty("legal.d01.default-review-input-id", "");
        String reviewer = environment.getProperty("legal.d01.default-reviewer-id", "");
        JdbcDraftService.DefaultReviewer defaultReviewer = creator.isBlank() && reviewer.isBlank()
                ? null : new JdbcDraftService.DefaultReviewer(UUID.fromString(creator), UUID.fromString(reviewer));
        String administrator = environment.getProperty("legal.documents.auto-grant-admin-id", "");
        UUID administratorId = administrator.isBlank() ? null : UUID.fromString(administrator);
        return new JdbcDraftService(connections, sessions, roles, template, Clock.systemUTC(), reviewBodies,
                defaultReviewer, administratorId);
    }

    @Bean
    JdbcGrantAdministration d01Grants(JdbcSessionService.Connections connections,
                                      JdbcDocumentAuthorization authorization) {
        return new JdbcGrantAdministration(connections, authorization, Clock.systemUTC());
    }

    @Bean
    JdbcReviewService d01Reviews(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                                  JdbcDocumentAuthorization.RoleMapping roles,
                                  TemplatePublicationStore publications) {
        return new JdbcReviewService(connections, sessions, roles, new JdbcAuditStore(), Clock.systemUTC(),
                new D01ReviewBodyMapper(publications));
    }
}

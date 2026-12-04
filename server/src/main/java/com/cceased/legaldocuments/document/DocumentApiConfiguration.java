package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.administration.JdbcAuditStore;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.review.D01ReviewBodyMapper;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.review.ReviewAudit;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Formal runtime assembly for the existing D01 draft and review services. It exists only when
 * authentication is explicitly enabled; the default application keeps every new route denied.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "legal.auth.enabled", havingValue = "true")
@ConditionalOnProperty(name = "legal.d01.flow.enabled", havingValue = "false", matchIfMissing = true)
public class DocumentApiConfiguration {
    @Bean
    Clock documentApiClock() {
        return Clock.systemUTC();
    }

    @Bean
    TemplateBinding templateBinding(JdbcSessionService.Connections connections,
                                    TemplatePublicationStore publications) {
        return new JdbcTemplateBinding(connections, publications);
    }

    @Bean
    JdbcDraftService jdbcDraftService(JdbcSessionService.Connections connections,
                                      JdbcSessionService sessions,
                                      JdbcDocumentAuthorization.RoleMapping roles,
                                      TemplateBinding templates,
                                      Clock clock) {
        return new JdbcDraftService(connections, sessions, roles, templates, clock);
    }

    @Bean
    ReviewAudit reviewAudit() {
        return new JdbcAuditStore();
    }

    @Bean
    JdbcReviewService jdbcReviewService(JdbcSessionService.Connections connections,
                                        JdbcSessionService sessions,
                                        JdbcDocumentAuthorization.RoleMapping roles,
                                        ReviewAudit audit,
                                        TemplatePublicationStore publications,
                                        Clock clock) {
        return new JdbcReviewService(connections, sessions, roles, audit, clock,
                new D01ReviewBodyMapper(publications));
    }
}

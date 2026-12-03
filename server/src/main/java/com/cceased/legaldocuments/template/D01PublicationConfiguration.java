package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import java.nio.file.Path;
import java.time.Clock;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = {"legal.auth.enabled", "legal.d01.publication.enabled"}, havingValue = "true")
class D01PublicationConfiguration {
    @Bean
    D01PublicationRegistration d01PublicationRegistration(Environment environment) {
        return D01PublicationRegistration.load(
                Path.of(environment.getRequiredProperty("legal.d01.publication.registration-file")),
                UUID.fromString(environment.getRequiredProperty("legal.d01.template-version-id")));
    }

    @Bean
    JdbcTemplatePublicationService d01PublicationService(JdbcSessionService.Connections connections,
            JdbcSessionService sessions, TemplatePublicationStore store, D01PublicationRegistration registration) {
        return new JdbcTemplatePublicationService(connections, sessions, store, registration, Clock.systemUTC());
    }
}

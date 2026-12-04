package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.auth.SessionConfiguration;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Formal T14 / T16-D01 assembly evidence: one backend, shared connections, explicit opt-in only. */
class D01ExportConfigurationTest {
    private static MapPropertySource approvedProperties() {
        return new MapPropertySource("test", Map.of(
                "legal.auth.enabled", "true",
                "LEGAL_DB_URL", "jdbc:mysql://localhost/synthetic?sslMode=VERIFY_IDENTITY",
                "LEGAL_DB_USER", "synthetic",
                "LEGAL_DB_PASSWORD", "synthetic",
                "legal.auth.input-roles", "SYNTHETIC_INPUT",
                "legal.auth.reviewer-roles", "SYNTHETIC_REVIEWER"));
    }

    @Test
    void optsInToOneBackendSharingTheSingleConnectionFactory() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(approvedProperties());
            context.register(SessionConfiguration.class, D01ExportConfiguration.class);
            context.refresh();

            assertEquals(1, context.getBeansOfType(D01ExportController.Backend.class).size());
            var backend = context.getBean(D01ExportController.Backend.class);
            var connections = context.getBean(JdbcSessionService.Connections.class);
            assertSame(connections, backend.connections());
            assertNotNull(backend.authorization());
            assertNotNull(backend.versions());
            assertNotNull(backend.templates());
            assertNotNull(backend.recorder());
            assertEquals(1, context.getBeansOfType(ExportEventRecorder.class).size());
        }
    }

    @Test
    void staysUnassembledWithoutTheExplicitAuthenticationOptIn() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(SessionConfiguration.class, D01ExportConfiguration.class);
            context.refresh();
            assertTrue(context.getBeansOfType(D01ExportController.Backend.class).isEmpty());
            assertTrue(context.getBeansOfType(JdbcSessionService.Connections.class).isEmpty());
        }
    }

    @Test
    void parsesDeploymentRoleCodesAndDefaultsToNoRole() {
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "legal.auth.input-roles", " INPUT , ,SECOND ",
                "legal.auth.reviewer-roles", " ")));
        assertEquals(Set.of("INPUT", "SECOND"),
                D01ExportConfiguration.roleCodes(environment, "legal.auth.input-roles"));
        assertEquals(Set.of(), D01ExportConfiguration.roleCodes(environment, "legal.auth.reviewer-roles"));
        assertEquals(Set.of(), D01ExportConfiguration.roleCodes(environment, "legal.auth.missing"));
    }
}

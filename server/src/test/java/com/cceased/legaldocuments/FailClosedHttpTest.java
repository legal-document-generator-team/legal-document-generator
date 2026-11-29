package com.cceased.legaldocuments;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FailClosedHttpTest {
    @Test
    void requestsRemainDeniedUntilAuthenticationExists() throws Exception {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(LegalDocumentApplication.class)
                .run("--server.port=0", "--server.address=127.0.0.1", "--spring.main.banner-mode=off")) {
            assertTrue(context.getBeansOfType(javax.sql.DataSource.class).isEmpty());
            int port = context.getEnvironment().getProperty("local.server.port", Integer.class);
            HttpClient client = HttpClient.newHttpClient();
            for (String path : new String[]{"/api/v1/documents", "/api/v1/sessions", "/unmapped"}) {
                HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .header("Authorization", "Bearer fake-sensitive-token")
                        .header("X-Request-Id", "fake-sensitive-header")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"password\":\"fake-sensitive-password\"}"))
                        .build();
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

                assertEquals(401, response.statusCode(), path);
                assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElseThrow());
                assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
                assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
                var json = JsonMapper.builder().build().readTree(response.body());
                assertEquals("UNAUTHENTICATED", json.path("error").path("code").asString());
                assertNotNull(UUID.fromString(json.path("requestId").asString()));
                assertFalse(response.body().contains("fake-sensitive-token"));
                assertFalse(response.body().contains("fake-sensitive-password"));
                assertFalse(response.body().contains("fake-sensitive-header"));
            }
        }
    }
}

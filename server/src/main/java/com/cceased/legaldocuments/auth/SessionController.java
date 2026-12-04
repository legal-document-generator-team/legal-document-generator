package com.cceased.legaldocuments.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** SPEC-01: explicit REST endpoints backed by the existing persistent session service.
 * Business routes stay denied by FailClosedAuthenticationFilter until their own integration.
 */
@RestController
public final class SessionController {
    private final ObjectProvider<JdbcSessionService> services;
    private final JsonMapper json = JsonMapper.builder().build();

    public SessionController(ObjectProvider<JdbcSessionService> services) {
        this.services = services;
    }

    @PostMapping("/api/v1/sessions")
    public void login(HttpServletRequest request, HttpServletResponse response) throws IOException {
        handle(request, response);
    }

    @PostMapping("/api/v1/accounts")
    public void register(HttpServletRequest request, HttpServletResponse response) throws IOException {
        handle(request, response);
    }

    @DeleteMapping("/api/v1/sessions/current")
    public void logout(HttpServletRequest request, HttpServletResponse response) throws IOException {
        handle(request, response);
    }

    @GetMapping("/api/v1/me")
    public void me(HttpServletRequest request, HttpServletResponse response) throws IOException {
        handle(request, response);
    }

    private void handle(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String requestId = UUID.randomUUID().toString();
        JdbcSessionService service = services.getIfAvailable();
        String path = request.getRequestURI();
        boolean login = request.getMethod().equals("POST") && path.equals("/api/v1/sessions");
        boolean register = request.getMethod().equals("POST") && path.equals("/api/v1/accounts");
        boolean logout = request.getMethod().equals("DELETE") && path.equals("/api/v1/sessions/current");
        boolean me = request.getMethod().equals("GET") && path.equals("/api/v1/me");
        // Do not trust X-Forwarded-Proto or open other routes just because a token is valid.
        if (service == null || !request.isSecure() || (!login && !register && !logout && !me)) {
            error(response, requestId, 401, "UNAUTHENTICATED", "Authentication required");
            return;
        }
        try {
            if (login || register) {
                String contentType = request.getContentType();
                if (contentType == null || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                    error(response, requestId, 400, "INVALID_REQUEST", "JSON credentials required");
                    return;
                }
                // Transport safety bound, not a new account/password format requirement.
                byte[] body = request.getInputStream().readNBytes(16_385);
                if (body.length > 16_384) {
                    error(response, requestId, 400, "INVALID_REQUEST", "Invalid request");
                    return;
                }
                tools.jackson.databind.JsonNode input;
                try { input = json.readTree(body); }
                finally { Arrays.fill(body, (byte) 0); }
                if (input == null || !input.isObject() || !input.path("loginName").isString()
                        || !input.path("password").isString()) {
                    error(response, requestId, 400, "INVALID_REQUEST", "Credentials required");
                    return;
                }
                char[] password = input.path("password").asString().toCharArray();
                if (register) {
                    try {
                        if (!input.propertyNames().equals(java.util.Set.of("loginName", "password"))) {
                            throw new IllegalArgumentException("Invalid registration fields");
                        }
                        service.register(input.path("loginName").asString(), password);
                    } catch (IllegalArgumentException invalid) {
                        error(response, requestId, 400, "INVALID_REQUEST", "Invalid registration credentials");
                        return;
                    } finally {
                        Arrays.fill(password, '\0');
                    }
                    response.setStatus(202);
                    response.getWriter().write(json.writeValueAsString(Map.of("requestId", requestId,
                            "data", Map.of("status", "PENDING_ACTIVATION"))));
                    return;
                }
                JdbcSessionService.Login result;
                try { result = service.login(input.path("loginName").asString(), password); }
                finally { Arrays.fill(password, '\0'); }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("accessToken", result.accessToken());
                data.put("tokenType", result.tokenType());
                data.put("expiresAt", null);
                response.setStatus(200);
                response.getWriter().write(json.writeValueAsString(Map.of("requestId", requestId, "data", data)));
            } else {
                String token = bearer(request);
                if (logout) {
                    service.logout(token);
                    response.setStatus(204);
                    response.setContentType(null);
                } else {
                    var principal = service.authenticate(token);
                    response.setStatus(200);
                    response.getWriter().write(json.writeValueAsString(Map.of("requestId", requestId,
                            "data", Map.of("userId", principal.userId().toString(), "roles", principal.roles()))));
                }
            }
        } catch (JdbcSessionService.Rejected ex) {
            error(response, requestId, 401, "UNAUTHENTICATED", "Authentication required");
        } catch (JdbcSessionService.Unavailable ex) {
            error(response, requestId, 503, "SERVICE_UNAVAILABLE", "Authentication service unavailable");
        } catch (tools.jackson.core.JacksonException ex) {
            error(response, requestId, 400, "INVALID_REQUEST", "Invalid request");
        } catch (RuntimeException ex) {
            error(response, requestId, 500, "INTERNAL_ERROR", "Request failed");
        }
    }

    private String bearer(HttpServletRequest request) {
        var headers = request.getHeaders(HttpHeaders.AUTHORIZATION);
        if (headers == null || !headers.hasMoreElements()) throw new JdbcSessionService.Rejected();
        String header = headers.nextElement();
        if (headers.hasMoreElements() || header.length() != 50
                || !header.regionMatches(true, 0, "Bearer ", 0, 7)) throw new JdbcSessionService.Rejected();
        return header.substring(7);
    }

    private void error(HttpServletResponse response, String requestId, int status, String code,
                       String message) throws IOException {
        response.setStatus(status);
        if (status == 401) response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.getWriter().write(json.writeValueAsString(Map.of("requestId", requestId,
                "error", Map.of("code", code, "message", message, "details", Map.of()))));
    }
}

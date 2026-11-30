package com.cceased.legaldocuments.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Denies business routes until their action checks are integrated. Only the three session
 * endpoints can be opened by an explicitly configured persistent session service over HTTPS.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class FailClosedAuthenticationFilter extends OncePerRequestFilter {
    private final ObjectProvider<JdbcSessionService> services;
    private final JsonMapper json = JsonMapper.builder().build();

    public FailClosedAuthenticationFilter(ObjectProvider<JdbcSessionService> services) {
        this.services = services;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String requestId = UUID.randomUUID().toString();
        JdbcSessionService service = services.getIfAvailable();
        String path = request.getRequestURI();
        boolean login = request.getMethod().equals("POST") && path.equals("/api/v1/sessions");
        boolean logout = request.getMethod().equals("DELETE") && path.equals("/api/v1/sessions/current");
        boolean me = request.getMethod().equals("GET") && path.equals("/api/v1/me");
        // Do not trust X-Forwarded-Proto or open other routes just because a token is valid.
        if (service == null || !request.isSecure() || (!login && !logout && !me)) {
            error(response, requestId, 401, "UNAUTHENTICATED", "Authentication required");
            return;
        }
        try {
            if (login) {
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
                var input = json.readTree(body);
                Arrays.fill(body, (byte) 0);
                if (input == null || !input.isObject() || !input.path("loginName").isString()
                        || !input.path("password").isString()) {
                    error(response, requestId, 400, "INVALID_REQUEST", "Credentials required");
                    return;
                }
                char[] password = input.path("password").asString().toCharArray();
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

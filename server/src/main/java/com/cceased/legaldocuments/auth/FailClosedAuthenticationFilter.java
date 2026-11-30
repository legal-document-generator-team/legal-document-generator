package com.cceased.legaldocuments.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/** Opens only the three explicitly configured HTTPS session endpoints to Spring MVC.
 * All business routes stay denied until their action checks are integrated.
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
        String path = request.getRequestURI();
        boolean sessionEndpoint = switch (request.getMethod()) {
            case "POST" -> path.equals("/api/v1/sessions");
            case "DELETE" -> path.equals("/api/v1/sessions/current");
            case "GET" -> path.equals("/api/v1/me");
            default -> false;
        };
        // Never infer TLS from caller-controlled forwarding headers or allow business routes.
        if (services.getIfAvailable() != null && request.isSecure() && sessionEndpoint) {
            if (request.getMethod().equals("POST")) {
                String contentType = request.getContentType();
                // Reject before MVC can parse multipart files or bypass the controller's body limit.
                if (contentType == null || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                    error(response, 400, "INVALID_REQUEST", "JSON credentials required");
                    return;
                }
                filterChain.doFilter(request, response);
            } else {
                // /me and logout consume no body. Preserve the original behavior of ignoring it:
                // prevent MVC/form filters from parsing multipart or form bodies before authentication.
                filterChain.doFilter(new HttpServletRequestWrapper(request) {
                    @Override public String getContentType() { return null; }
                }, response);
            }
            return;
        }
        error(response, 401, "UNAUTHENTICATED", "Authentication required");
    }

    private void error(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setStatus(status);
        if (status == 401) response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.getWriter().write(json.writeValueAsString(Map.of("requestId", UUID.randomUUID().toString(),
                "error", Map.of("code", code, "message", message, "details", Map.of()))));
    }
}

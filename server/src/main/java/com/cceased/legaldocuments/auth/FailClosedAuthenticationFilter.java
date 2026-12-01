package com.cceased.legaldocuments.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Opens only the three explicitly configured HTTPS session endpoints and the specified-version
 * D01 export route to Spring MVC. Every other business route stays denied; the export controller
 * still authenticates the bearer token, re-checks the current export grant and defaults to denial.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class FailClosedAuthenticationFilter extends OncePerRequestFilter {
    private static final Pattern D01_EXPORT = Pattern.compile(
            "/api/v1/documents/[0-9a-fA-F-]{36}/versions/[0-9a-fA-F-]{36}/exports");

    private final ObjectProvider<JdbcSessionService> services;
    private final Environment environment;
    private final JsonMapper json = JsonMapper.builder().build();

    public FailClosedAuthenticationFilter(ObjectProvider<JdbcSessionService> services, Environment environment) {
        this.services = services;
        this.environment = environment;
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
        // Only the frozen specified-version download route joins the session endpoints. The
        // controller keeps authentication, authorization and write-before-recheck behavior.
        // The download route opens only in an application that explicitly enables authentication;
        // the default application and every other business route stay denied at the filter.
        boolean exportRouteEnabled = environment.getProperty("legal.auth.enabled", Boolean.class, false);
        boolean exportEndpoint = exportRouteEnabled && request.getMethod().equals("POST")
                && D01_EXPORT.matcher(path).matches();
        // Never infer TLS from caller-controlled forwarding headers or allow other business routes.
        if (services.getIfAvailable() != null && request.isSecure() && (sessionEndpoint || exportEndpoint)) {
            if (exportEndpoint) {
                filterChain.doFilter(request, response);
            } else if (request.getMethod().equals("POST")) {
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

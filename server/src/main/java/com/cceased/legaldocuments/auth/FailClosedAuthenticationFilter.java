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

/** Opens only the three explicitly configured HTTPS session endpoints, the specified-version
 * D01 export route, the exact-version read route and the five approved document/review command
 * routes to Spring MVC. Every other business route stays denied; each controller still
 * authenticates the bearer token and re-checks the current grant in its own transaction.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class FailClosedAuthenticationFilter extends OncePerRequestFilter {
    private static final Pattern D01_EXPORT = Pattern.compile(
            "/api/v1/documents/[0-9a-fA-F-]{36}/versions/[0-9a-fA-F-]{36}/exports");
    private static final Pattern D01_VERSION = Pattern.compile(
            "/api/v1/documents/[0-9a-fA-F-]{36}/versions/[0-9a-fA-F-]{36}");
    private static final Pattern D01_DRAFT = Pattern.compile(
            "/api/v1/documents/[0-9a-fA-F-]{36}/versions/[0-9a-fA-F-]{36}/draft");
    private static final Pattern D01_CONFIRMATION = Pattern.compile(
            "/api/v1/documents/[0-9a-fA-F-]{36}/versions/[0-9a-fA-F-]{36}/confirmations");
    private static final Pattern D01_REVIEW_SUBMISSION = Pattern.compile(
            "/api/v1/documents/[0-9a-fA-F-]{36}/versions/[0-9a-fA-F-]{36}/review-submissions");
    private static final Pattern REVIEW_DECISION = Pattern.compile(
            "/api/v1/review-tasks/[0-9a-fA-F-]{36}/decisions");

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
        // Only the frozen download route and the five approved command routes join the session
        // endpoints. Each controller keeps authentication, authorization and write-before-recheck
        // behavior. These routes open only in an application that explicitly enables
        // authentication; the default application and every other business route stay denied.
        boolean routesEnabled = environment.getProperty("legal.auth.enabled", Boolean.class, false);
        boolean exportEndpoint = routesEnabled && request.getMethod().equals("POST")
                && D01_EXPORT.matcher(path).matches();
        boolean versionEndpoint = routesEnabled && request.getMethod().equals("GET")
                && D01_VERSION.matcher(path).matches();
        boolean commandEndpoint = routesEnabled && commandRoute(request.getMethod(), path);
        // Never infer TLS from caller-controlled forwarding headers or allow other business routes.
        if (services.getIfAvailable() != null && request.isSecure()
                && (sessionEndpoint || exportEndpoint || versionEndpoint || commandEndpoint)) {
            if (exportEndpoint) {
                filterChain.doFilter(request, response);
            } else if (versionEndpoint) {
                String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
                if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
                    error(response, 401, "UNAUTHENTICATED", "Authentication required");
                    return;
                }
                filterChain.doFilter(request, response);
            } else if (commandEndpoint) {
                String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
                if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
                    error(response, 401, "UNAUTHENTICATED", "Authentication required");
                    return;
                }
                String contentType = request.getContentType();
                // Command bodies are JSON only; reject before MVC can parse another content type.
                if (contentType == null
                        || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                    error(response, 400, "INVALID_REQUEST", "JSON request required");
                    return;
                }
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

    private static boolean commandRoute(String method, String path) {
        return switch (method) {
            case "POST" -> path.equals("/api/v1/documents")
                    || D01_CONFIRMATION.matcher(path).matches()
                    || D01_REVIEW_SUBMISSION.matcher(path).matches()
                    || REVIEW_DECISION.matcher(path).matches();
            case "PATCH" -> D01_DRAFT.matcher(path).matches();
            default -> false;
        };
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

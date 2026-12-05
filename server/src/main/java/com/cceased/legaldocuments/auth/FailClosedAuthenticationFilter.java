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

/** Admits only the configured HTTPS session, export and D01 flow routes. Each business
 * handler must authenticate and check current authorization in its own transaction.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class FailClosedAuthenticationFilter extends OncePerRequestFilter {
    private static final Pattern D01_EXPORT = Pattern.compile(
            "/api/v1/documents/[0-9a-fA-F-]{36}/versions/[0-9a-fA-F-]{36}/exports");

    private static final String UUID_PATH =
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    private static final String DOC_PATH = "/api/v1/documents/" + UUID_PATH;
    private static final String VERSION_PATH = DOC_PATH + "/versions/" + UUID_PATH;
    private static final Pattern FLOW_READ = Pattern.compile(
            "/api/v1/(templates|documents|review-tasks)|/api/v1/ai-tasks/" + UUID_PATH
                    + "|/api/v1/admin/(audit-events|documents)|" + DOC_PATH + "/(eligible-reviewers|versions)|" + VERSION_PATH
                    + "(/form-fields|/court-form-source|/court-form-fields)?");
    private static final Pattern FLOW_WRITE = Pattern.compile("/api/v1/documents|" + VERSION_PATH
            + "/(validations|confirmations|review-submissions|extraction-tasks|generation-tasks|generation-previews|revisions|court-form-drafts)|"
            + VERSION_PATH
            + "/generation-tasks/" + UUID_PATH + "/retries|/api/v1/review-tasks/" + UUID_PATH + "/decisions");
    private static final Pattern LEGACY_WRITE = Pattern.compile("/api/v1/documents|" + VERSION_PATH
            + "/(confirmations|review-submissions)|/api/v1/review-tasks/" + UUID_PATH + "/decisions");
    private static final Pattern FLOW_PATCH = Pattern.compile(VERSION_PATH + "/draft");
    private static final Pattern FLOW_PUT = Pattern.compile("/api/v1/admin/documents/" + UUID_PATH
            + "/grants/(?:" + UUID_PATH + "|by-login)/(VIEW|EDIT|GENERATE|REVIEW|EXPORT|MANAGE_GRANTS)");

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
            case "POST" -> path.equals("/api/v1/sessions") || path.equals("/api/v1/accounts");
            case "DELETE" -> path.equals("/api/v1/sessions/current");
            case "GET" -> path.equals("/api/v1/me");
            default -> false;
        };
        boolean authEnabled = environment.getProperty("legal.auth.enabled", Boolean.class, false);
        boolean exportEndpoint = authEnabled && request.getMethod().equals("POST")
                && D01_EXPORT.matcher(path).matches();
        boolean flowEnabled = environment.getProperty("legal.d01.flow.enabled", Boolean.class, false);
        boolean flowEndpoint = authEnabled && switch (request.getMethod()) {
                    case "GET" -> flowEnabled ? FLOW_READ.matcher(path).matches() : path.matches(VERSION_PATH);
                    case "POST" -> (flowEnabled ? FLOW_WRITE : LEGACY_WRITE).matcher(path).matches();
                    case "PATCH" -> FLOW_PATCH.matcher(path).matches();
                    case "PUT" -> flowEnabled && FLOW_PUT.matcher(path).matches();
                    case "DELETE" -> flowEnabled && path.matches(DOC_PATH)
                            && environment.getProperty("legal.documents.permanent-delete.enabled", Boolean.class, false);
                    default -> false;
                };
        if (services.getIfAvailable() != null && request.isSecure() && (sessionEndpoint || exportEndpoint || flowEndpoint)) {
            if (flowEndpoint) {
                String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
                if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
                    error(response, 401, "UNAUTHENTICATED", "Authentication required");
                    return;
                }
            }
            if (exportEndpoint) {
                filterChain.doFilter(request, response);
            } else if (!request.getMethod().equals("GET") && !request.getMethod().equals("DELETE")) {
                String contentType = request.getContentType();
                // Reject before MVC can parse multipart files or bypass the controller's body limit.
                if (contentType == null || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                    error(response, 400, "INVALID_REQUEST", flowEndpoint ? "JSON body required" : "JSON credentials required");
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

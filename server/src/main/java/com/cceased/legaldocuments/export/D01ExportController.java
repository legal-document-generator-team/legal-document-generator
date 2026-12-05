package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.sql.Connection;
import java.sql.SQLException;
import org.springframework.beans.factory.annotation.Value;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** HTTP handler for the existing SPEC-09 D01 download contract. */
@RestController
public final class D01ExportController {
    public static final String PATH = "/api/v1/documents/{documentId}/versions/{versionId}/exports";
    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final String REQUEST_ID_ATTRIBUTE = D01ExportController.class.getName() + ".requestId";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Logger LOG = LoggerFactory.getLogger(D01ExportController.class);

    /** Explicit deployment wiring supplied by the responsible modules. */
    public record Backend(JdbcSessionService.Connections connections, JdbcDocumentAuthorization authorization,
                          D01ExportVersions versions, TemplatePublicationStore templates, ExportEventRecorder recorder,
                          java.nio.file.Path courtTemplateDirectory) {
        public Backend(JdbcSessionService.Connections connections, JdbcDocumentAuthorization authorization,
                       D01ExportVersions versions, TemplatePublicationStore templates, ExportEventRecorder recorder) {
            this(connections, authorization, versions, templates, recorder, null);
        }

        public Backend {
            Objects.requireNonNull(connections);
            Objects.requireNonNull(authorization);
            Objects.requireNonNull(versions);
            Objects.requireNonNull(templates);
            Objects.requireNonNull(recorder);
        }
    }

    private final ObjectProvider<Backend> backend;
    private final ObjectProvider<JdbcSessionService> sessions;

    @Value("${legal.documents.permanent-delete.enabled:false}")
    private boolean deletionEnabled;

    public D01ExportController(ObjectProvider<Backend> backend, ObjectProvider<JdbcSessionService> sessions) {
        this.backend = backend;
        this.sessions = sessions;
    }

    /** The HTTPS filter and MVC share the server-generated ID on the same dispatch. */
    public static UUID requestId(HttpServletRequest request) {
        if (request.getAttribute(REQUEST_ID_ATTRIBUTE) instanceof UUID id) {
            return id;
        }
        UUID id = UUID.randomUUID();
        request.setAttribute(REQUEST_ID_ATTRIBUTE, id);
        return id;
    }

    @PostMapping(PATH)
    public void download(@PathVariable String documentId, @PathVariable String versionId,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {
        UUID requestId = requestId(request);
        response.setHeader(REQUEST_ID_HEADER, requestId.toString());
        String token = request.isSecure() ? bearer(request) : null;
        if (token == null) {
            error(response, requestId, ErrorResponse.UNAUTHENTICATED);
            return;
        }

        Backend configured;
        try {
            configured = backend.getIfAvailable();
        } catch (BeansException unavailable) {
            LOG.warn("D01 export backend unavailable, requestId={}", requestId);
            error(response, requestId, ErrorResponse.SERVICE_UNAVAILABLE);
            return;
        }
        if (configured == null) {
            error(response, requestId, ErrorResponse.SERVICE_UNAVAILABLE);
            return;
        }

        Decision decision;
        try {
            UUID document = uuid(documentId);
            UUID version = uuid(versionId);
            if (document == null || version == null || invalidRequestShape(request)) {
                error(response, requestId, authenticateInvalidRequest(token));
                return;
            }
            var source = new JdbcD01ExportSource(configured.connections(), configured.authorization(),
                    configured.versions(), configured.templates(), token);
            var export = new SpecifiedVersionExport(source, configured.recorder(), Clock.systemUTC(),
                    configured.courtTemplateDirectory());
            if (deletionEnabled) {
                var session = sessions.getIfAvailable();
                if (session == null) {
                    error(response, requestId, ErrorResponse.SERVICE_UNAVAILABLE);
                    return;
                }
                session.authenticate(token);
                try (var lease = configured.connections().open()) {
                    if (!lockExport(lease, document)) {
                        error(response, requestId, ErrorResponse.SERVICE_UNAVAILABLE);
                        return;
                    }
                    decision = export.writeTyped(document, version, requestId,
                            (type, number, bytes) -> writeDocx(response, type, number, bytes));
                }
            } else {
                decision = export.writeTyped(document, version, requestId,
                        (type, number, bytes) -> writeDocx(response, type, number, bytes));
            }
        } catch (JdbcSessionService.Rejected rejected) {
            error(response, requestId, ErrorResponse.UNAUTHENTICATED);
            return;
        } catch (IOException | SQLException | RuntimeException failure) {
            LOG.warn("D01 export could not finish, requestId={}", requestId);
            if (!response.isCommitted()) {
                response.reset();
                error(response, requestId, ErrorResponse.INTERNAL_ERROR);
            }
            return;
        }
        if (decision != Decision.ALLOW) {
            LOG.info("D01 export denied, requestId={}, decision={}", requestId, decision);
            error(response, requestId, ErrorResponse.valueOf(decision.name()));
        }
    }

    private static boolean lockExport(Connection connection, UUID documentId) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT GET_LOCK(CONCAT('ldg-export:',LEFT(SHA2(DATABASE(),256),12),':',?),2)")) {
            statement.setString(1, documentId.toString());
            try (var result = statement.executeQuery()) {
                return result.next() && result.getInt(1) == 1;
            }
        }
    }

    private ErrorResponse authenticateInvalidRequest(String token) {
        JdbcSessionService service;
        try {
            service = sessions.getIfAvailable();
        } catch (BeansException unavailable) {
            return ErrorResponse.SERVICE_UNAVAILABLE;
        }
        if (service == null) {
            return ErrorResponse.SERVICE_UNAVAILABLE;
        }
        try {
            service.authenticate(token);
            return ErrorResponse.INVALID_REQUEST;
        } catch (JdbcSessionService.Rejected rejected) {
            return ErrorResponse.UNAUTHENTICATED;
        } catch (JdbcSessionService.Unavailable unavailable) {
            return ErrorResponse.INTERNAL_ERROR;
        }
    }

    private static boolean invalidRequestShape(HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null || request.getHeader("Idempotency-Key") != null) {
            return true;
        }
        long length = request.getContentLengthLong();
        return length > 0 || (length < 0 && request.getInputStream().read() != -1);
    }

    private static void writeDocx(HttpServletResponse response, String type, int versionNo, byte[] bytes) throws IOException {
        String filename = type + "-v" + versionNo + ".docx";
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType(DOCX);
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename)
                .build().toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
        response.flushBuffer();
    }

    private static String bearer(HttpServletRequest request) {
        var headers = request.getHeaders(HttpHeaders.AUTHORIZATION);
        if (headers == null || !headers.hasMoreElements()) {
            return null;
        }
        String value = headers.nextElement();
        if (headers.hasMoreElements() || !value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = value.substring(7);
        return TOKEN.matcher(token).matches() ? token : null;
    }

    private static UUID uuid(String text) {
        try {
            UUID id = UUID.fromString(text);
            return id.toString().equalsIgnoreCase(text) ? id : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static void error(HttpServletResponse response, UUID requestId, ErrorResponse failure) throws IOException {
        byte[] json = JSON.writeValueAsBytes(Map.of("requestId", requestId.toString(),
                "error", Map.of("code", failure.name(), "message", failure.message, "details", Map.of())));
        response.setStatus(failure.status);
        response.setHeader(REQUEST_ID_HEADER, requestId.toString());
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (failure == ErrorResponse.UNAUTHENTICATED) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        response.setContentLength(json.length);
        response.getOutputStream().write(json);
    }

    private enum ErrorResponse {
        INVALID_REQUEST(400, "Invalid request"),
        UNAUTHENTICATED(401, "Authentication required"),
        NOT_FOUND(404, "Resource not found"),
        ACTION_FORBIDDEN(403, "Action forbidden"),
        ILLEGAL_STATE(409, "Export is unavailable for this version"),
        INTERNAL_ERROR(500, "Request failed"),
        SERVICE_UNAVAILABLE(503, "Export service unavailable");

        private final int status;
        private final String message;

        ErrorResponse(int status, String message) {
            this.status = status;
            this.message = message;
        }
    }
}

package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Operation;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.review.ReviewerEligibility;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = {"legal.auth.enabled", "legal.d01.flow.enabled"}, havingValue = "true")
final class D01BusinessQueries {
    private final JdbcSessionService.Connections connections;
    private final JdbcSessionService sessions;
    private final JdbcDocumentAuthorization authorization;
    private final JdbcDocumentAuthorization.RoleMapping roles;
    private final D01PublishedTemplate template;

    D01BusinessQueries(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                       JdbcDocumentAuthorization authorization, JdbcDocumentAuthorization.RoleMapping roles,
                       D01PublishedTemplate template) {
        this.connections = connections;
        this.sessions = sessions;
        this.authorization = authorization;
        this.roles = roles;
        this.template = template;
    }

    record TemplateChoice(UUID templateVersionId, String templateId, String documentType, int versionNo,
                          String applicability) {}
    record DocumentChoice(UUID documentId, UUID versionId, int versionNo, long revision,
                          DocumentVersionStatus status) {}
    record ReviewerChoice(UUID reviewerId, String displayName) {}
    record ReviewTaskChoice(UUID reviewTaskId, UUID documentId, UUID versionId, int versionNo,
                            long revision, String status) {}

    List<TemplateChoice> templates(String token) {
        return query(connection -> {
            if (!authorization.mayCreate(connection, token)) return List.of();
            UUID versionId = template.selectedVersionId();
            return template.find(connection, versionId)
                    .map(config -> List.of(new TemplateChoice(versionId, config.templateId(),
                            config.documentType(), config.versionNo(), config.applicability())))
                    .orElseGet(List::of);
        });
    }

    Map<String, Object> documents(String token, String cursor, int limit) {
        return query(connection -> {
            UUID actor = sessions.authenticate(connection, token).userId();
            try (var sql = connection.prepareStatement("""
                    SELECT d.id, v.id, v.version_no, v.revision, v.status
                    FROM DOCUMENT d JOIN DOCUMENT_GRANT g ON g.document_id=d.id
                    JOIN DOCUMENT_VERSION v ON v.document_id=d.id
                    JOIN TEMPLATE_VERSION tv ON tv.id=v.template_version_id
                    JOIN TEMPLATE t ON t.id=tv.template_id
                    WHERE g.user_id=? AND g.action='VIEW' AND g.active AND d.id>?
                      AND t.document_type='D01'
                      AND v.version_no=(SELECT MAX(h.version_no) FROM DOCUMENT_VERSION h WHERE h.document_id=d.id)
                    ORDER BY d.id LIMIT ?
                    """)) {
                sql.setString(1, actor.toString());
                sql.setString(2, cursor);
                sql.setInt(3, limit + 1);
                List<DocumentChoice> choices = new ArrayList<>();
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) {
                        choices.add(new DocumentChoice(UUID.fromString(rows.getString(1)),
                                UUID.fromString(rows.getString(2)), rows.getInt(3), rows.getLong(4),
                                DocumentVersionStatus.valueOf(rows.getString(5))));
                    }
                }
                return page("documents", choices, limit, DocumentChoice::documentId);
            }
        });
    }

    Map<String, Object> reviewers(String token, UUID documentId, String cursor, int limit) {
        return query(connection -> {
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.QUERY_REVIEWERS, null));
            var eligibility = new ReviewerEligibility(roles);
            try (var sql = connection.prepareStatement("""
                    SELECT a.id,a.login_name FROM USER_ACCOUNT a
                    JOIN DOCUMENT_GRANT g ON g.user_id=a.id
                    WHERE g.document_id=? AND g.action='REVIEW' AND g.active AND a.id>? AND a.status='ENABLED'
                    ORDER BY a.id
                    """)) {
                sql.setString(1, documentId.toString());
                sql.setString(2, cursor);
                List<ReviewerChoice> choices = new ArrayList<>();
                try (var rows = sql.executeQuery()) {
                    while (rows.next() && choices.size() <= limit) {
                        UUID id = UUID.fromString(rows.getString(1));
                        if (eligibility.eligible(connection, documentId, id)) {
                            choices.add(new ReviewerChoice(id, rows.getString(2)));
                        }
                    }
                }
                return page("reviewers", choices, limit, ReviewerChoice::reviewerId);
            }
        });
    }

    Map<String, Object> reviewTasks(String token, String status, String cursor, int limit) {
        return query(connection -> {
            var principal = sessions.authenticate(connection, token);
            if (principal.roles().stream().noneMatch(roles.reviewerCodes()::contains)) {
                return page("tasks", List.<ReviewTaskChoice>of(), limit, ReviewTaskChoice::reviewTaskId);
            }
            try (var sql = connection.prepareStatement("""
                    SELECT r.id,v.document_id,v.id,v.version_no,v.revision,r.status
                    FROM REVIEW_TASK r JOIN DOCUMENT_VERSION v ON v.id=r.version_id
                    JOIN TEMPLATE_VERSION tv ON tv.id=v.template_version_id
                    JOIN TEMPLATE t ON t.id=tv.template_id
                    JOIN DOCUMENT_GRANT gv ON gv.document_id=v.document_id AND gv.user_id=r.reviewer_id
                                           AND gv.action='VIEW' AND gv.active
                    JOIN DOCUMENT_GRANT gr ON gr.document_id=v.document_id AND gr.user_id=r.reviewer_id
                                           AND gr.action='REVIEW' AND gr.active
                    WHERE r.reviewer_id=? AND r.status=? AND r.id>? AND t.document_type='D01'
                    ORDER BY r.id LIMIT ?
                    """)) {
                sql.setString(1, principal.userId().toString());
                sql.setString(2, status);
                sql.setString(3, cursor);
                sql.setInt(4, limit + 1);
                List<ReviewTaskChoice> choices = new ArrayList<>();
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) {
                        choices.add(new ReviewTaskChoice(UUID.fromString(rows.getString(1)),
                                UUID.fromString(rows.getString(2)), UUID.fromString(rows.getString(3)),
                                rows.getInt(4), rows.getLong(5), rows.getString(6)));
                    }
                }
                return page("tasks", choices, limit, ReviewTaskChoice::reviewTaskId);
            }
        });
    }

    static void requireAllowed(Decision decision) {
        if (decision == Decision.ALLOW) return;
        throw switch (decision) {
            case UNAUTHENTICATED -> new JdbcSessionService.Rejected();
            case NOT_FOUND -> new DocumentCommandException(DocumentCommandException.Code.NOT_FOUND, "Not found");
            case ACTION_FORBIDDEN -> new DocumentCommandException(DocumentCommandException.Code.ACTION_FORBIDDEN,
                    "Action forbidden");
            default -> new DocumentCommandException(DocumentCommandException.Code.ILLEGAL_STATE, "Invalid state");
        };
    }

    private static <T> Map<String, Object> page(String key, List<T> values, int limit, Function<T, UUID> id) {
        Map<String, Object> result = new LinkedHashMap<>();
        boolean more = values.size() > limit;
        result.put(key, more ? List.copyOf(values.subList(0, limit)) : List.copyOf(values));
        result.put("nextCursor", more ? id.apply(values.get(limit - 1)) : null);
        return result;
    }

    private <T> T query(Query<T> work) {
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                T result = work.read(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new JdbcSessionService.Unavailable();
        }
    }

    private interface Query<T> {
        T read(Connection connection) throws SQLException;
    }
}

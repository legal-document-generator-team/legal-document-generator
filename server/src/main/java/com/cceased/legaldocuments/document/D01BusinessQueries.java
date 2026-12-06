package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Operation;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.review.ReviewerEligibility;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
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
    private final String grantAuditRole;
    private final boolean deletionEnabled;

    D01BusinessQueries(JdbcSessionService.Connections connections, JdbcSessionService sessions,
                       JdbcDocumentAuthorization authorization, JdbcDocumentAuthorization.RoleMapping roles,
                       D01PublishedTemplate template,
                       @Value("${legal.auth.grant-audit-role:}") String grantAuditRole,
                       @Value("${legal.documents.permanent-delete.enabled:false}") boolean deletionEnabled) {
        this.connections = connections;
        this.sessions = sessions;
        this.authorization = authorization;
        this.roles = roles;
        this.template = template;
        this.grantAuditRole = grantAuditRole;
        this.deletionEnabled = deletionEnabled;
        if (!grantAuditRole.isBlank()
                && (roles.inputCodes().contains(grantAuditRole) || roles.reviewerCodes().contains(grantAuditRole))) {
            throw new IllegalArgumentException("The grant audit role must be separate from input and reviewer roles");
        }
    }

    record TemplateChoice(UUID templateVersionId, String templateId, String documentType, int versionNo,
                          String applicability, boolean courtForm) {}
    record DocumentChoice(UUID documentId, UUID versionId, int versionNo, long revision,
                          DocumentVersionStatus status, String title, Instant createdAt,
                          boolean canEdit, boolean canGenerate, boolean canExport, boolean canManageGrants,
                          String documentType, boolean canDelete) {}
    record VersionHistoryItem(UUID versionId, int versionNo, long revision, String status, String opinion) {
        @Override public String toString() { return "VersionHistoryItem[" + versionId + "]"; }
    }

    List<VersionHistoryItem> history(String token, UUID documentId, int beforeVersion, int limit) {
        return query(connection -> {
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.VIEW, null));
            try (var sql = connection.prepareStatement("""
                    SELECT v.id,v.version_no,v.revision,v.status,d.opinion
                    FROM DOCUMENT_VERSION v LEFT JOIN REVIEW_TASK t ON t.version_id=v.id
                    LEFT JOIN REVIEW_DECISION d ON d.review_task_id=t.id
                    WHERE v.document_id=? AND (?=0 OR v.version_no<?)
                    ORDER BY v.version_no DESC LIMIT ?
                    """)) {
                sql.setString(1, documentId.toString());
                sql.setInt(2, beforeVersion);
                sql.setInt(3, beforeVersion);
                sql.setInt(4, limit);
                var history = new ArrayList<VersionHistoryItem>();
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) {
                        history.add(new VersionHistoryItem(UUID.fromString(rows.getString(1)),
                                rows.getInt(2), rows.getLong(3), rows.getString(4), rows.getString(5)));
                    }
                }
                return List.copyOf(history);
            }
        });
    }

    record ManagedDocumentChoice(UUID documentId, String title, Instant createdAt, boolean canDelete) {}
    record ReviewerChoice(UUID reviewerId, String displayName) {}
    record ReviewTaskChoice(UUID reviewTaskId, UUID documentId, UUID versionId, int versionNo,
                            long revision, String status, DocumentVersionStatus versionStatus,
                            String title, Instant createdAt) {}
    record GrantAuditEvent(UUID eventId, UUID actorId, UUID documentId, UUID accountId, String grantAction,
                           Boolean previousActive, boolean newActive, String result, Instant occurredAt,
                           String requestId, String actorLoginName, String accountLoginName) {}

    List<TemplateChoice> templates(String token) {
        return query(connection -> {
            if (!authorization.mayCreate(connection, token)) return List.of();
            var choices = new ArrayList<TemplateChoice>();
            for (UUID versionId : template.selectedVersionIds()) {
                template.findSelected(connection, versionId).ifPresent(config -> choices.add(new TemplateChoice(
                        versionId, config.templateId(), config.documentType(), config.versionNo(),
                        config.applicability(), config.layout().courtForm() != null)));
            }
            return List.copyOf(choices);
        });
    }

    Map<String, Object> documents(String token, String cursor, int limit) {
        return query(connection -> {
            UUID actor = sessions.authenticate(connection, token).userId();
            try (var sql = connection.prepareStatement("""
                    SELECT d.id, v.id, v.version_no, v.revision, v.status, d.title, d.created_at,
                           EXISTS (SELECT 1 FROM DOCUMENT_GRANT p WHERE p.document_id=d.id
                                   AND p.user_id=g.user_id AND p.action='EDIT' AND p.active),
                           EXISTS (SELECT 1 FROM DOCUMENT_GRANT p WHERE p.document_id=d.id
                                   AND p.user_id=g.user_id AND p.action='GENERATE' AND p.active),
                           EXISTS (SELECT 1 FROM DOCUMENT_GRANT p WHERE p.document_id=d.id
                                   AND p.user_id=g.user_id AND p.action='EXPORT' AND p.active),
                           EXISTS (SELECT 1 FROM DOCUMENT_GRANT p WHERE p.document_id=d.id
                                   AND p.user_id=g.user_id AND p.action='MANAGE_GRANTS' AND p.active),
                           t.document_type, d.created_by=g.user_id
                    FROM DOCUMENT d JOIN DOCUMENT_GRANT g ON g.document_id=d.id
                    JOIN DOCUMENT_VERSION v ON v.document_id=d.id
                    JOIN TEMPLATE_VERSION tv ON tv.id=v.template_version_id
                    JOIN TEMPLATE t ON t.id=tv.template_id
                    WHERE g.user_id=? AND g.action='VIEW' AND g.active AND d.id>?
                      AND t.document_type IN ('D01','D09','D10')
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
                                DocumentVersionStatus.valueOf(rows.getString(5)), rows.getString(6),
                                rows.getTimestamp(7, utc()).toInstant(), rows.getBoolean(8), rows.getBoolean(9),
                                rows.getBoolean(10), rows.getBoolean(11), rows.getString(12),
                                deletionEnabled && (rows.getBoolean(11) || rows.getBoolean(13))));
                    }
                }
                return page("documents", choices, limit, DocumentChoice::documentId);
            }
        });
    }

    Map<String, Object> managedDocuments(String token, String cursor, int limit) {
        return query(connection -> {
            var principal = sessions.authenticate(connection, token);
            try (var sql = connection.prepareStatement("""
                    SELECT d.id, CASE WHEN gv.user_id IS NOT NULL THEN d.title END, d.created_at
                    FROM DOCUMENT d JOIN DOCUMENT_GRANT gm ON gm.document_id=d.id
                    LEFT JOIN DOCUMENT_GRANT gv ON gv.document_id=d.id AND gv.user_id=gm.user_id
                                              AND gv.action='VIEW' AND gv.active
                    WHERE gm.user_id=? AND gm.action='MANAGE_GRANTS' AND gm.active AND d.id>?
                      AND EXISTS (SELECT 1 FROM DOCUMENT_VERSION v JOIN TEMPLATE_VERSION tv ON tv.id=v.template_version_id
                                  JOIN TEMPLATE t ON t.id=tv.template_id
                                  WHERE v.document_id=d.id AND t.document_type IN ('D01','D09','D10'))
                    ORDER BY d.id LIMIT ?
                    """)) {
                sql.setString(1, principal.userId().toString());
                sql.setString(2, cursor);
                sql.setInt(3, limit + 1);
                List<ManagedDocumentChoice> choices = new ArrayList<>();
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) {
                        choices.add(new ManagedDocumentChoice(UUID.fromString(rows.getString(1)), rows.getString(2),
                                rows.getTimestamp(3, utc()).toInstant(), deletionEnabled));
                    }
                }
                var result = page("documents", choices, limit, ManagedDocumentChoice::documentId);
                result.put("canReadAudit", !grantAuditRole.isBlank() && principal.roles().contains(grantAuditRole));
                return result;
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
                    SELECT r.id,v.document_id,v.id,v.version_no,v.revision,r.status,v.status,d.title,d.created_at
                    FROM REVIEW_TASK r JOIN DOCUMENT_VERSION v ON v.id=r.version_id
                    JOIN DOCUMENT d ON d.id=v.document_id
                    JOIN TEMPLATE_VERSION tv ON tv.id=v.template_version_id
                    JOIN TEMPLATE t ON t.id=tv.template_id
                    JOIN DOCUMENT_GRANT gv ON gv.document_id=v.document_id AND gv.user_id=r.reviewer_id
                                           AND gv.action='VIEW' AND gv.active
                    JOIN DOCUMENT_GRANT gr ON gr.document_id=v.document_id AND gr.user_id=r.reviewer_id
                                           AND gr.action='REVIEW' AND gr.active
                    WHERE r.reviewer_id=? AND r.status=? AND r.id>? AND t.document_type IN ('D01','D09','D10')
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
                                rows.getInt(4), rows.getLong(5), rows.getString(6),
                                DocumentVersionStatus.valueOf(rows.getString(7)), rows.getString(8),
                                rows.getTimestamp(9, utc()).toInstant()));
                    }
                }
                return page("tasks", choices, limit, ReviewTaskChoice::reviewTaskId);
            }
        });
    }

    Map<String, Object> grantAudit(String token, UUID documentId, Instant from, Instant to, String cursor, int limit) {
        return query(connection -> {
            var principal = sessions.authenticate(connection, token);
            if (grantAuditRole.isBlank() || !principal.roles().contains(grantAuditRole)) {
                requireAllowed(Decision.ACTION_FORBIDDEN);
            }
            requireAllowed(authorization.authorize(connection, token, documentId, Operation.MANAGE_GRANTS, null));
            var utc = utc();
            Timestamp anchor = auditAnchor(connection, documentId, cursor, utc);
            if (anchor != null && ((from != null && anchor.toInstant().isBefore(from))
                    || (to != null && !anchor.toInstant().isBefore(to)))) throw D01Http.invalid();
            List<GrantAuditEvent> events = new ArrayList<>();
            String statement = """
                    SELECT a.id,a.actor_id,a.account_id,a.grant_action,a.previous_active,a.new_active,
                           a.result,a.occurred_at,a.request_id,actor.login_name,target.login_name
                    FROM AUDIT_EVENT a
                    LEFT JOIN USER_ACCOUNT actor ON actor.id=a.actor_id
                    LEFT JOIN USER_ACCOUNT target ON target.id=a.account_id
                    WHERE a.document_id=? AND a.action='DOCUMENT_GRANT_CHANGED'
                      AND EXISTS (SELECT 1 FROM DOCUMENT_VERSION v JOIN TEMPLATE_VERSION tv ON v.template_version_id=tv.id
                                  JOIN TEMPLATE t ON tv.template_id=t.id
                                  WHERE v.document_id=a.document_id AND t.document_type IN ('D01','D09','D10'))
                    """
                    + (from == null ? "" : " AND a.occurred_at>=?")
                    + (to == null ? "" : " AND a.occurred_at<?")
                    + (anchor == null ? "" : " AND (a.occurred_at<? OR (a.occurred_at=? AND a.id<?))")
                    + " ORDER BY a.occurred_at DESC,a.id DESC LIMIT ?";
            try (var sql = connection.prepareStatement(statement)) {
                int parameter = 1;
                sql.setString(parameter++, documentId.toString());
                if (from != null) sql.setTimestamp(parameter++, Timestamp.from(from), utc);
                if (to != null) sql.setTimestamp(parameter++, Timestamp.from(to), utc);
                if (anchor != null) {
                    sql.setTimestamp(parameter++, anchor, utc);
                    sql.setTimestamp(parameter++, anchor, utc);
                    sql.setString(parameter++, cursor);
                }
                sql.setInt(parameter, limit + 1);
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) {
                        events.add(new GrantAuditEvent(UUID.fromString(rows.getString(1)),
                                UUID.fromString(rows.getString(2)), documentId, UUID.fromString(rows.getString(3)),
                                rows.getString(4), rows.getObject(5, Boolean.class), rows.getBoolean(6),
                                rows.getString(7), rows.getTimestamp(8, utc).toInstant(), rows.getString(9),
                                rows.getString(10), rows.getString(11)));
                    }
                }
            }
            return page("events", events, limit, GrantAuditEvent::eventId);
        });
    }

    private static Timestamp auditAnchor(Connection connection, UUID documentId, String cursor, Calendar utc)
            throws SQLException {
        if (cursor.isEmpty()) return null;
        try (var sql = connection.prepareStatement("SELECT occurred_at FROM AUDIT_EVENT"
                + " WHERE id=? AND document_id=? AND action='DOCUMENT_GRANT_CHANGED'")) {
            sql.setString(1, cursor);
            sql.setString(2, documentId.toString());
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) throw D01Http.invalid();
                return rows.getTimestamp(1, utc);
            }
        }
    }

    private static Calendar utc() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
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

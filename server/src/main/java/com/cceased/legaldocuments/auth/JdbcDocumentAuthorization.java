package com.cceased.legaldocuments.auth;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.*;

/** T11-D01: load trusted current permissions, then reuse the approved D01 policy.
 * All methods use the caller's transaction, do not commit/rollback it, and do not open HTTP routes.
 * Authenticate before taking any document/version locks. Multi-user use cases must lock account
 * IDs in the documented order before invoking this adapter; do not retain decisions after commit.
 * Database errors propagate so the caller can roll back, never becoming an ALLOW decision.
 */
public final class JdbcDocumentAuthorization {
    /** Authenticated identity lacks the required action; map to ACTION_FORBIDDEN, not 401. */
    public static final class Forbidden extends RuntimeException {
        public Forbidden() { super("Action forbidden"); }
    }

    /** Deployment-reviewed role codes; no hard-coded administrator or role-name shortcuts. */
    public record RoleMapping(Set<String> inputCodes, Set<String> reviewerCodes) {
        public RoleMapping {
            inputCodes = Set.copyOf(inputCodes);
            reviewerCodes = Set.copyOf(reviewerCodes);
            if (inputCodes.stream().anyMatch(String::isBlank) || reviewerCodes.stream().anyMatch(String::isBlank)) {
                throw new IllegalArgumentException("Role codes must be nonblank");
            }
        }
    }

    private final JdbcSessionService sessions;
    private final RoleMapping roles;
    private final DocumentAuthorizationPolicy policy = new DocumentAuthorizationPolicy();

    public JdbcDocumentAuthorization(JdbcSessionService sessions, RoleMapping roles) {
        this.sessions = Objects.requireNonNull(sessions);
        this.roles = Objects.requireNonNull(roles);
    }

    /** Business state/version ownership must also be checked by the owning module. */
    public Decision authorize(Connection connection, String token, UUID documentId,
                              Operation operation, UUID currentAssignedReviewerId) throws SQLException {
        Objects.requireNonNull(operation);
        if (operation == Operation.EXPORT) {
            throw new IllegalArgumentException("Use authorizeExport with the exact version approval");
        }
        try {
            Access access = currentAccess(connection, token, documentId);
            return access == null ? Decision.NOT_FOUND
                    : policy.authorize(access, documentId, operation, currentAssignedReviewerId);
        } catch (JdbcSessionService.Rejected ex) {
            return Decision.UNAUTHENTICATED;
        }
    }

    /** Target is a trusted projection supplied by the version/review owner, never client JSON.
     * The export owner must call this again with a fresh target before writing file bytes.
     */
    public Decision authorizeExport(Connection connection, String token, UUID documentId,
                                    UUID versionId, ExportTarget target) throws SQLException {
        try {
            Access access = currentAccess(connection, token, documentId);
            return access == null ? Decision.NOT_FOUND
                    : policy.authorizeExport(access, documentId, versionId, target);
        } catch (JdbcSessionService.Rejected ex) {
            return Decision.UNAUTHENTICATED;
        }
    }

    /** Export Source handoff: current permission projection only, never version/body data.
     * Call in a fresh caller-owned transaction at request entry and again before writing bytes.
     * Invalid identity returns null (policy maps it to 401). A missing/invisible document returns
     * an authenticated projection with no grants (policy maps it to 404, not a false 401).
     * The version/review owner supplies ExportTarget separately; this is not permission to stream.
     * SQL failures propagate; the caller must roll back and return a sanitized service error.
     */
    public Access readCurrentExportAccess(Connection connection, String token, UUID documentId) throws SQLException {
        Objects.requireNonNull(documentId, "Validated document ID required");
        try {
            return currentAccess(connection, token, documentId);
        } catch (JdbcSessionService.Rejected ex) {
            return null;
        }
    }

    /** Call before document creation, while holding the account lock in this transaction.
     * The document owner separately checks a published, applicable template. No rights are written.
     * Invalid sessions throw Rejected; false means an authenticated account lacks the input role.
     */
    public boolean mayCreate(Connection connection, String token) throws SQLException {
        return hasAny(sessions.authenticate(connection, token).roles(), roles.inputCodes());
    }

    /** Rechecks input role/session, then writes exactly the four D-22 grants in caller transaction.
     * Caller must already have authenticated before inserting its new document and first draft;
     * on any exception it must roll back the whole creation, not commit partial grants.
     */
    public void insertInitialCreatorGrants(Connection connection, String token, UUID documentId) throws SQLException {
        if (!mayCreate(connection, token)) throw new Forbidden();
        sessions.insertInitialCreatorGrants(connection, documentId, token);
    }

    /** For the task executor only. Session and actor IDs are loaded from the persisted task. */
    public Decision authorizeRecordedGeneration(Connection connection, UUID sessionId, UUID actorId,
                                                 UUID documentId) throws SQLException {
        try {
            var principal = sessions.authenticateRecordedSession(connection, sessionId, actorId);
            return policy.authorize(currentAccess(connection, principal, documentId),
                    documentId, Operation.GENERATE, null);
        } catch (JdbcSessionService.Rejected rejected) {
            return Decision.UNAUTHENTICATED;
        }
    }

    private Access currentAccess(Connection connection, String token, UUID documentId) throws SQLException {
        return currentAccess(connection, sessions.authenticate(connection, token), documentId);
    }

    private Access currentAccess(Connection connection, JdbcSessionService.Principal principal, UUID documentId)
            throws SQLException {
        if (documentId == null) return null;
        // The common DOCUMENT row coordinates grant changes with protected business writes.
        try (PreparedStatement statement = connection.prepareStatement("SELECT id FROM DOCUMENT WHERE id=? FOR UPDATE")) {
            statement.setString(1, documentId.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return projection(principal, documentId, Set.of());
            }
        }
        Set<Grant> grants = EnumSet.noneOf(Grant.class);
        // Locking read sees current grants even in a transaction with an older read snapshot.
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT action,active FROM DOCUMENT_GRANT WHERE document_id=? AND user_id=? FOR UPDATE")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, principal.userId().toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    if (!result.getBoolean("active")) continue;
                    String action = result.getString("action");
                    // Unknown future actions confer no existing permission.
                    for (Grant grant : Grant.values()) { if (grant.name().equals(action)) grants.add(grant); }
                }
            }
        }
        return projection(principal, documentId, grants);
    }

    private Access projection(JdbcSessionService.Principal principal, UUID documentId, Set<Grant> grants) {
        return new Access(principal.userId(), documentId, true, true,
                hasAny(principal.roles(), roles.inputCodes()), hasAny(principal.roles(), roles.reviewerCodes()), grants);
    }

    private static boolean hasAny(Set<String> current, Set<String> configured) {
        return current.stream().anyMatch(configured::contains);
    }
}

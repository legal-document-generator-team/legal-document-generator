package com.cceased.legaldocuments.review;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Access;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Grant;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization.RoleMapping;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * T06-D01: loads a candidate reviewer's current account status, roles and document grants and
 * reuses {@link DocumentAuthorizationPolicy#eligibleReviewer}. A review role alone is never
 * enough; the candidate also needs the document's VIEW and REVIEW grants.
 *
 * <p>{@link #eligible} is a read-only projection for queries. Any check that may be followed by
 * an assignment or handoff write must use {@link #eligibleForAssignment}, which takes locking
 * reads so an account disable, role change or grant revocation cannot commit between the check
 * and the REVIEW_TASK insert in the same transaction. Lock order for that path is
 * USER_ACCOUNT -> USER_ROLE -> DOCUMENT -> DOCUMENT_GRANT; the caller adds DOCUMENT_VERSION and
 * REVIEW_TASK afterwards.</p>
 *
 * <p>The lock order covers a single candidate. When the submitting actor and the candidate are
 * different accounts, the actor's USER_ACCOUNT is already locked by session authentication before
 * this class runs. A shared multi-account lock helper ordered by account ID is still required with
 * 马 to remove the residual cross-user deadlock window; see T07-D01.</p>
 */
public final class ReviewerEligibility {
    private final RoleMapping roles;
    private final DocumentAuthorizationPolicy policy = new DocumentAuthorizationPolicy();

    public ReviewerEligibility(RoleMapping roles) {
        this.roles = Objects.requireNonNull(roles, "roles");
    }

    /** Non-locking candidate check; never use this immediately before assigning a task. */
    public boolean eligible(Connection connection, UUID documentId, UUID reviewerId) throws SQLException {
        return evaluate(connection, documentId, reviewerId, false);
    }

    /**
     * Locking qualification check for assignment and generation handoff transactions.
     * It re-reads the candidate's current account, roles and document grants under lock and
     * decides only from those locked values.
     */
    public boolean eligibleForAssignment(Connection connection, UUID documentId, UUID reviewerId)
            throws SQLException {
        return evaluate(connection, documentId, reviewerId, true);
    }

    /**
     * Locks the candidate's account and role rows before the caller takes DOCUMENT locks, so the
     * account/role part of the documented order stays ahead of DOCUMENT. It does not decide
     * eligibility; call {@link #eligibleForAssignment} after the caller's own authorization.
     */
    void lockCandidate(Connection connection, UUID reviewerId) throws SQLException {
        if (reviewerId == null) {
            return;
        }
        enabled(connection, reviewerId, true);
        lockUserRoles(connection, reviewerId);
    }

    /** Checks the configured recipient before creating a document. The caller locks the accounts first. */
    public boolean enabledReviewerForInitialGrant(Connection connection, UUID reviewerId) throws SQLException {
        return Boolean.TRUE.equals(enabled(connection, reviewerId, true))
                && roles(connection, reviewerId, true).stream().anyMatch(roles.reviewerCodes()::contains);
    }

    private boolean evaluate(Connection connection, UUID documentId, UUID reviewerId, boolean lock)
            throws SQLException {
        if (documentId == null || reviewerId == null) {
            return false;
        }
        Boolean enabled = enabled(connection, reviewerId, lock);
        if (!Boolean.TRUE.equals(enabled)) {
            return false;
        }
        boolean reviewRole = roles(connection, reviewerId, lock).stream()
                .anyMatch(roles.reviewerCodes()::contains);
        Set<Grant> grants = grants(connection, documentId, reviewerId, lock);
        Access access = new Access(reviewerId, documentId, true, true, false, reviewRole, grants);
        return policy.eligibleReviewer(access, documentId);
    }

    private Boolean enabled(Connection connection, UUID userId, boolean lock) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT status FROM USER_ACCOUNT WHERE id=?" + (lock ? " FOR UPDATE" : ""))) {
            statement.setString(1, userId.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? "ENABLED".equals(result.getString(1)) : null;
            }
        }
    }

    private Set<String> roles(Connection connection, UUID userId, boolean lock) throws SQLException {
        if (lock) {
            lockUserRoles(connection, userId);
        }
        Set<String> codes = new HashSet<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT r.code FROM USER_ROLE ur JOIN ROLE r ON r.id=ur.role_id WHERE ur.user_id=?"
                        + (lock ? " FOR UPDATE" : ""))) {
            statement.setString(1, userId.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    codes.add(result.getString(1));
                }
            }
        }
        return codes;
    }

    private void lockUserRoles(Connection connection, UUID userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT role_id FROM USER_ROLE WHERE user_id=? FOR UPDATE")) {
            statement.setString(1, userId.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    // Locking read: the row locks are the result, no value is consumed here.
                }
            }
        }
    }

    private Set<Grant> grants(Connection connection, UUID documentId, UUID userId, boolean lock)
            throws SQLException {
        lockDocument(connection, documentId, lock);
        Set<Grant> grants = EnumSet.noneOf(Grant.class);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT action,active FROM DOCUMENT_GRANT WHERE document_id=? AND user_id=?"
                        + (lock ? " FOR UPDATE" : ""))) {
            statement.setString(1, documentId.toString());
            statement.setString(2, userId.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    if (!result.getBoolean("active")) {
                        continue;
                    }
                    String action = result.getString("action");
                    for (Grant grant : Grant.values()) {
                        if (grant.name().equals(action)) {
                            grants.add(grant);
                        }
                    }
                }
            }
        }
        return grants;
    }

    private void lockDocument(Connection connection, UUID documentId, boolean lock) throws SQLException {
        if (!lock) {
            return;
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id FROM DOCUMENT WHERE id=? FOR UPDATE")) {
            statement.setString(1, documentId.toString());
            try (ResultSet result = statement.executeQuery()) {
                // The locked DOCUMENT row coordinates grant changes with this eligibility check.
                result.next();
            }
        }
    }
}

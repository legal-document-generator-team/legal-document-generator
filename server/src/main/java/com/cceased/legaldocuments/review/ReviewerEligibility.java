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
 * <p>Reads are intentionally non-locking: the authoritative check for a decision is repeated
 * inside the decision transaction through the auth adapter plus the current assignment.
 * Historical model-task reviewers and the document creator's identity grant nothing here.</p>
 */
public final class ReviewerEligibility {
    private final RoleMapping roles;
    private final DocumentAuthorizationPolicy policy = new DocumentAuthorizationPolicy();

    public ReviewerEligibility(RoleMapping roles) {
        this.roles = Objects.requireNonNull(roles, "roles");
    }

    public boolean eligible(Connection connection, UUID documentId, UUID reviewerId) throws SQLException {
        if (documentId == null || reviewerId == null) {
            return false;
        }
        Boolean enabled = enabled(connection, reviewerId);
        if (!Boolean.TRUE.equals(enabled)) {
            return false;
        }
        boolean reviewRole = roles(connection, reviewerId).stream().anyMatch(roles.reviewerCodes()::contains);
        Set<Grant> grants = grants(connection, documentId, reviewerId);
        Access access = new Access(reviewerId, documentId, true, true, false, reviewRole, grants);
        return policy.eligibleReviewer(access, documentId);
    }

    private Boolean enabled(Connection connection, UUID userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT status FROM USER_ACCOUNT WHERE id=?")) {
            statement.setString(1, userId.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? "ENABLED".equals(result.getString(1)) : null;
            }
        }
    }

    private Set<String> roles(Connection connection, UUID userId) throws SQLException {
        Set<String> codes = new HashSet<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT r.code FROM USER_ROLE ur JOIN ROLE r ON r.id=ur.role_id WHERE ur.user_id=?")) {
            statement.setString(1, userId.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    codes.add(result.getString(1));
                }
            }
        }
        return codes;
    }

    private Set<Grant> grants(Connection connection, UUID documentId, UUID userId) throws SQLException {
        Set<Grant> grants = EnumSet.noneOf(Grant.class);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT action FROM DOCUMENT_GRANT WHERE document_id=? AND user_id=? AND active=TRUE")) {
            statement.setString(1, documentId.toString());
            statement.setString(2, userId.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    String action = result.getString(1);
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
}

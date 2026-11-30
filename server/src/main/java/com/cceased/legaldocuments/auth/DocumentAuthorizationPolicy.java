package com.cceased.legaldocuments.auth;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * T11-D01 / SPEC-01 AC01, D-22: document-scoped decisions only.
 * This component neither authenticates requests nor grants access to HTTP routes.
 * Callers must load current account, session and grants inside the use-case transaction,
 * repeat the check before committing/writing an export, and check version/task state.
 * Never retain Access between requests or treat a decision as a reusable capability.
 */
public final class DocumentAuthorizationPolicy {
    public enum Grant { VIEW, EDIT, GENERATE, REVIEW, EXPORT, MANAGE_GRANTS }

    public enum Operation {
        VIEW, EDIT, GENERATE, REVIEW, EXPORT, MANAGE_GRANTS, SUBMIT_REVIEW, QUERY_REVIEWERS
    }

    public enum Decision { ALLOW, UNAUTHENTICATED, NOT_FOUND, ACTION_FORBIDDEN, ILLEGAL_STATE }

    /** Trusted, current repository projection for exactly one account and document. */
    public record Access(UUID userId, UUID documentId, boolean accountEnabled,
                         boolean sessionActive, boolean inputRole, boolean reviewRole,
                         Set<Grant> grants) {
        public Access {
            Objects.requireNonNull(userId);
            Objects.requireNonNull(documentId);
            grants = Set.copyOf(grants);
        }

        public boolean authenticated() {
            return accountEnabled && sessionActive;
        }
    }

    /** Loaded target; null means absent. Approval must refer to this exact version. */
    public record ExportTarget(UUID documentId, UUID versionId, boolean approved,
                               UUID approvedDecisionVersionId) {
        public ExportTarget {
            Objects.requireNonNull(documentId);
            Objects.requireNonNull(versionId);
        }
    }

    /** Creation-time values only; callers insert these once with the document transaction.
     * Do not call this to restore grants on later reads or edits. */
    public Set<Grant> initialCreatorGrants() {
        return Set.of(Grant.VIEW, Grant.EDIT, Grant.GENERATE, Grant.EXPORT);
    }

    /** Template publication/applicability must be checked by the template/document owner. */
    public boolean canCreate(Access current) {
        return current != null && current.authenticated() && current.inputRole();
    }

    /** Candidate qualification; task assignment is separately required for a decision. */
    public boolean eligibleReviewer(Access current, UUID documentId) {
        return matches(current, documentId) && current.authenticated() && current.reviewRole()
                && current.grants().containsAll(Set.of(Grant.VIEW, Grant.REVIEW));
    }

    /** REVIEW checks the current assignee, not a historical model-task reviewer. */
    public Decision authorize(Access current, UUID documentId, Operation operation,
                              UUID assignedReviewerId) {
        Objects.requireNonNull(operation);
        if (current == null || !current.authenticated()) {
            return Decision.UNAUTHENTICATED;
        }
        if (!matches(current, documentId)) {
            return Decision.NOT_FOUND;
        }
        Set<Grant> grants = current.grants();
        boolean view = grants.contains(Grant.VIEW);
        boolean manage = grants.contains(Grant.MANAGE_GRANTS);
        // Only these management queries may reveal a document without VIEW.
        boolean visible = switch (operation) {
            case MANAGE_GRANTS, QUERY_REVIEWERS -> view || manage;
            case EXPORT -> view || grants.contains(Grant.EXPORT);
            default -> view;
        };
        if (!visible) {
            return Decision.NOT_FOUND;
        }
        boolean allowed = switch (operation) {
            case VIEW -> view;
            case EDIT -> view && grants.contains(Grant.EDIT);
            case GENERATE -> view && grants.contains(Grant.GENERATE);
            case REVIEW -> eligibleReviewer(current, documentId)
                    && current.userId().equals(assignedReviewerId);
            case EXPORT -> grants.contains(Grant.EXPORT);
            case MANAGE_GRANTS -> manage;
            case SUBMIT_REVIEW -> view && grants.containsAll(Set.of(Grant.EDIT, Grant.GENERATE));
            case QUERY_REVIEWERS -> manage || (view && grants.contains(Grant.GENERATE));
        };
        return allowed ? Decision.ALLOW : Decision.ACTION_FORBIDDEN;
    }

    /** API contract section 3.3: ordered, non-disclosing export checks. */
    public Decision authorizeExport(Access current, UUID documentId, UUID versionId,
                                    ExportTarget target) {
        if (current == null || !current.authenticated()) {
            return Decision.UNAUTHENTICATED;
        }
        if (!matches(current, documentId) || versionId == null || target == null
                || !documentId.equals(target.documentId()) || !versionId.equals(target.versionId())) {
            return Decision.NOT_FOUND;
        }
        Decision permission = authorize(current, documentId, Operation.EXPORT, null);
        if (permission != Decision.ALLOW) {
            return permission;
        }
        if (!target.approved() || !versionId.equals(target.approvedDecisionVersionId())) {
            return current.grants().contains(Grant.VIEW) ? Decision.ILLEGAL_STATE : Decision.NOT_FOUND;
        }
        return Decision.ALLOW;
    }

    private boolean matches(Access current, UUID documentId) {
        return current != null && documentId != null && current.documentId().equals(documentId);
    }
}

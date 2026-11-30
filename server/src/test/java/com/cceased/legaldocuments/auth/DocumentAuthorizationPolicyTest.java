package com.cceased.legaldocuments.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import static com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.*;
import static org.junit.jupiter.api.Assertions.*;

class DocumentAuthorizationPolicyTest {
    private static final UUID USER = UUID.randomUUID();
    private static final UUID OTHER_USER = UUID.randomUUID();
    private static final UUID DOCUMENT = UUID.randomUUID();
    private static final UUID OTHER_DOCUMENT = UUID.randomUUID();
    private static final UUID VERSION = UUID.randomUUID();
    private static final UUID OTHER_VERSION = UUID.randomUUID();
    private final DocumentAuthorizationPolicy policy = new DocumentAuthorizationPolicy();

    private Access access(Grant... grants) {
        return new Access(USER, DOCUMENT, true, true, false, false, Set.of(grants));
    }

    private Decision decide(Access current, Operation operation) {
        return policy.authorize(current, DOCUMENT, operation, USER);
    }

    private ExportTarget approved() {
        return new ExportTarget(DOCUMENT, VERSION, true, VERSION);
    }

    @Test
    void creatorGetsExactlyFourInitialGrantsWithoutReviewOrManagement() {
        Set<Grant> initial = policy.initialCreatorGrants();
        assertEquals(Set.of(Grant.VIEW, Grant.EDIT, Grant.GENERATE, Grant.EXPORT), initial);
        assertThrows(UnsupportedOperationException.class, () -> initial.add(Grant.REVIEW));
        Access creator = new Access(USER, DOCUMENT, true, true, true, false, initial);
        assertEquals(Decision.ACTION_FORBIDDEN, decide(creator, Operation.REVIEW));
        assertEquals(Decision.ACTION_FORBIDDEN, decide(creator, Operation.MANAGE_GRANTS));
        assertEquals(Decision.ALLOW, decide(creator, Operation.SUBMIT_REVIEW));
    }

    @Test
    void noIdentityDisabledAccountAndRevokedSessionDenyEvenAllGrants() {
        for (Operation operation : Operation.values()) {
            assertEquals(Decision.UNAUTHENTICATED, decide(null, operation));
            for (boolean enabled : new boolean[]{false, true}) {
                for (boolean active : new boolean[]{false, true}) {
                    if (enabled && active) continue;
                    Access current = new Access(USER, DOCUMENT, enabled, active, true, true,
                            EnumSet.allOf(Grant.class));
                    assertEquals(Decision.UNAUTHENTICATED, decide(current, operation));
                    assertEquals(Decision.UNAUTHENTICATED,
                            policy.authorizeExport(current, DOCUMENT, VERSION, approved()));
                    assertFalse(policy.canCreate(current));
                    assertFalse(policy.eligibleReviewer(current, DOCUMENT));
                }
            }
        }
    }

    @Test
    void grantsCannotBeBorrowedFromAnotherDocument() {
        Access full = new Access(USER, DOCUMENT, true, true, true, true, EnumSet.allOf(Grant.class));
        for (Operation operation : Operation.values()) {
            assertEquals(Decision.NOT_FOUND, policy.authorize(full, OTHER_DOCUMENT, operation, USER));
            assertEquals(Decision.NOT_FOUND, policy.authorize(full, null, operation, USER));
        }
        assertFalse(policy.eligibleReviewer(full, OTHER_DOCUMENT));
    }

    @Test
    void managementDoesNotConferBodyReviewOrExportAndCanQueryCandidates() {
        Access manager = access(Grant.MANAGE_GRANTS);
        for (Operation operation : new Operation[]{Operation.VIEW, Operation.EDIT, Operation.GENERATE,
                Operation.REVIEW, Operation.EXPORT, Operation.SUBMIT_REVIEW}) {
            assertEquals(Decision.NOT_FOUND, decide(manager, operation));
        }
        assertEquals(Decision.ALLOW, decide(manager, Operation.MANAGE_GRANTS));
        assertEquals(Decision.ALLOW, decide(manager, Operation.QUERY_REVIEWERS));
        assertEquals(Decision.NOT_FOUND, policy.authorizeExport(manager, DOCUMENT, VERSION, approved()));
    }

    @Test
    void viewingAloneCannotEditGenerateSubmitOrQueryCandidates() {
        Access viewer = access(Grant.VIEW);
        assertEquals(Decision.ALLOW, decide(viewer, Operation.VIEW));
        for (Operation operation : Operation.values()) {
            if (operation != Operation.VIEW) {
                assertEquals(Decision.ACTION_FORBIDDEN, decide(viewer, operation));
            }
        }
    }

    @Test
    void editingGeneratingAndManualSubmissionHaveDistinctRequirements() {
        assertEquals(Decision.ALLOW, decide(access(Grant.VIEW, Grant.EDIT), Operation.EDIT));
        assertEquals(Decision.ACTION_FORBIDDEN,
                decide(access(Grant.VIEW, Grant.EDIT), Operation.SUBMIT_REVIEW));
        assertEquals(Decision.ALLOW, decide(access(Grant.VIEW, Grant.GENERATE), Operation.GENERATE));
        assertEquals(Decision.ALLOW, decide(access(Grant.VIEW, Grant.GENERATE), Operation.QUERY_REVIEWERS));
        assertEquals(Decision.ACTION_FORBIDDEN,
                decide(access(Grant.VIEW, Grant.GENERATE), Operation.SUBMIT_REVIEW));
        assertEquals(Decision.ALLOW,
                decide(access(Grant.VIEW, Grant.EDIT, Grant.GENERATE), Operation.SUBMIT_REVIEW));
        assertEquals(Decision.NOT_FOUND, decide(access(Grant.EDIT, Grant.GENERATE), Operation.SUBMIT_REVIEW));
    }

    @Test
    void reviewRequiresCurrentRoleBothGrantsAndCurrentAssignment() {
        for (boolean role : new boolean[]{false, true}) {
            for (Set<Grant> grants : Set.of(Set.<Grant>of(), Set.of(Grant.VIEW),
                    Set.of(Grant.REVIEW), Set.of(Grant.VIEW, Grant.REVIEW))) {
                Access candidate = new Access(USER, DOCUMENT, true, true, false, role, grants);
                boolean qualified = role && grants.size() == 2;
                assertEquals(qualified, policy.eligibleReviewer(candidate, DOCUMENT));
                assertEquals(qualified ? Decision.ALLOW
                                : grants.contains(Grant.VIEW) ? Decision.ACTION_FORBIDDEN : Decision.NOT_FOUND,
                        decide(candidate, Operation.REVIEW));
                assertNotEquals(Decision.ALLOW,
                        policy.authorize(candidate, DOCUMENT, Operation.REVIEW, OTHER_USER));
                assertNotEquals(Decision.ALLOW,
                        policy.authorize(candidate, DOCUMENT, Operation.REVIEW, null));
            }
        }
    }

    @Test
    void createRequiresInputRoleAndActiveIdentityWithoutImplyingDocumentRights() {
        assertFalse(policy.canCreate(null));
        assertFalse(policy.canCreate(access(Grant.MANAGE_GRANTS)));
        Access input = new Access(USER, DOCUMENT, true, true, true, false, Set.of());
        assertTrue(policy.canCreate(input));
        for (Operation operation : Operation.values()) {
            assertEquals(Decision.NOT_FOUND, decide(input, operation));
        }
    }

    @Test
    void currentRevocationIsObservedAndCreatorPermissionsAreNeverRestored() {
        Access before = access(Grant.VIEW, Grant.EXPORT);
        assertEquals(Decision.ALLOW, policy.authorizeExport(before, DOCUMENT, VERSION, approved()));
        Access revoked = access(Grant.VIEW);
        assertEquals(Decision.ACTION_FORBIDDEN, policy.authorizeExport(revoked, DOCUMENT, VERSION, approved()));
        assertEquals(Decision.NOT_FOUND, decide(access(), Operation.VIEW));
    }

    @Test
    void accessCopiesGrantsRatherThanRetainingMutableInput() {
        Set<Grant> mutable = EnumSet.of(Grant.VIEW);
        Access current = new Access(USER, DOCUMENT, true, true, false, false, mutable);
        mutable.add(Grant.EXPORT);
        assertEquals(Decision.ACTION_FORBIDDEN, decide(current, Operation.EXPORT));
        assertThrows(UnsupportedOperationException.class, () -> current.grants().clear());
        assertThrows(NullPointerException.class,
                () -> new Access(USER, DOCUMENT, true, true, false, false, null));
    }

    @Test
    void exportOnlyDoesNotConferViewingAndMayExportOnlyExactApprovedVersion() {
        Access exporter = access(Grant.EXPORT);
        assertEquals(Decision.NOT_FOUND, decide(exporter, Operation.VIEW));
        assertEquals(Decision.ALLOW, policy.authorizeExport(exporter, DOCUMENT, VERSION, approved()));
        assertEquals(Decision.NOT_FOUND, policy.authorizeExport(exporter, DOCUMENT, VERSION,
                new ExportTarget(DOCUMENT, VERSION, false, VERSION)));
        assertEquals(Decision.NOT_FOUND, policy.authorizeExport(exporter, DOCUMENT, VERSION,
                new ExportTarget(DOCUMENT, VERSION, true, OTHER_VERSION)));
    }

    @Test
    void exportRejectionsFollowContractOrderWithoutLeakingExistenceOrState() {
        Access both = access(Grant.VIEW, Grant.EXPORT);
        assertEquals(Decision.UNAUTHENTICATED, policy.authorizeExport(null, DOCUMENT, VERSION, null));
        assertEquals(Decision.NOT_FOUND, policy.authorizeExport(both, DOCUMENT, VERSION, null));
        assertEquals(Decision.NOT_FOUND, policy.authorizeExport(both, DOCUMENT, VERSION,
                new ExportTarget(OTHER_DOCUMENT, VERSION, true, VERSION)));
        assertEquals(Decision.NOT_FOUND, policy.authorizeExport(both, DOCUMENT, VERSION,
                new ExportTarget(DOCUMENT, OTHER_VERSION, true, OTHER_VERSION)));
        assertEquals(Decision.NOT_FOUND, policy.authorizeExport(both, OTHER_DOCUMENT, VERSION, approved()));
        assertEquals(Decision.NOT_FOUND, policy.authorizeExport(both, DOCUMENT, null, approved()));
        ExportTarget unapproved = new ExportTarget(DOCUMENT, VERSION, false, null);
        assertEquals(Decision.ACTION_FORBIDDEN,
                policy.authorizeExport(access(Grant.VIEW), DOCUMENT, VERSION, unapproved));
        assertEquals(Decision.ILLEGAL_STATE,
                policy.authorizeExport(both, DOCUMENT, VERSION, unapproved));
        assertEquals(Decision.ILLEGAL_STATE, policy.authorizeExport(both, DOCUMENT, VERSION,
                new ExportTarget(DOCUMENT, VERSION, true, null)));
        assertEquals(Decision.ILLEGAL_STATE, policy.authorizeExport(both, DOCUMENT, VERSION,
                new ExportTarget(DOCUMENT, VERSION, true, OTHER_VERSION)));
        assertEquals(Decision.NOT_FOUND,
                policy.authorizeExport(access(), DOCUMENT, VERSION, approved()));
    }

    // Enumerate all six-grant combinations, independently of unrelated management/review grants.
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
            16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31,
            32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47,
            48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63})
    void exportMatrixForEveryGrantCombination(int mask) {
        Set<Grant> grants = EnumSet.noneOf(Grant.class);
        Grant[] ordered = {Grant.VIEW, Grant.EDIT, Grant.GENERATE, Grant.REVIEW, Grant.EXPORT, Grant.MANAGE_GRANTS};
        for (int bit = 0; bit < ordered.length; bit++) {
            if ((mask & (1 << bit)) != 0) grants.add(ordered[bit]);
        }
        Access current = new Access(USER, DOCUMENT, true, true, false, false, grants);
        boolean view = (mask & 1) != 0;
        boolean export = (mask & 16) != 0;
        assertEquals(export ? Decision.ALLOW : view ? Decision.ACTION_FORBIDDEN : Decision.NOT_FOUND,
                policy.authorizeExport(current, DOCUMENT, VERSION, approved()));
        assertEquals(!view ? Decision.NOT_FOUND : export ? Decision.ILLEGAL_STATE : Decision.ACTION_FORBIDDEN,
                policy.authorizeExport(current, DOCUMENT, VERSION,
                        new ExportTarget(DOCUMENT, VERSION, false, null)));
    }
}

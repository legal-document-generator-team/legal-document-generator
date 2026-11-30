package com.cceased.legaldocuments.auth;

import org.junit.jupiter.api.Test;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;

import static com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.*;
import static org.junit.jupiter.api.Assertions.*;

class JdbcDocumentAuthorizationTest {
    private JdbcDocumentAuthorization adapter(SessionFixture fixture) {
        return new JdbcDocumentAuthorization(fixture.service,
                new JdbcDocumentAuthorization.RoleMapping(Set.of("SYNTHETIC_INPUT"), Set.of("SYNTHETIC_REVIEWER")));
    }

    private UUID document(SessionFixture f) throws SQLException {
        UUID id = UUID.randomUUID();
        f.execute("INSERT INTO DOCUMENT VALUES ('" + id + "','" + f.user + "')");
        return id;
    }

    private void grant(SessionFixture f, UUID document, String action) throws SQLException {
        f.execute("INSERT INTO DOCUMENT_GRANT VALUES ('" + document + "','" + f.user + "','" + action
                + "',TRUE,'" + f.user + "')");
    }

    private UUID role(SessionFixture f, String code) throws SQLException {
        UUID id = UUID.randomUUID();
        f.execute("INSERT INTO ROLE VALUES ('" + id + "','" + code + "')");
        f.execute("INSERT INTO USER_ROLE VALUES ('" + f.user + "','" + id + "')");
        return id;
    }

    @Test void liveGrantsAreScopedToDocumentAndRevocationIsObserved() throws Exception {
        try (var f = new SessionFixture(); var c = f.open()) {
            String token = f.login(); UUID one = document(f), two = document(f);
            grant(f, one, "VIEW"); grant(f, one, "EDIT");
            var auth = adapter(f); c.setAutoCommit(false);
            assertEquals(Decision.ALLOW, auth.authorize(c, token, one, Operation.EDIT, null)); c.commit();
            assertEquals(Decision.NOT_FOUND, auth.authorize(c, token, two, Operation.VIEW, null)); c.commit();
            assertEquals(Decision.NOT_FOUND, auth.authorize(c, token, UUID.randomUUID(), Operation.VIEW, null)); c.commit();
            f.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE action='EDIT'");
            assertEquals(Decision.ACTION_FORBIDDEN, auth.authorize(c, token, one, Operation.EDIT, null)); c.commit();
            f.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE action='VIEW'");
            assertEquals(Decision.NOT_FOUND, auth.authorize(c, token, one, Operation.VIEW, null)); c.commit();
            assertEquals(2, f.count("DOCUMENT")); assertEquals(2, f.count("DOCUMENT_GRANT"));
        }
    }

    @Test void managementAndUnknownActionsDoNotImplyBodyOrExportRights() throws Exception {
        try (var f = new SessionFixture(); var c = f.open()) {
            String token = f.login(); UUID doc = document(f), version = UUID.randomUUID();
            grant(f, doc, "MANAGE_GRANTS"); grant(f, doc, "FUTURE_ADMIN");
            role(f, "ADMIN"); c.setAutoCommit(false); var auth = adapter(f);
            assertEquals(Decision.ALLOW, auth.authorize(c, token, doc, Operation.MANAGE_GRANTS, null));
            assertEquals(Decision.ALLOW, auth.authorize(c, token, doc, Operation.QUERY_REVIEWERS, null));
            assertEquals(Decision.NOT_FOUND, auth.authorize(c, token, doc, Operation.VIEW, null));
            assertEquals(Decision.NOT_FOUND, auth.authorizeExport(c, token, doc, version,
                    new ExportTarget(doc, version, true, version)));
            assertFalse(auth.mayCreate(c, token)); c.rollback();
        }
    }

    @Test void reviewerNeedsCurrentRoleGrantsAndCurrentAssignment() throws Exception {
        try (var f = new SessionFixture(); var c = f.open()) {
            String token = f.login(); UUID doc = document(f); grant(f, doc, "VIEW"); grant(f, doc, "REVIEW");
            var auth = adapter(f); c.setAutoCommit(false);
            assertEquals(Decision.ACTION_FORBIDDEN, auth.authorize(c, token, doc, Operation.REVIEW, f.user)); c.commit();
            UUID reviewerRole = role(f, "SYNTHETIC_REVIEWER");
            assertEquals(Decision.ALLOW, auth.authorize(c, token, doc, Operation.REVIEW, f.user)); c.commit();
            assertEquals(Decision.ACTION_FORBIDDEN, auth.authorize(c, token, doc, Operation.REVIEW, UUID.randomUUID())); c.commit();
            assertEquals(Decision.ACTION_FORBIDDEN, auth.authorize(c, token, doc, Operation.REVIEW, null)); c.commit();
            f.execute("DELETE FROM USER_ROLE WHERE role_id='" + reviewerRole + "'");
            assertEquals(Decision.ACTION_FORBIDDEN, auth.authorize(c, token, doc, Operation.REVIEW, f.user)); c.commit();
            f.execute("INSERT INTO USER_ROLE VALUES ('" + f.user + "','" + reviewerRole + "')");
            f.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE action='REVIEW'");
            assertEquals(Decision.ACTION_FORBIDDEN, auth.authorize(c, token, doc, Operation.REVIEW, f.user)); c.rollback();
        }
    }

    @Test void invalidSessionPrecedesResourceExistenceAndLogoutAndDisableAreCurrent() throws Exception {
        try (var f = new SessionFixture(); var c = f.open()) {
            String token = f.login(); UUID doc = document(f); grant(f, doc, "VIEW");
            var auth = adapter(f); c.setAutoCommit(false);
            assertEquals(Decision.UNAUTHENTICATED, auth.authorize(c, "invalid", UUID.randomUUID(), Operation.VIEW, null)); c.rollback();
            assertEquals(Decision.UNAUTHENTICATED, auth.authorizeExport(c, "invalid", null, null, null)); c.rollback();
            assertEquals(Decision.NOT_FOUND, auth.authorize(c, token, null, Operation.VIEW, null)); c.commit();
            f.service.logout(token);
            assertEquals(Decision.UNAUTHENTICATED, auth.authorize(c, token, doc, Operation.VIEW, null)); c.rollback();
            String second = f.login(); f.service.setAccountEnabled(f.user, false);
            assertEquals(Decision.UNAUTHENTICATED, auth.authorize(c, second, doc, Operation.VIEW, null)); c.rollback();
        }
    }

    @Test void exportChecksCurrentGrantAndExactVersionApprovalInContractOrder() throws Exception {
        try (var f = new SessionFixture(); var c = f.open()) {
            String token = f.login(); UUID doc = document(f), version = UUID.randomUUID(); grant(f, doc, "EXPORT");
            var auth = adapter(f); c.setAutoCommit(false);
            assertEquals(Decision.ALLOW, auth.authorizeExport(c, token, doc, version, new ExportTarget(doc, version, true, version)));
            assertEquals(Decision.NOT_FOUND, auth.authorize(c, token, doc, Operation.VIEW, null));
            assertEquals(Decision.NOT_FOUND, auth.authorizeExport(c, token, doc, version, new ExportTarget(doc, version, false, null))); c.commit();
            grant(f, doc, "VIEW");
            assertEquals(Decision.ILLEGAL_STATE, auth.authorizeExport(c, token, doc, version, new ExportTarget(doc, version, false, null)));
            assertEquals(Decision.ILLEGAL_STATE, auth.authorizeExport(c, token, doc, version,
                    new ExportTarget(doc, version, true, UUID.randomUUID())));
            assertEquals(Decision.NOT_FOUND, auth.authorizeExport(c, token, doc, version,
                    new ExportTarget(UUID.randomUUID(), version, true, version))); c.commit();
            f.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE action='EXPORT'");
            assertEquals(Decision.ACTION_FORBIDDEN, auth.authorizeExport(c, token, doc, version,
                    new ExportTarget(doc, version, true, version))); c.rollback();
            assertThrows(IllegalArgumentException.class, () -> auth.authorize(c, token, doc, Operation.EXPORT, null));
        }
    }

    @Test void creatorHandoffChecksRoleAndKeepsGrantWritesInCallersTransaction() throws Exception {
        try (var f = new SessionFixture(); var c = f.open()) {
            String token = f.login(); var auth = adapter(f); c.setAutoCommit(false);
            assertFalse(auth.mayCreate(c, token)); c.commit();
            UUID input = role(f, "SYNTHETIC_INPUT");
            assertTrue(auth.mayCreate(c, token));
            UUID doc = UUID.randomUUID();
            try (var s = c.prepareStatement("INSERT INTO DOCUMENT VALUES (?,?)")) {
                s.setString(1, doc.toString()); s.setString(2, f.user.toString()); s.executeUpdate();
            }
            auth.insertInitialCreatorGrants(c, token, doc);
            try (var observer = f.open(); var s = observer.createStatement(); var r = s.executeQuery("SELECT COUNT(*) FROM DOCUMENT_GRANT")) {
                r.next(); assertEquals(0, r.getInt(1));
            }
            assertEquals(Decision.ALLOW, auth.authorize(c, token, doc, Operation.GENERATE, null));
            assertEquals(Decision.ACTION_FORBIDDEN, auth.authorize(c, token, doc, Operation.MANAGE_GRANTS, null));
            c.rollback(); assertEquals(0, f.count("DOCUMENT")); assertEquals(0, f.count("DOCUMENT_GRANT"));
            f.execute("DELETE FROM USER_ROLE WHERE role_id='" + input + "'");
            UUID existing = document(f);
            assertThrows(JdbcDocumentAuthorization.Forbidden.class, () -> auth.insertInitialCreatorGrants(c, token, existing)); c.rollback();
            assertEquals(0, f.count("DOCUMENT_GRANT"));
        }
    }

    @Test void emptyRoleMappingDeniesCreationAndReviewAndMappingIsImmutable() throws Exception {
        var mutable = new java.util.HashSet<String>(); mutable.add("SYNTHETIC_INPUT");
        var mapping = new JdbcDocumentAuthorization.RoleMapping(mutable, Set.of()); mutable.clear();
        assertEquals(Set.of("SYNTHETIC_INPUT"), mapping.inputCodes());
        assertThrows(UnsupportedOperationException.class, () -> mapping.inputCodes().clear());
        assertThrows(IllegalArgumentException.class, () -> new JdbcDocumentAuthorization.RoleMapping(Set.of(" "), Set.of()));
        try (var f = new SessionFixture(); var c = f.open()) {
            role(f, "SYNTHETIC_INPUT"); role(f, "SYNTHETIC_REVIEWER");
            String token = f.login(); UUID doc = document(f); grant(f, doc, "VIEW"); grant(f, doc, "REVIEW");
            var auth = new JdbcDocumentAuthorization(f.service, new JdbcDocumentAuthorization.RoleMapping(Set.of(), Set.of()));
            c.setAutoCommit(false); assertFalse(auth.mayCreate(c, token));
            assertEquals(Decision.ACTION_FORBIDDEN, auth.authorize(c, token, doc, Operation.REVIEW, f.user)); c.rollback();
        }
    }

    @Test void missingTablesPropagateFailureAndAutoCommitIsNotAccepted() throws Exception {
        try (var f = new SessionFixture(); var c = f.open()) {
            var auth = adapter(f); String token = f.login(); UUID doc = document(f);
            assertThrows(IllegalStateException.class, () -> auth.authorize(c, token, doc, Operation.VIEW, null));
            f.execute("DROP TABLE DOCUMENT_GRANT"); c.setAutoCommit(false);
            assertThrows(SQLException.class, () -> auth.authorize(c, token, doc, Operation.VIEW, null)); c.rollback();
        }
    }

    @Test void grantsHeldByAnotherAccountAndCreatorIdentityNeverConferAccess() throws Exception {
        try (var f = new SessionFixture(); var c = f.open()) {
            UUID otherUser = UUID.randomUUID(), doc = document(f);
            try (var s = f.keepAlive.prepareStatement("INSERT INTO USER_ACCOUNT VALUES (?,?,?,?)")) {
                s.setString(1, otherUser.toString()); s.setString(2, "synthetic-other");
                s.setString(3, SessionFixture.HASH); s.setString(4, "ENABLED"); s.executeUpdate();
            }
            f.execute("INSERT INTO DOCUMENT_GRANT VALUES ('"+doc+"','"+otherUser+"','VIEW',TRUE,'"+f.user+"')");
            String token = f.login(); var auth = adapter(f); c.setAutoCommit(false);
            assertEquals(Decision.NOT_FOUND, auth.authorize(c, token, doc, Operation.VIEW, null)); c.commit();
            grant(f, doc, "VIEW"); grant(f, doc, "GENERATE");
            assertEquals(Decision.ALLOW, auth.authorize(c, token, doc, Operation.GENERATE, null)); c.commit();
            f.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE user_id='"+f.user+"'");
            assertEquals(Decision.NOT_FOUND, auth.authorize(c, token, doc, Operation.GENERATE, null)); c.rollback();
        }
    }
}

package com.cceased.legaldocuments.auth;

import org.junit.jupiter.api.Test;
import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import static com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.*;
import static org.junit.jupiter.api.Assertions.*;

class ExportAccessReadTest {
    private JdbcDocumentAuthorization reader(SessionFixture f) {
        return new JdbcDocumentAuthorization(f.service,new JdbcDocumentAuthorization.RoleMapping(Set.of(),Set.of()));
    }
    private UUID document(SessionFixture f,String action) throws SQLException {
        UUID doc=UUID.randomUUID();
        f.execute("INSERT INTO DOCUMENT VALUES ('"+doc+"','"+f.user+"')");
        f.execute("INSERT INTO DOCUMENT_GRANT VALUES ('"+doc+"','"+f.user+"','"+action+"',TRUE,'"+f.user+"')");
        return doc;
    }

    @Test void onlyCurrentIdentityFailureReturnsNullAndMissingDocumentRemains404() throws Exception {
        try(var f=new SessionFixture();var c=f.open()) {
            var reader=reader(f);var policy=new DocumentAuthorizationPolicy();UUID doc=UUID.randomUUID();
            c.setAutoCommit(false);
            assertNull(reader.readCurrentExportAccess(c,"invalid",doc));c.rollback();
            String token=f.login();var access=reader.readCurrentExportAccess(c,token,doc);
            assertNotNull(access);assertEquals(f.user,access.userId());assertTrue(access.grants().isEmpty());
            assertEquals(Decision.NOT_FOUND,policy.authorizeExport(access,doc,UUID.randomUUID(),null));c.commit();
            f.service.logout(token);assertNull(reader.readCurrentExportAccess(c,token,doc));c.rollback();
        }
    }

    @Test void exportOnlyProjectionDoesNotRequireViewAndIsReReadBeforeOutput() throws Exception {
        try(var f=new SessionFixture();var c=f.open()) {
            UUID doc=document(f,"EXPORT"),version=UUID.randomUUID();String token=f.login();var reader=reader(f);
            var policy=new DocumentAuthorizationPolicy();var target=new ExportTarget(doc,version,true,version);
            c.setAutoCommit(false);var first=reader.readCurrentExportAccess(c,token,doc);
            assertEquals(Set.of(Grant.EXPORT),first.grants());
            assertEquals(Decision.ALLOW,policy.authorizeExport(first,doc,version,target));c.commit();
            f.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE document_id='"+doc+"'");
            var second=reader.readCurrentExportAccess(c,token,doc);
            assertNotNull(second);assertTrue(second.grants().isEmpty());
            assertEquals(Decision.NOT_FOUND,policy.authorizeExport(second,doc,version,target));c.rollback();
        }
    }

    @Test void managementDoesNotImplyExportAndAnotherDocumentCannotBorrowTheGrant() throws Exception {
        try(var f=new SessionFixture();var c=f.open()) {
            UUID managed=document(f,"MANAGE_GRANTS"),exported=document(f,"EXPORT"),version=UUID.randomUUID();
            String token=f.login();var reader=reader(f);var policy=new DocumentAuthorizationPolicy();c.setAutoCommit(false);
            var management=reader.readCurrentExportAccess(c,token,managed);
            assertEquals(Set.of(Grant.MANAGE_GRANTS),management.grants());
            assertEquals(Decision.NOT_FOUND,policy.authorizeExport(management,managed,version,new ExportTarget(managed,version,true,version)));
            var other=reader.readCurrentExportAccess(c,token,exported);
            assertEquals(Decision.NOT_FOUND,policy.authorizeExport(other,managed,version,new ExportTarget(managed,version,true,version)));c.rollback();
        }
    }

    @Test void currentProjectionStillRequiresExactVersionApprovalAndRejectsDisabledAccount() throws Exception {
        try(var f=new SessionFixture();var c=f.open()) {
            UUID doc=document(f,"EXPORT"),version=UUID.randomUUID();String token=f.login();var reader=reader(f);
            var policy=new DocumentAuthorizationPolicy();c.setAutoCommit(false);var access=reader.readCurrentExportAccess(c,token,doc);
            assertEquals(Decision.NOT_FOUND,policy.authorizeExport(access,doc,version,new ExportTarget(doc,version,true,UUID.randomUUID())));c.commit();
            f.service.setAccountEnabled(f.user,false);assertNull(reader.readCurrentExportAccess(c,token,doc));c.rollback();
        }
    }

    @Test void databaseFailureIsNotDisguisedAsUnauthenticatedOrMissing() throws Exception {
        try(var f=new SessionFixture();var c=f.open()) {
            UUID doc=document(f,"EXPORT");String token=f.login();var reader=reader(f);
            assertThrows(IllegalStateException.class,()->reader.readCurrentExportAccess(c,token,doc));
            f.execute("DROP TABLE DOCUMENT_GRANT");c.setAutoCommit(false);
            assertThrows(SQLException.class,()->reader.readCurrentExportAccess(c,token,doc));c.rollback();
        }
    }
}

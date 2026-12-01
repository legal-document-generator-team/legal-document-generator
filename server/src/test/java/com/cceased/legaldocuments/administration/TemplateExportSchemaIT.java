package com.cceased.legaldocuments.administration;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Schema-pattern verification only, NOT a replacement for Lu's frozen Java interfaces.
 * Explicit Failsafe -Dit.test=TemplateExportSchemaIT. Requires separately approved V1--V4
 * in an empty isolated infra schema. No DDL/clean/provisioning; UUID synthetic rows only.
 * These tests do not claim HTTP, publication-service, recorder or version-adapter acceptance.
 */
class TemplateExportSchemaIT {
    private static final String URL="jdbc:mysql://127.0.0.1:13306/legal_infra_verify_20261201?sslMode=VERIFY_IDENTITY&serverTimezone=UTC";
    private static final Instant NOW=Instant.parse("2026-12-01T00:00:00.123456Z");
    private UUID actor,publication,document,version;
    private String template;

    private Connection open() throws SQLException {
        if(!URL.equals(System.getenv("LEGAL_MYSQL_TEST_URL"))
                || !"legal_infra_test".equals(System.getenv("LEGAL_MYSQL_TEST_USER"))
                || System.getenv("LEGAL_MYSQL_TEST_PASSWORD")==null)throw new IllegalStateException("Approved infra test environment required");
        return DriverManager.getConnection(URL,System.getenv("LEGAL_MYSQL_TEST_USER"),System.getenv("LEGAL_MYSQL_TEST_PASSWORD"));
    }

    @BeforeEach void syntheticRows() throws Exception {
        actor=UUID.randomUUID();publication=UUID.randomUUID();document=UUID.randomUUID();version=UUID.randomUUID();
        template="infra-fixture-"+UUID.randomUUID();
        try(Connection c=open()) {
            try(var s=c.createStatement();var r=s.executeQuery("SELECT @@port,@@require_secure_transport,@@datadir")){
                assertTrue(r.next());assertEquals(13306,r.getInt(1));assertTrue(r.getBoolean(2));
                assertEquals("G:/mysql/legal-document-8.4.13-data/",r.getString(3).replace('\\','/'));
            }
            execute(c,"INSERT INTO USER_ACCOUNT(id,login_name,password_hash,status) VALUES (?,?,?,'ENABLED')",actor,"schema-fixture-"+actor,"synthetic-not-a-login-hash");
            execute(c,"INSERT INTO TEMPLATE(id,document_type) VALUES (?,'D01')",template.getBytes(StandardCharsets.UTF_8));
            publish(c,publication,1);
            execute(c,"INSERT INTO DOCUMENT(id,created_by) VALUES (?,?)",document,actor);
            execute(c,"INSERT INTO DOCUMENT_VERSION(id,document_id,version_no,template_version_id,status,revision) VALUES (?,?,1,?,'DRAFT',0)",version,document,publication);
        }
    }

    @Test void uniqueUuidAndNaturalKeyAndFixedTemplateType() throws Exception {
        try(Connection c=open()){
            assertEquals("23000",assertThrows(SQLException.class,()->publish(c,publication,2)).getSQLState());
            assertEquals("23000",assertThrows(SQLException.class,()->publish(c,UUID.randomUUID(),1)).getSQLState());
            assertEquals("45000",assertThrows(SQLException.class,()->execute(c,"UPDATE TEMPLATE SET document_type='D02' WHERE id=?",template.getBytes(StandardCharsets.UTF_8))).getSQLState());
            assertEquals("45000",assertThrows(SQLException.class,()->execute(c,"UPDATE TEMPLATE_VERSION SET source='changed' WHERE id=?",publication)).getSQLState());
        }
    }

    @Test void publicationAuditFailureRollsBackNewPublication() throws Exception {
        UUID next=UUID.randomUUID();
        try(Connection c=open()){
            c.setAutoCommit(false);publish(c,next,2);
            assertThrows(SQLException.class,()->execute(c,"INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,result,request_id,occurred_at,template_version_id) VALUES (?,?,'TEMPLATE_PUBLISHED','TEMPLATE_VERSION',?,'INVALID',?,?,?)",UUID.randomUUID(),actor,next,UUID.randomUUID(),NOW,next));
            c.rollback();
        }
        try(Connection c=open()){assertEquals(0,count(c,"SELECT COUNT(*) FROM TEMPLATE_VERSION WHERE id=?",next));}
    }

    @Test void concurrentPublicationHasOneCommittedVersionAndAudit() throws Exception {
        try(var workers=Executors.newFixedThreadPool(2)){
            CountDownLatch start=new CountDownLatch(1);
            Callable<Boolean> work=()->{start.await();try(Connection c=open()){
                c.setAutoCommit(false);UUID id=UUID.randomUUID();try{publish(c,id,2);publicationAudit(c,id);c.commit();return true;}
                catch(SQLException e){c.rollback();if(e.getErrorCode()==1062)return false;throw e;}
            }};
            Future<Boolean> a=workers.submit(work),b=workers.submit(work);start.countDown();
            assertNotEquals(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));
        }
        try(Connection c=open()){
            assertEquals(1,count(c,"SELECT COUNT(*) FROM TEMPLATE_VERSION WHERE template_id=? AND version_no=2",template.getBytes(StandardCharsets.UTF_8)));
            assertEquals(1,count(c,"SELECT COUNT(*) FROM AUDIT_EVENT WHERE actor_id=? AND action='TEMPLATE_PUBLISHED'",actor));
        }
    }

    @Test void eventStagesRetainDigestAndRejectTerminalChangesAndDuplicateRequests() throws Exception {
        UUID id=UUID.randomUUID(),request=UUID.randomUUID();String digest="a".repeat(64);
        try(Connection c=open()){
            create(c,id,request);
            assertEquals(1062,assertThrows(SQLException.class,()->create(c,UUID.randomUUID(),request)).getErrorCode());
            execute(c,"UPDATE EXPORT_EVENT SET status='FILE_READY',docx_digest=? WHERE id=?",digest,id);
            execute(c,"UPDATE EXPORT_EVENT SET status='WRITE_COMPLETED',written_at=? WHERE id=?",NOW,id);
            assertEquals("45000",assertThrows(SQLException.class,()->execute(c,"UPDATE EXPORT_EVENT SET status='WRITE_FAILED',failure='OUTPUT_FAILED' WHERE id=?",id)).getSQLState());
            assertEquals("45000",assertThrows(SQLException.class,()->execute(c,"DELETE FROM EXPORT_EVENT WHERE id=?",id)).getSQLState());
        }
        // New connection demonstrates persisted history; it is not a MySQL-server restart test.
        try(Connection c=open();var s=c.prepareStatement("SELECT status,docx_digest,written_at FROM EXPORT_EVENT WHERE id=?")){
            s.setString(1,id.toString());try(var r=s.executeQuery()){assertTrue(r.next());assertEquals("WRITE_COMPLETED",r.getString(1));assertEquals(digest,r.getString(2));assertEquals(NOW,r.getTimestamp(3,utc()).toInstant());}
        }
    }

    @Test void expectedStateCasAllowsOneConcurrentAdvance() throws Exception {
        UUID id=UUID.randomUUID();try(Connection c=open()){create(c,id,UUID.randomUUID());}
        try(var workers=Executors.newFixedThreadPool(2)){
            CountDownLatch start=new CountDownLatch(1);
            Callable<Integer> work=()->{start.await();try(Connection c=open()){return execute(c,"UPDATE EXPORT_EVENT SET status='FILE_READY',docx_digest=? WHERE id=? AND status='REQUESTED' AND docx_digest IS NULL","b".repeat(64),id);}};
            var a=workers.submit(work);var b=workers.submit(work);start.countDown();
            assertEquals(1,a.get(15,TimeUnit.SECONDS)+b.get(15,TimeUnit.SECONDS));
        }
    }

    @Test void legacyGrantAuditRemainsValidAndAppendOnly() throws Exception {
        UUID id=UUID.randomUUID();try(Connection c=open()){
            execute(c,"INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,result,occurred_at,document_id,account_id,grant_action,previous_active,new_active) VALUES (?,?,'DOCUMENT_GRANT_CHANGED','DOCUMENT',?,'SUCCESS',?,?,?,'VIEW',TRUE,FALSE)",id,actor,document,NOW,document,actor);
            assertEquals(1,count(c,"SELECT COUNT(*) FROM AUDIT_EVENT WHERE id=?",id));
            assertEquals("45000",assertThrows(SQLException.class,()->execute(c,"DELETE FROM AUDIT_EVENT WHERE id=?",id)).getSQLState());
        }
    }

    private void publish(Connection c,UUID id,int number) throws SQLException {
        execute(c,"INSERT INTO TEMPLATE_VERSION(id,template_id,version_no,status,source,applicability,fields_json,sections_json,layout_json,published_by,published_at) VALUES (?,?,?,'PUBLISHED','synthetic','synthetic','[]','[\"facts\"]','{\"title\":\"Synthetic\",\"headings\":{\"facts\":\"Facts\"}}',?,?)",id,template.getBytes(StandardCharsets.UTF_8),number,actor,NOW);
    }
    private void publicationAudit(Connection c,UUID id) throws SQLException {
        execute(c,"INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,result,request_id,occurred_at,template_version_id,configuration_digest) VALUES (?,?,'TEMPLATE_PUBLISHED','TEMPLATE_VERSION',?,'SUCCESS',?,?,?,?)",UUID.randomUUID(),actor,id,UUID.randomUUID(),NOW,id,"c".repeat(64));
    }
    private void create(Connection c,UUID id,UUID request) throws SQLException {
        execute(c,"INSERT INTO EXPORT_EVENT(id,version_id,actor_id,request_id,status,requested_at) VALUES (?,?,?,?,'REQUESTED',?)",id,version,actor,request,NOW);
    }
    private int execute(Connection c,String sql,Object... values) throws SQLException {
        try(var s=c.prepareStatement(sql)){bind(s,values);return s.executeUpdate();}
    }
    private int count(Connection c,String sql,Object... values) throws SQLException {
        try(var s=c.prepareStatement(sql)){bind(s,values);try(var r=s.executeQuery()){r.next();return r.getInt(1);}}
    }
    private void bind(PreparedStatement s,Object[] values) throws SQLException {
        for(int i=0;i<values.length;i++){
            Object v=values[i];if(v instanceof UUID id)s.setString(i+1,id.toString());
            else if(v instanceof Instant instant)s.setTimestamp(i+1,Timestamp.from(instant),utc());
            else s.setObject(i+1,v);
        }
    }
    private static Calendar utc(){return Calendar.getInstance(TimeZone.getTimeZone("UTC"));}
}

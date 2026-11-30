package com.cceased.legaldocuments.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.cceased.legaldocuments.LegalDocumentApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.KeyStore;
import javax.net.ssl.*;
import java.sql.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.*;

/** Explicit execution only: -Dtest=*Test,RealMySqlSessionIT. Never provisions or cleans a schema.
 * Requires approved test account, exact local verification schema, migrated auth tables and
 * separately installed document fixture. Creates only synthetic rows with random UUIDs.
 * Ordinary Surefire discovery excludes *IT; absence of a real run is not a passing DB check.
 */
class RealMySqlSessionIT {
    private static final String SCHEMA = "legal_auth_verify_20261130";
    private static final String SYNTHETIC_PASSWORD = "synthetic-real-mysql-fixture";
    private static final String HASH = PasswordHash.create(SYNTHETIC_PASSWORD.toCharArray());
    private UUID user;
    private String loginName;
    private JdbcSessionService sessions;

    private Connection open() throws SQLException {
        String url = System.getenv("LEGAL_MYSQL_TEST_URL");
        String account = System.getenv("LEGAL_MYSQL_TEST_USER");
        String password = System.getenv("LEGAL_MYSQL_TEST_PASSWORD");
        if (url == null || !url.startsWith("jdbc:mysql://127.0.0.1:13306/" + SCHEMA + "?")
                || !SessionConfiguration.verifiedTlsUrl(url) || !"legal_auth_test".equals(account)
                || password == null) throw new IllegalStateException("Approved local MySQL test configuration required");
        Connection c = DriverManager.getConnection(url, account, password);
        if (!SCHEMA.equals(c.getCatalog())) {c.close(); throw new IllegalStateException("Unexpected schema");}
        return c;
    }

    @BeforeEach void syntheticAccount() throws Exception {
        user = UUID.randomUUID(); loginName = "fixture-" + user;
        try (Connection c = open(); PreparedStatement s = c.prepareStatement(
                "INSERT INTO USER_ACCOUNT(id,login_name,password_hash,status) VALUES (?,?,?,'ENABLED')")) {
            s.setString(1,user.toString());s.setString(2,loginName);s.setString(3,HASH);s.executeUpdate();
        }
        sessions = new JdbcSessionService(this::open, Clock.systemUTC());
    }

    private String login() {return sessions.login(loginName,SYNTHETIC_PASSWORD.toCharArray()).accessToken();}

    private JdbcDocumentAuthorization exportReader() {
        return new JdbcDocumentAuthorization(sessions,
                new JdbcDocumentAuthorization.RoleMapping(Set.of(),Set.of()));
    }

    private UUID exportDocument(String action) throws SQLException {
        UUID document=UUID.randomUUID();
        try(Connection c=open();var d=c.prepareStatement("INSERT INTO DOCUMENT VALUES (?,?)");
                var g=c.prepareStatement("INSERT INTO DOCUMENT_GRANT VALUES (?,?,?,TRUE,?)")) {
            d.setString(1,document.toString());d.setString(2,user.toString());d.executeUpdate();
            g.setString(1,document.toString());g.setString(2,user.toString());
            g.setString(3,action);g.setString(4,user.toString());g.executeUpdate();
        }
        return document;
    }

    private int activeExports(Connection c,UUID document) throws SQLException {
        try(var s=c.prepareStatement("SELECT COUNT(*) FROM DOCUMENT_GRANT WHERE document_id=? AND user_id=? AND action='EXPORT' AND active=TRUE")) {
            s.setString(1,document.toString());s.setString(2,user.toString());
            try(var r=s.executeQuery()){assertTrue(r.next());return r.getInt(1);}
        }
    }

    // Grant writers coordinate through DOCUMENT, following the approved lock order.
    private void revokeExport(Connection c,UUID document) throws SQLException {
        try(var s=c.prepareStatement("SELECT id FROM DOCUMENT WHERE id=? FOR UPDATE")) {
            s.setString(1,document.toString());try(var r=s.executeQuery()){assertTrue(r.next());}
        }
        try(var s=c.prepareStatement("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE document_id=? AND user_id=? AND action='EXPORT'")) {
            s.setString(1,document.toString());s.setString(2,user.toString());assertEquals(1,s.executeUpdate());
        }
    }

    @Test void exportProjectionSeparatesIdentityResourceAndExactVersionOnRealMySql() throws Exception {
        String token=login();UUID document=exportDocument("EXPORT"),managed=exportDocument("MANAGE_GRANTS");
        UUID version=UUID.randomUUID();var reader=exportReader();var policy=new DocumentAuthorizationPolicy();
        var approved=new ExportTarget(document,version,true,version);
        try(Connection c=open()) {
            c.setAutoCommit(false);
            assertNull(reader.readCurrentExportAccess(c,"invalid",document));c.rollback();
            var missing=reader.readCurrentExportAccess(c,token,UUID.randomUUID());
            assertNotNull(missing);assertEquals(user,missing.userId());assertTrue(missing.grants().isEmpty());c.commit();
            var access=reader.readCurrentExportAccess(c,token,document);
            assertEquals(Set.of(Grant.EXPORT),access.grants());
            assertEquals(Decision.ALLOW,policy.authorizeExport(access,document,version,approved));
            assertEquals(Decision.NOT_FOUND,policy.authorizeExport(access,document,version,
                    new ExportTarget(document,version,true,UUID.randomUUID())));c.commit();
            var management=reader.readCurrentExportAccess(c,token,managed);
            assertEquals(Set.of(Grant.MANAGE_GRANTS),management.grants());
            assertEquals(Decision.NOT_FOUND,policy.authorizeExport(management,managed,version,
                    new ExportTarget(managed,version,true,version)));
            assertEquals(Decision.NOT_FOUND,policy.authorizeExport(access,managed,version,
                    new ExportTarget(managed,version,true,version)));c.commit();
            sessions.logout(token);
            assertNull(reader.readCurrentExportAccess(c,token,document));c.rollback();
        }
    }

    @Test void exportLockingReadSeesCommittedRevocationDespiteOlderRepeatableReadSnapshot() throws Exception {
        String token=login();UUID document=exportDocument("EXPORT");var reader=exportReader();
        try(Connection oldSnapshot=open();Connection writer=open()) {
            oldSnapshot.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            oldSnapshot.setAutoCommit(false);writer.setAutoCommit(false);
            assertEquals(1,activeExports(oldSnapshot,document)); // Establish the InnoDB consistent-read snapshot.
            revokeExport(writer,document);writer.commit();
            assertEquals(1,activeExports(oldSnapshot,document)); // Prove this ordinary read is still stale.
            var current=reader.readCurrentExportAccess(oldSnapshot,token,document);
            assertNotNull(current);assertTrue(current.grants().isEmpty());
            UUID version=UUID.randomUUID();
            assertEquals(Decision.NOT_FOUND,new DocumentAuthorizationPolicy().authorizeExport(current,
                    document,version,new ExportTarget(document,version,true,version)));
            assertFalse(oldSnapshot.getAutoCommit());oldSnapshot.rollback();
        }
    }

    @Test void exportReaderRetainsLocksUntilCallerEndsTransactionThenAllowsRevocation() throws Exception {
        String token=login();UUID document=exportDocument("EXPORT");var reader=exportReader();
        try(Connection owner=open();Connection writer=open()) {
            owner.setAutoCommit(false);writer.setAutoCommit(false);
            try(var s=writer.createStatement()){s.execute("SET SESSION innodb_lock_wait_timeout=1");}
            assertEquals(Set.of(Grant.EXPORT),reader.readCurrentExportAccess(owner,token,document).grants());
            try {
                SQLException blocked=assertThrows(SQLException.class,()->revokeExport(writer,document));
                assertEquals(1205,blocked.getErrorCode(),"Expected a real InnoDB lock wait timeout");
                writer.rollback();assertFalse(owner.getAutoCommit());
            } finally {owner.rollback();}
            revokeExport(writer,document);writer.commit();
            assertTrue(reader.readCurrentExportAccess(owner,token,document).grants().isEmpty());owner.commit();
        }
    }

    private int count(String table, String column, UUID id) throws SQLException {
        try(Connection c=open();var s=c.prepareStatement("SELECT COUNT(*) FROM "+table+" WHERE "+column+"=?")) {
            s.setString(1,id.toString());try(var r=s.executeQuery()){r.next();return r.getInt(1);}
        }
    }

    @Test void verifiesRealServerTlsMigrationAndConstrainedAccount() throws Exception {
        try(Connection c=open();var s=c.createStatement()) {
            try(var r=s.executeQuery("SELECT VERSION(),@@port,@@require_secure_transport,@@datadir")) {
                assertTrue(r.next());assertTrue(r.getString(1).startsWith("8.4.13"));assertEquals(13306,r.getInt(2));
                assertTrue(r.getBoolean(3));
                String expected = System.getenv("LEGAL_MYSQL_TEST_DATADIR");
                assertNotNull(expected,"Approved data directory must be specified explicitly");
                assertEquals(expected.replace('\\','/').replaceAll("/+$", ""),r.getString(4).replace('\\','/').replaceAll("/+$", ""));
            }
            try(var r=s.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_cipher'")) {assertTrue(r.next());assertFalse(r.getString(2).isBlank());}
            try(var r=s.executeQuery("SELECT COUNT(*) FROM flyway_schema_history WHERE version='1' AND success=1")) {
                assertTrue(r.next());assertEquals(1,r.getInt(1));
            }
            try(var r=s.executeQuery("SHOW GRANTS")) {
                while(r.next()) {String grants=r.getString(1).toUpperCase(Locale.ROOT);
                    assertFalse(grants.contains("ALL PRIVILEGES"));assertFalse(grants.contains("GRANT OPTION"));assertFalse(grants.contains("CREATE "));
                }
            }
        }
    }

    @Test void storesOnlyDigestAndIndependentSessionsSurviveServiceRecreation() throws Exception {
        String a=login(),b=login();assertFalse(a.equals(b));
        var restored=new JdbcSessionService(this::open,Clock.systemUTC());assertEquals(user,restored.authenticate(a).userId());
        try(Connection c=open();var s=c.prepareStatement("SELECT token_hash,expires_at FROM LOGIN_SESSION WHERE user_id=?")) {
            s.setString(1,user.toString());try(var r=s.executeQuery()) {
                int rows=0;while(r.next()){rows++;assertEquals(64,r.getString(1).length());assertFalse(a.equals(r.getString(1)));assertNull(r.getTimestamp(2));}assertEquals(2,rows);
            }
        }
    }

    @Test void logoutRevokesOnlyCurrentSession() {
        String a=login(),b=login();sessions.logout(a);
        assertThrows(JdbcSessionService.Rejected.class,()->sessions.authenticate(a));
        assertEquals(user,sessions.authenticate(b).userId());
    }

    @Test void disableAndReenableNeverRestoreOldSessions() {
        String a=login(),b=login();sessions.setAccountEnabled(user,false);
        assertThrows(JdbcSessionService.Rejected.class,this::login);
        sessions.setAccountEnabled(user,true);
        assertThrows(JdbcSessionService.Rejected.class,()->sessions.authenticate(a));
        assertThrows(JdbcSessionService.Rejected.class,()->sessions.authenticate(b));
        assertEquals(user,sessions.authenticate(login()).userId());
    }

    @Test void currentRolesAreReadFromRealStorage() throws Exception {
        UUID role=UUID.randomUUID();String token=login();assertEquals(Set.of(),sessions.authenticate(token).roles());
        try(Connection c=open();var a=c.prepareStatement("INSERT INTO ROLE(id,code) VALUES (?,?)");var b=c.prepareStatement("INSERT INTO USER_ROLE(user_id,role_id) VALUES (?,?)")) {
            a.setString(1,role.toString());a.setString(2,"FIXTURE_"+role);a.executeUpdate();
            b.setString(1,user.toString());b.setString(2,role.toString());b.executeUpdate();
        }
        assertEquals(Set.of("FIXTURE_"+role),sessions.authenticate(token).roles());
        try(Connection c=open();var s=c.prepareStatement("DELETE FROM USER_ROLE WHERE user_id=? AND role_id=?")) {
            s.setString(1,user.toString());s.setString(2,role.toString());s.executeUpdate();
        }
        assertEquals(Set.of(),sessions.authenticate(token).roles());
    }

    @Test void creatorGrantsCommitAndRollbackWithTheirDocument() throws Exception {
        String token=login();UUID document=UUID.randomUUID();
        try(Connection c=open()) {
            c.setAutoCommit(false);sessions.authenticate(c,token);
            try(var s=c.prepareStatement("INSERT INTO DOCUMENT(id,created_by) VALUES (?,?)")) {
                s.setString(1,document.toString());s.setString(2,user.toString());s.executeUpdate();
            }
            sessions.insertInitialCreatorGrants(c,document,token);c.rollback();
            assertEquals(0,count("DOCUMENT","id",document));assertEquals(0,count("DOCUMENT_GRANT","document_id",document));
            sessions.authenticate(c,token);
            try(var s=c.prepareStatement("INSERT INTO DOCUMENT(id,created_by) VALUES (?,?)")) {
                s.setString(1,document.toString());s.setString(2,user.toString());s.executeUpdate();
            }
            sessions.insertInitialCreatorGrants(c,document,token);c.commit();
            assertEquals(4,count("DOCUMENT_GRANT","document_id",document));
            assertEquals(Decision.ACTION_FORBIDDEN,exportReader().authorize(c,token,document,
                    Operation.MANAGE_GRANTS,null));c.commit();
            try(var s=c.prepareStatement("SELECT action FROM DOCUMENT_GRANT WHERE document_id=?")) {
                s.setString(1,document.toString());try(var r=s.executeQuery()) {
                    Set<String> rights=new HashSet<>();while(r.next())rights.add(r.getString(1));
                    assertEquals(Set.of("VIEW","EDIT","GENERATE","EXPORT"),rights);
                }
            }
        }
    }

    @Test void currentManagementGrantIsDocumentScopedAndRevocationPreservesHistoryOnRealMySql() throws Exception {
        String token=login();UUID managed=exportDocument("MANAGE_GRANTS"),other=exportDocument("EXPORT");
        UUID version=UUID.randomUUID();var auth=exportReader();
        try(Connection c=open();Connection writer=open()) {
            c.setAutoCommit(false);writer.setAutoCommit(false);
            assertEquals(Decision.ALLOW,auth.authorize(c,token,managed,Operation.MANAGE_GRANTS,null));
            assertEquals(Decision.ALLOW,auth.authorize(c,token,managed,Operation.QUERY_REVIEWERS,null));
            assertEquals(Decision.NOT_FOUND,auth.authorize(c,token,managed,Operation.VIEW,null));
            assertEquals(Decision.NOT_FOUND,auth.authorizeExport(c,token,managed,version,
                    new ExportTarget(managed,version,true,version)));
            assertEquals(Decision.NOT_FOUND,auth.authorize(c,token,other,Operation.MANAGE_GRANTS,null));
            assertEquals(Decision.NOT_FOUND,auth.authorize(c,token,other,Operation.QUERY_REVIEWERS,null));c.commit();
            try(var lock=writer.prepareStatement("SELECT id FROM DOCUMENT WHERE id=? FOR UPDATE")) {
                lock.setString(1,managed.toString());try(var rows=lock.executeQuery()){assertTrue(rows.next());}
            }
            try(var revoke=writer.prepareStatement("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE document_id=? AND user_id=? AND action='MANAGE_GRANTS'")) {
                revoke.setString(1,managed.toString());revoke.setString(2,user.toString());assertEquals(1,revoke.executeUpdate());
            }
            writer.commit();
            assertEquals(Decision.NOT_FOUND,auth.authorize(c,token,managed,Operation.MANAGE_GRANTS,null));
            assertEquals(Decision.NOT_FOUND,auth.authorize(c,token,managed,Operation.QUERY_REVIEWERS,null));c.commit();
            // Revocation denies subsequent queries without deleting the original grant/document.
            assertEquals(1,count("DOCUMENT","id",managed));
            assertEquals(1,count("DOCUMENT_GRANT","document_id",managed));
            try(var history=c.prepareStatement("SELECT active,granted_by FROM DOCUMENT_GRANT WHERE document_id=? AND user_id=?")) {
                history.setString(1,managed.toString());history.setString(2,user.toString());
                try(var rows=history.executeQuery()){assertTrue(rows.next());assertFalse(rows.getBoolean(1));
                    assertEquals(user.toString(),rows.getString(2));assertFalse(rows.next());}
            }
            c.rollback();
        }
    }

    @Test void duplicateGrantFailureCanRollbackWholeCreation() throws Exception {
        String token=login();UUID document=UUID.randomUUID();
        try(Connection c=open()) {
            c.setAutoCommit(false);sessions.authenticate(c,token);
            try(var s=c.prepareStatement("INSERT INTO DOCUMENT(id,created_by) VALUES (?,?)")) {
                s.setString(1,document.toString());s.setString(2,user.toString());s.executeUpdate();
            }
            try(var s=c.prepareStatement("INSERT INTO DOCUMENT_GRANT VALUES (?,?,'VIEW',TRUE,?)")) {
                s.setString(1,document.toString());s.setString(2,user.toString());s.setString(3,user.toString());s.executeUpdate();
            }
            assertThrows(SQLException.class,()->sessions.insertInitialCreatorGrants(c,document,token));c.rollback();
            assertEquals(0,count("DOCUMENT","id",document));assertEquals(0,count("DOCUMENT_GRANT","document_id",document));
        }
    }

    @Test void loginAndDisableRaceCannotLeaveUsableOldToken() throws Exception {
        try(var workers=Executors.newFixedThreadPool(2)) {
            CountDownLatch start=new CountDownLatch(1);
            Future<String> login=workers.submit(()->{start.await();try{return login();}catch(JdbcSessionService.Rejected ex){return null;}});
            Future<?> disable=workers.submit(()->{start.await();sessions.setAccountEnabled(user,false);return null;});
            start.countDown();String token=login.get(20,TimeUnit.SECONDS);disable.get(20,TimeUnit.SECONDS);
            sessions.setAccountEnabled(user,true);
            if(token!=null)assertThrows(JdbcSessionService.Rejected.class,()->sessions.authenticate(token));
            assertEquals(user,sessions.authenticate(login()).userId());
        }
    }

    @Test void unknownWrongAndCaseChangedLoginNeverCreateSessions() throws Exception {
        assertThrows(JdbcSessionService.Rejected.class,()->sessions.login(loginName,"wrong".toCharArray()));
        assertThrows(JdbcSessionService.Rejected.class,()->sessions.login("absent-"+UUID.randomUUID(),SYNTHETIC_PASSWORD.toCharArray()));
        assertThrows(JdbcSessionService.Rejected.class,()->sessions.login(loginName.toUpperCase(Locale.ROOT),SYNTHETIC_PASSWORD.toCharArray()));
        assertEquals(0,count("LOGIN_SESSION","user_id",user));
    }

    @Test void restControllerLoginMeAndLogoutUseActualHttpsAndRealMySql(@TempDir Path temporary) throws Exception {
        // The real configuration bean must use the same approved test destination and account.
        // Never include either credential value in assertion output if configuration differs.
        for(String setting:List.of("URL","USER","PASSWORD")) {
            if(!Objects.equals(System.getenv("LEGAL_MYSQL_TEST_"+setting),System.getenv("LEGAL_DB_"+setting))) {
                throw new IllegalStateException("Runtime session configuration must match approved test settings");
            }
        }
        Path keys=temporary.resolve("synthetic-session-https.p12");
        String keyPassword=UUID.randomUUID().toString();
        Path keytool=Path.of(System.getProperty("java.home"),"bin","keytool");
        if(!Files.exists(keytool))keytool=keytool.resolveSibling("keytool.exe");
        Process generator=new ProcessBuilder(keytool.toString(),"-genkeypair","-noprompt","-alias","synthetic",
                "-keyalg","RSA","-keysize","2048","-validity","2","-dname","CN=localhost",
                "-ext","SAN=dns:localhost,ip:127.0.0.1","-storetype","PKCS12","-keystore",keys.toString(),
                "-storepass",keyPassword).redirectErrorStream(true).start();
        generator.getInputStream().readAllBytes();assertEquals(0,generator.waitFor());
        KeyStore trust=KeyStore.getInstance("PKCS12");
        try(var input=Files.newInputStream(keys)){trust.load(input,keyPassword.toCharArray());}
        TrustManagerFactory managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);SSLContext tls=SSLContext.getInstance("TLS");
        tls.init(null,managers.getTrustManagers(),null);
        HttpClient client=HttpClient.newBuilder().sslContext(tls).build();
        var json=JsonMapper.builder().build();
        try(var app=new SpringApplicationBuilder(LegalDocumentApplication.class)
                .properties("server.port=0","server.address=127.0.0.1","spring.main.banner-mode=off")
                .run("--legal.auth.enabled=true","--server.ssl.enabled=true","--server.ssl.key-store="+keys.toUri(),
                        "--server.ssl.key-store-type=PKCS12","--server.ssl.key-store-password="+keyPassword)) {
            // Spring properties can override environment variables; check the effective values
            // before the lazy JDBC connection is opened by the first session request.
            for(String setting:List.of("URL","USER","PASSWORD")) {
                if(!Objects.equals(System.getenv("LEGAL_MYSQL_TEST_"+setting),
                        app.getEnvironment().getProperty("LEGAL_DB_"+setting))) {
                    throw new IllegalStateException("Effective session configuration must match approved test settings");
                }
            }
            // Exercise production configuration, rather than registering a replacement service.
            assertNotSame(sessions,app.getBean(JdbcSessionService.class));
            String base="https://localhost:"+app.getEnvironment().getProperty("local.server.port");
            var multipart=client.send(HttpRequest.newBuilder(URI.create(base+"/api/v1/sessions"))
                    .header("Content-Type","multipart/form-data")
                    .POST(HttpRequest.BodyPublishers.ofString("invalid multipart")).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(400,multipart.statusCode());
            assertEquals("INVALID_REQUEST",json.readTree(multipart.body()).path("error").path("code").asString());
            assertNotNull(UUID.fromString(json.readTree(multipart.body()).path("requestId").asString()));
            assertEquals(0,count("LOGIN_SESSION","user_id",user));
            var request=HttpRequest.newBuilder(URI.create(base+"/api/v1/sessions"))
                    .header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                            Map.of("loginName",loginName,"password",SYNTHETIC_PASSWORD)))).build();
            var response=client.send(request,HttpResponse.BodyHandlers.ofString());
            assertEquals(200,response.statusCode());
            assertEquals("no-store",response.headers().firstValue("Cache-Control").orElseThrow());
            var data=json.readTree(response.body()).path("data");
            assertEquals("Bearer",data.path("tokenType").asString());
            assertTrue(data.has("expiresAt"));assertTrue(data.path("expiresAt").isNull());
            assertFalse(response.body().contains(SYNTHETIC_PASSWORD));
            String token=data.path("accessToken").asString();
            assertEquals(user,sessions.authenticate(token).userId());assertEquals(1,count("LOGIN_SESSION","user_id",user));
            var meRequest=HttpRequest.newBuilder(URI.create(base+"/api/v1/me"))
                    .header("Authorization","Bearer "+token).GET().build();
            var me=client.send(meRequest,HttpResponse.BodyHandlers.ofString());
            assertEquals(200,me.statusCode());
            assertEquals(user.toString(),json.readTree(me.body()).path("data").path("userId").asString());
            assertTrue(json.readTree(me.body()).path("data").path("roles").isArray());
            assertFalse(me.body().contains(token));assertFalse(me.body().contains("password_hash"));
            // Bodyless endpoints must not let MVC parse even malformed multipart before authentication.
            var multipartMe=client.send(HttpRequest.newBuilder(URI.create(base+"/api/v1/me"))
                    .header("Authorization","Bearer "+token).header("Content-Type","multipart/form-data")
                    .GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,multipartMe.statusCode());
            assertEquals(user.toString(),json.readTree(multipartMe.body()).path("data").path("userId").asString());
            var multipartUnauthenticated=client.send(HttpRequest.newBuilder(URI.create(base+"/api/v1/me"))
                    .header("Content-Type","multipart/form-data").GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(401,multipartUnauthenticated.statusCode());
            assertEquals("UNAUTHENTICATED",json.readTree(multipartUnauthenticated.body()).path("error").path("code").asString());
            String other=login();
            var logout=client.send(HttpRequest.newBuilder(URI.create(base+"/api/v1/sessions/current"))
                    .header("Authorization","Bearer "+token).header("Content-Type","multipart/form-data")
                    .DELETE().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(204,logout.statusCode());assertEquals("",logout.body());
            assertEquals("no-store",logout.headers().firstValue("Cache-Control").orElseThrow());
            var rejected=client.send(meRequest,HttpResponse.BodyHandlers.ofString());
            assertEquals(401,rejected.statusCode());
            assertEquals("Bearer",rejected.headers().firstValue("WWW-Authenticate").orElseThrow());
            assertEquals(user,sessions.authenticate(other).userId());
            var business=client.send(HttpRequest.newBuilder(URI.create(base+"/api/v1/documents"))
                    .header("Authorization","Bearer "+other).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(401,business.statusCode());
        }
    }

    @Test void realCurrentGrantsReviewAssignmentAndRevocationUseMergedAdapter() throws Exception {
        String token=login();UUID document=UUID.randomUUID(),role=UUID.randomUUID(),version=UUID.randomUUID();
        String roleCode="FIXTURE_"+role;
        var auth=new JdbcDocumentAuthorization(sessions,
                new JdbcDocumentAuthorization.RoleMapping(Set.of(roleCode),Set.of(roleCode)));
        try(Connection c=open()) {
            c.setAutoCommit(false);sessions.authenticate(c,token);
            try(var s=c.prepareStatement("INSERT INTO ROLE(id,code) VALUES (?,?)")) {
                s.setString(1,role.toString());s.setString(2,roleCode);s.executeUpdate();
            }
            try(var s=c.prepareStatement("INSERT INTO USER_ROLE(user_id,role_id) VALUES (?,?)")) {
                s.setString(1,user.toString());s.setString(2,role.toString());s.executeUpdate();
            }
            try(var s=c.prepareStatement("INSERT INTO DOCUMENT VALUES (?,?)")) {
                s.setString(1,document.toString());s.setString(2,user.toString());s.executeUpdate();
            }
            auth.insertInitialCreatorGrants(c,token,document);
            assertEquals(DocumentAuthorizationPolicy.Decision.ALLOW,auth.authorize(c,token,document,DocumentAuthorizationPolicy.Operation.VIEW,null));
            assertEquals(DocumentAuthorizationPolicy.Decision.ACTION_FORBIDDEN,auth.authorize(c,token,document,DocumentAuthorizationPolicy.Operation.REVIEW,user));
            try(var s=c.prepareStatement("INSERT INTO DOCUMENT_GRANT VALUES (?,?,'REVIEW',TRUE,?)")) {
                s.setString(1,document.toString());s.setString(2,user.toString());s.setString(3,user.toString());s.executeUpdate();
            }
            assertEquals(DocumentAuthorizationPolicy.Decision.ALLOW,auth.authorize(c,token,document,DocumentAuthorizationPolicy.Operation.REVIEW,user));
            assertEquals(DocumentAuthorizationPolicy.Decision.ACTION_FORBIDDEN,auth.authorize(c,token,document,DocumentAuthorizationPolicy.Operation.REVIEW,UUID.randomUUID()));c.commit();
            try(var s=c.prepareStatement("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE document_id=? AND user_id=? AND action='VIEW'")) {
                s.setString(1,document.toString());s.setString(2,user.toString());s.executeUpdate();c.commit();
            }
            assertEquals(DocumentAuthorizationPolicy.Decision.NOT_FOUND,auth.authorize(c,token,document,DocumentAuthorizationPolicy.Operation.GENERATE,null));
            assertEquals(DocumentAuthorizationPolicy.Decision.ALLOW,auth.authorizeExport(c,token,document,version,
                    new DocumentAuthorizationPolicy.ExportTarget(document,version,true,version)));c.commit();
            sessions.logout(token);
            assertEquals(DocumentAuthorizationPolicy.Decision.UNAUTHENTICATED,auth.authorize(c,token,document,DocumentAuthorizationPolicy.Operation.VIEW,null));c.rollback();
        }
    }
}

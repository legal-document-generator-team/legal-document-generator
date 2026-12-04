package com.cceased.legaldocuments.auth;

import com.cceased.legaldocuments.LegalDocumentApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Real HTTPS requests with a trusted temporary test certificate; no TLS bypass. */
class SessionHttpsTest {
    @TempDir Path temporary;
    private final JsonMapper json = JsonMapper.builder().build();

    private ConfigurableApplicationContext start(JdbcSessionService service, String... extra) {
        return new SpringApplicationBuilder(LegalDocumentApplication.class)
                .initializers(context -> context.getBeanFactory().registerSingleton("testSessionService", service))
                .properties("server.port=0", "server.address=127.0.0.1", "spring.main.banner-mode=off")
                .run(extra);
    }

    private HttpResponse<String> call(HttpClient client, String base, String method, String path,
                                      String token, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
        if (token != null) request.header("Authorization", "Bearer " + token);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void loginMeLogoutAndFailuresUseActualHttpsAndPersistentSessions() throws Exception {
        Path keys = temporary.resolve("synthetic-https.p12");
        String keyPassword = UUID.randomUUID().toString();
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        if (!Files.exists(keytool)) keytool = keytool.resolveSibling("keytool.exe");
        Process generator = new ProcessBuilder(keytool.toString(), "-genkeypair", "-noprompt", "-alias", "synthetic",
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=localhost",
                "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-storetype", "PKCS12", "-keystore", keys.toString(),
                "-storepass", keyPassword).redirectErrorStream(true).start();
        generator.getInputStream().readAllBytes();
        assertEquals(0, generator.waitFor());
        KeyStore trust = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keys)) { trust.load(input, keyPassword.toCharArray()); }
        TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trust);
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, trustManagers.getTrustManagers(), null);
        HttpClient client = HttpClient.newBuilder().sslContext(tls).build();
        try (var fixture = new SessionFixture(); var app = start(fixture.service,
                "--server.ssl.enabled=true", "--server.ssl.key-store=" + keys.toUri(),
                "--server.ssl.key-store-type=PKCS12", "--server.ssl.key-store-password=" + keyPassword)) {
            String base = "https://localhost:" + app.getEnvironment().getProperty("local.server.port");
            String credentials = "{\"loginName\":\"synthetic-user\",\"password\":\"" + SessionFixture.PASSWORD + "\"}";
            String newAccount = "{\"loginName\":\"pending-user\",\"password\":\"synthetic-secret-21\"}";
            var registration = call(client, base, "POST", "/api/v1/accounts", null, newAccount);
            assertEquals(202, registration.statusCode());
            assertEquals("PENDING_ACTIVATION", json.readTree(registration.body()).path("data").path("status").asString());
            assertFalse(registration.body().contains("accessToken"));
            assertEquals(202, call(client, base, "POST", "/api/v1/accounts", null, newAccount).statusCode());
            assertEquals(401, call(client, base, "POST", "/api/v1/sessions", null, newAccount).statusCode());
            assertEquals(202, call(client, base, "POST", "/api/v1/accounts", null, credentials).statusCode());
            assertEquals(400, call(client, base, "POST", "/api/v1/accounts", null,
                    newAccount.replace("synthetic-secret-21", "short")).statusCode());
            var first = call(client, base, "POST", "/api/v1/sessions", null, credentials);
            assertEquals(200, first.statusCode());
            assertEquals("no-store", first.headers().firstValue("Cache-Control").orElseThrow());
            var login = json.readTree(first.body());
            assertTrue(login.path("data").has("expiresAt")); assertTrue(login.path("data").path("expiresAt").isNull());
            assertEquals("Bearer", login.path("data").path("tokenType").asString());
            assertNotNull(UUID.fromString(login.path("requestId").asString()));
            assertFalse(first.body().contains(SessionFixture.PASSWORD));
            String a = login.path("data").path("accessToken").asString();
            String b = json.readTree(call(client, base, "POST", "/api/v1/sessions", null, credentials).body())
                    .path("data").path("accessToken").asString();
            assertNotEquals(a,b);
            var me = call(client, base, "GET", "/api/v1/me", a, null);
            assertEquals(200, me.statusCode());
            assertEquals(fixture.user.toString(),json.readTree(me.body()).path("data").path("userId").asString());
            assertFalse(me.body().contains(a));assertFalse(me.body().contains("password_hash"));
            assertEquals(401,call(client,base,"GET","/api/v1/documents",a,null).statusCode());
            assertEquals(401,call(client,base,"POST","/api/v1/documents/"+UUID.randomUUID()+"/versions/"
                    +UUID.randomUUID()+"/exports",a,null).statusCode());
            assertEquals(401,call(client,base,"POST","/api/v1/me",a,null).statusCode());
            var logout=call(client,base,"DELETE","/api/v1/sessions/current",a,null);
            assertEquals(204,logout.statusCode());assertEquals("",logout.body());
            assertEquals("no-store",logout.headers().firstValue("Cache-Control").orElseThrow());
            assertEquals(401,call(client,base,"GET","/api/v1/me",a,null).statusCode());
            assertEquals(200,call(client,base,"GET","/api/v1/me",b,null).statusCode());
            var missing=call(client,base,"GET","/api/v1/me",null,null);
            assertEquals(401,missing.statusCode());
            assertEquals("Bearer",missing.headers().firstValue("WWW-Authenticate").orElseThrow());
            var duplicate=HttpRequest.newBuilder(URI.create(base+"/api/v1/me"))
                    .header("Authorization","Bearer "+b).header("Authorization","Bearer "+b).GET().build();
            assertEquals(401,client.send(duplicate,HttpResponse.BodyHandlers.ofString()).statusCode());
            var basic=HttpRequest.newBuilder(URI.create(base+"/api/v1/me"))
                    .header("Authorization","Basic synthetic").GET().build();
            assertEquals(401,client.send(basic,HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(400,call(client,base,"POST","/api/v1/sessions",null,"{bad").statusCode());
            assertEquals(400,call(client,base,"POST","/api/v1/sessions",null,"{}").statusCode());
            assertEquals(400,call(client,base,"POST","/api/v1/sessions",null,"x".repeat(16385)).statusCode());
            var wrong=call(client,base,"POST","/api/v1/sessions",null,"{\"loginName\":\"synthetic-user\",\"password\":\"wrong\"}");
            var absent=call(client,base,"POST","/api/v1/sessions",null,"{\"loginName\":\"absent\",\"password\":\"wrong\"}");
            assertEquals(401,wrong.statusCode());assertEquals(401,absent.statusCode());
            assertEquals(json.readTree(wrong.body()).path("error"),json.readTree(absent.body()).path("error"));
            fixture.service.setAccountEnabled(fixture.user,false);
            fixture.service.setAccountEnabled(fixture.user,true);
            assertEquals(401,call(client,base,"GET","/api/v1/me",b,null).statusCode());
            assertEquals(401,call(client,base,"GET","/api/v1/me?access_token="+b,null,null).statusCode());
            fixture.execute("DROP TABLE LOGIN_SESSION");
            var outage=call(client,base,"POST","/api/v1/sessions",null,credentials);
            assertEquals(503,outage.statusCode());
            assertEquals("SERVICE_UNAVAILABLE",json.readTree(outage.body()).path("error").path("code").asString());
            assertFalse(outage.body().contains("LOGIN_SESSION")); assertFalse(outage.body().contains(SessionFixture.PASSWORD));
        }
    }

    @Test void plaintextRequestsAndForwardedHeadersCannotOpenAuthentication() throws Exception {
        try (var fixture=new SessionFixture(); var app=start(fixture.service)) {
            String base="http://127.0.0.1:"+app.getEnvironment().getProperty("local.server.port");
            var request=HttpRequest.newBuilder(URI.create(base+"/api/v1/sessions"))
                    .header("X-Forwarded-Proto","https").header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}" )).build();
            assertEquals(401,HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(0,fixture.count("LOGIN_SESSION"));
        }
    }
}

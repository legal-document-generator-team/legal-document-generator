package com.cceased.legaldocuments.auth;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.sql.DriverManager;
import java.time.Clock;
import java.util.Properties;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Explicit opt-in only after physical schema, isolated database and HTTPS are approved. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "legal.auth.enabled", havingValue = "true")
public class SessionConfiguration {
    /**
     * Single shared connection factory for every business adapter in the application. It is only
     * created under the explicit {@code legal.auth.enabled} opt-in and after the TLS URL check.
     */
    @Bean
    JdbcSessionService.Connections legalConnections(Environment environment) {
        return legalConnections(environment.getProperty("LEGAL_DB_URL"),
                environment.getProperty("LEGAL_DB_USER"), environment.getProperty("LEGAL_DB_PASSWORD"));
    }

    public static JdbcSessionService.Connections legalConnections(String url, String user, String password) {
        if (!verifiedTlsUrl(url) || user == null || password == null) {
            throw new IllegalStateException("Approved MySQL TLS configuration required for authentication");
        }
        Properties credentials = new Properties();
        credentials.setProperty("user", user);
        credentials.setProperty("password", password);
        return () -> DriverManager.getConnection(url, credentials);
    }

    @Bean
    JdbcSessionService jdbcSessionService(JdbcSessionService.Connections connections) {
        return new JdbcSessionService(connections, Clock.systemUTC());
    }

    static boolean verifiedTlsUrl(String url) {
        if (url == null || !url.startsWith("jdbc:mysql://")) return false;
        int query = url.indexOf('?');
        if (query < 0 || url.substring(0, query).contains("@")) return false;
        int sslModes = 0;
        try {
            for (String option : url.substring(query + 1).split("&")) {
                String[] pair = option.split("=", 2);
                if (pair.length != 2) return false;
                String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
                String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                if (key.equals("sslmode")) {
                    if (!value.equals("VERIFY_IDENTITY") || ++sslModes != 1) return false;
                } else if (java.util.Set.of("user", "password", "usessl", "requiressl", "verifyservercertificate")
                        .contains(key)) return false;
            }
        } catch (IllegalArgumentException ex) { return false; }
        return sslModes == 1;
    }
}

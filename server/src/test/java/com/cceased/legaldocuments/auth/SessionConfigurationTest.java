package com.cceased.legaldocuments.auth;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionConfigurationTest {
    @Test void acceptsOnlyExplicitVerifiedMysqlTlsWithoutConflictingCredentialsOrOptions() {
        assertTrue(SessionConfiguration.verifiedTlsUrl("jdbc:mysql://localhost/synthetic?sslMode=VERIFY_IDENTITY"));
        assertTrue(SessionConfiguration.verifiedTlsUrl("jdbc:mysql://localhost/synthetic?serverTimezone=UTC&sslMode=VERIFY_IDENTITY"));
        for (String url : new String[]{null, "jdbc:h2:mem:synthetic", "jdbc:mysql://localhost/synthetic",
                "jdbc:mysql://localhost/synthetic?sslMode=DISABLED",
                "jdbc:mysql://localhost/synthetic?sslMode=VERIFY_IDENTITY&sslMode=DISABLED",
                "jdbc:mysql://localhost/synthetic?sslMode=VERIFY_IDENTITY&sslMode=VERIFY_IDENTITY",
                "jdbc:mysql://localhost/synthetic?sslMode=VERIFY_IDENTITY&useSSL=false",
                "jdbc:mysql://localhost/synthetic?sslMode=VERIFY_IDENTITY&verifyServerCertificate=false",
                "jdbc:mysql://localhost/synthetic?sslMode=VERIFY_IDENTITY&user=synthetic",
                "jdbc:mysql://localhost/synthetic?sslMode=VERIFY_IDENTITY&%70assword=synthetic",
                "jdbc:mysql://synthetic@localhost/synthetic?sslMode=VERIFY_IDENTITY",
                "jdbc:mysql://localhost/synthetic?sslMode=VERIFY_IDENTITY&%invalid=x"}) {
            assertFalse(SessionConfiguration.verifiedTlsUrl(url));
        }
    }
}

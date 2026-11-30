package com.cceased.legaldocuments.auth;

import org.h2.tools.RunScript;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Clock;
import java.util.UUID;

/** Synthetic, per-test process-local database. Never accepts a configured database URL. */
final class SessionFixture implements AutoCloseable {
    static final String PASSWORD = "synthetic-session-password";
    static final String HASH = PasswordHash.create(PASSWORD.toCharArray());
    final UUID user = UUID.randomUUID();
    final String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;NON_KEYWORDS=ROLE";
    final Connection keepAlive;
    final JdbcSessionService service;

    SessionFixture() throws Exception {
        keepAlive = open();
        try (var input = new InputStreamReader(getClass().getResourceAsStream("/auth-schema.sql"), StandardCharsets.UTF_8)) {
            RunScript.execute(keepAlive, input);
        }
        try (var s = keepAlive.prepareStatement("INSERT INTO USER_ACCOUNT VALUES (?,?,?,?)")) {
            s.setString(1, user.toString()); s.setString(2, "synthetic-user");
            s.setString(3, HASH); s.setString(4, "ENABLED"); s.executeUpdate();
        }
        service = new JdbcSessionService(this::open, Clock.systemUTC());
    }

    Connection open() throws SQLException { return DriverManager.getConnection(url); }
    String login() { return service.login("synthetic-user", PASSWORD.toCharArray()).accessToken(); }
    int count(String table) throws SQLException {
        try (var s = keepAlive.createStatement(); var r = s.executeQuery("SELECT COUNT(*) FROM " + table)) {
            r.next(); return r.getInt(1);
        }
    }
    void execute(String sql) throws SQLException { try (var s = keepAlive.createStatement()) { s.execute(sql); } }
    @Override public void close() throws SQLException { keepAlive.close(); }
}

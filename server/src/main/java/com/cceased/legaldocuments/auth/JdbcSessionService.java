package com.cceased.legaldocuments.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.*;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** T11-D01. All operations lock USER_ACCOUNT before session writes/rechecks.
 * No schema creation, account provisioning, default credentials or in-memory fallback.
 * The physical schema must be reviewed and provisioned separately before enabling HTTP.
 */
public final class JdbcSessionService {
    @FunctionalInterface
    public interface Connections { Connection open() throws SQLException; }

    public record Principal(UUID userId, Set<String> roles) {
        public Principal { roles = Set.copyOf(roles); }
    }

    public record RecordedSession(UUID sessionId, Principal principal) {}

    public record Login(String accessToken, String tokenType, Instant expiresAt) {
        @Override public String toString() { return "Login[REDACTED]"; }
    }

    public static final class Rejected extends RuntimeException {
        public Rejected() { super("Authentication required"); }
    }

    public static final class Unavailable extends RuntimeException {
        public Unavailable() { super("Authentication service unavailable"); }
    }

    private record Account(UUID id, String hash, boolean enabled) {
        @Override public String toString() { return "Account[REDACTED]"; }
    }

    private final Connections connections;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public JdbcSessionService(Connections connections, Clock clock) {
        this.connections = Objects.requireNonNull(connections);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Self-registration only creates an account awaiting activation, with no roles or session. */
    public void register(String loginName, char[] password) {
        if (loginName.isBlank() || !loginName.equals(loginName.strip()) || loginName.length() > 128
                || loginName.codePoints().anyMatch(Character::isISOControl)
                || password.length < 12 || password.length > 256) {
            throw new IllegalArgumentException("Invalid registration credentials");
        }
        String hash = PasswordHash.create(password);
        try (Connection connection = connections.open();
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO USER_ACCOUNT (id,login_name,password_hash,status) VALUES (?,?,?,'DISABLED')")) {
            insert.setString(1, UUID.randomUUID().toString());
            insert.setString(2, loginName);
            insert.setString(3, hash);
            insert.executeUpdate();
        } catch (SQLException failure) {
            // An existing name yields the same outward response and never changes the account.
            if ("23505".equals(failure.getSQLState()) || failure.getErrorCode() == 1062) return;
            throw new Unavailable();
        }
    }

    public Login login(String loginName, char[] password) {
        Account observed;
        try (Connection c = connections.open()) {
            observed = account(c, "login_name", loginName, false);
        } catch (SQLException ex) { throw new Unavailable(); }
        // Equal-cost verification for absent, disabled and incorrect accounts.
        boolean verified = PasswordHash.verify(password, observed == null ? null : observed.hash());
        if (!verified || observed == null || !observed.enabled()) throw new Rejected();
        try (Connection c = connections.open()) {
            c.setAutoCommit(false);
            try {
                Account current = account(c, "id", observed.id().toString(), true);
                if (current == null || !current.enabled() || !current.hash().equals(observed.hash())) throw new Rejected();
                byte[] tokenBytes = new byte[32];
                random.nextBytes(tokenBytes);
                String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
                Arrays.fill(tokenBytes, (byte) 0);
                try (PreparedStatement s = c.prepareStatement("INSERT INTO LOGIN_SESSION "
                        + "(id,user_id,token_hash,expires_at,revoked_at) VALUES (?,?,?,NULL,NULL)")) {
                    s.setString(1, UUID.randomUUID().toString());
                    s.setString(2, current.id().toString());
                    s.setString(3, digest(token));
                    s.executeUpdate();
                }
                c.commit();
                return new Login(token, "Bearer", null);
            } catch (SQLException | RuntimeException ex) { rollback(c); throw ex; }
        } catch (SQLException ex) { throw new Unavailable(); }
    }

    public Principal authenticate(String token) {
        return inSession(token, false);
    }

    public void logout(String token) {
        inSession(token, true);
    }

    private Principal inSession(String token, boolean logout) {
        try (Connection c = connections.open()) {
            c.setAutoCommit(false);
            try {
                Principal principal = authenticate(c, token);
                if (logout) {
                    try (PreparedStatement s = c.prepareStatement(
                            "UPDATE LOGIN_SESSION SET revoked_at=? WHERE token_hash=? AND revoked_at IS NULL")) {
                        s.setTimestamp(1, Timestamp.from(clock.instant()), utc());
                        s.setString(2, digest(token));
                        if (s.executeUpdate() != 1) throw new Rejected();
                    }
                }
                c.commit();
                return principal;
            } catch (SQLException | RuntimeException ex) { rollback(c); throw ex; }
        } catch (SQLException ex) { throw new Unavailable(); }
    }

    /** T12 handoff: caller-owned transaction; keeps account lock until caller commits/rolls back.
     * Call before taking document/version locks; do not cache the returned identity.
     */
    public Principal authenticate(Connection c, String token) throws SQLException {
        return recordSession(c, token).principal();
    }

    /** Resolve the non-secret session row ID after validating the supplied bearer token. */
    public RecordedSession recordSession(Connection c, String token) throws SQLException {
        requireTransaction(c);
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw new Rejected();
        UUID sessionId;
        UUID userId;
        try (PreparedStatement s = c.prepareStatement("SELECT id,user_id FROM LOGIN_SESSION WHERE token_hash=?")) {
            s.setString(1, digest(token));
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) throw new Rejected();
                sessionId = UUID.fromString(r.getString(1));
                userId = UUID.fromString(r.getString(2));
            }
        }
        return new RecordedSession(sessionId, authenticateRecordedSession(c, sessionId, userId));
    }

    /** Internal worker recheck. Both IDs must come from a previously authenticated durable task. */
    Principal authenticateRecordedSession(Connection c, UUID sessionId, UUID ownerId) throws SQLException {
        requireTransaction(c);
        String userId = ownerId.toString();
        Account current = account(c, "id", userId, true);
        if (current == null || !current.enabled()) throw new Rejected();
        // A locking read observes revocation committed while waiting for the account lock.
        try (PreparedStatement s = c.prepareStatement("SELECT revoked_at,expires_at FROM LOGIN_SESSION "
                + "WHERE id=? AND user_id=? FOR UPDATE")) {
            s.setString(1, sessionId.toString());
            s.setString(2, userId);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next() || r.getTimestamp(1, utc()) != null) throw new Rejected();
                Timestamp expires = r.getTimestamp(2, utc());
                if (expires != null && !expires.toInstant().isAfter(clock.instant())) throw new Rejected();
            }
        }
        Set<String> roles = new HashSet<>();
        try (PreparedStatement s = c.prepareStatement("SELECT r.code FROM USER_ROLE ur JOIN ROLE r "
                + "ON r.id=ur.role_id WHERE ur.user_id=? FOR UPDATE")) {
            s.setString(1, userId);
            try (ResultSet r = s.executeQuery()) { while (r.next()) roles.add(r.getString(1)); }
        }
        return new Principal(current.id(), roles);
    }

    /** Internal management capability only. Caller must authorize account management separately.
     * No public lifecycle endpoint is introduced while Q-11 remains unresolved.
     */
    public void setAccountEnabled(UUID userId, boolean enabled) {
        try (Connection c = connections.open()) {
            c.setAutoCommit(false);
            try {
                if (account(c, "id", userId.toString(), true) == null) throw new Rejected();
                try (PreparedStatement s = c.prepareStatement("UPDATE USER_ACCOUNT SET status=? WHERE id=?")) {
                    s.setString(1, enabled ? "ENABLED" : "DISABLED"); s.setString(2, userId.toString()); s.executeUpdate();
                }
                if (!enabled) {
                    try (PreparedStatement s = c.prepareStatement("UPDATE LOGIN_SESSION SET revoked_at=? "
                            + "WHERE user_id=? AND revoked_at IS NULL")) {
                        s.setTimestamp(1, Timestamp.from(clock.instant()), utc());
                        s.setString(2, userId.toString()); s.executeUpdate();
                    }
                }
                c.commit();
            } catch (SQLException | RuntimeException ex) { rollback(c); throw ex; }
        } catch (SQLException ex) { throw new Unavailable(); }
    }

    /** D-22: requires identity already authenticated on this connection before document creation.
     * Caller checks CREATE/input role and published applicable template. No commit or upsert:
     * duplicate calls fail instead of silently restoring revoked grants.
     */
    public void insertInitialCreatorGrants(Connection c, UUID documentId, String token) throws SQLException {
        requireTransaction(c);
        Principal creator = authenticate(c, token);
        try (PreparedStatement s = c.prepareStatement("SELECT created_by FROM DOCUMENT WHERE id=? FOR UPDATE")) {
            s.setString(1, documentId.toString());
            try (ResultSet r = s.executeQuery()) {
                if (!r.next() || !creator.userId().toString().equals(r.getString(1))) throw new Rejected();
            }
        }
        try (PreparedStatement s = c.prepareStatement("INSERT INTO DOCUMENT_GRANT "
                + "(document_id,user_id,action,active,granted_by) VALUES (?,?,?,TRUE,?)")) {
            for (DocumentAuthorizationPolicy.Grant grant : new DocumentAuthorizationPolicy().initialCreatorGrants()) {
                s.setString(1, documentId.toString()); s.setString(2, creator.userId().toString());
                s.setString(3, grant.name()); s.setString(4, creator.userId().toString()); s.executeUpdate();
            }
        }
    }

    private Account account(Connection c, String column, String value, boolean lock) throws SQLException {
        // column is selected by this class, never supplied by HTTP or a database value.
        try (PreparedStatement s = c.prepareStatement("SELECT id,password_hash,status FROM USER_ACCOUNT WHERE "
                + column + "=?" + (lock ? " FOR UPDATE" : ""))) {
            s.setString(1, value);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) return null;
                return new Account(UUID.fromString(r.getString(1)), r.getString(2), "ENABLED".equals(r.getString(3)));
            }
        }
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException("Token digest unavailable"); }
    }

    private static Calendar utc() { return Calendar.getInstance(TimeZone.getTimeZone("UTC")); }
    private static void requireTransaction(Connection c) throws SQLException {
        if (c.getAutoCommit()) throw new IllegalStateException("Caller-owned transaction required");
    }
    private static void rollback(Connection c) throws SQLException { c.rollback(); }
}

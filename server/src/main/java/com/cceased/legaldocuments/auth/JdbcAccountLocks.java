package com.cceased.legaldocuments.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

/** Shared T07 multi-account lock primitive, not an authentication/authorization result.
 * Call before any account/session/document/version/task lock. Every caller that shares these
 * participants must use the same canonical UUID string order. Never call it after authenticate
 * and assume the previous out-of-order locks have been fixed. It never commits or retries.
 */
public final class JdbcAccountLocks {
    private JdbcAccountLocks() { }

    public static void lock(Connection connection, Collection<UUID> participants) throws SQLException {
        Objects.requireNonNull(connection); Objects.requireNonNull(participants);
        if (connection.getAutoCommit()) throw new IllegalStateException("Caller-owned transaction required");
        TreeSet<String> ordered = new TreeSet<>();
        for (UUID id : participants) ordered.add(Objects.requireNonNull(id).toString());
        for (String id : ordered) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id FROM USER_ACCOUNT WHERE id=? FOR UPDATE")) {
                statement.setString(1, id);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) throw new JdbcSessionService.Rejected();
                }
            }
        }
    }

    /** Resolve only an immutable session owner, then lock all participants in order.
     * The returned ID is UNTRUSTED until sessions.authenticate(connection,token) succeeds
     * under those locks; a token revoked/disabled while waiting must still be rejected.
     */
    public static UUID lockSessionParticipants(Connection connection, String token, UUID other)
            throws SQLException {
        Objects.requireNonNull(other);
        UUID actor = sessionOwner(connection, token);
        lock(connection, java.util.List.of(actor, other));
        return actor;
    }

    /** Locks the creator and any configured grant recipients before authenticating the creator. */
    public static void lockNewDocumentParticipants(Connection connection, String token, UUID administrator,
                                                   UUID reviewerForCreator, UUID reviewer) throws SQLException {
        if (administrator == null && reviewer == null) return;
        UUID actor = sessionOwner(connection, token);
        var participants = new ArrayList<UUID>(3);
        participants.add(actor);
        if (administrator != null) participants.add(administrator);
        if (actor.equals(reviewerForCreator)) participants.add(reviewer);
        lock(connection, participants);
    }

    private static UUID sessionOwner(Connection connection, String token) throws SQLException {
        Objects.requireNonNull(connection);
        if (connection.getAutoCommit()) throw new IllegalStateException("Caller-owned transaction required");
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw new JdbcSessionService.Rejected();
        UUID actor;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT user_id FROM LOGIN_SESSION WHERE token_hash=?")) {
            statement.setString(1, digest(token));
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new JdbcSessionService.Rejected();
                actor = UUID.fromString(rows.getString(1));
            }
        }
        return actor;
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException("Token digest unavailable"); }
    }
}

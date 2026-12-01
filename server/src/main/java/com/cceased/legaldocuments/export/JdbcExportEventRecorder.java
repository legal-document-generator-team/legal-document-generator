package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Calendar;
import java.util.Objects;
import java.util.TimeZone;
import java.util.UUID;

/**
 * T16-D01 JDBC adapter for the frozen export-event port. Each call owns its connection,
 * compares the expected snapshot under lock, and commits the state change with its audit fact.
 *
 * <p>Identity, request time and the digest fixed at FILE_READY cannot change. Terminal rows are
 * protected by database triggers; this adapter never deletes or overwrites history.
 */
public final class JdbcExportEventRecorder implements ExportEventRecorder {
    private final JdbcSessionService.Connections connections;
    private final Clock clock;

    public JdbcExportEventRecorder(JdbcSessionService.Connections connections, Clock clock) {
        this.connections = Objects.requireNonNull(connections);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public void create(ExportEvent event) throws IOException {
        Objects.requireNonNull(event);
        if (event.status() != ExportEvent.Status.REQUESTED) {
            throw new IllegalArgumentException("Only a REQUESTED export event can be created");
        }
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                insert(connection, event);
                audit(connection, event);
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                rollback(connection, failure);
                throw new IOException("Could not record export request", failure);
            }
        } catch (SQLException failure) {
            throw new IOException("Could not record export request", failure);
        }
    }

    @Override
    public void update(ExportEvent expected, ExportEvent next) throws IOException {
        Objects.requireNonNull(expected);
        Objects.requireNonNull(next);
        if (!identityMatches(expected, next)) {
            throw new IOException("Stale export event");
        }
        requireTransition(expected.status(), next.status());
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                ExportEvent current = lock(connection, expected.id());
                if (!expected.equals(current)) {
                    throw new IOException("Stale export event");
                }
                requireTransition(current.status(), next.status());
                updateRow(connection, next);
                audit(connection, next);
                connection.commit();
            } catch (IOException | SQLException | RuntimeException failure) {
                rollback(connection, failure);
                if (failure instanceof IOException stale) {
                    throw stale;
                }
                throw new IOException("Could not record export state", failure);
            }
        } catch (SQLException failure) {
            throw new IOException("Could not record export state", failure);
        }
    }

    private static boolean identityMatches(ExportEvent expected, ExportEvent next) {
        return expected.id().equals(next.id())
                && expected.versionId().equals(next.versionId())
                && expected.actorId().equals(next.actorId())
                && expected.requestId().equals(next.requestId())
                && expected.requestedAt().equals(next.requestedAt());
    }

    private static void requireTransition(ExportEvent.Status from, ExportEvent.Status to) throws IOException {
        boolean legal = switch (from) {
            case REQUESTED -> to == ExportEvent.Status.GENERATION_FAILED || to == ExportEvent.Status.FILE_READY;
            case FILE_READY -> to == ExportEvent.Status.WRITE_COMPLETED || to == ExportEvent.Status.WRITE_FAILED;
            default -> false;
        };
        if (!legal) {
            throw new IOException("Illegal export transition");
        }
    }

    private static void insert(Connection connection, ExportEvent event) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO EXPORT_EVENT(id,version_id,actor_id,request_id,status,requested_at) "
                        + "VALUES (?,?,?,?,'REQUESTED',?)")) {
            insert.setString(1, event.id().toString());
            insert.setString(2, event.versionId().toString());
            insert.setString(3, event.actorId().toString());
            insert.setString(4, event.requestId().toString());
            insert.setTimestamp(5, Timestamp.from(event.requestedAt()), utc());
            insert.executeUpdate();
        }
    }

    private static ExportEvent lock(Connection connection, UUID id) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT version_id,actor_id,request_id,status,docx_digest,requested_at,written_at,failure "
                        + "FROM EXPORT_EVENT WHERE id=? FOR UPDATE")) {
            select.setString(1, id.toString());
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("Export event disappeared");
                }
                Timestamp writtenAt = row.getTimestamp("written_at", utc());
                return new ExportEvent(id,
                        UUID.fromString(row.getString("version_id")),
                        UUID.fromString(row.getString("actor_id")),
                        UUID.fromString(row.getString("request_id")),
                        ExportEvent.Status.valueOf(row.getString("status")),
                        row.getString("docx_digest"),
                        row.getTimestamp("requested_at", utc()).toInstant(),
                        writtenAt == null ? null : writtenAt.toInstant(),
                        row.getString("failure") == null
                                ? null : ExportEvent.Failure.valueOf(row.getString("failure")));
            }
        }
    }

    private static void updateRow(Connection connection, ExportEvent next) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE EXPORT_EVENT SET status=?,docx_digest=?,written_at=?,failure=? WHERE id=?")) {
            update.setString(1, next.status().name());
            update.setString(2, next.docxDigest());
            if (next.writtenAt() == null) {
                update.setNull(3, java.sql.Types.TIMESTAMP);
            } else {
                update.setTimestamp(3, Timestamp.from(next.writtenAt()), utc());
            }
            update.setString(4, next.failure() == null ? null : next.failure().name());
            update.setString(5, next.id().toString());
            if (update.executeUpdate() != 1) {
                throw new SQLException("Export event update failed");
            }
        }
    }

    private void audit(Connection connection, ExportEvent event) throws SQLException {
        boolean failure = event.status() == ExportEvent.Status.GENERATION_FAILED
                || event.status() == ExportEvent.Status.WRITE_FAILED;
        Instant occurredAt = event.writtenAt() != null ? event.writtenAt() : clock.instant();
        try (PreparedStatement audit = connection.prepareStatement(
                "INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,result,request_id,"
                        + "occurred_at,version_id,export_id,export_status,docx_digest,failure) "
                        + "VALUES (?,?,'EXPORT_STATE','EXPORT_EVENT',?,?,?,?,?,?,?,?,?)")) {
            audit.setString(1, UUID.randomUUID().toString());
            audit.setString(2, event.actorId().toString());
            audit.setString(3, event.id().toString());
            audit.setString(4, failure ? "FAILURE" : "SUCCESS");
            audit.setString(5, event.requestId().toString());
            audit.setTimestamp(6, Timestamp.from(occurredAt), utc());
            audit.setString(7, event.versionId().toString());
            audit.setString(8, event.id().toString());
            audit.setString(9, event.status().name());
            audit.setString(10, event.docxDigest());
            audit.setString(11, event.failure() == null ? null : event.failure().name());
            if (audit.executeUpdate() != 1) {
                throw new SQLException("Export audit append failed");
            }
        }
    }

    private static void rollback(Connection connection, Throwable failure) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
    }

    private static Calendar utc() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    }
}

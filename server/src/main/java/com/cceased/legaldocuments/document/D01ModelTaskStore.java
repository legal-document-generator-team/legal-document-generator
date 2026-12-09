package com.cceased.legaldocuments.document;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class D01ModelTaskStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    enum Kind {
        EXTRACT, GENERATE, PREVIEW;

        boolean usesSnapshot() { return this != EXTRACT; }
    }
    enum Status {
        QUEUED, RUNNING, SUCCEEDED, FAILED, TIMED_OUT;
        boolean active() { return this == QUEUED || this == RUNNING; }
    }

    record Task(UUID id, UUID documentId, UUID versionId, UUID actorId, UUID sessionId, UUID reviewerId,
                UUID snapshotId, Kind kind, Status status, long sourceRevision, String input, String model,
                String deployment, String digest, UUID attempt, boolean expired, String failure, JsonNode result) {
        Task withResult(JsonNode value) {
            return new Task(id, documentId, versionId, actorId, sessionId, reviewerId, snapshotId, kind, status,
                    sourceRevision, input, model, deployment, digest, attempt, expired, failure, value);
        }

        @Override public String toString() { return "Task[" + id + ", " + status + "]"; }
    }

    private static final String SELECT = """
            SELECT a.*,v.document_id,a.deadline_at<=CURRENT_TIMESTAMP(6) AS expired
            FROM AI_TASK a JOIN DOCUMENT_VERSION v ON v.id=a.version_id
            """;

    UUID next(Connection connection) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT id FROM AI_TASK
                WHERE status='QUEUED' OR (status='RUNNING' AND deadline_at<=CURRENT_TIMESTAMP(6))
                ORDER BY CASE WHEN status='RUNNING' THEN 0 ELSE 1 END,created_at,id LIMIT 1
                """); var rows = query.executeQuery()) {
            return rows.next() ? UUID.fromString(rows.getString(1)) : null;
        }
    }

    Task read(Connection connection, UUID id, boolean lock) throws SQLException {
        if (!lock) return one(connection, SELECT + " WHERE a.id=?", id);
        // The caller holds the document/version locks before locking the task.
        return one(connection, SELECT + " WHERE a.id=? FOR UPDATE", id);
    }

    record Replay(UUID id, String digest) {}

    Replay replay(Connection connection, UUID actor, Kind kind, String key) throws SQLException {
        try (var query = bind(connection, """
                SELECT id,request_digest FROM AI_TASK
                WHERE requester_id=? AND kind=? AND idempotency_key=? FOR UPDATE
                """, actor, kind, key); var row = query.executeQuery()) {
            return row.next() ? new Replay(id(row, "id"), row.getString("request_digest")) : null;
        }
    }

    void insert(Connection connection, Task task, UUID previous, String key) throws SQLException {
        change(connection, """
                INSERT INTO AI_TASK(id,version_id,requester_id,session_id,reviewer_id,snapshot_id,previous_task_id,
                   kind,status,idempotency_key,request_digest,source_revision,input_text,model_id,deployment_id)
                VALUES(?,?,?,?,?,?,?,?,'QUEUED',?,?,?,?,?,?)
                """, task.id(), task.versionId(), task.actorId(), task.sessionId(), task.reviewerId(),
                task.snapshotId(), previous, task.kind(), key, task.digest(), task.sourceRevision(), task.input(),
                task.model(), task.deployment());
        if (task.kind().usesSnapshot()) {
            change(connection, """
                    UPDATE DOCUMENT_VERSION SET active_generation_task_id=?
                    WHERE id=? AND active_generation_task_id IS NULL
                    """, task.id(), task.versionId());
        }
    }

    void recordAttempt(Connection connection, String deployment) throws SQLException {
        try (var statement = bind(connection, """
                INSERT INTO D01_MODEL_BUDGET(deployment_id,reserved_calls) VALUES(?,1)
                ON DUPLICATE KEY UPDATE reserved_calls=reserved_calls+1
                """, deployment)) {
            if (statement.executeUpdate() == 0) throw new SQLException("Model attempt was not recorded");
        }
    }

    boolean recordBoundedAttempt(Connection connection, String deployment) throws SQLException {
        try (var row = bind(connection, """
                INSERT INTO D01_MODEL_BUDGET(deployment_id,reserved_calls) VALUES(?,0)
                ON DUPLICATE KEY UPDATE reserved_calls=reserved_calls
                """, deployment)) {
            row.executeUpdate();
        }
        try (var increment = bind(connection, """
                UPDATE D01_MODEL_BUDGET SET reserved_calls=reserved_calls+1
                WHERE deployment_id=? AND reserved_calls < ?
                """, deployment, Integer.MAX_VALUE)) {
            return increment.executeUpdate() == 1;
        }
    }

    void extendDeadline(Connection connection, Task task, int timeout) throws SQLException {
        change(connection, """
                UPDATE AI_TASK SET deadline_at=TIMESTAMPADD(SECOND,?,CURRENT_TIMESTAMP(6))
                WHERE id=? AND status='RUNNING' AND attempt_token=?
                """, timeout, task.id(), task.attempt());
    }

    void start(Connection connection, UUID id, UUID attempt, int timeout) throws SQLException {
        change(connection, """
                UPDATE AI_TASK SET status='RUNNING',attempt_token=?,started_at=CURRENT_TIMESTAMP(6),
                    deadline_at=TIMESTAMPADD(SECOND,?,CURRENT_TIMESTAMP(6)) WHERE id=? AND status='QUEUED'
                """, attempt, timeout, id);
    }

    void checkpoint(Connection connection, Task task, JsonNode progress, int timeout) throws SQLException {
        change(connection, """
                UPDATE AI_TASK SET result_json=?,deadline_at=TIMESTAMPADD(SECOND,?,CURRENT_TIMESTAMP(6))
                WHERE id=? AND status='RUNNING' AND attempt_token=?
                """, JSON.writeValueAsString(progress), timeout, task.id(), task.attempt());
    }

    void finish(Connection connection, Task task, Status status, String failure, JsonNode result) throws SQLException {
        change(connection, """
                UPDATE AI_TASK SET status=?,failure_code=?,result_json=?,finished_at=CURRENT_TIMESTAMP(6)
                WHERE id=? AND status=?
                """, status, failure, result == null ? null : JSON.writeValueAsString(result),
                task.id(), task.status());
    }

    void auditGeneration(Connection connection, Task task, UUID reviewTaskId) throws SQLException {
        change(connection, """
                INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,result,occurred_at,
                       document_id,version_id,review_task_id,ai_task_id)
                VALUES(?,?,'GENERATION_READY','AI_TASK',?,'SUCCESS',CURRENT_TIMESTAMP(6),?,?,?,?)
                """, UUID.randomUUID(), task.actorId(), task.id(), task.documentId(), task.versionId(),
                reviewTaskId, task.id());
    }

    private static Task one(Connection connection, String sql, Object... parameters) throws SQLException {
        try (var query = bind(connection, sql, parameters); var row = query.executeQuery()) {
            if (!row.next()) return null;
            String result = row.getString("result_json");
            return new Task(id(row, "id"), id(row, "document_id"), id(row, "version_id"),
                    id(row, "requester_id"), id(row, "session_id"), id(row, "reviewer_id"),
                    id(row, "snapshot_id"), Kind.valueOf(row.getString("kind")),
                    Status.valueOf(row.getString("status")), row.getLong("source_revision"),
                    row.getString("input_text"), row.getString("model_id"), row.getString("deployment_id"),
                    row.getString("request_digest"), id(row, "attempt_token"), row.getBoolean("expired"),
                    row.getString("failure_code"), result == null ? null : JSON.readTree(result));
        }
    }

    static void change(Connection connection, String sql, Object... parameters) throws SQLException {
        try (var query = bind(connection, sql, parameters)) {
            if (query.executeUpdate() != 1) throw new SQLException("Unexpected D01 task update count");
        }
    }

    static PreparedStatement bind(Connection connection, String sql, Object... parameters) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < parameters.length; i++) {
                Object value = parameters[i];
                statement.setObject(i + 1, value instanceof UUID || value instanceof Enum<?> ? value.toString() : value);
            }
            return statement;
        } catch (SQLException | RuntimeException failure) {
            statement.close();
            throw failure;
        }
    }

    private static UUID id(ResultSet row, String name) throws SQLException {
        String value = row.getString(name);
        return value == null ? null : UUID.fromString(value);
    }
}

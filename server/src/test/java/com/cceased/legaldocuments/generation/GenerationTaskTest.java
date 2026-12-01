package com.cceased.legaldocuments.generation;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GenerationTaskTest {

    private static final Instant NOW = Instant.parse("2026-12-01T19:00:00Z");

    @Test
    void activeExtractAndGenerateAreValid() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        GenerationTask extract = new GenerationTask(
                UUID.randomUUID(), GenerationTask.Kind.EXTRACT, GenerationTaskState.QUEUED,
                docId, verId, null, 3, "key-1", null, null, NOW, null);
        assertTrue(extract.isActive());
        assertEquals(GenerationTask.Kind.EXTRACT, extract.kind());

        UUID snapId = UUID.randomUUID();
        GenerationTask generate = new GenerationTask(
                UUID.randomUUID(), GenerationTask.Kind.GENERATE, GenerationTaskState.QUEUED,
                docId, verId, snapId, 0, "key-2", null, null, NOW, null);
        assertTrue(generate.isActive());
    }

    @Test
    void generateRequiresSnapshotId() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new GenerationTask(
                UUID.randomUUID(), GenerationTask.Kind.GENERATE, GenerationTaskState.QUEUED,
                docId, verId, null, 0, "k", null, null, NOW, null));
    }

    @Test
    void terminalFailureRequiresFailureCodeAndCompletedAt() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new GenerationTask(
                UUID.randomUUID(), GenerationTask.Kind.EXTRACT, GenerationTaskState.FAILED,
                docId, verId, null, 3, "k", null, null, NOW, NOW));
        assertThrows(IllegalArgumentException.class, () -> new GenerationTask(
                UUID.randomUUID(), GenerationTask.Kind.EXTRACT, GenerationTaskState.FAILED,
                docId, verId, null, 3, "k", null, "PROVIDER_ERROR", NOW, null));
    }

    @Test
    void terminalSuccessCarriesNoFailureCode() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        GenerationTask success = new GenerationTask(
                UUID.randomUUID(), GenerationTask.Kind.EXTRACT, GenerationTaskState.SUCCEEDED,
                docId, verId, null, 3, "k", null, null, NOW, NOW);
        assertTrue(success.state().terminal());
        assertNull(success.failureCode());
        assertNotNull(success.completedAt());
    }

    @Test
    void retryableStates() {
        assertTrue(GenerationTaskState.FAILED.retryable());
        assertTrue(GenerationTaskState.TIMED_OUT.retryable());
        assertFalse(GenerationTaskState.SUCCEEDED.retryable());
        assertFalse(GenerationTaskState.PROVIDER_DISABLED.retryable());
        assertFalse(GenerationTaskState.RUNNING.retryable());
    }

    @Test
    void matchesIdentifiesSameKeySameRequest() {
        UUID docId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID verId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID snapId = UUID.fromString("00000000-0000-0000-0000-000000000003");
        GenerationTask t = new GenerationTask(
                UUID.randomUUID(), GenerationTask.Kind.GENERATE, GenerationTaskState.QUEUED,
                docId, verId, snapId, 0, "key-abc", null, null, NOW, null);
        assertTrue(t.matches("key-abc", GenerationTask.Kind.GENERATE, docId, verId, snapId));
        // Different snapshot: not a match
        assertFalse(t.matches("key-abc", GenerationTask.Kind.GENERATE, docId, verId,
                UUID.fromString("00000000-0000-0000-0000-000000000099")));
        // Different kind: not a match
        assertFalse(t.matches("key-abc", GenerationTask.Kind.EXTRACT, docId, verId, snapId));
        // Different key: not a match
        assertFalse(t.matches("key-xyz", GenerationTask.Kind.GENERATE, docId, verId, snapId));
    }

    @Test
    void negativeRevisionRejected() {
        UUID docId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new GenerationTask(
                UUID.randomUUID(), GenerationTask.Kind.EXTRACT, GenerationTaskState.QUEUED,
                docId, verId, null, -1, "k", null, null, NOW, null));
    }
}

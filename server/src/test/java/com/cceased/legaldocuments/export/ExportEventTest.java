package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.export.ExportEvent.Failure;
import com.cceased.legaldocuments.export.ExportEvent.Status;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExportEventTest {
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00.123456789Z");
    private static final String DIGEST = "ab".repeat(32);

    @Test
    void preservesIdentityAndDigestAndNormalizesTimestampsForPersistence() {
        var requested = requested();
        var ready = requested.fileReady(DIGEST);
        var completed = ready.writeCompleted(NOW.plusSeconds(1));

        assertEquals(requested.id(), completed.id());
        assertEquals(requested.versionId(), completed.versionId());
        assertEquals(requested.actorId(), completed.actorId());
        assertEquals(requested.requestId(), completed.requestId());
        assertEquals(DIGEST, completed.docxDigest());
        assertEquals(123456000, completed.requestedAt().getNano());
        assertEquals(123456000, completed.writtenAt().getNano());
        assertEquals(Status.WRITE_COMPLETED, completed.status());

        assertThrows(IllegalStateException.class, () -> requested.writeCompleted(NOW));
        assertThrows(IllegalStateException.class, () -> completed.writeFailed(Failure.OUTPUT_FAILED, NOW));
        assertThrows(IllegalStateException.class, () -> ready.generationFailed(Failure.RENDER_FAILED));
        assertThrows(IllegalArgumentException.class, () -> requested.fileReady("AB".repeat(32)));
        assertThrows(IllegalArgumentException.class, () -> requested.generationFailed(Failure.OUTPUT_FAILED));
        assertThrows(IllegalArgumentException.class, () -> ready.writeFailed(Failure.OUTPUT_FAILED, null));
        assertThrows(IllegalArgumentException.class, () -> ready.writeFailed(Failure.WRITE_DENIED, NOW));
    }

    @Test
    void testRecorderRejectsDuplicateRequestsAndStaleSnapshots() throws IOException {
        var recorder = new InMemoryExportEvents();
        var requested = requested();
        var ready = requested.fileReady(DIGEST);
        recorder.create(requested);
        var duplicateRequest = ExportEvent.requested(requested.versionId(), requested.actorId(),
                requested.requestId(), NOW);
        assertThrows(IOException.class, () -> recorder.create(duplicateRequest));

        recorder.update(requested, ready);
        var completed = ready.writeCompleted(NOW.plusSeconds(1));
        recorder.update(ready, completed);
        assertThrows(IOException.class, () -> recorder.update(ready, ready.writeFailed(Failure.OUTPUT_FAILED, NOW)));
        assertEquals(completed, recorder.snapshots().getFirst());
    }

    private static ExportEvent requested() {
        return ExportEvent.requested(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NOW);
    }
}

package com.cceased.legaldocuments.export;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Per-test recorder with the same insert and compare-and-replace semantics as the persistence port. */
final class InMemoryExportEvents implements ExportEventRecorder {
    private final Map<UUID, ExportEvent> current = new HashMap<>();

    @Override
    public synchronized void create(ExportEvent event) throws IOException {
        if (event.status() != ExportEvent.Status.REQUESTED || current.containsKey(event.id())
                || current.values().stream().anyMatch(existing -> existing.requestId().equals(event.requestId()))) {
            throw new IOException("Duplicate export event");
        }
        current.put(event.id(), event);
    }

    @Override
    public synchronized void update(ExportEvent expected, ExportEvent next) throws IOException {
        if (!expected.id().equals(next.id()) || !current.replace(expected.id(), expected, next)) {
            throw new IOException("Stale export event");
        }
    }

    synchronized List<ExportEvent> snapshots() {
        return List.copyOf(current.values());
    }
}

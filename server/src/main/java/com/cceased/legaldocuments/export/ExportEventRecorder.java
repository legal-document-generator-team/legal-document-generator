package com.cceased.legaldocuments.export;

import java.io.IOException;

/** Persistence boundary for export metadata. Each call must commit atomically before returning. */
public interface ExportEventRecorder {
    /** Insert one REQUESTED snapshot per request ID and append its audit fact in the same transaction. */
    void create(ExportEvent event) throws IOException;

    /**
     * Compare every field of the expected snapshot and commit one legal transition with its
     * append-only audit fact. Identity, request time and the existing digest cannot change.
     * Conflicts and storage failures are reported as sanitized IOExceptions.
     */
    void update(ExportEvent expected, ExportEvent next) throws IOException;
}

package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Access;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.ExportTarget;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

/** Coordinates D01 export checks and rendering before the response starts (SPEC-09 / AC09). */
final class SpecifiedVersionExport {
    record Current(Access access, ExportTarget target) { }

    record RenderInput(UUID documentId, DocxRenderer.Layout layout, DocxRenderer.VersionContent content) { }

    interface Source {
        /**
         * Reads fresh projections for the caller bound to this request. An absent identity or
         * target is represented by a null field. A second call must observe current state.
         */
        Current readCurrent(UUID documentId, UUID versionId) throws IOException;

        /** Reads the exact version's immutable content and its bound template layout. */
        RenderInput readInput(UUID documentId, UUID versionId) throws IOException;
    }

    @FunctionalInterface
    interface Output {
        /** Starts writing the prepared file. The caller must defer the response until this call. */
        void write(byte[] docx) throws IOException;
    }

    private final Source source;
    private final DocumentAuthorizationPolicy policy = new DocumentAuthorizationPolicy();
    private final DocxRenderer renderer = new DocxRenderer();

    SpecifiedVersionExport(Source source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    Decision write(UUID documentId, UUID versionId, Output output) throws IOException {
        Objects.requireNonNull(output, "output");
        Decision initial = checkCurrent(documentId, versionId);
        if (initial != Decision.ALLOW) {
            return initial;
        }

        RenderInput input = source.readInput(documentId, versionId);
        if (input == null || !documentId.equals(input.documentId()) || input.content() == null
                || !versionId.toString().equals(input.content().versionId()) || input.layout() == null) {
            throw new IOException("Requested export content is unavailable");
        }
        byte[] docx;
        try {
            docx = renderer.render(input.layout(), input.content());
        } catch (IllegalArgumentException invalidContent) {
            throw new IOException("Could not render requested export");
        }

        Decision beforeWrite = checkCurrent(documentId, versionId);
        if (beforeWrite == Decision.ALLOW) {
            output.write(docx);
        }
        return beforeWrite;
    }

    private Decision checkCurrent(UUID documentId, UUID versionId) throws IOException {
        Current current = source.readCurrent(documentId, versionId);
        return policy.authorizeExport(current.access(), documentId, versionId, current.target());
    }
}

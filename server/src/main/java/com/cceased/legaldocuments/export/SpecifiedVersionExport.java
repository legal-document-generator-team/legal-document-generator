package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Access;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.export.D01ExportVersions.Target;
import com.cceased.legaldocuments.export.ExportEvent.Failure;
import java.io.IOException;
import java.nio.file.Path;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtForm;
import tools.jackson.databind.JsonNode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Coordinates both authorization checks and the rendering of the requested D01 version. */
final class SpecifiedVersionExport {
    private static final Logger LOG = LoggerFactory.getLogger(SpecifiedVersionExport.class);

    record Current(Access access, Target target) { }

    record RenderInput(UUID documentId, int versionNo, DocxRenderer.Layout layout,
                       DocxRenderer.VersionContent content, CourtForm courtForm, JsonNode structured,
                       String documentType, String contractDocxSha256, boolean originalContract) {
        RenderInput(UUID documentId, int versionNo, DocxRenderer.Layout layout, DocxRenderer.VersionContent content) {
            this(documentId, versionNo, layout, content, null, null, "D01", null, false);
        }
    }

    interface Source {
        /** Runs the callback in a fresh transaction. The input reader is valid only inside that callback. */
        <T> T read(UUID documentId, UUID versionId, Read<T> read) throws IOException;
    }

    @FunctionalInterface
    interface InputReader {
        RenderInput read() throws IOException;
    }

    @FunctionalInterface
    interface Read<T> {
        T apply(Current current, InputReader input) throws IOException;
    }

    @FunctionalInterface
    interface Output {
        /** Starts writing the prepared file, after the final read transaction completes. */
        void write(int versionNo, byte[] docx) throws IOException;
    }

    @FunctionalInterface
    interface TypedOutput {
        void write(String documentType, int versionNo, byte[] docx) throws IOException;
    }

    private record Preparation(Decision decision, UUID actor, Target target, RenderInput input) { }

    private static final class InputUnavailable extends IOException {
        private final UUID actor;

        private InputUnavailable(UUID actor, Throwable cause) {
            super("Requested export content is unavailable", cause);
            this.actor = actor;
        }
    }

    private final Source source;
    private final ExportEventRecorder recorder;
    private final Clock clock;
    private final DocumentAuthorizationPolicy policy = new DocumentAuthorizationPolicy();
    private final DocxRenderer renderer = new DocxRenderer();
    private final D01CourtDocx courtRenderer;

    SpecifiedVersionExport(Source source, ExportEventRecorder recorder, Clock clock) {
        this(source, recorder, clock, null);
    }

    SpecifiedVersionExport(Source source, ExportEventRecorder recorder, Clock clock, Path courtTemplateDirectory) {
        this.source = Objects.requireNonNull(source, "source");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.courtRenderer = new D01CourtDocx(courtTemplateDirectory);
    }

    Decision write(UUID documentId, UUID versionId, UUID requestId, Output output) throws IOException {
        Objects.requireNonNull(output, "output");
        return writeTyped(documentId, versionId, requestId, (type, number, bytes) -> output.write(number, bytes));
    }

    Decision writeTyped(UUID documentId, UUID versionId, UUID requestId, TypedOutput output) throws IOException {
        Objects.requireNonNull(output, "output");
        var requestedAt = clock.instant();
        Preparation prepared;
        try {
            prepared = source.read(documentId, versionId, (current, reader) ->
                    prepare(documentId, versionId, current, reader));
        } catch (InputUnavailable failure) {
            // The read transaction has already rolled back. The authorized attempt is independent.
            var requested = ExportEvent.requested(versionId, failure.actor, requestId, requestedAt);
            record(null, requested);
            record(requested, requested.generationFailed(Failure.INPUT_UNAVAILABLE));
            throw failure;
        }
        if (prepared.decision() != Decision.ALLOW) {
            return prepared.decision();
        }

        ExportEvent requested = ExportEvent.requested(versionId, prepared.actor(), requestId, requestedAt);
        record(null, requested);
        RenderInput input = prepared.input();

        byte[] docx;
        try {
            if (input.contractDocxSha256() != null) {
                docx = ContractDocx.render(input.contractDocxSha256(), input.originalContract(),
                        input.layout(), input.content());
            } else {
                docx = input.courtForm() == null ? renderer.render(input.layout(), input.content())
                        : courtRenderer.render(input.courtForm(), input.structured());
            }
        } catch (IOException | IllegalArgumentException invalidContent) {
            record(requested, requested.generationFailed(Failure.RENDER_FAILED));
            throw new IOException("Could not render requested export", invalidContent);
        }
        ExportEvent ready = requested.fileReady(sha256(docx));
        record(requested, ready);

        Decision beforeWrite;
        try {
            beforeWrite = source.read(documentId, versionId, (current, reader) -> {
                Decision decision = authorize(documentId, versionId, current);
                if (decision == Decision.ALLOW) {
                    if (!ready.actorId().equals(current.access().userId())) {
                        return Decision.UNAUTHENTICATED;
                    }
                    if (!prepared.target().equals(current.target())) {
                        throw new IOException("Export target changed before output");
                    }
                }
                return decision;
            });
        } catch (IOException | RuntimeException failure) {
            record(ready, ready.writeFailed(Failure.WRITE_CHECK_FAILED, null));
            throw failure;
        }
        if (beforeWrite != Decision.ALLOW) {
            record(ready, ready.writeFailed(Failure.WRITE_DENIED, null));
            return beforeWrite;
        }
        try {
            output.write(input.documentType(), input.versionNo(), docx);
        } catch (IOException | RuntimeException failure) {
            record(ready, ready.writeFailed(Failure.OUTPUT_FAILED, clock.instant()));
            throw failure;
        }
        record(ready, ready.writeCompleted(clock.instant()));
        return Decision.ALLOW;
    }

    private Preparation prepare(UUID documentId, UUID versionId, Current current, InputReader reader)
            throws InputUnavailable {
        Decision decision = authorize(documentId, versionId, current);
        if (decision != Decision.ALLOW) {
            return new Preparation(decision, null, null, null);
        }
        UUID actor = current.access().userId();
        RenderInput input;
        try {
            input = reader.read();
        } catch (IOException | IllegalArgumentException failure) {
            throw new InputUnavailable(actor, failure);
        }
        if (input == null || !documentId.equals(input.documentId()) || current.target().versionNo() != input.versionNo()
                || input.content() == null || !versionId.toString().equals(input.content().versionId())
                || input.layout() == null) {
            throw new InputUnavailable(actor, null);
        }
        return new Preparation(decision, actor, current.target(), input);
    }

    private Decision authorize(UUID documentId, UUID versionId, Current current) {
        return policy.authorizeExport(current.access(), documentId, versionId,
                current.target() == null ? null : current.target().authorization());
    }

    private void record(ExportEvent expected, ExportEvent next) throws IOException {
        try {
            if (expected == null) {
                recorder.create(next);
            } else {
                recorder.update(expected, next);
            }
        } catch (IOException | RuntimeException failure) {
            LOG.warn("D01 export audit could not be confirmed, requestId={}, eventId={}, "
                            + "lastConfirmedStatus={}, attemptedStatus={}, eventFailure={}",
                    next.requestId(), next.id(), expected == null ? null : expected.status(), next.status(),
                    next.failure());
            throw failure;
        }
    }

    private static String sha256(byte[] docx) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(docx));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }
}

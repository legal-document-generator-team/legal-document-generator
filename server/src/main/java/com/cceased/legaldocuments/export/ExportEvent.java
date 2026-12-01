package com.cceased.legaldocuments.export;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Metadata for the exact version requested. No body, file bytes or credentials. */
public record ExportEvent(UUID id, UUID versionId, UUID actorId, UUID requestId,
                          Status status, String docxDigest, Instant requestedAt,
                          Instant writtenAt, Failure failure) {
    private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");

    public enum Status { REQUESTED, GENERATION_FAILED, FILE_READY, WRITE_COMPLETED, WRITE_FAILED }

    public enum Failure { INPUT_UNAVAILABLE, RENDER_FAILED, WRITE_DENIED, WRITE_CHECK_FAILED, OUTPUT_FAILED }

    public ExportEvent {
        Objects.requireNonNull(id);
        Objects.requireNonNull(versionId);
        Objects.requireNonNull(actorId);
        Objects.requireNonNull(requestId);
        requestedAt = Objects.requireNonNull(requestedAt).truncatedTo(ChronoUnit.MICROS);
        if (writtenAt != null) {
            writtenAt = writtenAt.truncatedTo(ChronoUnit.MICROS);
        }
        boolean valid = switch (Objects.requireNonNull(status)) {
            case REQUESTED -> docxDigest == null && writtenAt == null && failure == null;
            case GENERATION_FAILED -> docxDigest == null && writtenAt == null
                    && (failure == Failure.INPUT_UNAVAILABLE || failure == Failure.RENDER_FAILED);
            case FILE_READY -> docxDigest != null && writtenAt == null && failure == null;
            case WRITE_COMPLETED -> docxDigest != null && writtenAt != null && failure == null;
            case WRITE_FAILED -> docxDigest != null && (failure == Failure.OUTPUT_FAILED ? writtenAt != null
                    : writtenAt == null && (failure == Failure.WRITE_DENIED || failure == Failure.WRITE_CHECK_FAILED));
        };
        if (!valid || (docxDigest != null && !SHA_256.matcher(docxDigest).matches())) {
            throw new IllegalArgumentException("Invalid export event");
        }
    }

    static ExportEvent requested(UUID versionId, UUID actor, UUID requestId, Instant at) {
        return new ExportEvent(UUID.randomUUID(), versionId, actor, requestId, Status.REQUESTED, null, at, null, null);
    }

    ExportEvent generationFailed(Failure failure) {
        requireStatus(Status.REQUESTED);
        return transition(Status.GENERATION_FAILED, null, null, failure);
    }

    ExportEvent fileReady(String digest) {
        requireStatus(Status.REQUESTED);
        return transition(Status.FILE_READY, digest, null, null);
    }

    ExportEvent writeCompleted(Instant at) {
        requireStatus(Status.FILE_READY);
        return transition(Status.WRITE_COMPLETED, docxDigest, at, null);
    }

    ExportEvent writeFailed(Failure failure, Instant attemptedAt) {
        requireStatus(Status.FILE_READY);
        return transition(Status.WRITE_FAILED, docxDigest, attemptedAt, failure);
    }

    private ExportEvent transition(Status status, String digest, Instant writtenAt, Failure failure) {
        return new ExportEvent(id, versionId, actorId, requestId, status, digest, requestedAt, writtenAt, failure);
    }

    private void requireStatus(Status expected) {
        if (status != expected) {
            throw new IllegalStateException("Illegal export event transition");
        }
    }
}

package com.cceased.legaldocuments.model;

import java.util.List;
import java.util.Objects;

/**
 * Normalized outcome of one model extraction call (SPEC-03 / AC03).
 *
 * <p>Only {@link Status#SUCCEEDED} carries candidate elements. Empty value or UNKNOWN-source
 * elements are not failures — they mean the model found no evidence and the field stays pending.
 * Provider errors, timeouts or structural anomalies produce {@link Status#FAILED} or
 * {@link Status#TIMED_OUT} with no elements. The caller must not fabricate facts from a
 * terminal failure.</p>
 *
 * @param status           terminal outcome of the call
 * @param elements         candidate elements from the model; non-null, possibly empty
 * @param sourceRevision   the document revision the model read from (for stale-input rejection)
 * @param failureCode      safe failure code when status is FAILED or TIMED_OUT; null otherwise
 * @param rawOutputHash    short fingerprint of the raw model payload for audit; never the payload
 */
public record ModelResult(Status status, List<CandidateElement> elements, long sourceRevision,
                          String failureCode, String rawOutputHash) {

    public enum Status { SUCCEEDED, FAILED, TIMED_OUT, PROVIDER_DISABLED, STRUCTURE_ERROR }

    public ModelResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(elements, "elements");
        if (sourceRevision < 0) {
            throw new IllegalArgumentException("sourceRevision must be non-negative");
        }
        if (status == Status.SUCCEEDED) {
            if (failureCode != null) {
                throw new IllegalArgumentException("success must not carry a failure code");
            }
        } else {
            if (failureCode == null || failureCode.isBlank()) {
                throw new IllegalArgumentException("failure or timeout must carry a failure code");
            }
        }
    }

    public boolean succeeded() {
        return status == Status.SUCCEEDED;
    }

    public boolean terminal() {
        return status != Status.SUCCEEDED;
    }

    /**
     * One candidate element the model returned. Empty value is legal — the field stays pending.
     *
     * @param code   stable template field key
     * @param value  model-extracted value, or empty string when the field has no evidence
     * @param source where this value came from; INPUT carries optional Utf-16 offsets into factText
     */
    public record CandidateElement(String code, String value, Source source) {

        /**
         * Where the candidate value originated. {@code kind} is required; the Utf-16 offsets
         * are optional and only meaningful for {@link Kind#INPUT} — they identify the span
         * inside the saved fact text the model read from. Offsets are left-closed, right-open,
         * zero-based (SPEC-03 / API contract §2).
         */
        public record Source(Kind kind, Integer startUtf16, Integer endUtf16) {

            public enum Kind { INPUT, MANUAL, UNKNOWN }

            public Source {
                Objects.requireNonNull(kind, "kind");
                if (startUtf16 != null && startUtf16 < 0) {
                    throw new IllegalArgumentException("startUtf16 must be non-negative");
                }
                if (endUtf16 != null && endUtf16 < 0) {
                    throw new IllegalArgumentException("endUtf16 must be non-negative");
                }
                if (startUtf16 != null && endUtf16 != null && startUtf16 > endUtf16) {
                    throw new IllegalArgumentException("startUtf16 must be <= endUtf16");
                }
                // Manual/UNKNOWN must not claim source positions — they did not come from fact text.
                if (kind != Kind.INPUT && (startUtf16 != null || endUtf16 != null)) {
                    throw new IllegalArgumentException("only INPUT sources carry positions");
                }
            }

            public static Source input(Integer startUtf16, Integer endUtf16) {
                return new Source(Kind.INPUT, startUtf16, endUtf16);
            }

            public static Source manual() {
                return new Source(Kind.MANUAL, null, null);
            }

            public static Source unknown() {
                return new Source(Kind.UNKNOWN, null, null);
            }
        }

        public CandidateElement {
            Objects.requireNonNull(code, "code");
            if (code.isBlank()) {
                throw new IllegalArgumentException("code must not be blank");
            }
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(value, "value must not be null — use empty string for missing");
        }
    }

    /**
     * Minimal success factory. Callers provide only what they know; the caller is still
     * responsible for verifying sourceRevision against the current version before accepting.
     */
    public static ModelResult success(List<CandidateElement> elements, long sourceRevision) {
        return new ModelResult(Status.SUCCEEDED, List.copyOf(elements), sourceRevision, null, null);
    }

    public static ModelResult failed(String failureCode, long sourceRevision) {
        Objects.requireNonNull(failureCode, "failureCode");
        return new ModelResult(Status.FAILED, List.of(), sourceRevision, failureCode, null);
    }

    public static ModelResult timedOut(long sourceRevision) {
        return new ModelResult(Status.TIMED_OUT, List.of(), sourceRevision, "MODEL_TIMEOUT", null);
    }

    public static ModelResult providerDisabled(long sourceRevision) {
        return new ModelResult(Status.PROVIDER_DISABLED, List.of(), sourceRevision, "PROVIDER_DISABLED", null);
    }

    public static ModelResult structureError(String failureCode, long sourceRevision) {
        return new ModelResult(Status.STRUCTURE_ERROR, List.of(), sourceRevision, failureCode, null);
    }
}

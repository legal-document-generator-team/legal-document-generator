package com.cceased.legaldocuments.generation;

/**
 * Lifecycle of one extraction or generation task (SPEC-05 / AC05).
 *
 * <p>State graph:</p>
 * <pre>
 *   QUEUED → RUNNING → SUCCEEDED
 *                    → FAILED
 *                    → TIMED_OUT
 *                    → PROVIDER_DISABLED
 *                    → STRUCTURE_ERROR
 * </pre>
 *
 * <p>A terminal state never goes backwards. Late-arriving results must not unblock a failure.</p>
 */
public enum GenerationTaskState {
    QUEUED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    TIMED_OUT,
    PROVIDER_DISABLED,
    STRUCTURE_ERROR;

    public boolean terminal() {
        return switch (this) {
            case SUCCEEDED, FAILED, TIMED_OUT, PROVIDER_DISABLED, STRUCTURE_ERROR -> true;
            case QUEUED, RUNNING -> false;
        };
    }

    public boolean active() {
        return this == QUEUED || this == RUNNING;
    }

    /**
     * Can a retry be issued from this state? Only from failures the user is expected to retry.
     * Provider-disable and structure-error retries do not make sense without external resolution.
     */
    public boolean retryable() {
        return this == FAILED || this == TIMED_OUT;
    }
}

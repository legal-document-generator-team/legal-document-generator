package com.cceased.legaldocuments.document;

/**
 * A safe, contract-aligned failure for document/review commands. Messages never contain
 * document content, credentials or other accounts' data. HTTP mapping (status/code) belongs
 * to the route layer, which stays denied until the integration task enables it.
 */
public final class DocumentCommandException extends RuntimeException {
    public enum Code {
        INVALID_REQUEST,
        IDEMPOTENCY_KEY_REQUIRED,
        IDEMPOTENCY_KEY_REUSED,
        UNAUTHENTICATED,
        NOT_FOUND,
        ACTION_FORBIDDEN,
        REVISION_CONFLICT,
        ILLEGAL_STATE,
        ACTIVE_TASK_EXISTS,
        VALIDATION_FAILED,
        TEMPLATE_NOT_APPLICABLE,
        REJECTION_REASON_REQUIRED,
        REVIEWER_INELIGIBLE,
        SERVICE_UNAVAILABLE,
        INTERNAL_ERROR
    }

    private final Code code;

    public DocumentCommandException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }

    @Override
    public String toString() {
        return "DocumentCommandException[code=" + code + ", message=redacted]";
    }
}

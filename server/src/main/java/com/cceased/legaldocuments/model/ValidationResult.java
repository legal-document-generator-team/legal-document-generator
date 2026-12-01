package com.cceased.legaldocuments.model;

import java.util.List;
import java.util.Objects;

/**
 * Outcome of one {@link RuleChecker} run. Immutable.
 *
 * @param valid      true when no issue was found at the time of the check
 * @param issues     empty when valid; otherwise a stable ordered list of blocking issues
 * @param revision   the document revision this check was bound to; callers must re-check after edit
 */
public record ValidationResult(boolean valid, List<Issue> issues, long revision) {

    public ValidationResult {
        Objects.requireNonNull(issues, "issues");
        issues = List.copyOf(issues);
        if (revision < 0) {
            throw new IllegalArgumentException("revision must be non-negative");
        }
        if (valid && !issues.isEmpty()) {
            throw new IllegalArgumentException("valid result must carry no issues");
        }
        if (!valid && issues.isEmpty()) {
            throw new IllegalArgumentException("invalid result must carry at least one issue");
        }
    }

    /**
     * @param code       safe machine-readable code ("MISSING" / "CONFLICT" / ...)
     * @param fieldCode  the template field this issue references; null when not field-specific
     * @param message    human-readable description for the caller's UI (safe to show)
     */
    public record Issue(String code, String fieldCode, String message) {
        public Issue {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(message, "message");
            if (code.isBlank()) throw new IllegalArgumentException("code must not be blank");
            if (message.isBlank()) throw new IllegalArgumentException("message must not be blank");
        }
    }
}

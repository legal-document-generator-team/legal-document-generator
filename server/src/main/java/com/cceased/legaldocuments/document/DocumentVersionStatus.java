package com.cceased.legaldocuments.document;

/**
 * Version lifecycle from SPEC-02/07/08 and the API contract. D01 keeps terminal versions
 * read-only; any change must derive a new version (T12 full scope, not this first slice).
 */
public enum DocumentVersionStatus {
    DRAFT,
    CONFIRMED,
    PENDING_REVIEW,
    APPROVED,
    REJECTED;

    /** Terminal versions are immutable; a later revision flow derives a new DRAFT. */
    public boolean terminal() {
        return this == APPROVED || this == REJECTED;
    }

    /** D01 draft content may only be changed while DRAFT or after a confirmation is invalidated. */
    public boolean editable() {
        return this == DRAFT || this == CONFIRMED;
    }
}

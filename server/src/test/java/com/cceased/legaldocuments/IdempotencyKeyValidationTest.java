package com.cceased.legaldocuments;

import com.cceased.legaldocuments.common.IdempotencyKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdempotencyKeyValidationTest {
    @Test
    void acceptsOnlyOneTo128VisibleAsciiCharacters() {
        assertTrue(IdempotencyKey.isValid("!"));
        assertTrue(IdempotencyKey.isValid("~".repeat(128)));
        assertTrue(IdempotencyKey.isValid("Ab9-_/"));
        assertFalse(IdempotencyKey.isValid(null));
        assertFalse(IdempotencyKey.isValid(""));
        assertFalse(IdempotencyKey.isValid(" "));
        assertFalse(IdempotencyKey.isValid("x".repeat(129)));
        assertFalse(IdempotencyKey.isValid("a\nb"));
        assertFalse(IdempotencyKey.isValid("中"));
    }
}

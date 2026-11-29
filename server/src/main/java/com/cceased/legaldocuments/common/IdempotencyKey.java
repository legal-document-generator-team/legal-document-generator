package com.cceased.legaldocuments.common;

/** Format check only; task identity and durable deduplication are separate responsibilities. */
public final class IdempotencyKey {
    private IdempotencyKey() {
    }

    public static boolean isValid(String value) {
        if (value == null || value.isEmpty() || value.length() > 128) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character < '!' || character > '~') {
                return false;
            }
        }
        return true;
    }
}

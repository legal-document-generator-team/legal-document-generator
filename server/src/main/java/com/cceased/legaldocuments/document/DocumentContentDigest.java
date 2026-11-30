package com.cceased.legaldocuments.document;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import tools.jackson.databind.node.ArrayNode;

/**
 * Deterministic SHA-256 of a confirmed snapshot's stored content, used as a non-reversible
 * integrity marker. It is not a substitute for the snapshot row and never includes secrets.
 */
final class DocumentContentDigest {
    private static final String NULL_MARKER = "\u0000null";

    private DocumentContentDigest() {
    }

    static String compute(UUID templateVersionId, String factText, ArrayNode elements, String manualBody) {
        StringBuilder value = new StringBuilder();
        value.append(templateVersionId).append('\n');
        append(value, factText);
        append(value, elements == null ? null : elements.toString());
        append(value, manualBody);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Content digest unavailable");
        }
    }

    private static void append(StringBuilder value, String field) {
        if (field == null) {
            value.append(NULL_MARKER);
        } else {
            value.append('\u0001').append(field.length()).append(':').append(field);
        }
        value.append('\n');
    }
}

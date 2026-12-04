package com.cceased.legaldocuments.document;

import java.util.Objects;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

import static com.cceased.legaldocuments.document.DraftPatchMerger.FieldUpdate;

/**
 * Validates the PATCH body shape before the transactional save (SPEC-02 / AC02).
 * It distinguishes absent fields, explicit null and real values, rejects unknown properties,
 * and never merges or persists anything itself. Business-state checks happen inside the
 * save transaction so a stale or unauthorized request cannot change stored content.
 */
public final class DraftPatchParser {
    private static final Set<String> PROPERTIES = Set.of("expectedRevision", "factText", "elements", "manualBody", "draftSections", "draftSnapshotId");
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    public record ParsedPatch(long expectedRevision, DraftPatchMerger.DraftPatch patch,
                              java.util.UUID draftSnapshotId, tools.jackson.databind.node.ObjectNode draftSections) {
        public ParsedPatch(long expectedRevision, DraftPatchMerger.DraftPatch patch) {
            this(expectedRevision, patch, null, null);
        }

        public ParsedPatch {
            Objects.requireNonNull(patch, "patch");
        }

        @Override
        public String toString() {
            return "ParsedPatch[expectedRevision=" + expectedRevision + ", patch=redacted]";
        }
    }

    private DraftPatchParser() {
    }

    public static ParsedPatch parse(String json) {
        if (json == null) {
            throw invalid();
        }
        final JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JacksonException ex) {
            throw invalid();
        }
        return parse(root);
    }

    public static ParsedPatch parse(JsonNode root) {
        if (root == null || !root.isObject() || !PROPERTIES.containsAll(root.propertyNames())) {
            throw invalid();
        }
        JsonNode revision = root.get("expectedRevision");
        if (revision == null || !revision.isIntegralNumber() || !revision.canConvertToLong()
                || revision.longValue() < 0) {
            throw invalid();
        }

        boolean present = false;
        FieldUpdate<String> factText = FieldUpdate.absent();
        if (root.has("factText")) {
            factText = stringUpdate(root.get("factText"));
            present = true;
        }
        FieldUpdate<ArrayNode> elements = FieldUpdate.absent();
        if (root.has("elements")) {
            JsonNode node = root.get("elements");
            if (node == null || node.isNull()) {
                elements = FieldUpdate.set(null);
            } else if (node.isArray()) {
                elements = FieldUpdate.set((ArrayNode) node);
            } else {
                throw invalid();
            }
            present = true;
        }
        FieldUpdate<String> manualBody = FieldUpdate.absent();
        if (root.has("manualBody")) {
            manualBody = stringUpdate(root.get("manualBody"));
            present = true;
        }
        if (root.has("draftSections") || root.has("draftSnapshotId")) {
            if (present || !(root.path("draftSections") instanceof tools.jackson.databind.node.ObjectNode sections)
                    || sections.isEmpty()) throw invalid();
            return new ParsedPatch(revision.longValue(), new DraftPatchMerger.DraftPatch(factText, elements, manualBody),
                    D01Http.uuid(root, "draftSnapshotId"), sections);
        }
        if (!present) throw invalid();
        return new ParsedPatch(revision.longValue(), new DraftPatchMerger.DraftPatch(factText, elements, manualBody));
    }

    private static FieldUpdate<String> stringUpdate(JsonNode node) {
        if (node == null || node.isNull()) {
            return FieldUpdate.set(null);
        }
        if (!node.isString()) {
            throw invalid();
        }
        return FieldUpdate.set(node.stringValue());
    }

    private static DocumentCommandException invalid() {
        return new DocumentCommandException(DocumentCommandException.Code.INVALID_REQUEST, "Invalid request");
    }
}

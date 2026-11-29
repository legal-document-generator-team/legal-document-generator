package com.cceased.legaldocuments.document;

import java.util.Objects;
import tools.jackson.databind.node.ArrayNode;

/**
 * Pure PATCH merge only. The caller must require at least one permitted field and validate
 * field shape, whether null is permitted, and whether manualBody is allowed for the version.
 * Within the database transaction it must also recheck the current session, permissions,
 * revision and state, and invalidate an existing confirmation when contentChanged is true.
 * No authorization, persistence, revision or state transition is performed here.
 */
public final class DraftPatchMerger {
    public record FieldUpdate<T>(boolean present, T value) {
        public FieldUpdate {
            if (!present && value != null) {
                throw new IllegalArgumentException("An absent update cannot contain a value");
            }
        }

        public static <T> FieldUpdate<T> absent() {
            return new FieldUpdate<>(false, null);
        }

        /** A null value is distinct from an absent update; the caller decides whether it is valid. */
        public static <T> FieldUpdate<T> set(T value) {
            return new FieldUpdate<>(true, value);
        }

        @Override
        public String toString() {
            return "FieldUpdate[present=" + present + ", value=redacted]";
        }
    }

    /** ArrayNode matches the API's elements array; all access returns a deep copy. */
    public record DraftContent(String factText, ArrayNode elements, String manualBody) {
        public DraftContent {
            elements = copy(elements);
        }

        @Override
        public ArrayNode elements() {
            return copy(elements);
        }

        @Override
        public String toString() {
            return "DraftContent[redacted]";
        }
    }

    public record DraftPatch(FieldUpdate<String> factText, FieldUpdate<ArrayNode> elements,
                             FieldUpdate<String> manualBody) {
        public DraftPatch {
            Objects.requireNonNull(factText, "factText update");
            Objects.requireNonNull(elements, "elements update");
            Objects.requireNonNull(manualBody, "manualBody update");
            elements = copyUpdate(elements);
        }

        @Override
        public FieldUpdate<ArrayNode> elements() {
            return copyUpdate(elements);
        }

        @Override
        public String toString() {
            return "DraftPatch[redacted]";
        }
    }

    public record MergeResult(DraftContent draft, boolean contentChanged) {
        public MergeResult {
            Objects.requireNonNull(draft, "draft");
        }

        @Override
        public String toString() {
            return "MergeResult[contentChanged=" + contentChanged + ", draft=redacted]";
        }
    }

    public MergeResult merge(DraftContent current, DraftPatch patch) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(patch, "patch");

        String factText = patch.factText().present() ? patch.factText().value() : current.factText();
        FieldUpdate<ArrayNode> elementsUpdate = patch.elements();
        ArrayNode oldElements = current.elements();
        ArrayNode elements = elementsUpdate.present() ? elementsUpdate.value() : oldElements;
        String manualBody = patch.manualBody().present() ? patch.manualBody().value() : current.manualBody();

        boolean changed = !Objects.equals(current.factText(), factText)
                || !Objects.equals(oldElements, elements)
                || !Objects.equals(current.manualBody(), manualBody);
        return new MergeResult(new DraftContent(factText, elements, manualBody), changed);
    }

    private static ArrayNode copy(ArrayNode elements) {
        return elements == null ? null : elements.deepCopy();
    }

    private static FieldUpdate<ArrayNode> copyUpdate(FieldUpdate<ArrayNode> update) {
        return update.present() ? FieldUpdate.set(copy(update.value())) : FieldUpdate.absent();
    }
}

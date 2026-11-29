package com.cceased.legaldocuments.document;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static com.cceased.legaldocuments.document.DraftPatchMerger.*;
import static org.junit.jupiter.api.Assertions.*;

class DraftPatchMergerTest {
    private final DraftPatchMerger merger = new DraftPatchMerger();

    @Test
    void omittedFieldsRetainTheirValuesAndDoNotCountAsAChange() {
        var old = new DraftContent("fictional facts", array("[{\"fixture\":\"A\"}]"), "fictional body");
        var result = merger.merge(old, new DraftPatch(FieldUpdate.absent(), FieldUpdate.absent(), FieldUpdate.absent()));
        assertEquals("fictional facts", result.draft().factText());
        assertEquals(array("[{\"fixture\":\"A\"}]"), result.draft().elements());
        assertEquals("fictional body", result.draft().manualBody());
        assertFalse(result.contentChanged());
    }

    @Test
    void explicitNullIsDistinguishedFromOmissionAndCanRepresentAClear() {
        var old = new DraftContent("fictional facts", array("[{\"fixture\":\"A\"}]"), "fictional body");
        var result = merger.merge(old, new DraftPatch(FieldUpdate.set(null), FieldUpdate.set(null), FieldUpdate.set(null)));
        assertNull(result.draft().factText());
        assertNull(result.draft().elements());
        assertNull(result.draft().manualBody());
        assertTrue(result.contentChanged());

        var nullValues = new DraftContent(null, null, null);
        var unchanged = merger.merge(nullValues, new DraftPatch(FieldUpdate.set(null), FieldUpdate.set(null), FieldUpdate.set(null)));
        assertFalse(unchanged.contentChanged());
    }

    @Test
    void elementsReplaceTheWholeCollectionInsteadOfMergingItems() {
        var old = new DraftContent("facts", array("[{\"fixture\":\"old-1\"},{\"fixture\":\"old-2\"}]"), "body");
        var replacement = array("[{\"fixture\":\"new\"}]");
        var result = merger.merge(old, new DraftPatch(FieldUpdate.absent(), FieldUpdate.set(replacement), FieldUpdate.absent()));
        assertEquals(array("[{\"fixture\":\"new\"}]"), result.draft().elements());
        assertEquals(array("[{\"fixture\":\"old-1\"},{\"fixture\":\"old-2\"}]"), old.elements());
        assertTrue(result.contentChanged());
    }

    @Test
    void changedFlagDependsOnContentRatherThanFieldPresence() {
        var old = new DraftContent("facts", array("[{\"fixture\":\"same\"}]"), "body");
        var same = new DraftPatch(FieldUpdate.set("facts"), FieldUpdate.set(array("[{\"fixture\":\"same\"}]")), FieldUpdate.set("body"));
        assertFalse(merger.merge(old, same).contentChanged());
        assertTrue(merger.merge(old, new DraftPatch(FieldUpdate.set("changed"), FieldUpdate.absent(), FieldUpdate.absent())).contentChanged());
        assertTrue(merger.merge(old, new DraftPatch(FieldUpdate.absent(), FieldUpdate.set(array("[]")), FieldUpdate.absent())).contentChanged());
        assertTrue(merger.merge(old, new DraftPatch(FieldUpdate.absent(), FieldUpdate.absent(), FieldUpdate.set("changed"))).contentChanged());
    }

    @Test
    void nestedMutableElementsCannotChangeSnapshotsThroughInputsOrGetters() {
        var originalArray = array("[{\"fixture\":{\"nested\":[\"old\"]}}]");
        var old = new DraftContent("facts", originalArray, "body");
        originalArray.removeAll();
        assertEquals(array("[{\"fixture\":{\"nested\":[\"old\"]}}]"), old.elements());

        var patchArray = array("[{\"fixture\":{\"nested\":[\"new\"]}}]");
        var patch = new DraftPatch(FieldUpdate.absent(), FieldUpdate.set(patchArray), FieldUpdate.absent());
        patchArray.removeAll();
        patch.elements().value().removeAll();

        var result = merger.merge(old, patch);
        ((ObjectNode) result.draft().elements().get(0)).put("unrelated", "changed");
        old.elements().removeAll();
        assertEquals(array("[{\"fixture\":{\"nested\":[\"new\"]}}]"), result.draft().elements());
        assertEquals(array("[{\"fixture\":{\"nested\":[\"old\"]}}]"), old.elements());
    }

    @Test
    void textAndElementsAreNotExposedByDefaultToString() {
        var draft = new DraftContent("secret-fixture-facts", array("[{\"fixture\":\"secret-fixture-element\"}]"), "secret-fixture-body");
        var patch = new DraftPatch(FieldUpdate.set("secret-fixture-edit"), FieldUpdate.absent(), FieldUpdate.absent());
        assertFalse(draft.toString().contains("secret-fixture"));
        assertFalse(patch.toString().contains("secret-fixture"));
        assertFalse(merger.merge(draft, patch).toString().contains("secret-fixture"));
    }

    private static ArrayNode array(String json) {
        return (ArrayNode) JsonMapper.builder().build().readTree(json);
    }
}

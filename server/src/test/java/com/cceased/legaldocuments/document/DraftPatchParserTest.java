package com.cceased.legaldocuments.document;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DraftPatchParserTest {
    @Test
    void omittedFieldsStayAbsentAndExplicitNullIsAPresentClear() {
        var parsed = DraftPatchParser.parse("{\"expectedRevision\":3,\"factText\":\"fictional facts\"}");
        assertEquals(3, parsed.expectedRevision());
        assertTrue(parsed.patch().factText().present());
        assertFalse(parsed.patch().elements().present());
        assertFalse(parsed.patch().manualBody().present());

        var cleared = DraftPatchParser.parse(
                "{\"expectedRevision\":4,\"factText\":null,\"elements\":null,\"manualBody\":null}");
        assertTrue(cleared.patch().factText().present());
        assertNull(cleared.patch().factText().value());
        assertTrue(cleared.patch().elements().present());
        assertNull(cleared.patch().elements().value());
        assertTrue(cleared.patch().manualBody().present());
        assertNull(cleared.patch().manualBody().value());
    }

    @Test
    void elementsAreAnArrayValueNotAMergedObject() {
        var parsed = DraftPatchParser.parse(
                "{\"expectedRevision\":0,\"elements\":[{\"code\":\"fictional_field\",\"value\":\"fixture\"}]}");
        assertTrue(parsed.patch().elements().present());
        assertEquals(1, parsed.patch().elements().value().size());
    }

    @Test
    void unknownMissingEmptyAndMisshapedFieldsAreRejected() {
        assertCode(DocumentCommandException.Code.INVALID_REQUEST,
                "{\"expectedRevision\":0,\"unknown\":\"x\"}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "{\"expectedRevision\":0}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "{}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "{\"factText\":\"x\"}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "{\"expectedRevision\":-1,\"factText\":\"x\"}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "{\"expectedRevision\":1.5,\"factText\":\"x\"}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "{\"expectedRevision\":0,\"factText\":7}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "{\"expectedRevision\":0,\"elements\":{}}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "{\"expectedRevision\":0,\"manualBody\":[]}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST,
                "{\"expectedRevision\":0,\"factText\":\"a\",\"factText\":\"b\"}");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "not-json");
        assertCode(DocumentCommandException.Code.INVALID_REQUEST, "[]");
    }

    private static void assertCode(DocumentCommandException.Code expected, String json) {
        var exception = assertThrows(DocumentCommandException.class, () -> DraftPatchParser.parse(json));
        assertEquals(expected, exception.code());
    }
}

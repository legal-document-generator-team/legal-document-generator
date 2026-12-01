package com.cceased.legaldocuments.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelStructureValidatorTest {

    private ModelStructureValidator validator;

    @BeforeEach
    void setUp() {
        validator = new ModelStructureValidator(new ObjectMapper());
    }

    @Test
    void parsesBareArray() {
        String json = "[{\"code\":\"a\",\"value\":\"1\",\"source\":{\"kind\":\"INPUT\",\"startUtf16\":0,\"endUtf16\":2}}]";
        var outcome = validator.validate(json, "ab");
        assertInstanceOf(ModelStructureValidator.Elements.class, outcome);
        ModelStructureValidator.Elements ok = (ModelStructureValidator.Elements) outcome;
        assertEquals(1, ok.list().size());
        assertEquals("a", ok.list().get(0).code());
        assertEquals("1", ok.list().get(0).value());
        assertEquals(ModelResult.CandidateElement.Source.Kind.INPUT,
                ok.list().get(0).source().kind());
        assertEquals(0, ok.list().get(0).source().startUtf16());
        assertEquals(2, ok.list().get(0).source().endUtf16());
    }

    @Test
    void parsesObjectWithElementsArray() {
        String json = "{\"elements\":[{\"code\":\"x\",\"value\":\"y\"}]}";
        var outcome = validator.validate(json, null);
        assertInstanceOf(ModelStructureValidator.Elements.class, outcome);
        assertEquals(1, ((ModelStructureValidator.Elements) outcome).list().size());
    }

    @Test
    void sourceIsOptionalDefaultsToUnknown() {
        String json = "[{\"code\":\"a\",\"value\":\"1\"}]";
        var outcome = validator.validate(json, null);
        assertInstanceOf(ModelStructureValidator.Elements.class, outcome);
        ModelResult.CandidateElement.Source src =
                ((ModelStructureValidator.Elements) outcome).list().get(0).source();
        assertEquals(ModelResult.CandidateElement.Source.Kind.UNKNOWN, src.kind());
    }

    @Test
    void valueIsOptionalDefaultsToEmpty() {
        String json = "[{\"code\":\"a\"}]";
        var outcome = validator.validate(json, null);
        assertInstanceOf(ModelStructureValidator.Elements.class, outcome);
        assertEquals("", ((ModelStructureValidator.Elements) outcome).list().get(0).value());
    }

    // --- Empty / null / non-JSON payloads ---

    @Test
    void nullPayloadRejected() {
        var outcome = validator.validate(null, null);
        assertFalse(outcome instanceof ModelStructureValidator.Elements);
        assertEquals("EMPTY_MODEL_OUTPUT", ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void blankPayloadRejected() {
        var outcome = validator.validate("   ", null);
        assertEquals("EMPTY_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void nonJsonPayloadRejected() {
        var outcome = validator.validate("not even json", null);
        assertEquals("INVALID_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    // --- Structural anomalies ---

    @Test
    void topLevelObjectWithoutElementsRejected() {
        var outcome = validator.validate("{\"foo\":\"bar\"}", null);
        assertEquals("INVALID_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void nonElementObjectInArrayRejected() {
        // Array contains a string, not an object.
        var outcome = validator.validate("[\"just a string\"]", null);
        assertEquals("INVALID_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void nullElementInArrayRejected() {
        var outcome = validator.validate("[null]", null);
        assertEquals("INVALID_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void missingCodeRejected() {
        var outcome = validator.validate("[{\"value\":\"v\"}]", null);
        assertEquals("INVALID_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void blankCodeRejected() {
        var outcome = validator.validate("[{\"code\":\"\",\"value\":\"v\"}]", null);
        assertEquals("INVALID_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void codeNotStringRejected() {
        var outcome = validator.validate("[{\"code\":123,\"value\":\"v\"}]", null);
        assertEquals("INVALID_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void invalidSourceKindRejected() {
        var outcome = validator.validate(
                "[{\"code\":\"a\",\"value\":\"1\",\"source\":{\"kind\":\"WEIRD\"}}]", null);
        assertEquals("INVALID_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void sourceNotObjectRejected() {
        var outcome = validator.validate(
                "[{\"code\":\"a\",\"value\":\"1\",\"source\":\"a string\"}]", null);
        assertEquals("INVALID_MODEL_OUTPUT",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    // --- Utf-16 offset sanity against fact text ---

    @Test
    void offsetsBeyondFactTextRejected() {
        String fact = "hello"; // 5 chars
        String json = "[{\"code\":\"a\",\"value\":\"1\",\"source\":{\"kind\":\"INPUT\",\"startUtf16\":0,\"endUtf16\":99}}]";
        var outcome = validator.validate(json, fact);
        assertEquals("SOURCE_POSITION_OUT_OF_RANGE",
                ((ModelStructureValidator.ValidationFailure) outcome).failureCode());
    }

    @Test
    void offsetsWithinFactAccepted() {
        String fact = "hello";
        String json = "[{\"code\":\"a\",\"value\":\"1\",\"source\":{\"kind\":\"INPUT\",\"startUtf16\":2,\"endUtf16\":4}}]";
        var outcome = validator.validate(json, fact);
        assertInstanceOf(ModelStructureValidator.Elements.class, outcome);
    }

    @Test
    void manualSourceMustNotCarryOffsets() {
        String json = "[{\"code\":\"a\",\"value\":\"1\",\"source\":{\"kind\":\"MANUAL\",\"startUtf16\":0}}]";
        var outcome = validator.validate(json, null);
        // Rejected by Source record invariant.
        assertTrue(outcome instanceof ModelStructureValidator.ValidationFailure);
    }

    // --- Edge: empty array is valid ---

    @Test
    void emptyArrayIsValid() {
        var outcome = validator.validate("[]", null);
        assertInstanceOf(ModelStructureValidator.Elements.class, outcome);
        assertTrue(((ModelStructureValidator.Elements) outcome).list().isEmpty());
    }

    @Test
    void emptyObjectElementsArrayIsValid() {
        var outcome = validator.validate("{\"elements\":[]}", null);
        assertInstanceOf(ModelStructureValidator.Elements.class, outcome);
    }

    @Test
    void acceptsManyElements() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 50; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"code\":\"k").append(i).append("\",\"value\":\"v").append(i).append("\"}");
        }
        sb.append(']');
        var outcome = validator.validate(sb.toString(), null);
        assertInstanceOf(ModelStructureValidator.Elements.class, outcome);
        assertEquals(50, ((ModelStructureValidator.Elements) outcome).list().size());
    }
}

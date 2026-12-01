package com.cceased.legaldocuments.model;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelResultTest {

    @Test
    void successCarriesNoFailureCode() {
        ModelResult r = ModelResult.success(List.of(
                ModelAdapter.candidate("a", "1")), 7);
        assertTrue(r.succeeded());
        assertTrue(r.elements().size() == 1);
        assertEquals(7, r.sourceRevision());
        assertEquals(null, r.failureCode());
        assertFalse(r.terminal());
    }

    @Test
    void successRejectsFailureCode() {
        assertThrows(IllegalArgumentException.class, () -> new ModelResult(
                ModelResult.Status.SUCCEEDED, List.of(), 0, "bad-code", null));
    }

    @Test
    void failureAndTimeoutAlwaysCarryFailureCode() {
        ModelResult failed = ModelResult.failed("PROVIDER_ERROR", 3);
        assertFalse(failed.succeeded());
        assertTrue(failed.terminal());
        assertEquals("PROVIDER_ERROR", failed.failureCode());
        assertTrue(failed.elements().isEmpty());

        ModelResult timeout = ModelResult.timedOut(9);
        assertEquals("MODEL_TIMEOUT", timeout.failureCode());
        assertEquals(9, timeout.sourceRevision());
    }

    @Test
    void disabledProviderProducesNoFakeSuccess() {
        ModelResult r = ModelResult.providerDisabled(0);
        assertTrue(r.terminal());
        assertEquals("PROVIDER_DISABLED", r.failureCode());
        assertTrue(r.elements().isEmpty());
    }

    @Test
    void structureErrorRejectsMalformedModelOutput() {
        ModelResult r = ModelResult.structureError("INVALID_MODEL_OUTPUT", 1);
        assertEquals(ModelResult.Status.STRUCTURE_ERROR, r.status());
        assertTrue(r.terminal());
    }

    @Test
    void negativeRevisionRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> ModelResult.success(List.of(), -1));
        assertThrows(IllegalArgumentException.class,
                () -> ModelResult.failed("X", -5));
    }

    @Test
    void elementCodeMustNotBeBlank() {
        assertThrows(IllegalArgumentException.class, () ->
                ModelResult.success(List.of(
                        new ModelResult.CandidateElement("", "v",
                                ModelResult.CandidateElement.Source.unknown())), 0));
    }

    @Test
    void elementValueMustNotBeNull() {
        assertThrows(NullPointerException.class, () ->
                ModelResult.success(List.of(
                        new ModelResult.CandidateElement("code", null,
                                ModelResult.CandidateElement.Source.unknown())), 0));
    }
}


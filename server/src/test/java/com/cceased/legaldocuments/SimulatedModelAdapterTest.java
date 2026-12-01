package com.cceased.legaldocuments;

import com.cceased.legaldocuments.model.ModelAdapter;
import com.cceased.legaldocuments.model.ModelResult;
import com.cceased.legaldocuments.model.SimulatedModelAdapter;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimulatedModelAdapterTest {

    @Test
    void implementsModelAdapterContract() {
        ModelAdapter adapter = new SimulatedModelAdapter();
        assertFalse(adapter.providerEnabled(), "模拟适配器永远不应宣称有真实 provider");

        UUID tplId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        ModelResult result = adapter.extract("事实文本", tplId, 5);
        assertTrue(result.succeeded());
        assertEquals(5, result.sourceRevision());
        assertNotNull(result.elements());
        assertTrue(result.elements().size() > 0, "成功场景应提供模拟候选要素");
    }

    @Test
    void successScenarioReturnsRecognisableSimulatedElements() {
        var adapter = new SimulatedModelAdapter();
        UUID tplId = UUID.randomUUID();
        ModelResult result = adapter.extract("任何事实", tplId, 0,
                SimulatedModelAdapter.Scenario.SIMULATED_SUCCESS);
        assertTrue(result.succeeded());
        List<String> codes = result.elements().stream()
                .map(ModelResult.CandidateElement::code).toList();
        assertTrue(codes.contains("plaintiff_name"));
        assertTrue(codes.contains("defendant_name"));
        assertTrue(codes.contains("claim_amount"));
    }

    @Test
    void failureScenarioReturnsNoFakeSuccess() {
        var adapter = new SimulatedModelAdapter();
        UUID tplId = UUID.randomUUID();
        ModelResult failed = adapter.extract("x", tplId, 1,
                SimulatedModelAdapter.Scenario.SIMULATED_PROVIDER_FAILURE);
        assertEquals(ModelResult.Status.FAILED, failed.status());
        assertNull(failed.elements().isEmpty() ? null : "elements must be empty on failure",
                "placeholder");
        assertTrue(failed.elements().isEmpty());
        assertNotNull(failed.failureCode());
        assertFalse(failed.succeeded());
        assertTrue(failed.terminal());

        ModelResult timeout = adapter.extract("x", tplId, 1,
                SimulatedModelAdapter.Scenario.SIMULATED_TIMEOUT);
        assertEquals(ModelResult.Status.TIMED_OUT, timeout.status());
        assertEquals("MODEL_TIMEOUT", timeout.failureCode());
        assertTrue(timeout.elements().isEmpty());
    }

    @Test
    void structureErrorScenarioDoesNotFakeSuccess() {
        var adapter = new SimulatedModelAdapter();
        UUID tplId = UUID.randomUUID();
        ModelResult bad = adapter.extract("x", tplId, 2,
                SimulatedModelAdapter.Scenario.SIMULATED_STRUCTURE_ERROR);
        assertEquals(ModelResult.Status.STRUCTURE_ERROR, bad.status());
        assertTrue(bad.terminal());
    }

    @Test
    void nullScenarioDefaultsToSuccess() {
        var adapter = new SimulatedModelAdapter();
        UUID tplId = UUID.randomUUID();
        ModelResult result = adapter.extract("fact", tplId, 3, null);
        assertTrue(result.succeeded());
    }

    @Test
    void nullTemplateRejected() {
        var adapter = new SimulatedModelAdapter();
        assertThrows(Exception.class, () -> adapter.extract("fact", null, 0));
    }

    @Test
    void negativeRevisionRejected() {
        var adapter = new SimulatedModelAdapter();
        UUID tplId = UUID.randomUUID();
        assertThrows(Exception.class, () -> adapter.extract("x", tplId, -1));
    }

    // Legacy compatibility: original simulate() tests still pass.
    @Test
    void legacySimulateReturnsExplicitlyTaggedFixture() {
        var result = new SimulatedModelAdapter().simulate(SimulatedModelAdapter.Scenario.SIMULATED_SUCCESS);
        assertEquals(SimulatedModelAdapter.Scenario.SIMULATED_SUCCESS, result.scenario());
        assertTrue(result.fixture().contains("SIMULATED"));
    }

    @Test
    void legacySimulateFailureAndTimeoutProvideNoFixture() {
        var adapter = new SimulatedModelAdapter();
        assertNull(adapter.simulate(SimulatedModelAdapter.Scenario.SIMULATED_PROVIDER_FAILURE).fixture());
        assertNull(adapter.simulate(SimulatedModelAdapter.Scenario.SIMULATED_TIMEOUT).fixture());
        assertThrows(NullPointerException.class, () -> adapter.simulate(null));
    }
}

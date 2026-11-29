package com.cceased.legaldocuments;

import com.cceased.legaldocuments.model.SimulatedModelAdapter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimulatedModelAdapterTest {
    @Test
    void successFixtureIsExplicitlySimulatedAndContainsNoRealDocument() {
        var result = new SimulatedModelAdapter().simulate(SimulatedModelAdapter.Scenario.SIMULATED_SUCCESS);
        assertEquals(SimulatedModelAdapter.Scenario.SIMULATED_SUCCESS, result.scenario());
        assertTrue(result.fixture().contains("SIMULATED"));
    }

    @Test
    void failureAndTimeoutProvideNoDocumentFixture() {
        var adapter = new SimulatedModelAdapter();
        assertNull(adapter.simulate(SimulatedModelAdapter.Scenario.SIMULATED_PROVIDER_FAILURE).fixture());
        assertNull(adapter.simulate(SimulatedModelAdapter.Scenario.SIMULATED_TIMEOUT).fixture());
        assertThrows(NullPointerException.class, () -> adapter.simulate(null));
    }
}

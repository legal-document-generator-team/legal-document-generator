package com.cceased.legaldocuments.generation;

import com.cceased.legaldocuments.model.ModelAdapter;
import com.cceased.legaldocuments.model.ModelResult;
import com.cceased.legaldocuments.model.SimulatedModelAdapter;
import java.util.UUID;

/**
 * Test-only controllable model. Specify the outcome via the constructor and every extract call
 * returns exactly that. Used by GenerationTaskServiceTest to drive terminal model outcomes
 * (provider failure / timeout / disabled / structure error / success) without anonymous
 * subclassing issues.
 */
public final class FakeModelAdapter implements ModelAdapter {

    private final ModelResult fixedResult;

    public FakeModelAdapter(ModelResult fixedResult) {
        this.fixedResult = fixedResult;
    }

    public static FakeModelAdapter success() {
        return new FakeModelAdapter(new SimulatedModelAdapter().extract(
                "fact", UUID.randomUUID(), 0,
                SimulatedModelAdapter.Scenario.SIMULATED_SUCCESS));
    }

    public static FakeModelAdapter failed(String code) {
        return new FakeModelAdapter(ModelResult.failed(code, 0));
    }

    public static FakeModelAdapter timeout() {
        return new FakeModelAdapter(ModelResult.timedOut(0));
    }

    public static FakeModelAdapter disabled() {
        return new FakeModelAdapter(ModelResult.providerDisabled(0));
    }

    public static FakeModelAdapter structureError() {
        return new FakeModelAdapter(ModelResult.structureError("INVALID_MODEL_OUTPUT", 0));
    }

    @Override
    public ModelResult extract(String factText, UUID templateId, long sourceRevision,
                               SimulatedModelAdapter.Scenario scenario) {
        // Honour a null scenario override; caller may request a different behaviour by
        // replacing the whole adapter rather than the Scenario parameter here.
        return fixedResult;
    }

    @Override
    public boolean providerEnabled() {
        return false;
    }
}

package com.cceased.legaldocuments.model;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Explicitly instantiated fixture source for local integration work. It accepts no document
 * content, performs no network access and must not be used as a real model or task result.
 *
 * <p>Implements {@link ModelAdapter} so higher-level components (extraction tasks, validations,
 * generation tasks) can be driven by it without any live provider. Provider is permanently
 * disabled — {@link #providerEnabled()} returns {@code false}.</p>
 */
public final class SimulatedModelAdapter implements ModelAdapter {

    public enum Scenario {
        SIMULATED_SUCCESS, SIMULATED_PROVIDER_FAILURE, SIMULATED_TIMEOUT, SIMULATED_STRUCTURE_ERROR
    }

    /** Legacy convenience retained for component-level test code. */
    public record Simulation(Scenario scenario, String fixture) {
    }

    @Override
    public boolean providerEnabled() {
        return false;
    }

    @Override
    public ModelResult extract(String factText, UUID templateId, long sourceRevision,
                               Scenario scenario) {
        Objects.requireNonNull(templateId, "templateId");
        if (sourceRevision < 0) {
            throw new IllegalArgumentException("sourceRevision must be non-negative");
        }
        // Default scenario for D01 unit work is success but with recognisably simulated elements.
        Scenario chosen = scenario != null ? scenario : Scenario.SIMULATED_SUCCESS;
        return switch (chosen) {
            case SIMULATED_SUCCESS -> ModelResult.success(
                    List.of(
                            ModelAdapter.candidate("plaintiff_name", "张三"),
                            ModelAdapter.candidate("defendant_name", "李四"),
                            ModelAdapter.candidate("claim_amount", "100000")
                    ), sourceRevision);
            case SIMULATED_PROVIDER_FAILURE -> ModelResult.failed("PROVIDER_ERROR", sourceRevision);
            case SIMULATED_TIMEOUT -> ModelResult.timedOut(sourceRevision);
            case SIMULATED_STRUCTURE_ERROR ->
                    ModelResult.structureError("INVALID_MODEL_OUTPUT", sourceRevision);
        };
    }

    /** Convenience used by legacy unit tests; still returns simulated fixture text. */
    public Simulation simulate(Scenario scenario) {
        Objects.requireNonNull(scenario, "scenario");
        return switch (scenario) {
            case SIMULATED_SUCCESS -> new Simulation(scenario, "SIMULATED FIXTURE - NOT A LEGAL DOCUMENT");
            case SIMULATED_PROVIDER_FAILURE, SIMULATED_TIMEOUT, SIMULATED_STRUCTURE_ERROR ->
                    new Simulation(scenario, null);
        };
    }
}

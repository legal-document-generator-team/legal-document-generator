package com.cceased.legaldocuments.model;

import java.util.Objects;

/**
 * Explicitly instantiated fixture source for local integration work. It accepts no document
 * content, performs no network access and must not be used as a real model or task result.
 */
public final class SimulatedModelAdapter {
    public enum Scenario {
        SIMULATED_SUCCESS, SIMULATED_PROVIDER_FAILURE, SIMULATED_TIMEOUT
    }

    public record Simulation(Scenario scenario, String fixture) {
    }

    public Simulation simulate(Scenario scenario) {
        Objects.requireNonNull(scenario, "scenario");
        return switch (scenario) {
            case SIMULATED_SUCCESS -> new Simulation(scenario, "SIMULATED FIXTURE - NOT A LEGAL DOCUMENT");
            case SIMULATED_PROVIDER_FAILURE, SIMULATED_TIMEOUT -> new Simulation(scenario, null);
        };
    }
}

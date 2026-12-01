package com.cceased.legaldocuments.model;

import java.util.List;
import java.util.UUID;

/**
 * Boundary that a model backend must satisfy to participate in D01 extraction / generation.
 *
 * <p>Only an explicit mock adapter (such as {@link SimulatedModelAdapter}) is wired up by default.
 * Real providers require G3 (model account, quota and cost authorization) and are deliberately
 * left disabled. Implementations must never fabricate a success result when the underlying call
 * failed or the model is switched off.</p>
 */
public interface ModelAdapter {

    /**
     * Extract candidate elements from saved text under a template.
     *
     * @param factText        saved facts the model reads (not null, may be blank)
     * @param templateId      template version the elements must conform to (non-null UUID)
     * @param sourceRevision  document revision the text belongs to (non-negative)
     * @param scenario        optional controlled scenario; SIMULATED_* values let tests assert
     *                        failure/timeout paths without a live network call
     */
    ModelResult extract(String factText, UUID templateId, long sourceRevision,
                        SimulatedModelAdapter.Scenario scenario);

    /**
     * Convenience: no scenario override (normal production path).
     */
    default ModelResult extract(String factText, UUID templateId, long sourceRevision) {
        return extract(factText, templateId, sourceRevision, null);
    }

    /** True while a real provider is wired up and callable. */
    boolean providerEnabled();

    /**
     * Helper: builds a success result from a list of code→value pairs with default UNKNOWN source.
     * Callers that know the real source should supply elements directly via
     * {@link ModelResult#success(List, long)}.
     */
    static ModelResult.CandidateElement candidate(String code, String value) {
        return new ModelResult.CandidateElement(code, value, ModelResult.CandidateElement.Source.unknown());
    }

    static List<ModelResult.CandidateElement> candidates(ModelResult.CandidateElement... elements) {
        return List.of(elements);
    }
}

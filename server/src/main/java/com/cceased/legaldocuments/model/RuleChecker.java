package com.cceased.legaldocuments.model;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Spec-driven validation before confirmation or generation (SPEC-04 / AC04).
 *
 * <p>Two things can block a confirmation: a configured-required field that has no value, and
 * two elements under the same key that carry different non-empty values. The checker does not
 * claim to find every legal conflict — it only implements what the template explicitly asks for
 * and what the structural rule catches. Callers must still honour G4 (professional verification).</p>
 *
 * <p>A checker instance is single-use: it is bound to one template and one element snapshot.
 * The returned {@link ValidationResult} carries the revision it validated against so a caller
 * cannot mistake a result from an older revision as current.</p>
 */
public final class RuleChecker {

    private final TemplateConfiguration template;
    private final List<ModelResult.CandidateElement> candidates;
    private final long revision;

    public RuleChecker(TemplateConfiguration template,
                       List<ModelResult.CandidateElement> candidates, long revision) {
        this.template = Objects.requireNonNull(template, "template");
        this.candidates = candidates == null ? List.of() : List.copyOf(candidates);
        if (revision < 0) {
            throw new IllegalArgumentException("revision must be non-negative");
        }
        this.revision = revision;
    }

    /** Run both required-field and same-key-conflict checks. */
    public ValidationResult check() {
        List<ValidationResult.Issue> issues = new ArrayList<>();
        issues.addAll(checkRequiredFields());
        issues.addAll(checkSameKeyConflicts());
        boolean valid = issues.isEmpty();
        return new ValidationResult(valid, issues, revision);
    }

    /**
     * For each {@link Field} marked required in the template, flag an issue when no candidate
     * element carries a non-blank value. The template is the sole source of "required" — we do
     * not invent fields that a lawyer might ordinarily look for.
     */
    private List<ValidationResult.Issue> checkRequiredFields() {
        List<ValidationResult.Issue> missing = new ArrayList<>();
        for (Field field : template.fields()) {
            if (!field.required()) continue;
            String value = findFirstValue(field.key());
            if (value == null || value.isBlank()) {
                missing.add(new ValidationResult.Issue("MISSING", field.key(),
                        "必填字段 " + field.key() + " 没有值"));
            }
        }
        return missing;
    }

    private String findFirstValue(String key) {
        for (ModelResult.CandidateElement element : candidates) {
            if (element.code().equals(key) && !element.value().isBlank()) {
                return element.value();
            }
        }
        return null;
    }

    /**
     * Detect two or more elements with the same code whose non-empty values differ.
     * Two blanks are not a conflict — they both mean "not supplied".
     */
    private List<ValidationResult.Issue> checkSameKeyConflicts() {
        Map<String, String> firstNonBlank = new HashMap<>();
        List<ValidationResult.Issue> conflicts = new ArrayList<>();
        for (ModelResult.CandidateElement element : candidates) {
            if (element.value().isBlank()) continue;
            String prior = firstNonBlank.get(element.code());
            if (prior == null) {
                firstNonBlank.put(element.code(), element.value());
            } else if (!prior.equals(element.value())) {
                // Only flag once per conflicting key to keep issues short.
                boolean already = false;
                for (ValidationResult.Issue existing : conflicts) {
                    if (existing.fieldCode() != null && existing.fieldCode().equals(element.code())) {
                        already = true; break;
                    }
                }
                if (!already) {
                    conflicts.add(new ValidationResult.Issue("CONFLICT", element.code(),
                            "字段 " + element.code() + " 存在矛盾值"));
                }
            }
        }
        return conflicts;
    }
}

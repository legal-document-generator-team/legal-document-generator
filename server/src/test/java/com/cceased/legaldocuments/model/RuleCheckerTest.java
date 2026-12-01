package com.cceased.legaldocuments.model;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleCheckerTest {

    private static TemplateConfiguration makeTemplate(List<TemplateConfiguration.Field> fields) {
        return new TemplateConfiguration("tpl-1", "D01", 1, "虚构来源", "虚构适用范围",
                fields, List.of("事实", "诉求"));
    }

    @Test
    void passesWhenAllRequiredFieldsHaveValues() {
        TemplateConfiguration tpl = makeTemplate(List.of(
                new TemplateConfiguration.Field("plaintiff_name", true),
                new TemplateConfiguration.Field("claim_amount", true),
                new TemplateConfiguration.Field("optional_note", false)
        ));
        var elements = List.of(
                ModelAdapter.candidate("plaintiff_name", "张三"),
                ModelAdapter.candidate("claim_amount", "100000"),
                ModelAdapter.candidate("optional_note", "任何备注")
        );
        ValidationResult result = new RuleChecker(tpl, elements, 42).check();
        assertTrue(result.valid());
        assertTrue(result.issues().isEmpty());
        assertEquals(42, result.revision());
    }

    @Test
    void flagsMissingRequiredField() {
        TemplateConfiguration tpl = makeTemplate(List.of(
                new TemplateConfiguration.Field("plaintiff_name", true),
                new TemplateConfiguration.Field("claim_amount", true)
        ));
        var elements = List.of(ModelAdapter.candidate("plaintiff_name", "张三"));
        ValidationResult result = new RuleChecker(tpl, elements, 7).check();
        assertFalse(result.valid());
        assertEquals(1, result.issues().size());
        ValidationResult.Issue issue = result.issues().get(0);
        assertEquals("MISSING", issue.code());
        assertEquals("claim_amount", issue.fieldCode());
    }

    @Test
    void blankValueCountsAsMissing() {
        TemplateConfiguration tpl = makeTemplate(List.of(
                new TemplateConfiguration.Field("plaintiff_name", true)
        ));
        var elements = List.of(ModelAdapter.candidate("plaintiff_name", ""));
        ValidationResult result = new RuleChecker(tpl, elements, 0).check();
        assertFalse(result.valid());
        assertEquals(1, result.issues().size());
        assertEquals("MISSING", result.issues().get(0).code());
    }

    @Test
    void optionalFieldMayBeAbsent() {
        TemplateConfiguration tpl = makeTemplate(List.of(
                new TemplateConfiguration.Field("plaintiff_name", true),
                new TemplateConfiguration.Field("optional_note", false)
        ));
        var elements = List.of(ModelAdapter.candidate("plaintiff_name", "张三"));
        ValidationResult result = new RuleChecker(tpl, elements, 3).check();
        assertTrue(result.valid());
        assertTrue(result.issues().isEmpty());
    }

    @Test
    void flagsConflictWhenSameKeyCarriesDifferentNonBlankValues() {
        TemplateConfiguration tpl = makeTemplate(List.of(
                new TemplateConfiguration.Field("party", true)
        ));
        var elements = List.of(
                ModelAdapter.candidate("party", "原告A"),
                ModelAdapter.candidate("party", "被告B")
        );
        ValidationResult result = new RuleChecker(tpl, elements, 11).check();
        assertFalse(result.valid());
        long conflictCount = result.issues().stream()
                .filter(i -> "CONFLICT".equals(i.code())).count();
        assertEquals(1, conflictCount);
    }

    @Test
    void twoBlanksForSameKeyAreNotConflicts() {
        TemplateConfiguration tpl = makeTemplate(List.of(
                new TemplateConfiguration.Field("party", false)
        ));
        var elements = List.of(
                ModelAdapter.candidate("party", ""),
                ModelAdapter.candidate("party", "")
        );
        ValidationResult result = new RuleChecker(tpl, elements, 5).check();
        // Blank also means missing-if-required, but optional + two blanks = valid.
        assertTrue(result.valid());
    }

    @Test
    void revisionBindingPreserved() {
        TemplateConfiguration tpl = makeTemplate(List.of(
                new TemplateConfiguration.Field("a", true)
        ));
        ValidationResult r1 = new RuleChecker(tpl, List.of(), 99).check();
        assertEquals(99, r1.revision());
        assertFalse(r1.valid());
    }

    @Test
    void negativeRevisionRejected() {
        TemplateConfiguration tpl = makeTemplate(List.of());
        assertThrows(IllegalArgumentException.class,
                () -> new RuleChecker(tpl, List.of(), -1));
    }

    @Test
    void validResultCannotCarryIssues() {
        var ex = assertThrows(IllegalArgumentException.class, () ->
                new ValidationResult(true, List.of(
                        new ValidationResult.Issue("MISSING", "x", "y")), 0));
        assertTrue(ex.getMessage().contains("valid"));
    }

    @Test
    void invalidResultRequiresAtLeastOneIssue() {
        assertThrows(IllegalArgumentException.class, () ->
                new ValidationResult(false, List.of(), 0));
    }
}

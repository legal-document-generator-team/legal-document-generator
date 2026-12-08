package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtForm;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class D01CourtPrefillTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TemplateConfiguration COURT = template();

    @Test
    void returnsExactCitationsInOptionalCourtResultAndKeepsTheLegacyElementList() {
        String input = "📄原告虚构甲向被告虚构乙出借5万元，约定借款金额5万元。"
                + "截至2026年12月1日尚欠本金3万元。";
        var output = result("虚构甲", "虚构乙", "3万元", "2026年12月1日");
        var result = D01ModelTasks.extractResult(output, input, 8, COURT);

        assertNotNull(result);
        assertEquals(8, result.path("sourceRevision").asLong());
        assertEquals(1, result.path("elements").size());
        assertEquals("facts.loan.agreedAmount", result.path("elements").path(0).path("code").asString());
        var extras = result.path("courtPrefillElements");
        assertEquals(4, extras.size());
        for (var item : extras) {
            var source = item.path("source");
            assertEquals("INPUT", source.path("kind").asString());
            assertEquals(item.path("value").asString(),
                    input.substring(source.path("startUtf16").asInt(), source.path("endUtf16").asInt()));
        }
    }

    @Test
    void keepsGroundedCourtCandidatesWhenAnotherFactIsParaphrased() {
        String input = "原告虚构甲向被告虚构乙出借5万元。截至2026年12月1日尚欠本金3万元。";
        var output = result("虚构甲", "虚构乙", "3万元", "2026年12月1日")
                .put("facts.loan.agreedAmount", "人民币50,000元");

        var result = D01ModelTasks.extractResult(output, input, 8, COURT);

        assertNotNull(result);
        assertEquals(8, result.path("sourceRevision").asLong());
        var unsupported = result.path("elements").path(0);
        assertEquals("facts.loan.agreedAmount", unsupported.path("code").asString());
        assertEquals("", unsupported.path("value").asString());
        assertEquals("UNKNOWN", unsupported.path("source").path("kind").asString());
        var candidates = result.path("courtPrefillElements");
        assertEquals(4, candidates.size());
        for (var candidate : candidates) {
            var source = candidate.path("source");
            assertEquals("INPUT", source.path("kind").asString());
            assertEquals(candidate.path("value").asString(),
                    input.substring(source.path("startUtf16").asInt(), source.path("endUtf16").asInt()));
        }
    }

    @Test
    void rejectsRoleGuessesMultipleNamesTruncatedAmountsAndUnrelatedDates() {
        String input = "原告虚构甲、虚构丙，借款人虚构乙。2026-12-10约定借款金额5万元。尚欠本金3万元。";
        var result = D01ModelTasks.extractResult(result("虚构甲", "虚构乙", "3", "2026-12-1"),
                input, 0, COURT);
        assertNotNull(result);
        assertEquals(0, result.path("courtPrefillElements").size());
        assertEquals(0, D01ModelTasks.extractResult(result("", "", "5万元", ""), input, 0, COURT)
                .path("courtPrefillElements").size());
        assertNull(D01ModelTasks.extractResult(result("", "", "", ""), "原告虚构甲", 0, COURT));
    }

    private static tools.jackson.databind.node.ObjectNode result(String plaintiff, String defendant,
                                                                  String balance, String cutoff) {
        return JSON.createObjectNode().put("facts.loan.agreedAmount", "5万元")
                .put("parties.plaintiff.0.name", plaintiff).put("parties.defendant.0.name", defendant)
                .put("claims.principal.amount", balance).put("claims.principal.asOfDate", cutoff);
    }

    private static TemplateConfiguration template() {
        var sections = Map.of("facts", "事实", "parties", "当事人", "claims", "诉讼请求");
        var form = new CourtForm("1".repeat(64), List.of("{{facts.loan.agreedAmount}}"), List.of(
                field("facts.loan.agreedAmount", CourtFieldType.AMOUNT),
                field("parties.plaintiff.*.name", CourtFieldType.TEXT),
                field("parties.defendant.*.name", CourtFieldType.TEXT),
                field("claims.principal.amount", CourtFieldType.AMOUNT),
                field("claims.principal.asOfDate", CourtFieldType.DATE)));
        return new TemplateConfiguration("synthetic-court", "D01", 1, "虚构来源", "虚构用途", List.of(),
                List.copyOf(sections.keySet()), new TemplateConfiguration.Layout("虚构起诉状", sections, form));
    }

    private static CourtField field(String path, CourtFieldType type) {
        return new CourtField(path, path, type, false, List.of(), null, null);
    }
}

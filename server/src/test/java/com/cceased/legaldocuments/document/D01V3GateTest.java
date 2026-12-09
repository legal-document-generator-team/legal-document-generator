package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.D01FillClient.Reason;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationService;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static com.cceased.legaldocuments.document.D01FillClientTest.*;
import static org.junit.jupiter.api.Assertions.*;

class D01V3GateTest {
    private static final String PRINCIPAL = "claims.principal.amount";
    private static final String COSTS = "claims.litigationCosts";

    @Test
    void rejectsInventedAndMisassignedEvidenceThenRepairsOnlyOnce() throws Exception {
        String source = "📄本金25,000 元。虚构甲同意调解。";
        var attempts = new AtomicInteger();
        var client = stub(request -> {
            if (request.repair()) {
                attempts.incrementAndGet();
                assertTrue(request.reasons().get(PRINCIPAL).contains("QUOTE_NOT_FOUND"));
                assertFalse(request.fields().stream().anyMatch(field -> COSTS.equals(field.path())));
                return reply(request, answer(PRINCIPAL).put("quote", "【25,000元】"));
            }
            return request.group() == D01FieldSpec.Group.CLAIMS
                    ? reply(request, answer(PRINCIPAL).put("quote", "99,999元"),
                            answer(COSTS).put("quote", "同意调解").put("option", "是"))
                    : reply(request);
        });
        var result = D01V3Gate.run(source, D01FieldSpecTest.spec(3), client, 6, List.of());
        assertEquals(1, attempts.get());
        assertEquals(6, result.calls());
        assertEquals("25000", result.extracted().get(PRINCIPAL).value().decimalValue().toPlainString());
        var evidence = result.extracted().get(PRINCIPAL).evidence().getFirst();
        assertEquals("25,000 元", source.substring(evidence.startUtf16(), evidence.endUtf16()));
        assertFalse(result.extracted().containsKey(COSTS));
        assertTrue(result.ask().contains(COSTS));
        assertFalse(result.defaults().containsKey("facts.guarantee.signed"));
        assertTrue(result.rejections().contains(new D01V3Gate.Rejection(PRINCIPAL, Reason.QUOTE_NOT_FOUND)));
        assertTrue(result.rejections().contains(new D01V3Gate.Rejection(COSTS, Reason.EVIDENCE_FIELD_MISMATCH)));
        assertEquals(result.rejections().size(), result.reasonCounts().values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void doesNotCallRepairForOptionalOnlyAndKeepsDefaultSeparate() throws Exception {
        var spec = minimal(List.of(new CourtField(COSTS, "诉讼费用", CourtFieldType.CHOICE, false,
                List.of("是", "否"), null, null)), """
                {"claims.litigationCosts":{"defaultValue":{"value":"否","enabled":true}}}
                """);
        var result = D01V3Gate.run("虚构甲同意调解。", spec,
                stub(request -> reply(request, answer(COSTS).put("quote", "编造的引文").put("option", "是"))), 6, List.of());
        assertEquals(1, result.calls());
        assertTrue(result.extracted().isEmpty());
        assertEquals(Map.of(COSTS, "否"), result.defaults());
        assertEquals(List.of(new D01V3Gate.Rejection(COSTS, Reason.QUOTE_NOT_FOUND)), result.rejections());
    }

    @Test
    void requiredFailureAfterRepairIsAskAndBudgetCanPreventRepair() throws Exception {
        var spec = minimal(List.of(new CourtField(PRINCIPAL, "本金", CourtFieldType.AMOUNT, true, List.of(), null, null)), "{}");
        var client = stub(request -> reply(request, answer(PRINCIPAL).put("quote", "编造的金额")));
        var repaired = D01V3Gate.run("未写明具体金额。", spec, client, 2, List.of());
        assertEquals(2, repaired.calls());
        assertTrue(repaired.ask().contains(PRINCIPAL));
        assertTrue(repaired.extracted().isEmpty());
        var capped = D01V3Gate.run("未写明具体金额。", spec, client, 1, List.of());
        assertEquals(1, capped.calls());
        assertTrue(capped.reasonCounts().containsKey(Reason.BUDGET_EXHAUSTED));
        assertTrue(capped.ask().contains(PRINCIPAL));
    }

    @Test
    void anUnusedGroundedEntityCanRequestATargetedOptionalFieldRepair() throws Exception {
        String source = "虚构甲收到借款3万5千元。";
        String path = "facts.loan.actualAmount";
        var spec = minimal(List.of(new CourtField(path, "交付", CourtFieldType.AMOUNT, false, List.of(), null, null)), "{}");
        var client = stub(request -> {
            if (!request.repair()) return reply(request);
            assertEquals(List.of(path), request.fields().stream().map(D01FillClient.Field::path).toList());
            assertEquals(1, request.unusedEntities().size());
            return reply(request, answer(path).put("quote", "3万5千元"));
        });
        int start = source.indexOf("3万");
        var unused = new D01V3Gate.Unused(new D01FillClient.Entity("3万5千元", start, start + 5), List.of(path));
        var result = D01V3Gate.run(source, spec, client, 2, List.of(unused));
        assertEquals(2, result.calls());
        assertTrue(result.unused().isEmpty());
        assertTrue(result.extracted().containsKey(path));
    }

    @Test
    void checksRelativeAnchorPartsAndFieldApplicability() throws Exception {
        String source = "2026年1月10日签署，借款当日交付。不主张利息。证据包括借条、还款记录。另记250元。";
        var client = stub(request -> {
            if (request.repair()) return reply(request);
            return switch (request.group()) {
                case FACTS -> {
                    var date = answer("facts.provision.date");
                    date.putObject("relative").put("quote", "借款当日").put("anchor", "facts.contract.signDate");
                    var parts = answer("facts.evidenceList").put("context", "证据包括借条、还款记录");
                    parts.putArray("parts").add("借条").add("另记250元");
                    yield reply(request, date, parts, answer("facts.contract.signDate").put("quote", "2026年1月10日"));
                }
                case CLAIMS -> reply(request, answer("claims.interest.requested").put("quote", "不主张利息").put("option", "否"),
                        answer("claims.interest.amount").put("quote", "250元"));
                default -> reply(request);
            };
        });
        var result = D01V3Gate.run(source, D01FieldSpecTest.spec(3), client, 6, List.of());
        assertEquals("2026-01-10", result.derived().get("facts.provision.date").value().asString());
        assertEquals("facts.contract.signDate", result.derived().get("facts.provision.date").anchor());
        assertFalse(result.extracted().containsKey("facts.provision.date"));
        assertTrue(result.reasonCounts().containsKey(Reason.PART_OUTSIDE_CONTEXT));
        assertTrue(result.rejections().contains(new D01V3Gate.Rejection("claims.interest.amount", Reason.FIELD_NOT_APPLICABLE)));
    }

    static D01FillClient stub(D01FillClient.Exchange exchange) {
        return new D01FillClient(exchange, Runnable::run, 12000, Duration.ofSeconds(5));
    }

    private static D01FieldSpec minimal(List<CourtField> fields, String rules) throws Exception {
        var sections = Map.of("claims", "请求", "facts", "事实");
        var form = new TemplateConfiguration.CourtForm("0".repeat(64), List.of("{{claims.principal.amount}}"), fields);
        var template = new TemplateConfiguration("d01-v3-small-fixture", "D01", 3, "虚构", "单测",
                List.of(), List.copyOf(sections.keySet()), new TemplateConfiguration.Layout("起诉状", sections, form));
        return D01FieldSpecTest.load(template, JdbcTemplatePublicationService.configurationDigest(template), rules);
    }
}

package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.model.D01ModelClient;
import com.cceased.legaldocuments.model.D01ModelClient.CourtPhase;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtForm;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType.*;
import static org.junit.jupiter.api.Assertions.*;

class D01FactExtractionTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SOURCE = """
            原告虚构甲，住所地为示例市清和路 12 号。被告虚构乙，住所地为示例市安平路 28 号。两人均为自然人。
            2026 年 1 月 10 日，虚构乙向虚构甲借款人民币 30,000 元，并出具借条，约定于 2026 年 6 月 30 日前归还，双方未约定利息。
            虚构甲于借款当日通过银行转账一次性支付 30,000 元。虚构乙于 2026 年 7 月 15 日归还本金 5,000 元，截至 2026 年 12 月 7 日尚欠本金 25,000 元。
            虚构甲请求判令虚构乙偿还借款本金人民币 25,000 元，不主张利息。证据包括借条、借款转账记录和还款转账记录。虚构甲本人签字，签署日期为 2026 年 12 月 7 日。
            """;

    private record Cue(String label, String segment, String quote) {}
    private static final List<Cue> EXPECTED = List.of(
            new Cue("原告姓名", "s1", "虚构甲"),
            new Cue("原告住所", "s1", "示例市清和路 12 号"),
            new Cue("被告姓名", "s2", "虚构乙"),
            new Cue("被告住所", "s2", "示例市安平路 28 号"),
            new Cue("两人类型", "s3", "两人均为自然人"),
            new Cue("借款日", "s4", "2026 年 1 月 10 日"),
            new Cue("借款双方", "s4", "虚构乙向虚构甲"),
            new Cue("原借款金额", "s4", "人民币 30,000 元"),
            new Cue("借据", "s4", "出具借条"),
            new Cue("约定还款日", "s4", "2026 年 6 月 30 日"),
            new Cue("利率约定", "s4", "双方未约定利息"),
            new Cue("放款方式", "s5", "银行转账"),
            new Cue("放款金额", "s5", "一次性支付 30,000 元"),
            new Cue("借款日实际支付", "s5", "于借款当日"),
            new Cue("归还日", "s6", "2026 年 7 月 15 日"),
            new Cue("已还本金", "s6", "5,000 元"),
            new Cue("余额截止日", "s6", "2026 年 12 月 7 日"),
            new Cue("本金余额", "s6", "25,000 元"),
            new Cue("本金诉请", "s7", "偿还借款本金人民币 25,000 元"),
            new Cue("利息诉请", "s7", "不主张利息"),
            new Cue("证据一", "s8", "借条"),
            new Cue("证据二", "s8", "借款转账记录"),
            new Cue("证据三", "s8", "还款转账记录"),
            new Cue("本人签字", "s9", "虚构甲本人签字"),
            new Cue("签署日", "s9", "2026 年 12 月 7 日"));

    @Test
    void fillsOnlyAfterIndependentAuditAndPreservesEveryFactOfTheSubmittedScenario() {
        var phases = new ArrayList<CourtPhase>();
        var outcome = CaseFactExtraction.run(SOURCE, 11, template(), (phase, input, checkpoint) -> {
            phases.add(phase);
            return switch (phase) {
                case EXTRACT -> {
                    assertFalse(input.has("fields"));
                    assertFalse(input.has("facts"));
                    yield facts(EXPECTED.stream().filter(fact -> !fact.label().equals("原告住所")).toList());
                }
                case AUDIT -> {
                    assertFalse(input.has("fields"));
                    assertEquals(EXPECTED.size() - 1, input.path("facts").size());
                    yield audited(input, facts(List.of(EXPECTED.get(1))));
                }
                case MAP -> {
                    assertFalse(input.has("segments"));
                    assertEquals(EXPECTED.size(), input.path("facts").size());
                    assertTrue(input.path("fields").isArray());
                    yield mappings(input);
                }
            };
        });

        assertNull(outcome.failure());
        assertEquals(List.of(CourtPhase.EXTRACT, CourtPhase.AUDIT, CourtPhase.MAP), phases);
        assertTrue(outcome.result().path("complete").asBoolean());
        assertEquals(11, outcome.result().path("sourceRevision").asLong());
        var recovered = outcome.result().path("sourceFacts");
        assertEquals(EXPECTED.size(), recovered.size());
        for (var item : recovered) {
            var ref = item.path("evidence").path(0);
            assertEquals(ref.path("quote").asString(), SOURCE.substring(ref.path("startUtf16").asInt(),
                    ref.path("endUtf16").asInt()));
        }
        var rows = List.of(outcome.result().path("elements"), outcome.result().path("courtPrefillElements"))
                .stream().flatMap(JsonNode::valueStream).collect(Collectors.toMap(
                        item -> item.path("code").asString(), item -> item));
        assertEquals("示例市清和路 12 号", rows.get("parties.plaintiff.0.domicile").path("value").asString());
        assertEquals("示例市安平路 28 号", rows.get("parties.defendant.0.domicile").path("value").asString());
        assertEquals("natural", rows.get("parties.defendant.0.kind").path("suggestedValue").asString());
        assertEquals("无约定利率", rows.get("facts.interest.hasAgreedRate").path("suggestedValue").asString());
        assertEquals("否", rows.get("claims.interest.requested").path("suggestedValue").asString());
        assertNotEquals(rows.get("facts.loan.agreedAmount").path("source").path("startUtf16").asInt(),
                rows.get("facts.loan.actualAmount").path("source").path("startUtf16").asInt());
        assertEquals(2, rows.get("facts.provision.date").path("factIds").size());
        assertEquals("借条\n借款转账记录\n还款转账记录",
                rows.get("facts.evidenceList").path("suggestedValue").asString());
        assertEquals("2026 年 6 月 30 日", rows.get("facts.term.endDate").path("value").asString());
        assertEquals("5,000 元", rows.get("facts.repayment.principalPaid").path("value").asString());
        assertNotEquals(rows.get("claims.principal.asOfDate").path("source").path("startUtf16").asInt(),
                rows.get("signatures.0.date").path("source").path("startUtf16").asInt());
        assertTrue(recovered.valueStream().anyMatch(item -> "归还日".equals(item.path("label").asString())));
    }

    @Test
    void acceptsQuotesAndMappedValuesWithoutSpacesAndReturnsOriginalCoordinates() {
        var outcome = CaseFactExtraction.run(SOURCE, 11, template(), (phase, input, checkpoint) -> switch (phase) {
            case EXTRACT -> facts(EXPECTED.stream()
                    .map(cue -> new Cue(cue.label(), cue.segment(), cue.quote().replace(" ", ""))).toList());
            case AUDIT -> audited(input, facts(List.of()));
            case MAP -> {
                var output = mappings(input);
                for (var mapping : output.withArray("mappings")) {
                    if (mapping instanceof ObjectNode item && item.has("value")) {
                        item.put("value", item.path("value").asString().replace(" ", ""));
                    }
                }
                yield output;
            }
        });
        assertNull(outcome.failure());
        var recovered = outcome.result().path("sourceFacts");
        assertEquals(EXPECTED.size(), recovered.size());
        for (int index = 0; index < EXPECTED.size(); index++) {
            var cue = EXPECTED.get(index);
            var evidence = recovered.valueStream().filter(item -> item.path("label").asString().equals(cue.label()))
                    .findFirst().orElseThrow().path("evidence").path(0);
            assertEquals(EXPECTED.get(index).quote(), evidence.path("quote").asString());
            assertEquals(EXPECTED.get(index).quote(), SOURCE.substring(evidence.path("startUtf16").asInt(),
                    evidence.path("endUtf16").asInt()));
        }
        var candidates = List.of(outcome.result().path("elements"), outcome.result().path("courtPrefillElements"))
                .stream().flatMap(JsonNode::valueStream).toList();
        assertEquals(16, candidates.size());
        for (var candidate : candidates) {
            var origin = candidate.path("source");
            assertEquals(candidate.path("value").asString(), SOURCE.substring(origin.path("startUtf16").asInt(),
                    origin.path("endUtf16").asInt()));
        }
    }

    @Test
    void disambiguatesNormalizedContextAndIgnoresOneThatContainsBothOccurrences() {
        String source = "借款日 ２０２６ 年 1 月 10 日，签字日 2026 年 1 月 10 日。";
        var outcome = CaseFactExtraction.run(source, 1, template(), (phase, input, checkpoint) -> {
            if (phase == CourtPhase.AUDIT) return audited(input, facts(List.of()));
            if (phase == CourtPhase.MAP) return JSON.createObjectNode().set("mappings", JSON.createArrayNode());
            var output = facts(List.of(new Cue("签字日", "s1", "2026年1月10日"),
                    new Cue("重复日期", "s1", "2026年1月10日")));
            ((ObjectNode) output.path("facts").path(0).path("evidence").path(0)).put("context", "签字日2026年1月10日");
            ((ObjectNode) output.path("facts").path(1).path("evidence").path(0))
                    .put("context", "借款日2026年1月10日,签字日2026年1月10日");
            return output;
        });
        var recovered = outcome.result().path("sourceFacts");
        assertEquals(1, recovered.size());
        var evidence = recovered.path(0).path("evidence").path(0);
        assertEquals(source.lastIndexOf("2026"), evidence.path("startUtf16").asInt());
        assertEquals("2026 年 1 月 10 日", evidence.path("quote").asString());
    }

    @Test
    void keepsGroundedFactsAndTheMissingSegmentsWhenAuditOmitsASectionOrTimesOut() {
        for (boolean timeout : List.of(false, true)) {
            var phases = new ArrayList<CourtPhase>();
            var outcome = CaseFactExtraction.run(SOURCE, 3, template(), (phase, input, checkpoint) -> {
                phases.add(phase);
                if (phase == CourtPhase.EXTRACT) {
                    var extracted = facts(List.of(EXPECTED.getFirst(), EXPECTED.get(1)));
                    extracted.withArray("facts").path(1).withArray("evidence").addObject()
                            .put("segmentId", "s2").put("quote", "不在原文中的内容");
                    return extracted;
                }
                assertEquals(1, checkpoint.path("sourceFacts").size());
                if (timeout) throw new D01ModelClient.Failure("MODEL_TIMEOUT");
                if (phase == CourtPhase.MAP) return emptyMappings();
                var audit = facts(List.of(new Cue("编造的地址", "s2", "示例市不存在路 1 号")));
                audit.putArray("coverage").addObject().put("segmentId", "s1").put("status", "FACTS");
                return audit;
            });
            assertEquals(timeout ? "MODEL_TIMEOUT" : "INCOMPLETE_COVERAGE", outcome.failure());
            assertEquals(timeout ? List.of(CourtPhase.EXTRACT, CourtPhase.AUDIT) :
                    List.of(CourtPhase.EXTRACT, CourtPhase.AUDIT, CourtPhase.AUDIT, CourtPhase.MAP), phases);
            assertEquals(1, outcome.result().path("sourceFacts").size());
            assertFalse(outcome.result().path("complete").asBoolean());
            assertEquals("PENDING", outcome.result().path("coverage").path(1).path("status").asString());
            assertEquals(List.of("parties.plaintiff.0.name"), outcome.result().path("courtPrefillElements")
                    .valueStream().map(item -> item.path("code").asString()).toList());
            assertEquals(timeout ? List.of("f1") : List.of(),
                    outcome.result().path("pendingFactIds").valueStream().map(JsonNode::asString).toList());
        }
    }

    @Test
    void requestsRepairWhenAFactHasNoUsableSegmentToVerify() {
        for (boolean missingEvidence : List.of(true, false)) {
            var outcome = CaseFactExtraction.run("原告住示例路。", 1, template(), (phase, input, checkpoint) -> {
                if (phase == CourtPhase.EXTRACT) {
                    var extracted = facts(List.of(new Cue("原告住所", "s99", "示例路")));
                    if (missingEvidence) ((ObjectNode) extracted.path("facts").path(0)).putArray("evidence");
                    return extracted;
                }
                if (phase == CourtPhase.MAP) return emptyMappings();
                assertEquals("s1", input.path("repairSegmentIds").path(0).asString());
                assertEquals("NOT_FOUND", input.path("rejected").path(0).path("reason").asString());
                return audited(input, facts(List.of(new Cue("原告住所", "s1", "示例路"))));
            });
            assertNull(outcome.failure());
            assertEquals(1, outcome.result().path("sourceFacts").size());
        }
    }

    @Test
    void normalAuditRepairsExtractRejectionAndKeepsTheOriginalCallCount() {
        String source = "原告住示例路 1 号。被告住虚构路 2 号。";
        var phases = new ArrayList<CourtPhase>();
        var outcome = CaseFactExtraction.run(source, 1, template(), (phase, input, checkpoint) -> {
            phases.add(phase);
            return switch (phase) {
                case EXTRACT -> facts(List.of(new Cue("原告住所", "s1", "示例路 1 号"),
                        new Cue("被告住所", "s2", "编造的地址")));
                case AUDIT -> {
                    assertFalse(input.has("fields"));
                    assertEquals(JSON.readTree("""
                            [{"segmentId":"s2","label":"被告住所","reason":"NOT_FOUND"}]
                            """), input.path("rejected"));
                    assertEquals("s2", input.path("repairSegmentIds").path(0).asString());
                    yield audited(input, facts(List.of(new Cue("被告住所", "s2", "虚构路 2 号"))));
                }
                case MAP -> emptyMappings();
            };
        });
        assertEquals(List.of(CourtPhase.EXTRACT, CourtPhase.AUDIT, CourtPhase.MAP), phases);
        assertNull(outcome.failure());
        assertTrue(outcome.result().path("complete").asBoolean());
        assertEquals(2, outcome.result().path("sourceFacts").size());
    }

    @Test
    void auditRejectionGetsOnlyOneTargetedRepairAndPreservesGroundedFactsOnFailure() {
        String source = "原告住示例路。收款 5,000 元，归还 5,000 元。";
        for (boolean corrected : List.of(false, true)) {
            var phases = new ArrayList<CourtPhase>();
            var outcome = CaseFactExtraction.run(source, 1, template(), (phase, input, checkpoint) -> {
                phases.add(phase);
                if (phase == CourtPhase.EXTRACT) return facts(List.of(new Cue("原告住所", "s1", "示例路")));
                if (phase == CourtPhase.MAP) return emptyMappings();
                assertFalse(input.has("fields"));
                if (!input.has("rejected")) {
                    return audited(input, facts(List.of(new Cue("还款", "s2", "5,000 元"))));
                }
                assertEquals(1, input.path("targetSegmentIds").size());
                assertEquals("s2", input.path("targetSegmentIds").path(0).asString());
                assertEquals("AMBIGUOUS", input.path("rejected").path(0).path("reason").asString());
                String quote = corrected ? "归还 5,000 元" : "5,000 元";
                return audited(input, facts(List.of(new Cue("还款", "s2", quote))));
            });
            assertEquals(List.of(CourtPhase.EXTRACT, CourtPhase.AUDIT, CourtPhase.AUDIT, CourtPhase.MAP), phases);
            assertEquals(corrected, outcome.result().path("complete").asBoolean());
            assertEquals(corrected ? null : "INCOMPLETE_COVERAGE", outcome.failure());
            assertEquals(corrected ? 2 : 1, outcome.result().path("sourceFacts").size());
            assertEquals(corrected ? "FACTS" : "PENDING",
                    outcome.result().path("coverage").path(1).path("status").asString());
        }
    }

    private static ObjectNode emptyMappings() {
        var result = JSON.createObjectNode();
        result.putArray("mappings");
        return result;
    }

    @Test
    void derivesTypedSuggestionsFromVerifiedFactsWithoutInventingAnAsOfDate() {
        for (boolean hasAsOf : List.of(true, false)) {
            var outcome = CaseFactExtraction.run(SOURCE, 11, derivationTemplate(), (phase, input, checkpoint) -> switch (phase) {
                case EXTRACT -> facts(EXPECTED);
                case AUDIT -> audited(input, facts(List.of()));
                case MAP -> {
                    var mapped = mappings(input);
                    var entries = mapped.withArray("mappings");
                    if (!hasAsOf) {
                        for (int i = entries.size() - 1; i >= 0; i--) {
                            if (List.of("claims.principal.asOfDate", "signatures.0.date")
                                    .contains(entries.path(i).path("path").asString())) entries.remove(i);
                        }
                    }
                    String parties = input.path("facts").valueStream()
                            .filter(item -> item.path("label").asString().equals("借款双方"))
                            .findFirst().orElseThrow().path("id").asString();
                    entries.addObject().put("path", "facts.contract.lender").put("value", "虚构甲")
                            .putArray("factIds").add(parties);
                    entries.addObject().put("path", "facts.contract.borrower").put("value", "虚构乙")
                            .putArray("factIds").add(parties);
                    yield mapped;
                }
            });
            assertNull(outcome.failure());
            var derived = outcome.result().path("derivedElements").valueStream().collect(
                    Collectors.toMap(item -> item.path("code").asString(), item -> item));
            assertEquals("2026-01-10", derived.get("facts.provision.date").path("value").asString());
            assertEquals(2, derived.get("facts.provision.date").path("basedOn").size());
            assertEquals("25000.00", derived.get("claims.totalAmount").path("value").asString());
            assertEquals("0", derived.get("facts.repayment.interestPaid").path("value").asString());
            assertTrue(derived.get("facts.term.startDate").path("inferred").asBoolean());
            assertEquals("虚构甲", derived.get("facts.contract.lender").path("value").asString());
            assertEquals("虚构乙", derived.get("facts.contract.borrower").path("value").asString());
            for (var suggestion : derived.values()) {
                assertEquals("DERIVED", suggestion.path("origin").asString());
                assertFalse(suggestion.has("source"));
                assertFalse(suggestion.path("basedOn").isEmpty());
            }
            if (hasAsOf) {
                assertEquals("是", derived.get("facts.term.isDue").path("value").asString());
                assertEquals("是", derived.get("facts.overdue.exists").path("value").asString());
                assertEquals("2026-12-07", derived.get("facts.overdue.exists").path("asOf").asString());
            } else {
                assertFalse(derived.containsKey("facts.term.isDue"));
                assertFalse(derived.containsKey("facts.overdue.exists"));
            }
        }
    }

    @Test
    void derivesAmountsForOlderTemplatesWithoutAnInterestRequestChoice() {
        var base = derivationTemplate();
        var fields = base.layout().courtForm().fields().stream()
                .filter(item -> !D01CourtContent.INTEREST_REQUESTED.equals(item.path())).toList();
        var court = new CourtForm("1".repeat(64), List.of("{{facts.evidenceList}}"), fields);
        var old = new TemplateConfiguration(base.templateId(), "D01", 2, "虚构来源", "测试", List.of(),
                base.sections(), new TemplateConfiguration.Layout("起诉状", base.layout().headings(), court));
        var outcome = CaseFactExtraction.run(SOURCE, 11, old, (phase, input, checkpoint) -> switch (phase) {
            case EXTRACT -> facts(EXPECTED);
            case AUDIT -> audited(input, facts(List.of()));
            case MAP -> mappings(input);
        });
        assertNull(outcome.failure());
        var derived = outcome.result().path("derivedElements").valueStream().collect(
                Collectors.toMap(item -> item.path("code").asString(), item -> item.path("value").asString()));
        assertEquals("25000.00", derived.get("claims.totalAmount"));
        assertEquals("0", derived.get("facts.repayment.interestPaid"));
    }

    @Test
    void relativeProvisionDateRequiresAnActualPaymentStatement() {
        for (String clause : List.of("虚构甲于借款当日未支付 30,000 元",
                "虚构甲未在借款当日支付 30,000 元", "双方约定虚构甲于借款当日支付 30,000 元")) {
            String source = "2026 年 1 月 10 日，虚构乙向虚构甲借款。" + clause + "。";
            var outcome = CaseFactExtraction.run(source, 11, derivationTemplate(), (phase, input, checkpoint) -> switch (phase) {
                case EXTRACT -> facts(List.of(new Cue("借款日", "s1", "2026 年 1 月 10 日"),
                        new Cue("付款表述", "s2", "借款当日")));
                case AUDIT -> audited(input, facts(List.of()));
                case MAP -> emptyMappings();
            });
            assertNull(outcome.failure());
            assertFalse(outcome.result().path("derivedElements").valueStream()
                    .anyMatch(item -> "facts.provision.date".equals(item.path("code").asString())), clause);
        }
    }

    private static TemplateConfiguration derivationTemplate() {
        var base = template();
        var fields = new ArrayList<>(base.layout().courtForm().fields());
        fields.add(field("facts.term.isDue", CHOICE, "是", "否"));
        fields.add(field("facts.overdue.exists", CHOICE, "是", "否"));
        fields.add(field("claims.totalAmount", AMOUNT));
        fields.add(field("facts.repayment.interestPaid", AMOUNT));
        fields.add(field("facts.term.startDate", DATE));
        fields.add(field("facts.contract.lender", TEXT));
        fields.add(field("facts.contract.borrower", TEXT));
        var court = new CourtForm("1".repeat(64), List.of("{{facts.evidenceList}}"), fields);
        return new TemplateConfiguration(base.templateId(), "D01", 3, "虚构来源", "测试", List.of(),
                base.sections(), new TemplateConfiguration.Layout("起诉状", base.layout().headings(), court));
    }

    @Test
    void reportsApplicableGapsAndLimitsDefaultsToOptionalYesNoFields() {
        var base = derivationTemplate();
        for (boolean required : List.of(true, false)) {
            var fields = new ArrayList<>(base.layout().courtForm().fields());
            fields.add(new CourtField("claims.litigationCosts", "是否主张诉讼费用", CHOICE, required,
                    List.of("是", "否"), null, null));
            fields.add(new CourtField("mediation.willingness", "调解意愿", CHOICE, required,
                    List.of("是", "否", "暂不确定"), null, null));
            fields.add(field("facts.guarantee.signed", CHOICE, "是", "否"));
            fields.add(new CourtField("facts.securityContract.signed", "是否签署担保合同", CHOICE, true,
                    List.of("是", "否"), null, null));
            fields.add(new CourtField("facts.guarantee.signDate", "保证合同日期", DATE, true, List.of(),
                    "facts.guarantee.signed", "是"));
            fields.add(field("jurisdiction.hasAgreement", CHOICE, "有", "无"));
            var court = new CourtForm("1".repeat(64), List.of("{{facts.evidenceList}}"), fields);
            var config = new TemplateConfiguration(base.templateId(), "D01", 3, "虚构来源", "测试", List.of(),
                    base.sections(), new TemplateConfiguration.Layout("起诉状", base.layout().headings(), court));
            var outcome = CaseFactExtraction.run(SOURCE, 11, config, (phase, input, checkpoint) -> switch (phase) {
                case EXTRACT -> facts(EXPECTED);
                case AUDIT -> audited(input, facts(List.of()));
                case MAP -> mappings(input);
            });
            assertNull(outcome.failure());
            var gaps = outcome.result().path("gaps").valueStream()
                    .collect(Collectors.toMap(item -> item.path("path").asString(), item -> item));
            for (String path : List.of("claims.litigationCosts", "mediation.willingness")) {
                assertEquals(required ? "REQUIRED_MISSING" : "NOT_MENTIONED", gaps.get(path).path("reason").asString());
                assertFalse(gaps.get(path).has("defaultValue"));
            }
            assertEquals("CONFIRM_DEFAULT", gaps.get("facts.guarantee.signed").path("reason").asString());
            assertEquals("DEFAULT", gaps.get("facts.guarantee.signed").path("origin").asString());
            assertEquals("否", gaps.get("facts.guarantee.signed").path("defaultValue").asString());
            assertEquals("REQUIRED_MISSING", gaps.get("facts.securityContract.signed").path("reason").asString());
            assertFalse(gaps.get("facts.securityContract.signed").has("defaultValue"));
            assertFalse(gaps.containsKey("facts.guarantee.signDate"));
            assertFalse(gaps.containsKey("jurisdiction.hasAgreement"));
            assertFalse(gaps.containsKey("claims.totalAmount"));
        }
    }

    @Test
    void longSourceUsesSeparateTargetsAndAllowsCrossSegmentEvidenceWithoutCuttingTheAmount() {
        String source = "甲".repeat(2300) + "。汇款人民币 30,000 元。";
        var phases = new ArrayList<CourtPhase>();
        var outcome = CaseFactExtraction.run(source, 1, template(), (phase, input, checkpoint) -> {
            phases.add(phase);
            String id = input.path("targetSegmentIds").path(0).asString("");
            if (phase == CourtPhase.EXTRACT) {
                assertTrue(input.path("segments").size() <= 3);
                if ("s1".equals(id)) return facts(List.of());
                assertTrue(input.path("segments").valueStream().anyMatch(segment ->
                        segment.path("text").asString().contains("30,000 元")));
                var result = facts(List.of(new Cue("付款", "s3", "30,000 元")));
                result.withArray("facts").get(0).withArray("evidence").addObject()
                        .put("segmentId", "s2").put("quote", "甲。");
                return result;
            }
            if (phase == CourtPhase.AUDIT) {
                var result = audited(input, facts(List.of()));
                result.path("coverage").valueStream().map(ObjectNode.class::cast)
                        .filter(item -> "s1".equals(item.path("segmentId").asString()))
                        .forEach(item -> item.put("status", "NO_FACTS"));
                return result;
            }
            return JSON.createObjectNode().set("mappings", JSON.createArrayNode());
        });
        assertNull(outcome.failure());
        assertEquals(List.of(CourtPhase.EXTRACT, CourtPhase.AUDIT, CourtPhase.EXTRACT, CourtPhase.AUDIT,
                CourtPhase.MAP), phases);
        assertEquals(2, outcome.result().path("sourceFacts").path(0).path("evidence").size());
    }

    @Test
    void taskPersistsPartialResultsAndStopsFurtherCallsAfterADraftRevisionChanges() throws Exception {
        for (boolean stale : List.of(false, true)) {
            try (var database = new SyntheticDatabase()) {
                database.createPublicationSchema();
                database.createModelSchema();
                var publication = new JdbcTemplatePublicationStore();
                UUID templateId = UUID.randomUUID();
                try (var connection = database.open()) {
                    connection.setAutoCommit(false);
                    publication.append(connection, new Publication(templateId, template(), database.user,
                            database.clock.instant()), UUID.randomUUID());
                    connection.commit();
                }
                var activeTemplate = new D01PublishedTemplate(publication, templateId);
                var drafts = new JdbcDraftService(database::open, database.sessions, database.roles,
                        activeTemplate, database.clock);
                var reviews = new JdbcReviewService(database::open, database.sessions, database.roles,
                        (connection, event) -> {}, database.clock);
                var environment = new StandardEnvironment();
                environment.getPropertySources().addFirst(new MapPropertySource("fictional-worker", Map.of(
                        "d01.pipeline", "v1",
                        "legal.d01.model.enabled", true, "legal.d01.model.endpoint", "https://example.invalid",
                        "legal.d01.model.id", "synthetic", "legal.d01.model.deployment-id", "synthetic-facts",
                        "legal.d01.model.max-input-characters", 2048, "legal.d01.model.max-output-tokens", 2048,
                        "legal.d01.model.timeout-seconds", 60, "LEGAL_D01_MODEL_API_KEY", "fictional-test-value")));
                var worker = new D01ModelTasks(database::open, database.sessions,
                        new JdbcDocumentAuthorization(database.sessions, database.roles), database.roles,
                        reviews, activeTemplate, environment);
                String token = database.login();
                var draft = drafts.createDocument(token, templateId);
                var initial = JSON.createObjectNode().put("expectedRevision", draft.revision())
                        .put("factText", "原告住所地为示例市清和路 12 号。");
                long revision = drafts.saveDraft(token, draft.documentId(), draft.versionId(),
                        DraftPatchParser.parse(initial)).revision();
                var task = worker.submit(token, new D01ModelTasks.Submission(D01ModelTaskStore.Kind.EXTRACT,
                        draft.documentId(), draft.versionId(), revision, null, null, null, "fact-extract-original"));
                var phases = new ArrayList<CourtPhase>();
                worker.runNext((extract, config, input) -> fail("Legacy model path was called"), (phase, input) -> {
                    phases.add(phase);
                    if (phase == CourtPhase.EXTRACT) {
                        if (stale) {
                            initial.put("expectedRevision", revision).put("factText", "原告更新了虚构案情。");
                            drafts.saveDraft(token, draft.documentId(), draft.versionId(), DraftPatchParser.parse(initial));
                        }
                        return facts(List.of(new Cue("原告住所", "s1", "示例市清和路 12 号")));
                    }
                    var checkpoint = worker.read(token, task.id()).result();
                    assertEquals(CourtPhase.AUDIT.name(), checkpoint.path("phase").asString());
                    assertEquals(1, checkpoint.path("sourceFacts").size());
                    throw new D01ModelClient.Failure("MODEL_TIMEOUT");
                });
                var result = worker.read(token, task.id());
                if (stale) {
                    assertEquals(List.of(CourtPhase.EXTRACT), phases);
                    assertEquals(D01ModelTaskStore.Status.FAILED, result.status());
                    assertEquals("STALE_INPUT", result.failure());
                    assertNull(result.result());
                } else {
                    assertEquals(List.of(CourtPhase.EXTRACT, CourtPhase.AUDIT), phases);
                    assertEquals(D01ModelTaskStore.Status.TIMED_OUT, result.status());
                    assertEquals("PENDING", result.result().path("coverage").path(0).path("status").asString());
                    assertEquals(1, result.result().path("sourceFacts").size());
                }
                try (var connection = database.open();
                     var query = connection.prepareStatement("SELECT reserved_calls FROM D01_MODEL_BUDGET");
                     var row = query.executeQuery()) {
                    assertTrue(row.next());
                    assertEquals(phases.size(), row.getInt(1));
                }
            }
        }
    }

    private static ObjectNode facts(List<Cue> selected) {
        var result = JSON.createObjectNode();
        var facts = result.putArray("facts");
        for (var cue : selected) {
            facts.addObject().put("label", cue.label()).putArray("evidence").addObject()
                    .put("segmentId", cue.segment()).put("quote", cue.quote());
        }
        return result;
    }

    private static ObjectNode audited(ObjectNode input, ObjectNode result) {
        var coverage = result.putArray("coverage");
        for (var target : input.path("targetSegmentIds")) {
            coverage.addObject().put("segmentId", target.asString()).put("status", "FACTS");
        }
        return result;
    }

    private static ObjectNode mappings(ObjectNode input) {
        var ids = new LinkedHashMap<String, String>();
        input.path("facts").forEach(fact -> ids.put(fact.path("label").asString(), fact.path("id").asString()));
        var result = JSON.createObjectNode();
        var mappings = result.putArray("mappings");
        for (var entry : Map.ofEntries(
                Map.entry("parties.plaintiff.0.name", "原告姓名"), Map.entry("parties.plaintiff.0.domicile", "原告住所"),
                Map.entry("parties.defendant.0.name", "被告姓名"), Map.entry("parties.defendant.0.domicile", "被告住所"),
                Map.entry("facts.loan.agreedAmount", "原借款金额"), Map.entry("facts.loan.actualAmount", "放款金额"),
                Map.entry("facts.term.endDate", "约定还款日"), Map.entry("facts.repayment.principalPaid", "已还本金"),
                Map.entry("claims.principal.amount", "本金余额"), Map.entry("claims.principal.asOfDate", "余额截止日"),
                Map.entry("signatures.0.date", "签署日")).entrySet()) {
            var cue = EXPECTED.stream().filter(item -> item.label().equals(entry.getValue())).findFirst().orElseThrow();
            String value = cue.label().equals("放款金额") ? "30,000 元" : cue.quote();
            mappings.addObject().put("path", entry.getKey()).put("value", value).putArray("factIds")
                    .add(ids.get(cue.label()));
        }
        mappings.addObject().put("path", "facts.provision.date").put("value", "2026 年 1 月 10 日")
                .putArray("factIds").add(ids.get("借款日")).add(ids.get("借款日实际支付"));
        var evidence = mappings.addObject().put("path", "facts.evidenceList");
        evidence.putArray("factIds").add(ids.get("证据一")).add(ids.get("证据二")).add(ids.get("证据三"));
        evidence.putArray("parts").add("借条").add("借款转账记录").add("还款转账记录");
        for (var option : List.of(
                List.of("parties.defendant.0.kind", "两人类型", "natural"),
                List.of("facts.interest.hasAgreedRate", "利率约定", "无约定利率"),
                List.of("claims.interest.requested", "利息诉请", "否"))) {
            var target = mappings.addObject().put("path", option.get(0));
            target.putArray("factIds").add(ids.get(option.get(1)));
            target.putArray("options").add(option.get(2));
        }
        return result;
    }

    private static TemplateConfiguration template() {
        var headings = Map.of("facts", "事实", "claims", "请求", "parties", "当事人", "signatures", "署名");
        var fields = new ArrayList<CourtField>();
        Map.ofEntries(Map.entry("parties.plaintiff.*.name", TEXT), Map.entry("parties.plaintiff.*.domicile", TEXT),
                Map.entry("parties.defendant.*.name", TEXT), Map.entry("parties.defendant.*.domicile", TEXT),
                Map.entry("facts.loan.agreedAmount", AMOUNT), Map.entry("facts.loan.actualAmount", AMOUNT),
                Map.entry("facts.provision.date", DATE), Map.entry("facts.term.endDate", DATE),
                Map.entry("facts.repayment.principalPaid", AMOUNT), Map.entry("facts.evidenceList", TEXT),
                Map.entry("claims.principal.amount", AMOUNT), Map.entry("claims.principal.asOfDate", DATE),
                Map.entry("signatures.*.date", DATE))
                .forEach((path, type) -> fields.add(field(path, type)));
        fields.add(field("parties.defendant.*.kind", CHOICE, "natural", "organization"));
        fields.add(field("facts.interest.hasAgreedRate", CHOICE, "有约定利率", "无约定利率"));
        fields.add(field("claims.interest.requested", CHOICE, "是", "否"));
        var court = new CourtForm("1".repeat(64), List.of("{{facts.evidenceList}}"), fields);
        return new TemplateConfiguration("fake-court", "D01", 3, "虚构来源", "测试", List.of(),
                List.copyOf(headings.keySet()), new TemplateConfiguration.Layout("起诉状", headings, court));
    }

    private static CourtField field(String path, CourtFieldType type, String... options) {
        return new CourtField(path, path, type, false, List.of(options), null, null);
    }
}

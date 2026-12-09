package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.D01EntityScanner.Kind;
import com.cceased.legaldocuments.document.D01EntityScanner.Key;
import com.cceased.legaldocuments.document.D01FillClient.Reason;
import com.cceased.legaldocuments.document.D01V3Ledger.Entry;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static com.cceased.legaldocuments.document.D01FillClientTest.*;
import static com.cceased.legaldocuments.document.D01V3GateTest.stub;
import static com.cceased.legaldocuments.document.D01V3Ledger.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class D01V3CompletionTest {
    private static final String PRINCIPAL = "claims.principal.amount";
    private static final String DEADLINE = "facts.term.endDate";
    private static final String AS_OF = "claims.principal.asOfDate";
    private static final String DUE = "facts.term.isDue";
    private static final String OVERDUE = "facts.overdue.exists";
    private static final String SINCE = "facts.overdue.since";
    private static final String TOTAL = "claims.totalAmount";
    private static final String PAID_INTEREST = "facts.repayment.interestPaid";
    private static final String COSTS = "claims.litigationCosts";
    private static final String GUARANTEE = "facts.guarantee.signed";
    private static final String DEFAULT_FIELD = "preservation.hasPriorPreservation";

    @Test
    void defaultOffPreservesEveryByteAndMakesNoModelCalls() {
        var legacy = JSON.readTree("""
                {"sourceRevision":12,"derivedElements":[{"code":"example","basedOn":["F5"]}],"gaps":[]}
                """);
        var notCalled = stub(request -> { throw new AssertionError("Default path must not call FILL"); });
        var run = D01V3Completion.run(legacy, null, null, notCalled, 6);
        assertSame(legacy, run.taskResult());
        assertTrue(run.ledger().isEmpty());
    }

    @Test
    void i1AndI2EveryConcreteFieldHasOneStateAndExtractionKeepsUtf16() throws Exception {
        var spec = D01FieldSpecTest.spec(3);
        String source = source();
        var ledger = run(spec, source, loanReplies());

        var expected = D01CourtGaps.targets(D01Derivations.fields(spec.template()).values(), Set.of()).stream()
                .map(D01CourtGaps.Target::path).collect(Collectors.toSet());
        assertEquals(expected, ledger.entries().keySet());
        assertTrue(ledger.entries().values().stream().allMatch(entry -> entry.status() != null));
        assertEquals(EXTRACTED, ledger.entries().get("parties.plaintiff.0.domicile").status());
        assertEquals(EXTRACTED, ledger.entries().get("parties.defendant.0.domicile").status());
        assertEquals("签字", ledger.entries().get("signatures.0.mode").value().asString());
        assertEquals("虚构甲", ledger.entries().get("signatures.0.signatory").value().asString());
        assertEquals("转账", ledger.entries().get("facts.loan.provisionMethod").value().asString());
        assertEquals(List.of("借条", "借款转账记录", "还款转账记录"),
                ledger.entries().get("facts.evidenceList").evidence().stream().map(D01V3Gate.Evidence::quote).toList());
        assertEquals("无约定利率", ledger.entries().get("facts.interest.hasAgreedRate").value().asString());
        assertEquals("否", ledger.entries().get("claims.interest.requested").value().asString());
        assertEquals(NOT_APPLICABLE, ledger.entries().get("claims.interest.amount").status());
        assertTrue(ledger.entries().get(PRINCIPAL).evidence().getFirst().startUtf16()
                > source.codePointCount(0, ledger.entries().get(PRINCIPAL).evidence().getFirst().startUtf16()));
        ledger.entries().values().forEach(entry -> entry.evidence().forEach(ref ->
                assertEquals(ref.quote(), source.substring(ref.startUtf16(), ref.endUtf16()))));
    }

    @Test
    void i3UsesOnlyRegisteredOriginalFactsInSharedDerivationsAndLegacyProjection() throws Exception {
        var spec = D01FieldSpecTest.spec(3);
        String source = source();
        var ledger = run(spec, source, loanReplies());

        assertDerived(ledger, "facts.provision.date", "2026-01-10");
        assertDerived(ledger, "facts.term.startDate", "2026-01-10");
        assertDerived(ledger, DUE, "是");
        assertDerived(ledger, OVERDUE, "是");
        assertDerived(ledger, TOTAL, "25000.00");
        assertDerived(ledger, PAID_INTEREST, "0");
        assertDerived(ledger, "facts.contract.lender", "虚构甲");
        assertDerived(ledger, "facts.contract.borrower", "虚构乙");
        assertEquals("2026-12-07", ledger.entries().get(DUE).decision().asOf());
        assertEquals(List.of(AS_OF, DEADLINE), ledger.entries().get(DUE).decision().fieldDependencies());
        assertEquals(ASK, ledger.entries().get(SINCE).status());
        assertNull(spec.resolve("facts.overdue.days"));

        for (var projected : ledger.derivedElements()) {
            var entry = ledger.entries().get(projected.path("code").asString());
            assertEquals(entry.basedOn(), projected.path("basedOn").valueStream().map(JsonNode::asString).toList());
            assertFalse(entry.basedOn().isEmpty());
            assertTrue(entry.basedOn().stream().allMatch(ledger.facts()::containsKey));
            assertEquals(entry.evidence(), entry.basedOn().stream().map(ledger.facts()::get).toList());
            for (String dependency : entry.decision().fieldDependencies()) {
                assertEquals(EXTRACTED, ledger.entries().get(dependency).status());
            }
        }
    }

    @Test
    void i4OnlyGroundedExtractedValuesAreEligibleForEmptyFields() throws Exception {
        String source = source();
        var ledger = run(D01FieldSpecTest.spec(3), source, loanReplies());
        assertEquals(DEFAULT, ledger.entries().get(DEFAULT_FIELD).status());
        assertEquals(ASK, ledger.entries().get(GUARANTEE).status());
        assertEquals(ASK, ledger.entries().get(COSTS).status());
        assertEquals(Set.of(PRINCIPAL), ledger.prefillForEmptyFields(Set.of(PRINCIPAL, TOTAL, COSTS, DEFAULT_FIELD)).keySet());
        assertTrue(ledger.prefillForEmptyFields(Set.of()).isEmpty());
        assertTrue(ledger.gaps().valueStream().anyMatch(gap -> gap.path("path").asString().equals(DEFAULT_FIELD)
                && gap.path("reason").asString().equals("CONFIRM_DEFAULT") && gap.path("origin").asString().equals("DEFAULT")));
        assertFalse(ledger.gaps().valueStream().anyMatch(gap -> gap.path("path").asString().equals(GUARANTEE)
                && gap.has("defaultValue")));
    }

    @Test
    void i5AccountsForDiscardedCandidatesAndKeepsConflictingGroundedValuesForReview() throws Exception {
        var spec = D01FieldSpecTest.spec(3);
        String source = "原告曾称剩余本金为1,000元，后来又称剩余本金为2,000元。";
        var ledger = run(spec, source, answer(PRINCIPAL).put("quote", "1,000元"),
                answer(PRINCIPAL).put("quote", "2,000元"),
                answer(COSTS).put("quote", "虚构请求承担诉讼费").put("option", "是"));
        var conflict = ledger.entries().get(PRINCIPAL);
        assertEquals(CONFLICT, conflict.status());
        assertEquals(Set.of("1000", "2000"), conflict.alternatives().stream()
                .map(value -> value.value().decimalValue().toPlainString()).collect(Collectors.toSet()));
        assertTrue(ledger.prefillForEmptyFields(Set.of(PRINCIPAL)).isEmpty());
        assertEquals(ASK, ledger.entries().get(TOTAL).status());
        assertEquals(ASK, ledger.entries().get(COSTS).status());
        assertEquals(Set.of(new Key(Kind.AMOUNT, "1000"), new Key(Kind.AMOUNT, "2000")),
                ledger.unusedEntities().stream().map(D01EntityScanner.Entity::key).collect(Collectors.toSet()));
        assertEquals(2, ledger.reasonCounts().get(Reason.DUPLICATE_FIELD));
        assertEquals(1, ledger.reasonCounts().get(Reason.QUOTE_NOT_FOUND));
        assertEquals(3, ledger.rejections().size());
        assertEquals(ledger.rejections().size(), ledger.reasonCounts().values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void flagsMismatchAgainstOriginalWithoutOfferingTheModelsValue() throws Exception {
        var ledger = run(D01FieldSpecTest.spec(3), "借款本金1,000元。",
                answer(PRINCIPAL).put("quote", "1,000元").put("value", "2000"));
        assertEquals(CONFLICT, ledger.entries().get(PRINCIPAL).status());
        assertNull(ledger.entries().get(PRINCIPAL).value());
        assertTrue(ledger.entries().get(PRINCIPAL).rejections().contains(Reason.VALUE_MISMATCH));
        assertEquals(List.of(new Key(Kind.AMOUNT, "1000")),
                ledger.unusedEntities().stream().map(D01EntityScanner.Entity::key).toList());
    }

    @Test
    void i6HasNoFallbackToServerTimeWhenAsOfIsMissing() throws Exception {
        String source = "约定于 2026 年 6 月 30 日前偿还，尚欠本金 25,000 元。";
        var ledger = run(D01FieldSpecTest.spec(3), source, answer(DEADLINE).put("quote", "2026 年 6 月 30 日"));
        assertEquals(ASK, ledger.entries().get(DUE).status());
        assertEquals(ASK, ledger.entries().get(OVERDUE).status());
        assertTrue(ledger.gaps().valueStream().anyMatch(gap -> gap.path("path").asString().equals(AS_OF)));
    }

    @Test
    void conservesFourDatesThreeAmountsAndKeepsRepeatedOccurrences() throws Exception {
        String source = source();
        var ledger = run(D01FieldSpecTest.spec(3), source, loanReplies());
        var scanned = D01EntityScanner.scan(source);
        assertEquals(4, scanned.stream().filter(entity -> entity.key().kind() == Kind.DATE).count());
        assertEquals(3, scanned.stream().filter(entity -> entity.key().kind() == Kind.AMOUNT).count());
        assertEquals(2, scanned.stream().filter(entity -> entity.key().equals(new Key(Kind.AMOUNT, "30000")))
                .findFirst().orElseThrow().mentions().size());
        assertEquals(2, scanned.stream().filter(entity -> entity.key().equals(new Key(Kind.DATE, "2026-12-07")))
                .findFirst().orElseThrow().mentions().size());
        for (var entity : scanned) {
            boolean used = ledger.destinations().containsKey(entity.key());
            assertNotEquals(used, ledger.unusedEntities().contains(entity));
        }
        assertTrue(ledger.unusedEntities().stream().anyMatch(entity ->
                entity.key().equals(new Key(Kind.DATE, "2026-07-15"))));
        assertTrue(ledger.destinations().get(new Key(Kind.AMOUNT, "30000")).contains("facts.loan.actualAmount"));
    }

    @Test
    void scansAmountsWithContextAndCurrenciesWithoutMistakingAnAddressOrDateForMoney() {
        String source = "示例路 12 号。借款为 2 万。支付 1,500 美元，另有欧元 500，年利率 ３.５０％。"
                + "双方在二〇二六年一月十日签字。实际于 2026 年 2 月交付。";
        var keys = D01EntityScanner.scan(source).stream().map(D01EntityScanner.Entity::key).collect(Collectors.toSet());
        assertEquals(Set.of(new Key(Kind.AMOUNT, "20000"), new Key(Kind.AMOUNT, "1500"), new Key(Kind.AMOUNT, "500"),
                new Key(Kind.CURRENCY, "美元"), new Key(Kind.CURRENCY, "欧元"), new Key(Kind.RATE, "3.5"),
                new Key(Kind.DATE, "2026-01-10"), new Key(Kind.DATE, "2026-02")), keys);
    }

    @Test
    void aTestOnlyRuleCanComputeJulyFirstAnd159DaysUsingCaseAsOf() throws Exception {
        var template = D01FieldSpecTest.template(3);
        var spec = D01FieldSpecTest.load(template, D01FieldSpecTest.V3, """
                {"facts.overdue.since":{"derive":{"rule":"OVERDUE_NEXT_DAY","operation":"addDays",
                  "dependsOn":["facts.term.endDate"],"enabled":true}},
                 "facts.overdue.exists":{"derive":{"rule":"PAST_DEADLINE_WITH_BALANCE","operation":"compareDate",
                  "dependsOn":["facts.term.endDate","claims.principal.asOfDate"],"enabled":true}}}
                """);
        String source = "约定于 2026 年 6 月 30 日前归还。2026 年 8 月 10 日签署。"
                + "截至 2026 年 12 月 7 日尚欠本金 25,000 元。";
        var ledger = run(spec, source, answer(DEADLINE).put("quote", "2026 年 6 月 30 日"),
                answer(AS_OF).put("quote", "2026 年 12 月 7 日"),
                answer("signatures.0.date").put("quote", "2026 年 8 月 10 日"));
        assertDerived(ledger, SINCE, "2026-07-01");
        var span = ledger.entries().get(SINCE);
        assertEquals(159, ChronoUnit.DAYS.between(LocalDate.parse(span.value().asString()),
                LocalDate.parse(span.decision().asOf())));
        assertFalse(D01FieldSpecTest.spec(3).resolve(SINCE).field().rules().derive().enabled());
    }

    @Test
    void flagsAComputedProposalWithoutPassingJudgmentToTheModel() throws Exception {
        var spec = D01FieldSpecTest.spec(3);
        var client = stub(request -> {
            var fields = request.fields().stream().map(D01FillClient.Field::path).toList();
            assertTrue(fields.stream().noneMatch(Set.of(DUE, OVERDUE, TOTAL, SINCE)::contains));
            if (!request.repair() && request.group() == D01FieldSpec.Group.CLAIMS) {
                return reply(request, answer(TOTAL).put("quote", "1,000元"));
            }
            return reply(request);
        });
        var ledger = D01V3Completion.run(true, JSON.createObjectNode(), "本金1,000元。", spec, client, 6)
                .ledger().orElseThrow();
        assertEquals(ASK, ledger.entries().get(TOTAL).status());
        assertTrue(ledger.entries().get(TOTAL).rejections().contains(Reason.FIELD_OUTSIDE_REQUEST));
    }

    @Test
    void usesSignatureDateWhenTheBalanceDateIsAbsent() throws Exception {
        String source = "约定于 2026 年 6 月 30 日前还款。尚欠本金 2,000 元。2026 年 7 月 1 日签署。";
        var ledger = run(D01FieldSpecTest.spec(3), source, answer(DEADLINE).put("quote", "2026 年 6 月 30 日"),
                answer("signatures.0.date").put("quote", "2026 年 7 月 1 日"));
        assertDerived(ledger, DUE, "是");
        assertEquals("2026-07-01", ledger.entries().get(DUE).decision().asOf());
        assertEquals(List.of(DEADLINE, "signatures.0.date"), ledger.entries().get(DUE).decision().fieldDependencies());
    }

    @Test
    void verifiesExplicitOverdueDateAgainstComputedApplicability() throws Exception {
        var spec = D01FieldSpecTest.spec(3);
        String source = "约定于 2026 年 6 月 30 日前还款。尚欠本金 2,000 元。"
                + "明确自 2026 年 7 月 5 日逾期。2026 年 7 月 8 日签署。";
        var end = answer(DEADLINE).put("quote", "2026 年 6 月 30 日");
        var since = answer(SINCE).put("quote", "2026 年 7 月 5 日");
        var signed = answer("signatures.0.date").put("quote", "2026 年 7 月 8 日");
        var active = run(spec, source, end, since, signed);
        assertEquals(EXTRACTED, active.entries().get(SINCE).status());
        var inactive = run(spec, source, end, since);
        assertEquals(NOT_APPLICABLE, inactive.entries().get(SINCE).status());
        assertTrue(inactive.entries().get(SINCE).rejections().contains(Reason.FIELD_NOT_APPLICABLE));
    }

    @Test
    void explainsWhyAnOutOfRangeDerivedTotalWasDiscarded() throws Exception {
        String source = "请求偿还本金9,000,000,000,000,000元，并请求支付利息2,000,000,000,000,000元。";
        var ledger = run(D01FieldSpecTest.spec(3), source,
                answer(PRINCIPAL).put("quote", "9,000,000,000,000,000元"),
                answer("claims.interest.requested").put("quote", "请求支付利息"),
                answer("claims.interest.amount").put("quote", "2,000,000,000,000,000元"));
        assertEquals(EXTRACTED, ledger.entries().get(PRINCIPAL).status());
        assertEquals(EXTRACTED, ledger.entries().get("claims.interest.amount").status());
        assertEquals(ASK, ledger.entries().get(TOTAL).status());
        assertTrue(ledger.entries().get(TOTAL).rejections().contains(Reason.DERIVED_VALUE_INVALID));
        assertEquals(1, ledger.reasonCounts().get(Reason.DERIVED_VALUE_INVALID));
    }

    @Test
    void rejectsAnInterFieldDependencyCycle() throws Exception {
        var failure = assertThrows(D01FieldSpec.Failure.class, () -> D01FieldSpecTest.load(
                D01FieldSpecTest.template(3), D01FieldSpecTest.V3, """
                {"facts.term.endDate":{"derive":{"rule":"END","dependsOn":["facts.term.startDate"]}},
                 "facts.term.startDate":{"derive":{"rule":"START","dependsOn":["facts.term.endDate"]}}}
                """));
        assertEquals("INVALID_FIELD_SPEC", failure.code());
    }

    static JsonNode fixture() throws Exception {
        try (var input = Objects.requireNonNull(D01V3CompletionTest.class.getResourceAsStream("/golden/d01/scenarios.json"))) {
            return JSON.readTree(input).get(0);
        }
    }

    private static String source() throws Exception { return "📄" + fixture().path("source").asString(); }

    private static ObjectNode[] loanReplies() {
        var answers = new ArrayList<>(List.of(
                quote("parties.plaintiff.0.name", "虚构甲", "原告虚构甲"),
                quote("parties.defendant.0.name", "虚构乙", "被告虚构乙"),
                answer("parties.plaintiff.0.kind").put("quote", "自然人"),
                answer("parties.defendant.0.kind").put("quote", "自然人"),
                answer("parties.plaintiff.0.domicile").put("quote", "示例市清和路 12 号"),
                answer("parties.defendant.0.domicile").put("quote", "示例市安平路 28 号"),
                answer("facts.contract.signDate").put("quote", "2026年1月10日"),
                quote("facts.contract.lender", "虚构甲", "虚构乙向虚构甲借款"),
                quote("facts.contract.borrower", "虚构乙", "虚构乙向虚构甲借款"),
                quote("facts.loan.agreedAmount", "人民币 30,000 元", "借款人民币 30,000 元"),
                quote("facts.loan.actualAmount", "30,000 元", "一次性支付 30,000 元"),
                answer(DEADLINE).put("quote", "2026年6月30日"),
                answer("facts.repayment.principalPaid").put("quote", "5,000 元"),
                quote(PRINCIPAL, "人民币 25,000 元", "偿还借款本金人民币 25,000 元"),
                quote(AS_OF, "2026年12月7日", "截至 2026 年 12 月 7 日"),
                answer("facts.interest.hasAgreedRate").put("quote", "未约定利息"),
                answer("claims.interest.requested").put("quote", "不主张利息"),
                answer("facts.loan.provisionMethod").put("quote", "银行转账"),
                quote("signatures.0.signatory", "虚构甲", "虚构甲本人签字"),
                quote("signatures.0.mode", "签字", "虚构甲本人签字"),
                quote("signatures.0.date", "2026年12月7日", "签署日期为 2026 年 12 月 7 日")));
        var provision = answer("facts.provision.date");
        provision.putObject("relative").put("quote", "借款当日").put("anchor", "facts.contract.signDate");
        answers.add(provision);
        var evidence = answer("facts.evidenceList").put("context", "证据包括借条、借款转账记录和还款转账记录");
        evidence.putArray("parts").add("借条").add("借款转账记录").add("还款转账记录");
        answers.add(evidence);
        return answers.toArray(ObjectNode[]::new);
    }

    private static ObjectNode quote(String path, String quote, String context) {
        return answer(path).put("quote", quote).put("context", context);
    }

    static D01V3Ledger run(D01FieldSpec spec, String source, ObjectNode... answers) {
        var client = stub(request -> {
            if (request.repair()) return reply(request);
            return reply(request, java.util.Arrays.stream(answers)
                    .filter(item -> spec.resolve(item.path("path").asString()).field().group() == request.group())
                    .toArray(ObjectNode[]::new));
        });
        var legacy = JSON.createObjectNode().putArray("gaps");
        var run = D01V3Completion.run(true, legacy, source, spec, client, 6);
        assertSame(legacy, run.taskResult());
        return run.ledger().orElseThrow();
    }

    private static void assertDerived(D01V3Ledger ledger, String path, String expected) {
        Entry entry = ledger.entries().get(path);
        assertEquals(DERIVED, entry.status(), path);
        String value = entry.value().isNumber() ? entry.value().decimalValue().toPlainString() : entry.value().asString();
        assertEquals(expected, value, path);
    }
}

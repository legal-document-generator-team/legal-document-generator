package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

class CaseFactMappingTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void originalSaleKeepsBothPaymentMilestonesAndTheirArithmetic() throws Exception {
        String source = "买方星原设备有限公司向卖方澄禾机电有限公司采购 IR-25 型工业继电器 200 只，含税单价 120 元。"
                + "签约后 3 个工作日内支付 30% 预付款；卖方分别于 2026 年 12 月 16 日和 12 月 23 日各交付 100 只，"
                + "送至买方测试仓。买方在每批到货后 3 个工作日内核对型号、数量和外观，"
                + "第二批验收合格后 5 个工作日内付清余款。不合格品由卖方在接到通知后 5 个工作日内更换。";
        var result = extracted(source, template("D09", "original-v4"), false);
        assertTrue(result.path("complete").asBoolean(), result::toPrettyString);
        assertEquals("星原设备有限公司", value(result, "elements", "p6f1"));
        assertEquals("澄禾机电有限公司", value(result, "elements", "p8f1"));
        assertEquals("工业继电器", value(result, "elements", "goods1c2"));
        assertEquals("200", value(result, "elements", "goods1c7"));
        assertEquals("3 个工作", value(result, "elements", "p68f1"));
        assertEquals("24000", value(result, "derivedElements", "p43f1"));
        assertTrue(value(result, "elements", "p62f1").contains("12 月 23 日各交付 100 只"));
        String clause = value(result, "derivedElements", "p101f1");
        assertTrue(clause.contains("签约后 3 个工作日内支付 30% 预付款") && clause.contains("7200 元"), clause);
        assertTrue(clause.contains("第二批验收合格后 5 个工作日内付清余款") && clause.contains("16800 元"), clause);
        assertTrue(clause.contains("型号、数量和外观") && clause.contains("不合格品由卖方"), clause);
        assertEquals("", value(result, "elements", "p54x1"));
        assertTrue(result.path("fieldConflicts").isEmpty(), result::toPrettyString);
    }

    @Test
    void originalLeaseFillsExistingSlotsAndLeavesActualHandoverCountsBlank() throws Exception {
        String source = "出租人许言将示例市青禾路 18 号 2 栋 301 室出租给承租人陈予居住。"
                + "租期自 2027 年 1 月 1 日至 2027 年 12 月 31 日，月租 2,800 元，每月 5 日前支付当月租金，押金 2,800 元。"
                + "租期内水、电、燃气费由承租人承担，物业费由出租人承担。"
                + "双方在交付及退租时共同核对房屋状态照片、钥匙数量和水电表读数，签署交接清单。"
                + "退租结清费用后 5 个工作日内退还剩余押金。";
        var result = extracted(source, template("D10", "original-v3"), false);
        assertTrue(result.path("complete").asBoolean(), result::toPrettyString);
        assertEquals("许言", value(result, "elements", "p46f1"));
        assertEquals("陈予", value(result, "elements", "p57f1"));
        assertEquals("示例市青禾路 18 号 2 栋 301 室", value(result, "elements", "p69f1"));
        assertEquals("31", value(result, "elements", "p83f6"));
        assertEquals("2,800", value(result, "elements", "p87f1"));
        assertEquals("月", value(result, "derivedElements", "p88x1"));
        assertEquals("每月 5 日前", value(result, "elements", "p91f1"));
        assertEquals("2,800", value(result, "elements", "p99f1"));
        for (String fee : List.of("p104x1", "p105x2", "p105x3", "p105x8")) {
            assertEquals("选用", value(result, "derivedElements", fee), fee);
        }
        String clause = value(result, "derivedElements", "p195f1");
        assertTrue(clause.contains("在交付及退租时") && clause.contains("照片、钥匙数量和水电表读数")
                && clause.contains("签署交接清单") && clause.contains("5 个工作日内退还剩余押金"), clause);
        assertEquals("", value(result, "derivedElements", "p110x1"));
        assertEquals("", value(result, "elements", "inventory2c1"));
        assertEquals("", value(result, "elements", "inventory5c1"));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "D01_COURT_V6_CANDIDATE", matches = ".+")
    void courtAiExtractsFactsAndSuggestsOnlyTheRemainingPrincipal() throws Exception {
        var folder = java.nio.file.Path.of(System.getenv("D01_COURT_V6_CANDIDATE"));
        TemplateConfiguration config;
        try (var input = java.nio.file.Files.newInputStream(folder.resolve("D01-private-loan-candidate.json"))) {
            config = new TemplateConfigLoader().load(input);
        }
        String source = "林澄于 2026 年 3 月 10 日向周宁出借人民币 50,000 元，当天通过银行转账交付。"
                + "双方签了借条，约定 2026 年 9 月 10 日一次性归还，未约定利息。"
                + "周宁于 2026 年 9 月 5 日归还本金 10,000 元，剩余一直未还。"
                + "林澄于 2026 年 9 月 15 日通过微信催款。林澄现只要求周宁归还剩余本金，不主张利息。";
        var result = extracted(source, config, true);
        assertTrue(result.path("complete").asBoolean(), result::toPrettyString);
        assertEquals("林澄", value(result, "courtPrefillElements", "parties.plaintiff.0.name"), result::toPrettyString);
        assertEquals("周宁", value(result, "courtPrefillElements", "parties.defendant.0.name"));
        assertEquals("", value(result, "courtPrefillElements", "parties.plaintiff.0.domicile"));
        assertEquals("50000", value(result, "courtPrefillElements", "facts.loan.agreedAmount"));
        assertEquals("10000", value(result, "courtPrefillElements", "facts.repayment.principalPaid"));
        assertEquals("40000", value(result, "derivedElements", "claims.principal.amount"));
        assertEquals("无约定利率", value(result, "courtPrefillElements", "facts.interest.hasAgreedRate"));
        assertEquals("否", value(result, "courtPrefillElements", "claims.interest.requested"));
        assertEquals("", value(result, "derivedElements", "facts.repayment.interestPaid"));
        assertEquals("", value(result, "courtPrefillElements", "claims.interest.amount"));
        assertTrue(value(result, "courtPrefillElements", "facts.statement").contains("通过微信催款"));
        assertTrue(value(result, "courtPrefillElements", "facts.statement").contains("50,000 元"));
        assertEquals("", value(result, "courtPrefillElements", "facts.evidenceList"));
    }

    private static JsonNode extracted(String source, TemplateConfiguration config, boolean court) {
        return CaseFactExtraction.run(source, 0, config, (phase, input, checkpoint) -> {
            var response = JSON.createObjectNode();
            switch (phase) {
                case EXTRACT -> {
                    var facts = response.putArray("facts");
                    input.path("segments").forEach(segment -> {
                        String id = segment.path("id").asString();
                        if (input.path("targetSegmentIds").valueStream().anyMatch(target -> id.equals(target.asString()))) {
                            fact(facts, "原文事实", id, segment.path("text").asString());
                        }
                    });
                }
                case AUDIT -> {
                    response.putArray("facts");
                    var coverage = response.putArray("coverage");
                    input.path("targetSegmentIds").forEach(id ->
                            coverage.addObject().put("segmentId", id.asString()).put("status", "FACTS"));
                }
                case MAP -> {
                    var mappings = response.putArray("mappings");
                    if (court) {
                        assertTrue(input.path("fields").valueStream().anyMatch(field ->
                                "facts.statement".equals(field.path("path").asString())));
                        for (var item : input.path("facts")) {
                            var quote = item.path("evidence").get(0).path("quote").asString();
                            if (!quote.contains("现只要求")) {
                                var mapping = mappings.addObject().put("path", "facts.statement");
                                mapping.putArray("factIds").add(item.path("id").asString());
                                mapping.putArray("parts").add(quote);
                            }
                        }
                    }
                }
            }
            return response;
        }).result();
    }

    private static String value(JsonNode result, String array, String path) {
        return result.path(array).valueStream().filter(node -> path.equals(node.path("code").asString())).findFirst()
                .map(node -> node.path("suggestedValue").asString(node.path("value").asString())).orElse("");
    }

    static Stream<Arguments> contractCases() {
        return Stream.of(
                Arguments.of("D09", "buyer", "需方为虚构甲厂", "结算时双方核对箱号"),
                Arguments.of("D09", "seller", "供方为虚构乙厂", "仓库保留签收照片"),
                Arguments.of("D09", "goods", "工业密封件三箱", "双方保留抽检录像"),
                Arguments.of("D09", "quality", "按虚构样品的工艺生产", "样品存放在甲方办公室"),
                Arguments.of("D09", "packaging", "每件单独使用防潮袋", "不能使用回收箱"),
                Arguments.of("D09", "price", "总价人民币3200元", "经办人另有交接记录"),
                Arguments.of("D09", "settlement", "验收后七日付清", "不接受现场现金"),
                Arguments.of("D09", "delivery", "交付到示例仓库", "货车在北门登记"),
                Arguments.of("D09", "inspection", "到货后双方抽检", "双方保存抽检样品"),
                Arguments.of("D09", "warranty", "免费维修期为两年", "寄修留存运输凭证"),
                Arguments.of("D10", "lessor", "出租人为虚构甲", "双方留存钥匙照片"),
                Arguments.of("D10", "lessee", "承租人为虚构乙", "共同核对交接照片"),
                Arguments.of("D10", "dwelling", "房屋位于示例路8号", "门牌位置现场确认"),
                Arguments.of("D10", "use", "房屋仅作居住使用", "双方保留验房记录"),
                Arguments.of("D10", "subletting", "未经同意不得转租", "租客须保留交割单"),
                Arguments.of("D10", "term", "租期为一年", "续租需重新签约"),
                Arguments.of("D10", "rent", "月租金人民币1800元", "收款后双方核对凭证"),
                Arguments.of("D10", "deposit", "押金人民币1800元", "押金收据当面签收"),
                Arguments.of("D10", "handover", "退房时交还钥匙", "另约定共同核对交接照片"),
                Arguments.of("D10", "maintenance", "出租人负责结构维修", "预约维修须提前联系"));
    }

    @ParameterizedTest
    @MethodSource("contractCases")
    void independentFactsStayVisibleAlongsideMappedEvidence(String type, String path, String quote,
                                                            String supplemental) throws IOException {
        var source = "📄" + quote + "。" + supplemental + "。";
        var seen = new ArrayList<String>();
        var result = CaseFactExtraction.run(source, 9, template(type, "formal-v2"), (phase, input, checkpoint) -> {
            seen.add(phase.name());
            var response = JSON.createObjectNode();
            switch (phase) {
                case EXTRACT -> {
                    assertFalse(input.has("fields"));
                    fact(response.putArray("facts"), "主要约定", "s1", quote);
                }
                case AUDIT -> {
                    fact(response.putArray("facts"), "补充事实", "s2", supplemental);
                    response.putArray("coverage").addObject().put("segmentId", "s1").put("status", "FACTS");
                    response.withArray("coverage").addObject().put("segmentId", "s2").put("status", "FACTS");
                }
                case MAP -> {
                    assertTrue(input.path("fields").valueStream().anyMatch(field -> field.path("path").asString().equals(path)));
                    response.putArray("mappings").addObject().put("path", path).put("value", quote)
                            .putArray("factIds").add("f1");
                }
            }
            return response;
        });
        assertNull(result.failure());
        assertEquals(List.of("EXTRACT", "AUDIT", "MAP"), seen);
        assertEquals(9, result.result().path("sourceRevision").asInt());
        assertEquals(quote, result.result().path("elements").get(0).path("value").asString());
        if ("packaging".equals(path)) {
            var candidate = result.result().path("elements").get(0);
            assertEquals(quote + "。" + supplemental, candidate.path("suggestedValue").asString());
            assertEquals(List.of("f1", "f2"), candidate.path("factIds").valueStream().map(JsonNode::asString).toList());
            assertTrue(result.result().path("unmappedFactIds").isEmpty());
        } else {
            assertEquals("f2", result.result().path("unmappedFactIds").get(0).asString());
        }
        assertEquals(supplemental, result.result().path("sourceFacts").get(1).path("evidence").get(0).path("quote").asString());
        assertEquals(2, result.result().path("elements").get(0).path("source").path("startUtf16").asInt());
        assertEquals("additionalTerms", result.result().path("narrativePath").asString());
    }

    @Test
    void aTimeoutKeepsTheAlreadyMappedFieldsAndMarksTheRestPending() throws Exception {
        String source = java.util.stream.IntStream.range(0, 43).mapToObj(i -> "第" + i + "条虚构约定。")
                .collect(java.util.stream.Collectors.joining());
        var maps = new java.util.concurrent.atomic.AtomicInteger();
        var outcome = CaseFactExtraction.run(source, 3, template("D10", "formal-v2"), (phase, input, progress) -> {
            var output = JSON.createObjectNode();
            switch (phase) {
                case EXTRACT -> {
                    var facts = output.putArray("facts");
                    for (var segment : input.path("segments")) {
                        String id = segment.path("id").asString();
                        if (input.path("targetSegmentIds").valueStream().anyMatch(target -> id.equals(target.asString()))) {
                            String quote = segment.path("text").asString();
                            fact(facts, quote, id, quote);
                        }
                    }
                }
                case AUDIT -> {
                    output.putArray("facts");
                    var coverage = output.putArray("coverage");
                    input.path("targetSegmentIds").forEach(id ->
                            coverage.addObject().put("segmentId", id.asString()).put("status", "FACTS"));
                }
                case MAP -> {
                    if (maps.incrementAndGet() == 2) throw new com.cceased.legaldocuments.model.D01ModelClient.Failure("MODEL_TIMEOUT");
                    output.putArray("mappings").addObject().put("path", "handover").put("value", "第0条虚构约定。")
                            .putArray("factIds").add("f1");
                }
            }
            return output;
        });
        assertEquals("MODEL_TIMEOUT", outcome.failure());
        assertFalse(outcome.result().path("complete").asBoolean());
        assertEquals(43, outcome.result().path("sourceFacts").size());
        assertEquals("handover", outcome.result().path("elements").get(0).path("code").asString());
        assertEquals(11, outcome.result().path("pendingFactIds").size());
    }

    @Test
    void courtRoleWithoutAMatchingPartyRemainsVisibleAsAnUnmappedFact() throws IOException {
        String quote = "虚构甲称自己是出借人";
        String source = quote + "。";
        var facts = new java.util.LinkedHashMap<String, CaseFactExtraction.Fact>();
        facts.put("f1", new CaseFactExtraction.Fact("f1", "出借人陈述",
                List.of(new CaseFactExtraction.Reference("s1", quote, 0, quote.length()))));
        var mapping = new CaseFactMapping(source, D01FieldSpecTest.template(3), facts);
        var proposals = JSON.createArrayNode();
        proposals.addObject().put("path", "facts.contract.lender").put("value", "虚构甲").putArray("factIds").add("f1");
        assertTrue(mapping.accept(proposals, facts.keySet()));
        var result = JSON.createObjectNode().put("complete", true);
        mapping.project(result, List.copyOf(facts.values()));
        assertTrue(result.path("courtPrefillElements").isEmpty());
        assertTrue(result.path("derivedElements").isEmpty());
        assertEquals(List.of("f1"), result.path("unmappedFactIds").valueStream().map(JsonNode::asString).toList());
    }

    @Test
    void completesBothDefendantNamesDespiteWildcardPathsAndShortModelValues() throws Exception {
        String source = "📄被告陈明、李青。两名被告均为自然人。";
        var outcome = CaseFactExtraction.run(source, 8, D01FieldSpecTest.template(3), (phase, input, checkpoint) -> {
            var response = JSON.createObjectNode();
            switch (phase) {
                case EXTRACT -> {
                    fact(response.putArray("facts"), "两名被告", "s1", "被告陈明、李青");
                    fact(response.withArray("facts"), "主体类型", "s2", "两名被告均为自然人");
                }
                case AUDIT -> {
                    response.putArray("facts");
                    input.path("targetSegmentIds").forEach(id -> response.withArray("coverage").addObject()
                            .put("segmentId", id.asString()).put("status", "FACTS"));
                }
                case MAP -> {
                    var mappings = response.putArray("mappings");
                    mappings.addObject().put("path", "parties.defendant.*.name").put("value", "明")
                            .putArray("factIds").add("f1");
                    mappings.addObject().put("path", "parties.defendant.1.name").put("value", "青")
                            .putArray("factIds").add("f1");
                }
            }
            return response;
        });
        assertNull(outcome.failure());
        var elements = outcome.result().path("courtPrefillElements").valueStream().collect(
                java.util.stream.Collectors.toMap(item -> item.path("code").asString(), item -> item));
        assertEquals("陈明", elements.get("parties.defendant.0.name").path("value").asString());
        assertEquals("李青", elements.get("parties.defendant.1.name").path("value").asString());
        assertEquals("natural", elements.get("parties.defendant.0.kind").path("suggestedValue").asString());
        assertEquals("natural", elements.get("parties.defendant.1.kind").path("suggestedValue").asString());
        for (String path : List.of("parties.defendant.0.name", "parties.defendant.1.name")) {
            var field = elements.get(path);
            assertEquals(field.path("value").asString(), source.substring(field.at("/source/startUtf16").asInt(),
                    field.at("/source/endUtf16").asInt()));
        }
        assertEquals(2, outcome.result().path("sourceFacts").size());
        assertTrue(outcome.result().path("fieldConflicts").isEmpty());
    }

    @Test
    void emptyContractMappingRecoversTheSupportedBoundField() throws Exception {
        String quote = "交付至约定中转站";
        var outcome = CaseFactExtraction.run(quote + "。", 5, template("D09", "formal-v2"), (phase, input, checkpoint) -> {
            var response = JSON.createObjectNode();
            switch (phase) {
                case EXTRACT -> fact(response.putArray("facts"), "货物交付地点", "s1", quote);
                case AUDIT -> {
                    response.putArray("facts");
                    response.putArray("coverage").addObject().put("segmentId", "s1").put("status", "FACTS");
                }
                case MAP -> response.putArray("mappings");
            }
            return response;
        });
        assertNull(outcome.failure());
        assertEquals("delivery", outcome.result().at("/elements/0/code").asString());
        assertEquals(quote, outcome.result().at("/elements/0/value").asString());
        assertEquals("f1", outcome.result().at("/elements/0/factIds/0").asString());
    }

    @Test
    void preservesAtomicDetailsFromVerifiedCompoundLoanEvidence() throws Exception {
        String quote = "原告于2025年2月1日转账4500元";
        var outcome = CaseFactExtraction.run(quote + "。", 8, D01FieldSpecTest.template(3),
                (phase, input, checkpoint) -> {
                    var response = JSON.createObjectNode();
                    switch (phase) {
                        case EXTRACT -> fact(response.putArray("facts"), "转账日期及金额", "s1", quote);
                        case AUDIT -> {
                            response.putArray("facts");
                            response.putArray("coverage").addObject().put("segmentId", "s1").put("status", "FACTS");
                        }
                        case MAP -> response.putArray("mappings");
                    }
                    return response;
                });
        assertNull(outcome.failure());
        assertEquals(2, outcome.result().path("sourceFacts").size());
        assertEquals(Set.of("facts.provision.date", "facts.loan.actualAmount"), outcome.result()
                .path("courtPrefillElements").valueStream().map(item -> item.path("code").asString())
                .collect(java.util.stream.Collectors.toSet()));
        assertTrue(outcome.result().path("unmappedFactIds").isEmpty());
    }

    @Test
    void scannerKeepsSeparateOccurrencesOfTheSameAmount() {
        var items = D01EntityScanner.scan("6月还款3万元，7月再还款3万元；年利率３.５０％。");
        var amount = items.stream().filter(item -> item.key().equals(
                new D01EntityScanner.Key(D01EntityScanner.Kind.AMOUNT, "30000"))).findFirst().orElseThrow();
        assertEquals(2, amount.mentions().size());
        assertTrue(items.stream().anyMatch(item -> item.key().equals(
                new D01EntityScanner.Key(D01EntityScanner.Kind.RATE, "3.5"))));
    }

    private static void fact(tools.jackson.databind.node.ArrayNode items, String label, String segment, String quote) {
        items.addObject().put("label", label).putArray("evidence").addObject().put("segmentId", segment).put("quote", quote);
    }

    private static TemplateConfiguration template(String type, String version) throws IOException {
        try (var stream = CaseFactMappingTest.class.getResourceAsStream("/templates/" + type + "-" + version + ".json")) {
            return new TemplateConfigLoader().load(stream);
        }
    }
}

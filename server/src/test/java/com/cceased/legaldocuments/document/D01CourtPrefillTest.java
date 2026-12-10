package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtForm;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class D01CourtPrefillTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TemplateConfiguration COURT = template();

    @Test
    void acceptsNewTemplateFieldsAndKeepsUsefulExcerptsWithoutAField() {
        String input = "📄原告住所地为虚构清河路12号。被告住所地为虚构平安路28号。"
                + "双方约定30000元，当天转账30000元。截至2026 年 12 月 7 日尚欠本金25000元。"
                + "不主张利息。对账时双方保存了微信记录。服务器回执编号为虚构E-7。";
        JsonNode model = JSON.readTree("""
                {"excerpts":[
                  {"quote":"虚构清河路12号","path":"parties.plaintiff.0.domicile"},
                  {"quote":"虚构平安路28号","path":"parties.defendant.0.domicile"},
                  {"quote":"30000元","path":"facts.loan.agreedAmount","context":"约定30000元"},
                  {"quote":"30000元","path":"facts.provision.amount","context":"当天转账30000元"},
                  {"quote":"2026 年 12 月 7 日","path":"claims.principal.asOfDate"},
                  {"quote":"25000元","path":"claims.principal.amount"},
                  {"quote":"不主张利息","path":"claims.interest.requested","options":["否"]},
                  {"quote":"虚构E-7","path":"facts.caseSpecificReceipt"},
                  {"quote":"对账时双方保存了微信记录"}
                ]}
                """);
        var result = review(input, model);
        var excerpts = result.path("courtPrefillElements");
        assertEquals(8, excerpts.size());
        var byPath = excerpts.valueStream().collect(java.util.stream.Collectors.toMap(
                item -> item.path("code").asString(), item -> item));
        assertEquals(input.indexOf("30000元"), byPath.get("facts.loan.agreedAmount").path("source").path("startUtf16").asInt());
        assertEquals(input.lastIndexOf("30000元"), byPath.get("facts.provision.amount").path("source").path("startUtf16").asInt());
        assertEquals("虚构E-7", byPath.get("facts.caseSpecificReceipt").path("value").asString());
        assertEquals("否", byPath.get("claims.interest.requested").path("suggestedValue").asString());
        assertEquals(1, result.path("unmappedFactIds").size());
        for (var item : excerpts) {
            var source = item.path("source");
            assertEquals("INPUT", source.path("kind").asString());
            assertEquals(item.path("value").asString(),
                    input.substring(source.path("startUtf16").asInt(), source.path("endUtf16").asInt()));
        }
    }

    @Test
    void keepsUncertainMappingsAsExcerptsAndDropsInventedText() {
        String input = "还款30000元，出借30000元。尚欠本金3万元。原告甲。明确不主张利息。";
        var model = JSON.readTree("""
                {"excerpts":[
                  {"quote":"30000元","path":"facts.loan.agreedAmount"},
                  {"quote":"3","path":"claims.principal.amount"},
                  {"quote":"原告甲","path":"parties.plaintiff.25.domicile"},
                  {"quote":"不主张利息","path":"claims.interest.requested","options":["有时"]},
                  {"quote":"编造的地址","path":"parties.plaintiff.0.domicile"}
                ]}
                """);
        var result = review(input, model);
        assertEquals(0, result.path("courtPrefillElements").size());
        assertEquals(4, result.path("unmappedFactIds").size());
    }

    @Test
    void aNegatedStatementCannotGroundTheOppositeChoice() {
        String input = "原告明确不主张利息。";
        var candidates = JSON.readTree("""
                {"excerpts":[
                  {"path":"claims.interest.requested","quote":"不主张利息","options":["是"]},
                  {"path":"claims.interest.requested","quote":"不主张利息","options":["否"]}
                ]}
                """);
        var result = review(input, candidates);
        assertEquals(0, result.path("fieldConflicts").size());
        assertEquals(1, result.path("courtPrefillElements").size());
        assertEquals("否", result.path("courtPrefillElements").get(0).path("suggestedValue").asString());
    }

    private static JsonNode review(String input, JsonNode response) {
        var facts = new java.util.LinkedHashMap<String, CaseFactExtraction.Fact>();
        var mappings = JSON.createArrayNode();
        for (var item : response.path("excerpts")) {
            String quote = item.path("quote").asString();
            int first = input.indexOf(quote);
            if (first < 0) continue;
            String context = item.path("context").asString();
            int at = context.isEmpty() ? first : input.indexOf(context) + context.indexOf(quote);
            String id = "f" + (facts.size() + 1);
            var witnesses = new java.util.ArrayList<CaseFactExtraction.Reference>();
            witnesses.add(new CaseFactExtraction.Reference("s1", quote, at, at + quote.length()));
            if (context.isEmpty() && input.indexOf(quote, first + quote.length()) >= 0) {
                int last = input.lastIndexOf(quote);
                witnesses.add(new CaseFactExtraction.Reference("s1", quote, last, last + quote.length()));
            }
            facts.put(id, new CaseFactExtraction.Fact(id, quote, witnesses));
            if (!item.has("path")) continue;
            var candidate = mappings.addObject().put("path", item.path("path").asString()).put("value", quote);
            candidate.putArray("factIds").add(id);
            if (item.has("options")) candidate.set("options", item.path("options"));
        }
        var mapping = new CaseFactMapping(input, COURT, facts);
        mapping.accept(mappings, facts.keySet());
        var result = JSON.createObjectNode();
        mapping.project(result, List.copyOf(facts.values()));
        return result;
    }

    private static TemplateConfiguration template() {
        var sections = Map.of("facts", "事实", "parties", "当事人", "claims", "诉讼请求");
        var form = new CourtForm("1".repeat(64), List.of("{{facts.loan.agreedAmount}}"), List.of(
                field("facts.loan.agreedAmount", CourtFieldType.AMOUNT),
                field("facts.provision.amount", CourtFieldType.AMOUNT),
                field("parties.plaintiff.*.domicile", CourtFieldType.TEXT),
                field("parties.defendant.*.domicile", CourtFieldType.TEXT),
                field("claims.principal.amount", CourtFieldType.AMOUNT),
                field("claims.principal.asOfDate", CourtFieldType.DATE),
                new CourtField("claims.interest.requested", "是否主张利息", CourtFieldType.CHOICE,
                        false, List.of("是", "否"), null, null),
                field("facts.caseSpecificReceipt", CourtFieldType.TEXT)));
        return new TemplateConfiguration("synthetic-court", "D01", 1, "虚构来源", "虚构用途", List.of(),
                List.copyOf(sections.keySet()), new TemplateConfiguration.Layout("虚构起诉状", sections, form));
    }

    private static CourtField field(String path, CourtFieldType type) {
        return new CourtField(path, path, type, false, List.of(), null, null);
    }
}

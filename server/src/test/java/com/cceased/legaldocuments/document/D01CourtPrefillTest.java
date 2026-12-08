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
        var result = D01ModelTasks.extractResult(model, input, 8, COURT);

        assertNotNull(result);
        assertEquals(8, result.path("sourceRevision").asLong());
        var facts = result.path("elements");
        assertEquals(3, facts.size());
        assertEquals(input.indexOf("30000元"), facts.path(0).path("source").path("startUtf16").asInt());
        assertEquals(input.lastIndexOf("30000元"), facts.path(1).path("source").path("startUtf16").asInt());
        assertEquals("facts.caseSpecificReceipt", facts.path(2).path("code").asString());
        var excerpts = result.path("courtPrefillElements");
        assertEquals(6, excerpts.size());
        assertEquals("parties.plaintiff.0.domicile", excerpts.path(0).path("code").asString());
        assertEquals("parties.defendant.0.domicile", excerpts.path(1).path("code").asString());
        assertEquals("否", excerpts.path(4).path("suggestedValue").asString());
        assertEquals("", excerpts.path(5).path("code").asString());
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
        var excerpts = D01ModelTasks.extractResult(model, input, 0, COURT).path("courtPrefillElements");
        assertEquals(4, excerpts.size());
        assertTrue(excerpts.valueStream().allMatch(item -> item.path("code").asString().isEmpty()));
        assertNull(D01ModelTasks.extractResult(JSON.readTree("{\"excerpts\":42}"), input, 0, COURT));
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

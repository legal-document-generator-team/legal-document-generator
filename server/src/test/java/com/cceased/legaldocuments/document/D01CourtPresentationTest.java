package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class D01CourtPresentationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void previewAndReviewedBodyGroupPartiesAndResolveReferencesWithoutChangingFrozenValues() throws Exception {
        var template = new TemplateConfiguration("court-preview-fixture", "D01", 3, "虚构来源", "虚构用途",
                List.of(), List.of("parties", "claims", "facts", "signatures"),
                new TemplateConfiguration.Layout("虚构法院文书", Map.of("parties", "当事人", "claims", "诉讼请求",
                        "facts", "事实与理由", "signatures", "具状人及日期"),
                        new TemplateConfiguration.CourtForm("1".repeat(64), List.of("{{facts.otherMatters}}"), List.of(
                                field("parties.plaintiff.*.id", "当事人编号", CourtFieldType.TEXT),
                                type("parties.plaintiff.*.kind"),
                                field("parties.plaintiff.*.name", "姓名或名称", CourtFieldType.TEXT),
                                field("parties.defendant.*.id", "当事人编号", CourtFieldType.TEXT),
                                type("parties.defendant.*.kind"),
                                field("parties.defendant.*.name", "姓名或名称", CourtFieldType.TEXT),
                                new CourtField("parties.agentPresence", "有无代理人", CourtFieldType.CHOICE,
                                        false, List.of("有", "无"), null, null),
                                field("parties.agents.*.principalRefs", "受委托当事人", CourtFieldType.REFERENCES),
                                field("claims.principal.amount", "尚欠本金", CourtFieldType.AMOUNT),
                                field("facts.otherMatters", "其他需要说明的内容", CourtFieldType.TEXT),
                                field("signatures.*.signatory", "具状人姓名或名称", CourtFieldType.TEXT)))));
        var input = JSON.readTree("""
                {"parties":{"plaintiff":[{"id":"fixture-1","kind":"natural","name":"虚构甲"}],
                            "defendant":[{"id":"fixture-2","kind":"organization","name":"虚构乙单位"}],
                            "agentPresence":"有","agents":[{"principalRefs":["fixture-1"]}]},
                 "claims":{"principal":{"amount":25}},"facts":{"otherMatters":"虚构补充正文\\n第二段"},
                 "signatures":[{"signatory":"虚构甲"}]}
                """);
        Map<String, JsonNode> values = Map.of("parties", input.path("parties"), "claims", input.path("claims"),
                "facts", input.path("facts"), "signatures", input.path("signatures"));

        var preview = DraftSections.preview(template, values, UUID.randomUUID(), 1).sections();
        assertEquals(List.of("原告", "被告", "当事人", "委托诉讼代理人", "诉讼请求", "具状人及日期", "其他需要说明的内容"),
                preview.stream().map(DraftSections.Section::title).toList());
        assertTrue(preview.getFirst().text().contains("当事人类型：自然人"));
        assertTrue(preview.get(1).text().contains("当事人类型：法人或非法人组织"));
        assertTrue(preview.get(3).text().contains("受委托当事人：原告「虚构甲」"));
        assertEquals(List.of(new DraftSections.Section("otherMatters", "其他需要说明的内容",
                        "虚构补充正文\n第二段", true)), preview.stream().filter(DraftSections.Section::editable).toList());

        var reviewed = D01ReviewedContent.fromValues(template, values);
        assertTrue(reviewed.body().contains("\n\n原告\n当事人类型：自然人\n姓名或名称：虚构甲"));
        assertTrue(reviewed.body().contains("\n\n诉讼请求\n尚欠本金：25"));
        assertTrue(reviewed.body().contains("其他需要说明的内容：虚构补充正文\n第二段"));
        assertFalse(reviewed.body().contains("fixture-"));
        assertFalse(preview.stream().anyMatch(section -> section.text().contains("fixture-")));
        assertEquals(input.path("parties"), reviewed.elements().get(0).path("value"));
    }

    private static CourtField type(String path) {
        return new CourtField(path, "当事人类型", CourtFieldType.CHOICE,
                false, List.of("natural", "organization"), null, null);
    }

    private static CourtField field(String path, String label, CourtFieldType type) {
        return new CourtField(path, label, type, false, List.of(), null, null);
    }
}

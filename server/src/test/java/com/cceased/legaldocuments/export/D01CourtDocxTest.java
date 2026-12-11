package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.document.D01CourtContent;
import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtForm;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

class D01CourtDocxTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void retainsPartsAndFillsRepeatsWithoutReevaluatingUserText() throws Exception {
        byte[] original = packageWith("""
                <w:tbl><w:tblPr><w:tblBorders/></w:tblPr>
                <w:tr><w:tc><w:p><w:r><w:t>{{#parties.plaintiff.natural}}{{.name}}</w:t></w:r></w:p></w:tc></w:tr>
                <w:tr><w:tc><w:p><w:r><w:t>{{#parties.plaintiff.organization}}{{.name}}</w:t></w:r></w:p></w:tc></w:tr>
                </w:tbl><w:p><w:r><w:t>是{{claims.agree=是}} 否{{claims.agree=否}} {{claims.amount}}</w:t></w:r></w:p>
                <w:sectPr><w:pgMar w:left="1000"/></w:sectPr>
                """);
        var layout = new CourtForm(sha(original), List.of("{{#parties.plaintiff.natural}}",
                "{{#parties.plaintiff.organization}}", "{{.name}}", "{{claims.agree=是}}", "{{claims.agree=否}}",
                "{{claims.amount}}"), List.of());
        var data = JSON.readTree("""
                {"parties":{"plaintiff":[{"kind":"organization","name":"虚构组织"},
                    {"kind":"natural","name":"虚构甲 & <当事人> {{claims.amount}}\\n第二行"}]},
                 "claims":{"agree":"否","amount":1234567890.12}}
                """);
        var result = unzip(D01CourtDocx.render(layout, original, data));
        assertEquals("<fixture-styles/>", result.get("word/styles.xml"));
        String xml = result.get("word/document.xml");
        assertTrue(xml.contains("<w:tblBorders"));
        assertTrue(xml.contains("w:left=\"1000\""));
        assertTrue(xml.indexOf("虚构组织") < xml.indexOf("虚构甲"));
        assertTrue(xml.contains("虚构甲 &amp; &lt;当事人&gt; {{claims.amount}}"));
        assertTrue(xml.contains("<w:br") && xml.contains("第二行"));
        assertTrue(xml.contains("是□ 否☑ 1234567890.12"));
    }

    @Test
    void courtLayoutV2KeepsBothOriginalPartyRowsAndFillsOnlyTheSelectedType() throws Exception {
        byte[] original = packageWith("""
                <w:tbl>
                <w:tr><w:tc><w:tcPr><w:gridSpan w:val="2"/></w:tcPr><w:p><w:r>
                <w:t>{{#parties.plaintiff.natural}}自然人：{{.name}}</w:t></w:r></w:p></w:tc></w:tr>
                <w:tr><w:tc><w:p><w:r><w:t>{{#parties.plaintiff.organization}}法人：{{.name}}</w:t></w:r></w:p></w:tc></w:tr>
                </w:tbl>
                """);
        var slots = List.of("{{#parties.plaintiff.natural}}", "{{#parties.plaintiff.organization}}", "{{.name}}");
        var layout = new CourtForm(sha(original), slots, List.of(), true);
        var data = JSON.readTree("""
                {"parties":{"plaintiff":[{"kind":"organization","name":"虚构组织"},{"kind":"natural","name":"虚构甲"}]}}
                """);
        var xml = unzip(D01CourtDocx.render(layout, original, data)).get("word/document.xml");
        assertEquals(4, xml.split("<w:tr>", -1).length - 1);
        assertEquals(2, xml.split("<w:gridSpan ", -1).length - 1);
        assertTrue(xml.contains("自然人：</w:t>") && xml.contains("法人：</w:t>"));
        assertTrue(xml.contains("法人：虚构组织") && xml.contains("自然人：虚构甲"));
        assertFalse(xml.contains("自然人：虚构组织") || xml.contains("法人：虚构甲"));

        var legacy = new CourtForm(sha(original), slots, List.of());
        var legacyXml = unzip(D01CourtDocx.render(legacy, original, data)).get("word/document.xml");
        assertEquals(2, legacyXml.split("<w:tr>", -1).length - 1);
    }

    @Test
    void courtLayoutV2ExpandsOnlyFilledParagraphsWithExcessiveCellIndents() throws Exception {
        byte[] original = packageWith("""
                <w:tbl><w:tr><w:tc><w:tcPr><w:tcW w:type="dxa" w:w="7000"/></w:tcPr>
                <w:p><w:pPr><w:ind w:left="80" w:right="6000"/></w:pPr><w:r><w:t>{{facts.lender}}</w:t></w:r></w:p>
                <w:p><w:pPr><w:ind w:right="6100"/></w:pPr><w:r><w:t>{{facts.blank}}</w:t></w:r></w:p>
                <w:p><w:pPr><w:ind w:right="6200"/></w:pPr><w:r><w:t>{{facts.choice=是}}</w:t></w:r></w:p>
                <w:p><w:pPr><w:ind w:right="1000"/></w:pPr><w:r><w:t>{{facts.borrower}}</w:t></w:r></w:p>
                </w:tc><w:tc><w:tcPr><w:tcW w:type="pct" w:w="7000"/></w:tcPr>
                <w:p><w:pPr><w:ind w:right="6300"/></w:pPr><w:r><w:t>{{facts.other}}</w:t></w:r></w:p>
                </w:tc></w:tr></w:tbl>
                """);
        var slots = List.of("{{facts.lender}}", "{{facts.blank}}", "{{facts.choice=是}}",
                "{{facts.borrower}}", "{{facts.other}}");
        var data = JSON.readTree("""
                {"facts":{"lender":"虚构出借人","blank":"","choice":"是",
                          "borrower":"虚构借款人","other":"虚构其他内容"}}
                """);
        var v2 = new CourtForm(sha(original), slots, List.of(), true);
        String xml = unzip(D01CourtDocx.render(v2, original, data)).get("word/document.xml");
        assertTrue(xml.contains("虚构出借人") && xml.contains("w:left=\"80\""));
        assertFalse(xml.contains("w:right=\"6000\""));
        assertTrue(xml.contains("w:right=\"6100\"") && xml.contains("w:right=\"6200\"")
                && xml.contains("w:right=\"1000\"") && xml.contains("w:right=\"6300\""));

        var legacy = new CourtForm(sha(original), slots, List.of());
        String legacyXml = unzip(D01CourtDocx.render(legacy, original, data)).get("word/document.xml");
        assertTrue(legacyXml.contains("w:right=\"6000\""));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_NARRATIVE_CANDIDATE", matches = ".+")
    void writesBothStatementsInTheCourtFormAndPreservesOriginalTypography() throws Exception {
        Path folder = Path.of(System.getenv("D01_COURT_NARRATIVE_CANDIDATE"));
        TemplateConfiguration config;
        try (var input = Files.newInputStream(folder.resolve("D01-private-loan-candidate.json"))) {
            config = new TemplateConfigLoader().load(input);
        }
        assertEquals(5, config.versionNo());
        var values = fictionalValues(config);
        var plaintiff = (ObjectNode) values.at("/parties/plaintiff/0");
        var defendant = (ObjectNode) values.at("/parties/defendant/0");
        plaintiff.put("name", "陈明").put("domicile", "示例市明德区清和路 12 号");
        defendant.put("name", "周宁").put("domicile", "示例市明德区安平路 28 号");
        ((ObjectNode) values.path("claims")).put("statement", "请求判令被告周宁偿还借款本金人民币 25,000 元。\n不主张利息。")
                .put("totalCurrency", "人民币（CNY）").put("totalAmount", 25000);
        ((ObjectNode) values.at("/claims/principal")).put("asOfDate", "2026-12-07").put("amount", 25000);
        ((ObjectNode) values.path("facts")).put("statement",
                "2026年1月10日，周宁向陈明借款人民币 30,000 元。\n2026年7月15日归还本金人民币 5,000 元。");
        ((ObjectNode) values.at("/facts/contract")).put("lender", "陈明").put("borrower", "周宁");
        ((ObjectNode) values.at("/facts/loan")).put("agreedAmount", 30000).put("actualAmount", 30000);
        ((ObjectNode) values.at("/facts/provision")).put("date", "2026-01-10").put("amount", 30000);
        ((ObjectNode) values.at("/signatures/0")).put("signatory", "陈明").put("date", "2026-12-07");
        assertTrue(D01CourtContent.matchesFrozen(config, values), values::toPrettyString);
        byte[] output = new D01CourtDocx(folder).render(config.layout().courtForm(), values);
        var result = unzip(output);
        String xml = result.get("word/document.xml");
        assertEquals(6, xml.split("<w:tbl[ >]", -1).length - 1);
        assertTrue(xml.contains("出生日期：      年        月         日"));
        assertTrue(xml.contains("示例市明德区安平路 28 号") && xml.contains("经常居住地："));
        assertTrue(xml.contains("出借人：陈明") && xml.contains("借款人：周宁"));
        assertTrue(xml.indexOf("可完整表述诉讼请求") < xml.indexOf("请求判令被告周宁"));
        assertTrue(xml.indexOf("可完整表述纠纷涉及的事实与理由") < xml.indexOf("周宁向陈明借款"));
        assertTrue(xml.contains("方正小标宋_GBK"));
        assertFalse(xml.contains("{{"));
        var template = unzip(Files.readAllBytes(folder.resolve(config.layout().courtForm().sha256() + ".docx")));
        assertEquals(template.get("word/styles.xml"), result.get("word/styles.xml"));
        Files.write(folder.resolve("d01-chen-zhou-reviewed.docx"), output);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_V6_CANDIDATE", matches = ".+")
    void rendersEachSignatureDateOnItsOwnLine() throws Exception {
        var folder = Path.of(System.getenv("D01_COURT_V6_CANDIDATE"));
        TemplateConfiguration config;
        try (var input = Files.newInputStream(folder.resolve("D01-private-loan-candidate.json"))) {
            config = new TemplateConfigLoader().load(input);
        }
        assertEquals(6, config.versionNo());
        var values = fictionalValues(config);
        var signers = (tools.jackson.databind.node.ArrayNode) values.path("signatures");
        var first = (ObjectNode) signers.get(0);
        first.put("signatory", "陈明").put("date", "2026-12-07");
        for (int count : List.of(1, 2)) {
            if (count == 2) signers.add(first.deepCopy().put("signatory", "用于验证法院原表版式的虚构长名称测试机构"));
            var output = new D01CourtDocx(folder).render(config.layout().courtForm(), values);
            var xml = unzip(output).get("word/document.xml");
            var signatureParagraphs = java.util.regex.Pattern.compile("<w:p(?: |>)((?:(?!<w:p(?: |>)|</w:p>).)*)</w:p>", java.util.regex.Pattern.DOTALL)
                    .matcher(xml).results().map(match -> match.group(1))
                    .filter(body -> body.contains("具状人（签字、盖章") && body.contains("日期：")).toList();
            assertEquals(count, signatureParagraphs.size());
            for (var paragraph : signatureParagraphs) {
                assertTrue(paragraph.lastIndexOf("<w:br", paragraph.indexOf("日期：")) > paragraph.indexOf("具状人"));
            }
            Files.write(folder.resolve("d01-signature-" + count + ".docx"), output);
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_V7_CANDIDATE", matches = ".+")
    void exportsOnlyTheSignatureNameAndKeepsTheDateBreak() throws Exception {
        var folder = Path.of(System.getenv("D01_COURT_V7_CANDIDATE"));
        TemplateConfiguration config;
        try (var input = Files.newInputStream(folder.resolve("D01-private-loan-candidate.json"))) {
            config = new TemplateConfigLoader().load(input);
        }
        assertEquals(7, config.versionNo());
        var values = fictionalValues(config);
        ((ObjectNode) values.at("/signatures/0")).put("signatory", "陈明").put("mode", "签字").put("date", "2026-12-07");
        var output = new D01CourtDocx(folder).render(config.layout().courtForm(), values);
        var body = unzip(output).get("word/document.xml");
        assertTrue(body.contains("具状人（签字、盖章"));
        assertTrue(body.contains("陈明"));
        assertFalse(body.contains("陈明（签字）") || body.contains(">（签字）<"));
        assertTrue(new String(body).matches("(?s).*陈明</w:t>.*?<w:br[^>]*>.*?日期：2026-12-07.*"));
        Files.write(folder.resolve("D01-v7-signature.docx"), output);
    }

    @Test
    void rejectsTamperedDigestAndMissingFillLocation() throws Exception {
        byte[] bytes = packageWith("<w:p><w:r><w:t>{{facts.body}}</w:t></w:r></w:p>");
        var data = JSON.readTree("{\"facts\":{\"body\":\"虚构\"}}");
        assertThrows(IOException.class, () -> D01CourtDocx.render(
                new CourtForm("0".repeat(64), List.of("{{facts.body}}"), List.of()), bytes, data));
        assertThrows(IOException.class, () -> D01CourtDocx.render(
                new CourtForm(sha(bytes), List.of("{{facts.missing}}"), List.of()), bytes, data));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_SIGNATURE_CANDIDATE", matches = ".+")
    void originalCourtSignatureRetainsTypographyAndDateParagraph() throws Exception {
        Path folder = Path.of(System.getenv("D01_COURT_SIGNATURE_CANDIDATE"));
        TemplateConfiguration config;
        try (var input = Files.newInputStream(folder.resolve("D01-private-loan-candidate.json"))) {
            config = new TemplateConfigLoader().load(input);
        }
        assertEquals(4, config.versionNo());
        ObjectNode values = fictionalValues(config);
        assertTrue(D01CourtContent.matchesFrozen(config, values));
        var result = unzip(new D01CourtDocx(folder).render(config.layout().courtForm(), values));
        String signature = java.util.Arrays.stream(result.get("word/document.xml").split("</w:p>"))
                .filter(text -> text.contains("具状人（签字、盖章") && text.contains("日期："))
                .findFirst().orElseThrow();
        assertTrue(signature.contains("w:eastAsia=\"方正小标宋_GBK\""));
        assertTrue(signature.contains("w:sz w:val=\"30\"") && signature.contains("w:left=\"5379\""));
        assertFalse(signature.contains("<w:br") || signature.contains("________"));
        assertTrue(result.containsKey("word/fonts/font1.odttf"));
        var signers = (tools.jackson.databind.node.ArrayNode) values.path("signatures");
        var second = (ObjectNode) signers.get(0).deepCopy();
        second.put("signatory", "虚构原告甲在多名具状人和机构长名称场景下使用的测试名称");
        signers.add(second);
        byte[] longName = new D01CourtDocx(folder).render(config.layout().courtForm(), values);
        String rendered = unzip(longName).get("word/document.xml");
        assertEquals(2, rendered.split("具状人（签字、盖章", -1).length - 1);
        assertTrue(rendered.contains(second.path("signatory").asString()));
        Files.write(folder.resolve("fictional-signature-long.docx"), longName);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_CANDIDATE", matches = ".+")
    void rendersArchivedCourtCandidateWithFictionalNormalAndLongInputs() throws Exception {
        Path folder = Path.of(System.getenv("D01_COURT_CANDIDATE"));
        var config = new TemplateConfigLoader().load(Files.newInputStream(folder.resolve("D01-private-loan-candidate.json")));
        var layout = config.layout().courtForm();
        ObjectNode root = fictionalValues(config);
        var parties = (ObjectNode) root.get("parties");
        assertTrue(D01CourtContent.matchesFrozen(config, root), root::toPrettyString);
        byte[] normal = new D01CourtDocx(folder).render(layout, root);
        String xml = unzip(normal).get("word/document.xml");
        assertEquals(6, xml.split("<w:tbl[ >]", -1).length - 1);
        assertTrue(xml.contains("虚构原告甲") && xml.contains("虚构被告乙")
                && xml.contains("虚构借据、虚构转账凭证") && xml.contains("1000.25"));
        assertFalse(xml.contains("{{"));
        Files.write(folder.resolve("fictional-normal.docx"), normal);
        var plaintiffs = (tools.jackson.databind.node.ArrayNode) parties.get("plaintiff");
        var duplicate = (ObjectNode) plaintiffs.get(0).deepCopy();
        duplicate.put("id", "fictional-p2").put("name", "虚构原告丙");
        plaintiffs.add(duplicate);
        ((ObjectNode) root.get("facts")).put("otherMatters", ("这是一段用于核对表格扩展的虚构事实。".repeat(8) + "\n").repeat(16));
        assertTrue(D01CourtContent.matchesFrozen(config, root));
        Files.write(folder.resolve("fictional-long.docx"), new D01CourtDocx(folder).render(layout, root));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "D01_COURT_COMPACT_CANDIDATE", matches = ".+")
    void compactCourtAllowsPrincipalOnlyAndValidatesSelectedDetails() throws Exception {
        Path folder = Path.of(System.getenv("D01_COURT_COMPACT_CANDIDATE"));
        TemplateConfiguration config;
        try (var input = Files.newInputStream(folder.resolve("D01-private-loan-candidate.json"))) {
            config = new TemplateConfigLoader().load(input);
        }
        assertEquals(3, config.versionNo());
        var root = fictionalValues(config);
        var interest = (ObjectNode) root.path("claims").path("interest");
        assertEquals("否", interest.path("requested").asString());
        assertTrue(interest.path("amount").isMissingNode());
        assertTrue(root.path("parties").path("plaintiff").path(0).path("gender").isMissingNode());
        assertTrue(root.path("parties").path("defendant").path(0).path("gender").isMissingNode());
        assertTrue(root.path("parties").path("agentPresence").isMissingNode());
        assertTrue(root.path("facts").path("contract").path("name").isMissingNode());
        assertTrue(D01CourtContent.matchesFrozen(config, root), root::toPrettyString);

        byte[] principalOnly = new D01CourtDocx(folder).render(config.layout().courtForm(), root);
        String xml = unzip(principalOnly).get("word/document.xml");
        assertTrue(xml.contains("虚构原告甲") && xml.contains("1000.25") && !xml.contains("{{"));
        Files.write(folder.resolve("fictional-principal-only.docx"), principalOnly);

        interest.put("requested", "是");
        assertFalse(D01CourtContent.matchesFrozen(config, root));
        interest.put("amount", new BigDecimal("24.01")).put("asOfDate", "2026-01-03")
                .put("calculation", "虚构利息计算方式").put("toActualPayment", "否");
        assertTrue(D01CourtContent.matchesFrozen(config, root));
        assertTrue(unzip(new D01CourtDocx(folder).render(config.layout().courtForm(), root))
                .get("word/document.xml").contains("24.01"));

        ((ObjectNode) root.path("facts")).putObject("guarantee").put("signed", "是");
        assertFalse(D01CourtContent.matchesFrozen(config, root));
        ((ObjectNode) root.path("facts").path("guarantee")).put("signed", "否");
        assertTrue(D01CourtContent.matchesFrozen(config, root));
        interest.put("requested", "否");
        assertFalse(D01CourtContent.matchesFrozen(config, root));
    }

    static ObjectNode fictionalValues(TemplateConfiguration config) {
        var root = JSON.createObjectNode();
        for (String section : config.sections()) {
            if ("signatures".equals(section)) root.putArray(section).addObject();
            else root.putObject(section);
        }
        var parties = (ObjectNode) root.get("parties");
        for (String role : List.of("plaintiff", "defendant")) {
            parties.putArray(role).addObject();
        }
        for (var field : config.layout().courtForm().fields()) {
            String path = field.path().replace(".*.", ".0.");
            var parts = path.split("\\.");
            if (path.startsWith("parties.agents.") || path.startsWith("parties.thirdParty.")) continue;
            if (field.when() != null && !field.equalsValue().equals(
                    get(root, field.when().replace(".*.", ".0.")).asString(""))) continue;
            if (!field.required()) continue;
            var target = ensureParent(root, parts);
            String key = parts[parts.length - 1];
            switch (field.type()) {
                case CHOICE -> target.put(key, switch (field.path()) {
                    case "parties.agentPresence" -> "无";
                    default -> field.options().getLast().equals("否") ? "否" : field.options().getFirst();
                });
                case AMOUNT, RATE -> target.put(key, new BigDecimal("1000.25"));
                case DATE, PARTIAL_DATE -> target.put(key, "2026-01-02");
                case MULTIPLE -> target.putArray(key).add(field.options().getFirst());
                case TEXT, REFERENCES -> target.put(key, switch (field.path()) {
                    case "parties.plaintiff.*.id" -> "fictional-p1";
                    case "parties.defendant.*.id" -> "fictional-d1";
                    case "parties.plaintiff.*.name" -> "虚构原告甲";
                    case "parties.defendant.*.name" -> "虚构被告乙";
                    case "signatures.*.signatory" -> "虚构具状人甲";
                    case "claims.totalCurrency" -> "人民币";
                    default -> "虚构测试内容";
                });
            }
        }
        ((ObjectNode) root.get("facts")).put("evidenceList", "虚构借据、虚构转账凭证");
        return root;
    }

    private static ObjectNode ensureParent(ObjectNode root, String[] parts) {
        tools.jackson.databind.JsonNode node = root;
        for (int index = 0; index < parts.length - 1; index++) {
            String part = parts[index];
            if (node.isArray()) node = node.get(Integer.parseInt(part));
            else node = node.has(part) ? node.get(part) : ((ObjectNode) node).putObject(part);
        }
        return (ObjectNode) node;
    }

    private static tools.jackson.databind.JsonNode get(tools.jackson.databind.JsonNode root, String path) {
        for (String part : path.split("\\.")) root = root.isArray() ? root.path(Integer.parseInt(part)) : root.path(part);
        return root;
    }

    private static byte[] packageWith(String body) throws IOException {
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output)) {
            for (var entry : Map.of("[Content_Types].xml", "types", "_rels/.rels", "rels",
                    "word/styles.xml", "<fixture-styles/>", "word/document.xml", """
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                    <w:body>%s</w:body></w:document>
                    """.formatted(body)).entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }

    private static Map<String, String> unzip(byte[] bytes) throws IOException {
        var parts = new LinkedHashMap<String, String>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                parts.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    private static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}

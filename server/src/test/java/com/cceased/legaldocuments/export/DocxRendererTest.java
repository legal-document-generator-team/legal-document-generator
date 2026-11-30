package com.cceased.legaldocuments.export;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static org.junit.jupiter.api.Assertions.*;

class DocxRendererTest {
    private static final String WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    @Test
    void rendersOnlyTheSuppliedFictionalVersionInTheConfiguredSectionOrder() throws Exception {
        var layout = new DocxRenderer.Layout("虚构样本", List.of(
                new DocxRenderer.Section("detail", "第一栏目"),
                new DocxRenderer.Section("sign", "签署位置")));
        var v1 = new DocxRenderer.VersionContent("fictional-v1", Map.of(
                "detail", "版本一正文", "sign", "虚构签名一"));
        var v2 = new DocxRenderer.VersionContent("fictional-v2", Map.of(
                "detail", "版本二正文", "sign", "虚构签名二"));

        var oldPackage = unzip(new DocxRenderer().render(layout, v1));
        var newPackage = unzip(new DocxRenderer().render(layout, v2));
        assertTrue(oldPackage.keySet().containsAll(List.of("[Content_Types].xml", "_rels/.rels", "word/document.xml")));
        assertEquals(List.of("虚构样本", "第一栏目", "版本一正文", "签署位置", "虚构签名一"),
                paragraphTexts(oldPackage.get("word/document.xml")));
        assertEquals(List.of("虚构样本", "第一栏目", "版本二正文", "签署位置", "虚构签名二"),
                paragraphTexts(newPackage.get("word/document.xml")));
    }

    @Test
    void preservesTextAndVisibleLineBreaksWithoutInterpretingXmlMarkup() throws Exception {
        var layout = new DocxRenderer.Layout("  <虚构标题> & ", List.of(
                new DocxRenderer.Section("content", "栏目 & 样例")));
        String input = "  <fake>&中文😀\t下一格\r\n第二行\n第三行\r第四行  ";
        var version = new DocxRenderer.VersionContent("v1", Map.of("content", input));

        var paragraphs = paragraphTexts(unzip(new DocxRenderer().render(layout, version)).get("word/document.xml"));
        assertEquals(List.of("  <虚构标题> & ", "栏目 & 样例", "  <fake>&中文😀\t下一格\n第二行\n第三行\n第四行  "), paragraphs);
    }

    @Test
    void rejectsMissingAndUnconfiguredVersionContent() {
        var layout = new DocxRenderer.Layout("fixture", List.of(
                new DocxRenderer.Section("first", "First"), new DocxRenderer.Section("second", "Second")));
        var missing = new DocxRenderer.VersionContent("v1", Map.of("first", "one"));
        var extra = new DocxRenderer.VersionContent("v1", Map.of("first", "one", "second", "two", "extra", "three"));
        assertThrows(IllegalArgumentException.class, () -> new DocxRenderer().render(layout, missing));
        assertThrows(IllegalArgumentException.class, () -> new DocxRenderer().render(layout, extra));
    }

    @Test
    void rejectsDuplicateLayoutKeysAndCharactersThatAreInvalidInXml() {
        assertThrows(IllegalArgumentException.class, () -> new DocxRenderer.Layout("fixture", List.of(
                new DocxRenderer.Section("first", "one"), new DocxRenderer.Section("first", "two"))));
        assertThrows(IllegalArgumentException.class, () -> new DocxRenderer.VersionContent(
                "v1", Map.of("first", "before" + (char) 0 + "after")));
        assertThrows(IllegalArgumentException.class, () -> new DocxRenderer.VersionContent(
                "v1", Map.of("first", String.valueOf((char) 0xd800))));
    }

    @Test
    void snapshotsCallerCollectionsAndDoesNotExposeContentThroughToString() throws Exception {
        var sections = new ArrayList<>(List.of(new DocxRenderer.Section("first", "First")));
        var content = new LinkedHashMap<>(Map.of("first", "fixture-sensitive-content"));
        var layout = new DocxRenderer.Layout("fixture", sections);
        var version = new DocxRenderer.VersionContent("v1", content);
        sections.clear();
        content.clear();

        assertFalse(version.toString().contains("fixture-sensitive-content"));
        assertThrows(UnsupportedOperationException.class, () -> layout.sections().clear());
        assertThrows(UnsupportedOperationException.class, () -> version.sections().clear());
        assertEquals(List.of("fixture", "First", "fixture-sensitive-content"),
                paragraphTexts(unzip(new DocxRenderer().render(layout, version)).get("word/document.xml")));
    }

    private static Map<String, byte[]> unzip(byte[] bytes) throws Exception {
        assertTrue(bytes.length > 0);
        Map<String, byte[]> entries = new HashMap<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                assertNull(entries.put(entry.getName(), zip.readAllBytes()));
            }
        }
        return entries;
    }

    private static List<String> paragraphTexts(byte[] documentXml) throws Exception {
        assertNotNull(documentXml);
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(documentXml));
        var paragraphs = document.getElementsByTagNameNS(WORD_NS, "p");
        var result = new java.util.ArrayList<String>();
        for (int i = 0; i < paragraphs.getLength(); i++) {
            var text = new StringBuilder();
            appendText((Element) paragraphs.item(i), text);
            result.add(text.toString());
        }
        return result;
    }

    private static void appendText(Node node, StringBuilder text) {
        if (WORD_NS.equals(node.getNamespaceURI())) {
            if ("t".equals(node.getLocalName())) {
                text.append(node.getTextContent());
                return;
            }
            if ("br".equals(node.getLocalName())) {
                text.append('\n');
                return;
            }
            if ("tab".equals(node.getLocalName())) {
                text.append('\t');
                return;
            }
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            appendText(child, text);
        }
    }
}

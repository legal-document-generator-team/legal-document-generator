package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.template.TemplateConfiguration.CourtForm;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** Fills the approved OPC package while retaining its styles, relationships and table geometry. */
final class D01CourtDocx {
    private static final String WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String BODY = "word/document.xml";
    private static final int MAX_PACKAGE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_EXPANDED_BYTES = 32 * 1024 * 1024;
    private static final Pattern MARKER = Pattern.compile("\\{\\{([#.a-zA-Z0-9_]+)(?:=([^{}]+))?}}");

    private final Path directory;

    D01CourtDocx(Path directory) {
        this.directory = directory;
    }

    byte[] render(CourtForm form, JsonNode values) throws IOException {
        if (directory == null) {
            throw new IOException("Court document template directory is unavailable");
        }
        Path asset = directory.resolve(form.sha256() + ".docx");
        try (var input = Files.newInputStream(asset)) {
            return render(form, input.readNBytes(MAX_PACKAGE_BYTES + 1), values);
        }
    }

    static byte[] render(CourtForm form, byte[] template, JsonNode values) throws IOException {
        if (values == null || !values.isObject() || template.length > MAX_PACKAGE_BYTES
                || !form.sha256().equals(digest(template))) {
            throw new IOException("Court document template or content does not match the approved version");
        }
        var output = new ByteArrayOutputStream();
        Set<String> parts = new HashSet<>();
        int remaining = MAX_EXPANDED_BYTES;
        try (var input = new ZipInputStream(new ByteArrayInputStream(template));
             var zip = new ZipOutputStream(output)) {
            for (ZipEntry part; (part = input.getNextEntry()) != null; ) {
                if (!parts.add(part.getName()) || parts.size() > 256) {
                    throw new IOException("Invalid court document package");
                }
                byte[] bytes = input.readNBytes(remaining + 1);
                remaining -= bytes.length;
                if (remaining < 0) {
                    throw new IOException("Court document package is too large");
                }
                ZipEntry result = new ZipEntry(part.getName());
                result.setTime(0);
                zip.putNextEntry(result);
                zip.write(BODY.equals(part.getName()) ? fill(bytes, form, values) : bytes);
                zip.closeEntry();
            }
        }
        if (!parts.containsAll(List.of(BODY, "[Content_Types].xml", "_rels/.rels"))) {
            throw new IOException("Invalid court document package");
        }
        return output.toByteArray();
    }

    private static byte[] fill(byte[] bytes, CourtForm form, JsonNode values) throws IOException {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            Document document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
            Element body = (Element) document.getElementsByTagNameNS(WORD, "body").item(0);
            if (body == null) {
                throw new IOException("Court template has no document body");
            }
            Set<String> slots = new HashSet<>();
            for (Element text : children(body, "t")) {
                var matcher = MARKER.matcher(text.getTextContent());
                while (matcher.find()) {
                    slots.add(matcher.group());
                }
            }
            if (!slots.equals(Set.copyOf(form.slots()))) {
                throw new IOException("Court template fill locations do not match the approved version");
            }
            var labels = form.fields().stream().collect(Collectors.toMap(
                    field -> field.path(), field -> field.label()));
            // The v2 layout opts in; historical published court layouts keep their original output.
            boolean expandFilledParagraphs = Boolean.TRUE.equals(form.preservePartyTypeRows());
            Set<Element> filled = Collections.newSetFromMap(new IdentityHashMap<>());
            List<Element> rows = children(body, "tr");
            for (Element row : rows) {
                if (row.getParentNode() == null) continue;
                String group = repeatGroup(row);
                if (group == null) continue;
                if (group.endsWith(".natural")) {
                    String path = group.substring(0, group.lastIndexOf('.'));
                    var other = rows.stream().filter(candidate -> (path + ".organization")
                            .equals(repeatGroup(candidate))).findFirst().orElseThrow(
                                    () -> new IOException("Missing court party row variant"));
                    JsonNode people = resolve(values, path);
                    for (JsonNode item : people) {
                        Element variant = switch (item.path("kind").asString("")) {
                            case "natural" -> row;
                            case "organization" -> other;
                            default -> throw new IOException("Invalid court party kind");
                        };
                        if (Boolean.TRUE.equals(form.preservePartyTypeRows())) {
                            JsonNode blank = JsonNodeFactory.instance.missingNode();
                            insertCopy(row, row, values, variant == row ? item : blank, labels, filled,
                                    expandFilledParagraphs);
                            insertCopy(row, other, values, variant == other ? item : blank, labels, filled,
                                    expandFilledParagraphs);
                        } else {
                            insertCopy(row, variant, values, item, labels, filled, expandFilledParagraphs);
                        }
                    }
                    if (!people.isEmpty()) {
                        other.getParentNode().removeChild(other);
                        row.getParentNode().removeChild(row);
                    }
                } else if (!group.endsWith(".organization")) {
                    repeat(row, resolve(values, group), values, labels, filled, expandFilledParagraphs);
                }
            }
            for (Element paragraph : children(body, "p")) {
                String group = repeatGroup(paragraph);
                if (group != null) {
                    repeat(paragraph, resolve(values, group), values, labels, filled, expandFilledParagraphs);
                }
            }
            fillText(body, values, values, labels, filled, expandFilledParagraphs);
            var transformer = TransformerFactory.newInstance();
            transformer.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            transformer.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            var output = new ByteArrayOutputStream();
            transformer.newTransformer().transform(new DOMSource(document), new StreamResult(output));
            if (output.size() > MAX_EXPANDED_BYTES) throw new IOException("Rendered court document is too large");
            return output.toByteArray();
        } catch (ParserConfigurationException | SAXException | TransformerException failure) {
            throw new IOException("Invalid court document XML", failure);
        }
    }

    private static void repeat(Element prototype, JsonNode list, JsonNode values, Map<String, String> labels,
                               Set<Element> filled, boolean expandFilledParagraphs) throws IOException {
        if (!list.isArray()) return;
        for (JsonNode item : list) {
            insertCopy(prototype, prototype, values, item, labels, filled, expandFilledParagraphs);
        }
        if (!list.isEmpty()) prototype.getParentNode().removeChild(prototype);
    }

    private static void insertCopy(Element anchor, Element prototype, JsonNode root, JsonNode item,
                                   Map<String, String> labels, Set<Element> filled,
                                   boolean expandFilledParagraphs) throws IOException {
        Element clone = (Element) prototype.cloneNode(true);
        fillText(clone, root, item, labels, filled, expandFilledParagraphs);
        filled.addAll(children(clone, "t"));
        anchor.getParentNode().insertBefore(clone, anchor);
    }

    private static String repeatGroup(Element element) {
        for (Element text : children(element, "t")) {
            var matcher = MARKER.matcher(text.getTextContent());
            while (matcher.find()) {
                if (matcher.group(1).startsWith("#")) return matcher.group(1).substring(1);
            }
        }
        return null;
    }

    private static void fillText(Element element, JsonNode root, JsonNode item, Map<String, String> labels,
                                 Set<Element> filled, boolean expandFilledParagraphs) throws IOException {
        for (Element text : children(element, "t")) {
            if (filled.contains(text)) continue;
            var matcher = MARKER.matcher(text.getTextContent());
            if (!matcher.find()) continue;
            var replaced = new StringBuilder();
            boolean hasFilledValue = false;
            do {
                String key = matcher.group(1);
                String option = matcher.group(2);
                JsonNode value = slotValue(root, item, key, labels);
                String replacement = key.startsWith("#") ? "" : option != null
                        ? (isSelected(value, option) ? "☑" : "□")
                        : renderValue(value);
                hasFilledValue |= !key.startsWith("#") && option == null && !replacement.isBlank();
                matcher.appendReplacement(replaced, java.util.regex.Matcher.quoteReplacement(replacement));
            } while (matcher.find());
            matcher.appendTail(replaced);
            if (expandFilledParagraphs && hasFilledValue) expandNarrowCellParagraph(text);
            writeText(text, replaced.toString());
        }
    }

    /** Some converted court cells reserve most of their width with a right indent for blank labels. */
    private static void expandNarrowCellParagraph(Element text) {
        Element paragraph = ancestor(text, "p");
        Element cell = ancestor(text, "tc");
        if (paragraph == null || cell == null) return;
        Element paragraphProperties = directChild(paragraph, "pPr");
        Element cellProperties = directChild(cell, "tcPr");
        Element indent = paragraphProperties == null ? null : directChild(paragraphProperties, "ind");
        Element width = cellProperties == null ? null : directChild(cellProperties, "tcW");
        if (indent == null || width == null || !"dxa".equals(width.getAttributeNS(WORD, "type"))) return;
        try {
            long cellWidth = Long.parseLong(width.getAttributeNS(WORD, "w"));
            long rightIndent = Long.parseLong(indent.getAttributeNS(WORD, "right"));
            if (cellWidth > 0 && rightIndent > 0 && rightIndent >= cellWidth / 2 + cellWidth % 2) {
                indent.removeAttributeNS(WORD, "right");
            }
        } catch (NumberFormatException ignored) {
            // Unknown or absent measurements are left exactly as supplied by the template.
        }
    }

    private static Element ancestor(Element element, String localName) {
        for (Node node = element.getParentNode(); node != null; node = node.getParentNode()) {
            if (node instanceof Element candidate && WORD.equals(candidate.getNamespaceURI())
                    && localName.equals(candidate.getLocalName())) return candidate;
        }
        return null;
    }

    private static Element directChild(Element element, String localName) {
        for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element candidate && WORD.equals(candidate.getNamespaceURI())
                    && localName.equals(candidate.getLocalName())) return candidate;
        }
        return null;
    }

    private static JsonNode slotValue(JsonNode root, JsonNode item, String key, Map<String, String> labels)
            throws IOException {
        int end = key.lastIndexOf('.');
        String modifier = end > 0 ? key.substring(end + 1) : "";
        String path = switch (modifier) {
            case "year", "month", "day", "names", "labelled", "signatureMode" -> key.substring(0, end);
            default -> key;
        };
        JsonNode value = path.startsWith(".") ? resolve(item, path.substring(1)) : resolve(root, path);
        if (value.isMissingNode() || value.isNull()) return value;
        String rendered = switch (modifier) {
            case "year", "month", "day" -> {
                String[] parts = value.asString("").split("-");
                if (parts.length != 3) throw new IOException("Invalid court form date");
                yield parts["year".equals(modifier) ? 0 : "month".equals(modifier) ? 1 : 2];
            }
            case "labelled" -> labels.get(path) + "：" + renderValue(value) + "\n";
            case "signatureMode" -> "（" + value.asString("") + "）________";
            case "names" -> principalNames(root, value);
            default -> null;
        };
        return rendered == null ? value : JsonNodeFactory.instance.stringNode(rendered);
    }

    private static String principalNames(JsonNode root, JsonNode references) {
        var labels = new ArrayList<String>();
        for (JsonNode reference : references) {
            for (String role : List.of("plaintiff", "defendant", "thirdParty")) {
                for (JsonNode person : root.path("parties").path(role)) {
                    if (reference.equals(person.path("id"))) labels.add(person.path("name").asString(""));
                }
            }
        }
        return labels.isEmpty() ? "" : "\n委托当事人：" + String.join("、", labels);
    }

    private static String renderValue(JsonNode value) throws IOException {
        if (value.isMissingNode() || value.isNull()) return "";
        if (value.isNumber()) return value.decimalValue().toPlainString();
        if (value.isBoolean()) return value.booleanValue() ? "是" : "否";
        if (value.isString()) return value.stringValue();
        throw new IOException("Unsupported court template slot value");
    }

    private static boolean isSelected(JsonNode value, String option) {
        if (value.isArray()) {
            for (JsonNode candidate : value) if (isSelected(candidate, option)) return true;
            return false;
        }
        return option.equals(value.asString(""));
    }

    private static JsonNode resolve(JsonNode value, String path) {
        for (String key : path.split("\\.")) {
            value = value.isArray() && key.matches("[0-9]{1,3}")
                    ? value.path(Integer.parseInt(key)) : value.path(key);
        }
        return value;
    }

    private static void writeText(Element text, String value) {
        String[] lines = value.split("\\r\\n|\\r|\\n", -1);
        text.setTextContent(lines[0]);
        text.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
        Node run = text.getParentNode();
        Node next = text.getNextSibling();
        for (int line = 1; line < lines.length; line++) {
            run.insertBefore(text.getOwnerDocument().createElementNS(WORD, "w:br"), next);
            Element continuation = (Element) text.cloneNode(false);
            continuation.setTextContent(lines[line]);
            run.insertBefore(continuation, next);
        }
    }

    private static List<Element> children(Element element, String localName) {
        var nodes = element.getElementsByTagNameNS(WORD, localName);
        List<Element> result = new ArrayList<>(nodes.getLength());
        for (int index = 0; index < nodes.getLength(); index++) result.add((Element) nodes.item(index));
        return result;
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }
}

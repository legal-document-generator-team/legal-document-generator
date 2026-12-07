package com.cceased.legaldocuments.export;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Fills marked runs of a digest-bound copy of the public form. */
final class OriginalContractForm {
    private static final Pattern SLOT = Pattern.compile("\\{\\{([#~]?[A-Za-z][A-Za-z0-9]*)(?:=([^{}]+))?}}(.*)",
            Pattern.DOTALL);

    private OriginalContractForm() {}

    static void fill(Element body, Map<String, String> values) throws IOException {
        var slots = new LinkedHashMap<Element, Slot>();
        var placed = new HashSet<String>();
        var extraRows = new LinkedHashMap<Element, Element>();
        for (Element text : DocxPackage.children(body, "t")) {
            var marker = SLOT.matcher(text.getTextContent());
            if (!marker.matches()) {
                if (text.getTextContent().contains("{{")) throw new IOException("Invalid original form marker");
                continue;
            }
            String key = marker.group(1);
            if (key.startsWith("#")) {
                Element row = ancestorRow(text);
                if (row == null || extraRows.putIfAbsent(row, text) != null) {
                    throw new IOException("Invalid extra contract row");
                }
            } else {
                boolean continuation = key.startsWith("~");
                if (continuation) key = key.substring(1);
                placed.add(key);
                slots.put(text, new Slot(key, marker.group(2), marker.group(3), continuation));
            }
        }
        if (!placed.equals(values.keySet())) throw new IOException("Original form field mapping does not match");
        var usedRows = new HashSet<Element>();
        slots.forEach((text, slot) -> {
            String value = values.get(slot.key());
            if (!value.isBlank()) {
                Element row = ancestorRow(text);
                if (row != null) usedRows.add(row);
            }
            slot.fill(text, value);
        });
        extraRows.forEach((row, marker) -> {
            if (usedRows.contains(row)) marker.getParentNode().removeChild(marker);
            else row.getParentNode().removeChild(row);
        });
    }

    static String paragraphText(Element paragraph) {
        var result = new StringBuilder();
        for (Element run : DocxPackage.children(paragraph, "r")) {
            for (Node node = run.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (!DocxPackage.WORD.equals(node.getNamespaceURI())) continue;
                switch (node.getLocalName()) {
                    case "t" -> result.append(node.getTextContent());
                    case "br", "cr" -> result.append('\n');
                    case "tab" -> result.append(' ');
                    case "sym" -> result.append(switch (((Element) node).getAttributeNS(DocxPackage.WORD, "char")) {
                        case "0052" -> '☑';
                        case "0051" -> '☒';
                        default -> '□';
                    });
                    default -> { }
                }
            }
        }
        return result.toString();
    }

    private static Element ancestorRow(Element text) {
        for (Node current = text.getParentNode(); current instanceof Element element;
             current = current.getParentNode()) {
            if (DocxPackage.WORD.equals(element.getNamespaceURI()) && "tr".equals(element.getLocalName())) {
                return element;
            }
        }
        return null;
    }

    private record Slot(String key, String option, String blank, boolean continuation) {
        void fill(Element text, String value) {
            if (option != null && text.getNextSibling() instanceof Element symbol
                    && DocxPackage.WORD.equals(symbol.getNamespaceURI()) && "sym".equals(symbol.getLocalName())) {
                if (!value.isBlank()) {
                    symbol.setAttributeNS(DocxPackage.WORD, "w:char", option.equals(value) ? "0052" : "0051");
                }
                text.getParentNode().removeChild(text);
                return;
            }
            String filled = value.isBlank() ? blank : option != null
                    ? (option.equals(value) ? "☑" : "☒") : continuation ? "" : value;
            DocxPackage.writeText(text, filled);
        }
    }
}

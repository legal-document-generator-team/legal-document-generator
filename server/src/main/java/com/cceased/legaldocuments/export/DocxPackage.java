package com.cceased.legaldocuments.export;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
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

/** Bounded replacement of the main document part, preserving the rest of the approved package. */
final class DocxPackage {
    static final String WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final int MAX_PACKAGE_BYTES = 8 * 1024 * 1024;
    private static final String BODY = "word/document.xml";
    private static final int MAX_EXPANDED_BYTES = 32 * 1024 * 1024;

    private DocxPackage() {}

    @FunctionalInterface
    interface Fill {
        void apply(Element body) throws IOException;
    }

    static byte[] replaceMainPart(byte[] template, Fill replacement) throws IOException {
        var output = new ByteArrayOutputStream();
        Set<String> parts = new HashSet<>();
        int remaining = MAX_EXPANDED_BYTES;
        try (var input = new ZipInputStream(new ByteArrayInputStream(template));
             var zip = new ZipOutputStream(output)) {
            for (ZipEntry part; (part = input.getNextEntry()) != null; ) {
                if (!parts.add(part.getName()) || parts.size() > 256) {
                    throw new IOException("Invalid DOCX package");
                }
                byte[] bytes = input.readNBytes(remaining + 1);
                remaining -= bytes.length;
                if (remaining < 0) {
                    throw new IOException("Court document package is too large");
                }
                ZipEntry result = new ZipEntry(part.getName());
                result.setTime(0);
                zip.putNextEntry(result);
                zip.write(BODY.equals(part.getName()) ? fill(bytes, replacement) : bytes);
                zip.closeEntry();
            }
        }
        if (!parts.containsAll(List.of(BODY, "[Content_Types].xml", "_rels/.rels"))) {
            throw new IOException("Invalid DOCX package");
        }
        return output.toByteArray();
    }

    private static byte[] fill(byte[] bytes, Fill replacement) throws IOException {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            Document document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
            Element body = (Element) document.getElementsByTagNameNS(WORD, "body").item(0);
            if (body == null) throw new IOException("DOCX template has no document body");
            replacement.apply(body);
            var transformer = TransformerFactory.newInstance();
            transformer.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            transformer.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            var output = new ByteArrayOutputStream();
            transformer.newTransformer().transform(new DOMSource(document), new StreamResult(output));
            if (output.size() > MAX_EXPANDED_BYTES) throw new IOException("Rendered DOCX is too large");
            return output.toByteArray();
        } catch (ParserConfigurationException | SAXException | TransformerException failure) {
            throw new IOException("Invalid DOCX XML", failure);
        }
    }

    static void writeText(Element text, String value) {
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

    static List<Element> children(Element element, String localName) {
        var nodes = element.getElementsByTagNameNS(WORD, localName);
        List<Element> result = new ArrayList<>(nodes.getLength());
        for (int index = 0; index < nodes.getLength(); index++) result.add((Element) nodes.item(index));
        return result;
    }

    static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }
}

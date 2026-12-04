package com.cceased.legaldocuments.export;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * Pure DOCX rendering only, with no persistence or authorization. Before writing the
 * returned bytes, a caller must recheck current EXPORT permission, the selected version's
 * APPROVED state and its own approval decision. This is not an export endpoint.
 */
public final class DocxRenderer {
    private static final String WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String CONTENT_TYPES = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
            """;
    private static final String ROOT_RELATIONSHIPS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
            """;

    public record Section(String key, String heading) {
        public Section {
            requireKey(key);
            validateText(heading);
        }
    }

    public record Layout(String title, List<Section> sections, boolean separateSectionsWithBlankLine) {
        public Layout(String title, List<Section> sections) {
            this(title, sections, false);
        }

        public Layout {
            validateText(title);
            Objects.requireNonNull(sections, "sections");
            sections = List.copyOf(sections);
            Set<String> keys = new HashSet<>();
            for (Section section : sections) {
                if (!keys.add(section.key())) {
                    throw new IllegalArgumentException("Duplicate layout section");
                }
            }
        }
    }

    public record VersionContent(String versionId, Map<String, String> sections) {
        public VersionContent {
            requireKey(versionId);
            Objects.requireNonNull(sections, "sections");
            sections = Map.copyOf(sections);
            sections.forEach((key, text) -> {
                requireKey(key);
                validateText(text);
            });
        }

        @Override
        public String toString() {
            return "VersionContent[redacted]";
        }
    }

    public byte[] render(Layout layout, VersionContent version) throws IOException {
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(version, "version");
        Set<String> configuredKeys = new HashSet<>();
        for (Section section : layout.sections()) {
            configuredKeys.add(section.key());
        }
        if (!configuredKeys.equals(version.sections().keySet())) {
            throw new IllegalArgumentException("Version content does not match the layout");
        }

        byte[] document = documentXml(layout, version);
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            addEntry(zip, "[Content_Types].xml", CONTENT_TYPES.getBytes(StandardCharsets.UTF_8));
            addEntry(zip, "_rels/.rels", ROOT_RELATIONSHIPS.getBytes(StandardCharsets.UTF_8));
            addEntry(zip, "word/document.xml", document);
        }
        return bytes.toByteArray();
    }

    private static byte[] documentXml(Layout layout, VersionContent version) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try {
            XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(bytes, "UTF-8");
            xml.writeStartDocument("UTF-8", "1.0");
            xml.writeStartElement("w", "document", WORD_NS);
            xml.writeNamespace("w", WORD_NS);
            xml.writeStartElement("w", "body", WORD_NS);
            paragraph(xml, layout.title(), true);
            for (Section section : layout.sections()) {
                if (layout.separateSectionsWithBlankLine()) {
                    paragraph(xml, "", false);
                }
                paragraph(xml, section.heading(), true);
                paragraph(xml, version.sections().get(section.key()), false);
            }
            xml.writeEmptyElement("w", "sectPr", WORD_NS);
            xml.writeEndElement();
            xml.writeEndElement();
            xml.writeEndDocument();
            xml.close();
        } catch (XMLStreamException ex) {
            throw new IOException("Could not render DOCX content", ex);
        }
        return bytes.toByteArray();
    }

    private static void paragraph(XMLStreamWriter xml, String text, boolean bold) throws XMLStreamException {
        xml.writeStartElement("w", "p", WORD_NS);
        xml.writeStartElement("w", "r", WORD_NS);
        if (bold) {
            xml.writeStartElement("w", "rPr", WORD_NS);
            xml.writeEmptyElement("w", "b", WORD_NS);
            xml.writeEndElement();
        }
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character == '\n' || character == '\r' || character == '\t') {
                writeText(xml, text.substring(start, i));
                xml.writeEmptyElement("w", character == '\t' ? "tab" : "br", WORD_NS);
                if (character == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                start = i + 1;
            }
        }
        writeText(xml, text.substring(start));
        xml.writeEndElement();
        xml.writeEndElement();
    }

    private static void writeText(XMLStreamWriter xml, String text) throws XMLStreamException {
        xml.writeStartElement("w", "t", WORD_NS);
        xml.writeAttribute("xml", XMLConstants.XML_NS_URI, "space", "preserve");
        xml.writeCharacters(text);
        xml.writeEndElement();
    }

    private static void addEntry(ZipOutputStream zip, String name, byte[] contents) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(contents);
        zip.closeEntry();
    }

    private static void requireKey(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing identifier");
        }
    }

    private static void validateText(String value) {
        Objects.requireNonNull(value, "text");
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            boolean allowed = codePoint == 0x9 || codePoint == 0xa || codePoint == 0xd
                    || (codePoint >= 0x20 && codePoint <= 0xd7ff)
                    || (codePoint >= 0xe000 && codePoint <= 0xfffd)
                    || (codePoint >= 0x10000 && codePoint <= 0x10ffff);
            if (!allowed) {
                throw new IllegalArgumentException("Text contains an invalid XML character");
            }
            index += Character.charCount(codePoint);
        }
    }
}

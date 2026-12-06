package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.w3c.dom.Element;

/** Inserts frozen section text into the digest-bound Word layout packaged with the service. */
public final class ContractDocx {
    private static final Pattern SLOT = Pattern.compile("\\{\\{([a-zA-Z][a-zA-Z0-9_]*)}}");

    private ContractDocx() {}

    public static void verify(TemplateConfiguration configuration) throws IOException {
        var layout = configuration.layout();
        var sections = configuration.sections().stream()
                .map(key -> new DocxRenderer.Section(key, layout.headings().get(key))).toList();
        var blanks = new LinkedHashMap<String, String>();
        configuration.sections().forEach(key -> blanks.put(key, ""));
        render(layout.contractDocxSha256(), new DocxRenderer.Layout(layout.title(), sections),
                new DocxRenderer.VersionContent("publication-check", blanks));
    }

    static byte[] render(String digest, DocxRenderer.Layout layout, DocxRenderer.VersionContent content)
            throws IOException {
        if (digest == null || !digest.matches("[0-9a-f]{64}")) {
            throw new IOException("Invalid contract layout digest");
        }
        try (var input = ContractDocx.class.getResourceAsStream("/templates/contract-docx/" + digest + ".docx")) {
            if (input == null) throw new IOException("Approved contract layout is unavailable");
            byte[] asset = input.readNBytes(DocxPackage.MAX_PACKAGE_BYTES + 1);
            if (asset.length > DocxPackage.MAX_PACKAGE_BYTES || !digest.equals(DocxPackage.digest(asset))) {
                throw new IOException("Approved contract layout digest does not match");
            }
            return DocxPackage.replaceMainPart(asset, body -> fill(body, layout, content.sections()));
        }
    }

    private static void fill(Element body, DocxRenderer.Layout layout, Map<String, String> sections)
            throws IOException {
        var slots = new LinkedHashMap<String, Element>();
        var headings = new LinkedHashMap<String, String>();
        String previous = "";
        boolean hasTitle = false;
        for (Element node : DocxPackage.children(body, "t")) {
            String text = node.getTextContent();
            var matcher = SLOT.matcher(text);
            if (matcher.matches()) {
                String key = matcher.group(1);
                if (slots.putIfAbsent(key, node) != null) throw new IOException("Duplicate contract layout slot");
                headings.put(key, previous);
            } else if (text.contains("{{") || text.contains("}}")) {
                throw new IOException("Invalid contract layout slot");
            } else if (text.equals(layout.title())) {
                hasTitle = true;
            }
            previous = text;
        }
        List<DocxRenderer.Section> placed = headings.entrySet().stream()
                .map(entry -> new DocxRenderer.Section(entry.getKey(), entry.getValue())).toList();
        if (!hasTitle || !placed.equals(layout.sections()) || !slots.keySet().equals(sections.keySet())) {
            throw new IOException("Contract layout sections do not match the approved version");
        }
        slots.forEach((key, node) -> DocxPackage.writeText(node, sections.get(key)));
    }
}

package com.cceased.legaldocuments.document;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/** Locates equivalent excerpts and projects the matches onto the original UTF-16 text. */
final class QuoteLocator {
    record Hit(int start, int end) {
        boolean contains(Hit other) {
            return start <= other.start() && end >= other.end();
        }
    }

    enum Problem { NOT_FOUND, AMBIGUOUS, CONTEXT_NOT_UNIQUE }

    record Match(Hit hit, Problem problem) {}

    private record Normalized(String text, List<Hit> origins) {}

    private final String source;
    private final Normalized text;

    QuoteLocator(String source) {
        this.source = source;
        this.text = normalize(source);
    }

    static List<Hit> find(String source, String quote) {
        return new QuoteLocator(source).find(quote);
    }

    Match locate(String quote, String context) {
        var hits = find(quote);
        if (hits.size() < 2) return unique(hits);
        if (context.codePoints().allMatch(QuoteLocator::ignored)) return new Match(null, Problem.AMBIGUOUS);
        var contexts = find(context);
        if (contexts.size() != 1) return new Match(null, Problem.CONTEXT_NOT_UNIQUE);
        return unique(hits.stream().filter(contexts.getFirst()::contains).toList());
    }

    private static Match unique(List<Hit> hits) {
        return switch (hits.size()) {
            case 0 -> new Match(null, Problem.NOT_FOUND);
            case 1 -> new Match(hits.getFirst(), null);
            default -> new Match(null, Problem.AMBIGUOUS);
        };
    }

    List<Hit> find(String quote) {
        var needle = normalize(quote).text();
        if (needle.isEmpty()) return List.of();
        var hits = new ArrayList<Hit>();
        for (int index = text.text().indexOf(needle); index >= 0;
             index = text.text().indexOf(needle, index + 1)) {
            int endIndex = index + needle.length();
            var first = text.origins().get(index);
            var last = text.origins().get(endIndex - 1);
            // A compatibility character can expand into several normalized characters.
            if ((index > 0 && first.equals(text.origins().get(index - 1)))
                    || (endIndex < text.text().length() && last.equals(text.origins().get(endIndex)))) continue;
            var hit = new Hit(first.start(), last.end());
            // Whitespace or compatibility punctuation can also separate digits of the same number.
            if (!D01CourtExcerpts.cutsDigits(source, hit.start(), hit.end() - hit.start())
                    && !D01CourtExcerpts.cutsDigits(text.text(), index, needle.length())) hits.add(hit);
        }
        return hits;
    }

    private static Normalized normalize(String input) {
        var text = new StringBuilder(input.length());
        var origins = new ArrayList<Hit>(input.length());
        for (int start = 0; start < input.length();) {
            int codePoint = input.codePointAt(start);
            int end = start + Character.charCount(codePoint);
            if (!ignored(codePoint)) {
                String normalized = Normalizer.normalize(input.substring(start, end), Normalizer.Form.NFKC);
                var origin = new Hit(start, end);
                for (int i = 0; i < normalized.length(); i++) {
                    if (ignored(normalized.charAt(i))) continue;
                    text.append(normalized.charAt(i));
                    origins.add(origin);
                }
            }
            start = end;
        }
        return new Normalized(text.toString(), origins);
    }

    static boolean ignored(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
                || codePoint == 0x200b || codePoint == 0xfeff;
    }
}

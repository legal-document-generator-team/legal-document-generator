package com.cceased.legaldocuments.document;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Finds typed, verifiable mentions and groups repeated mentions by normalized value. */
final class D01EntityScanner {
    enum Kind { DATE, AMOUNT, CURRENCY, RATE }
    record Key(Kind kind, String value) {}
    record Mention(int startUtf16, int endUtf16) {
        boolean contains(Mention other) { return startUtf16 <= other.startUtf16 && endUtf16 >= other.endUtf16; }
    }
    record Entity(Key key, List<Mention> mentions) {
        @Override public String toString() { return "Entity[kind=" + key.kind() + ", mentions=" + mentions.size() + "]"; }
    }
    private record Located(Key key, Mention mention) {}

    private static final String SPACE = "[\\p{javaWhitespace}\\p{Zs}\\u200b\\ufeff]*";
    private static final String DIGIT = "[0-9０-９]";
    private static final String HAN = "零〇一二两三四五六七八九十百千万亿壹贰叁肆伍陆柒捌玖拾佰仟";
    private static final String NUMERAL = "[0-9０-９" + HAN + "]";
    private static final String NUMBER = DIGIT + "+(?:[,，.．]" + DIGIT + "+)*";
    private static final Pattern DATE = Pattern.compile("(?<![0-9０-９" + HAN + "])(?:" + DIGIT + "{4}" + SPACE
            + "[-./－．／]" + SPACE + DIGIT + "{1,2}" + SPACE + "[-./－．／]" + SPACE + DIGIT + "{1,2}"
            + "|" + NUMERAL + "{4}" + SPACE + "年" + SPACE + NUMERAL + "{1,3}" + SPACE
            + "月" + SPACE + NUMERAL + "{1,3}" + SPACE + "[日号])(?![0-9０-９])");
    private static final Pattern AMOUNT = Pattern.compile("(?<![0-9０-９" + HAN + "])(?:(?:人民币|[¥￥])" + SPACE
            + ")?" + NUMERAL + SPACE + "(?:" + NUMERAL + SPACE + "|[,，.．]){0,47}[元圆](?:(?:" + NUMERAL + SPACE
            + "角)?(?:(?:[零〇]" + SPACE + ")?" + NUMERAL + SPACE + "分)?|[整正])");
    private static final Pattern CURRENCY_PREFIX = Pattern.compile("(?:人民币|[¥￥])" + SPACE + NUMBER
            + "(?:" + SPACE + "万)?(?![" + HAN + "0-9０-９,，.．元圆%％])");
    private static final Pattern PARTIAL_DATE = Pattern.compile("(?<![0-9０-９])" + DIGIT + "{4}" + SPACE
            + "年" + SPACE + DIGIT + "{1,2}" + SPACE + "月");
    private static final String FOREIGN_CURRENCIES = "美元|欧元|港元|港币|日元|英镑";
    private static final Pattern CURRENCY = Pattern.compile("人民币|" + FOREIGN_CURRENCIES + "|[¥￥]");
    private static final Pattern CURRENCY_AMOUNT = Pattern.compile("(?:(" + FOREIGN_CURRENCIES + ")" + SPACE
            + "(?<prefixed>" + NUMBER + ")|(?<suffixed>" + NUMBER + ")" + SPACE + "(?:" + FOREIGN_CURRENCIES + "))");
    private static final Pattern CONTEXT_AMOUNT = Pattern.compile("(?:借款|本金|金额|余额|利息|欠款|合计|共计|支付|归还)"
            + SPACE + "(?:为|[:：])?" + SPACE + "(?<value>" + NUMBER + "(?:" + SPACE
            + "万)?)" + SPACE + "(?=[，,。；;、！!？?）)]|$)");
    private static final Pattern RATE = Pattern.compile("(?<![0-9０-９,.，．])" + NUMBER + SPACE + "[%％]");

    private D01EntityScanner() {}

    static List<Entity> scan(String source) {
        var located = new ArrayList<Located>();
        collect(source, DATE, Kind.DATE, value -> TypeNormalizers.date(value, false), located);
        var fallback = new ArrayList<Located>();
        collect(source, PARTIAL_DATE, Kind.DATE, value -> TypeNormalizers.date(value, true), fallback);
        addUncovered(located, fallback);
        collect(source, AMOUNT, Kind.AMOUNT, TypeNormalizers::amount, located);
        fallback.clear();
        collect(source, CURRENCY_PREFIX, Kind.AMOUNT, TypeNormalizers::amount, fallback);
        collect(source, CONTEXT_AMOUNT, "value", Kind.AMOUNT, TypeNormalizers::amount, fallback);
        collect(source, CURRENCY_AMOUNT, "prefixed", Kind.AMOUNT, TypeNormalizers::amount, fallback);
        collect(source, CURRENCY_AMOUNT, "suffixed", Kind.AMOUNT, TypeNormalizers::amount, fallback);
        addUncovered(located, fallback);
        collect(source, CURRENCY, Kind.CURRENCY, D01EntityScanner::currency, located);
        collect(source, RATE, Kind.RATE, D01EntityScanner::rate, located);
        located.sort(Comparator.comparingInt(item -> item.mention().startUtf16()));
        var grouped = new LinkedHashMap<Key, List<Mention>>();
        for (var item : located) grouped.computeIfAbsent(item.key(), ignored -> new ArrayList<>()).add(item.mention());
        return grouped.entrySet().stream().map(item -> new Entity(item.getKey(), List.copyOf(item.getValue()))).toList();
    }

    static String currency(String raw) {
        String value = TypeNormalizers.numericText(raw);
        return value.equals("港币") ? "港元" : value;
    }

    static String rate(String raw) {
        String value = TypeNormalizers.numericText(raw).replaceFirst("%$", "").strip();
        if (!value.matches("[0-9]{1,16}(\\.[0-9]{1,4})?")) return "";
        return new BigDecimal(value).stripTrailingZeros().toPlainString();
    }

    private static void addUncovered(List<Located> located, List<Located> fallback) {
        for (var candidate : fallback) {
            if (located.stream().noneMatch(item -> item.key().kind() == candidate.key().kind()
                    && item.mention().contains(candidate.mention()))) located.add(candidate);
        }
    }

    private static void collect(String source, Pattern pattern, Kind kind, Function<String, String> parse,
                                List<Located> output) {
        collect(source, pattern, null, kind, parse, output);
    }

    private static void collect(String source, Pattern pattern, String group, Kind kind, Function<String, String> parse,
                                List<Located> output) {
        var matcher = pattern.matcher(source);
        while (matcher.find()) {
            int start = group == null ? matcher.start() : matcher.start(group);
            int end = group == null ? matcher.end() : matcher.end(group);
            if (start < 0 || D01CourtExcerpts.cutsDigits(source, start, end - start)) continue;
            String value = parse.apply(source.substring(start, end));
            if (!value.isEmpty()) output.add(new Located(new Key(kind, value), new Mention(start, end)));
        }
    }
}

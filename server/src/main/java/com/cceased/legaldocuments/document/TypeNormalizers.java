package com.cceased.legaldocuments.document;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.regex.Pattern;

/** Converts a whole cited value to the existing D01 form representation. */
final class TypeNormalizers {
    private static final String DIGITS = "零壹贰叁肆伍陆柒捌玖";
    private static final String SECTION = "[" + DIGITS + "拾佰仟]+";
    private static final Pattern AMOUNT = Pattern.compile(
            "^(?:(?:人民币|¥)\\s*)?([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.([0-9]{1,6}))?\\s*(万)?\\s*元?$");
    private static final Pattern UPPERCASE_AMOUNT = Pattern.compile(
            "^(?:人民币|¥)?(?:(?<hundredMillions>" + SECTION + ")亿)?(?:(?<tenThousands>" + SECTION
            + ")万)?(?<units>" + SECTION + ")?[元圆](?:[整正]|(?:(?<jiao>[壹贰叁肆伍陆柒捌玖])角)?"
            + "(?:零?(?<fen>[壹贰叁肆伍陆柒捌玖])分)?)$");
    private static final Pattern NUMERIC_DATE = Pattern.compile(
            "^([0-9]{4})\\s*([.-])\\s*([0-9]{1,2})\\s*\\2\\s*([0-9]{1,2})$");
    private static final Pattern CHINESE_DATE = Pattern.compile(
            "^([0-9]{4})\\s*年\\s*([0-9]{1,2})\\s*月\\s*([0-9]{1,2})\\s*日$");
    private static final Pattern MONTH = Pattern.compile(
            "^([0-9]{4})\\s*(?:[-.]\\s*([0-9]{1,2})|年\\s*([0-9]{1,2})\\s*月)$");

    private TypeNormalizers() {}

    static String amount(String raw) {
        String text = numericText(raw);
        var match = AMOUNT.matcher(text);
        if (!match.matches()) return uppercaseAmount(text);
        String integer = match.group(1).replace(",", "");
        String fraction = match.group(2);
        var value = new BigDecimal(fraction == null ? integer : integer + "." + fraction);
        if (match.group(3) != null) value = value.movePointRight(4);
        return formatAmount(value);
    }

    static String uppercaseAmount(String raw) {
        var match = UPPERCASE_AMOUNT.matcher(raw.replaceAll("(?U)\\s", ""));
        if (!match.matches()) return "";
        String hundredMillions = match.group("hundredMillions");
        String tenThousands = match.group("tenThousands");
        String units = match.group("units");
        if (hundredMillions == null && tenThousands == null && units == null) return "";
        long high = section(hundredMillions, false);
        long middle = section(tenThousands, high > 0);
        long low = section(units, high > 0 || middle > 0);
        if (high < 0 || middle < 0 || low < 0
                || (hundredMillions != null && high == 0) || (tenThousands != null && middle == 0)) return "";
        int jiao = match.group("jiao") == null ? 0 : DIGITS.indexOf(match.group("jiao"));
        int fen = match.group("fen") == null ? 0 : DIGITS.indexOf(match.group("fen"));
        long yuan = high * 100_000_000L + middle * 10_000L + low;
        return formatAmount(BigDecimal.valueOf(yuan * 100 + jiao * 10L + fen, 2));
    }

    // A section contains at most four places. Units must decrease, and omitted places
    // before a trailing digit must be explicit to avoid interpreting shorthand guesses.
    private static int section(String text, boolean afterHigherSection) {
        if (text == null || text.equals("零")) return 0;
        int total = 0;
        int previousUnit = 10_000;
        int digit = 0;
        boolean zero = false;
        for (int index = 0; index < text.length(); index++) {
            char symbol = text.charAt(index);
            int number = DIGITS.indexOf(symbol);
            if (number == 0) {
                if (digit != 0 || zero || (total == 0 && !afterHigherSection)) return -1;
                zero = true;
            } else if (number > 0) {
                if (digit != 0) return -1;
                digit = number;
            } else {
                int unit = switch (symbol) {
                    case '拾' -> 10;
                    case '佰' -> 100;
                    case '仟' -> 1_000;
                    default -> throw new IllegalArgumentException("Unsupported Chinese amount unit");
                };
                if (digit == 0 || unit >= previousUnit || (zero && unit * 10 >= previousUnit)) return -1;
                total += digit * unit;
                previousUnit = unit;
                digit = 0;
                zero = false;
            }
        }
        if (zero && digit == 0) return -1;
        if (digit != 0 && !zero && (previousUnit != 10 && (total > 0 || afterHigherSection))) return -1;
        return total + digit;
    }

    private static String formatAmount(BigDecimal value) {
        var amount = value.stripTrailingZeros();
        return (long) amount.precision() - amount.scale() <= 16 && amount.scale() <= 2
                ? amount.toPlainString() : "";
    }

    static boolean cutsUppercaseAmount(String input, int start, int end, int next) {
        String digitsAndUnits = DIGITS + "拾佰仟万亿";
        int before = start - 1;
        while (before >= 0 && QuoteLocator.ignored(input.charAt(before))) before--;
        if (before >= 0 && digitsAndUnits.indexOf(input.charAt(start)) >= 0
                && digitsAndUnits.indexOf(input.charAt(before)) >= 0) return true;
        if (next >= input.length() || "元圆".indexOf(input.charAt(end - 1)) < 0) return false;
        if (input.charAt(next) == '零') next++;
        if (next >= input.length() || DIGITS.indexOf(input.charAt(next)) <= 0) return false;
        do next++; while (next < input.length() && QuoteLocator.ignored(input.charAt(next)));
        return next < input.length() && "角分".indexOf(input.charAt(next)) >= 0;
    }

    static String date(String raw, boolean partial) {
        String text = numericText(raw);
        try {
            var numeric = NUMERIC_DATE.matcher(text);
            if (numeric.matches()) return date(numeric.group(1), numeric.group(3), numeric.group(4));
            var chinese = CHINESE_DATE.matcher(text);
            if (chinese.matches()) return date(chinese.group(1), chinese.group(2), chinese.group(3));
            var month = MONTH.matcher(text);
            if (partial && month.matches()) {
                return YearMonth.of(Integer.parseInt(month.group(1)),
                        Integer.parseInt(month.group(month.group(2) == null ? 3 : 2))).toString();
            }
        } catch (DateTimeException invalid) {
            return "";
        }
        return "";
    }

    private static String date(String year, String month, String day) {
        return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day)).toString();
    }

    static String numericText(String raw) {
        return raw.length() > 100 ? "" : Normalizer.normalize(raw, Normalizer.Form.NFKC)
                .replace("\u200B", "").replace("\uFEFF", "").strip();
    }
}

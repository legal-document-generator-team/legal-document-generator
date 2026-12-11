package com.cceased.legaldocuments.document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** Matches explicit terms to the blanks of the registered original contract forms. */
final class OriginalContractEvidence {
    private static final String DECIMAL = "[0-9]+(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?";
    private static final String DATE = "[0-9]{4}\\s*年\\s*[0-9]{1,2}\\s*月\\s*[0-9]{1,2}\\s*日";
    private static final String SHORT_DATE = "(?:" + DATE + "|[0-9]{1,2}\\s*月\\s*[0-9]{1,2}\\s*日)";
    private static final String UNIT = "只|件|台|套|箱|组|个|批|米|千克|吨";
    private static final Pattern SALE = Pattern.compile("(?:买方|买受人)(?<buyer>[^，。；\\n]{2,50}?)向"
            + "(?:卖方|出卖人)(?<seller>[^，。；\\n]{2,50}?)(?:采购|购买|订购)\\s*"
            + "(?:(?<model>[A-Za-z0-9][A-Za-z0-9./-]{1,39})\\s*型\\s*)?"
            + "(?<goods>[\\p{IsHan}]{2,28})\\s*(?<quantity>[0-9]+)\\s*(?<unit>" + UNIT
            + ")[，,、\\s]+(?<tax>含税|不含税)单价\\s*(?<unitPrice>" + DECIMAL + ")\\s*元");
    static final Pattern PREPAYMENT = Pattern.compile("(?<clause>(?:签约|签订(?:合同)?)后[^。；;\\n]{1,35}?"
            + "支付\\s*(?<percent>" + DECIMAL + ")\\s*[%％]\\s*(?:的)?预付款)");
    static final Pattern REMAINDER = Pattern.compile("(?<clause>(?:第[一二三四五六七八九十0-9]+批|全部|最终)"
            + "验收合格后[^。；;\\n]{1,30}?(?:付清|支付)(?:余款|尾款))");
    private static final Pattern DELIVERY = Pattern.compile("(?<schedule>(?:卖方|出卖人)分别于\\s*(?<dates>" + DATE
            + "\\s*(?:和|及|、)\\s*" + SHORT_DATE + ")\\s*各(?:交付|交货)\\s*[0-9]+\\s*(?:" + UNIT + "))"
            + "[，,]\\s*(?:送至|送到|送达)\\s*(?<place>[^，。；\\n]{2,60})");
    private static final Pattern INSPECTION = Pattern.compile("(?<clause>(?:买方|买受人)在每批(?:到货|交付)后\\s*"
            + "(?<days>[0-9]+(?:\\s*个\\s*工作)?)\\s*日内(?:核对|检验|验收)[^，。；;\\n]{2,40})");
    private static final Pattern REPLACEMENT = Pattern.compile("(?<clause>不合格品由(?:卖方|出卖人)在"
            + "[^，。；;\\n]{1,32}?(?:更换|换货))");
    private static final Pattern LEASE = Pattern.compile("出租人(?<lessor>[^，。；\\n]{2,50}?)将"
            + "(?<address>[^，。；\\n]{4,100}?)出租给(?:承租人)?(?<lessee>[^，。；\\n]{2,50}?)(?<use>居住)(?=[，。；\\n]|$)");
    private static final Pattern TERM = Pattern.compile("租期(?:自|从)\\s*(?<y1>[0-9]{4})\\s*年\\s*"
            + "(?<m1>[0-9]{1,2})\\s*月\\s*(?<d1>[0-9]{1,2})\\s*日\\s*(?:至|到)\\s*"
            + "(?<y2>[0-9]{4})\\s*年\\s*(?<m2>[0-9]{1,2})\\s*月\\s*(?<d2>[0-9]{1,2})\\s*日");
    private static final Pattern RENT = Pattern.compile("月租(?:金)?\\s*(?<amount>" + DECIMAL + ")\\s*元");
    private static final Pattern RENT_DAY = Pattern.compile("(?<day>每月\\s*[0-9]{1,2}\\s*日(?:前|之前))"
            + "(?:支付|交纳|缴纳)当月租金");
    private static final Pattern DEPOSIT = Pattern.compile("(?<!退还|返还|剩余)押金\\s*(?<amount>" + DECIMAL + ")\\s*元");
    private static final Pattern FEES = Pattern.compile("(?<fees>[^。；;，,\\n]{1,35}?)由(?<party>承租人|出租人)承担");
    private static final Pattern HANDOVER = Pattern.compile("(?<clause>双方在(?:交付|交房)(?:及|和|与)(?:退租|退房)(?:时)?"
            + "共同核对[^。；;\\n]{4,100}?签署(?:房屋)?(?:交割单|交接清单))");
    private static final Pattern REFUND = Pattern.compile("(?<clause>(?:退租|退房)(?:后)?结清[^。；;\\n]{0,15}?费用后"
            + "[^。；;\\n]{1,35}?(?:退还|返还)(?:剩余)?押金)");

    interface Output {
        boolean supported(int start, int end);
        void text(String field, int start, int end);
        void normalized(String field, String value, String rule, int... ranges);
        void supplemental(int start, int end);
        void omit(String field);
    }

    private OriginalContractEvidence() {}

    static void recover(String type, String source, Output output) {
        if ("D09".equals(type)) sale(source, output);
        if ("D10".equals(type)) lease(source, output);
    }

    private static void sale(String source, Output out) {
        var sale = match(SALE, source);
        if (sale != null && out.supported(sale.start(), sale.end())) {
            text(out, sale, "p6f1", "buyer", "p8f1", "seller", "goods1c2", "goods", "goods1c4", "model",
                    "goods1c6", "unit", "goods1c7", "quantity", "goods1c8", "unitPrice");
            String tax = sale.group("tax");
            for (String key : List.of("tax7", "tax8")) option(out, sale, key, tax);
            option(out, sale, "p43x1", "含税".equals(tax) ? "含" : "不含");
            BigDecimal total = number(sale.group("unitPrice")).multiply(number(sale.group("quantity")));
            if (total.signum() > 0 && "含税".equals(tax)) {
                for (String field : List.of("goods1c9", "totalf10", "p43f1"))
                    out.normalized(field, money(total), "QUANTITY_TIMES_UNIT_PRICE", sale.start(), sale.end());
                var prepayment = match(PREPAYMENT, source);
                var remainder = match(REMAINDER, source);
                if (prepayment != null && remainder != null
                        && out.supported(prepayment.start(), prepayment.end())
                        && out.supported(remainder.start(), remainder.end())) {
                    BigDecimal rate = number(prepayment.group("percent")).movePointLeft(2);
                    if (rate.signum() > 0 && rate.compareTo(BigDecimal.ONE) < 0) {
                        BigDecimal paid = total.multiply(rate).setScale(2, RoundingMode.HALF_UP);
                        var parts = List.of(prepayment.group("clause"), remainder.group("clause"));
                        String terms = parts.getFirst() + "（按含税单价和数量计算，预付款 " + money(paid) + " 元）\n"
                                + parts.getLast() + "（尾款 " + money(total.subtract(paid)) + " 元）";
                        out.normalized("p101f1", terms, "PART_PAYMENT_AMOUNTS",
                                sale.start(), sale.end(), prepayment.start(), prepayment.end(),
                                remainder.start(), remainder.end());
                    }
                }
            }
        }
        var delivery = match(DELIVERY, source);
        if (delivery != null && out.supported(delivery.start(), delivery.end())) {
            text(out, delivery, "p62f1", "schedule", "p64f1", "dates", "p65f1", "place");
            option(out, delivery, "p61x1", "出卖人送货");
            option(out, delivery, "p62x1", "分批交付");
        }
        var inspection = match(INSPECTION, source);
        if (inspection != null && out.supported(inspection.start(), inspection.end())) {
            text(out, inspection, "p68f1", "days");
            out.supplemental(inspection.start(), inspection.end());
        }
        supplement(out, REPLACEMENT, source);
        var prepayment = match(PREPAYMENT, source);
        if (prepayment != null && out.supported(prepayment.start(), prepayment.end())) {
            out.supplemental(prepayment.start(), prepayment.end());
            // The printed option fixes payment at signing. Keep a different agreed deadline in the free-text blank.
            for (String field : List.of("p54x1", "p54f1", "p54f2", "p54f3")) out.omit(field);
        }
        supplement(out, REMAINDER, source);
    }

    private static void lease(String source, Output out) {
        var parties = match(LEASE, source);
        if (parties != null) text(out, parties, "p46f1", "lessor", "p57f1", "lessee", "p69f1", "address",
                "p207i1", "address", "p76f1", "use");
        var term = match(TERM, source);
        if (term != null && out.supported(term.start(), term.end())) {
            text(out, term, "p83f1", "y1", "p83f2", "m1", "p83f3", "d1",
                    "p83f4", "y2", "p83f5", "m2", "p83f6", "d2");
        }
        var rent = match(RENT, source);
        if (rent != null && out.supported(rent.start(), rent.end())) {
            text(out, rent, "p87f1", "amount");
            option(out, rent, "p88x1", "月");
        }
        var pay = match(RENT_DAY, source);
        if (pay != null && out.supported(pay.start(), pay.end())) {
            text(out, pay, "p90f1", "day", "p91f1", "day");
        }
        var deposit = match(DEPOSIT, source);
        if (deposit != null && out.supported(deposit.start(), deposit.end())) text(out, deposit, "p99f1", "amount");
        var expenses = FEES.matcher(source);
        var responsibilities = new LinkedHashMap<String, List<MatchResult>>();
        while (expenses.find()) {
            if (!out.supported(expenses.start(), expenses.end())) continue;
            String row = "出租人".equals(expenses.group("party")) ? "p104x" : "p105x";
            String fees = expenses.group("fees");
            for (var item : Map.of("物业费", "1", "水", "2", "电", "3", "燃气", "8").entrySet()) {
                if (Pattern.compile("(?:^|[、及和]|租期内)" + item.getKey() + "(?:费)?(?=[、及和]|$)")
                        .matcher(fees).find()) {
                    responsibilities.computeIfAbsent(row + item.getValue(), ignored -> new ArrayList<>())
                            .add(expenses.toMatchResult());
                }
            }
        }
        responsibilities.forEach((field, matches) -> {
            String otherParty = field.startsWith("p104") ? "p105" : "p104";
            if (!responsibilities.containsKey(otherParty + field.substring(4))) {
                option(out, matches.getFirst(), field, "选用");
            }
        });
        supplement(out, HANDOVER, source);
        supplement(out, REFUND, source);
    }

    private static MatchResult match(Pattern pattern, String source) {
        var matcher = pattern.matcher(source);
        if (!matcher.find()) return null;
        var result = matcher.toMatchResult();
        return matcher.find() ? null : result;
    }

    private static void text(Output out, MatchResult match, String... pairs) {
        for (int index = 0; index < pairs.length; index += 2) {
            String group = pairs[index + 1];
            if (match.start(group) >= 0) out.text(pairs[index], match.start(group), match.end(group));
        }
    }

    private static void option(Output out, MatchResult match, String field, String value) {
        out.normalized(field, value, "CONTRACT_OPTION", match.start(), match.end());
    }

    private static void supplement(Output out, Pattern pattern, String source) {
        var match = match(pattern, source);
        if (match != null) out.supplemental(match.start("clause"), match.end("clause"));
    }

    private static BigDecimal number(String value) { return new BigDecimal(value.replace(",", "")); }
    private static String money(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
}

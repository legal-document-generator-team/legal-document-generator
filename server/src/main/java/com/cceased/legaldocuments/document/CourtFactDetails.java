package com.cceased.legaldocuments.document;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Locates separately reviewable details of compound statements in the evidence. */
final class CourtFactDetails {
    private static final Pattern EVENT = Pattern.compile(
            "实付|实际(?:支付|交付|提供)|转账|付款|交付借款|收到(?:款项|借款)|"
                    + "归还本金|偿还本金|尚欠本金|未还本金");
    private static final Pattern RELATIVE_TIME = Pattern.compile("借款当日|转账当日|当日|当天|昨日|昨天|今日|今天");
    private static final Pattern NON_EVENT = Pattern.compile("如果|假如|计划|拟|尚未|未曾|并未|没有|将于|请求|判令");
    private static final Pattern LOAN_PARTIES = Pattern.compile(
            "(?<parties>[\\p{IsHan}A-Za-z·]{2,24}向[\\p{IsHan}A-Za-z·]{2,24})借款");
    private static final Pattern REPAYMENT_DATE = Pattern.compile("(?:前归还|前还款|前偿还|到期)");
    private static final Pattern SOURCE_DOCUMENT = Pattern.compile(
            "^(?:[\\p{IsHan}A-Za-z·]{2,24})?(?:提交|出示|提供)(?:了)?(?:借条|借据|借款合同|转账记录)[。；;]?$");
    private static final Pattern NOTE = Pattern.compile("(?:签署|签订|出具|签)(?:了)?(?:借条|借据|借款合同)");
    private static final Pattern INTEREST_TERM = Pattern.compile("(?:双方)?(?:未约定利息|未约定利率|没有约定利息)");
    private static final Pattern NO_INTEREST_REQUEST = Pattern.compile("(?:不主张利息|不请求利息|放弃利息请求)");
    private static final Pattern PRINCIPAL_REQUEST = Pattern.compile("(?:偿还|归还|支付)(?:借款)?本金");
    private static final Pattern SENTENCE_END = Pattern.compile("[。；;！？!?\\r\\n]");

    record Detail(String label, int start, int end) {}

    private CourtFactDetails() {}

    static boolean isSingleQuotedAssertion(String quote) {
        String text = quote.strip();
        if (text.matches("^(?:证据包括|证据有)[^。；;]+[。；;]?$")) return true;
        if (text.matches("^[^。；;，,、]{2,28}向[^。；;，,、]{2,20}借款[。；;]?$")) return true;
        if (text.matches("^[^。；;，,、]{2,24}(?:借款当日|当日|当天)支付[。；;]?$")) return true;
        if (!text.matches("^[^。；;，,、]{1,40}转账(?:给|至)[^。；;，,、]{1,20}[。；;]?$")) return false;
        var entities = D01EntityScanner.scan(text);
        return entities.size() == 1 && entities.getFirst().key().kind() == D01EntityScanner.Kind.DATE
                && entities.getFirst().mentions().size() == 1;
    }

    static boolean directlySubmittedDocument(String quote) {
        return SOURCE_DOCUMENT.matcher(quote).matches();
    }

    static List<List<Detail>> groups(String source, List<CourtPartyEvidence.Party> parties) {
        var groups = new ArrayList<List<Detail>>();
        for (var party : parties) {
            var address = CourtPartyEvidence.domicile(source, party);
            if (address != null && source.substring(party.end(), address.start()).matches(".*[，,].*")) {
                groups.add(List.of(new Detail("住所地", address.start(), address.end()),
                        new Detail("当事人姓名", party.start(), party.end())));
            }
        }
        var entities = D01EntityScanner.scan(source);
        var dates = entities.stream().filter(entity -> entity.key().kind() == D01EntityScanner.Kind.DATE)
                .flatMap(entity -> entity.mentions().stream()).toList();
        var amounts = entities.stream().filter(entity -> entity.key().kind() == D01EntityScanner.Kind.AMOUNT)
                .flatMap(entity -> entity.mentions().stream()).toList();
        for (var amount : amounts) {
            var clause = CourtTypedEvidence.clause(source, amount.startUtf16(), amount.endUtf16());
            var event = EVENT.matcher(clause.text());
            if (!event.find() || NON_EVENT.matcher(clause.text()).find()) continue;
            if (amounts.stream().filter(value -> value.startUtf16() >= clause.start()
                    && value.endUtf16() <= clause.end()).count() != 1) continue;
            var times = dates.stream().filter(date -> date.startUtf16() >= clause.start()
                    && date.endUtf16() <= clause.end()).toList();
            var relative = RELATIVE_TIME.matcher(clause.text());
            Detail date;
            if (times.size() == 1) {
                date = new Detail("日期", times.getFirst().startUtf16(), times.getFirst().endUtf16());
            } else if (times.isEmpty() && relative.find()) {
                date = new Detail("相对日期", clause.start() + relative.start(), clause.start() + relative.end());
            } else {
                continue;
            }
            if (event.end() + clause.start() > amount.startUtf16()) continue;
            groups.add(List.of(new Detail("金额", amount.startUtf16(), amount.endUtf16()), date));
        }
        var sentences = SENTENCE_END.matcher(source);
        int begin = 0;
        while (sentences.find()) {
            addLoanSentence(source, begin, sentences.start(), dates, amounts, groups);
            begin = sentences.end();
        }
        addLoanSentence(source, begin, source.length(), dates, amounts, groups);
        return groups;
    }

    private static void addLoanSentence(String source, int start, int end,
                                       List<D01EntityScanner.Mention> dates, List<D01EntityScanner.Mention> amounts,
                                       List<List<Detail>> groups) {
        String sentence = source.substring(start, end);
        var parties = LOAN_PARTIES.matcher(sentence);
        var details = new ArrayList<Detail>();
        if (parties.find() && !NON_EVENT.matcher(sentence.substring(0, parties.start())).find()) {
            details.add(new Detail("借款双方", start + parties.start("parties"), start + parties.end("parties")));
            for (var date : dates) {
                if (date.startUtf16() < start || date.endUtf16() > end) continue;
                if (date.endUtf16() <= start + parties.start()) {
                    details.add(new Detail("借款日期", date.startUtf16(), date.endUtf16()));
                } else if (REPAYMENT_DATE.matcher(CourtTypedEvidence.clause(
                        source, date.startUtf16(), date.endUtf16()).text()).find()) {
                    details.add(new Detail("约定还款期限", date.startUtf16(), date.endUtf16()));
                }
            }
            for (var amount : amounts) {
                if (amount.startUtf16() < start + parties.end() || amount.endUtf16() > end) continue;
                String between = source.substring(start + parties.end(), amount.startUtf16()).strip();
                if (between.isEmpty() || "人民币".equals(between)) {
                    details.add(new Detail("借款金额", "人民币".equals(between) ? start + parties.end() : amount.startUtf16(),
                            amount.endUtf16()));
                }
            }
            addMatches(details, sentence, start, NOTE, "借款凭证");
            addMatches(details, sentence, start, INTEREST_TERM, "利息约定");
        } else if (sentence.contains("请求") && PRINCIPAL_REQUEST.matcher(sentence).find()) {
            var interest = NO_INTEREST_REQUEST.matcher(sentence);
            if (interest.find()) {
                var request = PRINCIPAL_REQUEST.matcher(sentence.substring(0, interest.start()));
                if (request.find()) {
                    details.add(new Detail("本金诉请", start + request.start(), start + interest.start()
                            - (sentence.charAt(interest.start() - 1) == '，' ? 1 : 0)));
                    details.add(new Detail("利息诉请", start + interest.start(), start + interest.end()));
                }
            }
        } else if (sentence.matches("^[^。；;]{0,48}付款[，,]\\s*实际(?:支付|交付)[^。；;]+$")) {
            var localDates = dates.stream().filter(date -> date.startUtf16() >= start && date.endUtf16() <= end).toList();
            var localAmounts = amounts.stream().filter(amount -> amount.startUtf16() >= start && amount.endUtf16() <= end).toList();
            if (localDates.size() == 1 && localAmounts.size() == 1) {
                var date = localDates.getFirst();
                var amount = localAmounts.getFirst();
                details.add(new Detail("付款日期", date.startUtf16(), date.endUtf16()));
                details.add(new Detail("实际交付金额", amount.startUtf16(), amount.endUtf16()));
            }
        }
        if (details.size() >= 2) groups.add(details);
    }

    private static void addMatches(List<Detail> details, String sentence, int offset, Pattern pattern, String label) {
        var match = pattern.matcher(sentence);
        while (match.find()) details.add(new Detail(label, offset + match.start(), offset + match.end()));
    }
}

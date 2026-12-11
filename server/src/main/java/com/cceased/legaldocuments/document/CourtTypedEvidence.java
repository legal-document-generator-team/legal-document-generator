package com.cceased.legaldocuments.document;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Recognizes complete, locally grounded court facts when a mapping omitted an explicit field. */
final class CourtTypedEvidence {
    private static final Pattern CLAUSE = Pattern.compile("[。；;！？!?\\n]|[，,、](?![0-9０-９])");
    private static final Pattern PAID = Pattern.compile("实付|实际(?:支付|交付|提供)|完成(?:银行)?转账|"
            + "(?:银行)?转账|付款|放款|(?:收[到取]|已收)(?:款项|借款)|交付(?:款项|借款)");
    private static final Pattern PROPOSED = Pattern.compile("拟(?:向|转账|支付|交付)|计划|预定|"
            + "尚未|未曾|没有|并未|未实际|未支付|未交付|未放款|未转账|未收到|应当|应于|如若|如果|失败|"
            + "拟定|提交|起诉|打印|判决|签署|签字");
    private static final Pattern TERM = Pattern.compile("(?:还款期限|到期日|约定)?.*(?:前还款|前归还|前偿还|一次性归还|到期)");
    private static final Pattern AGREED = Pattern.compile("约定(?:的)?(?:借款|借款金额|本金)|出借");
    private static final Pattern PRINCIPAL = Pattern.compile(
            "(?:尚欠|未还|剩余)(?:借款)?本金|请求[^，,。；;]{0,18}(?:归还|偿还|支付)(?:借款)?本金");
    private static final Pattern REPAID = Pattern.compile("(?:已|曾|曾经)?(?:归还|已还|偿还)(?:借款)?本金");
    private static final Pattern BORROWING_SIGNED = Pattern.compile("签(?:署|订)(?:了)?(?:借条|借据|借款合同|借款协议)");
    private static final Pattern TRANSFER_PROVISION = Pattern.compile("银行转账(?:交付|支付|发放|提供)(?:了)?(?:借款|款项)");
    private static final Pattern GROUP_NATURAL = Pattern.compile(
            "(两名|二名|两位|二位)(原告|被告)(?:均为|均系)自然人");
    private static final Pattern BOTH_NATURAL = Pattern.compile("两人(?:均为|均系)自然人");
    private static final Pattern JOINED_NATURAL = Pattern.compile("(?:均为|均系)自然人");
    private static final Pattern EVIDENCE_LIST = Pattern.compile("(?:证据包括|证据有|证据线索|提交的证据(?:包括|有))[：:\\s]*"
            + "(?<items>[^。；;！？!?\\r\\n]+)");

    record Cue(String path, int start, int end, String option) {
        Cue(String path, int start, int end) { this(path, start, end, ""); }
    }

    private CourtTypedEvidence() {}

    static boolean directlyTransferredLoan(String clause) {
        return !PROPOSED.matcher(clause).find() && TRANSFER_PROVISION.matcher(clause).find()
                && clause.matches("^[^。！？；;，,]{0,24}通过银行转账(?:交付|支付|发放|提供)(?:了)?借款[。！？；;]?$");
    }

    static List<Cue> find(String source, List<CourtPartyEvidence.Party> parties) {
        var output = new ArrayList<Cue>();
        var entities = D01EntityScanner.scan(source);
        for (var entity : entities) {
            for (var mention : entity.mentions()) {
                int start = mention.startUtf16(), end = mention.endUtf16();
                var clause = clause(source, start, end);
                if (entity.key().kind() == D01EntityScanner.Kind.DATE) {
                    if (TERM.matcher(clause.text()).find()) add(output, "facts.term.endDate", start, end);
                    else if (BORROWING_SIGNED.matcher(clause.text()).find() && !PROPOSED.matcher(
                            BORROWING_SIGNED.matcher(clause.text()).replaceAll("签约")).find()) {
                        add(output, "facts.contract.signDate", start, end);
                    }
                    else if (paid(clause.text())) add(output, "facts.provision.date", start, end);
                } else if (entity.key().kind() == D01EntityScanner.Kind.AMOUNT) {
                    if (PRINCIPAL.matcher(clause.text()).find()) add(output, "claims.principal.amount", start, end);
                    else if (REPAID.matcher(clause.text()).find() && !clause.text().contains("请求"))
                        add(output, "facts.repayment.principalPaid", start, end);
                    else if (AGREED.matcher(clause.text()).find()) add(output, "facts.loan.agreedAmount", start, end);
                    else if (paid(clause.text()) && !clause.text().contains("利息"))
                        add(output, "facts.loan.actualAmount", start, end);
                }
            }
        }
        addChoice(output, source, "facts.interest.hasAgreedRate", "(?:未约定利率|未约定利息|没有约定利息)", "无约定利率");
        addChoice(output, source, "claims.interest.requested", "(?:不主张利息|不请求利息|放弃利息请求)", "否");
        addChoice(output, source, "mediation.willingness", "(?<![不未没])(?:同意调解|愿意调解)", "是");
        addChoice(output, source, "mediation.willingness", "(?:不同意调解|不愿调解|拒绝调解)", "否");
        var transfers = TRANSFER_PROVISION.matcher(source);
        while (transfers.find()) {
            if (!PROPOSED.matcher(clause(source, transfers.start(), transfers.end()).text()).find()) {
                output.add(new Cue("facts.loan.provisionMethod", transfers.start(), transfers.end(), "转账"));
            }
        }
        var group = GROUP_NATURAL.matcher(source);
        while (group.find()) {
            String role = "被告".equals(group.group(2)) ? "defendant" : "plaintiff";
            var matching = parties.stream().filter(party -> party.group().equals(role) && party.end() < group.start()).toList();
            if (matching.size() == 2) matching.forEach(party -> output.add(
                    new Cue(party.path("kind"), group.start(), group.end(), "natural")));
        }
        var both = BOTH_NATURAL.matcher(source);
        while (both.find()) {
            var preceding = parties.stream().filter(party -> party.end() < both.start()).toList();
            if (preceding.size() == 2) preceding.forEach(party -> output.add(
                    new Cue(party.path("kind"), both.start(), both.end(), "natural")));
        }
        var joined = JOINED_NATURAL.matcher(source);
        while (joined.find()) {
            int begin = joined.start();
            while (begin > 0 && "。；;！？!?\\n".indexOf(source.charAt(begin - 1)) < 0) begin--;
            int start = begin;
            var matching = parties.stream().filter(party -> party.start() >= start && party.end() <= joined.start()).toList();
            if (matching.size() >= 2 && source.substring(matching.getLast().end(), joined.start()).isBlank()) {
                matching.forEach(party -> output.add(
                        new Cue(party.path("kind"), joined.start(), joined.end(), "natural")));
            }
        }
        var evidence = EVIDENCE_LIST.matcher(source);
        while (evidence.find()) add(output, "facts.evidenceList", evidence.start("items"), evidence.end("items"));
        return output;
    }

    private static boolean paid(String clause) {
        return PAID.matcher(clause).find() && !PROPOSED.matcher(clause).find();
    }

    private static void add(List<Cue> cues, String path, int start, int end) {
        cues.add(new Cue(path, start, end));
    }

    private static void addChoice(List<Cue> cues, String source, String path, String pattern, String option) {
        var match = Pattern.compile(pattern).matcher(source);
        while (match.find()) cues.add(new Cue(path, match.start(), match.end(), option));
    }

    static Clause clause(String source, int start, int end) {
        int left = 0, right = source.length();
        var boundary = CLAUSE.matcher(source);
        while (boundary.find()) {
            if (boundary.end() <= start) left = boundary.end();
            else if (boundary.start() >= end) {
                right = boundary.start();
                break;
            }
        }
        return new Clause(left, right, source.substring(left, right));
    }

    record Clause(int start, int end, String text) {}
}

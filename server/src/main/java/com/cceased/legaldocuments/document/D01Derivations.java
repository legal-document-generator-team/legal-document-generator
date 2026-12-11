package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Computes review suggestions from verified quotations and the bound field definitions. */
final class D01Derivations {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String LENDER = "facts.contract.lender";
    static final String BORROWER = "facts.contract.borrower";
    private static final String PROVISION_DATE = "facts.provision.date";
    private static final String PRINCIPAL = "claims.principal.amount";
    private static final String BALANCE_DATE = "claims.principal.asOfDate";
    private static final String END_DATE = "facts.term.endDate";
    private static final String OVERDUE = "facts.overdue.exists";
    private static final Pattern MATURITY_UNCERTAIN = Pattern.compile(
            "展期|延期|延长(?:了)?(?:借款|还款|履行)期限|宽限期|提前到期|加速到期|(?:已经|全部|全额|已)(?:还清|清偿|结清)"
                    + "|(?:全部|全额)(?:归还|还清|付清|清偿|结清)|(?:还清|清偿|结清)全部");
    private static final Pattern SIGNATURE_DATE = Pattern.compile("signatures\\.[0-9]+\\.date");
    private static final Pattern PARTY_NAME = Pattern.compile("parties\\.(plaintiff|defendant|thirdParty)\\.[0-9]+\\.name");
    private static final String SPACE = "[\\p{javaWhitespace}\\p{Zs}\\u200B\\uFEFF]*";
    private static final String DAY = "[0-9０-９]";
    private static final String BORROWING_DATE = DAY + "{4}" + SPACE + "(?:年" + SPACE + DAY + "{1,2}" + SPACE
            + "月" + SPACE + DAY + "{1,2}" + SPACE + "日|[-－]" + SPACE + DAY + "{1,2}" + SPACE
            + "[-－]" + SPACE + DAY + "{1,2})";
    private static final String NAME = "[\\p{IsHan}a-zA-Z· ]";
    private static final Pattern DATE_OF_LOAN = Pattern.compile("(?<![0-9０-９])(?<value>" + BORROWING_DATE + ")"
            + SPACE + "[，,]?" + SPACE + NAME + "{1,24}向" + NAME + "{1,24}借款");
    private static final String PAYMENT_TEXT = "(?:(?!未|没|不|约定|拟|计划|应当|若|如果|失败)[^。；;！？\\n])";
    private static final Pattern SAME_DAY_PAYMENT = Pattern.compile(
            "(?<=^|[。；;！？\\n])" + PAYMENT_TEXT + "{0,45}(?<value>借款当[日天])" + PAYMENT_TEXT
            + "{0,28}(?:支付|提供|转账|放款)" + PAYMENT_TEXT + "{0,45}(?=[。；;！？\\n]|$)");
    private static final Pattern BALANCE_REQUEST = Pattern.compile(
            "(?:要求|请求)[^。；;！？]{0,15}(?:归还|偿还)(?:借款)?(?:剩余|尚欠)本金");
    private static final String REMAINING_PRINCIPAL = "LOAN_LESS_PAID_PRINCIPAL";
    private static final Pattern BALANCE = Pattern.compile("(?:尚欠|未还|剩余)(?:借款)?本金" + SPACE
            + "(?<value>(?:人民币" + SPACE + ")?" + DAY + "+(?:[,，.．]" + DAY + "+)*"
            + SPACE + "[万元亿]*)(?=[^0-9０-９,，.．]|$)");

    private final Map<String, CourtField> fields;
    private final Map<String, Answer> mapped;
    private final Set<String> mappedPaths;
    private final Map<String, CaseFactExtraction.Fact> facts;
    private final String source;
    private final D01FieldSpec spec;
    private final Set<String> conflicts;
    private final List<ObjectNode> derived = new ArrayList<>();

    record Answer(JsonNode value, List<String> ids) {
        String text() { return value.asString(""); }
    }

    private D01Derivations(TemplateConfiguration template, List<JsonNode> candidates,
                           Map<String, CaseFactExtraction.Fact> facts, String source, D01FieldSpec spec,
                           Set<String> conflicts) {
        this.fields = fields(template);
        this.mapped = answers(fields, candidates);
        this.mappedPaths = candidates.stream().map(item -> item.path("code").asString()).collect(Collectors.toSet());
        this.facts = facts;
        this.source = source;
        this.spec = spec;
        this.conflicts = conflicts;
    }

    static List<ObjectNode> derive(TemplateConfiguration template, List<JsonNode> candidates,
                                   Map<String, CaseFactExtraction.Fact> facts, String source) {
        return new D01Derivations(template, candidates, facts, source, null, Set.of()).derive();
    }

    static List<ObjectNode> derive(TemplateConfiguration template, List<JsonNode> candidates,
                                   Map<String, CaseFactExtraction.Fact> facts, String source, D01FieldSpec spec,
                                   Set<String> conflicts) {
        return new D01Derivations(template, candidates, facts, source, spec, conflicts).derive();
    }

    static Map<String, CourtField> fields(TemplateConfiguration template) {
        return D01CourtContent.extractionFields(template).stream().collect(Collectors.toMap(CourtField::path,
                Function.identity(), (first, second) -> first, LinkedHashMap::new));
    }

    static Map<String, Answer> answers(Map<String, CourtField> fields, List<JsonNode> candidates) {
        var options = new LinkedHashMap<String, Map<JsonNode, Set<String>>>();
        for (var candidate : candidates) {
            String path = candidate.path("code").asString("");
            var field = fields.get(path.replaceFirst("\\.[0-9]+\\.", ".*."));
            if (field == null) continue;
            var value = D01CourtContent.candidateValue(field, candidate);
            if (value == null) continue;
            var ids = options.computeIfAbsent(path, ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(value, ignored -> new LinkedHashSet<>());
            candidate.path("factIds").forEach(id -> ids.add(id.asString()));
        }
        var answers = new LinkedHashMap<String, Answer>();
        options.forEach((path, values) -> {
            if (values.size() == 1) {
                var item = values.entrySet().iterator().next();
                answers.put(path, new Answer(item.getKey(), List.copyOf(item.getValue())));
            }
        });
        return answers;
    }

    private List<ObjectNode> derive() {
        var loanDate = grounded(DATE_OF_LOAN, raw -> TypeNormalizers.date(raw, false));
        if (loanDate != null) {
            var sameDay = grounded(SAME_DAY_PAYMENT, raw -> "借款当天");
            var provision = mapped.get(PROVISION_DATE);
            if (sameDay != null && (!mappedPaths.contains(PROVISION_DATE)
                    || (provision != null && provision.text().equals(loanDate.text())))) {
                add(PROVISION_DATE, loanDate.value(), "PROVISION_ON_LOAN_DATE", ids(loanDate, sameDay), null, false);
            }
            var end = mapped.get(END_DATE);
            if (end == null || loanDate.text().compareTo(end.text()) <= 0) {
                addMissing("facts.term.startDate", loanDate.value(), "TERM_START_FROM_LOAN_DATE", loanDate.ids(), true);
            }
        }
        deriveMaturity();
        deriveAmounts();
        deriveRole(LENDER);
        deriveRole(BORROWER);
        return List.copyOf(derived);
    }

    static Answer asOf(Map<String, Answer> values, Set<String> mappedPaths, Set<String> conflicts) {
        if (conflicts.contains(BALANCE_DATE)) return null;
        var balanceDate = values.get(BALANCE_DATE);
        if (balanceDate != null) return balanceDate;
        if (mappedPaths.contains(BALANCE_DATE) || conflicts.stream().anyMatch(SIGNATURE_DATE.asMatchPredicate())) {
            return null;
        }
        var signatures = values.entrySet().stream().filter(item -> SIGNATURE_DATE.matcher(item.getKey()).matches())
                .map(Map.Entry::getValue).toList();
        if (signatures.isEmpty() || signatures.stream().map(Answer::text).distinct().count() != 1) return null;
        return new Answer(signatures.getFirst().value(), ids(signatures.toArray(Answer[]::new)));
    }

    private void deriveMaturity() {
        var end = mapped.get(END_DATE);
        var asOf = asOf(mapped, mappedPaths, conflicts);
        if (end == null || asOf == null) return;
        boolean due = LocalDate.parse(end.text()).isBefore(LocalDate.parse(asOf.text()));
        if (!mappedPaths.contains("facts.term.isDue")) {
            add("facts.term.isDue", choice(due), "DEADLINE_BEFORE_AS_OF", ids(end, asOf), asOf.text(), false);
        }
        var balance = grounded(BALANCE, TypeNormalizers::amount);
        boolean uncertain = MATURITY_UNCERTAIN.matcher(source).find();
        if (balance != null && !uncertain && !mappedPaths.contains(OVERDUE)) {
            add(OVERDUE, choice(due && new BigDecimal(balance.text()).signum() > 0),
                    "PAST_DEADLINE_WITH_BALANCE", ids(end, asOf, balance), asOf.text(), false);
        }
        var principal = mapped.get(PRINCIPAL);
        var explicitOverdue = mapped.get(OVERDUE);
        if (spec != null && due && !uncertain && balance != null && new BigDecimal(balance.text()).signum() > 0
                && mapped.containsKey(BALANCE_DATE) && !conflicts.contains(OVERDUE)
                && (explicitOverdue == null || "是".equals(explicitOverdue.text()))
                && (principal == null || new BigDecimal(balance.text()).compareTo(principal.value().decimalValue()) == 0)
                && enabled("facts.overdue.since", "OVERDUE_NEXT_DAY")) {
            var start = LocalDate.parse(end.text()).plusDays(1);
            if (!mappedPaths.contains("facts.overdue.since")) {
                add("facts.overdue.since", JSON.getNodeFactory().textNode(start.toString()), "OVERDUE_NEXT_DAY",
                        ids(end, asOf, balance), asOf.text(), false);
            }
        }
    }

    private void deriveAmounts() {
        var interest = mapped.get(D01CourtContent.INTEREST_REQUESTED);
        var rate = mapped.get("facts.interest.hasAgreedRate");
        var noInterest = verifiedNoInterest(interest);
        var claimedInterest = mapped.get("claims.interest.amount");
        boolean noInterestClaim = noInterest != null
                && (claimedInterest == null || claimedInterest.value().decimalValue().signum() == 0);
        if ((spec == null || spec.template().versionNo() < 6) && noInterestClaim && rate != null && "无约定利率".equals(rate.text())
                && !supportingFacts(rate.ids(), "未约定利息", "未约定利率", "无约定利息", "无约定利率").isEmpty()) {
            addMissing("facts.repayment.interestPaid", JSON.getNodeFactory().numberNode(BigDecimal.ZERO),
                    "NO_AGREED_RATE_OR_INTEREST_CLAIM", ids(rate, noInterest), false);
        }
        var principal = mapped.get(PRINCIPAL);
        if (principal == null && noInterestClaim && spec != null && spec.template().versionNo() == 6
                && !MATURITY_UNCERTAIN.matcher(source).find() && !mappedPaths.contains(PRINCIPAL)
                && enabled(PRINCIPAL, REMAINING_PRINCIPAL)) {
            var loan = mapped.get("facts.loan.agreedAmount");
            var paid = mapped.get("facts.repayment.principalPaid");
            var requests = facts.values().stream().filter(fact -> fact.evidence().stream()
                    .anyMatch(ref -> BALANCE_REQUEST.matcher(ref.quote()).find()))
                    .map(CaseFactExtraction.Fact::id).toList();
            if (loan != null && paid != null && !requests.isEmpty()) {
                var amount = loan.value().decimalValue().subtract(paid.value().decimalValue());
                if (paid.value().decimalValue().signum() > 0 && amount.signum() > 0) {
                    var evidence = new ArrayList<>(ids(loan, paid));
                    evidence.addAll(requests);
                    principal = new Answer(JSON.getNodeFactory().numberNode(amount), evidence.stream().distinct().toList());
                    add(PRINCIPAL, principal.value(), REMAINING_PRINCIPAL, principal.ids(), null, true);
                }
            }
        }
        if (principal == null || (!noInterestClaim
                && (interest == null || !"是".equals(interest.text()) || claimedInterest == null))) return;
        BigDecimal total = principal.value().decimalValue();
        if (!noInterestClaim) total = total.add(claimedInterest.value().decimalValue());
        addMissing("claims.totalAmount", JSON.getNodeFactory().numberNode(total.setScale(2)),
                "ADD_PRINCIPAL_AND_INTEREST_CLAIMS", noInterestClaim ? ids(principal, noInterest)
                        : ids(principal, interest, claimedInterest), false);
    }

    private Answer verifiedNoInterest(Answer interest) {
        List<String> candidates;
        if (interest != null) {
            if (!"否".equals(interest.text())) return null;
            candidates = interest.ids();
        } else {
            // Older court forms have no separate choice for whether interest is claimed.
            if (fields.containsKey(D01CourtContent.INTEREST_REQUESTED)) return null;
            candidates = List.copyOf(facts.keySet());
        }
        var supported = supportingFacts(candidates, "不主张利息", "不请求利息", "未主张利息");
        return supported.isEmpty() ? null : new Answer(choice(false), supported);
    }

    private List<String> supportingFacts(List<String> candidates, String... phrases) {
        return candidates.stream().filter(id -> facts.get(id).evidence().stream().anyMatch(ref ->
                Stream.of(phrases).anyMatch(phrase -> !QuoteLocator.find(ref.quote(), phrase).isEmpty()))).toList();
    }

    private void deriveRole(String path) {
        var role = mapped.get(path);
        if (role == null) return;
        var other = mapped.get(path.equals(LENDER) ? BORROWER : LENDER);
        if (other != null && role.text().strip().equals(other.text().strip())) return;
        var names = mapped.entrySet().stream().filter(entry -> PARTY_NAME.matcher(entry.getKey()).matches()
                && role.text().strip().equals(entry.getValue().text().strip())).map(Map.Entry::getValue).toList();
        if (names.size() == 1) add(path, role.value(), "ROLE_MATCHES_PARTY_NAME", ids(role, names.getFirst()), null, false);
    }

    private Answer grounded(Pattern pattern, Function<String, String> parse) {
        var matches = new LinkedHashMap<String, Set<String>>();
        for (var fact : facts.values()) {
            for (var ref : fact.evidence()) {
                int from = Math.max(0, ref.startUtf16() - 45);
                // Keep the matching window bounded around the verified excerpt.
                int to = Math.min(source.length(), ref.endUtf16() + 80);
                var matcher = pattern.matcher(source).region(from, to).useAnchoringBounds(false).useTransparentBounds(true);
                while (matcher.find()) {
                    if (matcher.start("value") < ref.startUtf16() || matcher.end("value") > ref.endUtf16()) continue;
                    String value = parse.apply(matcher.group("value"));
                    if (!value.isEmpty()) matches.computeIfAbsent(value, ignored -> new LinkedHashSet<>()).add(fact.id());
                }
            }
        }
        if (matches.size() != 1) return null;
        var entry = matches.entrySet().iterator().next();
        return new Answer(JSON.getNodeFactory().textNode(entry.getKey()), List.copyOf(entry.getValue()));
    }

    private void addMissing(String path, JsonNode value, String rule, List<String> ids, boolean inferred) {
        if (!mappedPaths.contains(path)) add(path, value, rule, ids, null, inferred);
    }

    private void add(String path, JsonNode value, String rule, List<String> ids, String asOf, boolean inferred) {
        var field = fields.get(path);
        if (field == null || !enabled(path, rule)) return;
        if (ids.isEmpty() || !D01CourtContent.validValue(field, value)) {
            return;
        }
        String display = value.isNumber() ? value.decimalValue().toPlainString() : value.asString();
        var item = JSON.createObjectNode().put("code", path).put("value", display).put("origin", "DERIVED")
                .put("rule", rule);
        item.set("basedOn", JSON.valueToTree(ids));
        if (asOf != null) item.put("asOf", asOf);
        if (inferred) item.put("inferred", true);
        derived.add(item);
    }

    private boolean enabled(String path, String name) {
        if (spec == null) return true;
        var target = spec.resolve(path);
        var rule = target == null ? null : target.field().rules().derive();
        return rule != null && rule.enabled() && name.equals(rule.rule()) && !conflicts.contains(path)
                && conflicts.stream().map(spec::resolve).filter(java.util.Objects::nonNull)
                        .map(conflict -> conflict.field().path())
                        .filter(dependency -> !dependency.equals("signatures.*.date") || !mapped.containsKey(BALANCE_DATE))
                        .noneMatch(rule.dependsOn()::contains);
    }

    private static JsonNode choice(boolean yes) {
        return JSON.getNodeFactory().textNode(yes ? "是" : "否");
    }

    private static List<String> ids(Answer... sources) {
        return Stream.of(sources).flatMap(source -> source.ids().stream()).distinct().toList();
    }
}

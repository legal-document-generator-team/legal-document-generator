package com.cceased.legaldocuments.document;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Binds explicit party names and repeated rows to their complete source spans. */
final class CourtPartyEvidence {
    private static final Map<String, String> ROLES = Map.of("原告", "plaintiff", "被告", "defendant",
            "第三人", "thirdParty", "诉讼代理人", "agents", "代理人", "agents");
    private static final Pattern ROLE = Pattern.compile("诉讼代理人|代理人|原告|被告|第三人");
    private static final String END = "于[\\p{Nd}二〇零今昨]|住所地|住址|居住地|联系地址|户籍地|身份证|"
            + "联系电话|电话|系自然人|均为|均系|分别|共同|本人|请求|明确|主张|提供|收到|签署|签字|提起|拒绝|"
            + "向[^，,。；;]{1,20}(?:借款|转账|付款)";
    private static final Pattern NAME = Pattern.compile(
            "^[\\p{Z}\\s]*(?:姓名(?:为|[：:])?|名为|为|系|是|[：:])?[\\p{Z}\\s]*"
                    + "(?<name>[\\p{IsHan}A-Za-z·・]{2,48}?)(?=" + END + "|[、，,。；;！？!?（(\\r\\n]|$)");
    private static final Pattern SUBSEQUENT = Pattern.compile(
            "^[\\p{Z}\\s]*(?<name>[\\p{IsHan}A-Za-z·・]{2,48}?)(?=" + END + "|[、，,。；;！？!?（(\\r\\n]|$)");
    private static final Pattern NON_NAME_START = Pattern.compile(
            "^(?:均|共同|分别|已|未|及|和|与|请求|住所|住|系|为|的|应|实际|明确|在|收到|签|提出|认为|愿|辩称|"
                    + "收取|拒绝|转账|付款|还款|归还|偿还|借款|补充|称|否认|确认|同意|不同意|列席)");
    private static final Pattern ADDRESS = Pattern.compile(
            "^[\\p{Z}\\s]*[，,]?[\\p{Z}\\s]*(?:住所地|户籍地)(?:地址)?(?:在|为|是|[：:])?[\\p{Z}\\s]*"
                    + "(?<address>[^。、；;，,！？!?\\r\\n]+)");

    record Party(String group, int row, int start, int end, String name) {
        String path(String field) { return "parties." + group + "." + row + "." + field; }
    }

    private CourtPartyEvidence() {}

    static List<Party> find(String source) {
        var found = new ArrayList<Party>();
        var identities = new LinkedHashSet<String>();
        var role = ROLE.matcher(source);
        while (role.find()) {
            int begin = role.end();
            var nextRole = ROLE.matcher(source).region(begin, source.length());
            int limit = nextRole.find() ? nextRole.start() : source.length();
            // A conjunction before another labelled party belongs to neither name.
            if (limit < source.length() && limit > begin && "与和及".indexOf(source.charAt(limit - 1)) >= 0) limit--;
            var name = NAME.matcher(source).region(begin, limit);
            if (!name.lookingAt()) continue;
            String group = ROLES.get(role.group());
            register(found, identities, group, source, name.start("name"), name.end("name"));
            int cursor = name.end("name");
            while (cursor < limit && source.charAt(cursor) == '、') {
                var next = SUBSEQUENT.matcher(source).region(cursor + 1, limit);
                if (!next.lookingAt()) break;
                register(found, identities, group, source, next.start("name"), next.end("name"));
                cursor = next.end("name");
            }
        }
        return List.copyOf(found);
    }

    private static void register(List<Party> parties, java.util.Set<String> identities, String group,
                                 String source, int start, int end) {
        String name = source.substring(start, end);
        if (NON_NAME_START.matcher(name).find() || !identities.add(group + "|" + name)) return;
        int row = (int) parties.stream().filter(party -> party.group().equals(group)).count();
        if (row < D01CourtContent.MAX_ROWS) parties.add(new Party(group, row, start, end, name));
    }

    static QuoteLocator.Hit domicile(String source, Party party) {
        var match = ADDRESS.matcher(source).region(party.end(), source.length());
        if (!match.lookingAt()) return null;
        return new QuoteLocator.Hit(match.start("address"), match.end("address"));
    }
}

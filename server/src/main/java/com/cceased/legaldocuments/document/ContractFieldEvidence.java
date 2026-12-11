package com.cceased.legaldocuments.document;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Unambiguous language cues for the coarse-grained published contract fields. */
final class ContractFieldEvidence {
    private static final Map<String, Pattern> SALE = rules(new String[][] {
        {"buyer", "^(?:需方|买方|买受人|采购方)(?:为|系|[：:])"},
        {"seller", "^(?:供方|卖方|出卖人|供货方)(?:为|系|[：:])"},
        {"goods", "^(?:货物|产品|商品)(?:为|包括|[：:])|^[\\p{IsHan}A-Za-z]{2,24}"
                + "[一二三四五六七八九十百两0-9０-９]+(?:箱|件|套|台|批|包|吨)[。；;]?$"},
        {"quality", "按[^。；]{1,30}(?:样品|标准|工艺|技术要求)[^。；]{0,16}(?:生产|制造|加工|供货)"},
        {"packaging", "^(?:包装(?:方式|要求|材料)?[：:]|(?:每件|每箱|逐件)(?:应|须)?(?:单独)?(?:使用|采用)[^。；]{1,16}(?:袋|箱|包装)"
                + "|(?:不得|禁止|不能)使用(?:回收|损坏|破损)(?:箱|包装))"},
        {"settlement", "预付款|付清|结清(?:货款|价款)|分期支付|(?:货款|价款)(?:的)?(?:结算|支付)(?:方式|期限)"},
        {"delivery", "交付(?:到|至|地点|地址|方式)|交货(?:到|至|地点|地址|方式)|送达|送至|送到|运至"},
        {"inspection", "(?:双方|到货后|现场|随机|抽样|交货后)(?:双方|共同|进行|安排|现场|随机|对货物)*(?:抽检|抽查|验收|检验)(?!样品|录像|照片|记录)"},
        {"warranty", "保修期|质保期|质保期限|质量保证期|免费维修期"}
    });
    private static final Map<String, Pattern> LEASE = rules(new String[][] {
        {"lessor", "^出租人(?:为|系|[：:])"},
        {"lessee", "^承租人(?:为|系|[：:])"},
        {"term", "租期(?:为|共|自|从)|租赁(?:期限|期间)(?:为|共|自|从)|租赁期限"},
        {"rent", "^(?:本合同)?(?:每月租金|月租金|月租|租金(?:为|标准|金额))"},
        {"deposit", "^押金(?:为|金额|人民币|[：:0-9０-９])"},
        {"handover", "(?:交还|退还|交付)[^。；]{0,8}(?:钥匙|房屋)|(?:交房|退房|腾退)日期"},
        {"subletting", "(?:不得|可以|允许|同意|禁止)(?:向[^。；]{0,15})?转租"},
        {"maintenance", "(?:负责|承担)[^。；]{0,12}(?:维修|修缮)|(?:维修|修缮)[^。；]{0,12}由[^。；]{0,12}(?:负责|承担)"}
    });

    private ContractFieldEvidence() {}

    static boolean supplementary(String document, String path, String quote) {
        String clause = quote.strip();
        if ("D09".equals(document) && "inspection".equals(path)) {
            return clause.matches("^(?:双方|甲方|乙方)?(?:保留|保存|留存)(?:抽检|抽查|验收)(?:样品|记录|照片|录像)[。；;]?$");
        }
        if ("D09".equals(document) && "settlement".equals(path)) {
            return clause.matches("^(?:另(?:有|约定)[：:]?)?(?:不接受|不得使用|禁止使用)(?:现场)?现金(?:付款|支付)?[。；;]?$");
        }
        if (!"D10".equals(document)) return false;
        return ("term".equals(path) && clause.matches("^(?:另约定)?续租(?:需|须|应)[^。；]{0,12}(?:签约|签订合同)[。；;]?$"))
                || ("deposit".equals(path) && clause.matches("^押金收据[^。；]{0,12}(?:签收|留存|保存)[。；;]?$"))
                || ("maintenance".equals(path) && clause.matches("^预约(?:维修|修缮)(?:须|应|需)[^。；]{0,12}[。；;]?$"))
                || ("handover".equals(path) && clause.matches("^(?:另约定)?(?:双方|共同)?核对[^。；]{0,12}(?:照片|凭证)[。；;]?$"));
    }

    static String match(String document, String quote) {
        var options = switch (document) {
            case "D09" -> SALE;
            case "D10" -> LEASE;
            default -> Map.<String, Pattern>of();
        };
        String fact = quote.strip();
        var matches = options.entrySet().stream().filter(entry -> entry.getValue().matcher(fact).find())
                .map(Map.Entry::getKey).toList();
        return matches.size() == 1 ? matches.getFirst() : "";
    }

    private static Map<String, Pattern> rules(String[][] entries) {
        var rules = new LinkedHashMap<String, Pattern>();
        for (var entry : entries) rules.put(entry[0], Pattern.compile(entry[1]));
        return Map.copyOf(rules);
    }
}

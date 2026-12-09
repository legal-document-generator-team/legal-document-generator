package com.cceased.legaldocuments.document;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class QuoteLocatorTest {
    @Test
    void trimsModelPunctuationOnlyWhenNoFullMatchExists() {
        String source = "📄甲确认支付 5,000 元，乙后来又提到5,000元。";
        var locator = new QuoteLocator(source);
        var hit = locator.locate("“ 5,000元。 ”", "「甲确认支付5,000元。」").hit();
        assertEquals(source.indexOf("5,000"), hit.start());
        assertEquals("5,000 元", source.substring(hit.start(), hit.end()));
        assertEquals(QuoteLocator.Problem.AMBIGUOUS, locator.locate("【5,000元】", "").problem());
        assertEquals(List.of(), QuoteLocator.find("余额25,000元", "，5,000元。"));
        assertEquals(List.of(), QuoteLocator.find("余额5,000元", "«-5,000元»"));
        assertEquals(List.of(), QuoteLocator.find("余额5,000元", "【】"));

        String literal = "已还【5,000元】，另见5,000元。";
        assertEquals(List.of(new QuoteLocator.Hit(2, 10)), QuoteLocator.find(literal, "【5,000元】"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            借款日为2026 年 1 月 10 日。|2026年1月10日|2026 年 1 月 10 日
            已还5,000 元，剩余25,000 元。|5,000元|5,000 元
            住所示例市明德区清和路 12 号。|示例市明德区清和路12号|示例市明德区清和路 12 号
            签署日期为2026 年 12 月 7 日。|2026年12月7日|2026 年 12 月 7 日
            截止日为2026 年 6 月 30 日。|2026年6月30日|2026 年 6 月 30 日
            已转账30，000 元。|30,000元|30，000 元
            记录日期２０２６年。|2026年|２０２６年
            归还本金5,000\u00a0元。|5,000元|5,000\u00a0元
            附件\u200b借\ufeff条。|附件借条|附件\u200b借\ufeff条
            """)
    void findsTheOriginalSpan(String source, String quote, String original) {
        int start = source.indexOf(original);
        assertEquals(List.of(new QuoteLocator.Hit(start, start + original.length())), QuoteLocator.find(source, quote));
    }

    @Test
    void neverCutsAGroupedNumberOrAnExpandedCodePoint() {
        assertEquals(List.of(), QuoteLocator.find("余额２５，０００ 元", "5,000元"));
        assertEquals(List.of(), QuoteLocator.find("余额２ ５，０００ 元", "5,000元"));
        assertEquals(List.of(), QuoteLocator.find("余额３，０００ 元", "３"));
        assertEquals(List.of(), QuoteLocator.find("规格①㍿", "会社"));
        assertEquals(List.of(new QuoteLocator.Hit(1, 3)), QuoteLocator.find("例𠀀。", "𠀀"));
    }

    @Test
    void keepsAllOccurrencesAndRejectsEmptyQuotes() {
        assertEquals(List.of(new QuoteLocator.Hit(0, 3), new QuoteLocator.Hit(4, 6)),
                QuoteLocator.find("借 条、借条", "借条"));
        assertEquals(List.of(), QuoteLocator.find("甲", ""));
        assertEquals(List.of(), QuoteLocator.find("甲", " \u00a0\u200b\ufeff"));
    }

    @Test
    void explainsAmbiguityAndUsesAUniqueContextWithOriginalOffsets() {
        String source = "📄双方约定６，０００ 元，实际支付6,000\u202f元。备注支付6,000元。";
        var locator = new QuoteLocator(source);
        var selected = locator.locate("6,000元", "实际支付６，０００元");
        assertNull(selected.problem());
        assertEquals("6,000\u202f元", source.substring(selected.hit().start(), selected.hit().end()));
        assertEquals(source.indexOf("6,000"), selected.hit().start());
        assertEquals(QuoteLocator.Problem.AMBIGUOUS, locator.locate("6,000元", "").problem());
        assertEquals(QuoteLocator.Problem.CONTEXT_NOT_UNIQUE, locator.locate("6,000元", "支付6,000元").problem());
        assertEquals(QuoteLocator.Problem.NOT_FOUND, locator.locate("3,000元", "实际支付").problem());
    }
}

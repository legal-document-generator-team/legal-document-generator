package com.cceased.legaldocuments.document;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class TypeNormalizersTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            三万元 | 30000
            两千五百元 | 2500
            三万五千元 | 35000
            3万5千元 | 35000
            5千元 | 5000
            三万零五元 | 30005
            十二元 | 12
            一亿元 | 100000000
            """)
    void normalizesColloquialAndMixedAmounts(String raw, String value) {
        assertEquals(value, TypeNormalizers.amount(raw));
        assertEquals(value, TypeNormalizers.additionalAmount(raw));
    }

    @Test
    void refusesAmbiguousAmountsAndClippedChineseAmountTokens() {
        for (String raw : new String[]{"三万五", "三万五元", "五千", "五千五元", "三千五万六亿",
                "三千五千元", "三万元或五万元", "3万5千", "零万元", "三万五百千元"}) {
            assertEquals("", TypeNormalizers.amount(raw), raw);
        }
        for (String raw : new String[]{"二万五千元", "两万 5千元", "二万\u00a0五千元"}) {
            int start = raw.lastIndexOf('千') - 1;
            assertTrue(TypeNormalizers.cutsChineseAmount(raw, start, raw.length(), raw.length()));
        }
        String raw = "已还五千元。";
        assertFalse(TypeNormalizers.cutsChineseAmount(raw, 2, 5, 5));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            2026年1月10号 | 2026-01-10
            2026/1/10 | 2026-01-10
            ２０２６／１／１０ | 2026-01-10
            二〇二六年一月十日 | 2026-01-10
            二零二六年十二月七日 | 2026-12-07
            二〇二六年二月二十日 | 2026-02-20
            二〇二六年一月三十一号 | 2026-01-31
            """)
    void normalizesNaturalLanguageDates(String raw, String value) {
        assertEquals(value, TypeNormalizers.date(raw, false));
        assertEquals(value, TypeNormalizers.additionalDate(raw, false));
    }

    @Test
    void rejectsInvalidNaturalLanguageDates() {
        for (String raw : new String[]{"2026/2/30", "2026年2月30号", "二〇二六年二月三十日",
                "二〇二六年十三月七日", "二〇二六年一月三十二日", "2026/1-10", "二〇二六年一月十二三日"}) {
            assertEquals("", TypeNormalizers.date(raw, false), raw);
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            30,000 元 | 30000
            人民币 3.25 万元 | 32500
            ￥３０，０００．５０元 | 30000.5
            0.000001万元 | 0.01
            叁万元整 | 30000
            人民币叁万贰仟元伍角 | 32000.5
            壹万零壹元零陆分 | 10001.06
            壹亿零叁万零伍圆伍角贰分 | 100030005.52
            零元整 | 0
            """)
    void normalizesAnEntireCitedAmount(String raw, String expected) {
        assertEquals(expected, TypeNormalizers.amount(raw));
    }

    @Test
    void doesNotGuessMissingPlacesOrAcceptOnlyPartOfAnAmount() {
        for (String invalid : new String[]{"壹万叁元", "壹佰贰元", "伍仟仟元", "元整", "零万元",
                "叁万元到肆万元", "30,00元", "0.001元", "10000000000000000元", "人民币1元人民币2元"}) {
            assertEquals("", TypeNormalizers.amount(invalid), invalid);
        }
        String upper = "实际支付贰拾叁万元伍角。";
        int start = upper.indexOf("叁");
        int end = upper.indexOf("元") + 1;
        assertTrue(TypeNormalizers.cutsUppercaseAmount(upper, start, end, end));
        start = upper.indexOf("贰");
        assertTrue(TypeNormalizers.cutsUppercaseAmount(upper, start, end, end));
        end = upper.indexOf("角") + 1;
        assertFalse(TypeNormalizers.cutsUppercaseAmount(upper, start, end, end));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            2026 年 1 月 10 日 | 2026-01-10
            2026.1.10 | 2026-01-10
            ２０２６．１．１０ | 2026-01-10
            2026-1-10 | 2026-01-10
            2024年2月29日 | 2024-02-29
            """)
    void normalizesAnEntireCalendarDate(String raw, String expected) {
        assertEquals(expected, TypeNormalizers.date(raw, false));
    }

    @Test
    void rejectsInvalidOrIncompleteDatesForFullDateFields() {
        for (String invalid : new String[]{"2026.2.29", "2026.1-10", "2026.13.1",
                "从2026.1.10起", "2026.1", "2026-01-10或2026-01-11"}) {
            assertEquals("", TypeNormalizers.date(invalid, false), invalid);
        }
        assertEquals("2026-01", TypeNormalizers.date("2026.1", true));
        assertEquals("2026-01", TypeNormalizers.date("2026 年 1 月", true));
    }
}

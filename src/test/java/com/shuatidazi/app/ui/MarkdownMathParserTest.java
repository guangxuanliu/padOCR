package com.shuatidazi.app.ui;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MarkdownMathParserTest {

    private static boolean hasSpan(List<MarkdownMathParser.SpanSpec> spans, MarkdownMathParser.SpanKind kind) {
        for (MarkdownMathParser.SpanSpec sp : spans) {
            if (sp.kind == kind) return true;
        }
        return false;
    }

    @Test
    public void testHeadingsBoldItalicCodeAndMultiplicationGuard() {
        String md = "# 一级标题\n**加粗** 与 *斜体* 以及 3 * 4 * 5\n```java\nint x = **keep**; // \\frac{1}{2}\n```";
        MarkdownMathParser.ParsedDoc doc = MarkdownMathParser.parse(md);
        assertTrue(hasSpan(doc.spans, MarkdownMathParser.SpanKind.HEADING_1));
        assertTrue(hasSpan(doc.spans, MarkdownMathParser.SpanKind.BOLD));
        assertTrue(hasSpan(doc.spans, MarkdownMathParser.SpanKind.ITALIC));
        assertTrue(hasSpan(doc.spans, MarkdownMathParser.SpanKind.CODE_BLOCK));
        assertTrue(doc.displayText.contains("3 * 4 * 5"));
        assertTrue(doc.displayText.contains("int x = **keep**; // \\frac{1}{2}"));
        assertFalse(doc.displayText.startsWith("# "));
    }

    @Test
    public void testStackedFractionAndNestedFallbackAndScripts() {
        String md = "计算 $\\frac{a+b}{2c}$ 与 $\\frac{1}{\\frac{2}{3}}$ 以及 $x^2 + e^{2x+1}$ 和 $S_{k+1}$";
        MarkdownMathParser.ParsedDoc doc = MarkdownMathParser.parse(md);

        int fracCount = 0;
        MarkdownMathParser.SpanSpec firstFrac = null;
        for (MarkdownMathParser.SpanSpec sp : doc.spans) {
            if (sp.kind == MarkdownMathParser.SpanKind.STACKED_FRACTION) {
                fracCount++;
                if (firstFrac == null) firstFrac = sp;
            }
        }
        assertEquals(2, fracCount);
        assertEquals("a+b", firstFrac.numerator);
        assertEquals("2c", firstFrac.denominator);
        assertTrue(doc.displayText.contains("(a+b)/2c"));
        assertTrue(doc.displayText.contains("1/(2/3)"));
        assertTrue(doc.displayText.contains("x²"));
        assertTrue(hasSpan(doc.spans, MarkdownMathParser.SpanKind.SUPERSCRIPT));
        assertTrue(hasSpan(doc.spans, MarkdownMathParser.SpanKind.SUBSCRIPT));
    }

    @Test
    public void testCurrencyDollarPreservedAndObsidianCalloutAndLists() {
        String md = "The price is $500 and $1,200.\n> [!tip] 核心思路\n- 第一点\n1. 第二点";
        MarkdownMathParser.ParsedDoc doc = MarkdownMathParser.parse(md);
        assertTrue(doc.displayText.contains("$500"));
        assertTrue(doc.displayText.contains("$1,200"));
        assertTrue(doc.displayText.contains("💡 解析 核心思路"));
        assertTrue(doc.displayText.contains("• 第一点"));
        assertTrue(hasSpan(doc.spans, MarkdownMathParser.SpanKind.BLOCKQUOTE));
        assertTrue(hasSpan(doc.spans, MarkdownMathParser.SpanKind.BULLET_MARKER));
        assertTrue(hasSpan(doc.spans, MarkdownMathParser.SpanKind.ORDERED_MARKER));
    }

    @Test
    public void testToPlainTextCleansMarkdownAndPreservesComplexExponents() {
        String md = "<think>忽略</think>\n## 答案\n**结论**：$e^{2x+1}$ 与 $\\frac{3}{4}$";
        String plain = MarkdownMathParser.toPlainText(md);
        assertFalse(plain.contains("忽略"));
        assertFalse(plain.contains("##"));
        assertFalse(plain.contains("**"));
        assertTrue(plain.contains("3/4"));
        assertTrue(plain.contains("e^(2x+1)"));
    }
}

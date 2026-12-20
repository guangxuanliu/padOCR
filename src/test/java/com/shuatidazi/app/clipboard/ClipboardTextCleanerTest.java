package com.shuatidazi.app.clipboard;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ClipboardTextCleanerTest {

    @Test
    public void testStripObsidianPdfQuoteAndCitation() {
        String raw = "> IP 地址获取采用 DHCP，由服务器从地址池中为临时接入终端动态分配私有 IP 地址及租期， 并提供默认网关、DNS 等配置。租期届满后，未续租的地址可重新分配，以提高有限地址池的利 用率。\n\n"
                + "[[江苏事业单位计算机历年真题-20261130-v0.2.pdf#page=116&selection=25,3,41,3|江苏事业单位计算机历年真题-20261130-v0.2, 页面 116]]";
        String expected = "IP 地址获取采用 DHCP，由服务器从地址池中为临时接入终端动态分配私有 IP 地址及租期， 并提供默认网关、DNS 等配置。租期届满后，未续租的地址可重新分配，以提高有限地址池的利 用率。";
        assertEquals(expected, ClipboardTextCleaner.cleanPlainText(raw));
    }

    @Test
    public void testStripObsidianMarkdownPdfLink() {
        String raw = "> 第一段要点\n> 第二段要点\n\n[真题汇编, page 12](真题汇编.pdf#page=12&selection=1,0,3,5)";
        assertEquals("第一段要点\n第二段要点", ClipboardTextCleaner.cleanPlainText(raw));
    }

    @Test
    public void testNormalBlockquoteWithoutPdfCitationIsPreserved() {
        String raw = "> 普通引用内容\n> 不含 PDF 来源";
        assertEquals(raw, ClipboardTextCleaner.cleanPlainText(raw));
    }

    @Test
    public void testGoogleAiStudioKatexHtmlCleanedWithoutDuplicates() {
        String html = "<!--StartFragment-->"
                + "<p><strong>反过来也一样</strong>：从 "
                + "<span class=\"katex\"><span class=\"katex-mathml\"><math xmlns=\"http://www.w3.org/1998/Math/MathML\"><semantics><mrow><mn>0</mn></mrow><annotation encoding=\"application/x-tex\">0</annotation></semantics></math></span><span class=\"katex-html\" aria-hidden=\"true\"><span class=\"base\"><span class=\"mord\">0</span></span></span></span>"
                + " 开始，依次加上连续奇数，得到的永远是平方数：</p>"
                + "<ul>"
                + "<li><span class=\"katex\"><span class=\"katex-mathml\"><math><semantics><mrow><mn>0</mn></mrow><annotation encoding=\"application/x-tex\">0 + 1 = 1 = 1^2</annotation></semantics></math></span><span class=\"katex-html\"><span class=\"base\"><span class=\"mord\">0+1=1=12</span></span></span></span></li>"
                + "<li><span class=\"katex\"><span class=\"katex-mathml\"><math><semantics><mrow><mn>1</mn></mrow><annotation encoding=\"application/x-tex\">1 + 3 = 4 = 2^2</annotation></semantics></math></span><span class=\"katex-html\"><span class=\"base\"><span class=\"mord\">1+3=4=22</span></span></span></span></li>"
                + "<li><span class=\"katex\"><span class=\"katex-mathml\"><math><semantics><mrow><mn>4</mn></mrow><annotation encoding=\"application/x-tex\">\\frac{\\sqrt{2}}{3}</annotation></semantics></math></span><span class=\"katex-html\"><span class=\"base\">√2/3</span></span></span></li>"
                + "</ul>"
                + "<!--EndFragment-->";

        String expected = "反过来也一样：从 0 开始，依次加上连续奇数，得到的永远是平方数：\n\n"
                + "• 0 + 1 = 1 = 1²\n"
                + "• 1 + 3 = 4 = 2²\n"
                + "• √(2)/3";
        assertEquals(expected, ClipboardTextCleaner.clean("00\n0+1=1=120+1=1=12", html));
    }

    @Test
    public void testBrokenMarkdownMathFencesFallback() {
        String broken = "反过来也一样：从\n\n"
                + "```\n00\n```\n\n"
                + "开始，依次加上连续奇数，得到的永远是平方数：\n\n"
                + "- ```\n    0+1=1=120+1=1=12\n    ```\n"
                + "- ```\n    1+3=4=221+3=4=22\n    ```\n"
                + "- ```\n    25+11=36=6225+11=36=62\n    ```";
        String cleaned = ClipboardTextCleaner.cleanPlainText(broken);
        assertTrue(cleaned.contains("反过来也一样：从 0 开始，依次加上连续奇数，得到的永远是平方数："));
        assertTrue(cleaned.contains("• 0+1=1=12"));
        assertTrue(cleaned.contains("• 1+3=4=22"));
        assertTrue(cleaned.contains("• 25+11=36=62"));
        assertFalse(cleaned.contains("```"));
        assertFalse(cleaned.contains("00"));
    }

    @Test
    public void testPlainTextLatexPlusVisualPairDeduplication() {
        String raw = "• 0+1=1=1^20+1=1=12\n• 1+3=4=2^21+3=4=22\n• 20%20%";
        String expected = "• 0+1=1=1²\n• 1+3=4=2²\n• 20%";
        assertEquals(expected, ClipboardTextCleaner.cleanPlainText(raw));
    }

    @Test
    public void testNormalNumbersAreNotCorrupted() {
        String raw = "2020年GDP增长100亿元，编码为 0088，比例为 11:22";
        assertEquals(raw, ClipboardTextCleaner.cleanPlainText(raw));
    }
}

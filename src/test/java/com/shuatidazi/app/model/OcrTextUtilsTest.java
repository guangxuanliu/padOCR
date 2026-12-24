package com.shuatidazi.app.model;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class OcrTextUtilsTest {

    @Test
    public void testThinkingParamRejectedMatchesGoogleInvalidArgument() {
        String googleErr = "[{\"error\":{\"code\":400,\"message\":\"Request contains an invalid argument.\",\"status\":\"INVALID_ARGUMENT\"}}]";
        assertTrue(OcrTextUtils.isThinkingParamRejectedError(400, googleErr));
        assertTrue(OcrTextUtils.isThinkingParamRejectedError(400, "Unknown field: enable_thinking"));
        assertFalse(OcrTextUtils.isThinkingParamRejectedError(500, googleErr));
    }

    @Test
    public void testTransient503HighDemandDetection() {
        String gemma503 = "{\"error\":{\"code\":503,\"message\":\"This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later.\",\"status\":\"UNAVAILABLE\"}}";
        assertTrue(OcrTextUtils.isRetryableError(503, gemma503));
        assertTrue(OcrTextUtils.isTransientHighDemandError(503, gemma503));
        String friendly = OcrTextUtils.formatFriendlyApiError("Google", "Gemma 4 31B", 503, gemma503);
        assertTrue(friendly.contains("高峰繁忙"));
        assertTrue(friendly.contains("短时冷却"));
    }

    @Test
    public void testMergeLineBreaksPreservesOptionsAndJoinsHyphens() {
        String raw = "This is an exam-\nple sentence\nwith wraps.\nA. Option one\nB. Option two\n\n中文第一行\n中文第二行";
        String merged = OcrTextUtils.mergeLineBreaks(raw);
        assertEquals("This is an example sentence with wraps.\nA. Option one\nB. Option two\n\n中文第一行中文第二行", merged);
    }

    @Test
    public void testNoTextRefusalAndThinkCleaning() {
        assertTrue(OcrTextUtils.isExplicitNoTextResponse("[[NO_TEXT]]"));
        assertTrue(OcrTextUtils.isExplicitNoTextResponse("抱歉，这张图片中没有任何文字内容"));
        assertTrue(OcrTextUtils.isExplicitNoTextResponse("Sorry, this image contains no visible text."));
        assertFalse(OcrTextUtils.isExplicitNoTextResponse("本题考察马哲基本原理"));
        assertEquals("最终答案", OcrTextUtils.cleanOcrResult("<think>内部思考</think>\n```\n最终答案\n```"));
    }

    @Test
    public void testUrlNormalization() {
        assertEquals("https://api.example.com/v1/models",
                OcrTextUtils.normalizeModelsUrl("https://api.example.com/v1/chat/completions"));
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
                OcrTextUtils.normalizeChatCompletionsUrl("https://generativelanguage.googleapis.com/v1beta/openai/"));
    }

    @Test
    public void testNoProviderErrorIsFriendly() {
        String body = "{\"error\":{\"message\":\"Model id : ZhipuAI/GLM-5.2, has no provider supported\"}}";
        assertTrue(OcrTextUtils.isNoProviderError(body));
        assertTrue(OcrTextUtils.isModelNotFoundError(400, body));
        String friendly = OcrTextUtils.formatFriendlyApiError("魔搭", "GLM-5.2", 400, body);
        assertTrue(friendly.contains("no provider"));
        assertFalse(friendly.contains("参数不兼容"));
    }

    @Test
    public void testLatexFractionToPlain() {
        assertEquals("3/4", OcrTextUtils.latexToPlain("\\frac{3}{4}"));
        assertEquals("增长率为 (a+b)/c", OcrTextUtils.latexToPlain("增长率为 $\\frac{a+b}{c}$"));
        assertEquals("1又1/2", OcrTextUtils.latexToPlain("1\\frac{1}{2}"));
        assertEquals("1/(2/3)", OcrTextUtils.latexToPlain("\\dfrac{1}{\\frac{2}{3}}"));
        assertEquals("x² ≤ 5 × 3", OcrTextUtils.latexToPlain("$x^{2} \\leq 5 \\times 3$"));
        assertEquals("√(a+b)", OcrTextUtils.latexToPlain("\\sqrt{a+b}"));
        assertEquals("增长 12.5%", OcrTextUtils.latexToPlain("增长 12.5\\%"));
        assertEquals("普通文本 a/b 不变", OcrTextUtils.latexToPlain("普通文本 a/b 不变"));
        assertEquals("3/4", OcrTextUtils.cleanOcrResult("```\n\\frac{3}{4}\n```"));
    }

    @Test
    public void testSqrtAlwaysParenthesizedAndUnambiguousWithFractions() {
        // 所有根号内部一律加括号，明确区分 √(a)/b 与 √(a/b)
        assertEquals("√(2)", OcrTextUtils.latexToPlain("\\sqrt{2}"));
        assertEquals("√(2)", OcrTextUtils.latexToPlain("\\sqrt 2"));
        assertEquals("√(2)/3", OcrTextUtils.latexToPlain("\\frac{\\sqrt{2}}{3}"));
        assertEquals("√(2/3)", OcrTextUtils.latexToPlain("\\sqrt{\\frac{2}{3}}"));
        assertEquals("√(a+b)/c", OcrTextUtils.latexToPlain("\\frac{\\sqrt{a+b}}{c}"));
        assertEquals("(√(2)+1)/3", OcrTextUtils.latexToPlain("\\frac{\\sqrt{2}+1}{3}"));
        assertEquals("1/√(2)", OcrTextUtils.latexToPlain("\\frac{1}{\\sqrt{2}}"));
        assertEquals("1/(√(2)+1)", OcrTextUtils.latexToPlain("\\frac{1}{\\sqrt{2}+1}"));
        assertEquals("³√(x+1)", OcrTextUtils.latexToPlain("\\sqrt[3]{x+1}"));
        assertEquals("√(a+b)", OcrTextUtils.latexToPlain("\\sqrt{(a+b)}"));
        assertEquals("0 + 1 = 1 = 1²", OcrTextUtils.latexMathToPlain("0 + 1 = 1 = 1^2"));
        assertEquals("a₁ + a₂ = bₙ", OcrTextUtils.latexMathToPlain("a_1 + a_{2} = b_n"));
        // cleanOcrResult 对明确独立的纯文本 √2 补齐括号，但对 √2/3 不擅自猜测
        assertEquals("√(2) + √(3)", OcrTextUtils.cleanOcrResult("√2 + √3"));
        assertEquals("√2/3", OcrTextUtils.cleanOcrResult("√2/3"));
    }

    @Test
    public void testVisionUnsupportedErrorDetection() {
        String err = "{\"error\":{\"message\":\"Model deepseek-chat does not support image inputs\"}}";
        assertTrue(OcrTextUtils.isVisionUnsupportedError(400, err));
        assertFalse(OcrTextUtils.isThinkingParamRejectedError(400, err));
        String friendly = OcrTextUtils.formatFriendlyApiError("自定义", "DeepSeek", 400, err);
        assertTrue(friendly.contains("不支持图片"));
        assertTrue(friendly.contains("纯文本"));
    }

    @Test
    public void testLongMultilineAndAlternativeLatexFractions() {
        assertEquals("(a + b + c)/(d + e)",
                OcrTextUtils.latexToPlain("\\frac{a + b\n+ c}\n{d + e}"));
        assertEquals("1/(2/(3/4))",
                OcrTextUtils.latexToPlain("\\cfrac{1}{\\cfrac{2}{\\frac{3}{4}}}"));
        assertEquals("(a + b + c)/(d + e)",
                OcrTextUtils.latexToPlain("{a + b + c \\over d + e}"));
        assertEquals("(a + b)/(c + d)",
                OcrTextUtils.latexToPlain("\\begin{array}{c} a + b \\\\ \\hline c + d \\end{array}"));
        assertEquals("(2023年总收入 - 2022年总收入)/2022年总收入 × 100%",
                OcrTextUtils.latexToPlain("\\frac{2023\\text{年总收入} - 2022\\text{年总收入}}{2022\\text{年总收入}} \\times 100\\%"));
        assertEquals("1/2", OcrTextUtils.latexToPlain("\\frac12"));
        assertEquals("1/2", OcrTextUtils.latexToPlain("\\frac 1 2"));
        assertEquals("增长率为(a+b)/c", OcrTextUtils.latexToPlain("增长率为\\frac{a+b}{c}"));
        assertEquals("a/b + c/d", OcrTextUtils.latexToPlain("\\frac{a}{b} + \\frac{c}{d}"));
        assertEquals("1/2 + frac{3}", OcrTextUtils.latexToPlain("\\frac{1}{2} + \\frac{3}"));
    }

    @Test
    public void testStackedTextFractionsAndNegativeCases() {
        assertEquals("(a + b + c)/(d + e)",
                OcrTextUtils.cleanOcrResult("a + b + c\n─────────\nd + e"));
        assertEquals("增长率 = (2023年 - 2022年)/2022年 × 100%",
                OcrTextUtils.cleanOcrResult("2023年 - 2022年\n增长率 = —————— × 100%\n2022年"));
        assertEquals("(x + 1)/(x - 1)",
                OcrTextUtils.cleanOcrResult("x + 1\n-----\nx - 1"));

        // 负向保护：Markdown 表格、带空行的分割线、句末标点段落均不得误改
        String mdTable = "| A | B |\n|---|---|\n| 1 | 2 |";
        assertEquals(mdTable, OcrTextUtils.cleanOcrResult(mdTable));

        String mdRule = "第一段内容。\n\n---\n\n第二段内容。";
        assertEquals(mdRule, OcrTextUtils.cleanOcrResult(mdRule));

        String prose = "第一句总结。\n---\n第二句开始。";
        assertEquals(prose, OcrTextUtils.cleanOcrResult(prose));
    }

    @Test
    public void testCurrencyDollarAndProseUnderscoresPreserved() {
        assertEquals("The company spent $500 in Q1 and $1,200 in Q2.",
                OcrTextUtils.latexToPlain("The company spent $500 in Q1 and $1,200 in Q2."));
        assertEquals("Revenue grew from $120 to $350 in 2025.",
                OcrTextUtils.latexToPlain("Revenue grew from $120 to $350 in 2025."));
        assertEquals("item_1 costs $500 and item_2 costs $600",
                OcrTextUtils.latexToPlain("item_1 costs $500 and item_2 costs $600"));
        assertEquals("Price is $500, ratio is (a+b)/c",
                OcrTextUtils.latexToPlain("Price is $500, ratio is $\\frac{a+b}{c}$"));
        assertEquals("Cost is $500",
                OcrTextUtils.latexToPlain("Cost is \\$500"));
        assertEquals("x₁ + x₂ = 10",
                OcrTextUtils.latexToPlain("$x_1 + x_2 = 10$"));
    }

    @Test
    public void testUnclosedThinkAndStreamingPreview() {
        assertEquals("", OcrTextUtils.cleanExplainDisplay("<think>未闭合思考"));
        assertEquals("正文", OcrTextUtils.cleanExplainDisplay("<think>思考</think>正文<think>尾部截断"));
        assertTrue(OcrTextUtils.formatStreamingDisplay("<think>正在推理中abc", 0).contains("深度思考中"));
        assertEquals("🧠 深度思考中（已推理 128 字）...", OcrTextUtils.formatStreamingDisplay("", 128));
        assertEquals("最终解析", OcrTextUtils.formatStreamingDisplay("<think>思考完毕</think>最终解析", 50));
    }
}

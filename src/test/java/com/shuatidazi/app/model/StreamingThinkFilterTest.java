package com.shuatidazi.app.model;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StreamingThinkFilterTest {

    @Test
    public void testSplitThinkTagsAcrossChunksAndPreservesMarkdownLatex() {
        StreamingThinkFilter f = new StreamingThinkFilter();
        f.appendContent("<th");
        f.appendContent("ink>内部推理123");
        f.appendContent("</thi");
        f.appendContent("nk>\n");
        assertFalse(f.hasVisibleContent());
        assertTrue(f.formatCurrentPreview().contains("深度思考中"));

        f.appendContent("### 解析\n**答案**：$\\frac{3}{4}$");
        assertTrue(f.hasVisibleContent());
        String preview = f.formatCurrentPreview();
        assertTrue(preview.contains("### 解析"));
        assertTrue(preview.contains("**答案**"));
        assertTrue(preview.contains("\\frac{3}{4}"));

        String finalText = f.getFinalVisibleText();
        assertEquals("### 解析\n**答案**：$\\frac{3}{4}$", finalText);
        assertEquals(7, f.getTotalReasoningChars());
    }

    @Test
    public void testCaseInsensitiveThinkAndFallbackReasoning() {
        StreamingThinkFilter f = new StreamingThinkFilter();
        f.appendContent("<THINK>隐藏思考</THINK>");
        f.appendReasoning("步骤一：分析条件。");
        assertFalse(f.hasVisibleContent());
        assertTrue(f.formatCurrentPreview().contains("已推理"));
        assertEquals("", f.getFinalVisibleText());
        assertEquals("步骤一：分析条件。", f.getFallbackReasoningText());
    }

    @Test
    public void testComparisonAngleBracketNotLost() {
        StreamingThinkFilter f = new StreamingThinkFilter();
        f.appendContent("当 x < 5 且 y <the end");
        assertEquals("当 x < 5 且 y <the end", f.getFinalVisibleText());
    }
}

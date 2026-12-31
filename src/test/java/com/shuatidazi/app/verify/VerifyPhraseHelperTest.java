package com.shuatidazi.app.verify;

import com.shuatidazi.app.PhraseStore;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class VerifyPhraseHelperTest {

    @Test
    public void testFormatChipLabelHandlesLongTitleEmptyTitleAndBlankPhrase() {
        assertEquals("独立推理", VerifyPhraseHelper.formatChipLabel(
                new PhraseStore.Phrase("  独立推理  ", "请自行推理")));

        String longTitle = "这是一个非常非常非常非常长超出限制的常用语标题";
        String chip = VerifyPhraseHelper.formatChipLabel(new PhraseStore.Phrase(longTitle, "正文"));
        assertTrue(chip.endsWith("…"));
        assertEquals(VerifyPhraseHelper.MAX_CHIP_LABEL_CHARS + 1, chip.codePointCount(0, chip.length()));

        String fallback = VerifyPhraseHelper.formatChipLabel(
                new PhraseStore.Phrase("   ", "\n  请逐项分析 ABCD\n第二行"));
        assertEquals("请逐项分析 ABCD", fallback);

        assertEquals("常用语", VerifyPhraseHelper.formatChipLabel(new PhraseStore.Phrase("", "   \n ")));
        assertEquals("常用语", VerifyPhraseHelper.formatChipLabel(null));
    }

    @Test
    public void testAppendAndPrependPhraseHandleTrailingNewlinesAndEmptyInputs() {
        assertEquals("题目内容\n\n请逐项分析",
                VerifyPhraseHelper.appendPhrase("题目内容\n\n  ", "  请逐项分析  "));
        assertEquals("请逐项分析",
                VerifyPhraseHelper.appendPhrase("   \n", "请逐项分析"));
        assertEquals("题目内容",
                VerifyPhraseHelper.appendPhrase("题目内容", "   "));

        assertEquals("请先总结\n\n题目内容",
                VerifyPhraseHelper.prependPhrase("  \n题目内容", "  请先总结 "));
        assertEquals("请先总结",
                VerifyPhraseHelper.prependPhrase("", "请先总结"));
        assertEquals("题目内容",
                VerifyPhraseHelper.prependPhrase("题目内容", ""));
    }

    @Test
    public void testInsertPhraseAtStartMiddleEndSelectionAndOutOfBounds() {
        VerifyPhraseHelper.InsertResult atStart = VerifyPhraseHelper.insertPhraseAt("ABC", 0, 0, "提示");
        assertEquals("提示\n\nABC", atStart.text);
        assertEquals("提示".length(), atStart.cursor);

        VerifyPhraseHelper.InsertResult atEnd = VerifyPhraseHelper.insertPhraseAt("ABC", 99, 120, "提示");
        assertEquals("ABC\n\n提示", atEnd.text);
        assertEquals(atEnd.text.length(), atEnd.cursor);

        VerifyPhraseHelper.InsertResult atMid = VerifyPhraseHelper.insertPhraseAt("头尾", 1, 1, "中");
        assertEquals("头\n中\n尾", atMid.text);
        assertEquals("头\n中".length(), atMid.cursor);

        VerifyPhraseHelper.InsertResult replaceSel = VerifyPhraseHelper.insertPhraseAt("你好世界", 4, 2, "AI");
        assertEquals("你好\nAI", replaceSel.text);
        assertEquals(replaceSel.text.length(), replaceSel.cursor);
    }

    @Test
    public void testRemovePhraseSegmentAndContainsSafeAgainstManualEdit() {
        String p1 = "请自行推理";
        String p2 = "逐项分析 ABCD";
        String combined = VerifyPhraseHelper.appendPhrase("原题", p1);
        combined = VerifyPhraseHelper.appendPhrase(combined, p2);

        assertTrue(VerifyPhraseHelper.containsPhraseSegment(combined, p1));
        assertTrue(VerifyPhraseHelper.containsPhraseSegment(combined, p2));

        String removeMid = VerifyPhraseHelper.removePhraseSegment(combined, p1);
        assertEquals("原题\n\n" + p2, removeMid);

        String removeEnd = VerifyPhraseHelper.removePhraseSegment(combined, p2);
        assertEquals("原题\n\n" + p1, removeEnd);

        String prepended = VerifyPhraseHelper.prependPhrase("原题", p1);
        assertEquals("原题", VerifyPhraseHelper.removePhraseSegment(prepended, p1));

        assertEquals("", VerifyPhraseHelper.removePhraseSegment(p1, p1));

        // 用户手工修改常用语正文后应返回 null，绝不误删
        String edited = "原题\n\n请自行推理（已改动）";
        assertFalse(VerifyPhraseHelper.containsPhraseSegment(edited, p1));
        assertNull(VerifyPhraseHelper.removePhraseSegment(edited, p1));
        assertNotNull(VerifyPhraseHelper.removePhraseSegment("原题\n\n" + p1 + " \n", p1));
    }

    @Test
    public void testFilterPhrasesCaseInsensitiveByTitleAndContent() {
        List<PhraseStore.Phrase> all = Arrays.asList(
                new PhraseStore.Phrase("English Vocab", "Explain root and affixes"),
                new PhraseStore.Phrase("逐项辨析", "分析 A B C D 选项"),
                new PhraseStore.Phrase("", "医学病例题眼提取")
        );

        assertEquals(3, VerifyPhraseHelper.filterPhrases(all, "  ").size());
        assertEquals(1, VerifyPhraseHelper.filterPhrases(all, "vocab").size());
        assertEquals(1, VerifyPhraseHelper.filterPhrases(all, "AFFE".replace("FE", "FI")).size());
        assertEquals(1, VerifyPhraseHelper.filterPhrases(all, "题眼").size());
        assertEquals(0, VerifyPhraseHelper.filterPhrases(all, "不存在").size());
        assertTrue(VerifyPhraseHelper.filterPhrases(Collections.emptyList(), "a").isEmpty());
    }
}

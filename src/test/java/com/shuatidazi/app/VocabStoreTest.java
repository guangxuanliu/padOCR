package com.shuatidazi.app;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VocabStoreTest {

    @Test
    public void normalizeWordStripsEdgePunctuationAndKeepsHyphensAndApostrophes() {
        assertEquals("resilient", VocabStore.normalizeWord("  \"resilient,\"  "));
        assertEquals("state of the art", VocabStore.normalizeWord("“state\n of\t the art！”"));
        assertEquals("hyper-", VocabStore.normalizeWord("(hyper-,)"));
        assertEquals("-itis", VocabStore.normalizeWord("[-itis。]"));
        assertEquals("don't give up", VocabStore.normalizeWord("《don't give up》"));
        assertEquals("", VocabStore.normalizeWord("   .,!?  "));
        assertEquals("", VocabStore.normalizeWord(null));
    }

    @Test
    public void parseWordMetaFromExplainExtractsIpaAndRejectsPosAndUrls() {
        String slashExplain = "## **ubiquitous**\n- 音标：/juːˈbɪkwɪtəs/\n- 词性：n./v.\n1. adj. 无所不在的\n参考 https://dict.example.com/u";
        String[] res1 = VocabStore.parseWordMetaFromExplain("ubiquitous", slashExplain);
        assertEquals("/juːˈbɪkwɪtəs/", res1[0]);
        assertTrue(res1[1].contains("adj. 无所不在的"));
        assertFalse(res1[1].contains("**"));
        assertFalse(res1[1].contains("/juːˈbɪkwɪtəs/"));

        String bracketExplain = "n./v. [əˈfɛməɹəl] 短暂的\n• 常见于阅读理解";
        String[] res2 = VocabStore.parseWordMetaFromExplain("ephemeral", bracketExplain);
        assertEquals("[əˈfɛməɹəl]", res2[0]);
        assertTrue(res2[1].contains("短暂的"));
        assertTrue(res2[1].contains("常见于阅读理解"));

        String posAndUrlOnly = "词性：n./v.\n词性：adj./adv.\n来源：https://example.com/foo/bar";
        String[] res3 = VocabStore.parseWordMetaFromExplain("test", posAndUrlOnly);
        assertEquals("", res3[0]);
    }

    @Test
    public void toCsvAndToMarkdownEscapeSpecialCharacters() {
        List<VocabStore.Entry> list = Arrays.asList(
                new VocabStore.Entry(1L, "alpha", "/ˈælfə/", "第一\n\"希腊字母\" | 测试", false, 1000L),
                new VocabStore.Entry(2L, "beta", "[ˈbiːtə]", "第二", true, 2000L));

        String csv = VocabStore.toCsv(list);
        assertTrue(csv.startsWith("Word,Phonetic,Meaning,Status\n"));
        assertTrue(csv.contains("\"alpha\",\"/ˈælfə/\",\"第一 \"\"希腊字母\"\" | 测试\",Learning\n"));
        assertTrue(csv.contains("\"beta\",\"[ˈbiːtə]\",\"第二\",Mastered\n"));

        String md = VocabStore.toMarkdown(list);
        assertTrue(md.startsWith("# 生词速记本（"));
        assertTrue(md.contains("| alpha | /ˈælfə/ | 第一 \"希腊字母\" \\| 测试 | 待复习 |\n"));
        assertTrue(md.contains("| beta | [ˈbiːtə] | 第二 | 已记熟 |\n"));
    }

    @Test
    public void entriesJsonRoundTripAndSkipsBlankWords() {
        List<VocabStore.Entry> src = Arrays.asList(
                new VocabStore.Entry(11L, "serendipity", "/ˌsɛrənˈdɪpɪti/", "意外发现", false, 123456L),
                new VocabStore.Entry(12L, "   ", "", "invalid", false, 234567L),
                new VocabStore.Entry(13L, "lucid", "/ˈluːsɪd/", "清晰的", true, 345678L));

        String json = VocabStore.toEntriesJson(src);
        List<VocabStore.Entry> parsed = VocabStore.parseEntriesJson(json);

        assertEquals(2, parsed.size());
        assertEquals(11L, parsed.get(0).id);
        assertEquals("serendipity", parsed.get(0).word);
        assertEquals("/ˌsɛrənˈdɪpɪti/", parsed.get(0).phonetic);
        assertEquals("意外发现", parsed.get(0).meaning);
        assertFalse(parsed.get(0).mastered);
        assertEquals(123456L, parsed.get(0).createdAt);

        assertEquals(13L, parsed.get(1).id);
        assertEquals("lucid", parsed.get(1).word);
        assertTrue(parsed.get(1).mastered);

        assertTrue(VocabStore.parseEntriesJson("").isEmpty());
        assertTrue(VocabStore.parseEntriesJson("bad").isEmpty());
    }
}

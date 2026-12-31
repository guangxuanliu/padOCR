package com.shuatidazi.app;

import com.shuatidazi.app.model.PromptTemplates;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PromptStoreTest {

    @Test
    public void defaults_containExpectedCountsAndNonEmptyPrompts() {
        List<PromptStore.ExplainRoleItem> roles = PromptStore.defaultExplainRoles();
        assertEquals(3, roles.size());
        for (int i = 0; i < roles.size(); i++) {
            assertFalse(roles.get(i).name.trim().isEmpty());
            assertFalse(roles.get(i).shortLabel.trim().isEmpty());
            assertFalse(roles.get(i).prompt.trim().isEmpty());
        }

        List<PromptStore.ChatSceneItem> scenes = PromptStore.defaultChatScenes();
        assertEquals(5, scenes.size());
        assertEquals("free", scenes.get(0).id);
        assertEquals("", scenes.get(0).systemPrompt);
        for (int i = 1; i < scenes.size(); i++) {
            assertFalse(scenes.get(i).systemPrompt.trim().isEmpty());
        }

        List<PromptStore.QuickPromptItem> quick = PromptStore.defaultQuickPrompts();
        assertEquals(4, quick.size());
        assertTrue(quick.get(0).autoSend);
    }

    @Test
    public void formatExplainUserContent_handlesPlaceholdersAndTrailingHeaders() {
        assertEquals("请解释：hello world",
                PromptTemplates.formatExplainUserContent("请解释：{{text}}", "hello world"));
        assertEquals("请解释：foo\n再看：foo",
                PromptTemplates.formatExplainUserContent("请解释：{text}\n再看：{text}", "foo"));

        String trailing = PromptTemplates.formatExplainUserContent("你是助手。\n\n【文本】\n", "题干内容");
        assertEquals("你是助手。\n\n【文本】\n题干内容", trailing);

        String plain = PromptTemplates.formatExplainUserContent("请帮我分析这道题", "选项 A/B");
        assertEquals("请帮我分析这道题\n\n【文本】\n选项 A/B", plain);

        String fallback = PromptTemplates.formatExplainUserContent("   ", "样本");
        assertTrue(fallback.contains("语言老师"));
        assertTrue(fallback.endsWith("\n样本"));
    }

    @Test
    public void backupJsonRoundTrip_preservesCustomizationsAndHandlesLegacyDefaults() {
        List<PromptStore.ExplainRoleItem> roles = PromptStore.defaultExplainRoles();
        roles.set(1, new PromptStore.ExplainRoleItem(1, "临床导师", "临床", "侧重鉴别", "请分析 {{text}}"));

        List<PromptStore.ChatSceneItem> scenes = new ArrayList<>(PromptStore.defaultChatScenes());
        scenes.add(new PromptStore.ChatSceneItem("custom_err", "错题复盘", "粘贴错题", "直指错因"));

        List<PromptStore.QuickPromptItem> quick = new ArrayList<>();
        quick.add(new PromptStore.QuickPromptItem("排除法", "排查干扰项", "逐个排除选项：\n", "custom_err", false));

        JSONObject backup = PromptStore.buildBackupJson(roles, scenes, quick);

        List<PromptStore.ExplainRoleItem> parsedRoles =
                PromptStore.parseExplainRolesJson(backup.optJSONArray("explainRoles"));
        assertEquals("临床导师", parsedRoles.get(1).name);
        assertEquals("临床", parsedRoles.get(1).shortLabel);
        assertEquals("请分析 {{text}}", parsedRoles.get(1).prompt);
        assertEquals("语言老师", parsedRoles.get(0).name);

        List<PromptStore.ChatSceneItem> parsedScenes =
                PromptStore.parseChatScenesJson(backup.optJSONArray("chatScenes"));
        assertEquals(6, parsedScenes.size());
        assertEquals("custom_err", parsedScenes.get(5).id);
        assertEquals("直指错因", parsedScenes.get(5).systemPrompt);

        List<PromptStore.QuickPromptItem> parsedQuick =
                PromptStore.parseQuickPromptsJson(backup.optJSONArray("quickPrompts"));
        assertEquals(1, parsedQuick.size());
        assertEquals("排除法", parsedQuick.get(0).title);
        assertEquals("custom_err", parsedQuick.get(0).sceneId);
        assertFalse(parsedQuick.get(0).autoSend);

        // 向前兼容：损坏或空 JSON 自动回退默认值，不抛异常
        assertEquals(3, PromptStore.parseExplainRoles("{bad").size());
        assertEquals(5, PromptStore.parseChatScenes("[]").size());
        assertEquals(4, PromptStore.parseQuickPrompts("").size());
        assertEquals(0, PromptStore.parseQuickPromptsJson(new JSONArray()).size());
    }

    @Test
    public void parseExplainRoles_fillsMissingFieldsFromDefaults() throws Exception {
        JSONArray partial = new JSONArray();
        JSONObject item = new JSONObject();
        item.put("index", 2);
        item.put("name", "行测教练");
        item.put("shortLabel", "");
        item.put("prompt", "  ");
        partial.put(item);

        List<PromptStore.ExplainRoleItem> parsed = PromptStore.parseExplainRolesJson(partial);
        assertEquals("行测教练", parsed.get(2).name);
        assertEquals("考公", parsed.get(2).shortLabel);
        assertEquals(PromptTemplates.defaultExplainRolePrompt(2), parsed.get(2).prompt);
    }
}

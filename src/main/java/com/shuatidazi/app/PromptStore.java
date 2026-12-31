package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.shuatidazi.app.core.AppPrefs;
import com.shuatidazi.app.model.PromptTemplates;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 提示词持久化仓库：
 * 1. 「译/释」3 个 AI 角色（固定 3 席位，支持自定义名称/简称/简介/提示词与一键恢复默认）；
 * 2. 「AI 速问」场景角色（默认 5 项，支持增删、排序、自定义系统提示词与一键恢复默认）；
 * 3. 「AI 速问」快捷指令（默认 4 项，支持增删、排序、关联场景与直发/填入切换及一键恢复默认）。
 */
public final class PromptStore {
    public static final String KEY_EXPLAIN_ROLES_JSON = "prompt_explain_roles_v1";
    public static final String KEY_CHAT_SCENES_JSON = "prompt_chat_scenes_v1";
    public static final String KEY_QUICK_PROMPTS_JSON = "prompt_quick_prompts_v1";

    private PromptStore() {}

    public static final class ExplainRoleItem {
        public final int index;
        public String name;
        public String shortLabel;
        public String desc;
        public String prompt;

        public ExplainRoleItem(int index, String name, String shortLabel, String desc, String prompt) {
            this.index = index;
            this.name = name == null ? "" : name;
            this.shortLabel = shortLabel == null ? "" : shortLabel;
            this.desc = desc == null ? "" : desc;
            this.prompt = prompt == null ? "" : prompt;
        }
    }

    public static final class ChatSceneItem {
        public String id;
        public String name;
        public String hint;
        public String systemPrompt;

        public ChatSceneItem(String id, String name, String hint, String systemPrompt) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.hint = hint == null ? "" : hint;
            this.systemPrompt = systemPrompt == null ? "" : systemPrompt;
        }
    }

    public static final class QuickPromptItem {
        public String title;
        public String desc;
        public String content;
        public String sceneId;
        public boolean autoSend;

        public QuickPromptItem(String title, String desc, String content, String sceneId, boolean autoSend) {
            this.title = title == null ? "" : title;
            this.desc = desc == null ? "" : desc;
            this.content = content == null ? "" : content;
            this.sceneId = sceneId == null ? "" : sceneId;
            this.autoSend = autoSend;
        }
    }

    // ---------------- 默认模板 ----------------

    public static List<ExplainRoleItem> defaultExplainRoles() {
        List<ExplainRoleItem> list = new ArrayList<>(3);
        for (int i = 0; i < PromptTemplates.EXPLAIN_ROLE_NAMES.length; i++) {
            list.add(defaultExplainRole(i));
        }
        return list;
    }

    public static ExplainRoleItem defaultExplainRole(int idx) {
        int safe = (idx >= 0 && idx < PromptTemplates.EXPLAIN_ROLE_NAMES.length) ? idx : 0;
        return new ExplainRoleItem(
                safe,
                PromptTemplates.defaultExplainRoleName(safe),
                PromptTemplates.defaultExplainRoleShort(safe),
                PromptTemplates.defaultExplainRoleDesc(safe),
                PromptTemplates.defaultExplainRolePrompt(safe));
    }

    public static List<ChatSceneItem> defaultChatScenes() {
        List<ChatSceneItem> list = new ArrayList<>(PromptTemplates.CHAT_SCENE_NAMES.length);
        for (int i = 0; i < PromptTemplates.CHAT_SCENE_NAMES.length; i++) {
            list.add(new ChatSceneItem(
                    PromptTemplates.defaultChatSceneId(i),
                    PromptTemplates.CHAT_SCENE_NAMES[i],
                    PromptTemplates.defaultChatSceneHint(i),
                    PromptTemplates.systemPromptForChatScene(i)));
        }
        return list;
    }

    public static ChatSceneItem findDefaultChatSceneById(String id) {
        if (id == null || id.trim().isEmpty()) return null;
        for (ChatSceneItem item : defaultChatScenes()) {
            if (item.id.equals(id.trim())) return item;
        }
        return null;
    }

    public static List<QuickPromptItem> defaultQuickPrompts() {
        List<QuickPromptItem> list = new ArrayList<>(4);
        list.add(new QuickPromptItem(
                "⚡ 测活",
                "直接实测当前所选模型是否可用及响应耗时",
                "你好，请只回复「连通正常」四个字",
                "free",
                true));
        list.add(new QuickPromptItem(
                "🔤 英语翻译",
                "填入英文句子，适合四六级/本科/医学英语",
                "请把下面句子译成自然中文并标出重点生词：\n",
                "translate",
                false));
        list.add(new QuickPromptItem(
                "✍️ 申论润色",
                "适合考公申论、公文写作与英文作文提分",
                "请帮我润色下面这段表述，更精炼规范：\n",
                "polish",
                false));
        list.add(new QuickPromptItem(
                "🩺 医考鉴别",
                "适合执业/助理医师备考高频易混鉴别",
                "请对比区分下面两个易混知识点并给一句口诀：\n",
                "medical",
                false));
        return list;
    }

    // ---------------- 纯 Java JSON 编解码（供单测与备份共用） ----------------

    public static JSONArray explainRolesToJson(List<ExplainRoleItem> list) {
        JSONArray arr = new JSONArray();
        List<ExplainRoleItem> defaults = defaultExplainRoles();
        for (int i = 0; i < defaults.size(); i++) {
            ExplainRoleItem item = (list != null && i < list.size() && list.get(i) != null)
                    ? list.get(i) : defaults.get(i);
            ExplainRoleItem def = defaults.get(i);
            try {
                JSONObject o = new JSONObject();
                o.put("index", i);
                o.put("name", nonEmptyOr(item.name, def.name));
                o.put("shortLabel", nonEmptyOr(item.shortLabel, def.shortLabel));
                o.put("desc", item.desc == null ? def.desc : item.desc.trim());
                o.put("prompt", nonEmptyOrRaw(item.prompt, def.prompt));
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr;
    }

    public static List<ExplainRoleItem> parseExplainRoles(String rawJson) {
        List<ExplainRoleItem> result = defaultExplainRoles();
        if (rawJson == null || rawJson.trim().isEmpty()) return result;
        try {
            JSONArray arr = new JSONArray(rawJson);
            return parseExplainRolesJson(arr);
        } catch (Throwable ignored) {
            return result;
        }
    }

    public static List<ExplainRoleItem> parseExplainRolesJson(JSONArray arr) {
        List<ExplainRoleItem> result = defaultExplainRoles();
        if (arr == null) return result;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            int idx = o.has("index") ? o.optInt("index", i) : i;
            if (idx < 0 || idx >= result.size()) continue;
            ExplainRoleItem def = defaultExplainRole(idx);
            String name = nonEmptyOr(o.optString("name", ""), def.name);
            String shortLabel = nonEmptyOr(o.optString("shortLabel", ""), def.shortLabel);
            String desc = o.has("desc") ? o.optString("desc", def.desc).trim() : def.desc;
            String prompt = nonEmptyOrRaw(o.optString("prompt", ""), def.prompt);
            result.set(idx, new ExplainRoleItem(idx, name, shortLabel, desc, prompt));
        }
        return result;
    }

    public static JSONArray chatScenesToJson(List<ChatSceneItem> list) {
        JSONArray arr = new JSONArray();
        List<ChatSceneItem> src = (list == null || list.isEmpty()) ? defaultChatScenes() : list;
        for (int i = 0; i < src.size(); i++) {
            ChatSceneItem item = src.get(i);
            if (item == null) continue;
            String name = item.name == null ? "" : item.name.trim();
            if (name.isEmpty()) continue;
            String id = (item.id == null || item.id.trim().isEmpty())
                    ? ("scene_" + i) : item.id.trim();
            try {
                JSONObject o = new JSONObject();
                o.put("id", id);
                o.put("name", name);
                o.put("hint", item.hint == null ? "" : item.hint.trim());
                o.put("systemPrompt", item.systemPrompt == null ? "" : item.systemPrompt);
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr;
    }

    public static List<ChatSceneItem> parseChatScenes(String rawJson) {
        if (rawJson == null || rawJson.trim().isEmpty()) return defaultChatScenes();
        try {
            JSONArray arr = new JSONArray(rawJson);
            return parseChatScenesJson(arr);
        } catch (Throwable ignored) {
            return defaultChatScenes();
        }
    }

    public static List<ChatSceneItem> parseChatScenesJson(JSONArray arr) {
        List<ChatSceneItem> list = new ArrayList<>();
        if (arr == null) return defaultChatScenes();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String name = o.optString("name", "").trim();
            if (name.isEmpty()) continue;
            String id = o.optString("id", "").trim();
            if (id.isEmpty()) id = "scene_" + i;
            String hint = o.optString("hint", "").trim();
            String sys = o.optString("systemPrompt", "");
            list.add(new ChatSceneItem(id, name, hint, sys));
        }
        return list.isEmpty() ? defaultChatScenes() : list;
    }

    public static JSONArray quickPromptsToJson(List<QuickPromptItem> list) {
        JSONArray arr = new JSONArray();
        if (list == null) return arr;
        for (QuickPromptItem item : list) {
            if (item == null) continue;
            String title = item.title == null ? "" : item.title.trim();
            String content = item.content == null ? "" : item.content;
            if (title.isEmpty() && content.trim().isEmpty()) continue;
            if (title.isEmpty()) {
                String trimmed = content.trim();
                title = trimmed.length() > 10 ? trimmed.substring(0, 10) : trimmed;
            }
            try {
                JSONObject o = new JSONObject();
                o.put("title", title);
                o.put("desc", item.desc == null ? "" : item.desc.trim());
                o.put("content", content);
                o.put("sceneId", item.sceneId == null ? "free" : item.sceneId.trim());
                o.put("autoSend", item.autoSend);
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr;
    }

    public static List<QuickPromptItem> parseQuickPrompts(String rawJson) {
        if (rawJson == null) return defaultQuickPrompts();
        String trimmed = rawJson.trim();
        if (trimmed.isEmpty()) return defaultQuickPrompts();
        try {
            JSONArray arr = new JSONArray(trimmed);
            return parseQuickPromptsJson(arr);
        } catch (Throwable ignored) {
            return defaultQuickPrompts();
        }
    }

    public static List<QuickPromptItem> parseQuickPromptsJson(JSONArray arr) {
        if (arr == null) return defaultQuickPrompts();
        List<QuickPromptItem> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String title = o.optString("title", "").trim();
            String content = o.optString("content", "");
            if (title.isEmpty() && content.trim().isEmpty()) continue;
            if (title.isEmpty()) {
                String ct = content.trim();
                title = ct.length() > 10 ? ct.substring(0, 10) : ct;
            }
            String desc = o.optString("desc", "").trim();
            String sceneId = o.optString("sceneId", "free").trim();
            if (sceneId.isEmpty()) sceneId = "free";
            boolean autoSend = o.optBoolean("autoSend", false);
            list.add(new QuickPromptItem(title, desc, content, sceneId, autoSend));
        }
        return list;
    }

    public static JSONObject buildBackupJson(
            List<ExplainRoleItem> explainRoles,
            List<ChatSceneItem> chatScenes,
            List<QuickPromptItem> quickPrompts) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("explainRoles", explainRolesToJson(explainRoles));
            obj.put("chatScenes", chatScenesToJson(chatScenes));
            obj.put("quickPrompts", quickPromptsToJson(quickPrompts));
        } catch (Throwable ignored) {
        }
        return obj;
    }

    // ---------------- 场景索引映射 ----------------

    public static String sceneIdForLegacyIndex(int sceneIdx) {
        return PromptTemplates.defaultChatSceneId(sceneIdx);
    }

    public static int legacyIndexForSceneId(String sceneId) {
        if (sceneId == null || sceneId.trim().isEmpty()) return PromptTemplates.CHAT_SCENE_FREE;
        String target = sceneId.trim();
        for (int i = 0; i < PromptTemplates.CHAT_SCENE_IDS.length; i++) {
            if (PromptTemplates.CHAT_SCENE_IDS[i].equals(target)) return i;
        }
        return PromptTemplates.CHAT_SCENE_FREE;
    }

    public static ChatSceneItem findSceneById(List<ChatSceneItem> scenes, String sceneId) {
        if (scenes == null || scenes.isEmpty()) return null;
        if (sceneId != null && !sceneId.trim().isEmpty()) {
            String target = sceneId.trim();
            for (ChatSceneItem s : scenes) {
                if (s != null && target.equals(s.id)) return s;
            }
        }
        return scenes.get(0);
    }

    public static int findSceneIndexById(List<ChatSceneItem> scenes, String sceneId) {
        if (scenes == null || scenes.isEmpty() || sceneId == null) return 0;
        String target = sceneId.trim();
        for (int i = 0; i < scenes.size(); i++) {
            ChatSceneItem s = scenes.get(i);
            if (s != null && target.equals(s.id)) return i;
        }
        return 0;
    }

    // ---------------- SharedPreferences 读写 ----------------

    public static List<ExplainRoleItem> loadExplainRoles(Context ctx) {
        if (ctx == null) return defaultExplainRoles();
        String raw = AppPrefs.get(ctx).getString(KEY_EXPLAIN_ROLES_JSON, "");
        return parseExplainRoles(raw);
    }

    public static ExplainRoleItem getExplainRole(Context ctx, int roleIdx) {
        List<ExplainRoleItem> list = loadExplainRoles(ctx);
        int safe = (roleIdx >= 0 && roleIdx < list.size()) ? roleIdx : 0;
        return list.get(safe);
    }

    public static String[] loadExplainRolePrompts(Context ctx) {
        List<ExplainRoleItem> list = loadExplainRoles(ctx);
        String[] out = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            ExplainRoleItem item = list.get(i);
            String def = PromptTemplates.defaultExplainRolePrompt(i);
            out[i] = (item != null && item.prompt != null && !item.prompt.trim().isEmpty())
                    ? item.prompt : def;
        }
        return out;
    }

    public static void saveExplainRoles(Context ctx, List<ExplainRoleItem> roles) {
        saveExplainRolesInternal(ctx, roles, true);
    }

    public static void saveExplainRolesInternal(Context ctx, List<ExplainRoleItem> roles, boolean triggerBackup) {
        if (ctx == null) return;
        AppPrefs.get(ctx).edit()
                .putString(KEY_EXPLAIN_ROLES_JSON, explainRolesToJson(roles).toString())
                .apply();
        if (triggerBackup) LocalDataStore.saveAsync(ctx);
    }

    public static void resetExplainRoles(Context ctx) {
        if (ctx == null) return;
        AppPrefs.get(ctx).edit().remove(KEY_EXPLAIN_ROLES_JSON).apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static List<ChatSceneItem> loadChatScenes(Context ctx) {
        if (ctx == null) return defaultChatScenes();
        String raw = AppPrefs.get(ctx).getString(KEY_CHAT_SCENES_JSON, "");
        return parseChatScenes(raw);
    }

    public static void saveChatScenes(Context ctx, List<ChatSceneItem> scenes) {
        saveChatScenesInternal(ctx, scenes, true);
    }

    public static void saveChatScenesInternal(Context ctx, List<ChatSceneItem> scenes, boolean triggerBackup) {
        if (ctx == null) return;
        List<ChatSceneItem> safe = (scenes == null || scenes.isEmpty()) ? defaultChatScenes() : scenes;
        AppPrefs.get(ctx).edit()
                .putString(KEY_CHAT_SCENES_JSON, chatScenesToJson(safe).toString())
                .apply();
        if (triggerBackup) LocalDataStore.saveAsync(ctx);
    }

    public static void resetChatScenes(Context ctx) {
        if (ctx == null) return;
        AppPrefs.get(ctx).edit().remove(KEY_CHAT_SCENES_JSON).apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static List<QuickPromptItem> loadQuickPrompts(Context ctx) {
        if (ctx == null) return defaultQuickPrompts();
        SharedPreferences sp = AppPrefs.get(ctx);
        if (!sp.contains(KEY_QUICK_PROMPTS_JSON)) {
            return defaultQuickPrompts();
        }
        String raw = sp.getString(KEY_QUICK_PROMPTS_JSON, "");
        if (raw == null || raw.trim().isEmpty()) {
            return defaultQuickPrompts();
        }
        return parseQuickPrompts(raw);
    }

    public static void saveQuickPrompts(Context ctx, List<QuickPromptItem> items) {
        saveQuickPromptsInternal(ctx, items, true);
    }

    public static void saveQuickPromptsInternal(Context ctx, List<QuickPromptItem> items, boolean triggerBackup) {
        if (ctx == null) return;
        AppPrefs.get(ctx).edit()
                .putString(KEY_QUICK_PROMPTS_JSON, quickPromptsToJson(items).toString())
                .apply();
        if (triggerBackup) LocalDataStore.saveAsync(ctx);
    }

    public static void resetQuickPrompts(Context ctx) {
        if (ctx == null) return;
        AppPrefs.get(ctx).edit().remove(KEY_QUICK_PROMPTS_JSON).apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static void resetAll(Context ctx) {
        if (ctx == null) return;
        AppPrefs.get(ctx).edit()
                .remove(KEY_EXPLAIN_ROLES_JSON)
                .remove(KEY_CHAT_SCENES_JSON)
                .remove(KEY_QUICK_PROMPTS_JSON)
                .apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static JSONObject toBackupJson(Context ctx) {
        return buildBackupJson(loadExplainRoles(ctx), loadChatScenes(ctx), loadQuickPrompts(ctx));
    }

    public static void restoreFromBackupJson(Context ctx, JSONObject promptsObj, boolean triggerBackup) {
        if (ctx == null || promptsObj == null) return;
        JSONArray explainArr = promptsObj.optJSONArray("explainRoles");
        if (explainArr != null && explainArr.length() > 0) {
            saveExplainRolesInternal(ctx, parseExplainRolesJson(explainArr), false);
        }
        JSONArray scenesArr = promptsObj.optJSONArray("chatScenes");
        if (scenesArr != null && scenesArr.length() > 0) {
            saveChatScenesInternal(ctx, parseChatScenesJson(scenesArr), false);
        }
        if (promptsObj.has("quickPrompts")) {
            JSONArray quickArr = promptsObj.optJSONArray("quickPrompts");
            if (quickArr != null) {
                saveQuickPromptsInternal(ctx, parseQuickPromptsJson(quickArr), false);
            }
        }
        if (triggerBackup) {
            LocalDataStore.saveAsync(ctx);
        }
    }

    private static String nonEmptyOr(String val, String fallback) {
        if (val == null || val.trim().isEmpty()) return fallback;
        return val.trim();
    }

    private static String nonEmptyOrRaw(String val, String fallback) {
        if (val == null || val.trim().isEmpty()) return fallback;
        return val;
    }
}

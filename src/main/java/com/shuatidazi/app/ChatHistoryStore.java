package com.shuatidazi.app;

import android.content.Context;

import com.shuatidazi.app.core.AppPrefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 「AI 速问」轻量本地会话记录存储（仅保存最近 20 条纯文本会话，保持轻巧零负担）。
 */
public final class ChatHistoryStore {
    private static final String KEY_SESSIONS_JSON = "ai_chat_sessions_v1";
    public static final int MAX_SESSIONS = 20;
    private static final int MAX_MSGS_PER_SESSION = 40;

    private ChatHistoryStore() {}

    public static final class ChatMsg {
        public String role; // "user" or "assistant"
        public String text;
        public String modelTag;
        public boolean isError;
        public boolean hasImage;
        public long latencyMs;
        public String rawError;

        public ChatMsg(String role, String text) {
            this(role, text, "", false, false, 0L, "");
        }

        public ChatMsg(String role, String text, String modelTag, boolean isError,
                       boolean hasImage, long latencyMs, String rawError) {
            this.role = role == null ? "user" : role;
            this.text = text == null ? "" : text;
            this.modelTag = modelTag == null ? "" : modelTag;
            this.isError = isError;
            this.hasImage = hasImage;
            this.latencyMs = latencyMs;
            this.rawError = rawError == null ? "" : rawError;
        }
    }

    public static final class Session {
        public long id;
        public String title;
        public int scene;
        public String routeKey;
        public long updatedAt;
        public final List<ChatMsg> messages = new ArrayList<>();

        public Session(long id, String title, int scene, String routeKey, long updatedAt) {
            this.id = id;
            this.title = title == null ? "" : title;
            this.scene = scene;
            this.routeKey = routeKey == null ? "" : routeKey;
            this.updatedAt = updatedAt;
        }
    }

    public static List<Session> loadSessions(Context ctx) {
        List<Session> list = new ArrayList<>();
        if (ctx == null) return list;
        String raw = AppPrefs.get(ctx).getString(KEY_SESSIONS_JSON, "[]");
        if (raw == null || raw.trim().isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Session s = new Session(
                        o.optLong("id", System.currentTimeMillis() + i),
                        o.optString("title", "对话"),
                        o.optInt("scene", 0),
                        o.optString("routeKey", ""),
                        o.optLong("updatedAt", 0L));
                JSONArray mArr = o.optJSONArray("msgs");
                if (mArr != null) {
                    for (int j = 0; j < mArr.length(); j++) {
                        JSONObject mo = mArr.optJSONObject(j);
                        if (mo == null) continue;
                        s.messages.add(new ChatMsg(
                                mo.optString("r", "user"),
                                mo.optString("t", ""),
                                mo.optString("m", ""),
                                mo.optBoolean("e", false),
                                mo.optBoolean("img", false),
                                mo.optLong("ms", 0L),
                                mo.optString("raw", "")));
                    }
                }
                if (!s.messages.isEmpty()) {
                    list.add(s);
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static void upsertSession(Context ctx, Session session) {
        if (ctx == null || session == null || session.messages.isEmpty()) return;
        List<Session> list = loadSessions(ctx);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id == session.id) {
                list.remove(i);
            }
        }
        list.add(0, session);
        while (list.size() > MAX_SESSIONS) {
            list.remove(list.size() - 1);
        }
        saveSessions(ctx, list);
    }

    public static void deleteSession(Context ctx, long sessionId) {
        if (ctx == null) return;
        List<Session> list = loadSessions(ctx);
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id == sessionId) {
                list.remove(i);
                removed = true;
            }
        }
        if (removed) saveSessions(ctx, list);
    }

    public static void clearAll(Context ctx) {
        if (ctx == null) return;
        AppPrefs.get(ctx).edit().remove(KEY_SESSIONS_JSON).apply();
    }

    private static void saveSessions(Context ctx, List<Session> list) {
        AppPrefs.get(ctx).edit().putString(KEY_SESSIONS_JSON, serializeSessions(list).toString()).apply();
    }

    private static JSONArray serializeSessions(List<Session> list) {
        JSONArray arr = new JSONArray();
        if (list == null) return arr;
        for (Session s : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("title", s.title);
                o.put("scene", s.scene);
                o.put("routeKey", s.routeKey == null ? "" : s.routeKey);
                o.put("updatedAt", s.updatedAt);
                JSONArray mArr = new JSONArray();
                int start = Math.max(0, s.messages.size() - MAX_MSGS_PER_SESSION);
                for (int i = start; i < s.messages.size(); i++) {
                    ChatMsg m = s.messages.get(i);
                    JSONObject mo = new JSONObject();
                    mo.put("r", m.role);
                    mo.put("t", m.text);
                    if (!m.modelTag.isEmpty()) mo.put("m", m.modelTag);
                    if (m.isError) mo.put("e", true);
                    if (m.hasImage) mo.put("img", true);
                    if (m.latencyMs > 0L) mo.put("ms", m.latencyMs);
                    if (!m.rawError.isEmpty()) mo.put("raw", m.rawError);
                    mArr.put(mo);
                }
                o.put("msgs", mArr);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        return arr;
    }

    public static JSONArray toJsonArray(Context ctx) {
        return serializeSessions(loadSessions(ctx));
    }

    public static void restoreFromJsonArray(Context ctx, JSONArray arr) {
        if (ctx == null || arr == null) return;
        List<Session> list = new ArrayList<>();
        for (int i = 0; i < arr.length() && list.size() < MAX_SESSIONS; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Session s = new Session(
                    o.optLong("id", System.currentTimeMillis() + i),
                    o.optString("title", "对话"),
                    o.optInt("scene", 0),
                    o.optString("routeKey", ""),
                    o.optLong("updatedAt", 0L));
            JSONArray mArr = o.optJSONArray("msgs");
            if (mArr != null) {
                for (int j = 0; j < mArr.length(); j++) {
                    JSONObject mo = mArr.optJSONObject(j);
                    if (mo == null) continue;
                    s.messages.add(new ChatMsg(
                            mo.optString("r", "user"),
                            mo.optString("t", ""),
                            mo.optString("m", ""),
                            mo.optBoolean("e", false),
                            mo.optBoolean("img", false),
                            mo.optLong("ms", 0L),
                            mo.optString("raw", "")));
                }
            }
            if (!s.messages.isEmpty()) {
                list.add(s);
            }
        }
        saveSessions(ctx, list);
    }

    public static String deriveTitle(String firstUserText) {
        if (firstUserText == null) return "新对话";
        String s = firstUserText.trim().replaceAll("\\s+", " ");
        if (s.isEmpty()) return "图文提问";
        return s.length() > 22 ? (s.substring(0, 22) + "…") : s;
    }
}

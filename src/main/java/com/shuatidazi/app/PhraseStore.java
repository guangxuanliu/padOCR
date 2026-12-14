package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.shuatidazi.app.core.AppPrefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class PhraseStore {
    private static final String PREFS = AppPrefs.NAME;
    private static final String KEY_PHRASES = "quick_phrases_v1";

    public static class Phrase {
        public String title;
        public String content;

        public Phrase(String title, String content) {
            this.title = title == null ? "" : title;
            this.content = content == null ? "" : content;
        }
    }

    public static List<Phrase> getDefaults() {
        List<Phrase> list = new ArrayList<>();
        list.add(new Phrase(
                "独立推理",
                "请自行从头推理，不要在网络上搜索现成答案。"));
        list.add(new Phrase(
                "逐项辨析",
                "请逐项分析 A、B、C、D 四个选项的对应依据与排除理由。"));
        list.add(new Phrase(
                "通俗精简",
                "请用更通俗精简的语言再讲解一遍核心考点。"));
        return list;
    }

    public static List<Phrase> load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sp.contains(KEY_PHRASES)) {
            List<Phrase> defaults = getDefaults();
            save(ctx, defaults);
            return defaults;
        }
        String json = sp.getString(KEY_PHRASES, "[]");
        List<Phrase> result = new ArrayList<>();
        if (json != null && !json.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    String t = obj.optString("title", "").trim();
                    String c = obj.optString("content", "");
                    if (!c.trim().isEmpty()) {
                        result.add(new Phrase(t, c));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    public static void save(Context ctx, List<Phrase> list) {
        JSONArray arr = toJsonArray(list);
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PHRASES, arr.toString())
                .apply();
        LocalDataStore.saveAsync(ctx);
    }

    private static JSONArray toJsonArray(List<Phrase> list) {
        JSONArray arr = new JSONArray();
        for (Phrase item : list) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("title", item.title == null ? "" : item.title);
                obj.put("content", item.content == null ? "" : item.content);
                arr.put(obj);
            } catch (Exception ignored) {
            }
        }
        return arr;
    }
}

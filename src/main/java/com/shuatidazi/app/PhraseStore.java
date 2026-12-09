package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class PhraseStore {
    private static final String PREFS = "zhipu_ocr_prefs";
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

    public static String exportJson(List<Phrase> list) {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("phrases", toJsonArray(list));
            return root.toString(2);
        } catch (Exception e) {
            return toJsonArray(list).toString();
        }
    }

    public static List<Phrase> parseJson(String raw) throws Exception {
        if (raw == null || raw.trim().isEmpty()) {
            throw new Exception("内容为空");
        }
        String trimmed = raw.trim();
        JSONArray arr;
        if (trimmed.startsWith("{")) {
            JSONObject root = new JSONObject(trimmed);
            arr = root.optJSONArray("phrases");
            if (arr == null) {
                throw new Exception("JSON 中缺少 phrases 数组");
            }
        } else {
            arr = new JSONArray(trimmed);
        }
        List<Phrase> result = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            String t = obj.optString("title", "").trim();
            String c = obj.optString("content", "");
            if (!c.trim().isEmpty()) {
                result.add(new Phrase(t, c));
            }
        }
        return result;
    }

    public static int mergePhrases(List<Phrase> target, List<Phrase> incoming) {
        int added = 0;
        for (Phrase in : incoming) {
            boolean dup = false;
            for (Phrase ex : target) {
                String exT = ex.title == null ? "" : ex.title.trim();
                String inT = in.title == null ? "" : in.title.trim();
                if (exT.equals(inT) && ex.content.equals(in.content)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                target.add(new Phrase(in.title, in.content));
                added++;
            }
        }
        return added;
    }
}

package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 极简生词速记本存储（支持遮挡自测、已记熟归档、导出 CSV / Markdown，并同步至本地持久化文件）。
 */
public final class VocabStore {
    private static final String KEY_VOCAB = "vocab_entries_v1";

    private VocabStore() {}

    public static final class Entry {
        public long id;
        public String word;
        public String phonetic;
        public String meaning;
        public boolean mastered;
        public long createdAt;

        public Entry(long id, String word, String phonetic, String meaning, boolean mastered, long createdAt) {
            this.id = id;
            this.word = word == null ? "" : word.trim();
            this.phonetic = phonetic == null ? "" : phonetic.trim();
            this.meaning = meaning == null ? "" : meaning.trim();
            this.mastered = mastered;
            this.createdAt = createdAt <= 0L ? System.currentTimeMillis() : createdAt;
        }
    }

    public static List<Entry> load(Context ctx) {
        List<Entry> list = new ArrayList<>();
        if (ctx == null) return list;
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        String json = sp.getString(KEY_VOCAB, "[]");
        if (json != null && !json.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String w = o.optString("w", "").trim();
                    if (w.isEmpty()) continue;
                    list.add(new Entry(
                            o.optLong("id", System.nanoTime() + i),
                            w,
                            o.optString("ph", ""),
                            o.optString("m", ""),
                            o.optBoolean("ok", false),
                            o.optLong("t", System.currentTimeMillis())));
                }
            } catch (Exception ignored) {
            }
        }
        return list;
    }

    public static void save(Context ctx, List<Entry> list) {
        if (ctx == null || list == null) return;
        JSONArray arr = new JSONArray();
        for (Entry e : list) {
            if (e == null || e.word == null || e.word.trim().isEmpty()) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("w", e.word.trim());
                o.put("ph", e.phonetic == null ? "" : e.phonetic.trim());
                o.put("m", e.meaning == null ? "" : e.meaning.trim());
                o.put("ok", e.mastered);
                o.put("t", e.createdAt);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_VOCAB, arr.toString())
                .apply();
        LocalDataStore.saveAsync(ctx);
    }

    /** 添加或更新生词（同名单词置顶更新，不重复堆积）。返回 true 表示新增，false 表示已更新。 */
    public static boolean upsert(Context ctx, String word, String phonetic, String meaning) {
        if (ctx == null || word == null || word.trim().isEmpty()) return false;
        String cleanWord = word.trim();
        String cleanPh = phonetic == null ? "" : phonetic.trim();
        String cleanM = meaning == null ? "" : meaning.trim();
        List<Entry> list = load(ctx);
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            if (e.word.equalsIgnoreCase(cleanWord)) {
                if (!cleanPh.isEmpty()) e.phonetic = cleanPh;
                if (!cleanM.isEmpty()) e.meaning = cleanM;
                e.mastered = false;
                e.createdAt = System.currentTimeMillis();
                list.remove(i);
                list.add(0, e);
                save(ctx, list);
                return false;
            }
        }
        list.add(0, new Entry(System.currentTimeMillis(), cleanWord, cleanPh, cleanM, false, System.currentTimeMillis()));
        save(ctx, list);
        return true;
    }

    /** 从 AI 词根/释义结果中尝试提取音标和简洁中文释义。 */
    public static String[] parseWordMetaFromExplain(String word, String explainText) {
        String phonetic = "";
        String meaning = "";
        if (explainText != null && !explainText.trim().isEmpty()) {
            String[] lines = explainText.replace("\r", "").split("\n");
            StringBuilder mSb = new StringBuilder();
            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty()) continue;
                if (phonetic.isEmpty()) {
                    int s1 = line.indexOf('/');
                    int s2 = (s1 >= 0) ? line.indexOf('/', s1 + 1) : -1;
                    if (s1 >= 0 && s2 > s1 + 1 && s2 - s1 <= 36) {
                        phonetic = line.substring(s1, s2 + 1);
                    } else {
                        int b1 = line.indexOf('[');
                        int b2 = (b1 >= 0) ? line.indexOf(']', b1 + 1) : -1;
                        if (b1 >= 0 && b2 > b1 + 1 && b2 - b1 <= 36) {
                            String cand = line.substring(b1, b2 + 1);
                            if (cand.matches(".*['ˈˌæɑɔəɛɪʊʌθðʃʒŋa-zA-Z].*")) {
                                phonetic = cand;
                            }
                        }
                    }
                }
                if (mSb.length() < 160) {
                    if (mSb.length() > 0) mSb.append("；");
                    mSb.append(line);
                }
            }
            meaning = mSb.toString();
            if (meaning.length() > 180) {
                meaning = meaning.substring(0, 180) + "…";
            }
        }
        return new String[]{phonetic, meaning};
    }

    /** 导出标准 CSV（兼容欧路词典 / 墨墨背单词 / Anki）。 */
    public static String toCsv(List<Entry> list) {
        StringBuilder sb = new StringBuilder();
        sb.append("Word,Phonetic,Meaning,Status\n");
        for (Entry e : list) {
            sb.append(csvEscape(e.word)).append(',')
                    .append(csvEscape(e.phonetic)).append(',')
                    .append(csvEscape(e.meaning)).append(',')
                    .append(e.mastered ? "Mastered" : "Learning")
                    .append('\n');
        }
        return sb.toString();
    }

    /** 导出清爽 Markdown 表格。 */
    public static String toMarkdown(List<Entry> list) {
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        StringBuilder sb = new StringBuilder();
        sb.append("# 生词速记本（").append(date).append("）\n\n");
        sb.append("| 单词 / 短语 | 音标 | 释义与记忆 | 状态 |\n");
        sb.append("|---|---|---|---|\n");
        for (Entry e : list) {
            sb.append("| ").append(mdEscape(e.word))
                    .append(" | ").append(mdEscape(e.phonetic))
                    .append(" | ").append(mdEscape(e.meaning))
                    .append(" | ").append(e.mastered ? "已记熟" : "待复习")
                    .append(" |\n");
        }
        return sb.toString();
    }

    private static String csvEscape(String s) {
        if (s == null) return "\"\"";
        String clean = s.replace("\r\n", " ").replace("\n", " ").replace("\"", "\"\"");
        return "\"" + clean + "\"";
    }

    private static String mdEscape(String s) {
        if (s == null) return "";
        return s.replace("\r\n", " ").replace("\n", " ").replace("|", "\\|");
    }
}

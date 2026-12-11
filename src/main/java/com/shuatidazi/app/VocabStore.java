package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 极简「生词速记本」数据存储（阅读真题生词捕手）：
 * 支持遮挡自测、已记熟归档，以及一键导出 CSV / TXT / Markdown（无缝导入欧路词典、墨墨背单词、Anki）。
 */
public final class VocabStore {
    private static final String KEY_VOCAB = "vocab_book_v1";
    private static final Pattern PHONETIC_PATTERN = Pattern.compile("(/[^/\\n]{1,40}/|\\[[^\\]\\n]{1,40}\\])");

    private VocabStore() {}

    public static final class VocabItem {
        public long id;
        public String word;
        public String phonetic;
        public String meaning;
        public boolean archived;
        public long createdAt;

        public VocabItem(long id, String word, String phonetic, String meaning, boolean archived, long createdAt) {
            this.id = id;
            this.word = word == null ? "" : word.trim();
            this.phonetic = phonetic == null ? "" : phonetic.trim();
            this.meaning = meaning == null ? "" : meaning.trim();
            this.archived = archived;
            this.createdAt = createdAt <= 0 ? System.currentTimeMillis() : createdAt;
        }
    }

    public static final class ExportResult {
        public final String content;
        public final File savedFile;
        public final String displayPath;

        public ExportResult(String content, File savedFile, String displayPath) {
            this.content = content;
            this.savedFile = savedFile;
            this.displayPath = displayPath;
        }
    }

    public static List<VocabItem> load(Context ctx) {
        List<VocabItem> list = new ArrayList<>();
        if (ctx == null) return list;
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_VOCAB, "[]");
        if (raw == null || raw.trim().isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String w = o.optString("w", "").trim();
                if (w.isEmpty()) continue;
                list.add(new VocabItem(
                        o.optLong("id", System.currentTimeMillis() + i),
                        w,
                        o.optString("p", ""),
                        o.optString("m", ""),
                        o.optBoolean("a", false),
                        o.optLong("t", System.currentTimeMillis())));
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    public static void save(Context ctx, List<VocabItem> list) {
        if (ctx == null) return;
        JSONArray arr = toJsonArray(list);
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_VOCAB, arr.toString())
                .apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static void restore(Context ctx, JSONArray arr) {
        if (ctx == null || arr == null) return;
        List<VocabItem> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String word = o.optString("w", "").trim();
            if (word.isEmpty()) continue;
            list.add(new VocabItem(
                    o.optLong("id", System.currentTimeMillis() + i),
                    word,
                    o.optString("p", ""),
                    o.optString("m", ""),
                    o.optBoolean("a", false),
                    o.optLong("t", System.currentTimeMillis())));
        }
        save(ctx, list);
    }

    public static JSONArray toJsonArray(List<VocabItem> list) {
        JSONArray arr = new JSONArray();
        if (list == null) return arr;
        for (VocabItem item : list) {
            if (item == null || item.word == null || item.word.trim().isEmpty()) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("id", item.id);
                o.put("w", item.word.trim());
                o.put("p", item.phonetic == null ? "" : item.phonetic.trim());
                o.put("m", item.meaning == null ? "" : item.meaning.trim());
                o.put("a", item.archived);
                o.put("t", item.createdAt);
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr;
    }

    /** 添加或更新单词（若已存在同名单词则置顶并更新释义）。 */
    public static VocabItem addOrUpdate(Context ctx, String word, String phonetic, String meaning) {
        if (ctx == null || word == null || word.trim().isEmpty()) return null;
        String cleanWord = word.trim();
        List<VocabItem> list = load(ctx);
        for (int i = 0; i < list.size(); i++) {
            VocabItem cur = list.get(i);
            if (cur.word.equalsIgnoreCase(cleanWord)) {
                if (phonetic != null && !phonetic.trim().isEmpty()) cur.phonetic = phonetic.trim();
                if (meaning != null && !meaning.trim().isEmpty()) cur.meaning = meaning.trim();
                cur.archived = false;
                list.remove(i);
                list.add(0, cur);
                save(ctx, list);
                return cur;
            }
        }
        long now = System.currentTimeMillis();
        VocabItem created = new VocabItem(now, cleanWord, phonetic, meaning, false, now);
        list.add(0, created);
        save(ctx, list);
        return created;
    }

    /** 从查询词与 AI 解析文本中智能提取音标与精简释义。 */
    public static VocabItem parseFromAiExplain(String srcWordOrPhrase, String explainText) {
        String word = (srcWordOrPhrase == null) ? "" : srcWordOrPhrase.replaceAll("\\s+", " ").trim();
        if (word.length() > 80) {
            word = word.substring(0, 80).trim();
        }
        String phonetic = "";
        String meaning = "";
        if (explainText != null && !explainText.trim().isEmpty()) {
            String clean = explainText.trim();
            Matcher m = PHONETIC_PATTERN.matcher(clean);
            if (m.find()) {
                phonetic = m.group(1);
            }
            // 提取前几行最有价值的释义与词根记忆点
            String[] lines = clean.split("\n");
            StringBuilder sb = new StringBuilder();
            int kept = 0;
            for (String line : lines) {
                String t = line.trim();
                if (t.isEmpty()) continue;
                if (!phonetic.isEmpty() && t.equals(phonetic)) continue;
                if (sb.length() > 0) sb.append("\n");
                sb.append(t);
                kept++;
                if (kept >= 4 || sb.length() >= 180) break;
            }
            meaning = sb.toString().trim();
        }
        if (meaning.isEmpty()) {
            meaning = "（点击编辑补充释义）";
        }
        long now = System.currentTimeMillis();
        return new VocabItem(now, word, phonetic, meaning, false, now);
    }

    public static boolean containsEnglishWords(String text) {
        if (text == null || text.isEmpty()) return false;
        int run = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                run++;
                if (run >= 2) return true;
            } else {
                run = 0;
            }
        }
        return false;
    }

    /** format: 0=CSV(欧路/Anki), 1=纯词表TXT(墨墨/不背单词), 2=Markdown讲义 */
    public static ExportResult export(Context ctx, int format) {
        List<VocabItem> list = load(ctx);
        StringBuilder sb = new StringBuilder();
        String fileName;
        if (format == 0) {
            fileName = "shuatidazi_vocab.csv";
            // UTF-8 BOM 方便 Excel / 部分词典直接识别中文不乱码
            sb.append('\uFEFF');
            sb.append("单词,音标,释义与词根笔记,状态\n");
            for (VocabItem it : list) {
                sb.append(csvCell(it.word)).append(',')
                        .append(csvCell(it.phonetic)).append(',')
                        .append(csvCell(it.meaning.replace('\n', ' '))).append(',')
                        .append(csvCell(it.archived ? "已熟" : "待背")).append('\n');
            }
        } else if (format == 1) {
            fileName = "shuatidazi_vocab.txt";
            for (VocabItem it : list) {
                if (!it.archived) {
                    sb.append(it.word).append('\n');
                }
            }
            if (sb.length() == 0) {
                for (VocabItem it : list) {
                    sb.append(it.word).append('\n');
                }
            }
        } else {
            fileName = "shuatidazi_vocab.md";
            String dateStr = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
            sb.append("# 📖 刷题搭子 · 生词速记本\n\n");
            sb.append("> 导出时间：").append(dateStr).append(" · 共 ").append(list.size()).append(" 词\n\n");
            sb.append("## 待背生词\n\n");
            int activeCount = 0;
            for (VocabItem it : list) {
                if (it.archived) continue;
                activeCount++;
                sb.append("- **").append(it.word).append("**");
                if (!it.phonetic.isEmpty()) sb.append(" `").append(it.phonetic).append("`");
                sb.append("：").append(it.meaning.replace("\n", " ； ")).append("\n");
            }
            if (activeCount == 0) sb.append("_暂无待背生词_\n");
            sb.append("\n## 已记熟归档\n\n");
            int archCount = 0;
            for (VocabItem it : list) {
                if (!it.archived) continue;
                archCount++;
                sb.append("- ~~").append(it.word).append("~~");
                if (!it.phonetic.isEmpty()) sb.append(" `").append(it.phonetic).append("`");
                sb.append("：").append(it.meaning.replace("\n", " ； ")).append("\n");
            }
            if (archCount == 0) sb.append("_暂无归档生词_\n");
        }

        String content = sb.toString();
        File saved = null;
        String displayPath = null;
        try {
            File dir;
            if (PermissionHelper.isStorageGranted(ctx)) {
                File docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
                dir = new File(docs, "Shuatidazi");
                displayPath = "Documents/Shuatidazi/" + fileName;
            } else {
                dir = ctx.getCacheDir();
                displayPath = fileName;
            }
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            saved = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(saved)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
        } catch (Throwable ignored) {
            saved = null;
        }
        return new ExportResult(content, saved, displayPath);
    }

    private static String csvCell(String s) {
        if (s == null) return "\"\"";
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}

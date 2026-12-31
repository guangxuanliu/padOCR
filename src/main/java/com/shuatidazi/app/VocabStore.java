package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 极简生词速记本存储（支持遮挡自测、已记熟归档、导出 CSV / Markdown，并同步至本地持久化文件）。
 */
public final class VocabStore {
    private static final String KEY_VOCAB = "vocab_entries_v1";
    private static List<Entry> cachedList = null;
    private static java.util.Map<String, Entry> cachedMap = null;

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

    private static Entry copyEntry(Entry e) {
        return new Entry(e.id, e.word, e.phonetic, e.meaning, e.mastered, e.createdAt);
    }

    public static synchronized void invalidateCache() {
        cachedList = null;
        cachedMap = null;
    }

    public static List<Entry> parseEntriesJson(String json) {
        List<Entry> list = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return list;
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
        return list;
    }

    public static String toEntriesJson(List<Entry> list) {
        JSONArray arr = new JSONArray();
        if (list == null) return arr.toString();
        for (Entry e : list) {
            if (e == null || e.word == null || e.word.trim().isEmpty()) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("w", e.word);
                o.put("ph", e.phonetic);
                o.put("m", e.meaning);
                o.put("ok", e.mastered);
                o.put("t", e.createdAt);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        return arr.toString();
    }

    private static void ensureCacheLocked(Context ctx) {
        if (cachedList != null && cachedMap != null) return;
        List<Entry> list = new ArrayList<>();
        java.util.Map<String, Entry> map = new java.util.HashMap<>();
        if (ctx != null) {
            SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
            list = parseEntriesJson(sp.getString(KEY_VOCAB, "[]"));
            for (Entry entry : list) {
                String key = entry.word.toLowerCase(Locale.ROOT);
                if (!map.containsKey(key)) {
                    map.put(key, entry);
                }
            }
        }
        cachedList = list;
        cachedMap = map;
    }

    public static synchronized List<Entry> load(Context ctx) {
        if (ctx == null) return new ArrayList<>();
        ensureCacheLocked(ctx);
        List<Entry> copy = new ArrayList<>(cachedList.size());
        for (Entry e : cachedList) {
            copy.add(copyEntry(e));
        }
        return copy;
    }

    public static void save(Context ctx, List<Entry> list) {
        if (ctx == null || list == null) return;
        List<Entry> newCache = new ArrayList<>(list.size());
        java.util.Map<String, Entry> newMap = new java.util.HashMap<>(list.size() * 2);
        for (Entry e : list) {
            if (e == null || e.word == null || e.word.trim().isEmpty()) continue;
            Entry copied = copyEntry(e);
            newCache.add(copied);
            String key = copied.word.toLowerCase(Locale.ROOT);
            if (!newMap.containsKey(key)) {
                newMap.put(key, copied);
            }
        }
        String json = toEntriesJson(newCache);
        synchronized (VocabStore.class) {
            cachedList = newCache;
            cachedMap = newMap;
        }
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_VOCAB, json)
                .apply();
        LocalDataStore.saveAsync(ctx);
    }

    private static final String EDGE_TRIM_CHARS = ".,;:!?()[]{}\"'“”‘’《》【】、，。；：！？—…•·*";
    private static final Pattern PATTERN_PHONETIC_SLASH = Pattern.compile("/([^/\\n]{2,34})/");
    private static final Pattern PATTERN_PHONETIC_BRACKET = Pattern.compile("\\[([^\\]\\n]{2,34})\\]");
    private static final Pattern PATTERN_CJK = Pattern.compile("[\\u4E00-\\u9FFF]");
    private static final Pattern PATTERN_IPA_CHAR = Pattern.compile("['ˈˌæɑɔəɛɪʊʌθðʃʒŋa-zA-Z]");

    /** 清洗单词/短语：合并多余空白与换行，去除首尾误选标点（保留词根连字符如 hyper-/-itis 与撇号）。 */
    public static String normalizeWord(String raw) {
        if (raw == null) return "";
        String s = raw.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
                .replaceAll("\\s+", " ").trim();
        int start = 0;
        int end = s.length();
        while (start < end && EDGE_TRIM_CHARS.indexOf(s.charAt(start)) >= 0) {
            start++;
        }
        while (end > start && EDGE_TRIM_CHARS.indexOf(s.charAt(end - 1)) >= 0) {
            end--;
        }
        return s.substring(start, end).trim();
    }

    /** 按词条查找生词（忽略大小写与首尾标点，O(1) 缓存命中）。 */
    public static synchronized Entry findByWord(Context ctx, String word) {
        String clean = normalizeWord(word);
        if (ctx == null || clean.isEmpty()) return null;
        ensureCacheLocked(ctx);
        Entry found = cachedMap.get(clean.toLowerCase(Locale.ROOT));
        return found == null ? null : copyEntry(found);
    }

    public static boolean contains(Context ctx, String word) {
        return findByWord(ctx, word) != null;
    }

    /** 按词条移出生词本（忽略大小写）。返回是否成功删除。 */
    public static boolean removeByWord(Context ctx, String word) {
        String clean = normalizeWord(word);
        if (ctx == null || clean.isEmpty()) return false;
        List<Entry> list = load(ctx);
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).word.equalsIgnoreCase(clean)) {
                list.remove(i);
                removed = true;
            }
        }
        if (removed) {
            save(ctx, list);
        }
        return removed;
    }

    public static synchronized int countLearning(Context ctx) {
        if (ctx == null) return 0;
        ensureCacheLocked(ctx);
        int c = 0;
        for (Entry e : cachedList) {
            if (!e.mastered) c++;
        }
        return c;
    }

    public static synchronized int countTotal(Context ctx) {
        if (ctx == null) return 0;
        ensureCacheLocked(ctx);
        return cachedList.size();
    }

    /** 添加或更新生词（同名单词置顶更新，不重复堆积）。返回 true 表示新增，false 表示已更新。 */
    public static boolean upsert(Context ctx, String word, String phonetic, String meaning) {
        if (ctx == null) return false;
        String cleanWord = normalizeWord(word);
        if (cleanWord.isEmpty()) return false;
        String cleanPh = phonetic == null ? "" : phonetic.trim();
        String cleanM = meaning == null ? "" : meaning.trim();
        List<Entry> list = load(ctx);
        long now = System.currentTimeMillis();
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            if (e.word.equalsIgnoreCase(cleanWord)) {
                if (!cleanPh.isEmpty()) e.phonetic = cleanPh;
                if (!cleanM.isEmpty()) e.meaning = cleanM;
                e.mastered = false;
                e.createdAt = now;
                list.remove(i);
                list.add(0, e);
                save(ctx, list);
                return false;
            }
        }
        long newId = now;
        for (Entry e : list) {
            if (e.id >= newId) newId = e.id + 1;
        }
        list.add(0, new Entry(newId, cleanWord, cleanPh, cleanM, false, now));
        save(ctx, list);
        return true;
    }

    /** 按 ID 编辑保存词条（若修改后的词与已有词重名，自动合并去重）。 */
    public static Entry updateById(Context ctx, long id, String newWord, String phonetic, String meaning) {
        if (ctx == null) return null;
        String cleanWord = normalizeWord(newWord);
        if (cleanWord.isEmpty()) return null;
        String cleanPh = phonetic == null ? "" : phonetic.trim();
        String cleanM = meaning == null ? "" : meaning.trim();
        List<Entry> list = load(ctx);
        Entry target = null;
        for (Entry e : list) {
            if (e.id == id) {
                target = e;
                break;
            }
        }
        if (target == null) {
            upsert(ctx, cleanWord, cleanPh, cleanM);
            return findByWord(ctx, cleanWord);
        }
        target.word = cleanWord;
        target.phonetic = cleanPh;
        target.meaning = cleanM;
        for (int i = list.size() - 1; i >= 0; i--) {
            Entry other = list.get(i);
            if (other.id != id && other.word.equalsIgnoreCase(cleanWord)) {
                list.remove(i);
            }
        }
        save(ctx, list);
        return target;
    }

    /** 从 AI 词根/释义结果中智能提取音标与整洁中文释义（过滤 Markdown 符号与词性斜杠误判）。 */
    public static String[] parseWordMetaFromExplain(String word, String explainText) {
        String phonetic = "";
        String meaning = "";
        String normWord = normalizeWord(word);
        if (explainText != null && !explainText.trim().isEmpty()) {
            String[] lines = explainText.replace("\r", "").split("\n");
            StringBuilder mSb = new StringBuilder();
            int keptLines = 0;
            for (String raw : lines) {
                String line = stripMarkdownNoise(raw).trim();
                if (line.isEmpty()) continue;

                if (phonetic.isEmpty()) {
                    phonetic = extractPhoneticFromLine(line);
                }

                // 清理序号前缀与已提取的音标重复信息
                String cleanLine = line.replaceFirst("^\\d+[.、)）]\\s*", "").trim();
                if (!phonetic.isEmpty() && cleanLine.contains(phonetic)) {
                    cleanLine = cleanLine.replace(phonetic, "")
                            .replaceAll("(?:音标|美|英|读音)\\s*[:：]?\\s*", "")
                            .replaceAll("^[;；,，、\\s]+", "")
                            .trim();
                }
                if (cleanLine.isEmpty()) continue;
                if (!normWord.isEmpty() && normalizeWord(cleanLine).equalsIgnoreCase(normWord)) {
                    continue;
                }

                if (keptLines < 4 && mSb.length() < 240) {
                    if (mSb.length() > 0) mSb.append('\n');
                    mSb.append(cleanLine);
                    keptLines++;
                }
            }
            meaning = mSb.toString().trim();
            if (meaning.length() > 260) {
                meaning = meaning.substring(0, 260).trim() + "…";
            }
        }
        return new String[]{phonetic, meaning};
    }

    private static String stripMarkdownNoise(String raw) {
        if (raw == null) return "";
        return raw.replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .replaceFirst("^\\s*#{1,6}\\s+", "")
                .replaceFirst("^\\s*[-*•]\\s+", "");
    }

    private static String extractPhoneticFromLine(String line) {
        if (line == null || line.isEmpty() || line.contains("://")) return "";
        Matcher m1 = PATTERN_PHONETIC_SLASH.matcher(line);
        while (m1.find()) {
            String inner = m1.group(1);
            if (isLikelyPhonetic(inner)) {
                return "/" + inner.trim() + "/";
            }
        }
        Matcher m2 = PATTERN_PHONETIC_BRACKET.matcher(line);
        while (m2.find()) {
            String inner = m2.group(1);
            if (isLikelyPhonetic(inner)) {
                return "[" + inner.trim() + "]";
            }
        }
        return "";
    }

    private static boolean isLikelyPhonetic(String inner) {
        if (inner == null) return false;
        String s = inner.trim();
        if (s.length() < 2 || s.length() > 34) return false;
        if (PATTERN_CJK.matcher(s).find()) return false;
        if (!PATTERN_IPA_CHAR.matcher(s).find()) return false;
        // 排除常见词性写法如 n./v.、adj./adv. 或纯缩写
        String lower = s.toLowerCase(Locale.US);
        if (lower.matches("^(n|v|vt|vi|adj|adv|prep|conj|pron|art|int)\\.?(\\s*/\\s*(n|v|vt|vi|adj|adv|prep|conj|pron|art|int)\\.?)*$")) {
            return false;
        }
        return true;
    }

    /** 格式化简洁相对日期（用于生词卡片显示）。 */
    public static String formatShortDate(long timestampMs) {
        if (timestampMs <= 0L) return "";
        long diff = System.currentTimeMillis() - timestampMs;
        if (diff >= 0 && diff < 60_000L) return "刚刚";
        Calendar now = Calendar.getInstance();
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(timestampMs);
        if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)) {
            return "今天 " + new SimpleDateFormat("HH:mm", Locale.US).format(new Date(timestampMs));
        }
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)) {
            return "昨天";
        }
        return new SimpleDateFormat("MM-dd", Locale.US).format(new Date(timestampMs));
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

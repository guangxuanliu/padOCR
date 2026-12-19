package com.shuatidazi.app.redact;

import android.content.Context;
import android.content.SharedPreferences;

import com.shuatidazi.app.LocalDataStore;
import com.shuatidazi.app.core.AppPrefs;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 命名保存的历史名称、选项记忆与文件名规范化工具。
 */
public final class SaveNameStore {
    private static final String KEY_HISTORY = "save_name_history_v1";
    private static final String KEY_APPEND_TS = "save_name_append_ts_v1";
    private static final String KEY_STAMP_HEADER = "save_name_stamp_header_v1";

    public static final int MAX_HISTORY = 12;
    public static final int MAX_NAME_LENGTH = 60;
    private static final int MAX_BANNER_LABEL_LENGTH = 40;

    private SaveNameStore() {}

    /** 清理文件名主体：去除路径分隔符与非法字符、去除误输入后缀、限制长度。 */
    public static String sanitizeFileNameBase(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";

        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                sb.append(' ');
            } else if (c == '/' || c == '\\' || c == ':' || c == '*'
                    || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        String cleaned = sb.toString()
                .replaceAll("\\s+", " ")
                .replaceAll("_+", "_")
                .trim();

        cleaned = trimEdgeSymbols(cleaned);

        // 若用户顺手输入了 .png/.jpg/.jpeg 后缀，去掉以免出现 xxx.png.png
        String lower = cleaned.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            cleaned = cleaned.substring(0, cleaned.length() - 4);
        } else if (lower.endsWith(".jpg")) {
            cleaned = cleaned.substring(0, cleaned.length() - 4);
        } else if (lower.endsWith(".jpeg")) {
            cleaned = cleaned.substring(0, cleaned.length() - 5);
        }

        cleaned = trimEdgeSymbols(cleaned);

        if (cleaned.length() > MAX_NAME_LENGTH) {
            cleaned = cleaned.substring(0, MAX_NAME_LENGTH).trim();
        }
        return cleaned;
    }

    private static String trimEdgeSymbols(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && (s.charAt(start) == '.' || s.charAt(start) == ' ' || s.charAt(start) == '_')) {
            start++;
        }
        while (end > start && (s.charAt(end - 1) == '.' || s.charAt(end - 1) == ' ' || s.charAt(end - 1) == '_')) {
            end--;
        }
        return s.substring(start, end);
    }

    /** 清理并构造用于图顶来源标签条的展示文案。 */
    public static String formatBannerLabel(String raw) {
        if (raw == null) return "";
        String s = raw.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
                .replaceAll("\\s+", " ")
                .trim();
        if (s.isEmpty()) return "";
        if (s.length() > MAX_BANNER_LABEL_LENGTH) {
            s = s.substring(0, MAX_BANNER_LABEL_LENGTH - 1).trim() + "…";
        }
        if (s.startsWith("来源：") || s.startsWith("来源:")) {
            return s;
        }
        return "来源：" + s;
    }

    public static String formatTimestamp(Date date) {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                .format(date == null ? new Date() : date);
    }

    /** 根据用户输入与时间戳开关，生成最终 .png 显示文件名。 */
    public static String buildDisplayFileName(String rawBase, boolean appendTimestamp, Date now) {
        String base = sanitizeFileNameBase(rawBase);
        String stamp = formatTimestamp(now);
        if (base.isEmpty()) {
            return "ShuatiBuddy_" + stamp + ".png";
        }
        if (appendTimestamp) {
            return base + "_" + stamp + ".png";
        }
        return base + ".png";
    }

    /** 不追加时间戳且发生重名时，顺延追加 _2、_3。 */
    public static String withCollisionSuffix(String fileName, int copyIndex) {
        if (fileName == null || fileName.isEmpty() || copyIndex <= 1) {
            return fileName;
        }
        if (fileName.toLowerCase(Locale.ROOT).endsWith(".png")) {
            String stem = fileName.substring(0, fileName.length() - 4);
            return stem + "_" + copyIndex + ".png";
        }
        return fileName + "_" + copyIndex;
    }

    /** 将最新使用的名称置顶并去重截断（纯逻辑，便于单测）。 */
    public static List<String> mergeHistoryList(List<String> existing, String rawName, int maxItems) {
        List<String> out = new ArrayList<>();
        String clean = sanitizeFileNameBase(rawName);
        if (!clean.isEmpty()) {
            out.add(clean);
        }
        if (existing != null) {
            for (String item : existing) {
                if (item == null) continue;
                String t = item.trim();
                if (t.isEmpty() || t.equals(clean)) continue;
                if (!out.contains(t)) {
                    out.add(t);
                }
                if (out.size() >= Math.max(1, maxItems)) break;
            }
        }
        while (out.size() > Math.max(1, maxItems)) {
            out.remove(out.size() - 1);
        }
        return out;
    }

    public static List<String> loadHistory(Context ctx) {
        List<String> list = new ArrayList<>();
        if (ctx == null) return list;
        String raw = AppPrefs.get(ctx).getString(KEY_HISTORY, "");
        if (raw == null || raw.isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && list.size() < MAX_HISTORY; i++) {
                String v = arr.optString(i, "").trim();
                if (!v.isEmpty() && !list.contains(v)) {
                    list.add(v);
                }
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    public static void recordName(Context ctx, String rawName) {
        if (ctx == null) return;
        String clean = sanitizeFileNameBase(rawName);
        if (clean.isEmpty()) return;
        List<String> updated = mergeHistoryList(loadHistory(ctx), clean, MAX_HISTORY);
        saveHistoryInternal(ctx, updated, true);
    }

    public static void removeName(Context ctx, String name) {
        if (ctx == null || name == null) return;
        List<String> list = loadHistory(ctx);
        if (list.remove(name)) {
            saveHistoryInternal(ctx, list, true);
        }
    }

    public static void saveHistoryInternal(Context ctx, List<String> names, boolean triggerBackup) {
        if (ctx == null) return;
        JSONArray arr = new JSONArray();
        if (names != null) {
            int count = 0;
            for (String n : names) {
                if (n == null) continue;
                String t = n.trim();
                if (!t.isEmpty()) {
                    arr.put(t);
                    if (++count >= MAX_HISTORY) break;
                }
            }
        }
        AppPrefs.get(ctx).edit().putString(KEY_HISTORY, arr.toString()).apply();
        if (triggerBackup) {
            LocalDataStore.saveAsync(ctx);
        }
    }

    public static boolean isAppendTimestamp(Context ctx) {
        if (ctx == null) return true;
        return AppPrefs.get(ctx).getBoolean(KEY_APPEND_TS, true);
    }

    public static void setAppendTimestamp(Context ctx, boolean append) {
        setOptionsInternal(ctx, append, isStampHeader(ctx), true);
    }

    public static boolean isStampHeader(Context ctx) {
        if (ctx == null) return false;
        return AppPrefs.get(ctx).getBoolean(KEY_STAMP_HEADER, false);
    }

    public static void setStampHeader(Context ctx, boolean stamp) {
        setOptionsInternal(ctx, isAppendTimestamp(ctx), stamp, true);
    }

    public static void setOptionsInternal(Context ctx, boolean appendTs, boolean stampHeader, boolean triggerBackup) {
        if (ctx == null) return;
        SharedPreferences.Editor ed = AppPrefs.get(ctx).edit();
        ed.putBoolean(KEY_APPEND_TS, appendTs);
        ed.putBoolean(KEY_STAMP_HEADER, stampHeader);
        ed.apply();
        if (triggerBackup) {
            LocalDataStore.saveAsync(ctx);
        }
    }
}

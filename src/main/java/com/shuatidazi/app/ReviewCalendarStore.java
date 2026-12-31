package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.shuatidazi.app.core.AppPrefs;
import com.shuatidazi.app.review.EbbinghausCalendar;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 艾宾浩斯复习日历的轻量化配置与可选日期备忘存储。
 *
 * 仅保存：
 * 1. 复习曲线天数、可选起始日期、凌晨换日设置、首页展示开关、每日定时通知设置；
 * 2. 可选的「某日一句话备忘」（yyyy-MM-dd -> 短标签，用于标记当天在 Obsidian 等处记录的模块）。
 */
public final class ReviewCalendarStore {
    private ReviewCalendarStore() {}

    private static final String KEY_CONFIG = "ebbinghaus_cfg_v1";
    private static final String KEY_MEMOS = "ebbinghaus_memos_v1";
    private static final String KEY_LAST_NOTIFIED_DAY = "ebbinghaus_last_notified_day";
    private static final int MAX_MEMOS = 1000;

    public static final class Config {
        public int[] intervals = EbbinghausCalendar.sanitizeIntervals(null);
        public String startDateKey = "";
        public boolean showOnHome = true;
        public int dayCutoffHour = EbbinghausCalendar.DEFAULT_DAY_CUTOFF_HOUR;
        public boolean notifyEnabled = false;
        public int notifyHour = 8;
        public int notifyMinute = 30;
    }

    public static final class DateMemo {
        public final String dateKey;
        public final String text;

        public DateMemo(String dateKey, String text) {
            this.dateKey = dateKey;
            this.text = text;
        }
    }

    public static Config defaultConfig() {
        return new Config();
    }

    public static Config loadConfig(Context ctx) {
        Config cfg = defaultConfig();
        if (ctx == null) return cfg;
        String raw = AppPrefs.get(ctx).getString(KEY_CONFIG, null);
        if (raw == null || raw.trim().isEmpty()) return cfg;
        try {
            JSONObject o = new JSONObject(raw);
            JSONArray arr = o.optJSONArray("intervals");
            if (arr != null && arr.length() > 0) {
                int[] tmp = new int[arr.length()];
                for (int i = 0; i < arr.length(); i++) {
                    tmp[i] = arr.optInt(i, 0);
                }
                cfg.intervals = EbbinghausCalendar.sanitizeIntervals(tmp);
            }
            String sd = o.optString("startDate", "").trim();
            cfg.startDateKey = EbbinghausCalendar.isValidDateKey(sd) ? sd : "";
            cfg.showOnHome = o.optBoolean("showOnHome", true);
            int cutoff = o.optInt("dayCutoffHour", EbbinghausCalendar.DEFAULT_DAY_CUTOFF_HOUR);
            cfg.dayCutoffHour = (cutoff == 0) ? 0 : EbbinghausCalendar.DEFAULT_DAY_CUTOFF_HOUR;
            cfg.notifyEnabled = o.optBoolean("notifyEnabled", false);
            cfg.notifyHour = Math.max(0, Math.min(23, o.optInt("notifyHour", 8)));
            cfg.notifyMinute = Math.max(0, Math.min(59, o.optInt("notifyMinute", 30)));
        } catch (Throwable ignored) {
        }
        return cfg;
    }

    public static void saveConfig(Context ctx, Config cfg) {
        saveConfigInternal(ctx, cfg, true);
    }

    /** 供 LocalDataStore 恢复数据时使用，避免重复触发同步。 */
    public static void saveConfigInternal(Context ctx, Config cfg, boolean triggerBackup) {
        if (ctx == null || cfg == null) return;
        try {
            int[] safe = EbbinghausCalendar.sanitizeIntervals(cfg.intervals);
            JSONObject o = new JSONObject();
            JSONArray arr = new JSONArray();
            for (int v : safe) arr.put(v);
            o.put("intervals", arr);
            o.put("startDate", EbbinghausCalendar.isValidDateKey(cfg.startDateKey) ? cfg.startDateKey.trim() : "");
            o.put("showOnHome", cfg.showOnHome);
            o.put("dayCutoffHour", cfg.dayCutoffHour == 0 ? 0 : EbbinghausCalendar.DEFAULT_DAY_CUTOFF_HOUR);
            o.put("notifyEnabled", cfg.notifyEnabled);
            o.put("notifyHour", Math.max(0, Math.min(23, cfg.notifyHour)));
            o.put("notifyMinute", Math.max(0, Math.min(59, cfg.notifyMinute)));
            AppPrefs.get(ctx).edit().putString(KEY_CONFIG, o.toString()).apply();
            if (triggerBackup) {
                LocalDataStore.saveAsync(ctx);
            }
            ReviewWidgetProvider.refreshAll(ctx);
            ReviewReminderReceiver.reschedule(ctx);
        } catch (Throwable ignored) {
        }
    }

    /** 读取全部可选日期备忘（按日期升序）。 */
    public static TreeMap<String, String> loadMemos(Context ctx) {
        TreeMap<String, String> map = new TreeMap<>();
        if (ctx == null) return map;
        String raw = AppPrefs.get(ctx).getString(KEY_MEMOS, null);
        if (raw == null || raw.trim().isEmpty()) return map;
        try {
            JSONObject o = new JSONObject(raw);
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!EbbinghausCalendar.isValidDateKey(k)) continue;
                String v = o.optString(k, "").trim();
                if (!v.isEmpty()) map.put(k, v);
            }
        } catch (Throwable ignored) {
        }
        return map;
    }

    public static String getMemo(Context ctx, String dateKey) {
        if (ctx == null || !EbbinghausCalendar.isValidDateKey(dateKey)) return "";
        String v = loadMemos(ctx).get(dateKey.trim());
        return v == null ? "" : v;
    }

    /** 设置或清除指定日期的备忘（空文本即删除该日期备忘）。 */
    public static void setMemo(Context ctx, String dateKey, String text) {
        if (ctx == null || !EbbinghausCalendar.isValidDateKey(dateKey)) return;
        TreeMap<String, String> map = loadMemos(ctx);
        String clean = text == null ? "" : text.trim();
        if (clean.isEmpty()) {
            map.remove(dateKey.trim());
        } else {
            map.put(dateKey.trim(), clean);
        }
        saveMemosInternal(ctx, map, true);
    }

    public static void saveMemosInternal(Context ctx, Map<String, String> incoming, boolean triggerBackup) {
        if (ctx == null) return;
        TreeMap<String, String> clean = new TreeMap<>();
        if (incoming != null) {
            for (Map.Entry<String, String> e : incoming.entrySet()) {
                if (!EbbinghausCalendar.isValidDateKey(e.getKey())) continue;
                String v = e.getValue() == null ? "" : e.getValue().trim();
                if (!v.isEmpty()) clean.put(e.getKey().trim(), v);
            }
        }
        while (clean.size() > MAX_MEMOS) {
            clean.remove(clean.firstKey());
        }
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, String> e : clean.entrySet()) {
                o.put(e.getKey(), e.getValue());
            }
            AppPrefs.get(ctx).edit().putString(KEY_MEMOS, o.toString()).apply();
            if (triggerBackup) {
                LocalDataStore.saveAsync(ctx);
            }
            ReviewWidgetProvider.refreshAll(ctx);
        } catch (Throwable ignored) {
        }
    }

    /** 返回最近的备忘列表（按日期倒序）。 */
    public static List<DateMemo> recentMemos(Context ctx, int limit) {
        TreeMap<String, String> map = loadMemos(ctx);
        if (map.isEmpty()) return Collections.emptyList();
        List<DateMemo> all = new ArrayList<>(map.size());
        for (Map.Entry<String, String> e : map.descendingMap().entrySet()) {
            all.add(new DateMemo(e.getKey(), e.getValue()));
            if (limit > 0 && all.size() >= limit) break;
        }
        return all;
    }

    public static String todayLogicalKey(Context ctx) {
        Config cfg = loadConfig(ctx);
        return EbbinghausCalendar.todayKey(System.currentTimeMillis(), cfg.dayCutoffHour);
    }

    public static List<EbbinghausCalendar.ReviewDateEntry> todayReviewDates(Context ctx) {
        Config cfg = loadConfig(ctx);
        String today = EbbinghausCalendar.todayKey(System.currentTimeMillis(), cfg.dayCutoffHour);
        return EbbinghausCalendar.computeReviewDates(today, cfg.intervals, cfg.startDateKey, false);
    }

    /** 构造第一条命中今日复习日期的备忘摘要（无备忘返回空串）。 */
    public static String firstMemoHintForEntries(Map<String, String> memos,
                                                 List<EbbinghausCalendar.ReviewDateEntry> entries) {
        if (memos == null || memos.isEmpty() || entries == null || entries.isEmpty()) return "";
        int count = 0;
        String first = "";
        for (EbbinghausCalendar.ReviewDateEntry e : entries) {
            String m = memos.get(e.dateKey);
            if (m != null && !m.isEmpty()) {
                count++;
                if (first.isEmpty()) {
                    first = e.shortSlash + " " + m;
                }
            }
        }
        if (count == 0) return "";
        return count > 1 ? (first + " 等 " + count + " 条") : first;
    }

    public static String getLastNotifiedDay(Context ctx) {
        if (ctx == null) return "";
        return AppPrefs.get(ctx).getString(KEY_LAST_NOTIFIED_DAY, "");
    }

    public static void setLastNotifiedDay(Context ctx, String dayKey) {
        if (ctx == null) return;
        SharedPreferences sp = AppPrefs.get(ctx);
        sp.edit().putString(KEY_LAST_NOTIFIED_DAY, dayKey == null ? "" : dayKey).apply();
    }
}

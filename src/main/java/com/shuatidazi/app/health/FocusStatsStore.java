package com.shuatidazi.app.health;

import android.content.Context;
import android.content.SharedPreferences;

import com.shuatidazi.app.HealthReminder;
import com.shuatidazi.app.core.AppPrefs;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 按天专注统计历史存储、连续打卡计算与格式化工具（从 HealthReminder 拆出）。
 */
public final class FocusStatsStore {
    public static final String STAT_DAY = "hr_stat_day";
    public static final String STAT_MS = "hr_stat_ms";
    public static final String STAT_ROUNDS = "hr_stat_rounds";
    public static final String STAT_HISTORY = "hr_stat_history_v1";
    public static final int MAX_HISTORY_DAYS = 180;

    private FocusStatsStore() {}

    public static String dateKey(Calendar c) {
        return String.format(Locale.US, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    public static String todayKey() {
        return dateKey(Calendar.getInstance());
    }

    public static TreeMap<String, HealthReminder.DayStat> parseHistoryJson(String raw) {
        TreeMap<String, HealthReminder.DayStat> map = new TreeMap<>();
        if (raw != null && !raw.trim().isEmpty()) {
            try {
                JSONObject obj = new JSONObject(raw);
                Iterator<String> it = obj.keys();
                while (it.hasNext()) {
                    String day = it.next();
                    if (day == null || day.length() != 10) continue;
                    JSONObject item = obj.optJSONObject(day);
                    if (item == null) continue;
                    long ms = Math.max(0L, Math.min(24L * 3600000L, item.optLong("ms", 0L)));
                    int r = Math.max(0, item.optInt("r", 0));
                    if (ms > 0L || r > 0) {
                        map.put(day, new HealthReminder.DayStat(day, ms, r));
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return map;
    }

    public static String toHistoryJson(TreeMap<String, HealthReminder.DayStat> map) {
        if (map == null) return "{}";
        while (map.size() > MAX_HISTORY_DAYS) {
            map.pollFirstEntry();
        }
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, HealthReminder.DayStat> e : map.entrySet()) {
            HealthReminder.DayStat st = e.getValue();
            if (st == null || (st.focusMs <= 0L && st.rounds <= 0)) continue;
            try {
                JSONObject item = new JSONObject();
                item.put("ms", st.focusMs);
                item.put("r", st.rounds);
                obj.put(e.getKey(), item);
            } catch (Throwable ignored) {
            }
        }
        return obj.toString();
    }

    public static TreeMap<String, HealthReminder.DayStat> loadFocusHistoryMap(Context ctx) {
        if (ctx == null) return new TreeMap<>();
        SharedPreferences sp = AppPrefs.get(ctx);
        TreeMap<String, HealthReminder.DayStat> map = parseHistoryJson(sp.getString(STAT_HISTORY, ""));
        String savedDay = sp.getString(STAT_DAY, "");
        if (savedDay != null && savedDay.length() == 10) {
            long ms = Math.max(0L, Math.min(24L * 3600000L, sp.getLong(STAT_MS, 0L)));
            int r = Math.max(0, sp.getInt(STAT_ROUNDS, 0));
            if (ms > 0L || r > 0) {
                HealthReminder.DayStat existing = map.get(savedDay);
                if (existing == null || ms > existing.focusMs || r > existing.rounds) {
                    map.put(savedDay, new HealthReminder.DayStat(
                            savedDay,
                            existing == null ? ms : Math.max(existing.focusMs, ms),
                            existing == null ? r : Math.max(existing.rounds, r)));
                }
            }
        }
        return map;
    }

    public static void saveFocusHistoryMap(SharedPreferences sp, TreeMap<String, HealthReminder.DayStat> map) {
        sp.edit().putString(STAT_HISTORY, toHistoryJson(map)).apply();
    }

    public static void mergeFocusHistory(Context ctx, Map<String, HealthReminder.DayStat> incoming) {
        if (ctx == null || incoming == null || incoming.isEmpty()) return;
        SharedPreferences sp = AppPrefs.get(ctx);
        TreeMap<String, HealthReminder.DayStat> map = loadFocusHistoryMap(ctx);
        boolean changed = false;
        for (Map.Entry<String, HealthReminder.DayStat> e : incoming.entrySet()) {
            String day = e.getKey();
            HealthReminder.DayStat in = e.getValue();
            if (day == null || day.length() != 10 || in == null) continue;
            HealthReminder.DayStat cur = map.get(day);
            long mergedMs = cur == null ? in.focusMs : Math.max(cur.focusMs, in.focusMs);
            int mergedR = cur == null ? in.rounds : Math.max(cur.rounds, in.rounds);
            if (cur == null || mergedMs != cur.focusMs || mergedR != cur.rounds) {
                map.put(day, new HealthReminder.DayStat(day, mergedMs, mergedR));
                changed = true;
            }
        }
        if (changed) {
            saveFocusHistoryMap(sp, map);
            String today = todayKey();
            HealthReminder.DayStat todayStat = map.get(today);
            if (todayStat != null) {
                sp.edit()
                        .putString(STAT_DAY, today)
                        .putLong(STAT_MS, todayStat.focusMs)
                        .putInt(STAT_ROUNDS, todayStat.rounds)
                        .apply();
            }
        }
    }

    public static List<HealthReminder.DayStat> getRecentDayStats(
            Context ctx, int days, long liveTodayMs, int liveTodayRounds) {
        int n = Math.max(1, Math.min(MAX_HISTORY_DAYS, days));
        TreeMap<String, HealthReminder.DayStat> map = loadFocusHistoryMap(ctx);
        String today = todayKey();
        HealthReminder.DayStat curToday = map.get(today);
        if (liveTodayMs > 0L || liveTodayRounds > 0) {
            map.put(today, new HealthReminder.DayStat(
                    today,
                    curToday == null ? liveTodayMs : Math.max(curToday.focusMs, liveTodayMs),
                    curToday == null ? liveTodayRounds : Math.max(curToday.rounds, liveTodayRounds)));
        }

        List<HealthReminder.DayStat> result = new ArrayList<>(n);
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, -(n - 1));
        for (int i = 0; i < n; i++) {
            String k = dateKey(cal);
            HealthReminder.DayStat st = map.get(k);
            result.add(st != null ? st : new HealthReminder.DayStat(k, 0L, 0));
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return result;
    }

    public static int computeStreakDays(Map<String, HealthReminder.DayStat> map, Calendar todayCal) {
        if (map == null || todayCal == null) return 0;
        Calendar cal = (Calendar) todayCal.clone();
        HealthReminder.DayStat todayStat = map.get(dateKey(cal));
        if (todayStat == null || todayStat.focusMs < 60000L) {
            cal.add(Calendar.DAY_OF_YEAR, -1);
        }
        int streak = 0;
        for (int i = 0; i < MAX_HISTORY_DAYS; i++) {
            HealthReminder.DayStat st = map.get(dateKey(cal));
            if (st != null && st.focusMs >= 60000L) {
                streak++;
                cal.add(Calendar.DAY_OF_YEAR, -1);
            } else {
                break;
            }
        }
        return streak;
    }

    public static String formatDurationShort(long ms) {
        long totalMin = Math.max(0L, ms / 60000L);
        long hours = totalMin / 60L;
        long mins = totalMin % 60L;
        if (hours > 0) {
            return mins == 0 ? (hours + "小时") : (hours + "小时" + mins + "分钟");
        }
        return mins + "分钟";
    }
}

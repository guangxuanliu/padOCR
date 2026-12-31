package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** 倒数日（考试日期）数据：支持星标主目标、备考周期进度与多个日期的增删改。 */
public final class CountdownStore {
    private CountdownStore() {}

    private static final String KEY = "countdown_events_v1";
    private static List<Event> cachedList = null;

    public static synchronized void invalidateCache() {
        cachedList = null;
    }

    private static Event copyEvent(Event e) {
        return new Event(e.id, e.name, e.year, e.month, e.day, e.starred, e.startYear, e.startMonth, e.startDay);
    }

    public static class Event {
        public long id;
        public String name;
        public int year, month, day; // month: 1-12
        public boolean starred;
        public int startYear, startMonth, startDay; // 可选备考起始日（0 表示未设置）

        public Event(long id, String name, int year, int month, int day) {
            this(id, name, year, month, day, false, 0, 0, 0);
        }

        public Event(long id, String name, int year, int month, int day,
                     boolean starred, int startYear, int startMonth, int startDay) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.year = year;
            this.month = month;
            this.day = day;
            this.starred = starred;
            this.startYear = startYear;
            this.startMonth = startMonth;
            this.startDay = startDay;
        }

        private static Calendar midnightOf(int y, int m, int d) {
            Calendar c = Calendar.getInstance();
            c.clear();
            c.set(y, m - 1, d, 0, 0, 0);
            return c;
        }

        public static long midnightMillis(int y, int m, int d) {
            return midnightOf(y, m, d).getTimeInMillis();
        }

        private Calendar midnight() {
            return midnightOf(year, month, day);
        }

        private static Calendar todayMidnight() {
            Calendar today = Calendar.getInstance();
            today.set(Calendar.HOUR_OF_DAY, 0);
            today.set(Calendar.MINUTE, 0);
            today.set(Calendar.SECOND, 0);
            today.set(Calendar.MILLISECOND, 0);
            return today;
        }

        public int daysLeftAt(long todayMidnightMs) {
            long diff = midnight().getTimeInMillis() - todayMidnightMs;
            return (int) Math.round(diff / 86400000.0);
        }

        /** 距离目标日期的天数：>0 未到，0 当天，<0 已过。 */
        public int daysLeft() {
            return daysLeftAt(todayMidnight().getTimeInMillis());
        }

        public boolean hasStartDate() {
            return startYear > 0 && startMonth >= 1 && startMonth <= 12 && startDay >= 1 && startDay <= 31;
        }

        public String startDateText() {
            if (!hasStartDate()) return "";
            return String.format(Locale.US, "%04d-%02d-%02d", startYear, startMonth, startDay);
        }

        public int progressPercentAt(long todayMidnightMs) {
            if (!hasStartDate()) return -1;
            long startMs = midnightOf(startYear, startMonth, startDay).getTimeInMillis();
            long targetMs = midnight().getTimeInMillis();
            long totalMs = targetMs - startMs;
            if (totalMs <= 0L) return -1;
            long passedMs = todayMidnightMs - startMs;
            if (passedMs <= 0L) return 0;
            if (passedMs >= totalMs) return 100;
            return (int) Math.round(passedMs * 100.0 / totalMs);
        }

        /**
         * 备考周期进度百分比（0~100）；未设置有效起始日或起始日晚于/等于目标日时返回 -1。
         */
        public int progressPercent() {
            return progressPercentAt(todayMidnight().getTimeInMillis());
        }

        public int elapsedStudyDaysAt(long todayMidnightMs) {
            if (!hasStartDate()) return -1;
            long startMs = midnightOf(startYear, startMonth, startDay).getTimeInMillis();
            long targetMs = midnight().getTimeInMillis();
            if (targetMs <= startMs) return -1;
            return (int) Math.max(0L, Math.round((todayMidnightMs - startMs) / 86400000.0));
        }

        public int elapsedStudyDays() {
            return elapsedStudyDaysAt(todayMidnight().getTimeInMillis());
        }

        public String weekdayText() {
            String[] w = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
            return w[midnight().get(Calendar.DAY_OF_WEEK) - 1];
        }

        public String fullWeekdayText() {
            String[] w = {"星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"};
            return w[midnight().get(Calendar.DAY_OF_WEEK) - 1];
        }

        /** 如 2026-12-09 周三 */
        public String dateWithWeekday() {
            return dateText() + " " + weekdayText();
        }

        /** 如 2026-12-13 星期日（桌面卡片样式） */
        public String dateWithFullWeekday() {
            return dateText() + " " + fullWeekdayText();
        }

        public String dateText() {
            return String.format(Locale.US, "%04d-%02d-%02d", year, month, day);
        }
    }

    public static List<Event> parseEventsJson(String json) {
        List<Event> list = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new Event(
                        o.optLong("id", System.nanoTime() + i),
                        o.optString("name", ""),
                        o.optInt("y"),
                        o.optInt("m"),
                        o.optInt("d"),
                        o.optBoolean("star", false),
                        o.optInt("sy", 0),
                        o.optInt("sm", 0),
                        o.optInt("sd", 0)));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static String toEventsJson(List<Event> list) {
        JSONArray arr = new JSONArray();
        if (list == null) return arr.toString();
        for (Event e : list) {
            if (e == null) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("name", e.name);
                o.put("y", e.year);
                o.put("m", e.month);
                o.put("d", e.day);
                o.put("star", e.starred);
                if (e.hasStartDate()) {
                    o.put("sy", e.startYear);
                    o.put("sm", e.startMonth);
                    o.put("sd", e.startDay);
                }
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        return arr.toString();
    }

    public static synchronized List<Event> load(Context ctx) {
        if (cachedList == null) {
            SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
            cachedList = parseEventsJson(sp.getString(KEY, "[]"));
        }
        List<Event> copy = new ArrayList<>(cachedList.size());
        for (Event e : cachedList) {
            copy.add(copyEvent(e));
        }
        sort(copy);
        return copy;
    }

    public static void save(Context ctx, List<Event> list) {
        List<Event> newCache = new ArrayList<>(list == null ? 0 : list.size());
        if (list != null) {
            for (Event e : list) {
                if (e != null) newCache.add(copyEvent(e));
            }
        }
        String json = toEventsJson(newCache);
        synchronized (CountdownStore.class) {
            cachedList = newCache;
        }
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, json).apply();
        LocalDataStore.saveAsync(ctx);
        CountdownWidgetProvider.refreshAll(ctx);
    }

    /** 切换星标主目标（同时仅保留一个主目标星标）。 */
    public static void toggleStarred(Context ctx, List<Event> list, long targetId) {
        boolean already = false;
        for (Event e : list) {
            if (e.id == targetId) {
                already = e.starred;
                break;
            }
        }
        for (Event e : list) {
            e.starred = (!already && e.id == targetId);
        }
        sort(list);
        save(ctx, list);
    }

    public static void sortAt(List<Event> list, final long todayMidnightMs) {
        Collections.sort(list, new Comparator<Event>() {
            @Override
            public int compare(Event a, Event b) {
                int da = a.daysLeftAt(todayMidnightMs);
                int db = b.daysLeftAt(todayMidnightMs);
                boolean pa = da < 0;
                boolean pb = db < 0;
                if (pa != pb) return pa ? 1 : -1;
                if (!pa && a.starred != b.starred) return a.starred ? -1 : 1;
                return pa ? Integer.compare(db, da) : Integer.compare(da, db);
            }
        });
    }

    /** 未到期的按星标优先 + 日期由近到远排前面，已过期的排最后。 */
    public static void sort(List<Event> list) {
        sortAt(list, Event.todayMidnight().getTimeInMillis());
    }

    public static Event pickPrimaryEvent(List<Event> list, long todayMidnightMs) {
        if (list == null) return null;
        Event nearest = null;
        for (Event e : list) {
            if (e == null) continue;
            int d = e.daysLeftAt(todayMidnightMs);
            if (d < 0) continue;
            if (e.starred) return e;
            if (nearest == null || d < nearest.daysLeftAt(todayMidnightMs)) {
                nearest = e;
            }
        }
        return nearest;
    }

    public static Event pickSecondaryUpcoming(List<Event> list, long excludeId, long todayMidnightMs) {
        if (list == null) return null;
        Event nearest = null;
        for (Event e : list) {
            if (e == null || e.id == excludeId) continue;
            int d = e.daysLeftAt(todayMidnightMs);
            if (d < 0) continue;
            if (nearest == null || d < nearest.daysLeftAt(todayMidnightMs)) {
                nearest = e;
            }
        }
        return nearest;
    }

    /** 次要节点早于主目标或剩余 ≤ 30 天时视为「近期节点」（用琥珀色提醒），否则视为「后续目标」。 */
    public static boolean isImminentSecondaryNode(Event primary, Event secondary, long todayMidnightMs) {
        if (secondary == null) return false;
        int secDays = secondary.daysLeftAt(todayMidnightMs);
        if (secDays < 0) return false;
        return secDays <= 30 || (primary != null && secDays < primary.daysLeftAt(todayMidnightMs));
    }

    /** 优先返回星标置顶的未过期主目标；若无星标主目标则返回最近的一个未过期倒数日。 */
    public static Event primaryEvent(Context ctx) {
        return pickPrimaryEvent(load(ctx), Event.todayMidnight().getTimeInMillis());
    }

    /** 最近的一个未过期（含当天）倒数日（不计星标），用于近期节点提示。 */
    public static Event nextUpcoming(Context ctx) {
        long todayMid = Event.todayMidnight().getTimeInMillis();
        Event nearest = null;
        for (Event e : load(ctx)) {
            int d = e.daysLeftAt(todayMid);
            if (d < 0) continue;
            if (nearest == null || d < nearest.daysLeftAt(todayMid)) {
                nearest = e;
            }
        }
        return nearest;
    }

    /** 返回除主目标外最近的一个未过期临近节点（如「打印准考证 还有 3 天」）。 */
    public static Event nextSecondaryUpcoming(Context ctx, long excludeId) {
        return pickSecondaryUpcoming(load(ctx), excludeId, Event.todayMidnight().getTimeInMillis());
    }

    public static Event findById(Context ctx, long id) {
        for (Event e : load(ctx)) {
            if (e.id == id) return e;
        }
        return null;
    }

    public static String daysLabelAt(Event e, long todayMidnightMs) {
        int d = e.daysLeftAt(todayMidnightMs);
        if (d > 0) return "还有 " + d + " 天";
        if (d == 0) return "就是今天！";
        return "已过 " + (-d) + " 天";
    }

    public static String daysLabel(Event e) {
        return daysLabelAt(e, Event.todayMidnight().getTimeInMillis());
    }
}

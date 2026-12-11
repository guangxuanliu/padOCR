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

        /** 距离目标日期的天数：>0 未到，0 当天，<0 已过。 */
        public int daysLeft() {
            long diff = midnight().getTimeInMillis() - todayMidnight().getTimeInMillis();
            return (int) Math.round(diff / 86400000.0);
        }

        public boolean hasStartDate() {
            return startYear > 0 && startMonth >= 1 && startMonth <= 12 && startDay >= 1 && startDay <= 31;
        }

        public String startDateText() {
            if (!hasStartDate()) return "";
            return String.format(Locale.US, "%04d-%02d-%02d", startYear, startMonth, startDay);
        }

        /**
         * 备考周期进度百分比（0~100）；未设置有效起始日或起始日晚于/等于目标日时返回 -1。
         */
        public int progressPercent() {
            if (!hasStartDate()) return -1;
            long startMs = midnightOf(startYear, startMonth, startDay).getTimeInMillis();
            long targetMs = midnight().getTimeInMillis();
            long totalMs = targetMs - startMs;
            if (totalMs <= 0L) return -1;
            long passedMs = todayMidnight().getTimeInMillis() - startMs;
            if (passedMs <= 0L) return 0;
            if (passedMs >= totalMs) return 100;
            return (int) Math.round(passedMs * 100.0 / totalMs);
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

    public static List<Event> load(Context ctx) {
        List<Event> list = new ArrayList<>();
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        String json = sp.getString(KEY, "[]");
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
        sort(list);
        return list;
    }

    public static void save(Context ctx, List<Event> list) {
        JSONArray arr = new JSONArray();
        for (Event e : list) {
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
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, arr.toString()).apply();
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

    /** 未到期的按星标优先 + 日期由近到远排前面，已过期的排最后。 */
    public static void sort(List<Event> list) {
        Collections.sort(list, new Comparator<Event>() {
            @Override
            public int compare(Event a, Event b) {
                int da = a.daysLeft();
                int db = b.daysLeft();
                boolean pa = da < 0;
                boolean pb = db < 0;
                if (pa != pb) return pa ? 1 : -1;
                if (!pa && a.starred != b.starred) return a.starred ? -1 : 1;
                return pa ? Integer.compare(db, da) : Integer.compare(da, db);
            }
        });
    }

    /** 优先返回星标置顶的未过期主目标；若无星标主目标则返回最近的一个未过期倒数日。 */
    public static Event primaryEvent(Context ctx) {
        List<Event> list = load(ctx);
        Event nearest = null;
        for (Event e : list) {
            if (e.daysLeft() < 0) continue;
            if (e.starred) return e;
            if (nearest == null || e.daysLeft() < nearest.daysLeft()) {
                nearest = e;
            }
        }
        return nearest;
    }

    /** 最近的一个未过期（含当天）倒数日（不计星标），用于近期节点提示。 */
    public static Event nextUpcoming(Context ctx) {
        Event nearest = null;
        for (Event e : load(ctx)) {
            if (e.daysLeft() < 0) continue;
            if (nearest == null || e.daysLeft() < nearest.daysLeft()) {
                nearest = e;
            }
        }
        return nearest;
    }

    /** 返回除主目标外最近的一个未过期临近节点（如「打印准考证 还有 3 天」）。 */
    public static Event nextSecondaryUpcoming(Context ctx, long excludeId) {
        Event nearest = null;
        for (Event e : load(ctx)) {
            if (e.id == excludeId || e.daysLeft() < 0) continue;
            if (nearest == null || e.daysLeft() < nearest.daysLeft()) {
                nearest = e;
            }
        }
        return nearest;
    }

    public static Event findById(Context ctx, long id) {
        for (Event e : load(ctx)) {
            if (e.id == id) return e;
        }
        return null;
    }

    public static String daysLabel(Event e) {
        int d = e.daysLeft();
        if (d > 0) return "还有 " + d + " 天";
        if (d == 0) return "就是今天！";
        return "已过 " + (-d) + " 天";
    }
}

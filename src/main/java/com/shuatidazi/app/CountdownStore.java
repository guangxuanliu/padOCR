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

/** 倒数日（考试日期）数据：支持多个日期的增删改，持久化到 SharedPreferences。 */
public final class CountdownStore {
    private CountdownStore() {}

    private static final String KEY = "countdown_events_v1";

    public static class Event {
        public long id;
        public String name;
        public int year, month, day; // month: 1-12

        public Event(long id, String name, int year, int month, int day) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.year = year;
            this.month = month;
            this.day = day;
        }

        private Calendar midnight() {
            Calendar c = Calendar.getInstance();
            c.clear();
            c.set(year, month - 1, day, 0, 0, 0);
            return c;
        }

        /** 距离目标日期的天数：>0 未到，0 当天，<0 已过。 */
        public int daysLeft() {
            Calendar today = Calendar.getInstance();
            today.set(Calendar.HOUR_OF_DAY, 0);
            today.set(Calendar.MINUTE, 0);
            today.set(Calendar.SECOND, 0);
            today.set(Calendar.MILLISECOND, 0);
            long diff = midnight().getTimeInMillis() - today.getTimeInMillis();
            return (int) Math.round(diff / 86400000.0);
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
            return String.format(java.util.Locale.US, "%04d-%02d-%02d", year, month, day);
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
                list.add(new Event(o.optLong("id", System.nanoTime() + i), o.optString("name", ""),
                        o.optInt("y"), o.optInt("m"), o.optInt("d")));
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
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, arr.toString()).apply();
        LocalDataStore.saveAsync(ctx);
        CountdownWidgetProvider.refreshAll(ctx);
    }

    /** 未到期的按日期由近到远排前面，已过期的排最后。 */
    public static void sort(List<Event> list) {
        Collections.sort(list, new Comparator<Event>() {
            @Override
            public int compare(Event a, Event b) {
                int da = a.daysLeft();
                int db = b.daysLeft();
                boolean pa = da < 0;
                boolean pb = db < 0;
                if (pa != pb) return pa ? 1 : -1;
                return pa ? Integer.compare(db, da) : Integer.compare(da, db);
            }
        });
    }

    /** 最近的一个未过期（含当天）倒数日，没有则返回 null。 */
    public static Event nextUpcoming(Context ctx) {
        for (Event e : load(ctx)) {
            if (e.daysLeft() >= 0) return e;
        }
        return null;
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

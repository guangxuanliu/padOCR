package com.shuatidazi.app.review;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * 极简艾宾浩斯复习日历纯算法层（无 Android 依赖，便于单元测试）。
 *
 * 定位：仅按自然日计算“今天该回看哪些日期的内容”以及“今天学的内容未来哪天复习”，
 * 不记录打卡、不打分、不制造逾期焦虑，完全契合粉笔按日期筛选与 Obsidian 模块备忘场景。
 */
public final class EbbinghausCalendar {
    private EbbinghausCalendar() {}

    /** 默认复习曲线间隔（天）。 */
    public static final int[] DEFAULT_INTERVALS = {1, 2, 4, 7, 15, 30};

    /** 默认逻辑换日小时（凌晨 4:00，照顾熬夜刷题习惯）。 */
    public static final int DEFAULT_DAY_CUTOFF_HOUR = 4;

    public static final int MIN_INTERVAL_DAYS = 1;
    public static final int MAX_INTERVAL_DAYS = 365;
    public static final int MAX_INTERVAL_COUNT = 16;

    /** 预设复习曲线方案。 */
    public static final class CurvePreset {
        public final String name;
        public final String desc;
        public final int[] intervals;

        public CurvePreset(String name, String desc, int[] intervals) {
            this.name = name;
            this.desc = desc;
            this.intervals = intervals;
        }
    }

    public static final CurvePreset[] PRESETS = {
            new CurvePreset("经典稳固（推荐）", "1 · 2 · 4 · 7 · 15 · 30 天", new int[]{1, 2, 4, 7, 15, 30}),
            new CurvePreset("考前冲刺", "1 · 2 · 4 · 7 · 12 · 21 天", new int[]{1, 2, 4, 7, 12, 21}),
            new CurvePreset("精简 4 轮", "1 · 3 · 7 · 15 天", new int[]{1, 3, 7, 15}),
            new CurvePreset("长线加固", "1 · 2 · 4 · 7 · 15 · 30 · 60 天", new int[]{1, 2, 4, 7, 15, 30, 60})
    };

    /** 单条复习日期结果（适用于“今日往回看”和“未来正向预览”）。 */
    public static final class ReviewDateEntry {
        public final int roundIndex;        // 第几次复习（1 起）
        public final int offsetDays;        // 间隔天数（始终为正整数）
        public final String dateKey;        // yyyy-MM-dd
        public final int year;
        public final int month;             // 1-12
        public final int day;               // 1-31
        public final String shortSlash;     // 如 12/18
        public final String monthDayCn;     // 如 12月18日
        public final String weekdayCn;      // 如 周五
        public final boolean beforeStart;   // 是否早于备考起始日

        public ReviewDateEntry(int roundIndex, int offsetDays, String dateKey,
                               int year, int month, int day,
                               String shortSlash, String monthDayCn, String weekdayCn,
                               boolean beforeStart) {
            this.roundIndex = roundIndex;
            this.offsetDays = offsetDays;
            this.dateKey = dateKey;
            this.year = year;
            this.month = month;
            this.day = day;
            this.shortSlash = shortSlash;
            this.monthDayCn = monthDayCn;
            this.weekdayCn = weekdayCn;
            this.beforeStart = beforeStart;
        }
    }

    private static final String[] WEEKDAYS_CN = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};

    /** 计算给定时间戳对应的逻辑学习日（yyyy-MM-dd）；若当前小时小于换日小时，则归入前一天。 */
    public static String todayKey(long nowMs, int dayCutoffHour) {
        int cutoff = Math.max(0, Math.min(12, dayCutoffHour));
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(nowMs);
        if (cutoff > 0 && c.get(Calendar.HOUR_OF_DAY) < cutoff) {
            c.add(Calendar.DAY_OF_YEAR, -1);
        }
        return formatDateKey(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    public static String formatDateKey(int year, int month, int day) {
        return String.format(Locale.US, "%04d-%02d-%02d", year, month, day);
    }

    /** 校验 yyyy-MM-dd 日期键合法性（严格校验月日范围，避免 2026-02-31 之类无效值）。 */
    public static boolean isValidDateKey(String key) {
        return parseDateKey(key) != null;
    }

    /** 解析 yyyy-MM-dd 为 [year, month(1-12), day(1-31)]；非法返回 null。 */
    public static int[] parseDateKey(String key) {
        if (key == null) return null;
        String s = key.trim();
        if (s.length() != 10 || s.charAt(4) != '-' || s.charAt(7) != '-') return null;
        try {
            int y = Integer.parseInt(s.substring(0, 4));
            int m = Integer.parseInt(s.substring(5, 7));
            int d = Integer.parseInt(s.substring(8, 10));
            if (y < 1970 || y > 2100 || m < 1 || m > 12 || d < 1 || d > 31) return null;
            Calendar c = Calendar.getInstance();
            c.setLenient(false);
            c.clear();
            c.set(y, m - 1, d, 0, 0, 0);
            int cy = c.get(Calendar.YEAR);
            int cm = c.get(Calendar.MONTH) + 1;
            int cd = c.get(Calendar.DAY_OF_MONTH);
            if (cy != y || cm != m || cd != d) return null;
            return new int[]{y, m, d};
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 对日期键进行自然日偏移（deltaDays 可正可负）。 */
    public static String shiftDate(String dateKey, int deltaDays) {
        int[] ymd = parseDateKey(dateKey);
        if (ymd == null) return dateKey;
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(ymd[0], ymd[1] - 1, ymd[2], 12, 0, 0);
        c.add(Calendar.DAY_OF_YEAR, deltaDays);
        return formatDateKey(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /** 计算两个合法日期键相差天数（b - a）。 */
    public static int daysBetween(String aKey, String bKey) {
        int[] a = parseDateKey(aKey);
        int[] b = parseDateKey(bKey);
        if (a == null || b == null) return 0;
        Calendar ca = Calendar.getInstance();
        ca.clear();
        ca.set(a[0], a[1] - 1, a[2], 12, 0, 0);
        Calendar cb = Calendar.getInstance();
        cb.clear();
        cb.set(b[0], b[1] - 1, b[2], 12, 0, 0);
        long diff = cb.getTimeInMillis() - ca.getTimeInMillis();
        return (int) Math.round(diff / 86400000.0);
    }

    /** 清洗间隔天数数组：限定 [1, 365]、去重、升序、限制上限；为空时回退默认值。 */
    public static int[] sanitizeIntervals(int[] raw) {
        if (raw == null || raw.length == 0) {
            return Arrays.copyOf(DEFAULT_INTERVALS, DEFAULT_INTERVALS.length);
        }
        TreeSet<Integer> set = new TreeSet<>();
        for (int v : raw) {
            if (v >= MIN_INTERVAL_DAYS && v <= MAX_INTERVAL_DAYS) {
                set.add(v);
                if (set.size() >= MAX_INTERVAL_COUNT) break;
            }
        }
        if (set.isEmpty()) {
            return Arrays.copyOf(DEFAULT_INTERVALS, DEFAULT_INTERVALS.length);
        }
        int[] out = new int[set.size()];
        int i = 0;
        for (Integer v : set) out[i++] = v;
        return out;
    }

    /** 从用户输入字符串解析间隔天数（支持中英文逗号、顿号、空格、斜杠、点号分隔）；完全无效返回 null。 */
    public static int[] parseIntervalsStrict(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String[] parts = raw.trim().split("[,，、\\s/·;；]+");
        TreeSet<Integer> set = new TreeSet<>();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            try {
                int v = Integer.parseInt(p);
                if (v < MIN_INTERVAL_DAYS || v > MAX_INTERVAL_DAYS) return null;
                set.add(v);
                if (set.size() > MAX_INTERVAL_COUNT) return null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (set.isEmpty()) return null;
        int[] out = new int[set.size()];
        int i = 0;
        for (Integer v : set) out[i++] = v;
        return out;
    }

    public static String formatIntervals(int[] intervals, String sep) {
        int[] safe = sanitizeIntervals(intervals);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < safe.length; i++) {
            if (i > 0) sb.append(sep);
            sb.append(safe[i]);
        }
        return sb.toString();
    }

    /**
     * 反推模式（核心）：计算在 anchorDateKey 这一天，应该回看过去哪几个日期的笔记。
     *
     * @param anchorDateKey      基准日（通常为今天 yyyy-MM-dd）
     * @param intervals          复习间隔天数数组（如 1, 2, 4, 7, 15, 30）
     * @param startDateKey       可选备考起始日（为空表示不限制）
     * @param includeBeforeStart 是否保留早于起始日的条目（false 时直接过滤）
     */
    public static List<ReviewDateEntry> computeReviewDates(String anchorDateKey, int[] intervals,
                                                           String startDateKey, boolean includeBeforeStart) {
        int[] anchor = parseDateKey(anchorDateKey);
        if (anchor == null) return Collections.emptyList();
        int[] safe = sanitizeIntervals(intervals);
        String validStart = isValidDateKey(startDateKey) ? startDateKey.trim() : "";

        List<ReviewDateEntry> list = new ArrayList<>(safe.length);
        for (int i = 0; i < safe.length; i++) {
            int offset = safe[i];
            String targetKey = shiftDate(anchorDateKey, -offset);
            boolean before = !validStart.isEmpty() && targetKey.compareTo(validStart) < 0;
            if (before && !includeBeforeStart) continue;
            list.add(buildEntry(i + 1, offset, targetKey, before));
        }
        return list;
    }

    /**
     * 正向预览模式：计算在 anchorDateKey 这天学习的内容，未来哪几天需要复习。
     */
    public static List<ReviewDateEntry> computeFutureDates(String anchorDateKey, int[] intervals) {
        int[] anchor = parseDateKey(anchorDateKey);
        if (anchor == null) return Collections.emptyList();
        int[] safe = sanitizeIntervals(intervals);
        List<ReviewDateEntry> list = new ArrayList<>(safe.length);
        for (int i = 0; i < safe.length; i++) {
            int offset = safe[i];
            String targetKey = shiftDate(anchorDateKey, offset);
            list.add(buildEntry(i + 1, offset, targetKey, false));
        }
        return list;
    }

    private static ReviewDateEntry buildEntry(int roundIndex, int offsetDays, String dateKey, boolean beforeStart) {
        int[] ymd = parseDateKey(dateKey);
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(ymd[0], ymd[1] - 1, ymd[2], 12, 0, 0);
        String weekday = WEEKDAYS_CN[c.get(Calendar.DAY_OF_WEEK) - 1];
        String shortSlash = String.format(Locale.US, "%02d/%02d", ymd[1], ymd[2]);
        String monthDayCn = ymd[1] + "月" + ymd[2] + "日";
        return new ReviewDateEntry(roundIndex, offsetDays, dateKey,
                ymd[0], ymd[1], ymd[2], shortSlash, monthDayCn, weekday, beforeStart);
    }

    /** 如 2026年12月19日 周六 */
    public static String formatFullCn(String dateKey) {
        int[] ymd = parseDateKey(dateKey);
        if (ymd == null) return dateKey == null ? "" : dateKey;
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(ymd[0], ymd[1] - 1, ymd[2], 12, 0, 0);
        String weekday = WEEKDAYS_CN[c.get(Calendar.DAY_OF_WEEK) - 1];
        return ymd[0] + "年" + ymd[1] + "月" + ymd[2] + "日 " + weekday;
    }

    /** 如 12月19日 周六 */
    public static String formatMonthDayWeekCn(String dateKey) {
        int[] ymd = parseDateKey(dateKey);
        if (ymd == null) return dateKey == null ? "" : dateKey;
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(ymd[0], ymd[1] - 1, ymd[2], 12, 0, 0);
        String weekday = WEEKDAYS_CN[c.get(Calendar.DAY_OF_WEEK) - 1];
        return ymd[1] + "月" + ymd[2] + "日 " + weekday;
    }

    /** 如 12/18 · 12/17 · 12/15 · 12/12 · 12/04 · 11/19 */
    public static String formatSummaryLine(List<ReviewDateEntry> entries, String sep) {
        if (entries == null || entries.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(entries.get(i).shortSlash);
        }
        return sb.toString();
    }

    /** 计算下一次每日提醒的触发时间戳（毫秒）；若今天目标时间已过，则排到明天。 */
    public static long computeNextTriggerMillis(long nowMs, int hour, int minute) {
        int safeH = Math.max(0, Math.min(23, hour));
        int safeM = Math.max(0, Math.min(59, minute));
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(nowMs);
        target.set(Calendar.HOUR_OF_DAY, safeH);
        target.set(Calendar.MINUTE, safeM);
        target.set(Calendar.SECOND, 0);
        target.set(Calendar.MILLISECOND, 0);
        if (target.getTimeInMillis() <= nowMs + 5000L) {
            target.add(Calendar.DAY_OF_YEAR, 1);
        }
        return target.getTimeInMillis();
    }

    public static String formatTimeHm(int hour, int minute) {
        return String.format(Locale.US, "%02d:%02d",
                Math.max(0, Math.min(23, hour)), Math.max(0, Math.min(59, minute)));
    }
}

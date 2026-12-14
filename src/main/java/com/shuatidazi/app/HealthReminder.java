package com.shuatidazi.app;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 久坐 / 健康护脊提醒。
 *
 * 设计要点：
 * 1. 所有"已学时长 / 离开时长 / 休息倒计时"都由时间点（System.currentTimeMillis）差值推算，
 *    不依赖 Handler 持续运行，锁屏冻结后唤醒依然准确。
 * 2. 状态在每次迁移和心跳时写入 SharedPreferences，服务被杀重启后可恢复。
 * 3. 仅使用已有权限：无障碍服务（交互事件）+ 悬浮窗（遮罩）。屏幕开关用动态广播，无需新增权限。
 * 所有公开方法都应在主线程调用（无障碍回调 / 广播 / 点击均在主线程）。
 */
public final class HealthReminder {
    // ---- 配置 key ----
    private static final String K_ENABLED = "hr_enabled";
    private static final String K_FOCUS = "hr_focus_min";
    private static final String K_WARN = "hr_warn_min";
    private static final String K_REST = "hr_rest_min";
    private static final String K_IDLE = "hr_idle_min";
    private static final String K_SNOOZE_MIN = "hr_snooze_min";
    private static final String K_SNOOZE_MAX = "hr_snooze_max";
    private static final String K_DOCK = "hr_dock_link";
    private static final String K_ALT = "hr_posture_alt";
    private static final String K_EYE_CARE = "hr_eye_care_20";
    private static final String K_REST_SOUND = "hr_rest_end_sound";
    private static final String K_DAILY_GOAL = "hr_daily_goal_min";
    private static final String K_STRETCH = "hr_stretch_text";

    // ---- 运行状态 key ----
    private static final String S_STATE = "hr_s_state";
    private static final String S_ACC = "hr_s_acc";
    private static final String S_SEG = "hr_s_seg";
    private static final String S_ACTIVE = "hr_s_active";
    private static final String S_AWAY = "hr_s_away";
    private static final String S_EXTRA = "hr_s_extra";
    private static final String S_USED = "hr_s_used";
    private static final String S_POSTURE = "hr_s_posture";
    private static final String S_REST_END = "hr_s_rest_end";
    private static final String S_TICK = "hr_s_tick";
    private static final String S_DND_END = "hr_s_dnd_end";
    private static final String S_DND_DUR = "hr_s_dnd_dur";
    private static final String S_DND_WARN15 = "hr_s_dnd_warn15";
    private static final String S_DND_LABEL = "hr_s_dnd_label";
    private static final String S_STAT_ACC = "hr_s_stat_acc";
    private static final String S_NEXT_EYE = "hr_s_next_eye";
    private static final String S_WIDGET_DAY = "hr_widget_refresh_day";

    // ---- 专注统计 key ----
    private static final String STAT_DAY = "hr_stat_day";
    private static final String STAT_MS = "hr_stat_ms";
    private static final String STAT_ROUNDS = "hr_stat_rounds";
    private static final String STAT_HISTORY = "hr_stat_history_v1";

    private static final long EYE_CARE_INTERVAL_MS = 20L * 60000L;
    private static final int MAX_HISTORY_DAYS = 180;

    /** 每日专注统计项。 */
    public static final class DayStat {
        public final String date;
        public final long focusMs;
        public final int rounds;

        public DayStat(String date, long focusMs, int rounds) {
            this.date = date;
            this.focusMs = Math.max(0L, focusMs);
            this.rounds = Math.max(0, rounds);
        }
    }

    /** 日常专注场景预设。 */
    public static final class FocusPreset {
        public final String name;
        public final String desc;
        public final int focusMin, warnMin, restMin, idleMin, snoozeMin, snoozeMax;

        public FocusPreset(String name, String desc, int focusMin, int warnMin, int restMin,
                           int idleMin, int snoozeMin, int snoozeMax) {
            this.name = name;
            this.desc = desc;
            this.focusMin = focusMin;
            this.warnMin = warnMin;
            this.restMin = restMin;
            this.idleMin = idleMin;
            this.snoozeMin = snoozeMin;
            this.snoozeMax = snoozeMax;
        }
    }

    /** 模考免打扰场景预设。 */
    public static final class ExamDndPreset {
        public final String name;
        public final int minutes;

        public ExamDndPreset(String name, int minutes) {
            this.name = name;
            this.minutes = minutes;
        }
    }

    public static final FocusPreset[] FOCUS_PRESETS = {
            new FocusPreset("日常刷题", "35+5 分钟", 35, 3, 5, 10, 5, 2),
            new FocusPreset("背诵冲刺", "25+5 分钟", 25, 2, 5, 8, 3, 2),
            new FocusPreset("深度刷卷", "50+10 分钟", 50, 5, 10, 12, 5, 2)
    };

    public static final ExamDndPreset[] EXAM_DND_PRESETS = {
            new ExamDndPreset("考公行测", 120),
            new ExamDndPreset("考公申论", 150),
            new ExamDndPreset("军队文职", 120),
            new ExamDndPreset("医师单元", 120),
            new ExamDndPreset("四六级", 125),
            new ExamDndPreset("医师技能", 15),
            new ExamDndPreset("短时模考", 60)
    };

    private static final long EXAM_WARN_15M_MS = 15L * 60000L;

    private static final int ST_LEARNING = 0;
    private static final int ST_AWAY = 1;
    private static final int ST_PROMPT = 2;
    private static final int ST_RESTING = 3;
    private static final int ST_DND = 4;
    private static final int ST_LEISURE = 5;

    public static final String DEFAULT_STRETCH =
            "1. 离开座位走动、远眺放松眼睛\n2. 拇指顶风池转眼\n3. 麦肯基收下巴\n4. 坐姿神经滑动术\n5. 站姿叉腰微后仰";

    public static class Config {
        public boolean enabled;
        public int focusMin, warnMin, restMin, idleMin, snoozeMin, snoozeMax;
        public int dailyGoalMin;
        public boolean dockLink, postureAlt, eyeCare20, restEndSound;
        public String stretch;

        long focusMs() { return focusMin * 60000L; }
        long warnMs() { return warnMin * 60000L; }
        long restMs() { return restMin * 60000L; }
        long idleMs() { return idleMin * 60000L; }
        long snoozeMs() { return snoozeMin * 60000L; }
    }

    /** 出厂默认配置（「一键复位」使用；默认关闭提醒）。 */
    public static Config defaultConfig() {
        Config c = new Config();
        c.enabled = false;
        c.focusMin = 35;
        c.warnMin = 3;
        c.restMin = 5;
        c.idleMin = 10;
        c.snoozeMin = 5;
        c.snoozeMax = 2;
        c.dailyGoalMin = 300;
        c.dockLink = true;
        c.postureAlt = false;
        c.eyeCare20 = false;
        c.restEndSound = false;
        c.stretch = DEFAULT_STRETCH;
        return c;
    }

    public static Config loadConfig(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        Config d = defaultConfig();
        Config c = new Config();
        c.enabled = sp.getBoolean(K_ENABLED, d.enabled);
        c.focusMin = Math.max(1, sp.getInt(K_FOCUS, d.focusMin));
        c.warnMin = Math.max(0, sp.getInt(K_WARN, d.warnMin));
        c.restMin = Math.max(1, sp.getInt(K_REST, d.restMin));
        c.idleMin = Math.max(0, sp.getInt(K_IDLE, d.idleMin));
        c.snoozeMin = Math.max(1, sp.getInt(K_SNOOZE_MIN, d.snoozeMin));
        c.snoozeMax = Math.max(0, sp.getInt(K_SNOOZE_MAX, d.snoozeMax));
        c.dailyGoalMin = Math.max(0, sp.getInt(K_DAILY_GOAL, d.dailyGoalMin));
        c.dockLink = sp.getBoolean(K_DOCK, d.dockLink);
        c.postureAlt = sp.getBoolean(K_ALT, d.postureAlt);
        c.eyeCare20 = sp.getBoolean(K_EYE_CARE, d.eyeCare20);
        c.restEndSound = sp.getBoolean(K_REST_SOUND, d.restEndSound);
        c.stretch = sp.getString(K_STRETCH, d.stretch);
        return c;
    }

    public static int getDailyGoalMin(Context ctx) {
        if (ctx == null) return 300;
        return Math.max(0, ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .getInt(K_DAILY_GOAL, 300));
    }

    public static void saveConfig(Context ctx, Config c) {
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(K_ENABLED, c.enabled)
                .putInt(K_FOCUS, c.focusMin)
                .putInt(K_WARN, c.warnMin)
                .putInt(K_REST, c.restMin)
                .putInt(K_IDLE, c.idleMin)
                .putInt(K_SNOOZE_MIN, c.snoozeMin)
                .putInt(K_SNOOZE_MAX, c.snoozeMax)
                .putInt(K_DAILY_GOAL, Math.max(0, c.dailyGoalMin))
                .putBoolean(K_DOCK, c.dockLink)
                .putBoolean(K_ALT, c.postureAlt)
                .putBoolean(K_EYE_CARE, c.eyeCare20)
                .putBoolean(K_REST_SOUND, c.restEndSound)
                .putString(K_STRETCH, c.stretch == null ? "" : c.stretch)
                .apply();
        LocalDataStore.saveAsync(ctx);
        onConfigChanged(ctx);
    }

    // ---- 运行时字段（主线程访问） ----
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static Context app;
    private static boolean started = false;
    private static Config cfg;
    private static BroadcastReceiver receiver;

    private static int state = ST_LEARNING;
    private static long accMs = 0;        // 已结算的学习时长
    private static long segStart = 0;     // 当前累加段起点
    private static long lastActive = 0;   // 最后一次操作
    private static long awayStart = 0;    // 离开开始时间
    private static long extraMs = 0;      // 推迟累计延长
    private static int snoozeUsed = 0;
    private static int posture = 0;       // 0 坐姿 1 站姿
    private static long restEnd = 0;
    private static long dndEnd = 0;
    private static long dndDurationMs = 0;
    private static boolean dnd15WarnFired = false;
    private static String dndLabel = "模考免打扰";
    private static long statAccountedAccMs = 0;
    private static long nextEyeAtMs = EYE_CARE_INTERVAL_MS;
    private static long lastHistoryBackupAt = 0;

    private static WindowManager overlayWm;
    private static View overlayView;
    private static TextView restCountdownTv;

    private static final Runnable tickRunnable = HealthReminder::tick;
    private static final Runnable wakeRetryRunnable = HealthReminder::onWake;
    private static boolean tickScheduled = false;

    private static void cancelTick() {
        handler.removeCallbacks(tickRunnable);
        tickScheduled = false;
    }

    private static void scheduleTick(long delayMs) {
        handler.removeCallbacks(tickRunnable);
        tickScheduled = true;
        handler.postDelayed(tickRunnable, Math.max(250, delayMs));
    }

    private static long now() { return System.currentTimeMillis(); }

    // ================= 生命周期 =================

    public static void start(Context ctx) {
        if (ctx == null) return;
        app = UiKit.themedOverlayContext(ctx);
        cfg = loadConfig(app);
        if (!started) {
            started = true;
            loadState();
            registerReceiver();
            recoverAfterRestart();
        }
        checkWidgetDayRollover();
        applyConfig();
    }

    /** 亮屏或启动时检查是否跨零点，若跨天立即刷新所有倒数日桌面小部件（零耗电）。 */
    private static void checkWidgetDayRollover() {
        if (app == null) return;
        try {
            String today = todayKey();
            SharedPreferences sp = prefs();
            String last = sp.getString(S_WIDGET_DAY, "");
            if (!today.equals(last)) {
                sp.edit().putString(S_WIDGET_DAY, today).apply();
                CountdownWidgetProvider.refreshAll(app);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void stop() {
        cancelTick();
        handler.removeCallbacks(wakeRetryRunnable);
        if (started && app != null && receiver != null) {
            try { app.unregisterReceiver(receiver); } catch (Throwable ignored) { }
        }
        receiver = null;
        removeOverlay();
        PhraseDockManager.updateHealth(null, 0, null, -1f);
        started = false;
    }

    public static void onConfigChanged(Context ctx) {
        if (!started) return;
        cfg = loadConfig(ctx);
        applyConfig();
    }

    private static void applyConfig() {
        cancelTick();
        if (!cfg.enabled) {
            state = ST_LEARNING; accMs = 0; segStart = 0; lastActive = 0;
            awayStart = 0; extraMs = 0; snoozeUsed = 0; restEnd = 0;
            dndEnd = 0; dndDurationMs = 0; dnd15WarnFired = false; dndLabel = "模考免打扰"; statAccountedAccMs = 0;
            nextEyeAtMs = EYE_CARE_INTERVAL_MS;
            persist();
            removeOverlay();
            PhraseDockManager.updateHealth(null, 0, null, -1f);
            return;
        }
        // 重新启用时若处于休闲模式，保持暂停计时与提醒，仅刷新悬浮球角标
        if (state == ST_LEISURE) {
            removeOverlay();
            refreshDock();
            return;
        }
        // 重新启用时若处于无意义的旧状态，从当前时间重新开始
        long t = now();
        if (state == ST_AWAY && awayStart == 0) awayStart = t;
        if (state == ST_LEARNING && segStart == 0) { segStart = t; lastActive = t; }
        if (nextEyeAtMs <= 0) nextEyeAtMs = EYE_CARE_INTERVAL_MS;
        long curEl = elapsed(t);
        if (cfg.eyeCare20 && nextEyeAtMs <= curEl) {
            nextEyeAtMs = ((curEl / EYE_CARE_INTERVAL_MS) + 1L) * EYE_CARE_INTERVAL_MS;
        }
        if (isScreenOn()) {
            if (state == ST_PROMPT && overlayView == null) showOverlay(false);
            if (state == ST_RESTING && overlayView == null) showOverlay(true);
            tick();
        } else {
            refreshDock();
        }
    }

    // ================= 状态持久化 =================

    private static SharedPreferences prefs() {
        return app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    private static void loadState() {
        SharedPreferences sp = prefs();
        state = sp.getInt(S_STATE, ST_LEARNING);
        accMs = sp.getLong(S_ACC, 0);
        segStart = sp.getLong(S_SEG, 0);
        lastActive = sp.getLong(S_ACTIVE, 0);
        awayStart = sp.getLong(S_AWAY, 0);
        extraMs = sp.getLong(S_EXTRA, 0);
        snoozeUsed = sp.getInt(S_USED, 0);
        posture = sp.getInt(S_POSTURE, 0);
        restEnd = sp.getLong(S_REST_END, 0);
        dndEnd = sp.getLong(S_DND_END, 0);
        dndDurationMs = sp.getLong(S_DND_DUR, 0);
        dnd15WarnFired = sp.getBoolean(S_DND_WARN15, false);
        dndLabel = sp.getString(S_DND_LABEL, "模考免打扰");
        statAccountedAccMs = sp.getLong(S_STAT_ACC, 0);
        nextEyeAtMs = Math.max(EYE_CARE_INTERVAL_MS, sp.getLong(S_NEXT_EYE, EYE_CARE_INTERVAL_MS));
    }

    private static void persist() {
        flushAccToTodayStats(false);
        prefs().edit()
                .putInt(S_STATE, state)
                .putLong(S_ACC, accMs)
                .putLong(S_SEG, segStart)
                .putLong(S_ACTIVE, lastActive)
                .putLong(S_AWAY, awayStart)
                .putLong(S_EXTRA, extraMs)
                .putInt(S_USED, snoozeUsed)
                .putInt(S_POSTURE, posture)
                .putLong(S_REST_END, restEnd)
                .putLong(S_DND_END, dndEnd)
                .putLong(S_DND_DUR, dndDurationMs)
                .putBoolean(S_DND_WARN15, dnd15WarnFired)
                .putString(S_DND_LABEL, dndLabel == null ? "模考免打扰" : dndLabel)
                .putLong(S_STAT_ACC, statAccountedAccMs)
                .putLong(S_NEXT_EYE, nextEyeAtMs)
                .putLong(S_TICK, now())
                .apply();
    }

    private static String dateKey(Calendar c) {
        return String.format(Locale.US, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private static String todayKey() {
        return dateKey(Calendar.getInstance());
    }

    /** 读取按天持久化的专注历史（key 为 yyyy-MM-dd）。 */
    public static TreeMap<String, DayStat> loadFocusHistoryMap(Context ctx) {
        TreeMap<String, DayStat> map = new TreeMap<>();
        if (ctx == null) return map;
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(STAT_HISTORY, "");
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
                        map.put(day, new DayStat(day, ms, r));
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        // 兼容旧版单日统计：若 STAT_DAY 有更新数据，自动合并进历史表
        String savedDay = sp.getString(STAT_DAY, "");
        if (savedDay != null && savedDay.length() == 10) {
            long ms = Math.max(0L, Math.min(24L * 3600000L, sp.getLong(STAT_MS, 0L)));
            int r = Math.max(0, sp.getInt(STAT_ROUNDS, 0));
            if (ms > 0L || r > 0) {
                DayStat existing = map.get(savedDay);
                if (existing == null || ms > existing.focusMs || r > existing.rounds) {
                    map.put(savedDay, new DayStat(
                            savedDay,
                            existing == null ? ms : Math.max(existing.focusMs, ms),
                            existing == null ? r : Math.max(existing.rounds, r)));
                }
            }
        }
        return map;
    }

    private static void saveFocusHistoryMap(SharedPreferences sp, TreeMap<String, DayStat> map) {
        while (map.size() > MAX_HISTORY_DAYS) {
            map.pollFirstEntry();
        }
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, DayStat> e : map.entrySet()) {
            DayStat st = e.getValue();
            if (st == null || (st.focusMs <= 0L && st.rounds <= 0)) continue;
            try {
                JSONObject item = new JSONObject();
                item.put("ms", st.focusMs);
                item.put("r", st.rounds);
                obj.put(e.getKey(), item);
            } catch (Throwable ignored) {
            }
        }
        sp.edit().putString(STAT_HISTORY, obj.toString()).apply();
    }

    /** 从本地备份恢复时合并专注历史（按日期取较大值，避免覆盖已有记录）。 */
    public static void mergeFocusHistory(Context ctx, Map<String, DayStat> incoming) {
        if (ctx == null || incoming == null || incoming.isEmpty()) return;
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        TreeMap<String, DayStat> map = loadFocusHistoryMap(ctx);
        boolean changed = false;
        for (Map.Entry<String, DayStat> e : incoming.entrySet()) {
            String day = e.getKey();
            DayStat in = e.getValue();
            if (day == null || day.length() != 10 || in == null) continue;
            DayStat cur = map.get(day);
            long mergedMs = cur == null ? in.focusMs : Math.max(cur.focusMs, in.focusMs);
            int mergedR = cur == null ? in.rounds : Math.max(cur.rounds, in.rounds);
            if (cur == null || mergedMs != cur.focusMs || mergedR != cur.rounds) {
                map.put(day, new DayStat(day, mergedMs, mergedR));
                changed = true;
            }
        }
        if (changed) {
            saveFocusHistoryMap(sp, map);
            String today = todayKey();
            DayStat todayStat = map.get(today);
            if (todayStat != null) {
                sp.edit()
                        .putString(STAT_DAY, today)
                        .putLong(STAT_MS, todayStat.focusMs)
                        .putInt(STAT_ROUNDS, todayStat.rounds)
                        .apply();
            }
        }
    }

    /** 获取最近 N 天（含今日，按时间升序）的每日专注统计，今日包含当前进行中时长。 */
    public static List<DayStat> getRecentDayStats(Context ctx, int days) {
        int n = Math.max(1, Math.min(MAX_HISTORY_DAYS, days));
        TreeMap<String, DayStat> map = loadFocusHistoryMap(ctx);
        String today = todayKey();
        long liveTodayMs = getTodayFocusMs(ctx);
        int liveTodayRounds = getTodayRounds(ctx);
        DayStat curToday = map.get(today);
        if (liveTodayMs > 0L || liveTodayRounds > 0) {
            map.put(today, new DayStat(
                    today,
                    curToday == null ? liveTodayMs : Math.max(curToday.focusMs, liveTodayMs),
                    curToday == null ? liveTodayRounds : Math.max(curToday.rounds, liveTodayRounds)));
        }

        List<DayStat> result = new ArrayList<>(n);
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, -(n - 1));
        for (int i = 0; i < n; i++) {
            String k = dateKey(cal);
            DayStat st = map.get(k);
            result.add(st != null ? st : new DayStat(k, 0L, 0));
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return result;
    }

    /** 连续专注打卡天数（从今日或昨日往前连续有专注记录的天数）。 */
    public static int getStreakDays(Context ctx) {
        TreeMap<String, DayStat> map = loadFocusHistoryMap(ctx);
        String today = todayKey();
        long liveTodayMs = getTodayFocusMs(ctx);
        if (liveTodayMs > 0L) {
            DayStat cur = map.get(today);
            map.put(today, new DayStat(today, cur == null ? liveTodayMs : Math.max(cur.focusMs, liveTodayMs),
                    cur == null ? getTodayRounds(ctx) : cur.rounds));
        }
        Calendar cal = Calendar.getInstance();
        DayStat todayStat = map.get(dateKey(cal));
        if (todayStat == null || todayStat.focusMs < 60000L) {
            // 今日尚未专注满1分钟，从昨日开始算连续天数
            cal.add(Calendar.DAY_OF_YEAR, -1);
        }
        int streak = 0;
        for (int i = 0; i < MAX_HISTORY_DAYS; i++) {
            DayStat st = map.get(dateKey(cal));
            if (st != null && st.focusMs >= 60000L) {
                streak++;
                cal.add(Calendar.DAY_OF_YEAR, -1);
            } else {
                break;
            }
        }
        return streak;
    }

    private static void flushAccToTodayStats(boolean addRound) {
        if (app == null) return;
        long delta = Math.max(0L, accMs - statAccountedAccMs);
        if (delta <= 0L && !addRound) return;
        SharedPreferences sp = prefs();
        String today = todayKey();
        TreeMap<String, DayStat> history = loadFocusHistoryMap(app);
        DayStat existing = history.get(today);
        long dayMs = existing != null ? existing.focusMs
                : (today.equals(sp.getString(STAT_DAY, "")) ? sp.getLong(STAT_MS, 0L) : 0L);
        int dayRounds = existing != null ? existing.rounds
                : (today.equals(sp.getString(STAT_DAY, "")) ? sp.getInt(STAT_ROUNDS, 0) : 0);
        dayMs = Math.min(24L * 3600000L, dayMs + delta);
        if (addRound) dayRounds++;
        statAccountedAccMs = accMs;
        history.put(today, new DayStat(today, dayMs, dayRounds));
        saveFocusHistoryMap(sp, history);
        sp.edit()
                .putString(STAT_DAY, today)
                .putLong(STAT_MS, dayMs)
                .putInt(STAT_ROUNDS, dayRounds)
                .putLong(S_STAT_ACC, statAccountedAccMs)
                .apply();
        long t = now();
        if (addRound || t - lastHistoryBackupAt >= 120000L) {
            lastHistoryBackupAt = t;
            LocalDataStore.saveAsync(app);
        }
    }

    /** 今日累计专注毫秒数（含当前进行中时段）。 */
    public static long getTodayFocusMs(Context ctx) {
        if (ctx == null) return 0L;
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        String today = todayKey();
        long base = today.equals(sp.getString(STAT_DAY, "")) ? sp.getLong(STAT_MS, 0L) : 0L;
        if (started && cfg != null && cfg.enabled) {
            long live = Math.max(0L, accMs - statAccountedAccMs);
            if (state == ST_LEARNING && segStart > 0) {
                live += Math.max(0L, now() - segStart);
            }
            return Math.min(24L * 3600000L, base + live);
        }
        return base;
    }

    /** 今日已完成专注轮次。 */
    public static int getTodayRounds(Context ctx) {
        if (ctx == null) return 0;
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        return todayKey().equals(sp.getString(STAT_DAY, "")) ? sp.getInt(STAT_ROUNDS, 0) : 0;
    }

    public static String formatDurationShort(long ms) {
        long totalMin = Math.max(0L, ms / 60000L);
        long hours = totalMin / 60L;
        long mins = totalMin % 60L;
        if (hours > 0) {
            return hours + "小时" + mins + "分钟";
        }
        return mins + "分钟";
    }

    /** 服务/进程被杀后恢复：把"失联期间"当作离开。 */
    private static void recoverAfterRestart() {
        long t = now();
        long lastTick = prefs().getLong(S_TICK, 0);
        if (lastTick == 0 || !cfg.enabled || (state == ST_LEARNING && segStart == 0)) {
            segStart = t; lastActive = t; state = ST_LEARNING;
            return;
        }
        if (state == ST_LEISURE) {
            return;
        }
        if (state == ST_LEARNING) {
            long end = Math.min(lastTick, t);
            if (end > segStart) accMs += end - segStart;
            state = ST_AWAY;
            awayStart = end;
        } else if ((state == ST_PROMPT) && awayStart == 0) {
            awayStart = lastTick;
        }
        if (isScreenOn() && !isLocked()) onWake();
        persist();
    }

    // ================= 外部事件入口 =================

    /** 屏幕/键盘/触摸交互（由无障碍服务转发）。 */
    public static void onInteraction() {
        if (!started || cfg == null || !cfg.enabled) return;
        if (state == ST_LEISURE) return;
        long t = now();
        if (state == ST_DND) {
            if (isScreenOn()) {
                if (t >= dndEnd) finishDnd(t);
                else if (!tickScheduled) tick();
            }
            return;
        }
        if (state == ST_RESTING) {
            if (isScreenOn()) {
                if (t >= restEnd) completeRest(t);
                else {
                    if (overlayView == null) showOverlay(true);
                    if (!tickScheduled) tick();
                }
            }
            return;
        }
        if (state == ST_PROMPT) {
            if (isScreenOn() && !isLocked()) {
                if (overlayView == null) showOverlay(false);
                if (!tickScheduled) tick();
            }
            return;
        }
        if (state == ST_LEARNING) {
            settleIdle(t);
            if (state == ST_LEARNING) {
                lastActive = t;
                if (!tickScheduled && isScreenOn()) tick();
                return;
            }
        }
        if (state == ST_AWAY && isScreenOn() && !isLocked()) {
            resumeFromAway(t);
        }
    }

    private static void onScreenOff() {
        if (!started || cfg == null || !cfg.enabled) return;
        long t = now();
        cancelTick();
        handler.removeCallbacks(wakeRetryRunnable);
        if (state == ST_LEISURE) {
            persist();
            return;
        }
        if (state == ST_LEARNING) {
            settleIdle(t);
            if (state == ST_LEARNING) {
                accMs += Math.max(0, t - segStart);
                state = ST_AWAY;
                awayStart = t;
            }
        } else if (state == ST_PROMPT) {
            awayStart = t;
        }
        persist();
    }

    /** 亮屏 / 解锁。 */
    private static void onWake() {
        checkWidgetDayRollover();
        if (!started || cfg == null || !cfg.enabled) return;
        if (!isScreenOn()) return;
        if (state == ST_LEISURE) {
            refreshDock();
            return;
        }
        long t = now();
        if (state == ST_DND) {
            if (t >= dndEnd) {
                finishDnd(t);
            } else {
                cancelTick();
                tick();
            }
            return;
        }
        if (state == ST_RESTING) {
            // 休息中亮屏即恢复倒计时刷新，不因锁屏状态延迟导致倒计时冻结
            if (t >= restEnd) {
                completeRest(t);
            } else {
                if (overlayView == null) showOverlay(true);
                updateRestCountdown(t);
            }
            cancelTick();
            tick();
            return;
        }
        if (isLocked()) {
            // 部分设备在解锁瞬间 KeyguardManager 状态更新略有延迟，补一次延迟检查兜底
            handler.removeCallbacks(wakeRetryRunnable);
            handler.postDelayed(wakeRetryRunnable, 600);
            return;
        }
        handler.removeCallbacks(wakeRetryRunnable);
        switch (state) {
            case ST_AWAY:
                resumeFromAway(t);
                break;
            case ST_PROMPT:
                if (awayStart > 0 && t - awayStart >= cfg.restMs()) {
                    completeRest(t);
                } else {
                    awayStart = 0;
                    if (overlayView == null) showOverlay(false);
                    persist();
                }
                break;
            default:
                // 学习中（极少见：亮屏事件重复），保持
                lastActive = t;
                break;
        }
        cancelTick();
        tick();
    }

    // ================= 核心状态机 =================

    /** 情况 B：亮屏无操作达到阈值 → 暂停并回溯到最后一次操作时刻。 */
    private static void settleIdle(long t) {
        if (state != ST_LEARNING || cfg.idleMs() <= 0) return;
        if (t - lastActive >= cfg.idleMs()) {
            accMs += Math.max(0, lastActive - segStart);
            state = ST_AWAY;
            awayStart = lastActive;
            persist();
        }
    }

    private static void resumeFromAway(long t) {
        long away = t - awayStart;
        if (away >= cfg.restMs()) {
            completeRest(t);
        } else {
            state = ST_LEARNING;
            segStart = t;
            lastActive = t;
            awayStart = 0;
            persist();
        }
        cancelTick();
        tick();
    }

    /** 完成有效休息：清零 / 重置推迟 / 交替姿势 / 开始新一轮 / 可选轻提示音与震动。 */
    private static void completeRest(long t) {
        boolean hadRound = accMs > 0;
        flushAccToTodayStats(hadRound);
        if (cfg.postureAlt && hadRound) posture = 1 - posture;
        startNewRound(t);
        if (cfg != null && cfg.restEndSound) {
            playGentleChime();
        }
        Toast.makeText(app, doneMessage(), Toast.LENGTH_LONG).show();
    }

    private static void finishDnd(long t) {
        String endedLabel = (dndLabel == null || dndLabel.isEmpty()) ? "模考倒计时" : dndLabel;
        dndEnd = 0;
        dndDurationMs = 0;
        dnd15WarnFired = false;
        dndLabel = "模考免打扰";
        startNewRound(t);
        if (cfg != null && cfg.restEndSound) {
            playGentleChime();
        }
        Toast.makeText(app, "🔔「" + endedLabel + "」时间到，请注意交卷！已恢复久坐提醒", Toast.LENGTH_LONG).show();
    }

    /** 供设置页开启提示音开关时即时试听。 */
    public static void playGentleChimePreview(Context ctx) {
        if (ctx == null) return;
        playGentleChimeWithContext(ctx.getApplicationContext());
    }

    /** 轻柔提示音 + 短震动（遵守静音模式，使用原生 ToneGenerator，零依赖）。 */
    private static void playGentleChime() {
        playGentleChimeWithContext(app);
    }

    private static void playGentleChimeWithContext(Context ctx) {
        if (ctx == null) return;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            int ringer = am != null ? am.getRingerMode() : AudioManager.RINGER_MODE_NORMAL;
            if (ringer == AudioManager.RINGER_MODE_NORMAL) {
                final ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55);
                tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 260);
                handler.postDelayed(() -> {
                    try { tg.release(); } catch (Throwable ignored) {}
                }, 600L);
            }
            if (ringer != AudioManager.RINGER_MODE_SILENT) {
                Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                if (vib != null && vib.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vib.vibrate(VibrationEffect.createOneShot(180L, VibrationEffect.DEFAULT_AMPLITUDE));
                    } else {
                        //noinspection deprecation
                        vib.vibrate(180L);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void startNewRound(long t) {
        removeOverlay();
        state = ST_LEARNING;
        accMs = 0;
        statAccountedAccMs = 0;
        extraMs = 0;
        snoozeUsed = 0;
        segStart = t;
        lastActive = t;
        awayStart = 0;
        restEnd = 0;
        dndEnd = 0;
        dndDurationMs = 0;
        dnd15WarnFired = false;
        nextEyeAtMs = EYE_CARE_INTERVAL_MS;
        persist();
        refreshDock();
    }

    private static String doneMessage() {
        if (cfg.postureAlt) {
            return "休息完成，本轮建议：" + postureName(posture) + " " + cfg.focusMin + " 分钟";
        }
        return "休息完成，开始新一轮专注 " + cfg.focusMin + " 分钟";
    }

    private static String postureName(int p) { return p == 0 ? "坐姿学习" : "站立学习"; }

    private static long elapsed(long t) {
        if (state == ST_LEARNING) return accMs + Math.max(0, t - segStart);
        return accMs;
    }

    private static long target() { return cfg.focusMs() + extraMs; }

    private static void tick() {
        cancelTick();
        if (!started || cfg == null || !cfg.enabled || app == null) return;
        if (state == ST_LEISURE) {
            refreshDock();
            return;
        }
        if (!isScreenOn()) return;
        long t = now();
        long next = 15000;

        if (state == ST_LEARNING) {
            settleIdle(t);
        }
        if (state == ST_LEARNING) {
            long el = elapsed(t);
            long tg = target();
            if (el >= tg) {
                enterPrompt(t, el);
            } else {
                long toTarget = tg - el;
                next = Math.min(next, toTarget);
                long warnAt = tg - cfg.warnMs();
                if (cfg.warnMs() > 0 && el < warnAt) {
                    next = Math.min(next, warnAt - el);
                } else if (cfg.warnMs() > 0 && toTarget <= cfg.warnMs()) {
                    // 进入临近休息预警阶段：每秒刷新悬浮球倒计时与进度条
                    next = Math.min(next, 1000 - (t % 1000));
                }
                if (cfg.idleMs() > 0) {
                    long toIdle = lastActive + cfg.idleMs() - t;
                    if (toIdle > 0) next = Math.min(next, toIdle);
                }
                if (cfg.eyeCare20) {
                    if (nextEyeAtMs < EYE_CARE_INTERVAL_MS) nextEyeAtMs = EYE_CARE_INTERVAL_MS;
                    if (el >= nextEyeAtMs) {
                        nextEyeAtMs = ((el / EYE_CARE_INTERVAL_MS) + 1L) * EYE_CARE_INTERVAL_MS;
                        prefs().edit().putLong(S_NEXT_EYE, nextEyeAtMs).apply();
                        // 距离正式起身休息超过 2 分钟时才触发 20-20-20 轻提醒，避免与起身提醒重叠
                        if (toTarget > 2L * 60000L) {
                            triggerEyeCareReminder();
                        }
                    }
                    long toEye = nextEyeAtMs - el;
                    if (toEye > 0) next = Math.min(next, toEye);
                }
                prefs().edit().putLong(S_TICK, t).putLong(S_ACTIVE, lastActive).apply();
            }
        } else if (state == ST_RESTING) {
            if (t >= restEnd) {
                completeRest(t);
            } else {
                if (overlayView == null) showOverlay(true);
                updateRestCountdown(t);
                next = 1000 - (t % 1000);
            }
        } else if (state == ST_DND) {
            if (t >= dndEnd) {
                finishDnd(t);
            } else {
                long rem = dndEnd - t;
                if (dndDurationMs > EXAM_WARN_15M_MS && rem <= EXAM_WARN_15M_MS && !dnd15WarnFired) {
                    dnd15WarnFired = true;
                    persist();
                    Toast.makeText(app, "⚠️「" + getDndLabel() + "」仅剩 15 分钟，注意涂卡/收尾", Toast.LENGTH_LONG).show();
                }
                next = Math.min(30000L, Math.max(1000L, rem));
                if (dndDurationMs > EXAM_WARN_15M_MS && rem > EXAM_WARN_15M_MS) {
                    next = Math.min(next, rem - EXAM_WARN_15M_MS);
                }
            }
        }
        refreshDock();
        scheduleTick(next);
    }

    private static void enterPrompt(long t, long el) {
        if (!Settings.canDrawOverlays(app)) {
            // 无悬浮窗权限无法弹遮罩：提示并顺延 5 分钟，避免死循环
            Toast.makeText(app, "久坐提醒需要悬浮窗权限才能弹出休息遮罩", Toast.LENGTH_LONG).show();
            extraMs += 5 * 60000L;
            persist();
            return;
        }
        accMs = el;
        state = ST_PROMPT;
        awayStart = 0;
        persist();
        showOverlay(false);
    }

    // ================= 手动操作（悬浮球菜单 / 设置页） =================

    public static void manualRest() {
        if (!started || cfg == null || !cfg.enabled) return;
        if (!Settings.canDrawOverlays(app)) {
            Toast.makeText(app, "需要悬浮窗权限", Toast.LENGTH_SHORT).show();
            return;
        }
        long t = now();
        if (state == ST_LEARNING) { accMs = elapsed(t); }
        startRest(t);
    }

    public static void resetTimer() {
        if (!started || cfg == null || !cfg.enabled) return;
        startNewRound(now());
        Toast.makeText(app, "已重置本轮计时", Toast.LENGTH_SHORT).show();
        cancelTick();
        tick();
    }

    public static boolean isEnabled(Context ctx) {
        if (cfg != null) return cfg.enabled;
        return ctx != null && loadConfig(ctx).enabled;
    }

    public static boolean isDndActive() {
        return started && cfg != null && cfg.enabled && state == ST_DND && now() < dndEnd;
    }

    public static boolean isLeisureMode() {
        return started && cfg != null && cfg.enabled && state == ST_LEISURE;
    }

    public static boolean isLeisureMode(Context ctx) {
        if (started && cfg != null) {
            return cfg.enabled && state == ST_LEISURE;
        }
        if (ctx == null) return false;
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        return sp.getBoolean(K_ENABLED, false) && sp.getInt(S_STATE, ST_LEARNING) == ST_LEISURE;
    }

    /** 开启娱乐/休闲模式：暂停久坐计时与提醒，不计入学习时长，直到手动退出。 */
    public static void startLeisureMode(Context ctx) {
        Context toastCtx = (ctx != null) ? ctx.getApplicationContext() : app;
        if (!isEnabled(toastCtx)) {
            if (toastCtx != null) {
                Toast.makeText(toastCtx, "久坐提醒尚未开启，当前未在计时", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (!started) {
            if (toastCtx != null) {
                toastCtx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                        .edit().putInt(S_STATE, ST_LEISURE).apply();
                Toast.makeText(toastCtx, "🎮 已开启休闲模式：暂停计时与提醒", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        long t = now();
        if (state == ST_LEARNING) {
            accMs = elapsed(t);
            flushAccToTodayStats(false);
        }
        cancelTick();
        removeOverlay();
        state = ST_LEISURE;
        segStart = 0;
        awayStart = 0;
        restEnd = 0;
        dndEnd = 0;
        dndDurationMs = 0;
        dnd15WarnFired = false;
        dndLabel = "模考免打扰";
        persist();
        refreshDock();
        if (toastCtx != null) {
            Toast.makeText(toastCtx, "🎮 已进入休闲模式：暂停计时与提醒，不计入学习时长", Toast.LENGTH_LONG).show();
        }
    }

    /** 退出娱乐/休闲模式：重新开始新一轮专注计时。 */
    public static void exitLeisureMode(Context ctx) {
        Context toastCtx = (ctx != null) ? ctx.getApplicationContext() : app;
        if (!started) {
            if (toastCtx != null) {
                toastCtx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                        .edit().putInt(S_STATE, ST_LEARNING).apply();
                Toast.makeText(toastCtx, "📚 已退出休闲模式，恢复学习计时", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (cfg == null || !cfg.enabled) return;
        startNewRound(now());
        if (toastCtx != null) {
            Toast.makeText(toastCtx, "📚 已退出休闲模式，恢复久坐学习计时", Toast.LENGTH_SHORT).show();
        }
        cancelTick();
        tick();
    }

    public static void toggleLeisureMode(Context ctx) {
        if (isLeisureMode(ctx)) {
            exitLeisureMode(ctx);
        } else {
            startLeisureMode(ctx);
        }
    }

    public static long getDndRemainingMs() {
        return isDndActive() ? Math.max(0L, dndEnd - now()) : 0L;
    }

    public static String getDndLabel() {
        return (dndLabel == null || dndLabel.trim().isEmpty()) ? "模考免打扰" : dndLabel;
    }

    /** 触发护眼 20-20-20 轻提醒：优先让悬浮球温和闪烁 20 秒，未开悬浮球时轻吐司提示。 */
    private static void triggerEyeCareReminder() {
        if (app == null) return;
        boolean shownOnDock = PhraseDockManager.triggerEyeCareHint();
        if (!shownOnDock) {
            Toast.makeText(app, "👀 护眼 20-20-20：抬头远眺 6 米外 20 秒，放松眼睛", Toast.LENGTH_LONG).show();
        }
    }

    /** 悬浮球/首页快捷切换「模考免打扰」（默认暂停 2 小时）。 */
    public static void toggleDnd(Context ctx, int minutes) {
        toggleDnd(ctx, minutes, "模考免打扰");
    }

    public static void toggleDnd(Context ctx, int minutes, String label) {
        if (!started || cfg == null || !cfg.enabled) {
            if (ctx != null) {
                Toast.makeText(ctx, "请先在「久坐提醒」中开启提醒", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (isDndActive()) {
            cancelDnd();
        } else {
            startDnd(minutes, label);
        }
    }

    public static void startDnd(int minutes) {
        startDnd(minutes, "模考免打扰");
    }

    public static void startDnd(int minutes, String label) {
        if (!started || cfg == null || !cfg.enabled) return;
        long t = now();
        if (state == ST_LEARNING) {
            accMs = elapsed(t);
            flushAccToTodayStats(false);
        }
        removeOverlay();
        state = ST_DND;
        long durMs = Math.max(1, minutes) * 60000L;
        dndEnd = t + durMs;
        dndDurationMs = durMs;
        dnd15WarnFired = false;
        dndLabel = (label == null || label.trim().isEmpty()) ? "模考免打扰" : label.trim();
        awayStart = 0;
        restEnd = 0;
        persist();
        refreshDock();
        String warnTip = minutes > 15 ? "，剩15m将轻闪提醒涂卡" : "";
        Toast.makeText(app, "🔕 已开启「" + dndLabel + "」（" + minutes + "分钟" + warnTip + "）", Toast.LENGTH_LONG).show();
        cancelTick();
        tick();
    }

    public static void cancelDnd() {
        if (!started || cfg == null || !cfg.enabled) return;
        String ended = getDndLabel();
        dndLabel = "模考免打扰";
        startNewRound(now());
        Toast.makeText(app, "🔔 已结束" + ended + "，恢复久坐提醒", Toast.LENGTH_SHORT).show();
        cancelTick();
        tick();
    }

    public static void togglePosture(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        int p = 1 - (started ? posture : sp.getInt(S_POSTURE, 0));
        if (started) {
            posture = p;
            persist();
            refreshDock();
        } else {
            sp.edit().putInt(S_POSTURE, p).apply();
        }
        Toast.makeText(ctx, "当前姿势：" + postureName(p), Toast.LENGTH_SHORT).show();
    }

    public static String currentPostureName(Context ctx) {
        int p = started ? posture : ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getInt(S_POSTURE, 0);
        return postureName(p);
    }

    // ================= 悬浮球联动 =================

    private static float clamp01(float v) {
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }

    private static void refreshDock() {
        if (!started || cfg == null) return;
        if (!cfg.enabled || !cfg.dockLink) {
            PhraseDockManager.updateHealth(null, 0, null, -1f);
            return;
        }
        long t = now();
        long el = elapsed(t);
        long tg = Math.max(1L, target());
        long min = el / 60000L;
        String pre = cfg.postureAlt ? (posture == 0 ? "🪑" : "🧍") : "";
        String badge;
        int level;
        String status;
        float progress;
        switch (state) {
            case ST_AWAY:
                badge = "⏸" + min + "m";
                level = 3;
                status = "已暂停（离开中） 已学 " + min + " 分钟";
                progress = clamp01((float) el / tg);
                break;
            case ST_PROMPT:
                badge = pre + min + "m";
                level = 2;
                status = "已到点，等待休息";
                progress = 1f;
                break;
            case ST_RESTING:
                long left = Math.max(0, restEnd - t);
                badge = "休息 " + fmt(left);
                level = 4;
                status = "休息中，剩余 " + fmt(left);
                progress = clamp01((float) left / Math.max(1L, cfg.restMs()));
                break;
            case ST_DND: {
                long rem = Math.max(0L, dndEnd - t);
                long leftMin = Math.max(1L, (rem + 59999L) / 60000L);
                boolean warn15 = dndDurationMs > EXAM_WARN_15M_MS && rem <= EXAM_WARN_15M_MS;
                if (warn15) {
                    badge = "⚠️剩" + leftMin + "m";
                    level = 1;
                    status = "⚠️ " + getDndLabel() + " 剩 " + leftMin + " 分钟 · 注意涂卡/收尾";
                } else {
                    badge = "🔕" + leftMin + "m";
                    level = 3;
                    status = getDndLabel() + " · 剩余 " + leftMin + " 分钟";
                }
                progress = dndDurationMs > 0L ? clamp01(1f - (float) rem / dndDurationMs) : -1f;
                break;
            }
            case ST_LEISURE:
                badge = "🎮休闲";
                level = 3;
                status = "休闲模式中 · 已暂停久坐计时与提醒";
                progress = -1f;
                break;
            default:
                long remain = tg - el;
                if (remain <= 0) {
                    badge = pre + min + "m";
                    level = 2;
                    progress = 1f;
                    status = "已到点，准备休息"
                            + (cfg.postureAlt ? "  · " + postureName(posture) : "");
                } else if (cfg.warnMs() > 0 && remain <= cfg.warnMs()) {
                    badge = pre + "剩" + fmt(remain);
                    level = 1;
                    progress = clamp01((float) remain / Math.max(1L, cfg.warnMs()));
                    status = "即将休息，剩余 " + fmt(remain)
                            + (cfg.postureAlt ? "  · " + postureName(posture) : "");
                } else {
                    badge = pre + min + "m";
                    level = 0;
                    progress = clamp01((float) el / tg);
                    status = "已学 " + min + " / " + (tg / 60000L) + " 分钟"
                            + (cfg.postureAlt ? "  · " + postureName(posture) : "");
                }
                break;
        }
        PhraseDockManager.updateHealth(badge, level, status, progress);
    }

    /** PhraseDockManager 刚创建后调用，补推一次状态。 */
    public static void pushDockNow() {
        refreshDock();
    }

    public static boolean isPostureAltEnabled() {
        return cfg != null && cfg.enabled && cfg.postureAlt;
    }

    private static String fmt(long ms) {
        long s = (ms + 999) / 1000;
        return String.format("%02d:%02d", s / 60, s % 60);
    }

    // ================= 系统状态判断 =================

    private static boolean isScreenOn() {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean isLocked() {
        try {
            KeyguardManager km = (KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable t) {
            return false;
        }
    }

    private static void registerReceiver() {
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String a = intent == null ? null : intent.getAction();
                if (a == null) return;
                if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                    onScreenOff();
                } else if (Intent.ACTION_SCREEN_ON.equals(a) || Intent.ACTION_USER_PRESENT.equals(a)) {
                    onWake();
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
        } else {
            app.registerReceiver(receiver, f);
        }
    }

    // ================= 遮罩界面 =================

    private static void removeOverlay() {
        if (overlayView != null && overlayWm != null) {
            try { overlayWm.removeView(overlayView); } catch (Throwable ignored) { }
        }
        overlayView = null;
        overlayWm = null;
        restCountdownTv = null;
    }

    private static int dp(int v) { return MainActivity.dp(app, v); }

    private static void showOverlay(boolean resting) {
        removeOverlay();
        if (app == null || !Settings.canDrawOverlays(app)) return;
        WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;

        FrameLayout root = new FrameLayout(app) {
            @Override
            protected void onWindowVisibilityChanged(int visibility) {
                super.onWindowVisibilityChanged(visibility);
                if (visibility == View.VISIBLE && started && cfg != null && cfg.enabled) {
                    handler.post(HealthReminder::onWake);
                }
            }
        };
        root.setBackgroundColor(Color.parseColor("#E60F172A"));
        root.setClickable(true);

        LinearLayout card = new LinearLayout(app);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(24), dp(22), dp(24), dp(14));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor(UiKit.bgCard(app)));
        cardBg.setCornerRadius(dp(18));
        cardBg.setStroke(dp(1), Color.parseColor(UiKit.border(app)));
        card.setBackground(cardBg);
        card.setElevation(dp(12));

        long t = now();
        int shownMin = (int) (accMs / 60000L);

        TextView title = new TextView(app);
        title.setTextColor(Color.parseColor(UiKit.textMain(app)));
        title.setTextSize(resting ? 18 : 20);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        if (resting) {
            title.setText("正在休息，请起身活动");
        } else {
            String s = "本轮已连续学习 " + shownMin + " 分钟";
            if (cfg.postureAlt) s += "\n本轮已完成，休息后建议：" + postureName(1 - posture);
            title.setText(s);
        }
        card.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (resting) {
            restCountdownTv = new TextView(app);
            restCountdownTv.setTextColor(Color.parseColor("#EA580C"));
            restCountdownTv.setTextSize(64);
            restCountdownTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            restCountdownTv.setGravity(Gravity.CENTER);
            restCountdownTv.setText(fmt(Math.max(0, restEnd - t)));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.topMargin = dp(8);
            card.addView(restCountdownTv, cp);
        }

        String stretch = cfg.stretch == null ? "" : cfg.stretch.trim();
        if (!stretch.isEmpty()) {
            ScrollView sv = new ScrollView(app);
            TextView tv = new TextView(app);
            tv.setText(stretch);
            tv.setTextColor(Color.parseColor(UiKit.textBody(app)));
            tv.setTextSize(resting ? 22 : 19);
            tv.setLineSpacing(dp(6), 1f);
            tv.setPadding(dp(8), dp(4), dp(8), dp(4));
            sv.addView(tv);
            int maxH = (int) (app.getResources().getDisplayMetrics().heightPixels * (resting ? 0.5f : 0.38f));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.topMargin = dp(12);
            card.addView(new CappedScroll(app, sv, maxH), sp);
        }

        if (!resting) {
            Button primary = MainActivity.createActionButton(app,
                    "立即起身休息（" + cfg.restMin + " 分钟）", "#EA580C", "#FFFFFF");
            primary.setTextSize(18);
            primary.setOnClickListener(v -> startRest(now()));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
            pp.topMargin = dp(16);
            card.addView(primary, pp);

            int remaining = Math.max(0, cfg.snoozeMax - snoozeUsed);
            Button snooze = MainActivity.createActionButton(app,
                    "写完这题（推迟 " + cfg.snoozeMin + " 分钟，剩余 " + remaining + " 次）",
                    UiKit.bgSubtle(app), UiKit.textBody(app));
            snooze.setTextSize(14);
            boolean can = remaining > 0;
            snooze.setEnabled(can);
            snooze.setAlpha(can ? 1f : 0.4f);
            snooze.setOnClickListener(v -> snooze());
            LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
            sp2.topMargin = dp(10);
            card.addView(snooze, sp2);
        }

        card.addView(buildSkipHatch(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int cardW = Math.min(dp(560), (int) (app.getResources().getDisplayMetrics().widthPixels * 0.92f));
        FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
        fl.gravity = Gravity.CENTER;
        root.addView(card, fl);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            flags |= WindowManager.LayoutParams.FLAG_LAYOUT_IN_OVERSCAN;
        }
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, type,
                flags,
                PixelFormat.TRANSLUCENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+ 默认 fitInsetsTypes 会避让底部导航条/手势小白条导致底部漏缝，清零后铺满物理全屏
            lp.setFitInsetsTypes(0);
            lp.setFitInsetsSides(0);
            lp.setFitInsetsIgnoringVisibility(true);
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= 31) {
            lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            lp.setBlurBehindRadius(40);
        }
        lp.gravity = Gravity.TOP | Gravity.START;
        // 兼容低版本 ROM 底部导航栏留缝
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            root.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        try {
            wm.addView(root, lp);
            overlayWm = wm;
            overlayView = root;
        } catch (Throwable th) {
            Toast.makeText(app, "休息遮罩显示失败: " + th.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static void startRest(long t) {
        state = ST_RESTING;
        restEnd = t + cfg.restMs();
        awayStart = 0;
        persist();
        showOverlay(true);
        cancelTick();
        tick();
    }

    private static void snooze() {
        if (snoozeUsed >= cfg.snoozeMax) return;
        long t = now();
        snoozeUsed++;
        extraMs = Math.max(extraMs, accMs - cfg.focusMs()) + cfg.snoozeMs();
        state = ST_LEARNING;
        segStart = t;
        lastActive = t;
        awayStart = 0;
        persist();
        removeOverlay();
        cancelTick();
        tick();
    }

    private static void forceSkip() {
        startNewRound(now());
        cancelTick();
        tick();
    }

    private static void updateRestCountdown(long t) {
        if (restCountdownTv != null) restCountdownTv.setText(fmt(Math.max(0, restEnd - t)));
    }

    /** 逃生口：长按 3 秒带进度反馈。 */
    private static View buildSkipHatch() {
        final TextView tv = new TextView(app);
        final String idle = "长按 3 秒强制跳过本次";
        tv.setText(idle);
        tv.setTextSize(11);
        tv.setTextColor(Color.parseColor("#94A3B8"));
        tv.setPadding(dp(12), dp(12), dp(12), dp(6));
        final long[] downAt = {0};
        final Runnable[] progress = new Runnable[1];
        progress[0] = new Runnable() {
            @Override
            public void run() {
                long held = System.currentTimeMillis() - downAt[0];
                if (held >= 3000) {
                    downAt[0] = 0;
                    forceSkip();
                    return;
                }
                int pct = (int) (held / 30);
                tv.setText("跳过中… " + pct + "%  " + String.format("%.1f", held / 1000f) + "/3.0s");
                tv.setTextColor(Color.parseColor("#DC2626"));
                handler.postDelayed(this, 50);
            }
        };
        tv.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downAt[0] = System.currentTimeMillis();
                    handler.post(progress[0]);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(progress[0]);
                    downAt[0] = 0;
                    tv.setText(idle);
                    tv.setTextColor(Color.parseColor("#94A3B8"));
                    return true;
                default:
                    return true;
            }
        });
        return tv;
    }

    /** 限制最大高度的 ScrollView 包装。 */
    private static class CappedScroll extends FrameLayout {
        private final int maxH;

        CappedScroll(Context c, ScrollView inner, int maxH) {
            super(c);
            this.maxH = maxH;
            addView(inner, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
        }
    }
}

package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 悬浮球内置「行测 / 技能模块掐表器」：
 * - 支持多模块自定义时长（倒计时）与正向秒表（minutes == 0）；
 * - 支持「+1 题」实时统计已做题数与单题平均用时；
 * - 复用悬浮球角标与进度条显示，零额外悬浮窗、停止时零后台耗电。
 */
public final class ModuleTimerManager {
    private static final String KEY_PRESETS = "module_timer_presets_v1";
    private static final long URGENT_WARN_MS = 2L * 60000L;

    public static final class ModulePreset {
        public String name;
        public int minutes; // >0 倒计时分钟数，0 表示正向秒表

        public ModulePreset(String name, int minutes) {
            this.name = (name == null || name.trim().isEmpty()) ? "模块" : name.trim();
            this.minutes = Math.max(0, Math.min(600, minutes));
        }

        public String chipLabel() {
            return minutes <= 0 ? ("⏱ " + name) : (name + " " + minutes + "m");
        }
    }

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static Context appCtx;
    private static boolean active = false;
    private static boolean paused = false;
    private static String label = "";
    private static long targetMs = 0L; // >0 倒计时，0 正向秒表
    private static long elapsedBaseMs = 0L;
    private static long segmentStartMs = 0L;
    private static int questionCount = 0;

    private static final Runnable tickTask = ModuleTimerManager::tick;

    private ModuleTimerManager() {}

    public static List<ModulePreset> getDefaultPresets() {
        List<ModulePreset> list = new ArrayList<>();
        list.add(new ModulePreset("资料分析", 25));
        list.add(new ModulePreset("言语理解", 30));
        list.add(new ModulePreset("判断推理", 35));
        list.add(new ModulePreset("图形推理", 8));
        list.add(new ModulePreset("数量关系", 15));
        list.add(new ModulePreset("医师技能", 15));
        list.add(new ModulePreset("正计时", 0));
        return list;
    }

    public static List<ModulePreset> loadPresets(Context ctx) {
        if (ctx == null) return getDefaultPresets();
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        if (!sp.contains(KEY_PRESETS)) {
            List<ModulePreset> defs = getDefaultPresets();
            savePresets(ctx, defs);
            return defs;
        }
        List<ModulePreset> list = new ArrayList<>();
        String json = sp.getString(KEY_PRESETS, "[]");
        if (json != null && !json.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String n = o.optString("n", "").trim();
                    int m = o.optInt("m", 0);
                    if (!n.isEmpty()) {
                        list.add(new ModulePreset(n, m));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return list.isEmpty() ? getDefaultPresets() : list;
    }

    public static void savePresets(Context ctx, List<ModulePreset> list) {
        if (ctx == null || list == null) return;
        JSONArray arr = new JSONArray();
        for (ModulePreset p : list) {
            if (p == null || p.name == null || p.name.trim().isEmpty()) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("n", p.name.trim());
                o.put("m", Math.max(0, Math.min(600, p.minutes)));
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PRESETS, arr.toString())
                .apply();
        LocalDataStore.saveAsync(ctx);
        PhraseDockManager.refreshModuleTimerUi();
    }

    // ---------------- 计时控制 ----------------

    public static void start(Context ctx, String moduleName, int minutes) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        handler.removeCallbacks(tickTask);
        active = true;
        paused = false;
        label = (moduleName == null || moduleName.trim().isEmpty())
                ? (minutes > 0 ? "模块倒计时" : "正计时")
                : moduleName.trim();
        targetMs = minutes > 0 ? minutes * 60000L : 0L;
        elapsedBaseMs = 0L;
        segmentStartMs = SystemClock.elapsedRealtime();
        questionCount = 0;
        PhraseDockManager.refreshModuleTimerUi();
        if (appCtx != null) {
            Toast.makeText(appCtx,
                    minutes > 0
                            ? "⏱ 开始「" + label + "」" + minutes + " 分钟倒计时"
                            : "⏱ 开始「" + label + "」正向秒表",
                    Toast.LENGTH_SHORT).show();
        }
        handler.postDelayed(tickTask, 1000L);
    }

    public static void togglePause(Context ctx) {
        if (!active) return;
        if (ctx != null) appCtx = ctx.getApplicationContext();
        long now = SystemClock.elapsedRealtime();
        if (!paused) {
            elapsedBaseMs += Math.max(0L, now - segmentStartMs);
            paused = true;
            handler.removeCallbacks(tickTask);
        } else {
            segmentStartMs = now;
            paused = false;
            handler.removeCallbacks(tickTask);
            handler.postDelayed(tickTask, 1000L);
        }
        PhraseDockManager.refreshModuleTimerUi();
    }

    public static void recordQuestion(Context ctx) {
        if (!active) return;
        if (ctx != null) appCtx = ctx.getApplicationContext();
        questionCount++;
        long avgMs = getElapsedMs() / Math.max(1, questionCount);
        PhraseDockManager.refreshModuleTimerUi();
        if (appCtx != null) {
            Toast.makeText(appCtx,
                    "✓ 第 " + questionCount + " 题 · 单题均时 " + formatPace(avgMs),
                    Toast.LENGTH_SHORT).show();
        }
    }

    public static void stop(Context ctx) {
        if (!active) return;
        if (ctx != null) appCtx = ctx.getApplicationContext();
        long el = getElapsedMs();
        int q = questionCount;
        String finishedName = label;
        handler.removeCallbacks(tickTask);
        active = false;
        paused = false;
        label = "";
        targetMs = 0L;
        elapsedBaseMs = 0L;
        segmentStartMs = 0L;
        questionCount = 0;
        PhraseDockManager.refreshModuleTimerUi();
        if (appCtx != null && el >= 5000L) {
            String summary = "⏹ 已结束「" + finishedName + "」· 用时 " + formatMmSs(el);
            if (q > 0) summary += " · " + q + " 题（均 " + formatPace(el / q) + "）";
            Toast.makeText(appCtx, summary, Toast.LENGTH_LONG).show();
        }
    }

    private static void tick() {
        handler.removeCallbacks(tickTask);
        if (!active || paused) return;
        if (targetMs > 0L && getElapsedMs() >= targetMs) {
            onCountdownFinished();
            return;
        }
        PhraseDockManager.refreshModuleTimerUi();
        handler.postDelayed(tickTask, 1000L);
    }

    private static void onCountdownFinished() {
        String finishedName = label;
        int q = questionCount;
        long total = targetMs;
        handler.removeCallbacks(tickTask);
        active = false;
        paused = false;
        label = "";
        targetMs = 0L;
        elapsedBaseMs = 0L;
        segmentStartMs = 0L;
        questionCount = 0;
        PhraseDockManager.refreshModuleTimerUi();
        if (appCtx != null) {
            if (HealthReminder.loadConfig(appCtx).restEndSound) {
                HealthReminder.playGentleChimePreview(appCtx);
            }
            String msg = "⏱「" + finishedName + "」模块时间到！";
            if (q > 0) {
                msg += "共记 " + q + " 题 · 均时 " + formatPace(total / q);
            }
            Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show();
        }
    }

    // ---------------- 状态查询 ----------------

    public static boolean isActive() {
        return active;
    }

    public static boolean isPaused() {
        return active && paused;
    }

    public static boolean isCountdown() {
        return active && targetMs > 0L;
    }

    public static boolean isUrgentWarning() {
        if (!active || paused || targetMs <= URGENT_WARN_MS) return false;
        return getRemainingMs() <= URGENT_WARN_MS;
    }

    public static String getLabel() {
        return label;
    }

    public static int getQuestionCount() {
        return questionCount;
    }

    public static long getElapsedMs() {
        if (!active) return 0L;
        if (paused) return elapsedBaseMs;
        return elapsedBaseMs + Math.max(0L, SystemClock.elapsedRealtime() - segmentStartMs);
    }

    public static long getRemainingMs() {
        if (!active || targetMs <= 0L) return 0L;
        return Math.max(0L, targetMs - getElapsedMs());
    }

    /** 悬浮球角标短文本（如 ⏱24:15 / ⏱03:20 / ⏸12:05）。 */
    public static String getBadgeText() {
        if (!active) return null;
        long showMs = targetMs > 0L ? getRemainingMs() : getElapsedMs();
        String prefix = paused ? "⏸" : (isUrgentWarning() ? "⚠️" : "⏱");
        return prefix + formatMmSs(showMs);
    }

    /** 悬浮球底部进度条：倒计时返回剩余比例 0..1，正向秒表返回 -1。 */
    public static float getProgress() {
        if (!active || targetMs <= 0L) return -1f;
        float r = (float) getRemainingMs() / (float) targetMs;
        return Math.max(0f, Math.min(1f, r));
    }

    /** 展开面板内的详细状态文本。 */
    public static String getDetailStatus() {
        if (!active) return "";
        long el = getElapsedMs();
        StringBuilder sb = new StringBuilder();
        sb.append(label);
        if (paused) sb.append("（已暂停）");
        if (targetMs > 0L) {
            sb.append(" · 剩 ").append(formatMmSs(getRemainingMs()));
        } else {
            sb.append(" · ").append(formatMmSs(el));
        }
        if (questionCount > 0) {
            sb.append(" · ").append(questionCount).append("题 均").append(formatPace(el / questionCount));
        }
        return sb.toString();
    }

    public static String formatMmSs(long ms) {
        long sec = Math.max(0L, (ms + 500L) / 1000L);
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    public static String formatPace(long ms) {
        long sec = Math.max(1L, Math.round(ms / 1000.0));
        if (sec < 60L) return sec + "秒";
        long m = sec / 60L;
        long s = sec % 60L;
        return m + "分" + (s < 10 ? "0" : "") + s + "秒";
    }
}

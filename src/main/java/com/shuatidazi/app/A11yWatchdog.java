package com.shuatidazi.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import com.shuatidazi.app.core.AppPrefs;

/**
 * 无障碍服务看门狗。
 *
 * 问题：系统/厂商电池管理在后台杀掉进程后，「已启用」列表里仍有本服务，但服务并未重新绑定，
 * 表现为过一阵（如午休）回来显示“需要重新连接”，截屏不可用。
 *
 * 做法：用 AlarmManager（进程被杀后仍保留）定时拉起进程，发现「列表已启用但服务未运行」时，
 * 通过 WRITE_SECURE_SETTINGS（需一次性 ADB 授权）开关一次触发系统重新绑定。
 * 另外在磁贴下拉、桌面小部件刷新、开机、覆盖安装等入口也会顺带检查。
 */
public final class A11yWatchdog {
    private static final String ACTION_CHECK = "com.shuatidazi.app.A11Y_WATCHDOG";
    public static final String ACTION_QUICK_RECOVER = "com.shuatidazi.app.A11Y_QUICK_RECOVER";
    private static final int REQ_CHECK = 7001;
    private static final int REQ_QUICK = 7002;
    private static final long INTERVAL_MS = 15L * 60L * 1000L;
    private static final long QUICK_DELAY_MS = 2200L;
    private static final long MIN_RESTART_GAP_MS = 60L * 1000L;
    private static final long MIN_QUICK_RESTART_GAP_MS = 3L * 1000L;
    private static final String KEY_LAST_RESTART = "a11y_watchdog_last_restart";

    private A11yWatchdog() {}

    /** 注册（幂等）周期检查闹钟。 */
    public static void schedule(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME,
                    SystemClock.elapsedRealtime() + INTERVAL_MS, INTERVAL_MS, pendingIntent(app));
        } catch (Throwable ignored) {
        }
    }

    /** 任务卡片被划掉时调度一次 2.2 秒后的快速唤醒自恢复（无需精确闹钟权限）。 */
    public static void scheduleQuickRecovery(Context ctx) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            long triggerAt = SystemClock.elapsedRealtime() + QUICK_DELAY_MS;
            PendingIntent pi = quickPendingIntent(app);
            try {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            } catch (Throwable inner) {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    private static PendingIntent pendingIntent(Context app) {
        Intent i = new Intent(app, Receiver.class).setAction(ACTION_CHECK);
        return PendingIntent.getBroadcast(app, REQ_CHECK, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent quickPendingIntent(Context app) {
        Intent i = new Intent(app, Receiver.class).setAction(ACTION_QUICK_RECOVER);
        return PendingIntent.getBroadcast(app, REQ_QUICK, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * 若系统列表已启用本服务却未运行，则尝试重连。延迟几秒再判断，避免与系统自身的重新绑定抢跑。
     * 可在任意线程调用。
     */
    public static void checkSoon(Context ctx, Runnable afterCheck) {
        final Context app = ctx.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                checkNow(app, false);
            } finally {
                if (afterCheck != null) afterCheck.run();
            }
        }, 3000L);
    }

    public static void checkSoon(Context ctx) {
        checkSoon(ctx, null);
    }

    private static void checkNow(Context app, boolean quickMode) {
        try {
            PhraseDockManager.syncWithPreference(app);
            if (quickMode) {
                KeepAliveForegroundService.syncWithPreference(app);
            }
            if (ShortcutAccessibilityService.isRunning()) return;
            if (!PermissionHelper.isA11yEnabled(app)) return; // 用户已主动关闭，不干预
            if (!PermissionHelper.canSelfEnable(app)) return; // 无 WRITE_SECURE_SETTINGS，无法自愈
            long now = System.currentTimeMillis();
            long last = AppPrefs.get(app).getLong(KEY_LAST_RESTART, 0L);
            long minGap = quickMode ? MIN_QUICK_RESTART_GAP_MS : MIN_RESTART_GAP_MS;
            if (now - last < minGap) return;
            AppPrefs.get(app).edit().putLong(KEY_LAST_RESTART, now).apply();
            PermissionHelper.restartA11yService(app);
        } catch (Throwable ignored) {
        }
    }

    /** 是否已被加入电池优化白名单。 */
    public static boolean isIgnoringBatteryOptimizations(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        } catch (Throwable t) {
            return true;
        }
    }

    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            Context app = context.getApplicationContext();
            schedule(app);
            String action = intent == null ? "" : intent.getAction();
            if (ACTION_QUICK_RECOVER.equals(action)) {
                final PendingResult pr = goAsync();
                new Handler(Looper.getMainLooper()).post(() -> {
                    try {
                        checkNow(app, true);
                    } finally {
                        pr.finish();
                    }
                });
                return;
            }
            final PendingResult pr = goAsync();
            checkSoon(app, pr::finish);
        }
    }
}

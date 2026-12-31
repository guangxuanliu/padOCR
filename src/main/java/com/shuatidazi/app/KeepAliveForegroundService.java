package com.shuatidazi.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.shuatidazi.app.core.AppPrefs;

/**
 * 轻量前台常驻守护服务：
 * - 在保持多任务卡片与外接键盘 Alt+Tab 可见的前提下，提升进程优先级至前台服务级（FOREGROUND_SERVICE_ADJ），
 *   降低刷题切换窗口或系统内存紧张时悬浮球、无障碍快捷键与久坐护脊计时被误杀的概率；
 * - 使用 IMPORTANCE_LOW 静音低干扰通知，提供「打开工作台」与「区域截屏」快捷操作；
 * - 任务卡片被划掉时触发专注状态瞬间落盘与 2.2 秒快速自恢复检查。
 */
public class KeepAliveForegroundService extends Service {
    private static final String CHANNEL_ID = "keep_alive_guard_v1";
    private static final int NOTIFY_ID = 7301;
    private static final int REQ_OPEN_HOME = 7302;
    private static final int REQ_AREA_SHOT = 7303;
    private static final String ACTION_START = "com.shuatidazi.app.KEEP_ALIVE_START";

    private static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    public static boolean isEnabled(Context ctx) {
        if (ctx == null) return true;
        return AppPrefs.get(ctx).getBoolean(MainActivity.KEY_KEEP_ALIVE_FGS, true);
    }

    public static void syncWithPreference(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        if (isEnabled(app)) {
            startQuietly(app);
        } else {
            stopQuietly(app);
        }
    }

    public static void startQuietly(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        try {
            Intent intent = new Intent(app, KeepAliveForegroundService.class).setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.startForegroundService(intent);
            } else {
                app.startService(intent);
            }
        } catch (Throwable ignored) {
            // Android 12+ 后台限制启动前台服务时静默降级，不崩溃；待用户交互/唤醒再拉起
        }
    }

    public static void stopQuietly(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        try {
            app.stopService(new Intent(app, KeepAliveForegroundService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isEnabled(this)) {
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }
        promoteToForeground();
        Context app = getApplicationContext();
        PhraseDockManager.syncWithPreference(app);
        A11yWatchdog.checkSoon(app);
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        Context app = getApplicationContext();
        HealthReminder.flushStateIfStarted();
        A11yWatchdog.scheduleQuickRecovery(app);
        A11yWatchdog.schedule(app);
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        running = false;
        stopForegroundCompat();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void promoteToForeground() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                ensureChannel(nm);
            }
            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFY_ID, notification);
            }
        } catch (Throwable ignored) {
            // 部分定制 ROM 或 Android 12+ 限制场景降级为普通服务运行
        }
    }

    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                //noinspection deprecation
                stopForeground(true);
            }
        } catch (Throwable ignored) {
        }
    }

    private Notification buildNotification() {
        Intent openHome = new Intent(this, HomeActivity.class);
        openHome.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent homePi = PendingIntent.getActivity(
                this, REQ_OPEN_HOME, openHome,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent areaShot = new Intent(this, MainActivity.class);
        areaShot.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        areaShot.putExtra(MainActivity.EXTRA_TRIGGER_AREA_SCREENSHOT, true);
        PendingIntent shotPi = PendingIntent.getActivity(
                this, REQ_AREA_SHOT, areaShot,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_tile_screenshot)
                .setContentTitle("刷题搭子后台守护中")
                .setContentText("保持快捷键、悬浮球与久坐计时在线（点击打开工作台）")
                .setContentIntent(homePi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            b.setCategory(Notification.CATEGORY_SERVICE)
                    .setVisibility(Notification.VISIBILITY_PUBLIC);
        }
        b.addAction(new Notification.Action.Builder(
                null, "打开工作台", homePi).build());
        b.addAction(new Notification.Action.Builder(
                null, "区域截屏", shotPi).build());
        return b.build();
    }

    private static void ensureChannel(NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel existing = nm.getNotificationChannel(CHANNEL_ID);
            if (existing == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "后台防误杀守护", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("静音常驻通知，保持 Alt+Tab 可见的同时降低快捷键与悬浮球被清理的概率");
                ch.setShowBadge(false);
                ch.enableVibration(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        }
    }
}

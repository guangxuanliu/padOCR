package com.shuatidazi.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import com.shuatidazi.app.review.EbbinghausCalendar;

import java.util.List;
import java.util.TreeMap;

/**
 * 艾宾浩斯每日一次轻通知接收器（默认关闭，用户开启后生效）。
 *
 * 特点：
 * - 使用 AlarmManager.setAndAllowWhileIdle（无需敏感的精确闹钟权限，零异常）；
 * - 处于模考免打扰或休闲模式时自动静默跳过；
 * - 同一逻辑日最多发 1 条，绝不重复打扰；
 * - 开机/覆盖安装/改时间后自动重新排期并顺带刷新桌面小部件。
 */
public class ReviewReminderReceiver extends BroadcastReceiver {
    public static final String ACTION_DAILY_NOTIFY = "com.shuatidazi.app.EBBINGHAUS_DAILY_NOTIFY";
    private static final String CHANNEL_ID = "ebbinghaus_daily_v1";
    private static final int REQ_ALARM = 7201;
    private static final int NOTIFY_ID = 7202;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        String action = intent == null ? "" : intent.getAction();

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            ReviewWidgetProvider.refreshAll(app);
            reschedule(app);
            return;
        }

        if (ACTION_DAILY_NOTIFY.equals(action)) {
            ReviewWidgetProvider.refreshAll(app);
            // 先排好明天的闹钟，避免单次异常导致后续断档
            reschedule(app);
            ReviewCalendarStore.Config cfg = ReviewCalendarStore.loadConfig(app);
            if (!cfg.notifyEnabled) return;
            if (HealthReminder.isDndActive(app) || HealthReminder.isLeisureMode(app)) return;
            postNotificationNow(app, false);
        }
    }

    /** 根据当前开关与时间重新注册或取消每日提醒。 */
    public static void reschedule(Context ctx) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = alarmPendingIntent(app);
            am.cancel(pi);

            ReviewCalendarStore.Config cfg = ReviewCalendarStore.loadConfig(app);
            if (!cfg.notifyEnabled) return;

            long triggerAt = EbbinghausCalendar.computeNextTriggerMillis(
                    System.currentTimeMillis(), cfg.notifyHour, cfg.notifyMinute);
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
        } catch (Throwable ignored) {
        }
    }

    private static PendingIntent alarmPendingIntent(Context app) {
        Intent i = new Intent(app, ReviewReminderReceiver.class).setAction(ACTION_DAILY_NOTIFY);
        return PendingIntent.getBroadcast(app, REQ_ALARM, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * 发送一条今日复习日期汇总通知。
     *
     * @param forceTest true 表示用户点击「测试」，忽略当日已发去重与空列表静默
     * @return 是否成功投递到系统通知栏
     */
    public static boolean postNotificationNow(Context ctx, boolean forceTest) {
        if (ctx == null) return false;
        Context app = ctx.getApplicationContext();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    return false;
                }
            }
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !nm.areNotificationsEnabled()) {
                return false;
            }

            ReviewCalendarStore.Config cfg = ReviewCalendarStore.loadConfig(app);
            String todayKey = EbbinghausCalendar.todayKey(System.currentTimeMillis(), cfg.dayCutoffHour);
            if (!forceTest && todayKey.equals(ReviewCalendarStore.getLastNotifiedDay(app))) {
                return false;
            }

            List<EbbinghausCalendar.ReviewDateEntry> entries = EbbinghausCalendar.computeReviewDates(
                    todayKey, cfg.intervals, cfg.startDateKey, false);
            if (entries.isEmpty() && !forceTest) {
                return false;
            }

            ensureChannel(nm);

            String title = "今日艾宾浩斯复习（" + EbbinghausCalendar.formatMonthDayWeekCn(todayKey) + "）";
            String summary;
            String bigBody;
            if (entries.isEmpty()) {
                summary = "今天是本轮复习第 1 天，明天起将按曲线提醒回看";
                bigBody = summary;
            } else {
                summary = "回看日期：" + EbbinghausCalendar.formatSummaryLine(entries, " · ");
                TreeMap<String, String> memos = ReviewCalendarStore.loadMemos(app);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < entries.size(); i++) {
                    EbbinghausCalendar.ReviewDateEntry e = entries.get(i);
                    if (i > 0) sb.append('\n');
                    sb.append(e.offsetDays).append("天前 · ")
                            .append(e.monthDayCn).append(" (").append(e.weekdayCn).append(")");
                    String m = memos.get(e.dateKey);
                    if (m != null && !m.isEmpty()) {
                        sb.append(" · ").append(m);
                    }
                }
                bigBody = sb.toString();
            }

            Intent open = new Intent(app, ReviewCalendarActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent contentPi = PendingIntent.getActivity(app, 7203, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? new Notification.Builder(app, CHANNEL_ID)
                    : new Notification.Builder(app);
            b.setSmallIcon(R.drawable.ic_notify_review)
                    .setContentTitle(title)
                    .setContentText(summary)
                    .setStyle(new Notification.BigTextStyle().bigText(bigBody))
                    .setContentIntent(contentPi)
                    .setAutoCancel(true);

            nm.notify(NOTIFY_ID, b.build());
            if (!forceTest) {
                ReviewCalendarStore.setLastNotifiedDay(app, todayKey);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void ensureChannel(NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel existing = nm.getNotificationChannel(CHANNEL_ID);
            if (existing == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "艾宾浩斯每日复习提醒", NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("每天固定时间汇总推送一条今日应回看的复习日期");
                nm.createNotificationChannel(ch);
            }
        }
    }
}

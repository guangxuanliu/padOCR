package com.shuatidazi.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.RemoteViews;

/**
 * 桌面小部件：每个小部件绑定一个倒数日（蓝色标题 + 白底倒计时 + 目标日与周几），可任意缩放。
 * 绑定关系 widget_event_&lt;id&gt; → 倒数日 id；-1 表示跟随「最近一个未到期」。
 */
public class CountdownWidgetProvider extends AppWidgetProvider {
    private static final String KEY_PENDING_ID = "widget_pending_event";
    private static final String KEY_PENDING_TIME = "widget_pending_time";
    private static final String KEY_BIND_PREFIX = "widget_event_";
    private static final long PENDING_TTL_MS = 2 * 60 * 1000L;

    /** 请求固定小部件前调用：记录用户想添加的是哪个倒数日。 */
    public static void setPending(Context ctx, long eventId) {
        prefs(ctx).edit().putLong(KEY_PENDING_ID, eventId)
                .putLong(KEY_PENDING_TIME, System.currentTimeMillis()).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    private static long bindingFor(Context ctx, int widgetId) {
        SharedPreferences sp = prefs(ctx);
        String key = KEY_BIND_PREFIX + widgetId;
        if (sp.contains(key)) return sp.getLong(key, -1L);
        long id = -1L;
        long t = sp.getLong(KEY_PENDING_TIME, 0L);
        if (System.currentTimeMillis() - t < PENDING_TTL_MS) {
            id = sp.getLong(KEY_PENDING_ID, -1L);
        }
        sp.edit().putLong(key, id).remove(KEY_PENDING_ID).remove(KEY_PENDING_TIME).apply();
        return id;
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context, manager, id));
        }
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle newOptions) {
        manager.updateAppWidget(id, buildViews(context, manager, id));
    }

    @Override
    public void onDeleted(Context context, int[] appWidgetIds) {
        SharedPreferences.Editor ed = prefs(context).edit();
        for (int id : appWidgetIds) ed.remove(KEY_BIND_PREFIX + id);
        ed.apply();
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        String action = intent == null ? null : intent.getAction();
        if (Intent.ACTION_DATE_CHANGED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            refreshAll(context);
        }
    }

    /** 数据变化或日期变化后刷新所有小部件。 */
    public static void refreshAll(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            AppWidgetManager mgr = AppWidgetManager.getInstance(app);
            int[] ids = mgr.getAppWidgetIds(new ComponentName(app, CountdownWidgetProvider.class));
            if (ids == null || ids.length == 0) return;
            for (int id : ids) {
                mgr.updateAppWidget(id, buildViews(app, mgr, id));
            }
        } catch (Throwable ignored) {
        }
    }

    private static int layoutFor(AppWidgetManager mgr, int widgetId) {
        int h = 110;
        try {
            Bundle o = mgr.getAppWidgetOptions(widgetId);
            if (o != null) h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110);
        } catch (Throwable ignored) {
        }
        if (h > 0 && h < 100) return R.layout.widget_countdown_small;
        if (h >= 190) return R.layout.widget_countdown_large;
        return R.layout.widget_countdown;
    }

    private static RemoteViews buildViews(Context ctx, AppWidgetManager mgr, int widgetId) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), layoutFor(mgr, widgetId));

        long bound = bindingFor(ctx, widgetId);
        CountdownStore.Event e = bound >= 0 ? CountdownStore.findById(ctx, bound) : null;
        if (e == null) e = CountdownStore.nextUpcoming(ctx);

        if (e == null) {
            rv.setTextViewText(R.id.widget_title, "倒数日");
            rv.setTextViewText(R.id.widget_days, "--");
            rv.setTextViewText(R.id.widget_unit, "");
            rv.setTextViewText(R.id.widget_date, "点击添加倒数日");
        } else {
            int d = e.daysLeft();
            if (d > 0) {
                rv.setTextViewText(R.id.widget_title, "距离 " + e.name + " 还有");
                rv.setTextViewText(R.id.widget_days, String.valueOf(d));
                rv.setTextViewText(R.id.widget_unit, "天");
            } else if (d == 0) {
                rv.setTextViewText(R.id.widget_title, e.name);
                rv.setTextViewText(R.id.widget_days, "今天");
                rv.setTextViewText(R.id.widget_unit, "");
            } else {
                rv.setTextViewText(R.id.widget_title, e.name + " 已过");
                rv.setTextViewText(R.id.widget_days, String.valueOf(-d));
                rv.setTextViewText(R.id.widget_unit, "天");
            }
            rv.setTextViewText(R.id.widget_date, "目标日：" + e.dateWithWeekday());
        }
        Intent open = new Intent(ctx, CountdownActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_root, pi);
        return rv;
    }
}

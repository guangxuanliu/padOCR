package com.shuatidazi.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.TypedValue;
import android.widget.RemoteViews;

/**
 * 桌面小部件：每个小部件绑定一个倒数日（蓝渐变标题 + 白底居中大数字 + 目标日与星期），
 * 支持 2×1 / 2×2 / 4×2 规格及桌面自由缩放。
 * 绑定关系 widget_event_&lt;id&gt; → 倒数日 id；-1 表示跟随「最近一个未到期」。
 */
public class CountdownWidgetProvider extends AppWidgetProvider {
    private static final String KEY_PENDING_ID = "widget_pending_event";
    private static final String KEY_PENDING_TIME = "widget_pending_time";
    private static final String KEY_BIND_PREFIX = "widget_event_";
    private static final long PENDING_TTL_MS = 2 * 60 * 1000L;

    private static final Class<?>[] ALL_PROVIDERS = {
            CountdownWidgetProvider.class,
            CountdownWidgetSmallProvider.class,
            CountdownWidgetWideProvider.class
    };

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
        A11yWatchdog.checkSoon(context);
        String action = intent == null ? null : intent.getAction();
        if (Intent.ACTION_DATE_CHANGED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            refreshAll(context);
        }
    }

    /** 数据变化或日期变化后刷新所有规格的小部件。 */
    public static void refreshAll(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            AppWidgetManager mgr = AppWidgetManager.getInstance(app);
            for (Class<?> cls : ALL_PROVIDERS) {
                int[] ids = mgr.getAppWidgetIds(new ComponentName(app, cls));
                if (ids == null) continue;
                for (int id : ids) {
                    mgr.updateAppWidget(id, buildViews(app, mgr, id));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static int[] measureDp(AppWidgetManager mgr, int widgetId) {
        int w = 180;
        int h = 110;
        try {
            Bundle o = mgr.getAppWidgetOptions(widgetId);
            if (o != null) {
                int ow = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
                int oh = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
                if (ow > 0) w = ow;
                if (oh > 0) h = oh;
            }
        } catch (Throwable ignored) {
        }
        return new int[]{w, h};
    }

    private static int layoutFor(int h) {
        if (h < 95) return R.layout.widget_countdown_small;
        if (h >= 190) return R.layout.widget_countdown_large;
        return R.layout.widget_countdown;
    }

    private static RemoteViews buildViews(Context ctx, AppWidgetManager mgr, int widgetId) {
        int[] wh = measureDp(mgr, widgetId);
        int w = wh[0];
        int h = wh[1];
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), layoutFor(h));

        // 根据实际宽高微调字号，保证任意尺寸下比例协调
        float titleSp = Math.max(11f, Math.min(20f, h * 0.115f));
        float daysSp = Math.max(26f, Math.min(84f, Math.min(h * 0.42f, w * 0.34f)));
        float dateSp = Math.max(10f, Math.min(16f, h * 0.095f));
        rv.setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, titleSp);
        rv.setTextViewTextSize(R.id.widget_days, TypedValue.COMPLEX_UNIT_SP, daysSp);
        rv.setTextViewTextSize(R.id.widget_date, TypedValue.COMPLEX_UNIT_SP, dateSp);

        long bound = bindingFor(ctx, widgetId);
        CountdownStore.Event e = bound >= 0 ? CountdownStore.findById(ctx, bound) : null;
        if (e == null) e = CountdownStore.primaryEvent(ctx);

        if (e == null) {
            rv.setTextViewText(R.id.widget_title, "倒数日");
            rv.setTextViewText(R.id.widget_days, "--");
            rv.setTextViewText(R.id.widget_date, "点击添加倒数日");
        } else {
            int d = e.daysLeft();
            if (d > 0) {
                rv.setTextViewText(R.id.widget_title, e.name + "还有");
                rv.setTextViewText(R.id.widget_days, String.valueOf(d));
            } else if (d == 0) {
                rv.setTextViewText(R.id.widget_title, e.name);
                rv.setTextViewText(R.id.widget_days, "今天");
            } else {
                rv.setTextViewText(R.id.widget_title, e.name + "已过");
                rv.setTextViewText(R.id.widget_days, String.valueOf(-d));
            }
            rv.setTextViewText(R.id.widget_date, "目标日: " + e.dateWithFullWeekday());
        }

        Intent open = new Intent(ctx, CountdownActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_root, pi);
        return rv;
    }
}

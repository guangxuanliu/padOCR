package com.shuatidazi.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** 桌面小部件：显示最近一个考试倒数日。点击打开倒数日管理页。 */
public class CountdownWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context));
        }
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
            RemoteViews views = buildViews(app);
            for (int id : ids) {
                mgr.updateAppWidget(id, views);
            }
        } catch (Throwable ignored) {
        }
    }

    private static RemoteViews buildViews(Context ctx) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_countdown);
        CountdownStore.Event e = CountdownStore.nextUpcoming(ctx);
        if (e == null) {
            rv.setTextViewText(R.id.widget_name, "倒数日");
            rv.setTextViewText(R.id.widget_days, "--");
            rv.setTextViewText(R.id.widget_hint, "点击添加考试日期");
        } else {
            int d = e.daysLeft();
            rv.setTextViewText(R.id.widget_name, "距 " + e.name);
            rv.setTextViewText(R.id.widget_days, d == 0 ? "今天" : String.valueOf(d));
            rv.setTextViewText(R.id.widget_hint, d == 0 ? e.dateText() : "天 · " + e.dateText());
        }
        Intent open = new Intent(ctx, CountdownActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_root, pi);
        return rv;
    }
}

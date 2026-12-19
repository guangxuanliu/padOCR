package com.shuatidazi.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.TypedValue;
import android.widget.RemoteViews;

import com.shuatidazi.app.review.EbbinghausCalendar;

import java.util.List;
import java.util.TreeMap;

/**
 * 桌面小部件：直接展示「今天应回看哪几个日期」及可选的备忘提示。
 * 支持 4×2 宽卡片（本类）与 4×1 紧凑条（ReviewWidgetCompactProvider）及桌面自由缩放。
 */
public class ReviewWidgetProvider extends AppWidgetProvider {
    private static final Class<?>[] ALL_PROVIDERS = {
            ReviewWidgetProvider.class,
            ReviewWidgetCompactProvider.class
    };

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

    /** 配置、备忘或日期变化后刷新所有规格的艾宾浩斯桌面小部件。 */
    public static void refreshAll(Context ctx) {
        if (ctx == null) return;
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
        int w = 250;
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

    private static RemoteViews buildViews(Context ctx, AppWidgetManager mgr, int widgetId) {
        int[] wh = measureDp(mgr, widgetId);
        int h = wh[1];
        boolean compact = h < 92;

        RemoteViews rv = new RemoteViews(ctx.getPackageName(),
                compact ? R.layout.widget_review_compact : R.layout.widget_review);

        ReviewCalendarStore.Config cfg = ReviewCalendarStore.loadConfig(ctx);
        String todayKey = EbbinghausCalendar.todayKey(System.currentTimeMillis(), cfg.dayCutoffHour);
        List<EbbinghausCalendar.ReviewDateEntry> entries = EbbinghausCalendar.computeReviewDates(
                todayKey, cfg.intervals, cfg.startDateKey, false);
        TreeMap<String, String> memos = ReviewCalendarStore.loadMemos(ctx);

        String todayShort = EbbinghausCalendar.formatMonthDayWeekCn(todayKey);
        rv.setTextViewText(R.id.widget_review_title, "今日复习 · " + todayShort);

        if (entries.isEmpty()) {
            rv.setTextViewText(R.id.widget_review_dates, "今天是本轮复习第 1 天");
            rv.setTextViewText(R.id.widget_review_sub, "明天起将按曲线提醒回看 · 点击查看");
        } else {
            String mainText = compact
                    ? EbbinghausCalendar.formatSummaryLine(entries, " · ")
                    : formatMultiLineDates(entries);
            rv.setTextViewText(R.id.widget_review_dates, mainText);

            String memoHint = ReviewCalendarStore.firstMemoHintForEntries(memos, entries);
            if (!memoHint.isEmpty()) {
                rv.setTextViewText(R.id.widget_review_sub, "📝 " + memoHint);
            } else {
                rv.setTextViewText(R.id.widget_review_sub,
                        "曲线: " + EbbinghausCalendar.formatIntervals(cfg.intervals, "·") + " 天 · 点击查看");
            }
        }

        float titleSp = compact ? 11.5f : Math.max(12f, Math.min(16f, h * 0.11f));
        float bodySp = compact ? 13.5f : Math.max(14f, Math.min(20f, h * 0.145f));
        float subSp = compact ? 10f : Math.max(10.5f, Math.min(13f, h * 0.095f));
        rv.setTextViewTextSize(R.id.widget_review_title, TypedValue.COMPLEX_UNIT_SP, titleSp);
        rv.setTextViewTextSize(R.id.widget_review_dates, TypedValue.COMPLEX_UNIT_SP, bodySp);
        rv.setTextViewTextSize(R.id.widget_review_sub, TypedValue.COMPLEX_UNIT_SP, subSp);

        Intent open = new Intent(ctx, ReviewCalendarActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(ctx, 7101, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_review_root, pi);
        return rv;
    }

    /** 宽卡片两行均分展示（每行 3 个日期，带轻量间隔天数提示），清爽易读。 */
    private static String formatMultiLineDates(List<EbbinghausCalendar.ReviewDateEntry> entries) {
        if (entries.size() <= 3) {
            return joinRangeWithOffset(entries, 0, entries.size());
        }
        int perLine = (entries.size() + 1) / 2;
        if (perLine > 4) perLine = 4;
        StringBuilder sb = new StringBuilder();
        for (int start = 0; start < entries.size(); start += perLine) {
            if (sb.length() > 0) sb.append('\n');
            int end = Math.min(entries.size(), start + perLine);
            sb.append(joinRangeWithOffset(entries, start, end));
        }
        return sb.toString();
    }

    private static String joinRangeWithOffset(List<EbbinghausCalendar.ReviewDateEntry> entries, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (i > from) sb.append("  ·  ");
            EbbinghausCalendar.ReviewDateEntry e = entries.get(i);
            sb.append(e.shortSlash).append("(").append(e.offsetDays).append("天)");
        }
        return sb.toString();
    }
}

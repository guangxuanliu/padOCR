package com.shuatidazi.app.core;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shuatidazi.app.UiKit;

/**
 * 全局未捕获异常记录与下次启动可视化展示。
 */
public final class CrashReporter {
    private static final String KEY_LAST_CRASH = "last_crash_log";
    private static volatile boolean installed = false;

    private CrashReporter() {}

    public static void install(Context ctx) {
        if (installed || ctx == null) return;
        installed = true;
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                String trace = Log.getStackTraceString(throwable);
                AppPrefs.get(app)
                        .edit()
                        .putString(KEY_LAST_CRASH, trace)
                        .commit();
            } catch (Throwable ignored) {
            }
            if (prev != null) prev.uncaughtException(thread, throwable);
        });
    }

    public static void showLastCrashIfAny(final Activity act) {
        if (act == null || act.isFinishing()) return;
        SharedPreferences sp = AppPrefs.get(act);
        final String log = sp.getString(KEY_LAST_CRASH, "");
        if (log == null || log.trim().isEmpty()) return;
        sp.edit().remove(KEY_LAST_CRASH).apply();

        LinearLayout card = UiKit.createDialogCard(act, 310);
        card.addView(UiKit.text(act, "检测到上次运行异常日志", 15.5f, UiKit.redText(act), true));

        ScrollView sv = new ScrollView(act);
        TextView tv = UiKit.text(act, log, 11.5f, UiKit.textBody(act), false);
        tv.setTextIsSelectable(true);
        tv.setPadding(UiKit.dp(act, 10), UiKit.dp(act, 8), UiKit.dp(act, 10), UiKit.dp(act, 8));
        sv.addView(tv);
        sv.setBackground(UiKit.rounded(act, UiKit.bgSurface(act), 10, UiKit.border(act)));
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(act, 240));
        svLp.topMargin = UiKit.dp(act, 10);
        card.addView(sv, svLp);

        LinearLayout actions = new LinearLayout(act);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCopy = UiKit.pillButton(act, "复制日志", UiKit.blueSoftBg(act), UiKit.blueText(act), UiKit.blueSoftStroke(act));
        btnCopy.setOnClickListener(v -> UiUtils.copyText(act, log, "已复制异常日志"));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 34));
        cLp.rightMargin = UiKit.dp(act, 8);
        actions.addView(btnCopy, cLp);

        Button btnClose = UiKit.pillButton(act, "关闭", UiKit.bgSubtle(act), UiKit.textBody(act), UiKit.border(act));
        btnClose.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        actions.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 34)));
        card.addView(actions, UiKit.matchWrap(act, 12));

        Dialog dlg = UiKit.createCleanDialog(act, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }
}

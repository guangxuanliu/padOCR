package com.shuatidazi.app.health;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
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

import com.shuatidazi.app.HealthReminder;
import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.core.UiUtils;

import java.util.Locale;

/**
 * 久坐提醒全屏休息/起身提示遮罩、长按 3 秒强制跳过逃生口与轻柔提示音播放。
 */
public final class HealthRestOverlay {
    public interface Callbacks {
        void onOverlayVisible();
        void onStartRest();
        void onSnooze();
        void onForceSkip();
    }

    /**
     * 休息时的窗口亮度（0~1）。0.03 在平板/外接鼠标场景下过暗（连鼠标指针都看不见），
     * 提高到 0.2：仍明显比正常使用暗，但屏幕内容与指针依然可辨。
     */
    private static final float REST_DIM_BRIGHTNESS = 0.2f;

    private View overlayView;
    private WindowManager overlayWm;
    private TextView restCountdownTv;

    public boolean isShowing() {
        return overlayView != null;
    }

    public void remove() {
        if (overlayView != null && overlayWm != null) {
            try {
                overlayWm.removeView(overlayView);
            } catch (Throwable ignored) {
            }
        }
        overlayView = null;
        overlayWm = null;
        restCountdownTv = null;
    }

    public void updateCountdownText(String text) {
        if (restCountdownTv != null) {
            restCountdownTv.setText(text);
        }
    }

    public void show(
            final Context app,
            final Handler handler,
            final HealthReminder.Config cfg,
            boolean resting,
            int shownMin,
            String nextPostureLabel,
            String initialCountdownText,
            int snoozeRemaining,
            final Callbacks callbacks) {

        remove();
        if (app == null || !Settings.canDrawOverlays(app)) return;
        WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;

        FrameLayout root = new FrameLayout(app) {
            @Override
            protected void onWindowVisibilityChanged(int visibility) {
                super.onWindowVisibilityChanged(visibility);
                if (visibility == View.VISIBLE && callbacks != null) {
                    handler.post(callbacks::onOverlayVisible);
                }
            }
        };
        root.setBackgroundColor(Color.parseColor("#E60F172A"));
        root.setClickable(true);

        LinearLayout card = new LinearLayout(app);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(UiUtils.dp(app, 24), UiUtils.dp(app, 22), UiUtils.dp(app, 24), UiUtils.dp(app, 14));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor(UiKit.bgCard(app)));
        cardBg.setCornerRadius(UiUtils.dp(app, 18));
        cardBg.setStroke(UiUtils.dp(app, 1), Color.parseColor(UiKit.border(app)));
        card.setBackground(cardBg);
        card.setElevation(UiUtils.dp(app, 12));

        TextView title = new TextView(app);
        title.setTextColor(Color.parseColor(UiKit.textMain(app)));
        title.setTextSize(resting ? 18 : 20);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        if (resting) {
            title.setText("正在休息，请起身活动");
        } else {
            String s = "本轮已连续学习 " + shownMin + " 分钟";
            if (cfg.postureAlt && nextPostureLabel != null && !nextPostureLabel.isEmpty()) {
                s += "\n本轮已完成，休息后建议：" + nextPostureLabel;
            }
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
            restCountdownTv.setText(initialCountdownText);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.topMargin = UiUtils.dp(app, 8);
            card.addView(restCountdownTv, cp);
        }

        String stretch = cfg.stretch == null ? "" : cfg.stretch.trim();
        if (!stretch.isEmpty()) {
            ScrollView sv = new ScrollView(app);
            TextView tv = new TextView(app);
            tv.setText(stretch);
            tv.setTextColor(Color.parseColor(UiKit.textBody(app)));
            tv.setTextSize(resting ? 22 : 19);
            tv.setLineSpacing(UiUtils.dp(app, 6), 1f);
            tv.setPadding(UiUtils.dp(app, 8), UiUtils.dp(app, 4), UiUtils.dp(app, 8), UiUtils.dp(app, 4));
            sv.addView(tv);
            int maxH = (int) (app.getResources().getDisplayMetrics().heightPixels * (resting ? 0.5f : 0.38f));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.topMargin = UiUtils.dp(app, 12);
            card.addView(new CappedScroll(app, sv, maxH), sp);
        }

        if (!resting) {
            Button primary = UiKit.button(app, "立即起身休息（" + cfg.restMin + " 分钟）", "#EA580C", "#FFFFFF");
            primary.setTextSize(18);
            primary.setOnClickListener(v -> {
                if (callbacks != null) callbacks.onStartRest();
            });
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiUtils.dp(app, 54));
            pp.topMargin = UiUtils.dp(app, 16);
            card.addView(primary, pp);

            int remaining = Math.max(0, snoozeRemaining);
            Button snooze = UiKit.button(app,
                    "写完这题（推迟 " + cfg.snoozeMin + " 分钟，剩余 " + remaining + " 次）",
                    UiKit.bgSubtle(app), UiKit.textBody(app));
            snooze.setTextSize(14);
            boolean can = remaining > 0;
            snooze.setEnabled(can);
            snooze.setAlpha(can ? 1f : 0.4f);
            snooze.setOnClickListener(v -> {
                if (callbacks != null) callbacks.onSnooze();
            });
            LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiUtils.dp(app, 44));
            sp2.topMargin = UiUtils.dp(app, 10);
            card.addView(snooze, sp2);
        }

        card.addView(buildSkipHatch(app, handler, callbacks), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int cardW = Math.min(UiUtils.dp(app, 560), (int) (app.getResources().getDisplayMetrics().widthPixels * 0.92f));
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
        if (resting && cfg.dimOnRest) {
            // 仅对本遮罩窗口生效的亮度覆盖：不改系统设置、无需 WRITE_SETTINGS；窗口移除后系统自动恢复原亮度
            lp.screenBrightness = REST_DIM_BRIGHTNESS;
        }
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

    public static void playGentleChime(Context ctx, Handler handler) {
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

    private static View buildSkipHatch(final Context app, final Handler handler, final Callbacks callbacks) {
        final TextView tv = new TextView(app);
        final String idle = "长按 3 秒强制跳过本次";
        tv.setText(idle);
        tv.setTextSize(11);
        tv.setTextColor(Color.parseColor("#94A3B8"));
        tv.setPadding(UiUtils.dp(app, 12), UiUtils.dp(app, 12), UiUtils.dp(app, 12), UiUtils.dp(app, 6));
        final long[] downAt = {0};
        final Runnable[] progress = new Runnable[1];
        progress[0] = new Runnable() {
            @Override
            public void run() {
                long held = System.currentTimeMillis() - downAt[0];
                if (held >= 3000) {
                    downAt[0] = 0;
                    if (callbacks != null) callbacks.onForceSkip();
                    return;
                }
                int pct = (int) (held / 30);
                tv.setText("跳过中… " + pct + "%  " + String.format(Locale.US, "%.1f", held / 1000f) + "/3.0s");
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

    private static final class CappedScroll extends FrameLayout {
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

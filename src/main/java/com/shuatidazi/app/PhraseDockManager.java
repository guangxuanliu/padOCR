package com.shuatidazi.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public class PhraseDockManager {
    private static final long IDLE_TUCK_DELAY_MS = 3000L;
    private static final long LONG_PRESS_SHOT_MS = 350L;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static DockRootLayout activeDockView;
    private static WindowManager activeDockWm;
    private static WindowManager.LayoutParams activeDockLp;
    private static Context dockAppCtx;

    private static View collapsedView;
    private static View expandedView;
    private static LinearLayout phrasesContainer;
    private static Button pinUnlockBtn;
    private static Button editResumeBtn;
    private static Button historyShortcutBtn;
    private static Button quickShotBtn;
    private static Button quickTimerBtn;
    private static LinearLayout moduleTimerBox;
    private static TextView moduleTimerStatusTv;
    private static LinearLayout moduleTimerRunningRow;
    private static Button moduleTimerPauseBtn;
    private static HorizontalScrollView modulePresetScroll;
    private static LinearLayout modulePresetRow;
    private static TextView expandedTitleTv;
    private static volatile boolean isExpanded = false;
    private static volatile boolean keyboardPickMode = false;
    private static boolean isDraggingExpanded = false;
    private static boolean isIdleTucked = false;
    private static int collapsedX = 0;
    private static int collapsedY = 0;

    // ---- 健康提醒联动 ----
    private static LinearLayout pillView;
    private static TextView pillLabelTv;
    private static PillProgressDrawable pillBg;
    private static TextView badgeView;
    private static boolean lastDockDark = false;
    private static LinearLayout healthRow;
    private static TextView healthStatusTv;
    private static HealthProgressBar healthProgressBar;
    private static Button healthLeisureBtn;
    private static Button healthPostureBtn;
    private static Button quickDndBtn;
    private static HorizontalScrollView dndPresetScroll;
    private static android.animation.ObjectAnimator breathAnim;
    private static String lastBadge = null;
    private static int lastLevel = 0;
    private static String lastStatus = null;
    private static float lastProgress = -1f;
    private static long eyeCareHintUntil = 0L;
    private static final Runnable eyeCareTickRunnable = PhraseDockManager::tickEyeCareHint;

    private static final Runnable hoverExpandRunnable = () -> {
        if (dockAppCtx != null && activeDockView != null && !isExpanded) {
            expand(dockAppCtx, false);
        }
    };

    private static final Runnable collapseRunnable = () -> {
        if (dockAppCtx != null && activeDockView != null && isExpanded) {
            collapse(dockAppCtx);
        }
    };

    private static final Runnable idleTuckRunnable = PhraseDockManager::applyIdleTuck;

    public static void syncWithPreference(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        boolean enabled = sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true);
        if (enabled && Settings.canDrawOverlays(app)) {
            show(app);
        } else {
            hide();
        }
    }

    public static void refreshIfVisible(Context ctx) {
        if (ctx == null || activeDockView == null) return;
        mainHandler.post(() -> {
            if (dockAppCtx != null && phrasesContainer != null) {
                renderPhraseItems(dockAppCtx);
            }
        });
    }

    public static void refreshPinUnlockBar() {
        mainHandler.post(() -> {
            if (pinUnlockBtn != null) {
                pinUnlockBtn.setVisibility(PinOverlayManager.hasLockedPins() ? View.VISIBLE : View.GONE);
            }
        });
    }

    public static void refreshEditShortcut() {
        mainHandler.post(() -> {
            if (editResumeBtn != null) {
                editResumeBtn.setVisibility(RedactActivity.isBackgroundSessionActive() ? View.VISIBLE : View.GONE);
            }
        });
    }

    public static void refreshHistoryShortcut() {
        mainHandler.post(() -> {
            if (historyShortcutBtn != null) {
                int cnt = OcrHistoryStore.count();
                historyShortcutBtn.setVisibility(cnt > 0 ? View.VISIBLE : View.GONE);
                if (cnt > 0) {
                    historyShortcutBtn.setText("🕘 回看最近识别（" + cnt + " 条）");
                }
            }
        });
    }

    public static void refreshModuleTimerUi() {
        mainHandler.post(() -> {
            if (dockAppCtx == null || activeDockView == null) return;
            applyHealth();
            updateModuleTimerSection(dockAppCtx, false);
        });
    }

    /** 键盘 Alt+Q 全局唤出或收起常用语（展开后支持按 1~9 直接插入，按 Esc 收起）。 */
    public static boolean isKeyboardPickActive() {
        return isExpanded && keyboardPickMode && activeDockView != null;
    }

    public static void toggleFromKeyboard(final Context ctx) {
        if (ctx == null) return;
        mainHandler.post(() -> {
            Context app = ctx.getApplicationContext();
            if (!Settings.canDrawOverlays(app)) {
                Toast.makeText(app, "请先开启悬浮窗权限以使用 Alt+Q 快捷常用语", Toast.LENGTH_SHORT).show();
                return;
            }
            if (activeDockView == null) {
                show(app);
            }
            if (activeDockView == null || dockAppCtx == null) return;
            if (isExpanded) {
                collapse(dockAppCtx);
            } else {
                expand(dockAppCtx, true);
            }
        });
    }

    public static void collapseFromKeyboard(final Context ctx) {
        mainHandler.post(() -> {
            if (dockAppCtx != null && isExpanded) {
                collapse(dockAppCtx);
            }
        });
    }

    public static void pickPhraseByNumber(final Context ctx, final int num1to9) {
        if (ctx == null || num1to9 < 1 || num1to9 > 9) return;
        mainHandler.post(() -> {
            if (!isKeyboardPickActive()) return;
            Context targetCtx = dockAppCtx != null ? dockAppCtx : ctx.getApplicationContext();
            List<PhraseStore.Phrase> list = PhraseStore.load(targetCtx);
            int idx = num1to9 - 1;
            if (idx >= 0 && idx < list.size()) {
                PhraseStore.Phrase item = list.get(idx);
                collapse(targetCtx);
                try {
                    ShortcutAccessibilityService.insertTextAtCursor(targetCtx, item.content);
                } catch (Throwable t) {
                    Toast.makeText(targetCtx, "已复制常用语", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    public static synchronized void show(Context ctx) {
        if (ctx == null) return;
        MainActivity.installCrashHandler(ctx);
        final Context app = UiKit.themedOverlayContext(ctx);
        if (!Settings.canDrawOverlays(app)) return;

        boolean nowDark = UiKit.isDark(app);
        if (activeDockView != null && lastDockDark != nowDark) {
            hide();
        }
        if (activeDockView != null) {
            dockAppCtx = app;
            renderPhraseItems(app);
            return;
        }
        lastDockDark = nowDark;

        dockAppCtx = app;
        final WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;

        DisplayMetrics dm = app.getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;
        int statusBarH = MainActivity.getStatusBarHeight(app);
        boolean isLand = screenW > screenH;
        String prefix = isLand ? "dock_l_" : "dock_p_";

        SharedPreferences sp = app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        int defX = Math.max(0, screenW - MainActivity.dp(app, 96));
        int defY = Math.round(screenH * 0.42f);
        collapsedX = MainActivity.clamp(sp.getInt(prefix + "x", defX), 0, Math.max(0, screenW - MainActivity.dp(app, 84)));
        collapsedY = MainActivity.clamp(sp.getInt(prefix + "y", defY), statusBarH, Math.max(statusBarH, screenH - MainActivity.dp(app, 52)));

        int overlayType = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = collapsedX;
        lp.y = collapsedY;

        DockRootLayout root = new DockRootLayout(app);
        root.setOrientation(LinearLayout.VERTICAL);

        collapsedView = buildCollapsedPill(app);
        expandedView = buildExpandedPanel(app);
        expandedView.setVisibility(View.GONE);
        isExpanded = false;
        keyboardPickMode = false;
        isIdleTucked = false;

        root.addView(collapsedView);
        root.addView(expandedView);

        root.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_OUTSIDE && isExpanded) {
                collapse(app);
            }
            return false;
        });

        try {
            wm.addView(root, lp);
            activeDockView = root;
            activeDockWm = wm;
            activeDockLp = lp;
            renderPhraseItems(app);
            applyHealth();
            HealthReminder.pushDockNow();
            scheduleIdleTuck();
        } catch (Exception ignored) {
            activeDockView = null;
            activeDockWm = null;
            activeDockLp = null;
        }
    }

    public static void hide() {
        synchronized (PhraseDockManager.class) {
            mainHandler.removeCallbacks(hoverExpandRunnable);
            mainHandler.removeCallbacks(collapseRunnable);
            mainHandler.removeCallbacks(eyeCareTickRunnable);
            mainHandler.removeCallbacks(idleTuckRunnable);
            eyeCareHintUntil = 0L;
            if (activeDockView != null && activeDockWm != null) {
                try {
                    activeDockWm.removeView(activeDockView);
                } catch (Exception ignored) {
                }
            }
            activeDockView = null;
            activeDockWm = null;
            activeDockLp = null;
            collapsedView = null;
            expandedView = null;
            phrasesContainer = null;
            pinUnlockBtn = null;
            editResumeBtn = null;
            historyShortcutBtn = null;
            quickShotBtn = null;
            quickTimerBtn = null;
            moduleTimerBox = null;
            moduleTimerStatusTv = null;
            moduleTimerRunningRow = null;
            moduleTimerPauseBtn = null;
            modulePresetScroll = null;
            modulePresetRow = null;
            expandedTitleTv = null;
            stopBreath();
            pillView = null;
            pillLabelTv = null;
            pillBg = null;
            badgeView = null;
            healthRow = null;
            healthStatusTv = null;
            healthProgressBar = null;
            healthLeisureBtn = null;
            healthPostureBtn = null;
            quickDndBtn = null;
            dndPresetScroll = null;
            isExpanded = false;
            keyboardPickMode = false;
            isDraggingExpanded = false;
            isIdleTucked = false;
        }
    }

    /** level: 0 正常 1 预警/涂卡提示(橙) 2 到点(红) 3 暂停/模考(灰) 4 休息中(绿)；badge==null 隐藏角标；progress: 0..1 或 <0 隐藏进度条。 */
    public static void updateHealth(final String badge, final int level, final String status, final float progress) {
        lastBadge = badge;
        lastLevel = level;
        lastStatus = status;
        lastProgress = progress;
        mainHandler.post(PhraseDockManager::applyHealth);
    }

    public static void updateHealth(final String badge, final int level, final String status) {
        updateHealth(badge, level, status, -1f);
    }

    /** 触发护眼 20-20-20 悬浮球温和闪烁提醒（持续 20 秒，不抢焦点、不打断操作）。 */
    public static boolean triggerEyeCareHint() {
        if (activeDockView == null || pillView == null || badgeView == null) return false;
        eyeCareHintUntil = System.currentTimeMillis() + 20000L;
        mainHandler.removeCallbacks(eyeCareTickRunnable);
        mainHandler.post(eyeCareTickRunnable);
        return true;
    }

    private static void clearEyeCareHint() {
        if (eyeCareHintUntil == 0L) return;
        eyeCareHintUntil = 0L;
        mainHandler.removeCallbacks(eyeCareTickRunnable);
    }

    private static void tickEyeCareHint() {
        mainHandler.removeCallbacks(eyeCareTickRunnable);
        if (pillView == null || badgeView == null || pillBg == null) {
            eyeCareHintUntil = 0L;
            return;
        }
        long left = eyeCareHintUntil - System.currentTimeMillis();
        if (left <= 0L) {
            eyeCareHintUntil = 0L;
            applyHealth();
            return;
        }
        applyHealth();
        mainHandler.postDelayed(eyeCareTickRunnable, Math.min(1000L, left));
    }

    private static boolean isUrgentNoticeActive() {
        return eyeCareHintUntil > System.currentTimeMillis()
                || ModuleTimerManager.isUrgentWarning()
                || lastLevel == 1 || lastLevel == 2;
    }

    private static void scheduleIdleTuck() {
        mainHandler.removeCallbacks(idleTuckRunnable);
        if (activeDockView == null || pillView == null || isExpanded || isUrgentNoticeActive()) return;
        mainHandler.postDelayed(idleTuckRunnable, IDLE_TUCK_DELAY_MS);
    }

    private static int measurePillWidth(Context ctx) {
        if (pillView == null) return MainActivity.dp(ctx, 88);
        int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        pillView.measure(spec, spec);
        return Math.max(pillView.getMeasuredWidth(), MainActivity.dp(ctx, 36));
    }

    private static void applyIdleTuck() {
        if (activeDockView == null || pillView == null || pillLabelTv == null || activeDockLp == null || dockAppCtx == null) return;
        if (isExpanded || isUrgentNoticeActive()) return;
        Context ctx = dockAppCtx;
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int oldW = pillView.getWidth() > 0 ? pillView.getWidth() : measurePillWidth(ctx);
        boolean onRight = (collapsedX + oldW / 2) >= (dm.widthPixels / 2);

        // 收起文字为极简「💬」图标，完整保留右侧已学时长角标不被裁切
        isIdleTucked = true;
        pillLabelTv.setText("💬");
        pillView.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 7), MainActivity.dp(ctx, 9), MainActivity.dp(ctx, 8));
        int compactW = measurePillWidth(ctx);

        int targetX = onRight
                ? MainActivity.clamp(collapsedX + (oldW - compactW), 0, Math.max(0, dm.widthPixels - compactW))
                : MainActivity.clamp(collapsedX, 0, Math.max(0, dm.widthPixels - compactW));
        activeDockLp.x = targetX;
        try {
            if (activeDockWm != null) activeDockWm.updateViewLayout(activeDockView, activeDockLp);
        } catch (Exception ignored) {
        }

        pillView.animate().cancel();
        pillView.setTranslationX(0f);
        pillView.animate()
                .alpha(0.52f)
                .setDuration(220)
                .start();
    }

    private static void wakeFromIdleTuck() {
        mainHandler.removeCallbacks(idleTuckRunnable);
        if (pillView == null || pillLabelTv == null) return;
        boolean wasTucked = isIdleTucked;
        isIdleTucked = false;
        if (wasTucked && dockAppCtx != null) {
            Context ctx = dockAppCtx;
            pillLabelTv.setText("💬 常用语");
            pillView.setPadding(MainActivity.dp(ctx, 11), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 12), MainActivity.dp(ctx, 9));
            if (activeDockLp != null && activeDockWm != null && activeDockView != null && !isExpanded) {
                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                int fullW = measurePillWidth(ctx);
                activeDockLp.x = MainActivity.clamp(collapsedX, 0, Math.max(0, dm.widthPixels - fullW));
                try {
                    activeDockWm.updateViewLayout(activeDockView, activeDockLp);
                } catch (Exception ignored) {
                }
            }
        }
        if (wasTucked || pillView.getTranslationX() != 0f || pillView.getAlpha() < 0.99f) {
            pillView.animate().cancel();
            pillView.setTranslationX(0f);
            pillView.animate()
                    .alpha(1f)
                    .setDuration(140)
                    .start();
        }
    }

    private static void stopBreath() {
        if (breathAnim != null) {
            breathAnim.cancel();
            breathAnim = null;
        }
        if (pillView != null && !isIdleTucked) pillView.setAlpha(1f);
    }

    private static void applyHealth() {
        if (pillView == null || badgeView == null || pillBg == null || dockAppCtx == null) return;
        Context ctx = dockAppCtx;
        long eyeLeft = eyeCareHintUntil - System.currentTimeMillis();
        if (eyeLeft > 0L) {
            wakeFromIdleTuck();
            int secs = (int) Math.max(1L, (eyeLeft + 999L) / 1000L);
            badgeView.setText("👀 远眺" + secs + "s");
            badgeView.setVisibility(View.VISIBLE);
            pillBg.setStyle(
                    Color.parseColor("#E60F766E"),
                    Color.parseColor("#5EEAD4"),
                    Color.parseColor("#5EEAD4"),
                    Math.max(0f, Math.min(1f, eyeLeft / 20000f)),
                    true);
            if (breathAnim == null) {
                breathAnim = android.animation.ObjectAnimator.ofFloat(pillView, "alpha", 1f, 0.68f);
                breathAnim.setDuration(1100);
                breathAnim.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
                breathAnim.setRepeatMode(android.animation.ObjectAnimator.REVERSE);
                breathAnim.start();
            }
        } else if (ModuleTimerManager.isActive()) {
            String mBadge = ModuleTimerManager.getBadgeText();
            badgeView.setText(mBadge != null ? mBadge : "⏱");
            badgeView.setVisibility(View.VISIBLE);
            boolean urgent = ModuleTimerManager.isUrgentWarning();
            boolean paused = ModuleTimerManager.isPaused();
            String bg = urgent ? "#E6DC2626" : (paused ? "#E6475569" : "#E64338CA");
            String stroke = urgent ? "#FCA5A5" : (paused ? "#94A3B8" : "#A5B4FC");
            String barColor = urgent ? "#FDE047" : (paused ? "#CBD5E1" : "#C4B5FD");
            pillBg.setStyle(
                    Color.parseColor(bg),
                    Color.parseColor(stroke),
                    Color.parseColor(barColor),
                    ModuleTimerManager.getProgress(),
                    urgent || !paused);
            if (urgent) {
                wakeFromIdleTuck();
                if (breathAnim == null) {
                    breathAnim = android.animation.ObjectAnimator.ofFloat(pillView, "alpha", 1f, 0.58f);
                    breathAnim.setDuration(850);
                    breathAnim.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
                    breathAnim.setRepeatMode(android.animation.ObjectAnimator.REVERSE);
                    breathAnim.start();
                }
            } else {
                stopBreath();
                if (!isExpanded && !isIdleTucked) scheduleIdleTuck();
            }
        } else if (lastBadge == null) {
            badgeView.setVisibility(View.GONE);
            stopBreath();
            pillBg.setStyle(
                    Color.parseColor("#E61E293B"),
                    Color.parseColor("#60A5FA"),
                    Color.parseColor("#60A5FA"),
                    -1f,
                    false);
            if (!isExpanded && !isIdleTucked) scheduleIdleTuck();
        } else {
            badgeView.setText(lastBadge);
            badgeView.setVisibility(View.VISIBLE);
            String bg = "#E61E293B";
            String stroke = "#60A5FA";
            String barColor = "#60A5FA";
            boolean breath = false;
            boolean highlightFill = false;
            switch (lastLevel) {
                case 1:
                    bg = "#E6EA580C";
                    stroke = "#FDBA74";
                    barColor = "#FDE047";
                    breath = true;
                    highlightFill = true;
                    break;
                case 2:
                    bg = "#E6DC2626";
                    stroke = "#FCA5A5";
                    barColor = "#FECACA";
                    breath = true;
                    highlightFill = true;
                    break;
                case 3:
                    bg = "#E6475569";
                    stroke = "#94A3B8";
                    barColor = "#CBD5E1";
                    break;
                case 4:
                    bg = "#E6047857";
                    stroke = "#6EE7B7";
                    barColor = "#6EE7B7";
                    highlightFill = true;
                    break;
                default:
                    break;
            }
            pillBg.setStyle(
                    Color.parseColor(bg),
                    Color.parseColor(stroke),
                    Color.parseColor(barColor),
                    lastProgress,
                    highlightFill);
            if (breath) {
                wakeFromIdleTuck();
                if (breathAnim == null) {
                    breathAnim = android.animation.ObjectAnimator.ofFloat(pillView, "alpha", 1f, 0.58f);
                    breathAnim.setDuration(900);
                    breathAnim.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
                    breathAnim.setRepeatMode(android.animation.ObjectAnimator.REVERSE);
                    breathAnim.start();
                }
            } else {
                stopBreath();
                if (!isExpanded && !isIdleTucked) scheduleIdleTuck();
            }
        }
        if (healthRow != null) {
            healthRow.setVisibility(lastStatus == null ? View.GONE : View.VISIBLE);
            if (lastStatus != null && healthStatusTv != null) healthStatusTv.setText("⏱ " + lastStatus);
            if (healthProgressBar != null) {
                if (lastProgress >= 0f) {
                    healthProgressBar.setVisibility(View.VISIBLE);
                    int fillColor = Color.parseColor(
                            lastLevel == 1 ? "#EA580C"
                                    : lastLevel == 2 ? "#DC2626"
                                    : lastLevel == 4 ? "#059669"
                                    : lastLevel == 3 ? "#64748B"
                                    : "#2563EB");
                    healthProgressBar.setProgress(lastProgress, fillColor);
                } else {
                    healthProgressBar.setVisibility(View.GONE);
                }
            }
            if (healthLeisureBtn != null) {
                boolean leisure = HealthReminder.isLeisureMode();
                healthLeisureBtn.setText(leisure ? "📚 恢复" : "🎮 休闲");
                GradientDrawable lbg = new GradientDrawable();
                lbg.setColor(Color.parseColor(leisure ? UiKit.greenSoftBg(ctx) : UiKit.blueSoftBg(ctx)));
                lbg.setCornerRadius(MainActivity.dp(ctx, 8));
                healthLeisureBtn.setBackground(lbg);
                healthLeisureBtn.setTextColor(Color.parseColor(leisure ? UiKit.greenText(ctx) : UiKit.blueText(ctx)));
            }
            if (healthPostureBtn != null) {
                healthPostureBtn.setVisibility(HealthReminder.isPostureAltEnabled() ? View.VISIBLE : View.GONE);
            }
        }
        updateModuleTimerSection(ctx, false);
        refreshQuickBarStyles(ctx);
    }

    private static void setQuickBtnStyle(Context ctx, Button btn, String bgHex, String textHex) {
        if (btn == null || ctx == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(MainActivity.dp(ctx, 8));
        btn.setBackground(bg);
        btn.setTextColor(Color.parseColor(textHex));
    }

    /** 统一同步「截屏 / 掐表 / 模考」三个快捷按钮的选中高亮状态。 */
    private static void refreshQuickBarStyles(Context ctx) {
        if (ctx == null) return;
        boolean dark = UiKit.isDark(ctx);
        boolean timerRunning = ModuleTimerManager.isActive();
        boolean timerOpen = (modulePresetScroll != null && modulePresetScroll.getVisibility() == View.VISIBLE);
        boolean dndActive = HealthReminder.isDndActive();
        if (dndActive && dndPresetScroll != null) {
            dndPresetScroll.setVisibility(View.GONE);
        }
        boolean dndOpen = (!dndActive && dndPresetScroll != null && dndPresetScroll.getVisibility() == View.VISIBLE);

        if (quickShotBtn != null) {
            boolean shotActive = !timerOpen && !dndOpen;
            setQuickBtnStyle(ctx, quickShotBtn,
                    shotActive ? UiKit.bluePillBg(ctx) : UiKit.bgSubtle(ctx),
                    shotActive ? UiKit.bluePillText(ctx) : UiKit.textBody(ctx));
        }

        if (quickTimerBtn != null) {
            quickTimerBtn.setText(timerRunning ? "⏱ 计时中" : "⏱ 掐表");
            if (timerRunning) {
                setQuickBtnStyle(ctx, quickTimerBtn,
                        dark ? "#312E81" : "#E0E7FF",
                        dark ? "#C7D2FE" : "#3730A3");
            } else if (timerOpen) {
                setQuickBtnStyle(ctx, quickTimerBtn, UiKit.bluePillBg(ctx), UiKit.bluePillText(ctx));
            } else {
                setQuickBtnStyle(ctx, quickTimerBtn, UiKit.bgSubtle(ctx), UiKit.textBody(ctx));
            }
        }

        if (quickDndBtn != null) {
            quickDndBtn.setText(dndActive ? "🔔 恢复" : "🔕 模考");
            if (dndActive) {
                setQuickBtnStyle(ctx, quickDndBtn, UiKit.greenSoftBg(ctx), UiKit.greenText(ctx));
            } else if (dndOpen) {
                setQuickBtnStyle(ctx, quickDndBtn, UiKit.bluePillBg(ctx), UiKit.bluePillText(ctx));
            } else {
                setQuickBtnStyle(ctx, quickDndBtn, UiKit.bgSubtle(ctx), UiKit.textBody(ctx));
            }
        }
    }

    private static void updateModuleTimerSection(final Context ctx, boolean togglePresetsIfIdle) {
        if (moduleTimerBox == null || moduleTimerStatusTv == null || moduleTimerRunningRow == null
                || modulePresetScroll == null || modulePresetRow == null) return;
        boolean running = ModuleTimerManager.isActive();

        if (running) {
            moduleTimerBox.setVisibility(View.VISIBLE);
            moduleTimerStatusTv.setVisibility(View.VISIBLE);
            moduleTimerStatusTv.setText("⏱ " + ModuleTimerManager.getDetailStatus());
            moduleTimerRunningRow.setVisibility(View.VISIBLE);
            if (moduleTimerPauseBtn != null) {
                moduleTimerPauseBtn.setText(ModuleTimerManager.isPaused() ? "继续" : "暂停");
            }
            modulePresetScroll.setVisibility(View.GONE);
        } else {
            moduleTimerStatusTv.setVisibility(View.GONE);
            moduleTimerRunningRow.setVisibility(View.GONE);
            if (togglePresetsIfIdle) {
                boolean show = moduleTimerBox.getVisibility() != View.VISIBLE;
                if (show) {
                    rebuildModulePresetChips(ctx);
                    modulePresetScroll.setVisibility(View.VISIBLE);
                    moduleTimerBox.setVisibility(View.VISIBLE);
                } else {
                    modulePresetScroll.setVisibility(View.GONE);
                    moduleTimerBox.setVisibility(View.GONE);
                }
            } else {
                if (modulePresetScroll.getVisibility() == View.VISIBLE) {
                    rebuildModulePresetChips(ctx);
                } else {
                    moduleTimerBox.setVisibility(View.GONE);
                }
            }
        }
        refreshQuickBarStyles(ctx);
    }

    private static void rebuildModulePresetChips(final Context ctx) {
        if (modulePresetRow == null) return;
        modulePresetRow.removeAllViews();
        boolean dark = UiKit.isDark(ctx);
        List<ModuleTimerManager.ModulePreset> presets = ModuleTimerManager.loadPresets(ctx);
        for (int i = 0; i < presets.size(); i++) {
            final ModuleTimerManager.ModulePreset p = presets.get(i);
            Button pb = MainActivity.createActionButton(ctx, p.chipLabel(),
                    dark ? "#312E81" : "#EEF2FF", dark ? "#C7D2FE" : "#3730A3");
            pb.setTextSize(10.5f);
            pb.setMinWidth(0);
            pb.setMinimumWidth(0);
            pb.setPadding(MainActivity.dp(ctx, 8), 0, MainActivity.dp(ctx, 8), 0);
            pb.setOnClickListener(v -> {
                ModuleTimerManager.start(ctx, p.name, p.minutes);
                collapse(ctx);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, MainActivity.dp(ctx, 26));
            if (i > 0) lp.leftMargin = MainActivity.dp(ctx, 5);
            modulePresetRow.addView(pb, lp);
        }
        Button btnCfg = MainActivity.createActionButton(ctx, "⚙ 自定义", UiKit.bgSubtle(ctx), UiKit.textSub(ctx));
        btnCfg.setTextSize(10.5f);
        btnCfg.setMinWidth(0);
        btnCfg.setMinimumWidth(0);
        btnCfg.setPadding(MainActivity.dp(ctx, 8), 0, MainActivity.dp(ctx, 8), 0);
        btnCfg.setOnClickListener(v -> {
            collapse(ctx);
            try {
                Intent intent = new Intent(ctx.getApplicationContext(), HealthSettingsActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.getApplicationContext().startActivity(intent);
            } catch (Throwable ignored) {
            }
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, MainActivity.dp(ctx, 26));
        cLp.leftMargin = MainActivity.dp(ctx, 5);
        modulePresetRow.addView(btnCfg, cLp);
    }

    public static boolean setTemporarilyHidden(final boolean hidden) {
        final View view = activeDockView;
        if (view == null) return false;
        final boolean wasVisible = (view.getVisibility() == View.VISIBLE);
        Runnable task = () -> {
            if (activeDockView != null) {
                activeDockView.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
        return hidden && wasVisible;
    }

    private static View buildCollapsedPill(final Context ctx) {
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setElevation(MainActivity.dp(ctx, 8));
        pill.setPadding(MainActivity.dp(ctx, 11), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 12), MainActivity.dp(ctx, 9));

        PillProgressDrawable bg = new PillProgressDrawable(ctx);
        pill.setBackground(bg);

        TextView tv = new TextView(ctx);
        tv.setText("💬 常用语");
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(12.5f);
        tv.setTypeface(null, Typeface.BOLD);
        pill.addView(tv);
        pillLabelTv = tv;

        badgeView = new TextView(ctx);
        badgeView.setTextColor(Color.parseColor("#FDE68A"));
        badgeView.setTextSize(10.5f);
        badgeView.setTypeface(null, Typeface.BOLD);
        badgeView.setPadding(MainActivity.dp(ctx, 6), 0, 0, 0);
        badgeView.setVisibility(View.GONE);
        pill.addView(badgeView);
        pillView = pill;
        pillBg = bg;

        final int touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        final boolean[] gestureHandled = {false};

        final GestureDetector tapDetector = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (!gestureHandled[0] && !isExpanded) {
                    expand(ctx, false);
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                gestureHandled[0] = true;
                pill.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                ShortcutAccessibilityService.triggerAreaScreenshotFromUi(ctx);
                scheduleIdleTuck();
                return true;
            }
        });
        tapDetector.setIsLongpressEnabled(false);

        pill.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean moved;
            private final Runnable longPressShot = () -> {
                if (!moved && !isExpanded) {
                    gestureHandled[0] = true;
                    pill.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    ShortcutAccessibilityService.triggerAreaScreenshotFromUi(ctx);
                    scheduleIdleTuck();
                }
            };

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (activeDockLp == null || activeDockWm == null || activeDockView == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        mainHandler.removeCallbacks(hoverExpandRunnable);
                        mainHandler.removeCallbacks(longPressShot);
                        wakeFromIdleTuck();
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = activeDockLp.x;
                        startY = activeDockLp.y;
                        moved = false;
                        gestureHandled[0] = false;
                        mainHandler.postDelayed(longPressShot, LONG_PRESS_SHOT_MS);
                        tapDetector.onTouchEvent(e);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) {
                            moved = true;
                            mainHandler.removeCallbacks(longPressShot);
                        }
                        if (moved) {
                            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                            int maxX = Math.max(0, dm.widthPixels - Math.max(v.getWidth(), MainActivity.dp(ctx, 84)));
                            int maxY = Math.max(MainActivity.getStatusBarHeight(ctx), dm.heightPixels - Math.max(v.getHeight(), MainActivity.dp(ctx, 44)));
                            activeDockLp.x = MainActivity.clamp(startX + Math.round(dx), 0, maxX);
                            activeDockLp.y = MainActivity.clamp(startY + Math.round(dy), MainActivity.getStatusBarHeight(ctx), maxY);
                            collapsedX = activeDockLp.x;
                            collapsedY = activeDockLp.y;
                            try {
                                activeDockWm.updateViewLayout(activeDockView, activeDockLp);
                            } catch (Exception ignored) {
                            }
                        } else {
                            tapDetector.onTouchEvent(e);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        mainHandler.removeCallbacks(longPressShot);
                        if (moved) {
                            saveCollapsedPos(ctx, collapsedX, collapsedY);
                            scheduleIdleTuck();
                        } else if (!gestureHandled[0]) {
                            tapDetector.onTouchEvent(e);
                            scheduleIdleTuck();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        return pill;
    }

    private static View buildExpandedPanel(final Context ctx) {
        boolean dark = UiKit.isDark(ctx);
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setElevation(MainActivity.dp(ctx, 12));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor(UiKit.bgCard(ctx)));
        cardBg.setCornerRadius(MainActivity.dp(ctx, 12));
        cardBg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor(UiKit.border(ctx)));
        card.setBackground(cardBg);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 7), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 7));

        GradientDrawable headerBg = new GradientDrawable();
        headerBg.setColor(Color.parseColor(UiKit.blueSoftBg(ctx)));
        float r = MainActivity.dp(ctx, 12);
        headerBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        header.setBackground(headerBg);

        expandedTitleTv = new TextView(ctx);
        expandedTitleTv.setText("⠿ 💬 常用语（双击/长按球截屏）");
        expandedTitleTv.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
        expandedTitleTv.setTextSize(12f);
        expandedTitleTv.setTypeface(null, Typeface.BOLD);
        expandedTitleTv.setSingleLine(true);
        expandedTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(expandedTitleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final int touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        header.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (activeDockLp == null || activeDockWm == null || activeDockView == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        mainHandler.removeCallbacks(collapseRunnable);
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = activeDockLp.x;
                        startY = activeDockLp.y;
                        moved = false;
                        isDraggingExpanded = true;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) {
                            moved = true;
                        }
                        if (moved) {
                            mainHandler.removeCallbacks(collapseRunnable);
                            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                            int w = Math.max(activeDockView.getWidth(), MainActivity.dp(ctx, 220));
                            int h = Math.max(activeDockView.getHeight(), MainActivity.dp(ctx, 120));
                            int statusBarH = MainActivity.getStatusBarHeight(ctx);
                            int maxX = Math.max(0, dm.widthPixels - w);
                            int maxY = Math.max(statusBarH, dm.heightPixels - h);
                            activeDockLp.x = MainActivity.clamp(startX + Math.round(dx), 0, maxX);
                            activeDockLp.y = MainActivity.clamp(startY + Math.round(dy), statusBarH, maxY);
                            try {
                                activeDockWm.updateViewLayout(activeDockView, activeDockLp);
                            } catch (Exception ignored) {
                            }
                            syncCollapsedAnchorFromExpanded(ctx, w);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        isDraggingExpanded = false;
                        if (moved) {
                            saveCollapsedPos(ctx, collapsedX, collapsedY);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        Button btnManage = MainActivity.createActionButton(ctx, "管理", UiKit.bluePillBg(ctx), UiKit.bluePillText(ctx));
        btnManage.setTextSize(11.5f);
        btnManage.setMinWidth(0);
        btnManage.setMinimumWidth(0);
        btnManage.setPadding(MainActivity.dp(ctx, 8), 0, MainActivity.dp(ctx, 8), 0);
        btnManage.setOnClickListener(v -> {
            collapse(ctx);
            try {
                Intent i = new Intent(ctx.getApplicationContext(), PhraseManagerActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.getApplicationContext().startActivity(i);
            } catch (Throwable t) {
                Toast.makeText(ctx, "❌ 打开管理页失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
        LinearLayout.LayoutParams mgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, MainActivity.dp(ctx, 26));
        mgLp.rightMargin = MainActivity.dp(ctx, 6);
        header.addView(btnManage, mgLp);

        TextView btnCollapse = new TextView(ctx);
        btnCollapse.setText("✕");
        btnCollapse.setTextColor(Color.parseColor(UiKit.textSub(ctx)));
        btnCollapse.setTextSize(15);
        btnCollapse.setPadding(MainActivity.dp(ctx, 6), 0, MainActivity.dp(ctx, 4), 0);
        btnCollapse.setOnClickListener(v -> collapse(ctx));
        header.addView(btnCollapse);

        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 快捷工具条：一键区域截屏 + 模块掐表 + 模考免打扰
        LinearLayout quickBar = new LinearLayout(ctx);
        quickBar.setOrientation(LinearLayout.HORIZONTAL);
        quickBar.setGravity(Gravity.CENTER_VERTICAL);
        quickBar.setBaselineAligned(false);
        quickBar.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 6), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 2));

        quickShotBtn = MainActivity.createActionButton(ctx, "📸 截屏", UiKit.bluePillBg(ctx), UiKit.bluePillText(ctx));
        quickShotBtn.setTextSize(11.5f);
        quickShotBtn.setSingleLine(true);
        quickShotBtn.setGravity(Gravity.CENTER);
        quickShotBtn.setPadding(MainActivity.dp(ctx, 4), 0, MainActivity.dp(ctx, 4), 0);
        quickShotBtn.setMinWidth(0);
        quickShotBtn.setMinimumWidth(0);
        quickShotBtn.setOnClickListener(v -> {
            collapse(ctx);
            ShortcutAccessibilityService.triggerAreaScreenshotFromUi(ctx);
        });
        LinearLayout.LayoutParams shotLp = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 30), 1f);
        shotLp.rightMargin = MainActivity.dp(ctx, 5);
        quickBar.addView(quickShotBtn, shotLp);

        quickTimerBtn = MainActivity.createActionButton(ctx, "⏱ 掐表", UiKit.bgSubtle(ctx), UiKit.textBody(ctx));
        quickTimerBtn.setTextSize(11.5f);
        quickTimerBtn.setSingleLine(true);
        quickTimerBtn.setGravity(Gravity.CENTER);
        quickTimerBtn.setPadding(MainActivity.dp(ctx, 4), 0, MainActivity.dp(ctx, 4), 0);
        quickTimerBtn.setMinWidth(0);
        quickTimerBtn.setMinimumWidth(0);
        quickTimerBtn.setOnClickListener(v -> {
            if (dndPresetScroll != null) dndPresetScroll.setVisibility(View.GONE);
            updateModuleTimerSection(ctx, true);
        });
        LinearLayout.LayoutParams tmLp = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 30), 1f);
        tmLp.rightMargin = MainActivity.dp(ctx, 5);
        quickBar.addView(quickTimerBtn, tmLp);

        quickDndBtn = MainActivity.createActionButton(ctx, "🔕 模考", UiKit.bgSubtle(ctx), UiKit.textBody(ctx));
        quickDndBtn.setTextSize(11.5f);
        quickDndBtn.setSingleLine(true);
        quickDndBtn.setGravity(Gravity.CENTER);
        quickDndBtn.setPadding(MainActivity.dp(ctx, 4), 0, MainActivity.dp(ctx, 4), 0);
        quickDndBtn.setMinWidth(0);
        quickDndBtn.setMinimumWidth(0);
        quickDndBtn.setOnClickListener(v -> {
            if (HealthReminder.isDndActive()) {
                collapse(ctx);
                HealthReminder.cancelDnd();
            } else if (!HealthReminder.isEnabled(ctx)) {
                collapse(ctx);
                Toast.makeText(ctx, "请先在「久坐提醒」中开启提醒", Toast.LENGTH_SHORT).show();
            } else if (dndPresetScroll != null) {
                boolean willShow = dndPresetScroll.getVisibility() != View.VISIBLE;
                if (willShow && !ModuleTimerManager.isActive()) {
                    if (modulePresetScroll != null) modulePresetScroll.setVisibility(View.GONE);
                    if (moduleTimerBox != null) moduleTimerBox.setVisibility(View.GONE);
                }
                dndPresetScroll.setVisibility(willShow ? View.VISIBLE : View.GONE);
                refreshQuickBarStyles(ctx);
            }
        });
        quickBar.addView(quickDndBtn, new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 30), 1f));
        refreshQuickBarStyles(ctx);

        card.addView(quickBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 模块掐表区（运行中自动展开显示计时/记一题；空闲时点击「⏱ 掐表」展开自定义模块预设）
        moduleTimerBox = new LinearLayout(ctx);
        moduleTimerBox.setOrientation(LinearLayout.VERTICAL);
        moduleTimerBox.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 5), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 5));
        moduleTimerBox.setBackgroundColor(Color.parseColor(dark ? "#1B1E3B" : "#EEF2FF"));

        moduleTimerStatusTv = new TextView(ctx);
        moduleTimerStatusTv.setTextColor(Color.parseColor(dark ? "#C7D2FE" : "#3730A3"));
        moduleTimerStatusTv.setTextSize(11.5f);
        moduleTimerStatusTv.setTypeface(null, Typeface.BOLD);
        moduleTimerBox.addView(moduleTimerStatusTv);

        moduleTimerRunningRow = new LinearLayout(ctx);
        moduleTimerRunningRow.setOrientation(LinearLayout.HORIZONTAL);
        moduleTimerRunningRow.setGravity(Gravity.CENTER_VERTICAL);

        Button btnAddQ = MainActivity.createActionButton(ctx, "+1 题", UiKit.BLUE, "#FFFFFF");
        btnAddQ.setTextSize(11f);
        btnAddQ.setMinWidth(0);
        btnAddQ.setMinimumWidth(0);
        btnAddQ.setOnClickListener(v -> ModuleTimerManager.recordQuestion(ctx));
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 27), 1.1f);
        qLp.rightMargin = MainActivity.dp(ctx, 5);
        moduleTimerRunningRow.addView(btnAddQ, qLp);

        moduleTimerPauseBtn = MainActivity.createActionButton(ctx, "暂停", UiKit.bgCard(ctx), UiKit.textBody(ctx));
        moduleTimerPauseBtn.setTextSize(11f);
        moduleTimerPauseBtn.setMinWidth(0);
        moduleTimerPauseBtn.setMinimumWidth(0);
        moduleTimerPauseBtn.setOnClickListener(v -> ModuleTimerManager.togglePause(ctx));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 27), 1f);
        pLp.rightMargin = MainActivity.dp(ctx, 5);
        moduleTimerRunningRow.addView(moduleTimerPauseBtn, pLp);

        Button btnStopTimer = MainActivity.createActionButton(ctx, "结束", UiKit.redSoftBg(ctx), UiKit.redText(ctx));
        btnStopTimer.setTextSize(11f);
        btnStopTimer.setMinWidth(0);
        btnStopTimer.setMinimumWidth(0);
        btnStopTimer.setOnClickListener(v -> ModuleTimerManager.stop(ctx));
        moduleTimerRunningRow.addView(btnStopTimer, new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 27), 0.9f));

        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = MainActivity.dp(ctx, 5);
        moduleTimerBox.addView(moduleTimerRunningRow, mrLp);

        modulePresetScroll = new HorizontalScrollView(ctx);
        modulePresetScroll.setHorizontalScrollBarEnabled(false);
        modulePresetRow = new LinearLayout(ctx);
        modulePresetRow.setOrientation(LinearLayout.HORIZONTAL);
        modulePresetRow.setGravity(Gravity.CENTER_VERTICAL);
        modulePresetScroll.addView(modulePresetRow);
        moduleTimerBox.addView(modulePresetScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        moduleTimerBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams mtbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mtbLp.topMargin = MainActivity.dp(ctx, 4);
        card.addView(moduleTimerBox, mtbLp);

        // 若有后台编辑中的图片，提供一键返回入口（切去其他 App 后随时继续标注）
        editResumeBtn = MainActivity.createActionButton(ctx, "✎ 返回正在编辑的图片",
                UiKit.blueSoftBg(ctx), UiKit.blueText(ctx));
        editResumeBtn.setTextSize(11.5f);
        editResumeBtn.setOnClickListener(v -> {
            collapse(ctx);
            try {
                Intent i = new Intent(ctx.getApplicationContext(), RedactActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                i.putExtra(RedactActivity.EXTRA_RESUME_EDIT, true);
                ctx.getApplicationContext().startActivity(i);
            } catch (Throwable ignored) {
            }
        });
        LinearLayout.LayoutParams erLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, MainActivity.dp(ctx, 28));
        erLp.leftMargin = MainActivity.dp(ctx, 8);
        erLp.rightMargin = MainActivity.dp(ctx, 8);
        erLp.topMargin = MainActivity.dp(ctx, 4);
        editResumeBtn.setVisibility(RedactActivity.isBackgroundSessionActive() ? View.VISIBLE : View.GONE);
        card.addView(editResumeBtn, erLp);

        // 若内存中有最近识别历史，提供一键重新打开核对浮窗入口（误关浮窗秒找回）
        historyShortcutBtn = MainActivity.createActionButton(ctx,
                "🕘 回看最近识别（" + OcrHistoryStore.count() + " 条）",
                UiKit.bgSubtle(ctx), UiKit.textBody(ctx));
        historyShortcutBtn.setTextSize(11.5f);
        historyShortcutBtn.setOnClickListener(v -> {
            collapse(ctx);
            try {
                Intent i = new Intent(ctx.getApplicationContext(), MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                i.putExtra(MainActivity.EXTRA_REOPEN_HISTORY, true);
                ctx.getApplicationContext().startActivity(i);
            } catch (Throwable ignored) {
            }
        });
        LinearLayout.LayoutParams hsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, MainActivity.dp(ctx, 28));
        hsLp.leftMargin = MainActivity.dp(ctx, 8);
        hsLp.rightMargin = MainActivity.dp(ctx, 8);
        hsLp.topMargin = MainActivity.dp(ctx, 4);
        historyShortcutBtn.setVisibility(OcrHistoryStore.count() > 0 ? View.VISIBLE : View.GONE);
        card.addView(historyShortcutBtn, hsLp);

        // 若有穿透锁定的贴图，提供一键解锁入口
        pinUnlockBtn = MainActivity.createActionButton(ctx, "🔓 解锁全部穿透贴图",
                dark ? "#134E4A" : "#CCFBF1", dark ? "#5EEAD4" : "#0F766E");
        pinUnlockBtn.setTextSize(11.5f);
        pinUnlockBtn.setOnClickListener(v -> {
            collapse(ctx);
            PinOverlayManager.unlockAll();
        });
        LinearLayout.LayoutParams puLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, MainActivity.dp(ctx, 28));
        puLp.leftMargin = MainActivity.dp(ctx, 8);
        puLp.rightMargin = MainActivity.dp(ctx, 8);
        puLp.topMargin = MainActivity.dp(ctx, 4);
        pinUnlockBtn.setVisibility(PinOverlayManager.hasLockedPins() ? View.VISIBLE : View.GONE);
        card.addView(pinUnlockBtn, puLp);

        // 模考免打扰多场景快捷横滑行
        dndPresetScroll = new HorizontalScrollView(ctx);
        dndPresetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout dndPresetRow = new LinearLayout(ctx);
        dndPresetRow.setOrientation(LinearLayout.HORIZONTAL);
        dndPresetRow.setGravity(Gravity.CENTER_VERTICAL);
        dndPresetRow.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 4), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 2));
        for (int i = 0; i < HealthReminder.EXAM_DND_PRESETS.length; i++) {
            final HealthReminder.ExamDndPreset p = HealthReminder.EXAM_DND_PRESETS[i];
            Button pb = MainActivity.createActionButton(ctx, p.name + " " + p.minutes + "m",
                    UiKit.amberSoftBg(ctx), UiKit.amberText(ctx));
            pb.setTextSize(10.5f);
            pb.setMinWidth(0);
            pb.setMinimumWidth(0);
            pb.setPadding(MainActivity.dp(ctx, 8), 0, MainActivity.dp(ctx, 8), 0);
            pb.setOnClickListener(v -> {
                dndPresetScroll.setVisibility(View.GONE);
                collapse(ctx);
                HealthReminder.startDnd(p.minutes, p.name);
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, MainActivity.dp(ctx, 26));
            if (i > 0) plp.leftMargin = MainActivity.dp(ctx, 5);
            dndPresetRow.addView(pb, plp);
        }
        dndPresetScroll.addView(dndPresetRow);
        dndPresetScroll.setVisibility(View.GONE);
        card.addView(dndPresetScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        MaxHeightScrollView scroll = new MaxHeightScrollView(ctx, MainActivity.dp(ctx, 280));
        scroll.setVerticalScrollBarEnabled(true);
        phrasesContainer = new LinearLayout(ctx);
        phrasesContainer.setOrientation(LinearLayout.VERTICAL);
        phrasesContainer.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 6), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 8));
        scroll.addView(phrasesContainer);

        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        healthRow = new LinearLayout(ctx);
        healthRow.setOrientation(LinearLayout.VERTICAL);
        healthRow.setPadding(MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 6), MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 8));
        healthRow.setBackgroundColor(Color.parseColor(dark ? "#2B1D12" : "#FFF7ED"));
        healthStatusTv = new TextView(ctx);
        healthStatusTv.setTextColor(Color.parseColor(dark ? "#FDBA74" : "#9A3412"));
        healthStatusTv.setTextSize(12);
        healthRow.addView(healthStatusTv);

        healthProgressBar = new HealthProgressBar(ctx);
        LinearLayout.LayoutParams hpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, MainActivity.dp(ctx, 5));
        hpLp.topMargin = MainActivity.dp(ctx, 5);
        healthRow.addView(healthProgressBar, hpLp);
        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER_VERTICAL);
        btns.setBaselineAligned(false);

        healthLeisureBtn = MainActivity.createActionButton(ctx, "🎮 休闲",
                UiKit.blueSoftBg(ctx), UiKit.blueText(ctx));
        healthLeisureBtn.setTextSize(11.5f);
        healthLeisureBtn.setSingleLine(true);
        healthLeisureBtn.setEllipsize(TextUtils.TruncateAt.END);
        healthLeisureBtn.setGravity(Gravity.CENTER);
        healthLeisureBtn.setPadding(MainActivity.dp(ctx, 4), 0, MainActivity.dp(ctx, 4), 0);
        healthLeisureBtn.setMinWidth(0);
        healthLeisureBtn.setMinimumWidth(0);
        healthLeisureBtn.setOnClickListener(v -> {
            collapse(ctx);
            HealthReminder.toggleLeisureMode(ctx);
        });
        LinearLayout.LayoutParams lBtnLp = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 30), 1.1f);
        btns.addView(healthLeisureBtn, lBtnLp);

        String[] names = {"休息", "重置", "坐/站"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Button b = MainActivity.createActionButton(ctx, names[i],
                    dark ? "#431407" : "#FED7AA", dark ? "#FDBA74" : "#9A3412");
            b.setTextSize(11.5f);
            b.setSingleLine(true);
            b.setEllipsize(TextUtils.TruncateAt.END);
            b.setGravity(Gravity.CENTER);
            b.setPadding(MainActivity.dp(ctx, 4), 0, MainActivity.dp(ctx, 4), 0);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            if (i == 2) {
                b.setTag("posture");
                healthPostureBtn = b;
                b.setVisibility(HealthReminder.isPostureAltEnabled() ? View.VISIBLE : View.GONE);
            }
            b.setOnClickListener(v -> {
                collapse(ctx);
                if (idx == 0) HealthReminder.manualRest();
                else if (idx == 1) HealthReminder.resetTimer();
                else HealthReminder.togglePosture(ctx);
            });
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 30), 1f);
            bl.leftMargin = MainActivity.dp(ctx, 5);
            btns.addView(b, bl);
        }
        LinearLayout.LayoutParams btnsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnsLp.topMargin = MainActivity.dp(ctx, 5);
        healthRow.addView(btns, btnsLp);
        healthRow.setVisibility(View.GONE);
        card.addView(healthRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private static void renderPhraseItems(final Context ctx) {
        if (phrasesContainer == null) return;
        phrasesContainer.removeAllViews();
        if (expandedTitleTv != null) {
            expandedTitleTv.setText(keyboardPickMode
                    ? "⌨️ 按数字 1~9 直接插入 · Esc 收起"
                    : "⠿ 💬 常用语（双击/长按球截屏）");
        }
        if (pinUnlockBtn != null) {
            pinUnlockBtn.setVisibility(PinOverlayManager.hasLockedPins() ? View.VISIBLE : View.GONE);
        }
        if (editResumeBtn != null) {
            editResumeBtn.setVisibility(RedactActivity.isBackgroundSessionActive() ? View.VISIBLE : View.GONE);
        }
        if (historyShortcutBtn != null) {
            int cnt = OcrHistoryStore.count();
            historyShortcutBtn.setVisibility(cnt > 0 ? View.VISIBLE : View.GONE);
            if (cnt > 0) historyShortcutBtn.setText("🕘 回看最近识别（" + cnt + " 条）");
        }
        updateModuleTimerSection(ctx, false);
        List<PhraseStore.Phrase> list = PhraseStore.load(ctx);
        if (list.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("暂无常用语，点击右上角「管理」添加");
            empty.setTextColor(Color.parseColor(UiKit.textSub(ctx)));
            empty.setTextSize(12.5f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 18), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 18));
            phrasesContainer.addView(empty);
            return;
        }

        for (int i = 0; i < list.size(); i++) {
            final PhraseStore.Phrase item = list.get(i);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 8));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor(UiKit.bgSurface(ctx)));
            bg.setCornerRadius(MainActivity.dp(ctx, 8));
            bg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor(UiKit.border(ctx)));
            row.setBackground(bg);

            // 键盘模式（Alt+Q）下在前 9 条左侧显示 1~9 快捷键数字徽标
            if (keyboardPickMode && i < 9) {
                TextView numBadge = new TextView(ctx);
                numBadge.setText(String.valueOf(i + 1));
                numBadge.setTextColor(Color.WHITE);
                numBadge.setTextSize(11f);
                numBadge.setTypeface(null, Typeface.BOLD);
                numBadge.setGravity(Gravity.CENTER);
                numBadge.setBackground(UiKit.rounded(ctx, UiKit.BLUE, 6, null));
                LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(MainActivity.dp(ctx, 20), MainActivity.dp(ctx, 20));
                nLp.rightMargin = MainActivity.dp(ctx, 8);
                row.addView(numBadge, nLp);
            }

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);

            if (!item.title.trim().isEmpty()) {
                TextView tvTitle = new TextView(ctx);
                tvTitle.setText(item.title.trim());
                tvTitle.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
                tvTitle.setTextSize(13);
                tvTitle.setTypeface(null, Typeface.BOLD);
                tvTitle.setSingleLine(true);
                tvTitle.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(tvTitle);
            }

            TextView tvBody = new TextView(ctx);
            tvBody.setText(item.content);
            tvBody.setTextColor(Color.parseColor(item.title.trim().isEmpty() ? UiKit.textMain(ctx) : UiKit.textSub(ctx)));
            tvBody.setTextSize(12.5f);
            tvBody.setMaxLines(2);
            tvBody.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(tvBody);

            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(v -> {
                collapse(ctx);
                try {
                    ShortcutAccessibilityService.insertTextAtCursor(ctx, item.content);
                } catch (Throwable t) {
                    Toast.makeText(ctx, "已复制常用语", Toast.LENGTH_SHORT).show();
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < list.size() - 1) lp.bottomMargin = MainActivity.dp(ctx, 6);
            phrasesContainer.addView(row, lp);
        }
    }

    private static void expand(Context ctx, boolean fromKeyboard) {
        if (activeDockView == null || activeDockWm == null || activeDockLp == null
                || collapsedView == null || expandedView == null || isExpanded) return;
        try {
            mainHandler.removeCallbacks(hoverExpandRunnable);
            mainHandler.removeCallbacks(collapseRunnable);
            mainHandler.removeCallbacks(idleTuckRunnable);
            wakeFromIdleTuck();
            clearEyeCareHint();
            if (dndPresetScroll != null) dndPresetScroll.setVisibility(View.GONE);
            if (modulePresetScroll != null && !ModuleTimerManager.isActive()) {
                modulePresetScroll.setVisibility(View.GONE);
                if (moduleTimerBox != null) moduleTimerBox.setVisibility(View.GONE);
            }
            keyboardPickMode = fromKeyboard;

            collapsedX = activeDockLp.x;
            collapsedY = activeDockLp.y;

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int screenW = dm.widthPixels;
            int screenH = dm.heightPixels;
            int statusBarH = MainActivity.getStatusBarHeight(ctx);

            int panelW = MainActivity.clamp(MainActivity.dp(ctx, 276), MainActivity.dp(ctx, 224), screenW - MainActivity.dp(ctx, 24));
            ViewGroup.LayoutParams evLp = expandedView.getLayoutParams();
            if (evLp != null) {
                evLp.width = panelW;
                expandedView.setLayoutParams(evLp);
            }

            renderPhraseItems(ctx);

            int colW = (collapsedView.getWidth() > 0)
                    ? collapsedView.getWidth()
                    : MainActivity.dp(ctx, 88);
            int targetX = (collapsedX + colW / 2 > screenW / 2)
                    ? (collapsedX + colW - panelW)
                    : collapsedX;
            targetX = MainActivity.clamp(targetX, MainActivity.dp(ctx, 8), Math.max(MainActivity.dp(ctx, 8), screenW - panelW - MainActivity.dp(ctx, 8)));
            int targetY = MainActivity.clamp(collapsedY, statusBarH + MainActivity.dp(ctx, 4), Math.max(statusBarH + MainActivity.dp(ctx, 4), screenH - MainActivity.dp(ctx, 330)));

            collapsedView.setVisibility(View.GONE);
            expandedView.setVisibility(View.VISIBLE);
            isExpanded = true;

            activeDockLp.x = targetX;
            activeDockLp.y = targetY;
            activeDockWm.updateViewLayout(activeDockView, activeDockLp);
        } catch (Throwable t) {
            Toast.makeText(ctx, "❌ 展开常用语失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static void collapse(Context ctx) {
        if (activeDockView == null || activeDockWm == null || activeDockLp == null
                || collapsedView == null || expandedView == null || !isExpanded) return;
        mainHandler.removeCallbacks(hoverExpandRunnable);
        mainHandler.removeCallbacks(collapseRunnable);

        expandedView.setVisibility(View.GONE);
        if (dndPresetScroll != null) dndPresetScroll.setVisibility(View.GONE);
        collapsedView.setVisibility(View.VISIBLE);
        isExpanded = false;
        keyboardPickMode = false;

        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;
        int statusBarH = MainActivity.getStatusBarHeight(ctx);

        activeDockLp.x = MainActivity.clamp(collapsedX, 0, Math.max(0, screenW - MainActivity.dp(ctx, 84)));
        activeDockLp.y = MainActivity.clamp(collapsedY, statusBarH, Math.max(statusBarH, screenH - MainActivity.dp(ctx, 52)));
        try {
            activeDockWm.updateViewLayout(activeDockView, activeDockLp);
        } catch (Exception ignored) {
        }
        scheduleIdleTuck();
    }

    private static void syncCollapsedAnchorFromExpanded(Context ctx, int panelW) {
        if (activeDockLp == null) return;
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int colW = (collapsedView != null && collapsedView.getWidth() > 0)
                ? collapsedView.getWidth()
                : MainActivity.dp(ctx, 88);
        int maxColX = Math.max(0, dm.widthPixels - colW);
        int statusBarH = MainActivity.getStatusBarHeight(ctx);
        int maxColY = Math.max(statusBarH, dm.heightPixels - MainActivity.dp(ctx, 52));
        int anchorX = (activeDockLp.x + panelW / 2 > dm.widthPixels / 2)
                ? (activeDockLp.x + panelW - colW)
                : activeDockLp.x;
        collapsedX = MainActivity.clamp(anchorX, 0, maxColX);
        collapsedY = MainActivity.clamp(activeDockLp.y, statusBarH, maxColY);
    }

    private static void saveCollapsedPos(Context ctx, int x, int y) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        String prefix = (dm.widthPixels > dm.heightPixels) ? "dock_l_" : "dock_p_";
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(prefix + "x", x)
                .putInt(prefix + "y", y)
                .apply();
    }

    private static class DockRootLayout extends LinearLayout {
        DockRootLayout(Context context) {
            super(context);
        }

        @Override
        public boolean dispatchHoverEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_HOVER_ENTER:
                    mainHandler.removeCallbacks(collapseRunnable);
                    wakeFromIdleTuck();
                    if (!isExpanded) {
                        mainHandler.removeCallbacks(hoverExpandRunnable);
                        mainHandler.postDelayed(hoverExpandRunnable, 350);
                    }
                    break;
                case MotionEvent.ACTION_HOVER_MOVE:
                    mainHandler.removeCallbacks(collapseRunnable);
                    break;
                case MotionEvent.ACTION_HOVER_EXIT:
                    mainHandler.removeCallbacks(hoverExpandRunnable);
                    if (isExpanded && !isDraggingExpanded && !keyboardPickMode) {
                        mainHandler.removeCallbacks(collapseRunnable);
                        mainHandler.postDelayed(collapseRunnable, 360);
                    } else if (!isExpanded) {
                        scheduleIdleTuck();
                    }
                    break;
            }
            return super.dispatchHoverEvent(event);
        }
    }

    private static class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context context, int maxHeightPx) {
            super(context);
            this.maxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int clampedSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, clampedSpec);
        }
    }

    /** 悬浮球背景：圆角胶囊 + 裁剪贴合的底部进度条与微亮填充。 */
    private static class PillProgressDrawable extends Drawable {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillOverlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path clipPath = new Path();
        private final float radiusPx;
        private final float strokePx;
        private final float barHeightPx;
        private float progress = -1f;
        private boolean highlightFill = false;

        PillProgressDrawable(Context ctx) {
            radiusPx = MainActivity.dp(ctx, 20);
            strokePx = MainActivity.dp(ctx, 1);
            barHeightPx = Math.max(MainActivity.dp(ctx, 3), Math.round(3.5f * ctx.getResources().getDisplayMetrics().density));
            bgPaint.setStyle(Paint.Style.FILL);
            bgPaint.setColor(Color.parseColor("#E61E293B"));
            fillOverlayPaint.setStyle(Paint.Style.FILL);
            fillOverlayPaint.setColor(Color.argb(46, 255, 255, 255));
            trackPaint.setStyle(Paint.Style.FILL);
            trackPaint.setColor(Color.argb(60, 255, 255, 255));
            barPaint.setStyle(Paint.Style.FILL);
            barPaint.setColor(Color.parseColor("#60A5FA"));
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(strokePx);
            strokePaint.setColor(Color.parseColor("#60A5FA"));
        }

        void setStyle(int bgColor, int strokeColor, int barColor, float progress, boolean highlightFill) {
            bgPaint.setColor(bgColor);
            strokePaint.setColor(strokeColor);
            barPaint.setColor(barColor);
            this.progress = progress;
            this.highlightFill = highlightFill;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float inset = strokePx * 0.5f;
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);

            canvas.drawRoundRect(rect, radiusPx, radiusPx, bgPaint);

            if (progress >= 0f) {
                float p = Math.max(0f, Math.min(1f, progress));
                clipPath.reset();
                clipPath.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW);
                int save = canvas.save();
                canvas.clipPath(clipPath);

                float fillRight = rect.left + rect.width() * p;
                if (highlightFill && p > 0f) {
                    canvas.drawRect(rect.left, rect.top, fillRight, rect.bottom, fillOverlayPaint);
                }
                float barTop = rect.bottom - barHeightPx;
                canvas.drawRect(rect.left, barTop, rect.right, rect.bottom, trackPaint);
                if (p > 0f) {
                    canvas.drawRect(rect.left, barTop, fillRight, rect.bottom, barPaint);
                }
                canvas.restoreToCount(save);
            }

            canvas.drawRoundRect(rect, radiusPx, radiusPx, strokePaint);
        }

        @Override
        public void setAlpha(int alpha) {
            bgPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            bgPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** 展开面板内的圆角水平进度条。 */
    private static class HealthProgressBar extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float progress = 0f;

        HealthProgressBar(Context ctx) {
            super(ctx);
            trackPaint.setColor(Color.parseColor(UiKit.isDark(ctx) ? "#431407" : "#FED7AA"));
            fillPaint.setColor(Color.parseColor("#EA580C"));
        }

        void setProgress(float progress, int fillColor) {
            this.progress = Math.max(0f, Math.min(1f, progress));
            fillPaint.setColor(fillColor);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h * 0.5f;
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, r, r, trackPaint);
            if (progress > 0f) {
                float fw = Math.max(h, w * progress);
                rect.set(0, 0, Math.min(w, fw), h);
                canvas.drawRoundRect(rect, r, r, fillPaint);
            }
        }
    }
}

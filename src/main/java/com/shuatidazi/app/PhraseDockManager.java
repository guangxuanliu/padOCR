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
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public class PhraseDockManager {
    private static final long IDLE_PARK_DELAY_MS = 3000L;
    private static final long DOUBLE_TAP_WINDOW_MS = 220L;
    private static final long LONG_PRESS_SHOT_MS = 360L;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static DockRootLayout activeDockView;
    private static WindowManager activeDockWm;
    private static WindowManager.LayoutParams activeDockLp;
    private static Context dockAppCtx;

    private static View collapsedView;
    private static View expandedView;
    private static LinearLayout phrasesContainer;
    private static Button btnUnlockPins;
    private static boolean isExpanded = false;
    private static boolean isDraggingExpanded = false;
    private static boolean temporaryForKeyboard = false;
    private static boolean isParked = false;
    private static int collapsedX = 0;
    private static int collapsedY = 0;

    // ---- 健康提醒 / 考场涂卡提醒联动 ----
    private static LinearLayout pillView;
    private static PillProgressDrawable pillBg;
    private static TextView badgeView;
    private static LinearLayout healthRow;
    private static TextView healthStatusTv;
    private static HealthProgressBar healthProgressBar;
    private static Button quickDndBtn;
    private static LinearLayout dndPresetRow;
    private static android.animation.ObjectAnimator breathAnim;
    private static String lastBadge = null;
    private static int lastLevel = 0;
    private static String lastStatus = null;
    private static float lastProgress = -1f;
    private static long eyeCareHintUntil = 0L;
    private static long examWarnHintUntil = 0L;
    private static String examWarnText = "⚠️ 剩15m 注意涂卡/收尾";

    private static final Runnable eyeCareTickRunnable = PhraseDockManager::tickSpecialHints;
    private static final Runnable idleParkRunnable = PhraseDockManager::parkPillToEdge;

    private static final Runnable hoverExpandRunnable = () -> {
        if (dockAppCtx != null && activeDockView != null && !isExpanded) {
            unparkPill(true);
            expand(dockAppCtx);
        }
    };

    private static final Runnable collapseRunnable = () -> {
        if (dockAppCtx != null && activeDockView != null && isExpanded) {
            collapse(dockAppCtx);
        }
    };

    public static void syncWithPreference(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        boolean enabled = sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true);
        if (enabled && Settings.canDrawOverlays(app)) {
            temporaryForKeyboard = false;
            show(app);
        } else if (!temporaryForKeyboard) {
            hide();
        }
    }

    public static void refreshIfVisible(Context ctx) {
        if (activeDockView == null) return;
        mainHandler.post(() -> {
            if (dockAppCtx != null && phrasesContainer != null) {
                renderPhraseItems(dockAppCtx);
                refreshUnlockPinBtn();
            }
        });
    }

    /** 面板是否处于展开态（供外接键盘 1~9 快捷键与 Esc 判断）。 */
    public static boolean isPanelExpanded() {
        return activeDockView != null && isExpanded;
    }

    /** 外接键盘 Alt + Q 全局唤出或收起常用语面板（不抢输入框焦点）。 */
    public static void toggleFromKeyboard(final Context ctx) {
        if (ctx == null) return;
        mainHandler.post(() -> {
            Context app = ctx.getApplicationContext();
            if (activeDockView != null && isExpanded) {
                collapse(dockAppCtx != null ? dockAppCtx : app);
                return;
            }
            if (activeDockView == null) {
                if (!Settings.canDrawOverlays(app) && ShortcutAccessibilityService.getInstance() == null) {
                    Toast.makeText(app, "请先开启悬浮窗权限以弹出常用语面板", Toast.LENGTH_SHORT).show();
                    return;
                }
                temporaryForKeyboard = true;
                showInternal(app, true);
            } else {
                // 检测夜间模式是否变化，必要时重建面板保证配色同步
                rebuildExpandedPanelIfNeeded(app);
            }
            if (activeDockView != null && dockAppCtx != null) {
                unparkPill(false);
                expand(dockAppCtx);
            }
        });
    }

    /** 外接键盘在面板展开时按 1~9 直接将对应序号常用语插入当前光标。 */
    public static boolean selectPhraseByNumberFromKeyboard(final Context ctx, final int number1To9) {
        if (!isPanelExpanded() || number1To9 < 1 || number1To9 > 9 || ctx == null) return false;
        final List<PhraseStore.Phrase> list = PhraseStore.load(ctx);
        int idx = number1To9 - 1;
        if (idx >= list.size()) {
            mainHandler.post(() -> Toast.makeText(ctx, "没有第 " + number1To9 + " 条常用语", Toast.LENGTH_SHORT).show());
            return true;
        }
        final String content = list.get(idx).content;
        mainHandler.post(() -> {
            if (dockAppCtx != null) {
                collapse(dockAppCtx);
            } else {
                hide();
            }
            ShortcutAccessibilityService.insertTextAtCursor(ctx, content);
        });
        return true;
    }

    /** 外接键盘按 Esc 关闭已展开的常用语面板。 */
    public static void closePanelFromKeyboard() {
        mainHandler.post(() -> {
            if (activeDockView != null && isExpanded && dockAppCtx != null) {
                collapse(dockAppCtx);
            }
        });
    }

    public static synchronized void show(Context ctx) {
        showInternal(ctx, false);
    }

    private static synchronized void showInternal(Context ctx, boolean allowA11yOverlayFallback) {
        if (ctx == null) return;
        MainActivity.installCrashHandler(ctx);
        final Context rawApp = ctx.getApplicationContext();
        boolean canOverlay = Settings.canDrawOverlays(rawApp);
        if (!canOverlay && !(allowA11yOverlayFallback && ShortcutAccessibilityService.getInstance() != null)) {
            return;
        }
        final Context app = new ContextThemeWrapper(rawApp,
                UiKit.isDark(rawApp) ? android.R.style.Theme_DeviceDefault : android.R.style.Theme_DeviceDefault_Light);

        if (activeDockView != null) {
            dockAppCtx = app;
            rebuildExpandedPanelIfNeeded(app);
            renderPhraseItems(app);
            return;
        }

        dockAppCtx = app;
        int overlayType;
        Context wmHost = app;
        if (canOverlay) {
            overlayType = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
        } else {
            overlayType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
            wmHost = ShortcutAccessibilityService.getInstance();
        }
        if (wmHost == null) return;
        final WindowManager wm = (WindowManager) wmHost.getSystemService(Context.WINDOW_SERVICE);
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
        root.setClipChildren(false);
        root.setClipToPadding(false);

        collapsedView = buildCollapsedPill(app);
        expandedView = buildExpandedPanel(app);
        expandedView.setVisibility(View.GONE);
        isExpanded = false;
        isParked = false;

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
            scheduleIdlePark();
        } catch (Exception ignored) {
            activeDockView = null;
            activeDockWm = null;
            activeDockLp = null;
        }
    }

    private static boolean lastBuiltDark = false;

    private static void rebuildExpandedPanelIfNeeded(Context ctx) {
        if (activeDockView == null || expandedView == null) return;
        boolean curDark = UiKit.isDark(ctx);
        if (curDark == lastBuiltDark) return;
        int vis = expandedView.getVisibility();
        activeDockView.removeView(expandedView);
        expandedView = buildExpandedPanel(ctx);
        expandedView.setVisibility(vis);
        activeDockView.addView(expandedView);
        renderPhraseItems(ctx);
        applyHealth();
    }

    public static void hide() {
        synchronized (PhraseDockManager.class) {
            mainHandler.removeCallbacks(hoverExpandRunnable);
            mainHandler.removeCallbacks(collapseRunnable);
            mainHandler.removeCallbacks(eyeCareTickRunnable);
            mainHandler.removeCallbacks(idleParkRunnable);
            eyeCareHintUntil = 0L;
            examWarnHintUntil = 0L;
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
            btnUnlockPins = null;
            stopBreath();
            pillView = null;
            pillBg = null;
            badgeView = null;
            healthRow = null;
            healthStatusTv = null;
            healthProgressBar = null;
            quickDndBtn = null;
            dndPresetRow = null;
            isExpanded = false;
            isDraggingExpanded = false;
            isParked = false;
            temporaryForKeyboard = false;
        }
    }

    // ---------------- 闲置 3 秒贴边半隐 ----------------

    private static boolean hasActiveAlert() {
        long now = System.currentTimeMillis();
        return eyeCareHintUntil > now
                || examWarnHintUntil > now
                || lastLevel == 1
                || lastLevel == 2;
    }

    private static void scheduleIdlePark() {
        mainHandler.removeCallbacks(idleParkRunnable);
        if (activeDockView == null || isExpanded || temporaryForKeyboard || hasActiveAlert()) {
            return;
        }
        mainHandler.postDelayed(idleParkRunnable, IDLE_PARK_DELAY_MS);
    }

    private static void parkPillToEdge() {
        if (activeDockView == null || activeDockLp == null || activeDockWm == null
                || pillView == null || isExpanded || hasActiveAlert() || dockAppCtx == null) {
            return;
        }
        DisplayMetrics dm = dockAppCtx.getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int w = pillView.getWidth() > 0 ? pillView.getWidth() : MainActivity.dp(dockAppCtx, 88);
        boolean rightSide = (activeDockLp.x + w / 2) >= (screenW / 2);
        int edgeX = rightSide ? Math.max(0, screenW - w) : 0;
        activeDockLp.x = edgeX;
        collapsedX = edgeX;
        try {
            activeDockWm.updateViewLayout(activeDockView, activeDockLp);
        } catch (Exception ignored) {
        }
        saveCollapsedPos(dockAppCtx, collapsedX, collapsedY);

        isParked = true;
        float shift = rightSide ? (w * 0.48f) : -(w * 0.48f);
        pillView.animate()
                .translationX(shift)
                .alpha(0.40f)
                .setDuration(220)
                .start();
    }

    private static void unparkPill(boolean rescheduleAfter) {
        mainHandler.removeCallbacks(idleParkRunnable);
        if (pillView != null && (isParked || pillView.getTranslationX() != 0f || (breathAnim == null && pillView.getAlpha() < 0.95f))) {
            isParked = false;
            pillView.animate().cancel();
            pillView.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(140)
                    .start();
        } else {
            isParked = false;
        }
        if (rescheduleAfter) {
            scheduleIdlePark();
        }
    }

    /** level: 0 正常 1 预警(橙) 2 到点(红) 3 暂停(灰) 4 休息中(绿)；badge==null 隐藏角标；progress: 0..1 或 <0 隐藏进度条。 */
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
        mainHandler.post(() -> {
            unparkPill(false);
            tickSpecialHints();
        });
        return true;
    }

    /** 触发考场倒计时临近结束（如剩 15m 涂卡/收尾）温和呼吸闪烁提示，不弹窗打断做题。 */
    public static boolean triggerExamWarnHint(final String message, final long durationMs) {
        if (activeDockView == null || pillView == null || badgeView == null) return false;
        examWarnText = (message == null || message.isEmpty()) ? "⚠️ 剩15m 注意涂卡/收尾" : message;
        examWarnHintUntil = System.currentTimeMillis() + Math.max(5000L, durationMs);
        mainHandler.removeCallbacks(eyeCareTickRunnable);
        mainHandler.post(() -> {
            unparkPill(false);
            tickSpecialHints();
        });
        return true;
    }

    private static void clearSpecialHints() {
        if (eyeCareHintUntil == 0L && examWarnHintUntil == 0L) return;
        eyeCareHintUntil = 0L;
        examWarnHintUntil = 0L;
        mainHandler.removeCallbacks(eyeCareTickRunnable);
    }

    private static void tickSpecialHints() {
        mainHandler.removeCallbacks(eyeCareTickRunnable);
        if (pillView == null || badgeView == null || pillBg == null) {
            eyeCareHintUntil = 0L;
            examWarnHintUntil = 0L;
            return;
        }
        long now = System.currentTimeMillis();
        long eyeLeft = eyeCareHintUntil - now;
        long examLeft = examWarnHintUntil - now;
        if (eyeLeft <= 0L) eyeCareHintUntil = 0L;
        if (examLeft <= 0L) examWarnHintUntil = 0L;

        applyHealth();
        long activeLeft = Math.max(eyeLeft, examLeft);
        if (activeLeft > 0L) {
            mainHandler.postDelayed(eyeCareTickRunnable, Math.min(1000L, activeLeft));
        } else {
            scheduleIdlePark();
        }
    }

    private static void stopBreath() {
        if (breathAnim != null) {
            breathAnim.cancel();
            breathAnim = null;
        }
        if (pillView != null && !isParked) pillView.setAlpha(1f);
    }

    private static void applyHealth() {
        if (pillView == null || badgeView == null || pillBg == null || dockAppCtx == null) return;
        Context ctx = dockAppCtx;
        long now = System.currentTimeMillis();
        long examLeft = examWarnHintUntil - now;
        long eyeLeft = eyeCareHintUntil - now;

        if (examLeft > 0L) {
            unparkPill(false);
            badgeView.setText(examWarnText);
            badgeView.setVisibility(View.VISIBLE);
            pillBg.setStyle(
                    Color.parseColor("#E6D97706"),
                    Color.parseColor("#FDE047"),
                    Color.parseColor("#FEF08A"),
                    1f,
                    true);
            if (breathAnim == null) {
                breathAnim = android.animation.ObjectAnimator.ofFloat(pillView, "alpha", 1f, 0.56f);
                breathAnim.setDuration(850);
                breathAnim.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
                breathAnim.setRepeatMode(android.animation.ObjectAnimator.REVERSE);
                breathAnim.start();
            }
        } else if (eyeLeft > 0L) {
            unparkPill(false);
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
        } else if (lastBadge == null) {
            badgeView.setVisibility(View.GONE);
            stopBreath();
            pillBg.setStyle(
                    Color.parseColor("#E61E293B"),
                    Color.parseColor("#60A5FA"),
                    Color.parseColor("#60A5FA"),
                    -1f,
                    false);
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
                unparkPill(false);
                if (breathAnim == null) {
                    breathAnim = android.animation.ObjectAnimator.ofFloat(pillView, "alpha", 1f, 0.58f);
                    breathAnim.setDuration(900);
                    breathAnim.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
                    breathAnim.setRepeatMode(android.animation.ObjectAnimator.REVERSE);
                    breathAnim.start();
                }
            } else {
                stopBreath();
                if (!isParked && !isExpanded) {
                    scheduleIdlePark();
                }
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
        }
        refreshQuickDndBtn(ctx);
        refreshUnlockPinBtn();
    }

    private static void refreshUnlockPinBtn() {
        if (btnUnlockPins == null) return;
        btnUnlockPins.setVisibility(PinOverlayManager.hasLockedPins() ? View.VISIBLE : View.GONE);
    }

    private static void refreshQuickDndBtn(Context ctx) {
        if (quickDndBtn == null || ctx == null) return;
        boolean dnd = HealthReminder.isDndActive();
        quickDndBtn.setText(dnd ? "🔔 结束考场" : "⏳ 考场计时");
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(dnd ? UiKit.greenBg(ctx) : UiKit.bgPill(ctx)));
        bg.setCornerRadius(MainActivity.dp(ctx, 8));
        quickDndBtn.setBackground(bg);
        quickDndBtn.setTextColor(Color.parseColor(dnd ? UiKit.green(ctx) : UiKit.textMain(ctx)));
        if (dnd && dndPresetRow != null) {
            dndPresetRow.setVisibility(View.GONE);
        }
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
        FrameLayout wrapper = new FrameLayout(ctx);
        wrapper.setClipChildren(false);
        wrapper.setClipToPadding(false);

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

        badgeView = new TextView(ctx);
        badgeView.setTextColor(Color.parseColor("#FDE68A"));
        badgeView.setTextSize(10.5f);
        badgeView.setTypeface(null, Typeface.BOLD);
        badgeView.setPadding(MainActivity.dp(ctx, 6), 0, 0, 0);
        badgeView.setVisibility(View.GONE);
        pill.addView(badgeView);
        pillView = pill;
        pillBg = bg;

        wrapper.addView(pill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final int touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        pill.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean moved;
            private boolean longPressTriggered;
            private boolean wasParkedOnDown;
            private long lastTapUpAt = 0L;

            private final Runnable singleTapExpandRunnable = () -> {
                if (activeDockView != null && !isExpanded) {
                    expand(ctx);
                }
            };

            private final Runnable longPressShotRunnable = () -> {
                if (!moved && activeDockView != null && !isExpanded) {
                    longPressTriggered = true;
                    try {
                        pill.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    } catch (Throwable ignored) {
                    }
                    ShortcutAccessibilityService.triggerAreaScreenshotFromUi(ctx);
                    scheduleIdlePark();
                }
            };

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (activeDockLp == null || activeDockWm == null || activeDockView == null) return false;
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        mainHandler.removeCallbacks(hoverExpandRunnable);
                        mainHandler.removeCallbacks(idleParkRunnable);
                        wasParkedOnDown = isParked;
                        unparkPill(false);
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = activeDockLp.x;
                        startY = activeDockLp.y;
                        moved = false;
                        longPressTriggered = false;
                        mainHandler.removeCallbacks(longPressShotRunnable);
                        mainHandler.postDelayed(longPressShotRunnable, LONG_PRESS_SHOT_MS);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) {
                            moved = true;
                            mainHandler.removeCallbacks(longPressShotRunnable);
                            mainHandler.removeCallbacks(singleTapExpandRunnable);
                        }
                        if (moved && !longPressTriggered) {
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
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        mainHandler.removeCallbacks(longPressShotRunnable);
                        if (longPressTriggered) {
                            return true;
                        }
                        if (moved) {
                            saveCollapsedPos(ctx, collapsedX, collapsedY);
                            scheduleIdlePark();
                        } else if (e.getAction() == MotionEvent.ACTION_UP) {
                            long now = System.currentTimeMillis();
                            if (now - lastTapUpAt <= DOUBLE_TAP_WINDOW_MS) {
                                // 双击悬浮球：一步直达区域截屏
                                lastTapUpAt = 0L;
                                mainHandler.removeCallbacks(singleTapExpandRunnable);
                                ShortcutAccessibilityService.triggerAreaScreenshotFromUi(ctx);
                                scheduleIdlePark();
                            } else {
                                lastTapUpAt = now;
                                if (wasParkedOnDown) {
                                    // 从贴边半隐态点击：滑出并展开（同时留 220ms 兼容双击截屏）
                                    mainHandler.postDelayed(singleTapExpandRunnable, DOUBLE_TAP_WINDOW_MS);
                                } else {
                                    mainHandler.postDelayed(singleTapExpandRunnable, DOUBLE_TAP_WINDOW_MS);
                                }
                            }
                        } else {
                            scheduleIdlePark();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        return wrapper;
    }

    private static View buildExpandedPanel(final Context ctx) {
        boolean dark = UiKit.isDark(ctx);
        lastBuiltDark = dark;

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
        headerBg.setColor(Color.parseColor(UiKit.blueBg(ctx)));
        float r = MainActivity.dp(ctx, 12);
        headerBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        header.setBackground(headerBg);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText("⠿ 💬 常用语 (1~9直插)");
        tvTitle.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
        tvTitle.setTextSize(12.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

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

        Button btnManage = MainActivity.createActionButton(ctx, "管理", UiKit.bluePillBg(ctx), UiKit.blueText(ctx));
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

        // 快捷工具条：一键区域截屏 + 考场倒计时/免打扰 + 贴图穿透解锁
        LinearLayout quickBar = new LinearLayout(ctx);
        quickBar.setOrientation(LinearLayout.HORIZONTAL);
        quickBar.setGravity(Gravity.CENTER_VERTICAL);
        quickBar.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 6), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 2));

        Button btnQuickShot = MainActivity.createActionButton(ctx, "📸 区域截屏", UiKit.bluePillBg(ctx), UiKit.blueText(ctx));
        btnQuickShot.setTextSize(11.5f);
        btnQuickShot.setMinWidth(0);
        btnQuickShot.setMinimumWidth(0);
        btnQuickShot.setOnClickListener(v -> {
            collapse(ctx);
            ShortcutAccessibilityService.triggerAreaScreenshotFromUi(ctx);
        });
        LinearLayout.LayoutParams shotLp = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 30), 1f);
        shotLp.rightMargin = MainActivity.dp(ctx, 5);
        quickBar.addView(btnQuickShot, shotLp);

        quickDndBtn = MainActivity.createActionButton(ctx, "⏳ 考场计时", UiKit.bgPill(ctx), UiKit.textMain(ctx));
        quickDndBtn.setTextSize(11.5f);
        quickDndBtn.setMinWidth(0);
        quickDndBtn.setMinimumWidth(0);
        quickDndBtn.setOnClickListener(v -> {
            if (HealthReminder.isDndActive()) {
                collapse(ctx);
                HealthReminder.cancelDnd();
            } else if (!HealthReminder.isEnabled(ctx)) {
                collapse(ctx);
                Toast.makeText(ctx, "请先在「久坐提醒」中开启提醒", Toast.LENGTH_SHORT).show();
            } else if (dndPresetRow != null) {
                dndPresetRow.setVisibility(
                        dndPresetRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });
        quickBar.addView(quickDndBtn, new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 30), 1f));

        btnUnlockPins = MainActivity.createActionButton(ctx, "🔓贴图", UiKit.amberBg(ctx), UiKit.amberText(ctx));
        btnUnlockPins.setTextSize(11f);
        btnUnlockPins.setMinWidth(0);
        btnUnlockPins.setMinimumWidth(0);
        btnUnlockPins.setPadding(MainActivity.dp(ctx, 7), 0, MainActivity.dp(ctx, 7), 0);
        btnUnlockPins.setOnClickListener(v -> {
            PinOverlayManager.unlockAll();
            refreshUnlockPinBtn();
        });
        LinearLayout.LayoutParams ulLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, MainActivity.dp(ctx, 30));
        ulLp.leftMargin = MainActivity.dp(ctx, 5);
        quickBar.addView(btnUnlockPins, ulLp);
        refreshUnlockPinBtn();
        refreshQuickDndBtn(ctx);

        card.addView(quickBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 考场倒计时快捷行（含自定义入口）
        dndPresetRow = new LinearLayout(ctx);
        dndPresetRow.setOrientation(LinearLayout.HORIZONTAL);
        dndPresetRow.setGravity(Gravity.CENTER_VERTICAL);
        dndPresetRow.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 4), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 2));
        String[] shortNames = {"行测2h", "申论2.5h", "医师2h", "四六级"};
        int count = Math.min(4, HealthReminder.EXAM_DND_PRESETS.length);
        for (int i = 0; i < count; i++) {
            final HealthReminder.ExamDndPreset p = HealthReminder.EXAM_DND_PRESETS[i];
            String label = (i < shortNames.length) ? shortNames[i] : (p.minutes + "m");
            Button pb = MainActivity.createActionButton(ctx, label, UiKit.amberBg(ctx), UiKit.amberText(ctx));
            pb.setTextSize(10.5f);
            pb.setMinWidth(0);
            pb.setMinimumWidth(0);
            pb.setPadding(MainActivity.dp(ctx, 3), 0, MainActivity.dp(ctx, 3), 0);
            pb.setOnClickListener(v -> {
                dndPresetRow.setVisibility(View.GONE);
                collapse(ctx);
                HealthReminder.startDnd(p.minutes, p.name);
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 26), 1f);
            if (i > 0) plp.leftMargin = MainActivity.dp(ctx, 4);
            dndPresetRow.addView(pb, plp);
        }
        Button btnCustomExam = MainActivity.createActionButton(ctx, "自定义", UiKit.blueBg(ctx), UiKit.blueText(ctx));
        btnCustomExam.setTextSize(10.5f);
        btnCustomExam.setMinWidth(0);
        btnCustomExam.setMinimumWidth(0);
        btnCustomExam.setPadding(MainActivity.dp(ctx, 4), 0, MainActivity.dp(ctx, 4), 0);
        btnCustomExam.setOnClickListener(v -> {
            dndPresetRow.setVisibility(View.GONE);
            collapse(ctx);
            Intent i = new Intent(ctx.getApplicationContext(), HealthSettingsActivity.class);
            i.putExtra(HealthSettingsActivity.EXTRA_OPEN_CUSTOM_EXAM, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.getApplicationContext().startActivity(i);
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, MainActivity.dp(ctx, 26));
        clp.leftMargin = MainActivity.dp(ctx, 4);
        dndPresetRow.addView(btnCustomExam, clp);

        dndPresetRow.setVisibility(View.GONE);
        card.addView(dndPresetRow, new LinearLayout.LayoutParams(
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
        healthRow.setBackgroundColor(Color.parseColor(dark ? "#281D12" : "#FFF7ED"));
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
        String[] names = {"立即休息", "重置计时", "切换坐/站"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Button b = MainActivity.createActionButton(ctx, names[i],
                    dark ? "#431407" : "#FED7AA", dark ? "#FDBA74" : "#9A3412");
            b.setTextSize(11.5f);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            if (i == 2) b.setTag("posture");
            b.setOnClickListener(v -> {
                collapse(ctx);
                if (idx == 0) HealthReminder.manualRest();
                else if (idx == 1) HealthReminder.resetTimer();
                else HealthReminder.togglePosture(ctx);
            });
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 30), 1f);
            if (i > 0) bl.leftMargin = MainActivity.dp(ctx, 5);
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
            row.setPadding(MainActivity.dp(ctx, 9), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 8));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor(UiKit.bgSubtle(ctx)));
            bg.setCornerRadius(MainActivity.dp(ctx, 8));
            bg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor(UiKit.border(ctx)));
            row.setBackground(bg);

            if (i < 9) {
                TextView keyCap = new TextView(ctx);
                keyCap.setText(String.valueOf(i + 1));
                keyCap.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
                keyCap.setTextSize(10.5f);
                keyCap.setTypeface(null, Typeface.BOLD);
                keyCap.setGravity(Gravity.CENTER);
                keyCap.setBackground(UiKit.rounded(ctx, UiKit.blueBg(ctx), 6, UiKit.blueStroke(ctx)));
                LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                        MainActivity.dp(ctx, 19), MainActivity.dp(ctx, 19));
                kLp.rightMargin = MainActivity.dp(ctx, 8);
                row.addView(keyCap, kLp);
            }

            LinearLayout textCol = new LinearLayout(ctx);
            textCol.setOrientation(LinearLayout.VERTICAL);

            if (!item.title.trim().isEmpty()) {
                TextView tvTitle = new TextView(ctx);
                tvTitle.setText(item.title.trim());
                tvTitle.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
                tvTitle.setTextSize(13);
                tvTitle.setTypeface(null, Typeface.BOLD);
                tvTitle.setSingleLine(true);
                tvTitle.setEllipsize(TextUtils.TruncateAt.END);
                textCol.addView(tvTitle);
            }

            TextView tvBody = new TextView(ctx);
            tvBody.setText(item.content);
            tvBody.setTextColor(Color.parseColor(item.title.trim().isEmpty() ? UiKit.textMain(ctx) : UiKit.textSub(ctx)));
            tvBody.setTextSize(12.5f);
            tvBody.setMaxLines(2);
            tvBody.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tvBody);

            row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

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

    private static void expand(Context ctx) {
        if (activeDockView == null || activeDockWm == null || activeDockLp == null
                || collapsedView == null || expandedView == null || isExpanded) return;
        try {
            mainHandler.removeCallbacks(hoverExpandRunnable);
            mainHandler.removeCallbacks(collapseRunnable);
            mainHandler.removeCallbacks(idleParkRunnable);
            unparkPill(false);
            clearSpecialHints();
            rebuildExpandedPanelIfNeeded(ctx);
            if (dndPresetRow != null) dndPresetRow.setVisibility(View.GONE);
            refreshUnlockPinBtn();

            collapsedX = activeDockLp.x;
            collapsedY = activeDockLp.y;

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int screenW = dm.widthPixels;
            int screenH = dm.heightPixels;
            int statusBarH = MainActivity.getStatusBarHeight(ctx);

            int panelW = MainActivity.clamp(MainActivity.dp(ctx, 286), MainActivity.dp(ctx, 220), screenW - MainActivity.dp(ctx, 24));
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
            int targetY = MainActivity.clamp(collapsedY, statusBarH + MainActivity.dp(ctx, 4), Math.max(statusBarH + MainActivity.dp(ctx, 4), screenH - MainActivity.dp(ctx, 340)));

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

        if (temporaryForKeyboard) {
            hide();
            return;
        }

        expandedView.setVisibility(View.GONE);
        if (dndPresetRow != null) dndPresetRow.setVisibility(View.GONE);
        collapsedView.setVisibility(View.VISIBLE);
        isExpanded = false;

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
        scheduleIdlePark();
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
                    mainHandler.removeCallbacks(idleParkRunnable);
                    unparkPill(false);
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
                    if (isExpanded && !isDraggingExpanded && !temporaryForKeyboard) {
                        mainHandler.removeCallbacks(collapseRunnable);
                        mainHandler.postDelayed(collapseRunnable, 360);
                    } else if (!isExpanded) {
                        scheduleIdlePark();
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

package com.shuatidazi.app.capture;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.AiTargetStore;
import com.shuatidazi.app.CaptureActionButton;
import com.shuatidazi.app.LongScreenshotManager;
import com.shuatidazi.app.ShortcutAccessibilityService;
import com.shuatidazi.app.core.UiUtils;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 长截图悬浮窗 UI 控制器（边框、防悬停护盾、工具栏与拖动定位、自动隐藏与恢复）。
 */
public final class LongShotOverlayUi {
    public interface Callbacks {
        void onToggleAutoScroll();
        void onUndo();
        void onExport(int exportMode);
        void onCancel();
        void onUserTouchedShield();
    }

    private final Context appCtx;
    private final WindowManager wm;
    private final Handler mainHandler;
    private final Rect cropRectPx;
    private final int displayW;
    private final int displayH;
    private final int frameWidth;
    private final int frameHeight;
    private final boolean enableHoverShield;
    private final float initialHoverX;
    private final float initialHoverY;
    private final Callbacks callbacks;

    private LongShotBorderView borderView;
    private View hoverShieldView;
    private Rect hoverShieldRect;
    private View rightEdgeShieldView;
    private Rect rightEdgeShieldRect;
    private LinearLayout controlBar;
    private GradientDrawable controlBarBg;
    private WindowManager.LayoutParams controlLp;
    private TextView tvStatus;
    private TextView btnAutoToggle;
    private CaptureActionButton btnUndo;

    private volatile boolean userInteractingWithBar = false;
    private volatile long lastBarInteractionTimeMs = 0L;
    private volatile boolean barHiddenForOverlapCapture = false;
    private boolean userDraggedBar = false;
    private boolean autoMovedBarForUpMode = false;
    private int topSystemOverlayRows = 0;
    private int bottomSystemOverlayRows = 0;
    private int navBarInsetPx = 0;

    public LongShotOverlayUi(
            Context appCtx,
            WindowManager wm,
            Handler mainHandler,
            Rect cropRectPx,
            int displayW,
            int displayH,
            int frameWidth,
            int frameHeight,
            boolean enableHoverShield,
            float initialHoverX,
            float initialHoverY,
            Callbacks callbacks) {
        this.appCtx = appCtx;
        this.wm = wm;
        this.mainHandler = mainHandler;
        this.cropRectPx = cropRectPx;
        this.displayW = displayW;
        this.displayH = displayH;
        this.frameWidth = frameWidth;
        this.frameHeight = frameHeight;
        this.enableHoverShield = enableHoverShield;
        this.initialHoverX = initialHoverX;
        this.initialHoverY = initialHoverY;
        this.callbacks = callbacks;
    }

    public int getTopSystemOverlayRows() { return topSystemOverlayRows; }
    public int getBottomSystemOverlayRows() { return bottomSystemOverlayRows; }
    public int getNavBarInsetPx() { return navBarInsetPx; }
    public Rect getHoverShieldRect() { return hoverShieldRect; }
    public Rect getRightEdgeShieldRect() { return rightEdgeShieldRect; }
    public boolean isUserInteractingWithBar() { return userInteractingWithBar; }
    public long getLastBarInteractionTimeMs() { return lastBarInteractionTimeMs; }
    public boolean isBarHiddenForOverlapCapture() { return barHiddenForOverlapCapture; }

    public void setBarHiddenForOverlapCapture(boolean hidden) {
        this.barHiddenForOverlapCapture = hidden;
        if (controlBar != null) {
            controlBar.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
            if (hidden) controlBar.invalidate();
        }
    }

    public void restoreBarIfVisible() {
        barHiddenForOverlapCapture = false;
        if (controlBar != null && controlBar.getVisibility() != View.VISIBLE) {
            controlBar.setVisibility(View.VISIBLE);
        }
    }

    public boolean attachOverlays() {
        if (wm == null) return false;
        try {
            int winType = resolveOverlayWindowType();

            borderView = new LongShotBorderView(appCtx, cropRectPx);
            WindowManager.LayoutParams borderLp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    winType,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            borderLp.gravity = Gravity.TOP | Gravity.START;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                borderLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                borderLp.setFitInsetsTypes(0);
            }
            wm.addView(borderView, borderLp);

            if (enableHoverShield && initialHoverX >= 0f && initialHoverY >= 0f) {
                int shieldSize = dp(104);
                int sx = Math.max(0, Math.min(Math.max(0, displayW - shieldSize), Math.round(initialHoverX - shieldSize * 0.5f)));
                int sy = Math.max(0, Math.min(Math.max(0, displayH - shieldSize), Math.round(initialHoverY - shieldSize * 0.5f)));
                hoverShieldView = createHoverShieldView();
                WindowManager.LayoutParams shieldLp = buildHoverShieldLayoutParams(
                        shieldSize, shieldSize, sx, sy, winType);
                try {
                    wm.addView(hoverShieldView, shieldLp);
                    hoverShieldRect = new Rect(sx, sy, sx + shieldSize, sy + shieldSize);
                } catch (Throwable ignored) {
                    hoverShieldView = null;
                    hoverShieldRect = null;
                }
            }

            int[] edgeRect = LongShotLayoutHelper.computeRightEdgeShieldRect(
                    cropRectPx.left, cropRectPx.top, cropRectPx.right, cropRectPx.bottom,
                    displayW, displayH, dp(48), dp(120));
            if (edgeRect != null) {
                int rw = edgeRect[2] - edgeRect[0];
                int rh = edgeRect[3] - edgeRect[1];
                rightEdgeShieldView = createHoverShieldView();
                WindowManager.LayoutParams edgeLp = buildHoverShieldLayoutParams(
                        rw, rh, edgeRect[0], edgeRect[1], winType);
                try {
                    wm.addView(rightEdgeShieldView, edgeLp);
                    rightEdgeShieldRect = new Rect(edgeRect[0], edgeRect[1], edgeRect[2], edgeRect[3]);
                } catch (Throwable ignored) {
                    rightEdgeShieldView = null;
                    rightEdgeShieldRect = null;
                }
            }

            buildControlBar();
            controlLp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    winType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            controlLp.gravity = Gravity.TOP | Gravity.START;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                controlLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                controlLp.setFitInsetsTypes(0);
            }

            controlBar.measure(
                    View.MeasureSpec.makeMeasureSpec(displayW, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(displayH, View.MeasureSpec.AT_MOST));
            int barW = controlBar.getMeasuredWidth();
            int barH = controlBar.getMeasuredHeight();
            Rect safeBounds = resolveSafeScreenBounds();
            int[] pos = LongShotLayoutHelper.computeControlBarPosition(
                    cropRectPx.left, cropRectPx.top, cropRectPx.right, cropRectPx.bottom,
                    safeBounds.left, safeBounds.top, safeBounds.right, safeBounds.bottom,
                    barW, barH, dp(10), true);
            controlLp.x = pos[0];
            controlLp.y = pos[1];
            wm.addView(controlBar, controlLp);
            return true;
        } catch (Throwable t) {
            Toast.makeText(appCtx, "❌ 启动长截图悬浮窗失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
            detachOverlays();
            return false;
        }
    }

    public void notifyWhenReady(final Runnable onOverlaysReady) {
        if (onOverlaysReady == null) return;
        final View anchor = (hoverShieldView != null) ? hoverShieldView : rightEdgeShieldView;
        if (anchor == null) {
            onOverlaysReady.run();
            return;
        }
        final AtomicBoolean fired = new AtomicBoolean(false);
        final Runnable fireOnce = () -> {
            if (fired.compareAndSet(false, true)) {
                onOverlaysReady.run();
            }
        };
        try {
            anchor.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    try {
                        anchor.getViewTreeObserver().removeOnPreDrawListener(this);
                    } catch (Throwable ignored) {
                    }
                    anchor.postOnAnimation(() ->
                            anchor.postOnAnimation(() -> mainHandler.postDelayed(fireOnce, 32L)));
                    return true;
                }
            });
        } catch (Throwable ignored) {
        }
        mainHandler.postDelayed(fireOnce, 180L);
    }

    public Rect getControlBarScreenRect() {
        if (controlBar == null || controlLp == null) return null;
        int w = controlBar.getWidth();
        int h = controlBar.getHeight();
        int x = controlLp.x;
        int y = controlLp.y;
        if (w > 0 && h > 0 && controlBar.isAttachedToWindow()) {
            int[] loc = new int[2];
            controlBar.getLocationOnScreen(loc);
            return new Rect(loc[0], loc[1], loc[0] + w, loc[1] + h);
        }
        int mw = controlBar.getMeasuredWidth();
        int mh = controlBar.getMeasuredHeight();
        if (mw > 0 && mh > 0) {
            return new Rect(x, y, x + mw, y + mh);
        }
        return null;
    }

    public void moveControlBarForUpModeIfNeeded() {
        if (userDraggedBar || autoMovedBarForUpMode) return;
        autoMovedBarForUpMode = true;
        mainHandler.post(() -> {
            if (userDraggedBar || controlBar == null || controlLp == null || wm == null) return;
            Rect safeBounds = resolveSafeScreenBounds();
            int barW = Math.max(controlBar.getWidth(), controlBar.getMeasuredWidth());
            int barH = Math.max(controlBar.getHeight(), controlBar.getMeasuredHeight());
            if (barW <= 0 || barH <= 0) return;
            Rect barRect = getControlBarScreenRect();
            if (barRect == null || !Rect.intersects(barRect, cropRectPx)) return;
            int targetX = Math.max(safeBounds.left, safeBounds.right - barW);
            int targetY = Math.max(safeBounds.top, safeBounds.bottom - barH);
            if (controlLp.x != targetX || controlLp.y != targetY) {
                controlLp.x = targetX;
                controlLp.y = targetY;
                try {
                    wm.updateViewLayout(controlBar, controlLp);
                } catch (Exception ignored) {
                }
            }
        });
    }

    public void updateUndoButtonState(boolean canUndo) {
        if (btnUndo != null) {
            btnUndo.setEnabled(canUndo);
        }
    }

    public void updateStatus(String text, String colorHex) {
        if (tvStatus != null && text != null && colorHex != null) {
            tvStatus.setText(text);
            tvStatus.setTextColor(Color.parseColor(colorHex));
        }
    }

    public void updateBorderAndBarState(int state) {
        if (borderView != null) {
            borderView.setState(state);
        }
        if (controlBarBg != null) {
            if (state == LongShotBorderView.STATE_ALIGNED) {
                controlBarBg.setStroke(dp(1), Color.parseColor("#10B981"));
            } else if (state == LongShotBorderView.STATE_WARNING) {
                controlBarBg.setStroke(dp(2), Color.parseColor("#F59E0B"));
            } else {
                controlBarBg.setStroke(dp(1), Color.parseColor("#475569"));
            }
            if (controlBar != null) controlBar.invalidate();
        }
    }

    public void updateAutoToggleUi(boolean running) {
        if (btnAutoToggle == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        if (running) {
            btnAutoToggle.setText("⏸ 暂停");
            btnAutoToggle.setTextColor(Color.parseColor("#FEF3C7"));
            bg.setColor(Color.parseColor("#B45309"));
            bg.setStroke(dp(1), Color.parseColor("#FBBF24"));
        } else {
            btnAutoToggle.setText("▶ 自动");
            btnAutoToggle.setTextColor(Color.parseColor("#ECFDF5"));
            bg.setColor(Color.parseColor("#0F766E"));
            bg.setStroke(dp(1), Color.parseColor("#2DD4BF"));
        }
        btnAutoToggle.setBackground(bg);
    }

    public void detachHoverShield() {
        View shield = hoverShieldView;
        hoverShieldView = null;
        hoverShieldRect = null;
        if (wm != null && shield != null) {
            try {
                wm.removeViewImmediate(shield);
            } catch (Exception ignored) {
            }
        }
        View edgeShield = rightEdgeShieldView;
        rightEdgeShieldView = null;
        rightEdgeShieldRect = null;
        if (wm != null && edgeShield != null) {
            try {
                wm.removeViewImmediate(edgeShield);
            } catch (Exception ignored) {
            }
        }
    }

    public void detachOverlays() {
        barHiddenForOverlapCapture = false;
        detachHoverShield();
        if (wm != null) {
            if (borderView != null) {
                try {
                    wm.removeViewImmediate(borderView);
                } catch (Exception ignored) {
                }
                borderView = null;
            }
            if (controlBar != null) {
                try {
                    wm.removeViewImmediate(controlBar);
                } catch (Exception ignored) {
                }
                controlBar = null;
                btnUndo = null;
            }
        }
    }

    private int resolveOverlayWindowType() {
        if (ShortcutAccessibilityService.getInstance() != null) {
            return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(appCtx)) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        }
        return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
    }

    private Rect resolveSafeScreenBounds() {
        int padX = dp(12);
        int padTop = dp(24);
        int padBot = dp(16);
        int insetL = 0, insetT = 0, insetR = 0, insetB = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            try {
                WindowMetrics metrics = wm.getCurrentWindowMetrics();
                Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                insetL = Math.max(0, insets.left);
                insetT = Math.max(0, insets.top);
                insetR = Math.max(0, insets.right);
                insetB = Math.max(0, insets.bottom);
            } catch (Throwable ignored) {
            }
        }
        navBarInsetPx = insetB;
        topSystemOverlayRows = (cropRectPx.top < insetT)
                ? Math.min(frameHeight / 6, (insetT - cropRectPx.top) + dp(4))
                : 0;
        int effBotInset = Math.max(insetB, (cropRectPx.bottom >= displayH - dp(4)) ? dp(24) : 0);
        bottomSystemOverlayRows = (cropRectPx.bottom > displayH - effBotInset)
                ? Math.min(frameHeight / 6, cropRectPx.bottom - (displayH - effBotInset) + dp(6))
                : 0;

        int safeL = Math.max(padX, insetL + dp(8));
        int safeT = Math.max(padTop, insetT + dp(8));
        int safeR = Math.max(safeL + 1, displayW - Math.max(padX, insetR + dp(8)));
        int safeB = Math.max(safeT + 1, displayH - Math.max(padBot, insetB + dp(10)));
        return new Rect(safeL, safeT, safeR, safeB);
    }

    private View createHoverShieldView() {
        View view = new View(appCtx) {
            @Override
            public boolean onHoverEvent(MotionEvent event) {
                return true;
            }

            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (event != null && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    detachHoverShield();
                    if (callbacks != null) callbacks.onUserTouchedShield();
                }
                return true;
            }

            @Override
            public boolean onGenericMotionEvent(MotionEvent event) {
                if (event != null && event.getAction() == MotionEvent.ACTION_SCROLL) {
                    detachHoverShield();
                    if (callbacks != null) callbacks.onUserTouchedShield();
                }
                return true;
            }
        };
        view.setWillNotDraw(false);
        return view;
    }

    private static WindowManager.LayoutParams buildHoverShieldLayoutParams(
            int width, int height, int x, int y, int winType) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                width,
                height,
                winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = x;
        lp.y = y;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lp.setFitInsetsTypes(0);
        }
        return lp;
    }

    private void buildControlBar() {
        controlBar = new LinearLayout(appCtx) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                if (ev != null) {
                    int act = ev.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        userInteractingWithBar = true;
                        lastBarInteractionTimeMs = SystemClock.uptimeMillis();
                    } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                        userInteractingWithBar = false;
                        lastBarInteractionTimeMs = SystemClock.uptimeMillis();
                    }
                }
                return super.dispatchTouchEvent(ev);
            }
        };
        controlBar.setOrientation(LinearLayout.VERTICAL);
        controlBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        controlBar.setElevation(dp(8));
        controlBarBg = new GradientDrawable();
        controlBarBg.setColor(Color.parseColor("#F01E293B"));
        controlBarBg.setCornerRadius(dp(12));
        controlBarBg.setStroke(dp(1), Color.parseColor("#475569"));
        controlBar.setBackground(controlBarBg);

        LinearLayout headerRow = new LinearLayout(appCtx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(2), 0, dp(2), dp(5));

        tvStatus = new TextView(appCtx);
        tvStatus.setTextColor(Color.parseColor("#E2E8F0"));
        tvStatus.setTextSize(12f);
        tvStatus.setTypeface(null, Typeface.BOLD);
        tvStatus.setSingleLine(true);
        tvStatus.setEllipsize(TextUtils.TruncateAt.END);
        tvStatus.setMaxWidth(dp(265));
        tvStatus.setPadding(dp(2), 0, dp(6), 0);
        tvStatus.setText("📜 准备就绪 · 1段 (" + frameWidth + "×" + frameHeight + ")");
        headerRow.addView(tvStatus, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnAutoToggle = new TextView(appCtx);
        btnAutoToggle.setText("▶ 自动");
        btnAutoToggle.setTextSize(11f);
        btnAutoToggle.setTypeface(null, Typeface.BOLD);
        btnAutoToggle.setTextColor(Color.parseColor("#ECFDF5"));
        btnAutoToggle.setPadding(dp(8), dp(3), dp(8), dp(3));
        GradientDrawable toggleBg = new GradientDrawable();
        toggleBg.setColor(Color.parseColor("#0F766E"));
        toggleBg.setCornerRadius(dp(10));
        toggleBg.setStroke(dp(1), Color.parseColor("#2DD4BF"));
        btnAutoToggle.setBackground(toggleBg);
        btnAutoToggle.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onToggleAutoScroll();
        });
        headerRow.addView(btnAutoToggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        controlBar.addView(headerRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView btnScroll = new HorizontalScrollView(appCtx);
        btnScroll.setHorizontalScrollBarEnabled(false);

        LinearLayout btnRow = new LinearLayout(appCtx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);

        btnUndo = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_UNDO, Color.parseColor("#FBBF24"), "撤回上一段 (Ctrl+Z)");
        btnUndo.setEnabled(false);
        btnUndo.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onUndo();
        });
        addIconBtn(btnRow, btnUndo, 4);

        addToolbarDivider(btnRow);

        CaptureActionButton btnOcr = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_OCR, Color.parseColor("#60A5FA"), "文字提取 (Enter)");
        btnOcr.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onExport(LongScreenshotManager.EXPORT_OCR);
        });
        addIconBtn(btnRow, btnOcr, 2);

        CaptureActionButton btnEdit = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_EDIT, Color.parseColor("#E2E8F0"), "图片处理 (R)");
        btnEdit.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onExport(LongScreenshotManager.EXPORT_EDIT);
        });
        addIconBtn(btnRow, btnEdit, 2);

        CaptureActionButton btnPin = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_PIN, Color.parseColor("#38BDF8"), "贴图置顶 (P)");
        btnPin.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onExport(LongScreenshotManager.EXPORT_PIN);
        });
        addIconBtn(btnRow, btnPin, 4);

        addToolbarDivider(btnRow);

        AiTargetStore.Target curAi = AiTargetStore.load(appCtx);
        CaptureActionButton btnAi = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_AI, Color.parseColor("#38BDF8"),
                "发送到 " + curAi.label + " (A · 长按切换)");
        btnAi.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onExport(LongScreenshotManager.EXPORT_AI);
        });
        btnAi.setOnLongClickListener(v -> {
            if (callbacks != null) callbacks.onExport(LongScreenshotManager.EXPORT_AI_PICK);
            return true;
        });
        addIconBtn(btnRow, btnAi, 2);

        CaptureActionButton btnShare = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_SHARE, Color.parseColor("#A5B4FC"), "系统分享 (H)");
        btnShare.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onExport(LongScreenshotManager.EXPORT_SHARE);
        });
        addIconBtn(btnRow, btnShare, 4);

        addToolbarDivider(btnRow);

        CaptureActionButton btnCancel = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_CANCEL, Color.parseColor("#F87171"), "取消 (Esc)");
        btnCancel.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onCancel();
        });
        addIconBtn(btnRow, btnCancel, 2);

        CaptureActionButton btnSaveAs = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_SAVE_AS, Color.parseColor("#FBBF24"), "命名保存 (N / Shift+S)");
        btnSaveAs.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onExport(LongScreenshotManager.EXPORT_SAVE_AS);
        });
        addIconBtn(btnRow, btnSaveAs, 2);

        CaptureActionButton btnSaveCopy = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_CONFIRM, Color.parseColor("#4ADE80"), "保存并复制 (Ctrl+C)");
        btnSaveCopy.setOnClickListener(v -> {
            if (callbacks != null) callbacks.onExport(LongScreenshotManager.EXPORT_SAVE_COPY);
        });
        addIconBtn(btnRow, btnSaveCopy, 0);

        btnScroll.addView(btnRow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        controlBar.addView(btnScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final int dragSlop = ViewConfiguration.get(appCtx).getScaledTouchSlop();
        tvStatus.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (controlLp == null || wm == null || controlBar == null) return false;
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startX = controlLp.x;
                        startY = controlLp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (Math.abs(dx) > dragSlop || Math.abs(dy) > dragSlop) {
                            userDraggedBar = true;
                        }
                        int nx = Math.round(startX + dx);
                        int ny = Math.round(startY + dy);
                        controlLp.x = Math.max(0, Math.min(Math.max(0, displayW - controlBar.getWidth()), nx));
                        controlLp.y = Math.max(0, Math.min(Math.max(0, displayH - controlBar.getHeight()), ny));
                        try {
                            wm.updateViewLayout(controlBar, controlLp);
                        } catch (Exception ignored) {
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void addIconBtn(LinearLayout row, View btn, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(38));
        if (rightMarginDp > 0) lp.rightMargin = dp(rightMarginDp);
        row.addView(btn, lp);
    }

    private void addToolbarDivider(LinearLayout row) {
        View divider = new View(appCtx);
        divider.setBackgroundColor(Color.parseColor("#475569"));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(dp(1), dp(22));
        divLp.leftMargin = dp(2);
        divLp.rightMargin = dp(6);
        row.addView(divider, divLp);
    }

    private int dp(int v) {
        return UiUtils.dp(appCtx, v);
    }
}

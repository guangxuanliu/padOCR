package com.shuatidazi.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.capture.LongShotBorderView;
import com.shuatidazi.app.capture.StitchEngine;
import com.shuatidazi.app.core.UiUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LongScreenshotManager {
    public static final int EXPORT_OCR = 0;
    public static final int EXPORT_EDIT = 1;
    public static final int EXPORT_SAVE_COPY = 2;
    public static final int EXPORT_PIN = 3;
    public static final int EXPORT_SAVE_AS = 4;

    private static final int DIR_NONE = 0;
    private static final int DIR_DOWN = 1;
    private static final int DIR_UP = -1;
    private static final int MAX_UNDO_STEPS = 8;
    private static final int MAX_CHECKPOINTS = 12;

    private static final int RESULT_UNCHANGED = 0;
    private static final int RESULT_UPDATED = 1;
    private static final int RESULT_UNALIGNED_MOVED = 2;
    private static final int RESULT_UNALIGNED_STILL = 3;

    // Android 13+ 无障碍截屏最小间隔已降至 333ms；自动探测并按需逐级回退到 450ms / 600ms / 1050ms 兼容 Android 11/12
    private static final long FAST_CAPTURE_INTERVAL_MS = 360L;
    private static final long MEDIUM_CAPTURE_INTERVAL_MS = 450L;
    private static final long HIGH_CAPTURE_INTERVAL_MS = 600L;
    private static final long LEGACY_CAPTURE_INTERVAL_MS = 1050L;
    private static final long IDLE_POLL_INTERVAL_MS = 650L;
    private static final long STARTUP_SETTLE_MS = 240L;
    private static final long SCROLL_TRAILING_SETTLE_MS = 180L;
    private static final long OVERLAP_BAR_RESTORE_DELAY_MS = 550L;
    private static final int MAX_TOTAL_HEIGHT = 16000;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static volatile LongScreenshotManager activeInstance;

    private final Context appCtx;
    private final WindowManager wm;
    private final Rect cropRectPx;
    private final int displayW;
    private final int displayH;
    private final boolean hidDock;
    private final long sessionStartTimeMs = SystemClock.uptimeMillis();

    private final ExecutorService stitchExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sb-longshot-stitch");
        t.setDaemon(true);
        return t;
    });
    private final Executor safeStitchExecutor = r -> {
        try {
            if (!stitchExecutor.isShutdown()) {
                stitchExecutor.execute(r);
                return;
            }
        } catch (Exception ignored) {
        }
        r.run();
    };
    private final Object stitchLock = new Object();
    private final List<Bitmap> strips = new ArrayList<>();
    private final Deque<UndoStep> undoStack = new ArrayDeque<>();
    private final List<StitchEngine.Checkpoint> downCheckpoints = new ArrayList<>();
    private final List<StitchEngine.Checkpoint> upCheckpoints = new ArrayList<>();
    private Bitmap topFrame;
    private StitchEngine.FrameFeature topFeature;
    private Bitmap bottomFrame;
    private StitchEngine.FrameFeature bottomFeature;
    private int totalHeight = 0;
    private int addedTopHeight = 0;
    private int addedBottomHeight = 0;
    private int frameWidth = 0;
    private int frameHeight = 0;
    private int stitchedCount = 1;
    private int lastDirection = DIR_NONE;
    private boolean passedBlankBridge = false;
    private int blankBridgeBgLuma = -1;
    private int[] lastUnalignedLumaGrid = null;
    private int consecutiveUnalignedFrames = 0;

    private final Object scrollHintLock = new Object();
    private int pendingScrollDeltaY = 0;
    private long lastScrollDeltaTimeMs = 0L;

    private volatile boolean active = true;
    private volatile boolean finishing = false;
    private volatile boolean captureInFlight = false;
    private volatile long captureIntervalMs = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            ? FAST_CAPTURE_INTERVAL_MS
            : 360L;
    private volatile long lastCaptureRequestTimeMs = 0L;
    private volatile long lastSuccessfulCaptureRequestTimeMs = 0L;
    private volatile long lastScrollEventTimeMs = 0L;
    private volatile int consecutiveUnchangedFrames = 0;
    private volatile boolean pendingConfirmedScroll = false;
    private volatile boolean barHiddenForOverlapCapture = false;
    private volatile boolean userInteractingWithBar = false;
    private volatile long lastBarInteractionTimeMs = 0L;
    private boolean activeCaptureScheduled = false;

    private LongShotBorderView borderView;
    private LinearLayout controlBar;
    private WindowManager.LayoutParams controlLp;
    private TextView tvStatus;
    private CaptureActionButton btnUndo;

    private final Runnable restoreBarRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active || finishing) return;
            if (captureInFlight && barHiddenForOverlapCapture) {
                mainHandler.postDelayed(this, 120L);
                return;
            }
            barHiddenForOverlapCapture = false;
            if (controlBar != null && controlBar.getVisibility() != View.VISIBLE) {
                controlBar.setVisibility(View.VISIBLE);
            }
        }
    };

    private final Runnable activeCaptureRunnable = () -> {
        activeCaptureScheduled = false;
        triggerCapture(false);
    };
    private final Runnable trailingSettleRunnable = () -> {
        if (!active || finishing) return;
        long now = SystemClock.uptimeMillis();
        long earliest = Math.max(sessionStartTimeMs + STARTUP_SETTLE_MS,
                lastCaptureRequestTimeMs + captureIntervalMs);
        if (now >= earliest && !captureInFlight) {
            triggerCapture(false);
        } else {
            scheduleCaptureAt(Math.max(40L, earliest - now + 10L));
        }
    };
    private final Runnable periodicPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active || finishing) return;
            triggerCapture(false);
            long now = SystemClock.uptimeMillis();
            boolean idle = (consecutiveUnchangedFrames >= 4) && (now - lastScrollEventTimeMs >= 1500L);
            long nextDelay = idle
                    ? Math.max(captureIntervalMs + 30L, IDLE_POLL_INTERVAL_MS)
                    : (captureIntervalMs + 25L);
            mainHandler.postDelayed(this, nextDelay);
        }
    };

    public static boolean isActive() {
        LongScreenshotManager inst = activeInstance;
        return inst != null && inst.active;
    }

    public static void onScrollEvent() {
        onScrollEvent(0);
    }

    public static void onScrollEvent(int scrollDeltaY) {
        LongScreenshotManager inst = activeInstance;
        if (inst != null && inst.active && !inst.finishing) {
            inst.handleScrollEvent(scrollDeltaY, true);
        }
    }

    public static void onInteractionHint() {
        LongScreenshotManager inst = activeInstance;
        if (inst != null && inst.active && !inst.finishing) {
            inst.handleScrollEvent(0, false);
        }
    }

    public static void finishFromShortcut(int exportMode) {
        LongScreenshotManager inst = activeInstance;
        if (inst != null && inst.active && !inst.finishing) {
            mainHandler.post(() -> inst.finishAndExport(exportMode));
        }
    }

    public static void undoFromShortcut() {
        LongScreenshotManager inst = activeInstance;
        if (inst != null && inst.active && !inst.finishing) {
            mainHandler.post(inst::requestUndoLastStep);
        }
    }

    public static void cancelFromShortcut() {
        LongScreenshotManager inst = activeInstance;
        if (inst != null && inst.active) {
            mainHandler.post(() -> inst.cancel(true));
        }
    }

    public static boolean start(Context ctx, Bitmap initialCrop, Rect cropRectPx, int displayW, int displayH) {
        if (ctx == null || initialCrop == null || initialCrop.isRecycled() || cropRectPx == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(ctx, "长截图需要 Android 11 及以上系统", Toast.LENGTH_LONG).show();
            initialCrop.recycle();
            return false;
        }
        ShortcutAccessibilityService svc = ShortcutAccessibilityService.getInstance();
        if (svc == null) {
            Toast.makeText(ctx, "请先开启无障碍服务以使用长截图", Toast.LENGTH_LONG).show();
            initialCrop.recycle();
            return false;
        }

        cancelActive();

        LongScreenshotManager mgr = new LongScreenshotManager(svc, initialCrop, new Rect(cropRectPx), displayW, displayH);
        if (!mgr.attachOverlays()) {
            mgr.cleanupResources();
            return false;
        }
        activeInstance = mgr;
        mgr.startPolling();
        return true;
    }

    public static void cancelActive() {
        LongScreenshotManager inst = activeInstance;
        if (inst != null) {
            inst.cancel(false);
        }
    }

    private LongScreenshotManager(ShortcutAccessibilityService svc, Bitmap initialCrop, Rect cropRectPx, int displayW, int displayH) {
        this.appCtx = new ContextThemeWrapper(svc.getApplicationContext(), android.R.style.Theme_DeviceDefault_Light);
        this.wm = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
        this.cropRectPx = cropRectPx;
        this.displayW = displayW;
        this.displayH = displayH;
        this.hidDock = PhraseDockManager.setTemporarilyHidden(true);

        synchronized (stitchLock) {
            this.frameWidth = initialCrop.getWidth();
            this.frameHeight = initialCrop.getHeight();
            this.totalHeight = this.frameHeight;
            this.strips.add(initialCrop);
            Bitmap firstCopy = initialCrop.copy(Bitmap.Config.ARGB_8888, false);
            StitchEngine.FrameFeature firstFeature = StitchEngine.extractFrameFeature(firstCopy);
            this.topFrame = firstCopy;
            this.topFeature = firstFeature;
            this.bottomFrame = firstCopy;
            this.bottomFeature = firstFeature;
            this.downCheckpoints.add(new StitchEngine.Checkpoint(0, firstFeature));
            this.upCheckpoints.add(new StitchEngine.Checkpoint(0, firstFeature));
            this.stitchedCount = 1;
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

    private boolean attachOverlays() {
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
            int gap = dp(10);
            Rect safeBounds = resolveSafeScreenBounds();
            int[] pos = computeControlBarPosition(
                    cropRectPx.left, cropRectPx.top, cropRectPx.right, cropRectPx.bottom,
                    safeBounds.left, safeBounds.top, safeBounds.right, safeBounds.bottom,
                    barW, barH, gap);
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

    private Rect resolveSafeScreenBounds() {
        int padX = dp(12);
        int padTop = dp(24);
        int padBot = dp(16);
        int insetL = 0;
        int insetT = 0;
        int insetR = 0;
        int insetB = 0;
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
        int safeL = Math.max(padX, insetL + dp(8));
        int safeT = Math.max(padTop, insetT + dp(8));
        int safeR = Math.max(safeL + 1, displayW - Math.max(padX, insetR + dp(8)));
        int safeB = Math.max(safeT + 1, displayH - Math.max(padBot, insetB + dp(10)));
        return new Rect(safeL, safeT, safeR, safeB);
    }

    /**
     * 计算工具栏的最佳不遮挡落点：优先下方 → 上方 → 右侧 → 左侧；
     * 仅当选区几乎铺满整屏（四周都放不下）时才回退至安全区底部内侧。
     */
    static int[] computeControlBarPosition(
            int cropL, int cropT, int cropR, int cropB,
            int safeL, int safeT, int safeR, int safeB,
            int barW, int barH, int gap) {
        int maxX = Math.max(safeL, safeR - barW);
        int maxY = Math.max(safeT, safeB - barH);
        int centerX = (cropL + cropR) / 2 - barW / 2;
        int clampedCenterX = Math.max(safeL, Math.min(maxX, centerX));

        // 1. 选区下方（无重叠）
        if (cropB + gap + barH <= safeB) {
            return new int[]{clampedCenterX, Math.max(safeT, cropB + gap)};
        }
        // 2. 选区上方（无重叠）
        if (cropT - gap - barH >= safeT) {
            return new int[]{clampedCenterX, Math.min(maxY, cropT - gap - barH)};
        }
        // 3. 选区右侧（平板竖向大选区时可完全避开选区）
        if (cropR + gap + barW <= safeR) {
            int sideY = Math.max(safeT, Math.min(maxY, cropB - barH));
            return new int[]{Math.max(safeL, cropR + gap), sideY};
        }
        // 4. 选区左侧
        if (cropL - gap - barW >= safeL) {
            int sideY = Math.max(safeT, Math.min(maxY, cropB - barH));
            return new int[]{Math.min(maxX, cropL - gap - barW), sideY};
        }
        // 5. 四周均无空隙（整屏级选区）：置于安全区底部居中
        return new int[]{clampedCenterX, maxY};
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
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#F01E293B"));
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Color.parseColor("#475569"));
        controlBar.setBackground(bg);

        tvStatus = new TextView(appCtx);
        tvStatus.setTextColor(Color.parseColor("#E2E8F0"));
        tvStatus.setTextSize(12f);
        tvStatus.setTypeface(null, Typeface.BOLD);
        tvStatus.setSingleLine(true);
        tvStatus.setEllipsize(TextUtils.TruncateAt.END);
        tvStatus.setMaxWidth(dp(340));
        tvStatus.setPadding(dp(4), 0, dp(4), dp(5));
        tvStatus.setText("📜 长截图中 · 1段 (" + frameWidth + "×" + totalHeight + ") · 滚超可往回滚自动裁剪");
        controlBar.addView(tvStatus, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 与普通截图一致的仿 PixPin 紧凑图标工具栏：[撤回] | [OCR][编辑][贴图] | [✕ 取消][命名保存][✓ 保存复制]
        LinearLayout btnRow = new LinearLayout(appCtx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);

        btnUndo = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_UNDO, Color.parseColor("#FBBF24"), "撤回上一段 (Ctrl+Z)");
        btnUndo.setEnabled(false);
        btnUndo.setOnClickListener(v -> requestUndoLastStep());
        addIconBtn(btnRow, btnUndo, 4);

        addToolbarDivider(btnRow);

        CaptureActionButton btnOcr = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_OCR, Color.parseColor("#60A5FA"), "文字提取 (Enter)");
        btnOcr.setOnClickListener(v -> finishAndExport(EXPORT_OCR));
        addIconBtn(btnRow, btnOcr, 2);

        CaptureActionButton btnEdit = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_EDIT, Color.parseColor("#E2E8F0"), "图片处理 (R)");
        btnEdit.setOnClickListener(v -> finishAndExport(EXPORT_EDIT));
        addIconBtn(btnRow, btnEdit, 2);

        CaptureActionButton btnPin = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_PIN, Color.parseColor("#38BDF8"), "贴图置顶 (P)");
        btnPin.setOnClickListener(v -> finishAndExport(EXPORT_PIN));
        addIconBtn(btnRow, btnPin, 4);

        addToolbarDivider(btnRow);

        CaptureActionButton btnCancel = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_CANCEL, Color.parseColor("#F87171"), "取消 (Esc)");
        btnCancel.setOnClickListener(v -> cancel(true));
        addIconBtn(btnRow, btnCancel, 2);

        CaptureActionButton btnSaveAs = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_SAVE_AS, Color.parseColor("#FBBF24"), "命名保存 (N / Shift+S)");
        btnSaveAs.setOnClickListener(v -> finishAndExport(EXPORT_SAVE_AS));
        addIconBtn(btnRow, btnSaveAs, 2);

        CaptureActionButton btnSaveCopy = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_CONFIRM, Color.parseColor("#4ADE80"), "保存并复制 (Ctrl+C)");
        btnSaveCopy.setOnClickListener(v -> finishAndExport(EXPORT_SAVE_COPY));
        addIconBtn(btnRow, btnSaveCopy, 0);

        controlBar.addView(btnRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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
                        int nx = Math.round(startX + (event.getRawX() - downRawX));
                        int ny = Math.round(startY + (event.getRawY() - downRawY));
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

    private void updateUndoButtonState(boolean canUndo) {
        mainHandler.post(() -> {
            if (btnUndo != null && active) {
                btnUndo.setEnabled(canUndo);
            }
        });
    }

    private void startPolling() {
        mainHandler.postDelayed(periodicPollRunnable, STARTUP_SETTLE_MS + 80L);
    }

    private void handleScrollEvent(int scrollDeltaY, boolean confirmedScroll) {
        long now = SystemClock.uptimeMillis();
        if (confirmedScroll) {
            lastScrollEventTimeMs = now;
            pendingConfirmedScroll = true;
            consecutiveUnchangedFrames = 0;
        } else {
            // 用户正在操作工具栏本身时，忽略通用触摸提示，避免工具栏被触发隐藏
            if (userInteractingWithBar || (now - lastBarInteractionTimeMs < 350L)) {
                return;
            }
            consecutiveUnchangedFrames = 0;
        }
        if (scrollDeltaY != 0) {
            synchronized (scrollHintLock) {
                if (now - lastScrollDeltaTimeMs > 1800L
                        || (pendingScrollDeltaY != 0 && ((pendingScrollDeltaY > 0) != (scrollDeltaY > 0)))) {
                    pendingScrollDeltaY = scrollDeltaY;
                } else {
                    pendingScrollDeltaY += scrollDeltaY;
                }
                lastScrollDeltaTimeMs = now;
            }
        }
        mainHandler.post(() -> {
            if (!active || finishing) return;
            long cur = SystemClock.uptimeMillis();
            long earliest = Math.max(sessionStartTimeMs + STARTUP_SETTLE_MS,
                    lastCaptureRequestTimeMs + captureIntervalMs);
            long delay = Math.max(0L, earliest - cur);
            // 连续滚动时绝不重置/推迟已排队的抓帧任务，保证滚动中途也能以最高帧率连续取帧
            if (!activeCaptureScheduled) {
                activeCaptureScheduled = true;
                mainHandler.postDelayed(activeCaptureRunnable, delay);
            }
            // 额外安排一次停稳后的尾帧捕获，确保最后停留画面精准落盘
            mainHandler.removeCallbacks(trailingSettleRunnable);
            mainHandler.postDelayed(trailingSettleRunnable, SCROLL_TRAILING_SETTLE_MS);
        });
    }

    private void scheduleCaptureAt(long delayMs) {
        mainHandler.post(() -> {
            if (!active || finishing) return;
            mainHandler.removeCallbacks(activeCaptureRunnable);
            activeCaptureScheduled = true;
            mainHandler.postDelayed(activeCaptureRunnable, Math.max(0L, delayMs));
        });
    }

    private int consumePendingScrollDeltaY() {
        long now = SystemClock.uptimeMillis();
        synchronized (scrollHintLock) {
            int val = (now - lastScrollDeltaTimeMs <= 2500L) ? pendingScrollDeltaY : 0;
            pendingScrollDeltaY = 0;
            return val;
        }
    }

    private Rect getControlBarScreenRect() {
        if (controlBar == null || controlLp == null) return null;
        int w = controlBar.getWidth();
        int h = controlBar.getHeight();
        int x = controlLp.x;
        int y = controlLp.y;
        if (w > 0 && h > 0 && controlBar.isAttachedToWindow()) {
            int[] loc = new int[2];
            controlBar.getLocationOnScreen(loc);
            x = loc[0];
            y = loc[1];
            return new Rect(x, y, x + w, y + h);
        }
        int mw = controlBar.getMeasuredWidth();
        int mh = controlBar.getMeasuredHeight();
        if (mw > 0 && mh > 0) {
            return new Rect(x, y, x + mw, y + mh);
        }
        return null;
    }

    private boolean canProbeUncoveredRows(Rect barRect) {
        if (barRect == null || frameHeight <= 0) return false;
        int pad = dp(12);
        int exTop = Math.max(0, barRect.top - cropRectPx.top - pad);
        int exBot = Math.min(frameHeight, barRect.bottom - cropRectPx.top + pad);
        int uncovered = frameHeight - Math.max(0, exBot - exTop);
        return uncovered >= Math.max(16, frameHeight / 8);
    }

    private void triggerCapture(boolean forceCleanCapture) {
        if (!active || finishing || captureInFlight) return;
        synchronized (stitchLock) {
            if (totalHeight >= MAX_TOTAL_HEIGHT) {
                updateStatus("⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击完成", "#FBBF24");
                return;
            }
        }
        long now = SystemClock.uptimeMillis();
        long startupWait = (sessionStartTimeMs + STARTUP_SETTLE_MS) - now;
        if (startupWait > 0L) {
            scheduleCaptureAt(startupWait + 15L);
            return;
        }
        long elapsed = now - lastCaptureRequestTimeMs;
        if (elapsed < captureIntervalMs) {
            return;
        }

        final Rect barRect = getControlBarScreenRect();
        final boolean overlapsCrop = (barRect != null) && Rect.intersects(barRect, cropRectPx);

        if (!overlapsCrop && barHiddenForOverlapCapture) {
            mainHandler.removeCallbacks(restoreBarRunnable);
            barHiddenForOverlapCapture = false;
            if (controlBar != null) {
                controlBar.setVisibility(View.VISIBLE);
            }
        }

        final boolean probeOnly;
        boolean freshlyHidBar = false;
        if (overlapsCrop) {
            if (userInteractingWithBar || (now - lastBarInteractionTimeMs < 350L)) {
                return;
            }
            boolean shouldCleanCapture = forceCleanCapture || pendingConfirmedScroll || barHiddenForOverlapCapture;
            if (!shouldCleanCapture) {
                if (!canProbeUncoveredRows(barRect)) {
                    // 选区几乎完全被工具栏覆盖且当前无滚动事件：空闲时不隐藏工具栏，避免闪烁
                    return;
                }
                probeOnly = true;
            } else {
                probeOnly = false;
                pendingConfirmedScroll = false;
                mainHandler.removeCallbacks(restoreBarRunnable);
                if (!barHiddenForOverlapCapture && controlBar != null) {
                    barHiddenForOverlapCapture = true;
                    controlBar.setVisibility(View.INVISIBLE);
                    controlBar.invalidate();
                    freshlyHidBar = true;
                }
            }
        } else {
            probeOnly = false;
            pendingConfirmedScroll = false;
        }

        captureInFlight = true;
        final boolean hiddenDuringShot = overlapsCrop && !probeOnly;

        Runnable doShot = () -> {
            if (!active || finishing) {
                if (hiddenDuringShot) {
                    scheduleBarRestore(0L);
                }
                captureInFlight = false;
                return;
            }
            final long prevReqTime = lastCaptureRequestTimeMs;
            final long reqTime = SystemClock.uptimeMillis();
            lastCaptureRequestTimeMs = reqTime;
            ShortcutAccessibilityService.captureScreenForLongShot(
                    cropRectPx,
                    safeStitchExecutor,
                    new ShortcutAccessibilityService.LongShotCallback() {
                        @Override
                        public void onCaptured(Bitmap cropped) {
                            lastSuccessfulCaptureRequestTimeMs = reqTime;
                            if (!active || finishing || cropped == null || cropped.isRecycled()) {
                                if (cropped != null && !cropped.isRecycled()) cropped.recycle();
                                captureInFlight = false;
                                if (hiddenDuringShot) {
                                    scheduleBarRestore(0L);
                                }
                                return;
                            }
                            if (probeOnly) {
                                processProbeFrame(cropped, barRect);
                                return;
                            }
                            int scrollDeltaYHint = consumePendingScrollDeltaY();
                            int res = processNewFrame(cropped, scrollDeltaYHint);
                            if (hiddenDuringShot) {
                                long nowMs = SystemClock.uptimeMillis();
                                boolean stillScrolling = (res == RESULT_UPDATED)
                                        || (res == RESULT_UNALIGNED_MOVED)
                                        || pendingConfirmedScroll
                                        || (nowMs - lastScrollEventTimeMs < Math.max(550L, captureIntervalMs + 180L));
                                scheduleBarRestore(stillScrolling ? OVERLAP_BAR_RESTORE_DELAY_MS : 0L);
                            }
                        }

                        @Override
                        public void onFailed(int errorCode) {
                            if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                                long curInterval = captureIntervalMs;
                                if (curInterval < MEDIUM_CAPTURE_INTERVAL_MS) {
                                    captureIntervalMs = MEDIUM_CAPTURE_INTERVAL_MS;
                                } else if (curInterval < HIGH_CAPTURE_INTERVAL_MS) {
                                    captureIntervalMs = HIGH_CAPTURE_INTERVAL_MS;
                                } else if (curInterval < LEGACY_CAPTURE_INTERVAL_MS) {
                                    captureIntervalMs = LEGACY_CAPTURE_INTERVAL_MS;
                                }
                                lastCaptureRequestTimeMs = prevReqTime;
                                long nowMs = SystemClock.uptimeMillis();
                                long refTime = Math.max(lastSuccessfulCaptureRequestTimeMs, prevReqTime);
                                long retryDelay = Math.max(120L, captureIntervalMs - (nowMs - refTime) + 20L);
                                captureInFlight = false;
                                if (hiddenDuringShot) {
                                    pendingConfirmedScroll = true;
                                    scheduleBarRestore(Math.max(OVERLAP_BAR_RESTORE_DELAY_MS, retryDelay + 180L));
                                }
                                scheduleCaptureAt(retryDelay);
                                return;
                            }
                            captureInFlight = false;
                            if (hiddenDuringShot) {
                                scheduleBarRestore(0L);
                            }
                        }
                    });
        };

        if (freshlyHidBar) {
            mainHandler.postDelayed(doShot, 80L);
        } else {
            doShot.run();
        }
    }

    private void scheduleBarRestore(long delayMs) {
        mainHandler.post(() -> {
            if (!active || finishing) return;
            mainHandler.removeCallbacks(restoreBarRunnable);
            if (!barHiddenForOverlapCapture) return;
            if (delayMs <= 0L) {
                restoreBarRunnable.run();
            } else {
                mainHandler.postDelayed(restoreBarRunnable, delayMs);
            }
        });
    }

    /**
     * 工具栏与选区重叠时的“无隐藏变更探测”：
     * 跳过工具栏遮挡行对比未遮挡区域，若页面未滚动则直接丢弃，工具栏全程不隐藏不闪烁；
     * 若检测到未遮挡区域发生滚动，再触发一次干净隐藏抓帧。
     */
    private void processProbeFrame(Bitmap probeFrame, Rect barRect) {
        boolean detectedChange = false;
        try {
            if (!active || finishing) return;
            synchronized (stitchLock) {
                if (bottomFeature == null || topFeature == null
                        || probeFrame.getWidth() != frameWidth
                        || probeFrame.getHeight() != frameHeight) {
                    return;
                }
                int pad = dp(12);
                int exTop = Math.max(0, barRect.top - cropRectPx.top - pad);
                int exBot = Math.min(frameHeight, barRect.bottom - cropRectPx.top + pad);
                StitchEngine.FrameFeature probeFeature = StitchEngine.extractFrameFeature(probeFrame);
                int[] refLuma = (lastUnalignedLumaGrid != null)
                        ? lastUnalignedLumaGrid
                        : ((lastDirection == DIR_UP) ? topFeature.lumaGrid : bottomFeature.lumaGrid);
                float mad = StitchEngine.computeFrameMadExcludingRows(
                        refLuma, probeFeature.lumaGrid, frameHeight, exTop, exBot);
                if (mad >= 1.5f) {
                    detectedChange = true;
                    lastUnalignedLumaGrid = null;
                    consecutiveUnchangedFrames = 0;
                } else {
                    consecutiveUnchangedFrames++;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (!probeFrame.isRecycled()) {
                probeFrame.recycle();
            }
            captureInFlight = false;
        }
        if (detectedChange && active && !finishing) {
            lastScrollEventTimeMs = SystemClock.uptimeMillis();
            pendingConfirmedScroll = true;
            long now = SystemClock.uptimeMillis();
            long earliest = lastCaptureRequestTimeMs + captureIntervalMs;
            long delay = Math.max(0L, earliest - now);
            mainHandler.postDelayed(() -> {
                if (active && !finishing && !captureInFlight) {
                    triggerCapture(true);
                } else if (active && !finishing) {
                    scheduleCaptureAt(60L);
                }
            }, delay);
        }
    }

    private static class UndoStep {
        final boolean isRollback;
        final boolean isBottomEdge;
        final int deltaHeight;         // 拼接时为 +dy，回滚裁剪时为 -backDy
        final int addedStripHeight;    // 拼接时新增的 strip 高度（dy + seamTrim）
        Bitmap restoredEdge;           // 拼接时被裁掉的接缝片段 / 回滚时被裁掉的片段
        Bitmap prevEdgeFrame;          // 操作前的 bottomFrame 或 topFrame
        final StitchEngine.FrameFeature prevEdgeFeature;
        final int prevDirection;
        final int prevStitchedCount;
        final int prevAddedTopHeight;
        final int prevAddedBottomHeight;

        UndoStep(boolean isRollback, boolean isBottomEdge, int deltaHeight, int addedStripHeight,
                 Bitmap restoredEdge, Bitmap prevEdgeFrame, StitchEngine.FrameFeature prevEdgeFeature,
                 int prevDirection, int prevStitchedCount, int prevAddedTopHeight, int prevAddedBottomHeight) {
            this.isRollback = isRollback;
            this.isBottomEdge = isBottomEdge;
            this.deltaHeight = deltaHeight;
            this.addedStripHeight = addedStripHeight;
            this.restoredEdge = restoredEdge;
            this.prevEdgeFrame = prevEdgeFrame;
            this.prevEdgeFeature = prevEdgeFeature;
            this.prevDirection = prevDirection;
            this.prevStitchedCount = prevStitchedCount;
            this.prevAddedTopHeight = prevAddedTopHeight;
            this.prevAddedBottomHeight = prevAddedBottomHeight;
        }
    }

    private void recordCheckpoint(List<StitchEngine.Checkpoint> list, int addedH, StitchEngine.FrameFeature feat) {
        if (feat == null || addedH < 0) return;
        int minGap = Math.max(100, frameHeight / 4);
        if (!list.isEmpty()) {
            StitchEngine.Checkpoint last = list.get(list.size() - 1);
            if (addedH <= last.addedHeight) return;
            if (addedH - last.addedHeight < minGap) return;
        }
        list.add(new StitchEngine.Checkpoint(addedH, feat));
        while (list.size() > MAX_CHECKPOINTS) {
            // 保留起点检查点（下标 0）
            list.remove(1);
        }
    }

    private static void pruneCheckpoints(List<StitchEngine.Checkpoint> list, int maxAddedHeight) {
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).addedHeight > maxAddedHeight) {
                list.remove(i);
            }
        }
    }

    private void pushUndoStep(UndoStep step) {
        undoStack.push(step);
        while (undoStack.size() > MAX_UNDO_STEPS) {
            UndoStep oldest = undoStack.removeLast();
            recycleUndoStep(oldest);
        }
        updateUndoButtonState(!undoStack.isEmpty());
    }

    private void recycleUndoStep(UndoStep step) {
        if (step == null) return;
        if (step.restoredEdge != null && !step.restoredEdge.isRecycled()) {
            step.restoredEdge.recycle();
        }
        step.restoredEdge = null;
        if (step.prevEdgeFrame != null && !step.prevEdgeFrame.isRecycled()
                && step.prevEdgeFrame != topFrame && step.prevEdgeFrame != bottomFrame) {
            step.prevEdgeFrame.recycle();
        }
        step.prevEdgeFrame = null;
    }

    private void requestUndoLastStep() {
        if (!active || finishing) return;
        stitchExecutor.execute(this::undoLastStepInternal);
    }

    private void undoLastStepInternal() {
        if (!active || finishing) return;
        synchronized (stitchLock) {
            if (undoStack.isEmpty()) {
                updateUndoButtonState(false);
                updateStatus("📜 已是最初画面 · 1段 (" + frameWidth + "×" + totalHeight + ")", "#CBD5E1");
                return;
            }
            UndoStep step = undoStack.pop();
            if (step.isRollback) {
                // 撤回「回滚裁剪」：把刚才裁掉的片段接回对应边缘
                if (step.restoredEdge != null && !step.restoredEdge.isRecycled()) {
                    if (step.isBottomEdge) {
                        strips.add(step.restoredEdge);
                    } else {
                        strips.add(0, step.restoredEdge);
                    }
                    step.restoredEdge = null;
                }
                totalHeight -= step.deltaHeight; // deltaHeight 为负，减去即恢复增加
            } else {
                // 撤回「拼接延伸」：裁掉新增的 strip，并还原接缝处曾修剪的片段
                if (step.isBottomEdge) {
                    trimStripsFromBottom(step.addedStripHeight);
                    if (step.restoredEdge != null && !step.restoredEdge.isRecycled()) {
                        strips.add(step.restoredEdge);
                        step.restoredEdge = null;
                    }
                } else {
                    trimStripsFromTop(step.addedStripHeight);
                    if (step.restoredEdge != null && !step.restoredEdge.isRecycled()) {
                        strips.add(0, step.restoredEdge);
                        step.restoredEdge = null;
                    }
                }
                totalHeight -= step.deltaHeight;
            }

            if (step.isBottomEdge) {
                if (bottomFrame != null && bottomFrame != topFrame && bottomFrame != step.prevEdgeFrame
                        && !bottomFrame.isRecycled()) {
                    bottomFrame.recycle();
                }
                bottomFrame = step.prevEdgeFrame;
                bottomFeature = step.prevEdgeFeature;
            } else {
                if (topFrame != null && topFrame != bottomFrame && topFrame != step.prevEdgeFrame
                        && !topFrame.isRecycled()) {
                    topFrame.recycle();
                }
                topFrame = step.prevEdgeFrame;
                topFeature = step.prevEdgeFeature;
            }
            step.prevEdgeFrame = null;
            lastDirection = step.prevDirection;
            stitchedCount = step.prevStitchedCount;
            addedTopHeight = step.prevAddedTopHeight;
            addedBottomHeight = step.prevAddedBottomHeight;
            passedBlankBridge = false;
            blankBridgeBgLuma = -1;
            lastUnalignedLumaGrid = null;
            consecutiveUnalignedFrames = 0;
            if (totalHeight <= frameHeight) {
                totalHeight = frameHeight;
                addedTopHeight = 0;
                addedBottomHeight = 0;
                lastDirection = DIR_NONE;
            }
            pruneCheckpoints(downCheckpoints, addedBottomHeight);
            pruneCheckpoints(upCheckpoints, addedTopHeight);

            updateUndoButtonState(!undoStack.isEmpty());
            updateStatus("↩️ 已撤回上一步 · " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ")", "#93C5FD");
        }
    }

    private int applyExtendDown(Bitmap nextFrame, StitchEngine.FrameFeature nextFeature,
                                StitchEngine.StitchMatch chosen) {
        int dy = chosen.dy;
        if (totalHeight + dy > MAX_TOTAL_HEIGHT) {
            dy = MAX_TOTAL_HEIGHT - totalHeight;
        }
        if (dy <= 0) {
            nextFrame.recycle();
            updateStatus("⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击完成", "#FBBF24");
            return RESULT_UPDATED;
        }
        int prevDir = lastDirection;
        int prevCount = stitchedCount;
        int prevTopH = addedTopHeight;
        int prevBotH = addedBottomHeight;

        int matchStartPrev = chosen.matchStartNext + dy;
        int matchEndPrev = chosen.matchEndNext + dy;

        // 自动擦除停留在已验证滚动区内的静态鼠标光标
        StitchEngine.eraseStaticCursorDown(
                strips, frameWidth, frameHeight, totalHeight,
                bottomFrame, nextFrame, dy, matchStartPrev, matchEndPrev);

        // 强制剔除底部未随页面滚动的固定白带/底栏，并在已验证重叠区内找最干净的空白行作为接缝
        int seamTrim = 0;
        Bitmap savedTail = null;
        if (!strips.isEmpty() && dy == chosen.dy) {
            int minTrim = Math.max(4, frameHeight - 1 - matchEndPrev);
            int maxTrim = Math.min(totalHeight - 16,
                    Math.min(frameHeight - dy - 1, Math.min(minTrim + 120, frameHeight - matchStartPrev - 6)));
            if (maxTrim >= minTrim && minTrim < frameHeight - dy - 4) {
                seamTrim = StitchEngine.findBestBlankRowTrimInRange(
                        bottomFeature.rowVariance, frameHeight, minTrim, maxTrim, true);
            }
            if (seamTrim > 0 && seamTrim < totalHeight - 8 && (frameHeight - dy - seamTrim) >= 0) {
                savedTail = extractStripsFromBottom(seamTrim);
                trimStripsFromBottom(seamTrim);
            } else {
                seamTrim = 0;
            }
        }

        int srcY = frameHeight - dy - seamTrim;
        int stripH = dy + seamTrim;
        Bitmap newStrip = Bitmap.createBitmap(nextFrame, 0, srcY, frameWidth, stripH);
        strips.add(newStrip);
        totalHeight += dy;
        addedBottomHeight += dy;
        stitchedCount++;
        lastDirection = DIR_DOWN;
        passedBlankBridge = false;
        blankBridgeBgLuma = -1;
        lastUnalignedLumaGrid = null;
        consecutiveUnalignedFrames = 0;

        Bitmap prevBottom = bottomFrame;
        StitchEngine.FrameFeature prevBottomFeat = bottomFeature;
        bottomFrame = nextFrame;
        bottomFeature = nextFeature;
        recordCheckpoint(downCheckpoints, addedBottomHeight, bottomFeature);

        pushUndoStep(new UndoStep(
                false, true, dy, stripH,
                savedTail, prevBottom, prevBottomFeat, prevDir, prevCount, prevTopH, prevBotH));
        updateStatus("✅ 已拼接↓ " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ") · 滚超可往回滚", "#86EFAC");
        return RESULT_UPDATED;
    }

    private int applyExtendUp(Bitmap nextFrame, StitchEngine.FrameFeature nextFeature,
                              StitchEngine.StitchMatch chosen) {
        int dy = chosen.dy;
        if (totalHeight + dy > MAX_TOTAL_HEIGHT) {
            dy = MAX_TOTAL_HEIGHT - totalHeight;
        }
        if (dy <= 0) {
            nextFrame.recycle();
            updateStatus("⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击完成", "#FBBF24");
            return RESULT_UPDATED;
        }
        int prevDir = lastDirection;
        int prevCount = stitchedCount;
        int prevTopH = addedTopHeight;
        int prevBotH = addedBottomHeight;

        int matchStartTop = chosen.matchStartNext;
        int matchEndTop = chosen.matchEndNext;

        // 向上拼接：强制剔除顶部未随页面滚动的固定顶栏，并在已验证重叠区内找空白行作为接缝
        int seamTrim = 0;
        Bitmap savedHead = null;
        if (!strips.isEmpty() && dy == chosen.dy) {
            int minTrim = Math.max(4, matchStartTop);
            int maxTrim = Math.min(totalHeight - 16, Math.min(minTrim + 120, matchEndTop - 6));
            if (maxTrim >= minTrim && minTrim < frameHeight - dy - 4) {
                seamTrim = StitchEngine.findBestBlankRowTrimInRange(
                        topFeature.rowVariance, frameHeight, minTrim, maxTrim, false);
            }
            if (seamTrim > 0 && seamTrim < totalHeight - 8 && (dy + seamTrim) <= frameHeight) {
                savedHead = extractStripsFromTop(seamTrim);
                trimStripsFromTop(seamTrim);
            } else {
                seamTrim = 0;
            }
        }

        int stripH = dy + seamTrim;
        Bitmap newTopStrip = Bitmap.createBitmap(nextFrame, 0, 0, frameWidth, stripH);
        strips.add(0, newTopStrip);
        totalHeight += dy;
        addedTopHeight += dy;
        stitchedCount++;
        lastDirection = DIR_UP;
        passedBlankBridge = false;
        blankBridgeBgLuma = -1;
        lastUnalignedLumaGrid = null;
        consecutiveUnalignedFrames = 0;

        Bitmap prevTop = topFrame;
        StitchEngine.FrameFeature prevTopFeat = topFeature;
        topFrame = nextFrame;
        topFeature = nextFeature;
        recordCheckpoint(upCheckpoints, addedTopHeight, topFeature);

        pushUndoStep(new UndoStep(
                false, false, dy, stripH,
                savedHead, prevTop, prevTopFeat, prevDir, prevCount, prevTopH, prevBotH));
        updateStatus("✅ 已拼接↑ " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ") · 滚超可往回滚", "#86EFAC");
        return RESULT_UPDATED;
    }

    private int applyRollbackBottom(Bitmap nextFrame, StitchEngine.FrameFeature nextFeature,
                                    int backDy, String statusMsg) {
        Bitmap removedTail = extractStripsFromBottom(backDy);
        trimStripsFromBottom(backDy);
        int prevDir = lastDirection;
        int prevCount = stitchedCount;
        int prevTopH = addedTopHeight;
        int prevBotH = addedBottomHeight;
        Bitmap prevBottom = bottomFrame;
        StitchEngine.FrameFeature prevBottomFeat = bottomFeature;

        addedBottomHeight = Math.max(0, addedBottomHeight - backDy);
        totalHeight = frameHeight + addedTopHeight + addedBottomHeight;
        if (addedBottomHeight == 0 && addedTopHeight == 0) {
            totalHeight = frameHeight;
            stitchedCount = 1;
            lastDirection = DIR_NONE;
        } else {
            stitchedCount = Math.max(1, stitchedCount - 1);
        }
        pruneCheckpoints(downCheckpoints, addedBottomHeight);
        passedBlankBridge = false;
        blankBridgeBgLuma = -1;
        lastUnalignedLumaGrid = null;
        consecutiveUnalignedFrames = 0;
        bottomFrame = nextFrame;
        bottomFeature = nextFeature;

        pushUndoStep(new UndoStep(
                true, true, -backDy, 0,
                removedTail, prevBottom, prevBottomFeat, prevDir, prevCount, prevTopH, prevBotH));
        updateStatus(statusMsg, "#93C5FD");
        return RESULT_UPDATED;
    }

    private int applyRollbackTop(Bitmap nextFrame, StitchEngine.FrameFeature nextFeature,
                                 int backDy, String statusMsg) {
        Bitmap removedHead = extractStripsFromTop(backDy);
        trimStripsFromTop(backDy);
        int prevDir = lastDirection;
        int prevCount = stitchedCount;
        int prevTopH = addedTopHeight;
        int prevBotH = addedBottomHeight;
        Bitmap prevTop = topFrame;
        StitchEngine.FrameFeature prevTopFeat = topFeature;

        addedTopHeight = Math.max(0, addedTopHeight - backDy);
        totalHeight = frameHeight + addedTopHeight + addedBottomHeight;
        if (addedTopHeight == 0 && addedBottomHeight == 0) {
            totalHeight = frameHeight;
            stitchedCount = 1;
            lastDirection = DIR_NONE;
        } else {
            stitchedCount = Math.max(1, stitchedCount - 1);
        }
        pruneCheckpoints(upCheckpoints, addedTopHeight);
        passedBlankBridge = false;
        blankBridgeBgLuma = -1;
        lastUnalignedLumaGrid = null;
        consecutiveUnalignedFrames = 0;
        topFrame = nextFrame;
        topFeature = nextFeature;

        pushUndoStep(new UndoStep(
                true, false, -backDy, 0,
                removedHead, prevTop, prevTopFeat, prevDir, prevCount, prevTopH, prevBotH));
        updateStatus(statusMsg, "#93C5FD");
        return RESULT_UPDATED;
    }

    private int tryBlankBridgeOrSkip(Bitmap nextFrame, StitchEngine.FrameFeature nextFeature, int scrollDeltaYHint) {
        if (scrollDeltaYHint < 0) return -1;
        StitchEngine.BlankBridgeResult bridge = StitchEngine.tryBlankBridgeDown(
                bottomFeature, nextFeature, scrollDeltaYHint, passedBlankBridge, blankBridgeBgLuma);
        if (bridge == null) return -1;
        if (bridge.isPureBlankPassThrough) {
            passedBlankBridge = true;
            blankBridgeBgLuma = bridge.bgLuma;
            lastUnalignedLumaGrid = null;
            consecutiveUnalignedFrames = 0;
            nextFrame.recycle();
            updateStatus("📜 正在经过空白区，继续向下滚动即可自动续接...", "#93C5FD");
            return RESULT_UPDATED;
        }
        if (bridge.match != null) {
            int bDy = bridge.match.dy;
            if (totalHeight + bDy > MAX_TOTAL_HEIGHT) {
                bDy = MAX_TOTAL_HEIGHT - totalHeight;
            }
            if (bDy <= 0) {
                nextFrame.recycle();
                updateStatus("⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击完成", "#FBBF24");
                return RESULT_UPDATED;
            }
            int prevDir = lastDirection;
            int prevCount = stitchedCount;
            int prevTopH = addedTopHeight;
            int prevBotH = addedBottomHeight;
            int seamTrim = 0;
            Bitmap savedTail = null;
            if (!strips.isEmpty() && bDy == bridge.match.dy && bridge.staticBot > 0
                    && bridge.staticBot < totalHeight - 8
                    && (frameHeight - bDy - bridge.staticBot) >= 0) {
                seamTrim = bridge.staticBot;
                savedTail = extractStripsFromBottom(seamTrim);
                trimStripsFromBottom(seamTrim);
            }
            int srcY = frameHeight - bDy - seamTrim;
            int stripH = bDy + seamTrim;
            Bitmap newStrip = Bitmap.createBitmap(nextFrame, 0, srcY, frameWidth, stripH);
            strips.add(newStrip);
            totalHeight += bDy;
            addedBottomHeight += bDy;
            stitchedCount++;
            lastDirection = DIR_DOWN;
            passedBlankBridge = false;
            blankBridgeBgLuma = -1;
            lastUnalignedLumaGrid = null;
            consecutiveUnalignedFrames = 0;

            Bitmap prevBottom = bottomFrame;
            StitchEngine.FrameFeature prevBottomFeat = bottomFeature;
            bottomFrame = nextFrame;
            bottomFeature = nextFeature;
            recordCheckpoint(downCheckpoints, addedBottomHeight, bottomFeature);

            pushUndoStep(new UndoStep(
                    false, true, bDy, stripH,
                    savedTail, prevBottom, prevBottomFeat, prevDir, prevCount, prevTopH, prevBotH));
            updateStatus("✅ 已跨空白区拼接↓ " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ") · 滚超可往回滚", "#86EFAC");
            return RESULT_UPDATED;
        }
        return -1;
    }

    private int processNewFrame(Bitmap nextFrame, int scrollDeltaYHint) {
        boolean frameChanged = false;
        try {
            if (!active || finishing) {
                nextFrame.recycle();
                return RESULT_UNCHANGED;
            }
            synchronized (stitchLock) {
                if (bottomFrame == null || bottomFrame.isRecycled()
                        || bottomFeature == null
                        || topFrame == null || topFrame.isRecycled()
                        || topFeature == null
                        || nextFrame.getWidth() != frameWidth
                        || nextFrame.getHeight() != frameHeight) {
                    nextFrame.recycle();
                    return RESULT_UNCHANGED;
                }

                StitchEngine.FrameFeature nextFeature = StitchEngine.extractFrameFeature(nextFrame);
                StitchEngine.FrameFeature refFeature = (addedTopHeight > 0) ? topFeature : bottomFeature;
                float madBottom = StitchEngine.computeFrameMad(bottomFeature.lumaGrid, nextFeature.lumaGrid, frameHeight);
                float madTop = (topFeature == bottomFeature)
                        ? madBottom
                        : StitchEngine.computeFrameMad(topFeature.lumaGrid, nextFeature.lumaGrid, frameHeight);
                float madRef = (addedTopHeight > 0) ? madTop : madBottom;
                if (madRef < 1.5f || StitchEngine.isEffectivelyUnchanged(refFeature, nextFeature)) {
                    consecutiveUnchangedFrames++;
                    nextFrame.recycle();
                    return RESULT_UNCHANGED;
                }
                frameChanged = true;
                consecutiveUnchangedFrames = 0;

                if (addedBottomHeight > 0) {
                    // Case A：已锁定向下拼接会话，任何回滚均仅裁剪底部，绝不误删顶部
                    if (madTop < 1.5f || StitchEngine.isEffectivelyUnchanged(topFeature, nextFeature)) {
                        int backDy = addedBottomHeight;
                        return applyRollbackBottom(nextFrame, nextFeature, backDy,
                                "✂️ 已回到起点并裁剪底部 " + backDy + "px (" + frameWidth + "×" + frameHeight + ")");
                    }
                    StitchEngine.StitchMatch downMatch = StitchEngine.findVerticalScrollOffset(
                            bottomFeature, nextFeature, Math.max(0, scrollDeltaYHint));
                    if (downMatch != null) {
                        return applyExtendDown(nextFrame, nextFeature, downMatch);
                    }
                    StitchEngine.StitchMatch rollbackBottom = StitchEngine.findVerticalScrollOffset(nextFeature, bottomFeature);
                    if (rollbackBottom != null && rollbackBottom.dy <= addedBottomHeight) {
                        return applyRollbackBottom(nextFrame, nextFeature, rollbackBottom.dy,
                                "✂️ 检测到回滚，已裁剪底部 " + rollbackBottom.dy + "px (" + frameWidth + "×" + (totalHeight - rollbackBottom.dy) + ")");
                    }
                    int newAdded = StitchEngine.findCheckpointRollbackNewAddedHeight(
                            downCheckpoints, addedBottomHeight, nextFeature, true);
                    if (newAdded >= 0 && newAdded < addedBottomHeight) {
                        int backDy = addedBottomHeight - newAdded;
                        return applyRollbackBottom(nextFrame, nextFeature, backDy,
                                "✂️ 已回滚对齐，裁剪底部 " + backDy + "px (" + frameWidth + "×" + (totalHeight - backDy) + ")");
                    }
                    int bridged = tryBlankBridgeOrSkip(nextFrame, nextFeature, scrollDeltaYHint);
                    if (bridged >= 0) return bridged;
                } else if (addedTopHeight > 0) {
                    // Case B：已锁定向上拼接会话，任何回滚均仅裁剪顶部，绝不误删底部
                    if (madBottom < 1.5f || StitchEngine.isEffectivelyUnchanged(bottomFeature, nextFeature)) {
                        int backDy = addedTopHeight;
                        return applyRollbackTop(nextFrame, nextFeature, backDy,
                                "✂️ 已回到起点并裁剪顶部 " + backDy + "px (" + frameWidth + "×" + frameHeight + ")");
                    }
                    StitchEngine.StitchMatch upMatch = StitchEngine.findVerticalScrollOffset(nextFeature, topFeature);
                    if (upMatch != null) {
                        return applyExtendUp(nextFrame, nextFeature, upMatch);
                    }
                    StitchEngine.StitchMatch rollbackTop = StitchEngine.findVerticalScrollOffset(topFeature, nextFeature);
                    if (rollbackTop != null && rollbackTop.dy <= addedTopHeight) {
                        return applyRollbackTop(nextFrame, nextFeature, rollbackTop.dy,
                                "✂️ 检测到回滚，已裁剪顶部 " + rollbackTop.dy + "px (" + frameWidth + "×" + (totalHeight - rollbackTop.dy) + ")");
                    }
                    int newAdded = StitchEngine.findCheckpointRollbackNewAddedHeight(
                            upCheckpoints, addedTopHeight, nextFeature, false);
                    if (newAdded >= 0 && newAdded < addedTopHeight) {
                        int backDy = addedTopHeight - newAdded;
                        return applyRollbackTop(nextFrame, nextFeature, backDy,
                                "✂️ 已回滚对齐，裁剪顶部 " + backDy + "px (" + frameWidth + "×" + (totalHeight - backDy) + ")");
                    }
                } else {
                    // Case C：初始单屏阶段，优先匹配向下滚动，仅在无向下匹配且向上位移足够大时锁定向上
                    StitchEngine.StitchMatch downMatch = StitchEngine.findVerticalScrollOffset(
                            bottomFeature, nextFeature, Math.max(0, scrollDeltaYHint));
                    if (downMatch != null) {
                        return applyExtendDown(nextFrame, nextFeature, downMatch);
                    }
                    StitchEngine.StitchMatch upMatch = StitchEngine.findVerticalScrollOffset(nextFeature, topFeature);
                    if (upMatch != null && upMatch.dy >= Math.max(24, frameHeight / 25)) {
                        return applyExtendUp(nextFrame, nextFeature, upMatch);
                    }
                    int bridged = tryBlankBridgeOrSkip(nextFrame, nextFeature, scrollDeltaYHint);
                    if (bridged >= 0) return bridged;
                }

                // 极小滚动（尚未达到最小拼接位移）：静默等待用户再滚一点，避免误报
                if (StitchEngine.isTinyUnstitchedShift(refFeature, nextFeature, Math.max(14, frameHeight / 100))) {
                    nextFrame.recycle();
                    return RESULT_UNCHANGED;
                }
                if (lastUnalignedLumaGrid != null
                        && StitchEngine.computeFrameMad(lastUnalignedLumaGrid, nextFeature.lumaGrid, frameHeight) < 1.5f) {
                    nextFrame.recycle();
                    return RESULT_UNALIGNED_STILL;
                }

                lastUnalignedLumaGrid = nextFeature.lumaGrid;
                consecutiveUnalignedFrames++;
                if (consecutiveUnalignedFrames == 1 && (SystemClock.uptimeMillis() - lastScrollEventTimeMs < 300L)) {
                    updateStatus("📜 正在对齐重叠区...", "#93C5FD");
                } else {
                    updateStatus("⚠️ 未对齐重叠区，请稍往回滚一点", "#FBBF24");
                }
                nextFrame.recycle();
                return RESULT_UNALIGNED_MOVED;
            }
        } catch (Throwable t) {
            if (!nextFrame.isRecycled()) nextFrame.recycle();
            return frameChanged ? RESULT_UNALIGNED_MOVED : RESULT_UNCHANGED;
        } finally {
            captureInFlight = false;
        }
    }

    private Bitmap extractStripsFromBottom(int pixels) {
        if (pixels <= 0 || strips.isEmpty() || frameWidth <= 0) return null;
        int actual = Math.min(pixels, totalHeight);
        if (actual <= 0) return null;
        Bitmap out = Bitmap.createBitmap(frameWidth, actual, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        int remain = actual;
        for (int i = strips.size() - 1; i >= 0 && remain > 0; i--) {
            Bitmap strip = strips.get(i);
            if (strip == null || strip.isRecycled()) continue;
            int sh = strip.getHeight();
            int take = Math.min(remain, sh);
            int srcTop = sh - take;
            int dstTop = remain - take;
            canvas.drawBitmap(strip, new Rect(0, srcTop, frameWidth, sh),
                    new Rect(0, dstTop, frameWidth, dstTop + take), null);
            remain -= take;
        }
        return out;
    }

    private Bitmap extractStripsFromTop(int pixels) {
        if (pixels <= 0 || strips.isEmpty() || frameWidth <= 0) return null;
        int actual = Math.min(pixels, totalHeight);
        if (actual <= 0) return null;
        Bitmap out = Bitmap.createBitmap(frameWidth, actual, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        int copied = 0;
        for (int i = 0; i < strips.size() && copied < actual; i++) {
            Bitmap strip = strips.get(i);
            if (strip == null || strip.isRecycled()) continue;
            int sh = strip.getHeight();
            int take = Math.min(actual - copied, sh);
            canvas.drawBitmap(strip, new Rect(0, 0, frameWidth, take),
                    new Rect(0, copied, frameWidth, copied + take), null);
            copied += take;
        }
        return out;
    }

    private void trimStripsFromBottom(int pixelsToTrim) {
        int remain = pixelsToTrim;
        while (remain > 0 && !strips.isEmpty()) {
            int lastIdx = strips.size() - 1;
            Bitmap last = strips.get(lastIdx);
            int h = last.getHeight();
            if (remain >= h) {
                strips.remove(lastIdx);
                last.recycle();
                remain -= h;
            } else {
                Bitmap trimmed = Bitmap.createBitmap(last, 0, 0, frameWidth, h - remain);
                strips.set(lastIdx, trimmed);
                last.recycle();
                remain = 0;
            }
        }
    }

    private void trimStripsFromTop(int pixelsToTrim) {
        int remain = pixelsToTrim;
        while (remain > 0 && !strips.isEmpty()) {
            Bitmap first = strips.get(0);
            int h = first.getHeight();
            if (remain >= h) {
                strips.remove(0);
                first.recycle();
                remain -= h;
            } else {
                Bitmap trimmed = Bitmap.createBitmap(first, 0, remain, frameWidth, h - remain);
                strips.set(0, trimmed);
                first.recycle();
                remain = 0;
            }
        }
    }

    private void updateStatus(String text, String colorHex) {
        mainHandler.post(() -> {
            if (tvStatus != null && active) {
                tvStatus.setText(text);
                tvStatus.setTextColor(Color.parseColor(colorHex));
            }
        });
    }

    private void finishAndExport(int exportMode) {
        if (!active || finishing) return;
        finishing = true;
        active = false;
        if (activeInstance == this) activeInstance = null;

        mainHandler.removeCallbacks(activeCaptureRunnable);
        mainHandler.removeCallbacks(trailingSettleRunnable);
        mainHandler.removeCallbacks(periodicPollRunnable);
        mainHandler.removeCallbacks(restoreBarRunnable);
        barHiddenForOverlapCapture = false;
        activeCaptureScheduled = false;
        detachOverlays();
        if (hidDock) PhraseDockManager.setTemporarilyHidden(false);

        Toast.makeText(appCtx,
                exportMode == EXPORT_SAVE_COPY ? "⏳ 正在保存并复制长截图..."
                        : exportMode == EXPORT_PIN ? "⏳ 正在生成置顶贴图..."
                        : "⏳ 正在合成长截图...",
                Toast.LENGTH_SHORT).show();

        stitchExecutor.execute(() -> {
            Bitmap finalBmp = null;
            Bitmap pinBmp = null;
            File outFile = null;
            Uri savedUri = null;
            Exception error = null;
            try {
                synchronized (stitchLock) {
                    if (strips.isEmpty() || frameWidth <= 0 || totalHeight <= 0) {
                        throw new Exception("无有效截图内容");
                    }
                    int actualHeight = 0;
                    for (Bitmap strip : strips) {
                        if (strip != null && !strip.isRecycled()) {
                            actualHeight += strip.getHeight();
                        }
                    }
                    if (actualHeight <= 0) throw new Exception("无有效截图内容");
                    finalBmp = Bitmap.createBitmap(frameWidth, actualHeight, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(finalBmp);
                    int y = 0;
                    for (Bitmap strip : strips) {
                        if (strip != null && !strip.isRecycled()) {
                            canvas.drawBitmap(strip, 0, y, null);
                            y += strip.getHeight();
                        }
                    }
                }

                if (exportMode == EXPORT_PIN || exportMode == EXPORT_SAVE_AS) {
                    pinBmp = finalBmp;
                    finalBmp = null; // 移交所有权给贴图或命名保存页
                } else if (exportMode == EXPORT_SAVE_COPY) {
                    savedUri = RedactActivity.saveBitmapToGallery(appCtx, finalBmp);
                    if (savedUri == null) {
                        throw new Exception("保存图片到相册失败");
                    }
                } else {
                    outFile = new File(appCtx.getCacheDir(), "area_crop_" + System.currentTimeMillis() + ".png");
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        finalBmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    }
                }
            } catch (Exception e) {
                error = e;
                if (pinBmp != null && !pinBmp.isRecycled()) {
                    pinBmp.recycle();
                    pinBmp = null;
                }
            } finally {
                if (finalBmp != null && !finalBmp.isRecycled()) {
                    finalBmp.recycle();
                }
                cleanupBitmapsOnly();
                stitchExecutor.shutdown();
            }

            final File resultFile = outFile;
            final Uri resultUri = savedUri;
            final Bitmap resultPinBmp = pinBmp;
            final Exception finalErr = error;
            mainHandler.post(() -> {
                if (finalErr != null) {
                    if (resultPinBmp != null && !resultPinBmp.isRecycled()) resultPinBmp.recycle();
                    Toast.makeText(appCtx, "❌ 长截图导出失败: " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
                    return;
                }
                if (exportMode == EXPORT_PIN) {
                    if (resultPinBmp != null && !resultPinBmp.isRecycled()) {
                        PinOverlayManager.pinBitmap(appCtx, resultPinBmp);
                    }
                    return;
                }
                if (exportMode == EXPORT_SAVE_AS) {
                    if (resultPinBmp != null && !resultPinBmp.isRecycled()) {
                        SaveAsActivity.launch(appCtx, resultPinBmp);
                    }
                    return;
                }
                if (exportMode == EXPORT_SAVE_COPY) {
                    if (resultUri == null) {
                        Toast.makeText(appCtx, "❌ 保存图片失败", Toast.LENGTH_LONG).show();
                        return;
                    }
                    RedactActivity.copyImageUriToClipboard(appCtx, resultUri);
                    Toast.makeText(appCtx, "✅ 已保存到相册并复制图片到剪贴板", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (resultFile == null) {
                    Toast.makeText(appCtx, "❌ 长截图合成失败: 未知错误", Toast.LENGTH_LONG).show();
                    return;
                }
                Intent intent;
                if (exportMode == EXPORT_OCR) {
                    intent = new Intent(appCtx, MainActivity.class);
                    intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, resultFile.getAbsolutePath());
                    intent.putExtra(MainActivity.EXTRA_DIRECT_OCR, true);
                } else {
                    intent = new Intent(appCtx, RedactActivity.class);
                    intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, resultFile.getAbsolutePath());
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    appCtx.startActivity(intent);
                } catch (Exception e) {
                    Toast.makeText(appCtx, "❌ 打开结果界面失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void cancel(boolean showToast) {
        if (!active && !finishing) {
            cleanupResources();
            return;
        }
        active = false;
        finishing = true;
        if (activeInstance == this) activeInstance = null;

        mainHandler.removeCallbacks(activeCaptureRunnable);
        mainHandler.removeCallbacks(trailingSettleRunnable);
        mainHandler.removeCallbacks(periodicPollRunnable);
        mainHandler.removeCallbacks(restoreBarRunnable);
        barHiddenForOverlapCapture = false;
        activeCaptureScheduled = false;
        detachOverlays();
        if (hidDock) PhraseDockManager.setTemporarilyHidden(false);
        stitchExecutor.execute(() -> {
            cleanupBitmapsOnly();
            stitchExecutor.shutdown();
        });
        if (showToast) {
            Toast.makeText(appCtx, "已取消长截图", Toast.LENGTH_SHORT).show();
        }
    }

    private void detachOverlays() {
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

    private void cleanupBitmapsOnly() {
        synchronized (stitchLock) {
            for (Bitmap b : strips) {
                if (b != null && !b.isRecycled()) b.recycle();
            }
            strips.clear();
            while (!undoStack.isEmpty()) {
                UndoStep step = undoStack.pop();
                if (step.restoredEdge != null && !step.restoredEdge.isRecycled()) {
                    step.restoredEdge.recycle();
                }
                if (step.prevEdgeFrame != null && !step.prevEdgeFrame.isRecycled()
                        && step.prevEdgeFrame != topFrame && step.prevEdgeFrame != bottomFrame) {
                    step.prevEdgeFrame.recycle();
                }
            }
            if (topFrame != null && !topFrame.isRecycled()) {
                topFrame.recycle();
            }
            if (bottomFrame != null && bottomFrame != topFrame && !bottomFrame.isRecycled()) {
                bottomFrame.recycle();
            }
            topFrame = null;
            topFeature = null;
            bottomFrame = null;
            bottomFeature = null;
            lastUnalignedLumaGrid = null;
            downCheckpoints.clear();
            upCheckpoints.clear();
        }
    }

    private void cleanupResources() {
        active = false;
        detachOverlays();
        if (hidDock) PhraseDockManager.setTemporarilyHidden(false);
        cleanupBitmapsOnly();
        stitchExecutor.shutdown();
    }

    private int dp(int v) {
        return UiUtils.dp(appCtx, v);
    }

}

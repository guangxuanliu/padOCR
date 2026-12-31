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
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.capture.AsyncResultHolder;
import com.shuatidazi.app.capture.LongShotBorderView;
import com.shuatidazi.app.capture.StitchEngine;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.redact.RedactExporter;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class LongScreenshotManager {
    public static final int EXPORT_OCR = 0;
    public static final int EXPORT_EDIT = 1;
    public static final int EXPORT_SAVE_COPY = 2;
    public static final int EXPORT_PIN = 3;
    public static final int EXPORT_SAVE_AS = 4;
    public static final int EXPORT_AI = 5;
    public static final int EXPORT_SHARE = 6;
    public static final int EXPORT_AI_PICK = 7;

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
    private static final long AUTO_SCROLL_START_DELAY_MS = 450L;
    private static final long AUTO_SCROLL_DRAG_MS = 400L;
    private static final long AUTO_SCROLL_HOLD_MS = 160L;
    private static final long AUTO_SCROLL_SETTLE_MS = 140L;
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
    private final boolean enableHoverShield;
    private final float initialHoverX;
    private final float initialHoverY;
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
    private volatile long lastUserTouchHintTimeMs = 0L;
    private volatile int consecutiveUnchangedFrames = 0;
    private volatile boolean pendingConfirmedScroll = false;
    private volatile boolean barHiddenForOverlapCapture = false;
    private volatile boolean userInteractingWithBar = false;
    private volatile long lastBarInteractionTimeMs = 0L;
    private boolean activeCaptureScheduled = false;

    private volatile boolean autoScrolling = false;
    private volatile boolean autoScrollStepInFlight = false;
    private volatile long lastAutoGestureEndTimeMs = 0L;
    private volatile boolean preferSingleStrokeGesture = false;
    private volatile boolean preferNodeScroll = false;
    private int autoScrollNoMoveCount = 0;
    private int autoScrollCancelRetryCount = 0;
    private boolean userDraggedBar = false;
    private boolean autoMovedBarForUpMode = false;
    private int topSystemOverlayRows = 0;
    private int bottomSystemOverlayRows = 0;
    private int navBarInsetPx = 0;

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
        triggerCapture(autoScrolling);
    };
    private final Runnable trailingSettleRunnable = () -> {
        if (!active || finishing || autoScrolling) return;
        long now = SystemClock.uptimeMillis();
        long earliest = Math.max(sessionStartTimeMs + STARTUP_SETTLE_MS,
                lastCaptureRequestTimeMs + captureIntervalMs);
        if (now >= earliest && !captureInFlight) {
            triggerCapture(false);
        } else {
            scheduleCaptureAt(Math.max(40L, earliest - now + 10L));
        }
    };
    private final Runnable autoScrollStepRunnable = this::runAutoScrollStep;
    private final Runnable periodicPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active || finishing) return;
            if (!autoScrolling) {
                triggerCapture(false);
            }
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

    public static void toggleAutoScrollFromShortcut() {
        LongScreenshotManager inst = activeInstance;
        if (inst != null && inst.active && !inst.finishing) {
            mainHandler.post(inst::toggleAutoScroll);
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
        return start(ctx, initialCrop, cropRectPx, displayW, displayH, false, -1f, -1f, null);
    }

    public static boolean start(Context ctx, Bitmap initialCrop, Rect cropRectPx, int displayW, int displayH,
                                boolean enableHoverShield, float hoverX, float hoverY,
                                final Runnable onOverlaysReady) {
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

        final LongScreenshotManager mgr = new LongScreenshotManager(
                svc, initialCrop, new Rect(cropRectPx), displayW, displayH,
                enableHoverShield, hoverX, hoverY);
        if (!mgr.attachOverlays()) {
            mgr.cleanupResources();
            return false;
        }
        activeInstance = mgr;
        mgr.startPolling();

        if (onOverlaysReady != null) {
            final View anchor = (mgr.hoverShieldView != null) ? mgr.hoverShieldView : mgr.rightEdgeShieldView;
            if (anchor != null) {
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
            } else {
                onOverlaysReady.run();
            }
        }
        return true;
    }

    public static void cancelActive() {
        LongScreenshotManager inst = activeInstance;
        if (inst != null) {
            inst.cancel(false);
        }
    }

    private LongScreenshotManager(ShortcutAccessibilityService svc, Bitmap initialCrop, Rect cropRectPx,
                                  int displayW, int displayH, boolean enableHoverShield,
                                  float initialHoverX, float initialHoverY) {
        this.appCtx = new ContextThemeWrapper(svc.getApplicationContext(), android.R.style.Theme_DeviceDefault_Light);
        this.wm = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
        this.cropRectPx = cropRectPx;
        this.displayW = displayW;
        this.displayH = displayH;
        this.enableHoverShield = enableHoverShield;
        this.initialHoverX = initialHoverX;
        this.initialHoverY = initialHoverY;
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

            // 在 CropActivity 关闭前挂载透明鼠标悬停护盾，吸收当前光标坐标上的 hover 事件，
            // 防止回到 Obsidian 时右侧 Floating TOC 因收到悬停事件而立即弹出遮挡截屏区。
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

            // 当选区贴近屏幕右侧边缘时，在控制栏 Z-order 之下额外挂载右侧 48dp 透明悬停护盾条，
            // 拦截移向右上角控制栏或停靠在屏幕右边缘的鼠标 hover，避免触发 Obsidian Floating TOC/右大纲。
            int[] edgeRect = computeRightEdgeShieldRect(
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
            int gap = dp(10);
            Rect safeBounds = resolveSafeScreenBounds();
            int[] pos = computeControlBarPosition(
                    cropRectPx.left, cropRectPx.top, cropRectPx.right, cropRectPx.bottom,
                    safeBounds.left, safeBounds.top, safeBounds.right, safeBounds.bottom,
                    barW, barH, gap, true);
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

    /**
     * 计算工具栏的最佳不遮挡落点：优先下方 → 上方 → 右侧 → 左侧；
     * 仅当选区几乎铺满整屏（四周都放不下）时才回退至安全区底部居中。
     */
    static int[] computeControlBarPosition(
            int cropL, int cropT, int cropR, int cropB,
            int safeL, int safeT, int safeR, int safeB,
            int barW, int barH, int gap) {
        return computeControlBarPosition(
                cropL, cropT, cropR, cropB,
                safeL, safeT, safeR, safeB,
                barW, barH, gap, false);
    }

    /**
     * 计算工具栏的最佳不遮挡落点；当 preferTopRightOnOverlap=true 时，
     * 整屏选区优先放置于右上角安全区，避开底部新滚入内容且免去频繁隐藏闪烁。
     */
    static int[] computeControlBarPosition(
            int cropL, int cropT, int cropR, int cropB,
            int safeL, int safeT, int safeR, int safeB,
            int barW, int barH, int gap, boolean preferTopRightOnOverlap) {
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
        // 5. 四周均无空隙（整屏级选区）
        if (preferTopRightOnOverlap) {
            return new int[]{maxX, safeT};
        }
        return new int[]{clampedCenterX, maxY};
    }

    /**
     * 计算自动滚动手势的起止 Y 坐标（保证避开顶部控制栏与底部系统手势区，默认每次位移约 34% 屏高保留充足重叠）。
     */
    static int[] computeAutoScrollSwipeY(
            int cropTop, int cropBottom, int displayH,
            int topBlockedBottomY, int navBarInsetPx, int minMarginPx) {
        return computeAutoScrollSwipeY(cropTop, cropBottom, displayH, topBlockedBottomY, navBarInsetPx, minMarginPx, 0.34f);
    }

    static int[] computeAutoScrollSwipeY(
            int cropTop, int cropBottom, int displayH,
            int topBlockedBottomY, int navBarInsetPx, int minMarginPx, float stepRatio) {
        int safeTop = Math.max(cropTop + minMarginPx, topBlockedBottomY + minMarginPx);
        int safeBot = Math.min(cropBottom - minMarginPx, displayH - Math.max(navBarInsetPx, minMarginPx * 2) - minMarginPx);
        if (safeBot - safeTop < Math.max(40, minMarginPx * 2)) {
            safeTop = cropTop + (cropBottom - cropTop) / 5;
            safeBot = cropTop + ((cropBottom - cropTop) * 4) / 5;
        }
        int effSpan = Math.max(1, safeBot - safeTop);
        float clampedRatio = Math.max(0.18f, Math.min(0.45f, stepRatio));
        int step = Math.max(Math.min(effSpan, 80), Math.min(effSpan, Math.round((cropBottom - cropTop) * clampedRatio)));
        int mid = (safeTop + safeBot) / 2;
        int startY = Math.min(safeBot, mid + step / 2);
        int endY = Math.max(safeTop, startY - step);
        return new int[]{startY, endY};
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
                    if (autoScrolling) {
                        setAutoScrolling(false,
                                "⏸ 已暂停自动 · 可手动微调或点 ▶ 继续 (" + stitchedCount + "段)",
                                "#93C5FD",
                                LongShotBorderView.STATE_READY);
                        scheduleCaptureAt(120L);
                    }
                }
                return true;
            }

            @Override
            public boolean onGenericMotionEvent(MotionEvent event) {
                if (event != null && event.getAction() == MotionEvent.ACTION_SCROLL) {
                    detachHoverShield();
                    if (autoScrolling) {
                        setAutoScrolling(false,
                                "⏸ 已暂停自动 · 可手动微调或点 ▶ 继续 (" + stitchedCount + "段)",
                                "#93C5FD",
                                LongShotBorderView.STATE_READY);
                        scheduleCaptureAt(120L);
                    }
                }
                return true;
            }
        };
        // 确保 SurfaceFlinger/InputFlinger 稳定注册透明窗口输入通道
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

    /**
     * 当选区贴近屏幕右边缘时，返回覆盖屏幕最右 stripW 的透明悬停护盾矩形 [l, t, r, b]；
     * 若选区远离右边缘或屏幕过窄，返回 null。
     */
    static int[] computeRightEdgeShieldRect(
            int cropL, int cropT, int cropR, int cropB,
            int displayW, int displayH, int stripW, int edgeThresholdPx) {
        if (stripW <= 0 || displayW <= stripW * 3 || displayH <= 0) {
            return null;
        }
        if (cropR >= displayW - Math.max(0, edgeThresholdPx)) {
            return new int[]{displayW - stripW, 0, displayW, displayH};
        }
        return null;
    }

    /**
     * 计算自动滚动手势的落点 X 坐标：
     * 1. 优先落在检测到的真实内容列 [contentSpanLFrac, contentSpanRFrac] 内（避免落在全屏小程序两侧黑边）；
     * 2. 默认略偏左中位（0.46），远离 Obsidian 等应用右侧悬浮大纲触发区；
     * 3. 自动避开控制栏和悬停护盾矩形。
     */
    static float computeAutoScrollTouchX(
            int cropL, int cropR, int displayW,
            float contentSpanLFrac, float contentSpanRFrac,
            int attemptIndex, int startY, int endY,
            int barL, int barT, int barR, int barB,
            int shieldL, int shieldT, int shieldR, int shieldB,
            int marginPx) {
        return computeAutoScrollTouchX(
                cropL, cropR, displayW,
                contentSpanLFrac, contentSpanRFrac,
                attemptIndex, startY, endY,
                barL, barT, barR, barB,
                shieldL, shieldT, shieldR, shieldB,
                0, 0, 0, 0,
                marginPx);
    }

    static float computeAutoScrollTouchX(
            int cropL, int cropR, int displayW,
            float contentSpanLFrac, float contentSpanRFrac,
            int attemptIndex, int startY, int endY,
            int barL, int barT, int barR, int barB,
            int shieldL, int shieldT, int shieldR, int shieldB,
            int rightShieldL, int rightShieldT, int rightShieldR, int rightShieldB,
            int marginPx) {
        float cropW = Math.max(1f, cropR - cropL);
        float spanL = Math.max(0f, Math.min(1f, contentSpanLFrac));
        float spanR = Math.max(0f, Math.min(1f, contentSpanRFrac));
        if (spanR - spanL < 0.12f) {
            spanL = 0f;
            spanR = 1f;
        }
        float minX = Math.max(4f, cropL + 4f);
        float maxX = Math.min(Math.max(4f, displayW - 4f), cropR - 4f);
        if (maxX < minX) {
            return Math.max(4f, Math.min(Math.max(4f, displayW - 4f), (cropL + cropR) * 0.5f));
        }

        float[] fracs = {0.46f, 0.54f, 0.36f, 0.62f, 0.28f};
        int swipeTop = Math.min(startY, endY);
        int swipeBot = Math.max(startY, endY);
        boolean barOverlapsY = (barR > barL && barB > barT) && barT <= swipeBot && barB >= swipeTop;
        boolean shieldOverlapsY = (shieldR > shieldL && shieldB > shieldT) && shieldT <= swipeBot && shieldB >= swipeTop;
        boolean rightShieldOverlapsY = (rightShieldR > rightShieldL && rightShieldB > rightShieldT)
                && rightShieldT <= swipeBot && rightShieldB >= swipeTop;

        float firstValid = -1f;
        for (int i = 0; i < fracs.length; i++) {
            float f = fracs[(Math.max(0, attemptIndex) + i) % fracs.length];
            float mapped = spanL + (spanR - spanL) * f;
            float cand = cropL + cropW * mapped;
            cand = Math.max(minX, Math.min(maxX, cand));
            if (firstValid < 0f) firstValid = cand;

            boolean hitsBar = barOverlapsY && cand >= barL - marginPx && cand <= barR + marginPx;
            boolean hitsShield = shieldOverlapsY && cand >= shieldL - marginPx && cand <= shieldR + marginPx;
            boolean hitsRightShield = rightShieldOverlapsY
                    && cand >= rightShieldL - marginPx && cand <= rightShieldR + marginPx;
            if (!hitsBar && !hitsShield && !hitsRightShield) {
                return cand;
            }
        }
        return firstValid >= 0f ? firstValid : (minX + maxX) * 0.5f;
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
        tvStatus.setText("📜 准备就绪 · 1段 (" + frameWidth + "×" + totalHeight + ")");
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
        btnAutoToggle.setOnClickListener(v -> toggleAutoScroll());
        headerRow.addView(btnAutoToggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        controlBar.addView(headerRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 与普通截图一致的仿 PixPin 紧凑图标工具栏：[撤回] | [OCR][编辑][贴图] | [AI][分享] | [✕ 取消][命名保存][✓ 保存复制]
        HorizontalScrollView btnScroll = new HorizontalScrollView(appCtx);
        btnScroll.setHorizontalScrollBarEnabled(false);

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

        AiTargetStore.Target curAi = AiTargetStore.load(appCtx);
        CaptureActionButton btnAi = new CaptureActionButton(
                appCtx,
                CaptureActionButton.ICON_AI,
                Color.parseColor("#38BDF8"),
                "发送到 " + curAi.label + " (A · 长按切换)");
        btnAi.setOnClickListener(v -> finishAndExport(EXPORT_AI));
        btnAi.setOnLongClickListener(v -> {
            finishAndExport(EXPORT_AI_PICK);
            return true;
        });
        addIconBtn(btnRow, btnAi, 2);

        CaptureActionButton btnShare = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_SHARE, Color.parseColor("#A5B4FC"), "系统分享 (H)");
        btnShare.setOnClickListener(v -> finishAndExport(EXPORT_SHARE));
        addIconBtn(btnRow, btnShare, 4);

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

        btnScroll.addView(btnRow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        controlBar.addView(btnScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final int dragSlop = android.view.ViewConfiguration.get(appCtx).getScaledTouchSlop();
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

    private void updateUndoButtonState(boolean canUndo) {
        mainHandler.post(() -> {
            if (btnUndo != null && active) {
                btnUndo.setEnabled(canUndo);
            }
        });
    }

    private void setBorderAndBarState(final int state) {
        mainHandler.post(() -> {
            if (!active || finishing) return;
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
        });
    }

    private void updateAutoToggleUi(boolean running) {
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

    private void setAutoScrolling(boolean enable, String statusMsg, String colorHex, int borderState) {
        autoScrolling = enable;
        mainHandler.removeCallbacks(autoScrollStepRunnable);
        if (enable) {
            autoScrollNoMoveCount = 0;
            autoScrollCancelRetryCount = 0;
            consecutiveUnalignedFrames = 0;
        }
        mainHandler.post(() -> {
            if (!active || finishing) return;
            updateAutoToggleUi(enable);
            if (statusMsg != null && colorHex != null && tvStatus != null) {
                tvStatus.setText(statusMsg);
                tvStatus.setTextColor(Color.parseColor(colorHex));
            }
            setBorderAndBarState(borderState);
        });
        if (enable && active && !finishing) {
            mainHandler.postDelayed(autoScrollStepRunnable, 90L);
        }
    }

    private void toggleAutoScroll() {
        if (!active || finishing) return;
        if (autoScrolling) {
            setAutoScrolling(false,
                    "⏸ 已暂停自动 · 可手动微调或点 ▶ 继续 (" + stitchedCount + "段)",
                    "#93C5FD",
                    LongShotBorderView.STATE_READY);
            scheduleCaptureAt(120L);
            return;
        }
        if (!ShortcutAccessibilityService.canPerformGestures()) {
            Toast.makeText(appCtx, "当前无障碍服务暂不支持自动滚动，请重新开启无障碍权限或手动慢滑", Toast.LENGTH_LONG).show();
            return;
        }
        synchronized (stitchLock) {
            if (totalHeight >= MAX_TOTAL_HEIGHT) {
                updateStatus("⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击完成", "#FBBF24");
                return;
            }
        }
        setAutoScrolling(true,
                "📜 自动长截图中 · " + stitchedCount + "段 · 点暂停或空格键可手动滚",
                "#86EFAC",
                LongShotBorderView.STATE_ALIGNED);
    }

    private void moveControlBarForUpModeIfNeeded() {
        if (userDraggedBar || autoMovedBarForUpMode) return;
        autoMovedBarForUpMode = true;
        mainHandler.post(() -> {
            if (!active || finishing || userDraggedBar || controlBar == null || controlLp == null || wm == null) {
                return;
            }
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

    private float[] computeContentSpanFracs() {
        StitchEngine.FrameFeature feat;
        synchronized (stitchLock) {
            feat = (bottomFeature != null) ? bottomFeature : topFeature;
        }
        if (feat == null) {
            return new float[]{0f, 1f};
        }
        int[] spanCols = StitchEngine.detectOuterFlatPillarboxSpan(feat, feat, StitchEngine.OverlayMask.NONE);
        // Feature sampling spans [2%, 94%] of frame width; map column indices back to [0, 1] crop fraction.
        float sampleStart = 0.02f;
        float sampleSpan = 0.92f;
        float leftFrac = (spanCols[0] <= 0) ? 0f : (sampleStart + sampleSpan * ((float) spanCols[0] / StitchEngine.SAMPLE_COLS));
        float rightFrac = (spanCols[1] >= StitchEngine.SAMPLE_COLS) ? 1f : (sampleStart + sampleSpan * ((float) spanCols[1] / StitchEngine.SAMPLE_COLS));
        return new float[]{leftFrac, rightFrac};
    }

    private void runAutoScrollStep() {
        if (!active || finishing || !autoScrolling || captureInFlight || autoScrollStepInFlight) {
            return;
        }
        synchronized (stitchLock) {
            if (totalHeight >= MAX_TOTAL_HEIGHT) {
                setAutoScrolling(false,
                        "⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击完成",
                        "#FBBF24",
                        LongShotBorderView.STATE_WARNING);
                return;
            }
        }

        if (preferNodeScroll) {
            autoScrollStepInFlight = true;
            if (ShortcutAccessibilityService.performNodeScrollForward(cropRectPx)) {
                lastAutoGestureEndTimeMs = SystemClock.uptimeMillis();
                mainHandler.postDelayed(() -> {
                    autoScrollStepInFlight = false;
                    if (active && !finishing) {
                        triggerCapture(true);
                    }
                }, 240L);
                return;
            }
            preferNodeScroll = false;
            autoScrollStepInFlight = false;
        }

        Rect barRect = getControlBarScreenRect();
        int topBlockedBottomY = cropRectPx.top;
        if (barRect != null && Rect.intersects(barRect, cropRectPx)
                && barRect.bottom < cropRectPx.top + cropRectPx.height() / 2) {
            topBlockedBottomY = barRect.bottom;
        }
        float stepRatio = (autoScrollNoMoveCount >= 2) ? 0.40f : (preferSingleStrokeGesture ? 0.28f : 0.34f);
        int[] ys = computeAutoScrollSwipeY(
                cropRectPx.top, cropRectPx.bottom, displayH,
                topBlockedBottomY, navBarInsetPx, dp(24), stepRatio);
        int startY = ys[0];
        int endY = ys[1];
        float[] spanFracs = computeContentSpanFracs();
        Rect shieldRect = hoverShieldRect;
        Rect edgeShieldRect = rightEdgeShieldRect;
        float touchX = computeAutoScrollTouchX(
                cropRectPx.left, cropRectPx.right, displayW,
                spanFracs[0], spanFracs[1],
                autoScrollNoMoveCount, startY, endY,
                barRect != null ? barRect.left : 0,
                barRect != null ? barRect.top : 0,
                barRect != null ? barRect.right : 0,
                barRect != null ? barRect.bottom : 0,
                shieldRect != null ? shieldRect.left : 0,
                shieldRect != null ? shieldRect.top : 0,
                shieldRect != null ? shieldRect.right : 0,
                shieldRect != null ? shieldRect.bottom : 0,
                edgeShieldRect != null ? edgeShieldRect.left : 0,
                edgeShieldRect != null ? edgeShieldRect.top : 0,
                edgeShieldRect != null ? edgeShieldRect.right : 0,
                edgeShieldRect != null ? edgeShieldRect.bottom : 0,
                dp(12));

        final boolean useContinueHold = !preferSingleStrokeGesture;
        final long dragMs = useContinueHold ? AUTO_SCROLL_DRAG_MS : 560L;
        final long holdMs = useContinueHold ? AUTO_SCROLL_HOLD_MS : 0L;
        final long settleMs = useContinueHold ? AUTO_SCROLL_SETTLE_MS : 180L;

        autoScrollStepInFlight = true;
        boolean started = ShortcutAccessibilityService.performControlledScrollGesture(
                touchX, startY, endY, dragMs, holdMs, useContinueHold,
                new ShortcutAccessibilityService.ScrollGestureCallback() {
                    @Override
                    public void onCompleted() {
                        lastAutoGestureEndTimeMs = SystemClock.uptimeMillis();
                        mainHandler.postDelayed(() -> {
                            autoScrollStepInFlight = false;
                            if (active && !finishing) {
                                triggerCapture(true);
                            }
                        }, settleMs);
                    }

                    @Override
                    public void onHoldStageFailed() {
                        preferSingleStrokeGesture = true;
                        lastAutoGestureEndTimeMs = SystemClock.uptimeMillis();
                        mainHandler.postDelayed(() -> {
                            autoScrollStepInFlight = false;
                            if (active && !finishing) {
                                triggerCapture(true);
                            }
                        }, 180L);
                    }

                    @Override
                    public void onCancelled() {
                        long now = SystemClock.uptimeMillis();
                        lastAutoGestureEndTimeMs = now;
                        autoScrollStepInFlight = false;
                        if (!active || !autoScrolling || finishing) return;
                        boolean userTouched = (now - lastUserTouchHintTimeMs < 500L);
                        boolean canRetrySingleStroke = !userTouched
                                && autoScrollCancelRetryCount == 0
                                && !preferSingleStrokeGesture
                                && stitchedCount == 1
                                && (now - sessionStartTimeMs < 2500L);
                        if (canRetrySingleStroke) {
                            preferSingleStrokeGesture = true;
                            autoScrollCancelRetryCount++;
                            mainHandler.removeCallbacks(autoScrollStepRunnable);
                            mainHandler.postDelayed(autoScrollStepRunnable, 250L);
                            return;
                        }
                        setAutoScrolling(false,
                                "⏸ 已暂停自动 · 可手动微调或点 ▶ 继续",
                                "#93C5FD",
                                LongShotBorderView.STATE_READY);
                        scheduleCaptureAt(220L);
                    }
                });
        if (!started) {
            boolean nodeScrolled = ShortcutAccessibilityService.performNodeScrollForward(cropRectPx);
            if (nodeScrolled) {
                preferNodeScroll = true;
                lastAutoGestureEndTimeMs = SystemClock.uptimeMillis();
                mainHandler.postDelayed(() -> {
                    autoScrollStepInFlight = false;
                    if (active && !finishing) {
                        triggerCapture(true);
                    }
                }, 240L);
            } else if (autoScrollCancelRetryCount == 0) {
                autoScrollStepInFlight = false;
                preferSingleStrokeGesture = true;
                autoScrollCancelRetryCount++;
                mainHandler.removeCallbacks(autoScrollStepRunnable);
                mainHandler.postDelayed(autoScrollStepRunnable, 300L);
            } else {
                autoScrollStepInFlight = false;
                setAutoScrolling(false,
                        "📜 当前页面不支持自动滚，请缓慢手动下滑",
                        "#93C5FD",
                        LongShotBorderView.STATE_READY);
            }
        }
    }

    private void startPolling() {
        mainHandler.postDelayed(periodicPollRunnable, STARTUP_SETTLE_MS + 100L);
        if (ShortcutAccessibilityService.canPerformGestures()) {
            autoScrolling = true;
            autoScrollNoMoveCount = 0;
            autoScrollCancelRetryCount = 0;
            mainHandler.post(() -> {
                if (!active || finishing) return;
                updateAutoToggleUi(true);
                if (tvStatus != null) {
                    tvStatus.setText("📜 自动长截图中 · 1段 · 点屏幕或暂停可手动滚");
                    tvStatus.setTextColor(Color.parseColor("#86EFAC"));
                }
                setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
            });
            mainHandler.postDelayed(autoScrollStepRunnable, Math.max(STARTUP_SETTLE_MS + 60L, AUTO_SCROLL_START_DELAY_MS));
        } else {
            autoScrolling = false;
            mainHandler.post(() -> {
                if (!active || finishing) return;
                updateAutoToggleUi(false);
                if (tvStatus != null) {
                    tvStatus.setText("📜 请缓慢向下滑动（每次不超过半屏）");
                    tvStatus.setTextColor(Color.parseColor("#E2E8F0"));
                }
                setBorderAndBarState(LongShotBorderView.STATE_READY);
            });
        }
    }

    private void handleScrollEvent(int scrollDeltaY, boolean confirmedScroll) {
        long now = SystemClock.uptimeMillis();
        if (autoScrolling && (autoScrollStepInFlight || now - lastAutoGestureEndTimeMs < 260L)) {
            return;
        }
        if (confirmedScroll) {
            lastUserTouchHintTimeMs = now;
            lastScrollEventTimeMs = now;
            pendingConfirmedScroll = true;
            consecutiveUnchangedFrames = 0;
        } else {
            // 用户正在操作工具栏本身时，忽略通用触摸提示，避免工具栏被触发隐藏
            if (userInteractingWithBar || (now - lastBarInteractionTimeMs < 350L)) {
                return;
            }
            lastUserTouchHintTimeMs = now;
            if (autoScrolling) {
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
            if (!active || finishing || autoScrolling) return;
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

    private StitchEngine.OverlayMask buildCurrentOverlayMask(
            Rect barRect, boolean overlapsCrop, boolean hiddenBar) {
        if (!hiddenBar && overlapsCrop && barRect != null) {
            int padX = dp(12);
            int padTop = dp(8);
            int padBot = dp(16);
            int localL = barRect.left - cropRectPx.left - padX;
            int localT = barRect.top - cropRectPx.top - padTop;
            int localR = barRect.right - cropRectPx.left + padX;
            int localB = barRect.bottom - cropRectPx.top + padBot;
            return StitchEngine.OverlayMask.fromLocalOverlay(
                    frameWidth, frameHeight, topSystemOverlayRows, bottomSystemOverlayRows,
                    localL, localT, localR, localB);
        }
        return new StitchEngine.OverlayMask(topSystemOverlayRows, bottomSystemOverlayRows, -1, -1, -1, -1);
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
            if (forceCleanCapture || autoScrolling) {
                scheduleCaptureAt(captureIntervalMs - elapsed + 15L);
            }
            return;
        }

        final Rect barRect = getControlBarScreenRect();
        final boolean overlapsCrop = (barRect != null) && Rect.intersects(barRect, cropRectPx);
        final int barLocalTop = overlapsCrop ? Math.max(0, barRect.top - cropRectPx.top) : 0;
        final int barLocalBot = overlapsCrop ? Math.min(frameHeight, barRect.bottom - cropRectPx.top) : 0;
        final boolean inUpMode;
        synchronized (stitchLock) {
            inUpMode = (addedTopHeight > 0);
        }
        final boolean barBlocksIncomingEdge = overlapsCrop && (inUpMode
                ? (barLocalTop < frameHeight * 0.65f)
                : (barLocalBot > frameHeight * 0.35f));

        if ((!overlapsCrop || !barBlocksIncomingEdge) && barHiddenForOverlapCapture) {
            mainHandler.removeCallbacks(restoreBarRunnable);
            barHiddenForOverlapCapture = false;
            if (controlBar != null) {
                controlBar.setVisibility(View.VISIBLE);
            }
        }

        final boolean probeOnly;
        boolean freshlyHidBar = false;
        if (overlapsCrop && barBlocksIncomingEdge) {
            if (userInteractingWithBar || (now - lastBarInteractionTimeMs < 350L)) {
                return;
            }
            boolean shouldCleanCapture = forceCleanCapture || pendingConfirmedScroll || barHiddenForOverlapCapture;
            if (!shouldCleanCapture) {
                if (!canProbeUncoveredRows(barRect)) {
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
        final boolean hiddenDuringShot = overlapsCrop && barBlocksIncomingEdge && !probeOnly;
        final StitchEngine.OverlayMask frameMask = buildCurrentOverlayMask(barRect, overlapsCrop, hiddenDuringShot);
        final int maxCleanDy = (!hiddenDuringShot && overlapsCrop && !inUpMode
                && barLocalBot > 0 && barLocalBot <= frameHeight * 0.35f)
                ? Math.max(0, frameHeight - barLocalBot - dp(6))
                : -1;
        final int overlayBotToAvoid = (!hiddenDuringShot && overlapsCrop && !inUpMode
                && barLocalBot > 0 && barLocalBot <= frameHeight * 0.35f)
                ? (barLocalBot + dp(4))
                : 0;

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
                            final int res = processNewFrame(
                                    cropped, scrollDeltaYHint, frameMask, maxCleanDy, overlayBotToAvoid);
                            if (hiddenDuringShot) {
                                long nowMs = SystemClock.uptimeMillis();
                                boolean stillScrolling = (res == RESULT_UPDATED)
                                        || (res == RESULT_UNALIGNED_MOVED)
                                        || pendingConfirmedScroll
                                        || (nowMs - lastScrollEventTimeMs < Math.max(550L, captureIntervalMs + 180L));
                                scheduleBarRestore(stillScrolling ? OVERLAP_BAR_RESTORE_DELAY_MS : 0L);
                            }
                            if (autoScrolling) {
                                mainHandler.post(() -> {
                                    if (!active || finishing || !autoScrolling) return;
                                    if (res == RESULT_UPDATED) {
                                        autoScrollNoMoveCount = 0;
                                        mainHandler.removeCallbacks(autoScrollStepRunnable);
                                        mainHandler.postDelayed(autoScrollStepRunnable, 65L);
                                    } else if (res == RESULT_UNCHANGED) {
                                        autoScrollNoMoveCount++;
                                        if (stitchedCount == 1) {
                                            if (autoScrollNoMoveCount == 1) {
                                                preferSingleStrokeGesture = true;
                                                mainHandler.removeCallbacks(autoScrollStepRunnable);
                                                mainHandler.postDelayed(autoScrollStepRunnable, 120L);
                                            } else if (autoScrollNoMoveCount == 2) {
                                                autoScrollStepInFlight = true;
                                                boolean nodeOk = ShortcutAccessibilityService.performNodeScrollForward(cropRectPx);
                                                if (nodeOk) {
                                                    preferNodeScroll = true;
                                                    lastAutoGestureEndTimeMs = SystemClock.uptimeMillis();
                                                    mainHandler.postDelayed(() -> {
                                                        autoScrollStepInFlight = false;
                                                        if (active && !finishing) {
                                                            triggerCapture(true);
                                                        }
                                                    }, 240L);
                                                } else {
                                                    autoScrollStepInFlight = false;
                                                    mainHandler.removeCallbacks(autoScrollStepRunnable);
                                                    mainHandler.postDelayed(autoScrollStepRunnable, 120L);
                                                }
                                            } else {
                                                setAutoScrolling(false,
                                                        "📜 当前页面未检测到自动滚动，请手动下滑",
                                                        "#93C5FD",
                                                        LongShotBorderView.STATE_READY);
                                            }
                                        } else {
                                            if (autoScrollNoMoveCount == 1) {
                                                mainHandler.removeCallbacks(autoScrollStepRunnable);
                                                mainHandler.postDelayed(autoScrollStepRunnable, 110L);
                                            } else {
                                                setAutoScrolling(false,
                                                        "✅ 已到底部 · 共 " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ")",
                                                        "#86EFAC",
                                                        LongShotBorderView.STATE_ALIGNED);
                                            }
                                        }
                                    } else {
                                        setAutoScrolling(false,
                                                "⚠️ 页面跳动过大未接上，请略回滚对齐后再继续",
                                                "#FBBF24",
                                                LongShotBorderView.STATE_WARNING);
                                    }
                                });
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
        if (autoScrolling) {
            setAutoScrolling(false, null, null, LongShotBorderView.STATE_READY);
        }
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
                                StitchEngine.StitchMatch chosen, int overlayBotToAvoid) {
        int dy = chosen.dy;
        if (totalHeight + dy > MAX_TOTAL_HEIGHT) {
            dy = MAX_TOTAL_HEIGHT - totalHeight;
        }
        if (dy <= 0) {
            nextFrame.recycle();
            updateStatus("⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击完成", "#FBBF24");
            return RESULT_UPDATED;
        }
        int matchStartPrev = chosen.matchStartNext + dy;
        int matchEndPrev = chosen.matchEndNext + dy;

        // 强制剔除底部系统手势条/未随页面滚动的固定底栏，并在已验证重叠区内找最干净且两帧一致的接缝行
        int seamTrim = 0;
        if (!strips.isEmpty() && dy == chosen.dy) {
            int minTrim = Math.max(Math.max(4, bottomSystemOverlayRows), frameHeight - 1 - matchEndPrev);
            int maxTrim = Math.min(totalHeight - 16,
                    Math.min(frameHeight - dy - 1 - overlayBotToAvoid,
                            Math.min(minTrim + 140, frameHeight - matchStartPrev - 6)));
            if (maxTrim >= minTrim && minTrim < frameHeight - dy - 4) {
                seamTrim = StitchEngine.findBestCleanSeamTrim(
                        bottomFeature, nextFeature, dy, minTrim, maxTrim, true);
            } else if (minTrim > 0 && minTrim < totalHeight - 8
                    && (frameHeight - dy - minTrim) >= overlayBotToAvoid) {
                seamTrim = minTrim;
            }
            if (!(seamTrim > 0 && seamTrim < totalHeight - 8
                    && (frameHeight - dy - seamTrim) >= overlayBotToAvoid)) {
                seamTrim = 0;
            }
        }

        int srcY = frameHeight - dy - seamTrim;
        if (srcY < overlayBotToAvoid) {
            nextFrame.recycle();
            setBorderAndBarState(LongShotBorderView.STATE_WARNING);
            updateStatus("⚠️ 滚太快接近遮挡区，请向上微调后重试", "#FBBF24");
            return RESULT_UNALIGNED_MOVED;
        }

        int prevDir = lastDirection;
        int prevCount = stitchedCount;
        int prevTopH = addedTopHeight;
        int prevBotH = addedBottomHeight;

        // 自动擦除停留在已验证滚动区内的静态鼠标光标
        StitchEngine.eraseStaticCursorDown(
                strips, frameWidth, frameHeight, totalHeight,
                bottomFrame, nextFrame, dy, matchStartPrev, matchEndPrev);

        Bitmap savedTail = null;
        if (seamTrim > 0) {
            savedTail = extractStripsFromBottom(seamTrim);
            trimStripsFromBottom(seamTrim);
        }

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
        setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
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

        // 向上拼接：强制剔除顶部系统状态栏/未随页面滚动的固定顶栏，并在已验证重叠区内找最干净接缝行
        int seamTrim = 0;
        Bitmap savedHead = null;
        if (!strips.isEmpty() && dy == chosen.dy) {
            int minTrim = Math.max(Math.max(4, topSystemOverlayRows), matchStartTop);
            int maxTrim = Math.min(totalHeight - 16, Math.min(minTrim + 140, matchEndTop - 6));
            if (maxTrim >= minTrim && minTrim < frameHeight - dy - 4) {
                seamTrim = StitchEngine.findBestCleanSeamTrim(
                        topFeature, nextFeature, dy, minTrim, maxTrim, false);
            } else if (minTrim > 0 && minTrim < totalHeight - 8 && (dy + minTrim) <= frameHeight) {
                seamTrim = minTrim;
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
        moveControlBarForUpModeIfNeeded();
        setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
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
        setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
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
        setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
        updateStatus(statusMsg, "#93C5FD");
        return RESULT_UPDATED;
    }

    private int tryBlankBridgeOrSkip(Bitmap nextFrame, StitchEngine.FrameFeature nextFeature,
                                     int scrollDeltaYHint, int overlayBotToAvoid) {
        // 手动模式或已处于未对齐告警状态时禁用盲目纯白桥接，宁可提示回滚也绝不默默丢题
        if (!autoScrolling || consecutiveUnalignedFrames > 0 || scrollDeltaYHint < 0) return -1;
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
            int targetTrim = Math.max(bridge.staticBot, bottomSystemOverlayRows);
            if (!strips.isEmpty() && bDy == bridge.match.dy && targetTrim > 0
                    && targetTrim < totalHeight - 8
                    && (frameHeight - bDy - targetTrim) >= overlayBotToAvoid) {
                seamTrim = targetTrim;
                savedTail = extractStripsFromBottom(seamTrim);
                trimStripsFromBottom(seamTrim);
            }
            int srcY = frameHeight - bDy - seamTrim;
            if (srcY < overlayBotToAvoid) {
                if (savedTail != null) {
                    strips.add(savedTail);
                }
                return -1;
            }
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
            setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
            updateStatus("✅ 已跨空白区拼接↓ " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ") · 滚超可往回滚", "#86EFAC");
            return RESULT_UPDATED;
        }
        return -1;
    }

    private boolean passesRecoveryGuard(StitchEngine.StitchMatch match, boolean isDown) {
        if (match == null) return false;
        if (consecutiveUnalignedFrames <= 0) return true;
        int ignoreRows = isDown ? bottomSystemOverlayRows : topSystemOverlayRows;
        int minEffOverlap = Math.max(72, frameHeight / 10);
        int minSpan = Math.max(56, frameHeight / 14);
        int effOverlap = frameHeight - ignoreRows - match.dy;
        int span = match.matchEndNext - match.matchStartNext + 1;
        return effOverlap >= minEffOverlap && span >= minSpan && match.score <= 12.5f;
    }

    private int processNewFrame(Bitmap nextFrame, int scrollDeltaYHint,
                                StitchEngine.OverlayMask mask, int maxCleanDy, int overlayBotToAvoid) {
        boolean frameChanged = false;
        try {
            if (!active || finishing) {
                nextFrame.recycle();
                return RESULT_UNCHANGED;
            }
            StitchEngine.OverlayMask safeMask = (mask == null) ? StitchEngine.OverlayMask.NONE : mask;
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
                float madBottom = StitchEngine.computeActiveFrameMad(bottomFeature, nextFeature, safeMask);
                float madTop = (topFeature == bottomFeature)
                        ? madBottom
                        : StitchEngine.computeActiveFrameMad(topFeature, nextFeature, safeMask);
                float madRef = (addedTopHeight > 0) ? madTop : madBottom;
                if (madRef < 1.5f || StitchEngine.isEffectivelyUnchanged(refFeature, nextFeature, safeMask)) {
                    consecutiveUnchangedFrames++;
                    nextFrame.recycle();
                    return RESULT_UNCHANGED;
                }
                frameChanged = true;
                consecutiveUnchangedFrames = 0;

                if (addedBottomHeight > 0) {
                    // Case A：已锁定向下拼接会话，任何回滚均仅裁剪底部，绝不误删顶部
                    if (madTop < 1.5f || StitchEngine.isEffectivelyUnchanged(topFeature, nextFeature, safeMask)) {
                        int backDy = addedBottomHeight;
                        return applyRollbackBottom(nextFrame, nextFeature, backDy,
                                "✂️ 已回到起点并裁剪底部 " + backDy + "px (" + frameWidth + "×" + frameHeight + ")");
                    }
                    StitchEngine.StitchMatch downMatch = StitchEngine.findVerticalScrollOffset(
                            bottomFeature, nextFeature, Math.max(0, scrollDeltaYHint), safeMask);
                    if (maxCleanDy > 0 && downMatch != null && downMatch.dy > maxCleanDy) {
                        downMatch = null;
                    }
                    if (!passesRecoveryGuard(downMatch, true)) {
                        downMatch = null;
                    }
                    if (downMatch != null) {
                        return applyExtendDown(nextFrame, nextFeature, downMatch, overlayBotToAvoid);
                    }
                    StitchEngine.StitchMatch rollbackBottom = StitchEngine.findVerticalScrollOffset(
                            nextFeature, bottomFeature, 0, safeMask);
                    if (rollbackBottom != null && rollbackBottom.dy <= addedBottomHeight) {
                        return applyRollbackBottom(nextFrame, nextFeature, rollbackBottom.dy,
                                "✂️ 检测到回滚，已裁剪底部 " + rollbackBottom.dy + "px (" + frameWidth + "×" + (totalHeight - rollbackBottom.dy) + ")");
                    }
                    int newAdded = StitchEngine.findCheckpointRollbackNewAddedHeight(
                            downCheckpoints, addedBottomHeight, nextFeature, true, safeMask);
                    if (newAdded >= 0 && newAdded < addedBottomHeight) {
                        int backDy = addedBottomHeight - newAdded;
                        return applyRollbackBottom(nextFrame, nextFeature, backDy,
                                "✂️ 已回滚对齐，裁剪底部 " + backDy + "px (" + frameWidth + "×" + (totalHeight - backDy) + ")");
                    }
                    int bridged = tryBlankBridgeOrSkip(nextFrame, nextFeature, scrollDeltaYHint, overlayBotToAvoid);
                    if (bridged >= 0) return bridged;
                } else if (addedTopHeight > 0) {
                    // Case B：已锁定向上拼接会话，任何回滚均仅裁剪顶部，绝不误删底部
                    if (madBottom < 1.5f || StitchEngine.isEffectivelyUnchanged(bottomFeature, nextFeature, safeMask)) {
                        int backDy = addedTopHeight;
                        return applyRollbackTop(nextFrame, nextFeature, backDy,
                                "✂️ 已回到起点并裁剪顶部 " + backDy + "px (" + frameWidth + "×" + frameHeight + ")");
                    }
                    StitchEngine.StitchMatch upMatch = StitchEngine.findVerticalScrollOffset(
                            nextFeature, topFeature, 0, safeMask);
                    if (!passesRecoveryGuard(upMatch, false)) {
                        upMatch = null;
                    }
                    if (upMatch != null) {
                        return applyExtendUp(nextFrame, nextFeature, upMatch);
                    }
                    StitchEngine.StitchMatch rollbackTop = StitchEngine.findVerticalScrollOffset(
                            topFeature, nextFeature, 0, safeMask);
                    if (rollbackTop != null && rollbackTop.dy <= addedTopHeight) {
                        return applyRollbackTop(nextFrame, nextFeature, rollbackTop.dy,
                                "✂️ 检测到回滚，已裁剪顶部 " + rollbackTop.dy + "px (" + frameWidth + "×" + (totalHeight - rollbackTop.dy) + ")");
                    }
                    int newAdded = StitchEngine.findCheckpointRollbackNewAddedHeight(
                            upCheckpoints, addedTopHeight, nextFeature, false, safeMask);
                    if (newAdded >= 0 && newAdded < addedTopHeight) {
                        int backDy = addedTopHeight - newAdded;
                        return applyRollbackTop(nextFrame, nextFeature, backDy,
                                "✂️ 已回滚对齐，裁剪顶部 " + backDy + "px (" + frameWidth + "×" + (totalHeight - backDy) + ")");
                    }
                } else {
                    // Case C：初始单屏阶段，优先匹配向下滚动，仅在无向下匹配且向上位移足够大时锁定向上
                    StitchEngine.StitchMatch downMatch = StitchEngine.findVerticalScrollOffset(
                            bottomFeature, nextFeature, Math.max(0, scrollDeltaYHint), safeMask);
                    if (maxCleanDy > 0 && downMatch != null && downMatch.dy > maxCleanDy) {
                        downMatch = null;
                    }
                    if (!passesRecoveryGuard(downMatch, true)) {
                        downMatch = null;
                    }
                    if (downMatch != null) {
                        return applyExtendDown(nextFrame, nextFeature, downMatch, overlayBotToAvoid);
                    }
                    StitchEngine.StitchMatch upMatch = StitchEngine.findVerticalScrollOffset(
                            nextFeature, topFeature, 0, safeMask);
                    if (!passesRecoveryGuard(upMatch, false)) {
                        upMatch = null;
                    }
                    if (upMatch != null && upMatch.dy >= Math.max(24, frameHeight / 25)) {
                        return applyExtendUp(nextFrame, nextFeature, upMatch);
                    }
                    int bridged = tryBlankBridgeOrSkip(nextFrame, nextFeature, scrollDeltaYHint, overlayBotToAvoid);
                    if (bridged >= 0) return bridged;
                }

                // 极小滚动（尚未达到最小拼接位移）：静默等待用户再滚一点，避免误报
                if (StitchEngine.isTinyUnstitchedShift(refFeature, nextFeature, Math.max(14, frameHeight / 100), safeMask)) {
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
                setBorderAndBarState(LongShotBorderView.STATE_WARNING);
                updateStatus(addedTopHeight > 0
                        ? "⚠️ 滚太快未接上！请向下回滚到上一题对齐"
                        : "⚠️ 滚太快未接上！请向上回滚到上一题对齐", "#FBBF24");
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

    private static boolean containsBitmapRef(List<Bitmap> list, Bitmap target) {
        if (list == null || target == null) return false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == target) {
                return true;
            }
        }
        return false;
    }

    /** 在分配整张长图前提前释放 undo 历史帧、首尾锚点帧及检查点特征，大幅降低峰值内存抖动。 */
    private void releaseNonStripBitmapsLocked() {
        while (!undoStack.isEmpty()) {
            UndoStep step = undoStack.pop();
            if (step.restoredEdge != null && !step.restoredEdge.isRecycled()) {
                step.restoredEdge.recycle();
            }
            if (step.prevEdgeFrame != null && !step.prevEdgeFrame.isRecycled()
                    && !containsBitmapRef(strips, step.prevEdgeFrame)) {
                step.prevEdgeFrame.recycle();
            }
        }
        if (topFrame != null && !topFrame.isRecycled() && !containsBitmapRef(strips, topFrame)) {
            topFrame.recycle();
        }
        if (bottomFrame != null && bottomFrame != topFrame && !bottomFrame.isRecycled()
                && !containsBitmapRef(strips, bottomFrame)) {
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

    /** 渐进式拼接所有条带并在每段绘制后立即 recycle，避免同时保留完整原图集与目标大图。 */
    private Bitmap stitchStripsIncrementally() throws Exception {
        final int width;
        final List<Bitmap> localStrips;
        int actualHeight = 0;
        synchronized (stitchLock) {
            releaseNonStripBitmapsLocked();
            if (strips.isEmpty() || frameWidth <= 0 || totalHeight <= 0) {
                throw new Exception("无有效截图内容");
            }
            width = frameWidth;
            localStrips = new ArrayList<>(strips.size());
            for (Bitmap strip : strips) {
                if (strip != null && !strip.isRecycled()) {
                    localStrips.add(strip);
                    actualHeight += strip.getHeight();
                }
            }
            strips.clear();
        }
        if (actualHeight <= 0 || localStrips.isEmpty()) {
            throw new Exception("无有效截图内容");
        }
        Bitmap finalBmp = null;
        try {
            finalBmp = Bitmap.createBitmap(width, actualHeight, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(finalBmp);
            int y = 0;
            for (int i = 0; i < localStrips.size(); i++) {
                Bitmap strip = localStrips.get(i);
                if (strip != null && !strip.isRecycled()) {
                    int sh = strip.getHeight();
                    canvas.drawBitmap(strip, 0, y, null);
                    y += sh;
                    strip.recycle();
                }
                localStrips.set(i, null);
            }
            return finalBmp;
        } catch (Throwable t) {
            if (finalBmp != null && !finalBmp.isRecycled()) {
                finalBmp.recycle();
            }
            for (int i = 0; i < localStrips.size(); i++) {
                Bitmap strip = localStrips.get(i);
                if (strip != null && !strip.isRecycled()) {
                    strip.recycle();
                }
                localStrips.set(i, null);
            }
            if (t instanceof Exception) {
                throw (Exception) t;
            }
            throw new Exception("长截图合成失败: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()), t);
        }
    }

    private void finishAndExport(int exportMode) {
        if (!active || finishing) return;
        finishing = true;
        active = false;
        autoScrolling = false;
        autoScrollStepInFlight = false;
        if (activeInstance == this) activeInstance = null;

        mainHandler.removeCallbacks(autoScrollStepRunnable);
        mainHandler.removeCallbacks(activeCaptureRunnable);
        mainHandler.removeCallbacks(trailingSettleRunnable);
        mainHandler.removeCallbacks(periodicPollRunnable);
        mainHandler.removeCallbacks(restoreBarRunnable);
        barHiddenForOverlapCapture = false;
        activeCaptureScheduled = false;
        detachOverlays();
        if (hidDock) PhraseDockManager.setTemporarilyHidden(false);

        if (exportMode == EXPORT_SAVE_AS) {
            // 立即弹出命名保存悬浮窗，同时在后台并行渐进式合图
            int estW = Math.max(0, frameWidth);
            int estH = Math.max(0, totalHeight);
            String sizeHint = (estW > 0 && estH > 0) ? (estW + " × " + estH) : null;
            final AsyncResultHolder<Bitmap> holder = AsyncResultHolder.forBitmap();
            SaveAsActivity.launchAsync(appCtx, sizeHint, holder);

            stitchExecutor.execute(() -> {
                try {
                    if (holder.isCancelled()) {
                        return;
                    }
                    Bitmap stitched = stitchStripsIncrementally();
                    holder.complete(stitched);
                } catch (Throwable t) {
                    holder.fail(t);
                } finally {
                    cleanupBitmapsOnly();
                    stitchExecutor.shutdown();
                }
            });
            return;
        }

        Toast.makeText(appCtx,
                exportMode == EXPORT_SAVE_COPY ? "⏳ 正在保存并复制长截图..."
                        : exportMode == EXPORT_PIN ? "⏳ 正在生成置顶贴图..."
                        : (exportMode == EXPORT_AI || exportMode == EXPORT_SHARE || exportMode == EXPORT_AI_PICK)
                        ? "⏳ 正在准备分享长截图..."
                        : "⏳ 正在合成长截图...",
                Toast.LENGTH_SHORT).show();

        stitchExecutor.execute(() -> {
            Bitmap finalBmp = null;
            Bitmap pinBmp = null;
            File outFile = null;
            Uri savedUri = null;
            Exception error = null;
            try {
                finalBmp = stitchStripsIncrementally();

                if (exportMode == EXPORT_PIN || exportMode == EXPORT_AI_PICK) {
                    pinBmp = finalBmp;
                    finalBmp = null; // 移交所有权给贴图或 AI 选择页
                } else if (exportMode == EXPORT_SAVE_COPY || exportMode == EXPORT_AI || exportMode == EXPORT_SHARE) {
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
                if (exportMode == EXPORT_AI_PICK) {
                    if (resultPinBmp != null && !resultPinBmp.isRecycled()) {
                        SaveAsActivity.launchAiPicker(appCtx, resultPinBmp);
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
                if (exportMode == EXPORT_AI) {
                    if (resultUri == null) {
                        Toast.makeText(appCtx, "❌ 保存图片失败", Toast.LENGTH_LONG).show();
                        return;
                    }
                    RedactExporter.launchAiImageShare(appCtx, resultUri, AiTargetStore.load(appCtx));
                    return;
                }
                if (exportMode == EXPORT_SHARE) {
                    if (resultUri == null) {
                        Toast.makeText(appCtx, "❌ 保存图片失败", Toast.LENGTH_LONG).show();
                        return;
                    }
                    RedactExporter.launchSystemImageShare(appCtx, resultUri);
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
                    ShortcutAccessibilityService.startActivityCompat(appCtx, intent);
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
        autoScrolling = false;
        autoScrollStepInFlight = false;
        finishing = true;
        if (activeInstance == this) activeInstance = null;

        mainHandler.removeCallbacks(autoScrollStepRunnable);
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

    private void detachHoverShield() {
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

    private void detachOverlays() {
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

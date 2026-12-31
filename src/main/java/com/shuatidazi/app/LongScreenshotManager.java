package com.shuatidazi.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.WindowManager;
import android.widget.Toast;

import com.shuatidazi.app.capture.LongShotBorderView;
import com.shuatidazi.app.capture.LongShotExporter;
import com.shuatidazi.app.capture.LongShotLayoutHelper;
import com.shuatidazi.app.capture.LongShotOverlayUi;
import com.shuatidazi.app.capture.LongShotStripStore;
import com.shuatidazi.app.capture.StitchEngine;
import com.shuatidazi.app.core.UiUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 长截图会话调度协调器：
 * - 悬浮框/控制栏/防悬停护盾已拆至 {@link LongShotOverlayUi}；
 * - 几何与避障计算已拆至 {@link LongShotLayoutHelper}；
 * - 条带存储、冷条带无损磁盘溢写与自适应 RGB_565 合成已拆至 {@link LongShotStripStore}；
 * - 异步导出与分享分发已拆至 {@link LongShotExporter}。
 */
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
    private static final int MAX_CHECKPOINTS = 12;

    private static final int RESULT_UNCHANGED = 0;
    private static final int RESULT_UPDATED = 1;
    private static final int RESULT_UNALIGNED_MOVED = 2;
    private static final int RESULT_UNALIGNED_STILL = 3;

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
    private final LongShotStripStore stripStore;
    private final LongShotOverlayUi overlayUi;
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
    private volatile long captureIntervalMs = FAST_CAPTURE_INTERVAL_MS;
    private volatile long lastCaptureRequestTimeMs = 0L;
    private volatile long lastSuccessfulCaptureRequestTimeMs = 0L;
    private volatile long lastScrollEventTimeMs = 0L;
    private volatile long lastUserTouchHintTimeMs = 0L;
    private volatile int consecutiveUnchangedFrames = 0;
    private volatile boolean pendingConfirmedScroll = false;
    private boolean activeCaptureScheduled = false;

    private volatile boolean autoScrolling = false;
    private volatile boolean autoScrollStepInFlight = false;
    private volatile long lastAutoGestureEndTimeMs = 0L;
    private volatile boolean preferSingleStrokeGesture = false;
    private volatile boolean preferNodeScroll = false;
    private int autoScrollNoMoveCount = 0;
    private int autoScrollCancelRetryCount = 0;

    private final Runnable restoreBarRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active || finishing) return;
            if (captureInFlight && overlayUi.isBarHiddenForOverlapCapture()) {
                mainHandler.postDelayed(this, 120L);
                return;
            }
            overlayUi.restoreBarIfVisible();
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
        if (!mgr.overlayUi.attachOverlays()) {
            mgr.cleanupResources();
            return false;
        }
        activeInstance = mgr;
        mgr.startPolling();
        mgr.overlayUi.notifyWhenReady(onOverlaysReady);
        return true;
    }

    public static void cancelActive() {
        LongScreenshotManager inst = activeInstance;
        if (inst != null) {
            inst.cancel(false);
        }
    }

    // ---- 保留静态包可见委托方法，兼容既有单元测试 LongScreenshotPlacementTest ----

    static int[] computeControlBarPosition(
            int cropL, int cropT, int cropR, int cropB,
            int safeL, int safeT, int safeR, int safeB,
            int barW, int barH, int gap) {
        return LongShotLayoutHelper.computeControlBarPosition(
                cropL, cropT, cropR, cropB, safeL, safeT, safeR, safeB, barW, barH, gap);
    }

    static int[] computeControlBarPosition(
            int cropL, int cropT, int cropR, int cropB,
            int safeL, int safeT, int safeR, int safeB,
            int barW, int barH, int gap, boolean preferTopRightOnOverlap) {
        return LongShotLayoutHelper.computeControlBarPosition(
                cropL, cropT, cropR, cropB, safeL, safeT, safeR, safeB, barW, barH, gap, preferTopRightOnOverlap);
    }

    static int[] computeAutoScrollSwipeY(
            int cropTop, int cropBottom, int displayH,
            int topBlockedBottomY, int navBarInsetPx, int minMarginPx) {
        return LongShotLayoutHelper.computeAutoScrollSwipeY(
                cropTop, cropBottom, displayH, topBlockedBottomY, navBarInsetPx, minMarginPx);
    }

    static float computeAutoScrollTouchX(
            int cropL, int cropR, int displayW,
            float contentSpanLFrac, float contentSpanRFrac,
            int attemptIndex, int startY, int endY,
            int barL, int barT, int barR, int barB,
            int shieldL, int shieldT, int shieldR, int shieldB,
            int marginPx) {
        return LongShotLayoutHelper.computeAutoScrollTouchX(
                cropL, cropR, displayW, contentSpanLFrac, contentSpanRFrac,
                attemptIndex, startY, endY,
                barL, barT, barR, barB,
                shieldL, shieldT, shieldR, shieldB,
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
        return LongShotLayoutHelper.computeAutoScrollTouchX(
                cropL, cropR, displayW, contentSpanLFrac, contentSpanRFrac,
                attemptIndex, startY, endY,
                barL, barT, barR, barB,
                shieldL, shieldT, shieldR, shieldB,
                rightShieldL, rightShieldT, rightShieldR, rightShieldB,
                marginPx);
    }

    static int[] computeRightEdgeShieldRect(
            int cropL, int cropT, int cropR, int cropB,
            int displayW, int displayH, int stripW, int edgeThresholdPx) {
        return LongShotLayoutHelper.computeRightEdgeShieldRect(
                cropL, cropT, cropR, cropB, displayW, displayH, stripW, edgeThresholdPx);
    }

    private LongScreenshotManager(ShortcutAccessibilityService svc, Bitmap initialCrop, Rect cropRectPx,
                                  int displayW, int displayH, boolean enableHoverShield,
                                  float initialHoverX, float initialHoverY) {
        this.appCtx = new ContextThemeWrapper(svc.getApplicationContext(), android.R.style.Theme_DeviceDefault_Light);
        WindowManager wm = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
        this.cropRectPx = cropRectPx;
        this.displayW = displayW;
        this.displayH = displayH;
        this.hidDock = PhraseDockManager.setTemporarilyHidden(true);

        int initW = initialCrop.getWidth();
        int initH = initialCrop.getHeight();
        this.stripStore = new LongShotStripStore(appCtx.getCacheDir(), initW, initH);
        this.overlayUi = new LongShotOverlayUi(
                appCtx, wm, mainHandler, cropRectPx, displayW, displayH, initW, initH,
                enableHoverShield, initialHoverX, initialHoverY,
                new LongShotOverlayUi.Callbacks() {
                    @Override public void onToggleAutoScroll() { toggleAutoScroll(); }
                    @Override public void onUndo() { requestUndoLastStep(); }
                    @Override public void onExport(int exportMode) { finishAndExport(exportMode); }
                    @Override public void onCancel() { cancel(true); }
                    @Override
                    public void onUserTouchedShield() {
                        if (autoScrolling) {
                            setAutoScrolling(false,
                                    "⏸ 已暂停自动 · 可手动微调或点 ▶ 继续 (" + stitchedCount + "段)",
                                    "#93C5FD",
                                    LongShotBorderView.STATE_READY);
                            scheduleCaptureAt(120L);
                        }
                    }
                });

        synchronized (stitchLock) {
            this.frameWidth = initW;
            this.frameHeight = initH;
            this.totalHeight = initH;
            this.stripStore.addBottom(initialCrop);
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

    private void updateUndoButtonState(boolean canUndo) {
        mainHandler.post(() -> {
            if (active) overlayUi.updateUndoButtonState(canUndo);
        });
    }

    private void setBorderAndBarState(final int state) {
        mainHandler.post(() -> {
            if (!active || finishing) return;
            overlayUi.updateBorderAndBarState(state);
        });
    }

    private void updateStatus(String text, String colorHex) {
        mainHandler.post(() -> {
            if (active) overlayUi.updateStatus(text, colorHex);
        });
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
            overlayUi.updateAutoToggleUi(enable);
            overlayUi.updateStatus(statusMsg, colorHex);
            overlayUi.updateBorderAndBarState(borderState);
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
                    if (active && !finishing) triggerCapture(true);
                }, 240L);
                return;
            }
            preferNodeScroll = false;
            autoScrollStepInFlight = false;
        }

        Rect barRect = overlayUi.getControlBarScreenRect();
        int topBlockedBottomY = cropRectPx.top;
        if (barRect != null && Rect.intersects(barRect, cropRectPx)
                && barRect.bottom < cropRectPx.top + cropRectPx.height() / 2) {
            topBlockedBottomY = barRect.bottom;
        }
        float stepRatio = (autoScrollNoMoveCount >= 2) ? 0.40f : (preferSingleStrokeGesture ? 0.28f : 0.34f);
        int[] ys = LongShotLayoutHelper.computeAutoScrollSwipeY(
                cropRectPx.top, cropRectPx.bottom, displayH,
                topBlockedBottomY, overlayUi.getNavBarInsetPx(), dp(24), stepRatio);
        int startY = ys[0];
        int endY = ys[1];
        StitchEngine.FrameFeature feat;
        synchronized (stitchLock) {
            feat = (bottomFeature != null) ? bottomFeature : topFeature;
        }
        float[] spanFracs = LongShotLayoutHelper.computeContentSpanFracs(feat);
        Rect shieldRect = overlayUi.getHoverShieldRect();
        Rect edgeShieldRect = overlayUi.getRightEdgeShieldRect();
        float touchX = LongShotLayoutHelper.computeAutoScrollTouchX(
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
                            if (active && !finishing) triggerCapture(true);
                        }, settleMs);
                    }

                    @Override
                    public void onHoldStageFailed() {
                        preferSingleStrokeGesture = true;
                        lastAutoGestureEndTimeMs = SystemClock.uptimeMillis();
                        mainHandler.postDelayed(() -> {
                            autoScrollStepInFlight = false;
                            if (active && !finishing) triggerCapture(true);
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
                    if (active && !finishing) triggerCapture(true);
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
                overlayUi.updateAutoToggleUi(true);
                overlayUi.updateStatus("📜 自动长截图中 · 1段 · 点屏幕或暂停可手动滚", "#86EFAC");
                overlayUi.updateBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
            });
            mainHandler.postDelayed(autoScrollStepRunnable, Math.max(STARTUP_SETTLE_MS + 60L, AUTO_SCROLL_START_DELAY_MS));
        } else {
            autoScrolling = false;
            mainHandler.post(() -> {
                if (!active || finishing) return;
                overlayUi.updateAutoToggleUi(false);
                overlayUi.updateStatus("📜 请缓慢向下滑动（每次不超过半屏）", "#E2E8F0");
                overlayUi.updateBorderAndBarState(LongShotBorderView.STATE_READY);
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
            if (overlayUi.isUserInteractingWithBar() || (now - overlayUi.getLastBarInteractionTimeMs() < 350L)) {
                return;
            }
            lastUserTouchHintTimeMs = now;
            if (autoScrolling) return;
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
            if (!activeCaptureScheduled) {
                activeCaptureScheduled = true;
                mainHandler.postDelayed(activeCaptureRunnable, delay);
            }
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

        final Rect barRect = overlayUi.getControlBarScreenRect();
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

        if ((!overlapsCrop || !barBlocksIncomingEdge) && overlayUi.isBarHiddenForOverlapCapture()) {
            mainHandler.removeCallbacks(restoreBarRunnable);
            overlayUi.restoreBarIfVisible();
        }

        final boolean probeOnly;
        boolean freshlyHidBar = false;
        if (overlapsCrop && barBlocksIncomingEdge) {
            if (overlayUi.isUserInteractingWithBar() || (now - overlayUi.getLastBarInteractionTimeMs() < 350L)) {
                return;
            }
            boolean shouldCleanCapture = forceCleanCapture || pendingConfirmedScroll || overlayUi.isBarHiddenForOverlapCapture();
            if (!shouldCleanCapture) {
                if (!LongShotLayoutHelper.canProbeUncoveredRows(barRect, cropRectPx, frameHeight, dp(12))) {
                    return;
                }
                probeOnly = true;
            } else {
                probeOnly = false;
                pendingConfirmedScroll = false;
                mainHandler.removeCallbacks(restoreBarRunnable);
                if (!overlayUi.isBarHiddenForOverlapCapture()) {
                    overlayUi.setBarHiddenForOverlapCapture(true);
                    freshlyHidBar = true;
                }
            }
        } else {
            probeOnly = false;
            pendingConfirmedScroll = false;
        }

        captureInFlight = true;
        final boolean hiddenDuringShot = overlapsCrop && barBlocksIncomingEdge && !probeOnly;
        final StitchEngine.OverlayMask frameMask = LongShotLayoutHelper.buildCurrentOverlayMask(
                barRect, cropRectPx, frameWidth, frameHeight,
                overlayUi.getTopSystemOverlayRows(), overlayUi.getBottomSystemOverlayRows(),
                overlapsCrop, hiddenDuringShot, dp(12), dp(8), dp(16));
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
                if (hiddenDuringShot) scheduleBarRestore(0L);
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
                                if (hiddenDuringShot) scheduleBarRestore(0L);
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
                                handleAutoScrollResult(res);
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
                            if (hiddenDuringShot) scheduleBarRestore(0L);
                        }
                    });
        };

        if (freshlyHidBar) {
            mainHandler.postDelayed(doShot, 80L);
        } else {
            doShot.run();
        }
    }

    private void handleAutoScrollResult(int res) {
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
                                if (active && !finishing) triggerCapture(true);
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

    private void scheduleBarRestore(long delayMs) {
        mainHandler.post(() -> {
            if (!active || finishing) return;
            mainHandler.removeCallbacks(restoreBarRunnable);
            if (!overlayUi.isBarHiddenForOverlapCapture()) return;
            if (delayMs <= 0L) {
                restoreBarRunnable.run();
            } else {
                mainHandler.postDelayed(restoreBarRunnable, delayMs);
            }
        });
    }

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
            if (!probeFrame.isRecycled()) probeFrame.recycle();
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

    private void recordCheckpoint(List<StitchEngine.Checkpoint> list, int addedH, StitchEngine.FrameFeature feat) {
        if (feat == null || addedH < 0) return;
        int minGap = Math.max(100, frameHeight / 4);
        if (!list.isEmpty()) {
            StitchEngine.Checkpoint last = list.get(list.size() - 1);
            if (addedH <= last.addedHeight || addedH - last.addedHeight < minGap) return;
        }
        list.add(new StitchEngine.Checkpoint(addedH, feat));
        while (list.size() > MAX_CHECKPOINTS) {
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
            LongShotStripStore.UndoStep step = stripStore.popUndoStep();
            if (step == null) {
                updateUndoButtonState(false);
                updateStatus("📜 已是最初画面 · 1段 (" + frameWidth + "×" + totalHeight + ")", "#CBD5E1");
                return;
            }
            Bitmap restoredBmp = step.restoredEdge != null ? materializeAndDetach(step.restoredEdge) : null;
            step.restoredEdge = null;
            Bitmap prevEdgeBmp = step.prevEdgeFrame != null ? materializeAndDetach(step.prevEdgeFrame) : null;
            step.prevEdgeFrame = null;

            if (step.isRollback) {
                if (restoredBmp != null && !restoredBmp.isRecycled()) {
                    if (step.isBottomEdge) stripStore.addBottom(restoredBmp);
                    else stripStore.addTop(restoredBmp);
                }
                totalHeight -= step.deltaHeight;
            } else {
                if (step.isBottomEdge) {
                    stripStore.trimFromBottom(step.addedStripHeight);
                    if (restoredBmp != null && !restoredBmp.isRecycled()) stripStore.addBottom(restoredBmp);
                } else {
                    stripStore.trimFromTop(step.addedStripHeight);
                    if (restoredBmp != null && !restoredBmp.isRecycled()) stripStore.addTop(restoredBmp);
                }
                totalHeight -= step.deltaHeight;
            }

            if (step.isBottomEdge) {
                if (bottomFrame != null && bottomFrame != topFrame && bottomFrame != prevEdgeBmp
                        && !bottomFrame.isRecycled()) {
                    bottomFrame.recycle();
                }
                bottomFrame = prevEdgeBmp;
                bottomFeature = step.prevEdgeFeature;
            } else {
                if (topFrame != null && topFrame != bottomFrame && topFrame != prevEdgeBmp
                        && !topFrame.isRecycled()) {
                    topFrame.recycle();
                }
                topFrame = prevEdgeBmp;
                topFeature = step.prevEdgeFeature;
            }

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

            updateUndoButtonState(stripStore.canUndo());
            updateStatus("↩️ 已撤回上一步 · " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ")", "#93C5FD");
        }
    }

    private static Bitmap materializeAndDetach(LongShotStripStore.ManagedBitmap mb) {
        if (mb == null) return null;
        return mb.materializeAndReleaseSpool();
    }

    private Bitmap copyIfAliased(Bitmap strip, Bitmap source) {
        if (strip == source) {
            return source.copy(Bitmap.Config.ARGB_8888, false);
        }
        return strip;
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
        int bottomSysRows = overlayUi.getBottomSystemOverlayRows();
        int matchStartPrev = chosen.matchStartNext + dy;
        int matchEndPrev = chosen.matchEndNext + dy;

        int seamTrim = 0;
        if (!stripStore.isEmpty() && dy == chosen.dy) {
            int minTrim = Math.max(Math.max(4, bottomSysRows), frameHeight - 1 - matchEndPrev);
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

        stripStore.eraseStaticCursorOnBottomWindow(bottomFrame, nextFrame, dy, matchStartPrev, matchEndPrev);

        Bitmap savedTail = null;
        if (seamTrim > 0) {
            savedTail = stripStore.extractFromBottom(seamTrim, totalHeight);
            stripStore.trimFromBottom(seamTrim);
        }

        int stripH = dy + seamTrim;
        Bitmap newStrip = copyIfAliased(Bitmap.createBitmap(nextFrame, 0, srcY, frameWidth, stripH), nextFrame);
        stripStore.addBottom(newStrip);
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

        stripStore.pushUndoStep(new LongShotStripStore.UndoStep(
                false, true, dy, stripH,
                savedTail, prevBottom, prevBottomFeat, prevDir, prevCount, prevTopH, prevBotH),
                topFrame, bottomFrame);
        stripStore.compactColdMemory(true, topFrame, bottomFrame);
        updateUndoButtonState(stripStore.canUndo());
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
        int topSysRows = overlayUi.getTopSystemOverlayRows();

        int matchStartTop = chosen.matchStartNext;
        int matchEndTop = chosen.matchEndNext;

        int seamTrim = 0;
        Bitmap savedHead = null;
        if (!stripStore.isEmpty() && dy == chosen.dy) {
            int minTrim = Math.max(Math.max(4, topSysRows), matchStartTop);
            int maxTrim = Math.min(totalHeight - 16, Math.min(minTrim + 140, matchEndTop - 6));
            if (maxTrim >= minTrim && minTrim < frameHeight - dy - 4) {
                seamTrim = StitchEngine.findBestCleanSeamTrim(
                        topFeature, nextFeature, dy, minTrim, maxTrim, false);
            } else if (minTrim > 0 && minTrim < totalHeight - 8 && (dy + minTrim) <= frameHeight) {
                seamTrim = minTrim;
            }
            if (seamTrim > 0 && seamTrim < totalHeight - 8 && (dy + seamTrim) <= frameHeight) {
                savedHead = stripStore.extractFromTop(seamTrim, totalHeight);
                stripStore.trimFromTop(seamTrim);
            } else {
                seamTrim = 0;
            }
        }

        int stripH = dy + seamTrim;
        Bitmap newTopStrip = copyIfAliased(Bitmap.createBitmap(nextFrame, 0, 0, frameWidth, stripH), nextFrame);
        stripStore.addTop(newTopStrip);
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

        stripStore.pushUndoStep(new LongShotStripStore.UndoStep(
                false, false, dy, stripH,
                savedHead, prevTop, prevTopFeat, prevDir, prevCount, prevTopH, prevBotH),
                topFrame, bottomFrame);
        stripStore.compactColdMemory(false, topFrame, bottomFrame);
        updateUndoButtonState(stripStore.canUndo());
        overlayUi.moveControlBarForUpModeIfNeeded();
        setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
        updateStatus("✅ 已拼接↑ " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ") · 滚超可往回滚", "#86EFAC");
        return RESULT_UPDATED;
    }

    private int applyRollbackBottom(Bitmap nextFrame, StitchEngine.FrameFeature nextFeature,
                                    int backDy, String statusMsg) {
        Bitmap removedTail = stripStore.extractFromBottom(backDy, totalHeight);
        stripStore.trimFromBottom(backDy);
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

        stripStore.pushUndoStep(new LongShotStripStore.UndoStep(
                true, true, -backDy, 0,
                removedTail, prevBottom, prevBottomFeat, prevDir, prevCount, prevTopH, prevBotH),
                topFrame, bottomFrame);
        updateUndoButtonState(stripStore.canUndo());
        setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
        updateStatus(statusMsg, "#93C5FD");
        return RESULT_UPDATED;
    }

    private int applyRollbackTop(Bitmap nextFrame, StitchEngine.FrameFeature nextFeature,
                                 int backDy, String statusMsg) {
        Bitmap removedHead = stripStore.extractFromTop(backDy, totalHeight);
        stripStore.trimFromTop(backDy);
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

        stripStore.pushUndoStep(new LongShotStripStore.UndoStep(
                true, false, -backDy, 0,
                removedHead, prevTop, prevTopFeat, prevDir, prevCount, prevTopH, prevBotH),
                topFrame, bottomFrame);
        updateUndoButtonState(stripStore.canUndo());
        setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
        updateStatus(statusMsg, "#93C5FD");
        return RESULT_UPDATED;
    }

    private int tryBlankBridgeOrSkip(Bitmap nextFrame, StitchEngine.FrameFeature nextFeature,
                                     int scrollDeltaYHint, int overlayBotToAvoid) {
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
            int targetTrim = Math.max(bridge.staticBot, overlayUi.getBottomSystemOverlayRows());
            if (!stripStore.isEmpty() && bDy == bridge.match.dy && targetTrim > 0
                    && targetTrim < totalHeight - 8
                    && (frameHeight - bDy - targetTrim) >= overlayBotToAvoid) {
                seamTrim = targetTrim;
                savedTail = stripStore.extractFromBottom(seamTrim, totalHeight);
                stripStore.trimFromBottom(seamTrim);
            }
            int srcY = frameHeight - bDy - seamTrim;
            if (srcY < overlayBotToAvoid) {
                if (savedTail != null) stripStore.addBottom(savedTail);
                return -1;
            }
            int stripH = bDy + seamTrim;
            Bitmap newStrip = copyIfAliased(Bitmap.createBitmap(nextFrame, 0, srcY, frameWidth, stripH), nextFrame);
            stripStore.addBottom(newStrip);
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

            stripStore.pushUndoStep(new LongShotStripStore.UndoStep(
                    false, true, bDy, stripH,
                    savedTail, prevBottom, prevBottomFeat, prevDir, prevCount, prevTopH, prevBotH),
                    topFrame, bottomFrame);
            stripStore.compactColdMemory(true, topFrame, bottomFrame);
            updateUndoButtonState(stripStore.canUndo());
            setBorderAndBarState(LongShotBorderView.STATE_ALIGNED);
            updateStatus("✅ 已跨空白区拼接↓ " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ") · 滚超可往回滚", "#86EFAC");
            return RESULT_UPDATED;
        }
        return -1;
    }

    private boolean passesRecoveryGuard(StitchEngine.StitchMatch match, boolean isDown) {
        if (match == null) return false;
        if (consecutiveUnalignedFrames <= 0) return true;
        int ignoreRows = isDown ? overlayUi.getBottomSystemOverlayRows() : overlayUi.getTopSystemOverlayRows();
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
                    if (madTop < 1.5f || StitchEngine.isEffectivelyUnchanged(topFeature, nextFeature, safeMask)) {
                        int backDy = addedBottomHeight;
                        return applyRollbackBottom(nextFrame, nextFeature, backDy,
                                "✂️ 已回到起点并裁剪底部 " + backDy + "px (" + frameWidth + "×" + frameHeight + ")");
                    }
                    StitchEngine.StitchMatch downMatch = StitchEngine.findVerticalScrollOffset(
                            bottomFeature, nextFeature, Math.max(0, scrollDeltaYHint), safeMask);
                    if (maxCleanDy > 0 && downMatch != null && downMatch.dy > maxCleanDy) downMatch = null;
                    if (!passesRecoveryGuard(downMatch, true)) downMatch = null;
                    if (downMatch != null) return applyExtendDown(nextFrame, nextFeature, downMatch, overlayBotToAvoid);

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
                    if (madBottom < 1.5f || StitchEngine.isEffectivelyUnchanged(bottomFeature, nextFeature, safeMask)) {
                        int backDy = addedTopHeight;
                        return applyRollbackTop(nextFrame, nextFeature, backDy,
                                "✂️ 已回到起点并裁剪顶部 " + backDy + "px (" + frameWidth + "×" + frameHeight + ")");
                    }
                    StitchEngine.StitchMatch upMatch = StitchEngine.findVerticalScrollOffset(
                            nextFeature, topFeature, 0, safeMask);
                    if (!passesRecoveryGuard(upMatch, false)) upMatch = null;
                    if (upMatch != null) return applyExtendUp(nextFrame, nextFeature, upMatch);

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
                    StitchEngine.StitchMatch downMatch = StitchEngine.findVerticalScrollOffset(
                            bottomFeature, nextFeature, Math.max(0, scrollDeltaYHint), safeMask);
                    if (maxCleanDy > 0 && downMatch != null && downMatch.dy > maxCleanDy) downMatch = null;
                    if (!passesRecoveryGuard(downMatch, true)) downMatch = null;
                    if (downMatch != null) return applyExtendDown(nextFrame, nextFeature, downMatch, overlayBotToAvoid);

                    StitchEngine.StitchMatch upMatch = StitchEngine.findVerticalScrollOffset(
                            nextFeature, topFeature, 0, safeMask);
                    if (!passesRecoveryGuard(upMatch, false)) upMatch = null;
                    if (upMatch != null && upMatch.dy >= Math.max(24, frameHeight / 25)) {
                        return applyExtendUp(nextFrame, nextFeature, upMatch);
                    }
                    int bridged = tryBlankBridgeOrSkip(nextFrame, nextFeature, scrollDeltaYHint, overlayBotToAvoid);
                    if (bridged >= 0) return bridged;
                }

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

    private void releaseAnchorBitmapsLocked() {
        stripStore.releaseUndoStack(topFrame, bottomFrame);
        if (topFrame != null && !topFrame.isRecycled() && !stripStore.containsBitmapRef(topFrame)) {
            topFrame.recycle();
        }
        if (bottomFrame != null && bottomFrame != topFrame && !bottomFrame.isRecycled()
                && !stripStore.containsBitmapRef(bottomFrame)) {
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

    private Bitmap stitchStripsIncrementally() throws Exception {
        synchronized (stitchLock) {
            releaseAnchorBitmapsLocked();
            return stripStore.stitchIncrementally();
        }
    }

    private void finishAndExport(int exportMode) {
        if (!active || finishing) return;
        finishing = true;
        active = false;
        autoScrolling = false;
        autoScrollStepInFlight = false;
        if (activeInstance == this) activeInstance = null;

        removePendingCallbacks();
        overlayUi.detachOverlays();
        if (hidDock) PhraseDockManager.setTemporarilyHidden(false);

        LongShotExporter.export(
                appCtx, mainHandler, stitchExecutor, exportMode,
                frameWidth, totalHeight,
                this::stitchStripsIncrementally,
                this::cleanupBitmapsOnly);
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

        removePendingCallbacks();
        overlayUi.detachOverlays();
        if (hidDock) PhraseDockManager.setTemporarilyHidden(false);
        stitchExecutor.execute(() -> {
            cleanupBitmapsOnly();
            stitchExecutor.shutdown();
        });
        if (showToast) {
            Toast.makeText(appCtx, "已取消长截图", Toast.LENGTH_SHORT).show();
        }
    }

    private void removePendingCallbacks() {
        mainHandler.removeCallbacks(autoScrollStepRunnable);
        mainHandler.removeCallbacks(activeCaptureRunnable);
        mainHandler.removeCallbacks(trailingSettleRunnable);
        mainHandler.removeCallbacks(periodicPollRunnable);
        mainHandler.removeCallbacks(restoreBarRunnable);
        activeCaptureScheduled = false;
    }

    private void cleanupBitmapsOnly() {
        synchronized (stitchLock) {
            stripStore.cleanupAll(topFrame, bottomFrame);
            if (topFrame != null && !topFrame.isRecycled()) topFrame.recycle();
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
        overlayUi.detachOverlays();
        if (hidDock) PhraseDockManager.setTemporarilyHidden(false);
        cleanupBitmapsOnly();
        stitchExecutor.shutdown();
    }

    private int dp(int v) {
        return UiUtils.dp(appCtx, v);
    }
}

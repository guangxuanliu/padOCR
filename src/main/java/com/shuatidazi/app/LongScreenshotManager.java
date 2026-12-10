package com.shuatidazi.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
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
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LongScreenshotManager {
    public static final int EXPORT_OCR = 0;
    public static final int EXPORT_EDIT = 1;
    public static final int EXPORT_SAVE_COPY = 2;
    public static final int EXPORT_PIN = 3;

    private static final int DIR_NONE = 0;
    private static final int DIR_DOWN = 1;
    private static final int DIR_UP = -1;
    private static final int MAX_UNDO_STEPS = 8;

    private static final long MIN_CAPTURE_INTERVAL_MS = 1080L;
    private static final long PERIODIC_POLL_MS = 1200L;
    private static final long SCROLL_SETTLE_MS = 420L;
    private static final int MAX_TOTAL_HEIGHT = 16000;
    private static final int SAMPLE_COLS = 64;
    private static final int BANDS = 8;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static volatile LongScreenshotManager activeInstance;

    private final Context appCtx;
    private final WindowManager wm;
    private final Rect cropRectPx;
    private final int displayW;
    private final int displayH;
    private final boolean hidDock;

    private final ExecutorService stitchExecutor = Executors.newSingleThreadExecutor();
    private final Object stitchLock = new Object();
    private final List<Bitmap> strips = new ArrayList<>();
    private final Deque<UndoStep> undoStack = new ArrayDeque<>();
    private Bitmap topFrame;
    private FrameFeature topFeature;
    private Bitmap bottomFrame;
    private FrameFeature bottomFeature;
    private int totalHeight = 0;
    private int frameWidth = 0;
    private int frameHeight = 0;
    private int stitchedCount = 1;
    private int lastDirection = DIR_NONE;

    private volatile boolean active = true;
    private volatile boolean finishing = false;
    private volatile boolean captureInFlight = false;
    private volatile long lastScrollEventTimeMs = 0L;
    private long lastCaptureTimeMs = 0L;

    private BorderOverlayView borderView;
    private LinearLayout controlBar;
    private WindowManager.LayoutParams controlLp;
    private TextView tvStatus;
    private CaptureActionButton btnUndo;

    private final Runnable scheduledCaptureRunnable = () -> triggerCapture(false);
    private final Runnable periodicPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active || finishing) return;
            // 若页面刚刚还在滚动，等待滚动稳定后再截，避免截到未渲染完的半帧/白带
            if (SystemClock.uptimeMillis() - lastScrollEventTimeMs >= SCROLL_SETTLE_MS) {
                triggerCapture(false);
            }
            mainHandler.postDelayed(this, PERIODIC_POLL_MS);
        }
    };

    public static boolean isActive() {
        LongScreenshotManager inst = activeInstance;
        return inst != null && inst.active;
    }

    public static void onScrollEvent() {
        LongScreenshotManager inst = activeInstance;
        if (inst != null && inst.active && !inst.finishing) {
            inst.scheduleCaptureAfterScroll();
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

    public static void manualCaptureFromShortcut() {
        LongScreenshotManager inst = activeInstance;
        if (inst != null && inst.active && !inst.finishing) {
            mainHandler.post(() -> inst.triggerCapture(true));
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
            FrameFeature firstFeature = extractFrameFeature(firstCopy);
            this.topFrame = firstCopy;
            this.topFeature = firstFeature;
            this.bottomFrame = firstCopy;
            this.bottomFeature = firstFeature;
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

            borderView = new BorderOverlayView(appCtx, cropRectPx);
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

            controlBar.measure(
                    View.MeasureSpec.makeMeasureSpec(displayW, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(displayH, View.MeasureSpec.AT_MOST));
            int barW = controlBar.getMeasuredWidth();
            int barH = controlBar.getMeasuredHeight();
            int margin = dp(12);
            int targetX = Math.max(margin, Math.min(displayW - barW - margin, cropRectPx.centerX() - barW / 2));
            int targetY;
            if (cropRectPx.bottom + margin + barH <= displayH - dp(16)) {
                targetY = cropRectPx.bottom + margin;
            } else if (cropRectPx.top - margin - barH >= dp(24)) {
                targetY = cropRectPx.top - margin - barH;
            } else {
                targetY = Math.max(dp(24), displayH - barH - dp(24));
            }
            controlLp.x = targetX;
            controlLp.y = targetY;
            wm.addView(controlBar, controlLp);
            return true;
        } catch (Throwable t) {
            Toast.makeText(appCtx, "❌ 启动长截图悬浮窗失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
            detachOverlays();
            return false;
        }
    }

    private void buildControlBar() {
        controlBar = new LinearLayout(appCtx);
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
        tvStatus.setPadding(dp(4), 0, dp(4), dp(5));
        tvStatus.setText("📜 长截图中 · 1段 (" + frameWidth + "×" + totalHeight + ") · 滚超可往回滚自动裁剪");
        controlBar.addView(tvStatus, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 与普通截图一致的仿 PixPin 紧凑图标工具栏：[补截][撤回] | [OCR][编辑] | [✕ 取消][✓ 保存复制]
        LinearLayout btnRow = new LinearLayout(appCtx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);

        CaptureActionButton btnCapture = new CaptureActionButton(
                appCtx, CaptureActionButton.ICON_CAPTURE, Color.parseColor("#CBD5E1"), "手动补截 (Space)");
        btnCapture.setOnClickListener(v -> triggerCapture(true));
        addIconBtn(btnRow, btnCapture, 2);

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
        mainHandler.postDelayed(periodicPollRunnable, PERIODIC_POLL_MS);
    }

    private void scheduleCaptureAfterScroll() {
        long now = SystemClock.uptimeMillis();
        lastScrollEventTimeMs = now;
        mainHandler.removeCallbacks(scheduledCaptureRunnable);
        long elapsed = now - lastCaptureTimeMs;
        long waitForCooldown = Math.max(0L, MIN_CAPTURE_INTERVAL_MS - elapsed);
        long delay = Math.max(SCROLL_SETTLE_MS, waitForCooldown);
        mainHandler.postDelayed(scheduledCaptureRunnable, delay);
    }

    private boolean doesControlBarOverlapCrop() {
        if (controlBar == null || controlLp == null) return false;
        int w = controlBar.getWidth();
        int h = controlBar.getHeight();
        if (w <= 0 || h <= 0) return true;
        Rect barRect = new Rect(controlLp.x, controlLp.y, controlLp.x + w, controlLp.y + h);
        return Rect.intersects(barRect, cropRectPx);
    }

    private void triggerCapture(boolean manual) {
        if (!active || finishing || captureInFlight) return;
        synchronized (stitchLock) {
            if (totalHeight >= MAX_TOTAL_HEIGHT) {
                updateStatus("⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击完成", "#FBBF24");
                return;
            }
        }
        long now = SystemClock.uptimeMillis();
        long elapsed = now - lastCaptureTimeMs;
        if (elapsed < MIN_CAPTURE_INTERVAL_MS) {
            if (manual) {
                long remain = MIN_CAPTURE_INTERVAL_MS - elapsed;
                mainHandler.removeCallbacks(scheduledCaptureRunnable);
                mainHandler.postDelayed(() -> triggerCapture(true), remain + 20L);
            }
            return;
        }

        captureInFlight = true;
        final boolean needHideBar = doesControlBarOverlapCrop();
        if (needHideBar && controlBar != null) {
            controlBar.setVisibility(View.INVISIBLE);
        }

        Runnable doShot = () -> {
            if (!active || finishing) {
                restoreBarVisibility(needHideBar);
                captureInFlight = false;
                return;
            }
            ShortcutAccessibilityService.captureScreenForLongShot(new ShortcutAccessibilityService.LongShotCallback() {
                @Override
                public void onCaptured(Bitmap fullBmp) {
                    restoreBarVisibility(needHideBar);
                    lastCaptureTimeMs = SystemClock.uptimeMillis();
                    if (!active || finishing || fullBmp == null || fullBmp.isRecycled()) {
                        if (fullBmp != null && !fullBmp.isRecycled()) fullBmp.recycle();
                        captureInFlight = false;
                        return;
                    }
                    Bitmap cropped = cropFromFull(fullBmp);
                    fullBmp.recycle();
                    if (cropped == null) {
                        captureInFlight = false;
                        return;
                    }
                    stitchExecutor.execute(() -> processNewFrame(cropped, manual));
                }

                @Override
                public void onFailed(int errorCode) {
                    restoreBarVisibility(needHideBar);
                    lastCaptureTimeMs = SystemClock.uptimeMillis() - MIN_CAPTURE_INTERVAL_MS + 450L;
                    captureInFlight = false;
                    if (manual && active && !finishing) {
                        updateStatus("⏳ 截屏冷却中，稍后自动重试...", "#93C5FD");
                    }
                }
            });
        };

        if (needHideBar) {
            mainHandler.postDelayed(doShot, 70L);
        } else {
            doShot.run();
        }
    }

    private void restoreBarVisibility(boolean wasHidden) {
        if (wasHidden && controlBar != null && active) {
            controlBar.setVisibility(View.VISIBLE);
        }
    }

    private Bitmap cropFromFull(Bitmap fullBmp) {
        int bw = fullBmp.getWidth();
        int bh = fullBmp.getHeight();
        int l = Math.max(0, Math.min(bw - 1, cropRectPx.left));
        int t = Math.max(0, Math.min(bh - 1, cropRectPx.top));
        int r = Math.max(l + 1, Math.min(bw, cropRectPx.right));
        int b = Math.max(t + 1, Math.min(bh, cropRectPx.bottom));
        int cw = r - l;
        int ch = b - t;
        if (cw < 10 || ch < 10) return null;
        return Bitmap.createBitmap(fullBmp, l, t, cw, ch);
    }

    private static class UndoStep {
        final boolean isRollback;
        final boolean isBottomEdge;
        final int deltaHeight;         // 拼接时为 +dy，回滚裁剪时为 -backDy
        final int addedStripHeight;    // 拼接时新增的 strip 高度（dy + seamTrim）
        Bitmap restoredEdge;           // 拼接时被裁掉的接缝片段 / 回滚时被裁掉的片段
        Bitmap prevEdgeFrame;          // 操作前的 bottomFrame 或 topFrame
        final FrameFeature prevEdgeFeature;
        final int prevDirection;
        final int prevStitchedCount;

        UndoStep(boolean isRollback, boolean isBottomEdge, int deltaHeight, int addedStripHeight,
                 Bitmap restoredEdge, Bitmap prevEdgeFrame, FrameFeature prevEdgeFeature,
                 int prevDirection, int prevStitchedCount) {
            this.isRollback = isRollback;
            this.isBottomEdge = isBottomEdge;
            this.deltaHeight = deltaHeight;
            this.addedStripHeight = addedStripHeight;
            this.restoredEdge = restoredEdge;
            this.prevEdgeFrame = prevEdgeFrame;
            this.prevEdgeFeature = prevEdgeFeature;
            this.prevDirection = prevDirection;
            this.prevStitchedCount = prevStitchedCount;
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
            if (totalHeight <= frameHeight) {
                totalHeight = frameHeight;
                lastDirection = DIR_NONE;
            }

            updateUndoButtonState(!undoStack.isEmpty());
            updateStatus("↩️ 已撤回上一步 · " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ")", "#93C5FD");
        }
    }

    private void processNewFrame(Bitmap nextFrame, boolean manual) {
        try {
            if (!active || finishing) {
                nextFrame.recycle();
                return;
            }
            synchronized (stitchLock) {
                if (bottomFrame == null || bottomFrame.isRecycled()
                        || bottomFeature == null
                        || topFrame == null || topFrame.isRecycled()
                        || topFeature == null
                        || nextFrame.getWidth() != frameWidth
                        || nextFrame.getHeight() != frameHeight) {
                    nextFrame.recycle();
                    return;
                }

                FrameFeature nextFeature = extractFrameFeature(nextFrame);
                float madBottom = computeFrameMad(bottomFeature.lumaGrid, nextFeature.lumaGrid, frameHeight);
                float madTop = (topFeature == bottomFeature)
                        ? madBottom
                        : computeFrameMad(topFeature.lumaGrid, nextFeature.lumaGrid, frameHeight);
                boolean unchanged = (lastDirection == DIR_UP)
                        ? (madTop < 1.5f)
                        : (madBottom < 1.5f);
                if (unchanged) {
                    nextFrame.recycle();
                    if (manual) {
                        updateStatus("📜 画面未变化 · " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ")", "#CBD5E1");
                    }
                    return;
                }

                // 若向下滚超后直接一路滚回最顶部，自动裁剪掉多截出的底部内容
                int extraHeight = totalHeight - frameHeight;
                if (extraHeight > 0 && lastDirection == DIR_DOWN && madTop < 1.5f) {
                    Bitmap removedTail = extractStripsFromBottom(extraHeight);
                    trimStripsFromBottom(extraHeight);
                    int prevDir = lastDirection;
                    int prevCount = stitchedCount;
                    Bitmap prevBottom = bottomFrame;
                    FrameFeature prevBottomFeat = bottomFeature;

                    totalHeight = frameHeight;
                    stitchedCount = 1;
                    lastDirection = DIR_NONE;
                    bottomFrame = nextFrame;
                    bottomFeature = nextFeature;

                    pushUndoStep(new UndoStep(
                            true, true, -extraHeight, 0,
                            removedTail, prevBottom, prevBottomFeat, prevDir, prevCount));
                    updateStatus("✂️ 已回到起点并裁剪 " + extraHeight + "px (" + frameWidth + "×" + totalHeight + ")", "#93C5FD");
                    return;
                }
                if (extraHeight > 0 && lastDirection == DIR_UP && madBottom < 1.5f) {
                    Bitmap removedHead = extractStripsFromTop(extraHeight);
                    trimStripsFromTop(extraHeight);
                    int prevDir = lastDirection;
                    int prevCount = stitchedCount;
                    Bitmap prevTop = topFrame;
                    FrameFeature prevTopFeat = topFeature;

                    totalHeight = frameHeight;
                    stitchedCount = 1;
                    lastDirection = DIR_NONE;
                    topFrame = nextFrame;
                    topFeature = nextFeature;

                    pushUndoStep(new UndoStep(
                            true, false, -extraHeight, 0,
                            removedHead, prevTop, prevTopFeat, prevDir, prevCount));
                    updateStatus("✂️ 已回到起点并裁剪 " + extraHeight + "px (" + frameWidth + "×" + totalHeight + ")", "#93C5FD");
                    return;
                }

                // 1. 检测正常延伸（向下 / 向上）
                StitchMatch downMatch = findVerticalScrollOffset(bottomFeature, nextFeature);
                StitchMatch upMatch = findVerticalScrollOffset(nextFeature, topFeature);

                // 2. 若已拼接超过单屏，检测是否「滚超后往回滚」，自动收缩裁掉多截的部分
                StitchMatch rollbackBottom = (extraHeight > 0 && lastDirection != DIR_UP && downMatch == null)
                        ? findVerticalScrollOffset(nextFeature, bottomFeature)
                        : null;
                StitchMatch rollbackTop = (extraHeight > 0 && lastDirection == DIR_UP && upMatch == null)
                        ? findVerticalScrollOffset(topFeature, nextFeature)
                        : null;

                // 优先处理向下滚超后往回滚（最常见痛点）
                if (rollbackBottom != null && rollbackBottom.dy <= extraHeight) {
                    int backDy = rollbackBottom.dy;
                    Bitmap removedTail = extractStripsFromBottom(backDy);
                    trimStripsFromBottom(backDy);
                    int prevDir = lastDirection;
                    int prevCount = stitchedCount;
                    Bitmap prevBottom = bottomFrame;
                    FrameFeature prevBottomFeat = bottomFeature;

                    totalHeight -= backDy;
                    if (totalHeight <= frameHeight) {
                        totalHeight = frameHeight;
                        stitchedCount = 1;
                        lastDirection = DIR_NONE;
                    } else {
                        stitchedCount = Math.max(1, stitchedCount - 1);
                    }
                    bottomFrame = nextFrame;
                    bottomFeature = nextFeature;

                    pushUndoStep(new UndoStep(
                            true, true, -backDy, 0,
                            removedTail, prevBottom, prevBottomFeat, prevDir, prevCount));
                    updateStatus("✂️ 检测到回滚，已自动裁剪 " + backDy + "px (" + frameWidth + "×" + totalHeight + ")", "#93C5FD");
                    return;
                }

                // 处理向上滚超后往回滚
                if (rollbackTop != null && rollbackTop.dy <= extraHeight) {
                    int backDy = rollbackTop.dy;
                    Bitmap removedHead = extractStripsFromTop(backDy);
                    trimStripsFromTop(backDy);
                    int prevDir = lastDirection;
                    int prevCount = stitchedCount;
                    Bitmap prevTop = topFrame;
                    FrameFeature prevTopFeat = topFeature;

                    totalHeight -= backDy;
                    if (totalHeight <= frameHeight) {
                        totalHeight = frameHeight;
                        stitchedCount = 1;
                        lastDirection = DIR_NONE;
                    } else {
                        stitchedCount = Math.max(1, stitchedCount - 1);
                    }
                    topFrame = nextFrame;
                    topFeature = nextFeature;

                    pushUndoStep(new UndoStep(
                            true, false, -backDy, 0,
                            removedHead, prevTop, prevTopFeat, prevDir, prevCount));
                    updateStatus("✂️ 检测到回滚，已自动裁剪 " + backDy + "px (" + frameWidth + "×" + totalHeight + ")", "#93C5FD");
                    return;
                }

                if (downMatch == null && upMatch == null) {
                    nextFrame.recycle();
                    updateStatus("⚠️ 未对齐重叠区（请稍慢上下滚动，或略回滚一点）", "#FBBF24");
                    return;
                }

                boolean goDown = (downMatch != null) && (upMatch == null || downMatch.score <= upMatch.score);
                StitchMatch chosen = goDown ? downMatch : upMatch;
                int dy = chosen.dy;
                if (totalHeight + dy > MAX_TOTAL_HEIGHT) {
                    dy = MAX_TOTAL_HEIGHT - totalHeight;
                }
                if (dy <= 0) {
                    nextFrame.recycle();
                    updateStatus("⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击完成", "#FBBF24");
                    return;
                }

                int prevDir = lastDirection;
                int prevCount = stitchedCount;

                if (goDown) {
                    int matchStartPrev = chosen.matchStartNext + dy;
                    int matchEndPrev = chosen.matchEndNext + dy;

                    // 自动擦除停留在已验证滚动区内的静态鼠标光标
                    eraseStaticCursorDown(bottomFrame, nextFrame, dy, matchStartPrev, matchEndPrev);

                    // 强制剔除底部未随页面滚动的固定白带/底栏，并在已验证重叠区内找最干净的空白行作为接缝
                    int seamTrim = 0;
                    Bitmap savedTail = null;
                    if (!strips.isEmpty() && dy == chosen.dy) {
                        int minTrim = Math.max(4, frameHeight - 1 - matchEndPrev);
                        int maxTrim = Math.min(totalHeight - 16, Math.min(minTrim + 120, frameHeight - matchStartPrev - 6));
                        if (maxTrim >= minTrim && minTrim < frameHeight - dy - 4) {
                            seamTrim = findBestBlankRowTrimInRange(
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
                    stitchedCount++;
                    lastDirection = DIR_DOWN;

                    Bitmap prevBottom = bottomFrame;
                    FrameFeature prevBottomFeat = bottomFeature;
                    bottomFrame = nextFrame;
                    bottomFeature = nextFeature;

                    pushUndoStep(new UndoStep(
                            false, true, dy, stripH,
                            savedTail, prevBottom, prevBottomFeat, prevDir, prevCount));
                } else {
                    int matchStartTop = chosen.matchStartNext;
                    int matchEndTop = chosen.matchEndNext;

                    // 向上拼接：强制剔除顶部未随页面滚动的固定顶栏，并在已验证重叠区内找空白行作为接缝
                    int seamTrim = 0;
                    Bitmap savedHead = null;
                    if (!strips.isEmpty() && dy == chosen.dy) {
                        int minTrim = Math.max(4, matchStartTop);
                        int maxTrim = Math.min(totalHeight - 16, Math.min(minTrim + 120, matchEndTop - 6));
                        if (maxTrim >= minTrim && minTrim < frameHeight - dy - 4) {
                            seamTrim = findBestBlankRowTrimInRange(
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
                    stitchedCount++;
                    lastDirection = DIR_UP;

                    Bitmap prevTop = topFrame;
                    FrameFeature prevTopFeat = topFeature;
                    topFrame = nextFrame;
                    topFeature = nextFeature;

                    pushUndoStep(new UndoStep(
                            false, false, dy, stripH,
                            savedHead, prevTop, prevTopFeat, prevDir, prevCount));
                }

                final int count = stitchedCount;
                final int hNow = totalHeight;
                final int wNow = frameWidth;
                String dirTag = goDown ? "↓" : "↑";
                updateStatus("✅ 已拼接" + dirTag + " " + count + "段 (" + wNow + "×" + hNow + ") · 滚超可往回滚", "#86EFAC");
            }
        } catch (Throwable t) {
            if (!nextFrame.isRecycled()) nextFrame.recycle();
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

        mainHandler.removeCallbacks(scheduledCaptureRunnable);
        mainHandler.removeCallbacks(periodicPollRunnable);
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

                if (exportMode == EXPORT_PIN) {
                    pinBmp = finalBmp;
                    finalBmp = null; // 移交所有权给 PinOverlayManager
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

        mainHandler.removeCallbacks(scheduledCaptureRunnable);
        mainHandler.removeCallbacks(periodicPollRunnable);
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
        return MainActivity.dp(appCtx, v);
    }

    /**
     * 仅在已验证的滚动区域内检测并擦除紧凑型静态鼠标光标（<= 64×64px），
     * 跳过右侧滚动条边缘，避免误伤正文或固定栏。
     */
    private void eraseStaticCursorDown(Bitmap prevBmp, Bitmap nextBmp, int dy, int matchStartPrev, int matchEndPrev) {
        if (prevBmp == null || nextBmp == null || strips.isEmpty()) return;
        int w = frameWidth;
        int h = frameHeight;
        if (dy < 24 || dy >= h - 16) return;

        int yLo = Math.max(dy, matchStartPrev);
        int yHi = Math.min(h, matchEndPrev + 1);
        int xHi = Math.round(w * 0.92f);
        if (yHi - yLo < 16 || xHi < 32) return;

        int[] pPx = new int[w * h];
        int[] nPx = new int[w * h];
        prevBmp.getPixels(pPx, 0, w, 0, 0, w, h);
        nextBmp.getPixels(nPx, 0, w, 0, 0, w, h);

        int minX = w, maxX = -1, minY = h, maxY = -1;
        int hits = 0;

        for (int y = yLo; y < yHi; y += 2) {
            int rowCur = y * w;
            int rowClean = (y - dy) * w;
            for (int x = 0; x < xHi; x += 2) {
                int cPrev = pPx[rowCur + x];
                int cNextSame = nPx[rowCur + x];
                int dStatic = Math.abs(((cPrev >> 16) & 0xFF) - ((cNextSame >> 16) & 0xFF))
                        + Math.abs(((cPrev >> 8) & 0xFF) - ((cNextSame >> 8) & 0xFF))
                        + Math.abs((cPrev & 0xFF) - (cNextSame & 0xFF));
                if (dStatic > 22) continue;

                int cClean = nPx[rowClean + x];
                int dScroll = Math.abs(((cPrev >> 16) & 0xFF) - ((cClean >> 16) & 0xFF))
                        + Math.abs(((cPrev >> 8) & 0xFF) - ((cClean >> 8) & 0xFF))
                        + Math.abs((cPrev & 0xFF) - (cClean & 0xFF));
                if (dScroll < 95) continue;

                hits++;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            }
        }

        if (hits < 8 || hits > 900) return;
        int bw = maxX - minX + 1;
        int bh = maxY - minY + 1;
        if (bw > 64 || bh > 64) return;

        int pad = 4;
        int rx0 = Math.max(0, minX - pad);
        int rx1 = Math.min(w, maxX + pad + 1);
        int ry0 = Math.max(dy, minY - pad);
        int ry1 = Math.min(h, maxY + pad + 1);
        int rw = rx1 - rx0;
        int rh = ry1 - ry0;
        if (rw <= 0 || rh <= 0) return;

        int globalY0 = totalHeight - (h - ry0);
        int globalY1 = totalHeight - (h - ry1);
        int curTop = totalHeight;
        for (int i = strips.size() - 1; i >= 0; i--) {
            Bitmap strip = strips.get(i);
            int sh = strip.getHeight();
            int stripTop = curTop - sh;
            int stripBot = curTop;
            curTop = stripTop;

            int ovTop = Math.max(globalY0, stripTop);
            int ovBot = Math.min(globalY1, stripBot);
            if (ovBot <= ovTop) continue;

            if (!strip.isMutable()) {
                Bitmap mut = strip.copy(Bitmap.Config.ARGB_8888, true);
                strip.recycle();
                strip = mut;
                strips.set(i, strip);
            }
            int patchH = ovBot - ovTop;
            int dstY = ovTop - stripTop;
            int srcY = (ovTop - globalY0) + (ry0 - dy);
            if (srcY >= 0 && srcY + patchH <= h && dstY >= 0 && dstY + patchH <= sh) {
                int[] cleanPatch = new int[rw * patchH];
                nextBmp.getPixels(cleanPatch, 0, rw, rx0, srcY, rw, patchH);
                strip.setPixels(cleanPatch, 0, rw, rx0, dstY, rw, patchH);
            }
        }
    }

    // ---- 高精度无损像素内点拼接算法（8分带粗搜 + 逐行内点精配 + 自动剥离固定顶/底白带） ----

    private static class FrameFeature {
        final int height;
        final int[] lumaGrid;     // height * SAMPLE_COLS (0..255)
        final int[] bandProfile;  // height * BANDS (0..255)
        final int[] rowVariance;  // height: 每行水平相邻亮度差均值

        FrameFeature(int height, int[] lumaGrid, int[] bandProfile, int[] rowVariance) {
            this.height = height;
            this.lumaGrid = lumaGrid;
            this.bandProfile = bandProfile;
            this.rowVariance = rowVariance;
        }
    }

    private static FrameFeature extractFrameFeature(Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);

        int xStart = Math.round(w * 0.08f);
        int xEnd = Math.max(xStart + 1, Math.round(w * 0.88f));
        int span = xEnd - xStart;
        int[] xs = new int[SAMPLE_COLS];
        for (int c = 0; c < SAMPLE_COLS; c++) {
            xs[c] = Math.min(w - 1, xStart + (int) ((c + 0.5f) * span / SAMPLE_COLS));
        }

        int[] lumaGrid = new int[h * SAMPLE_COLS];
        int[] bandProfile = new int[h * BANDS];
        int[] rowVariance = new int[h];
        int colsPerBand = SAMPLE_COLS / BANDS;

        for (int y = 0; y < h; y++) {
            int rowOff = y * w;
            int outOff = y * SAMPLE_COLS;
            int bandOff = y * BANDS;
            int prevL = -1;
            int varSum = 0;

            for (int b = 0; b < BANDS; b++) {
                int bandSum = 0;
                int cBase = b * colsPerBand;
                for (int k = 0; k < colsPerBand; k++) {
                    int c = cBase + k;
                    int p = pixels[rowOff + xs[c]];
                    int r = (p >> 16) & 0xFF;
                    int g = (p >> 8) & 0xFF;
                    int bl = p & 0xFF;
                    int lum = (r * 77 + g * 150 + bl * 29) >> 8;
                    lumaGrid[outOff + c] = lum;
                    bandSum += lum;
                    if (prevL >= 0) {
                        varSum += Math.abs(lum - prevL);
                    }
                    prevL = lum;
                }
                bandProfile[bandOff + b] = bandSum / colsPerBand;
            }
            rowVariance[y] = varSum / Math.max(1, SAMPLE_COLS - 1);
        }
        return new FrameFeature(h, lumaGrid, bandProfile, rowVariance);
    }

    private static float computeFrameMad(int[] a, int[] b, int h) {
        int rowStep = Math.max(1, h / 48);
        long diffSum = 0;
        long count = 0;
        for (int y = 0; y < h; y += rowStep) {
            int off = y * SAMPLE_COLS;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                diffSum += Math.abs(a[off + c] - b[off + c]);
                count++;
            }
        }
        return count == 0 ? 255f : (float) diffSum / count;
    }

    private static class StitchMatch {
        final int dy;
        final int matchStartNext; // 已验证连续匹配区在 next 中的起始行
        final int matchEndNext;   // 已验证连续匹配区在 next 中的结束行
        final float score;

        StitchMatch(int dy, int matchStartNext, int matchEndNext, float score) {
            this.dy = dy;
            this.matchStartNext = matchStartNext;
            this.matchEndNext = matchEndNext;
            this.score = score;
        }
    }

    private static StitchMatch findVerticalScrollOffset(FrameFeature prev, FrameFeature next) {
        int h = prev.height;
        int minDy = Math.max(12, h / 45);
        int minOverlap = Math.max(72, h / 6);
        int maxDy = h - minOverlap;
        if (maxDy <= minDy) return null;

        // 1. 全覆盖 8-Band 粗搜索（对固定顶/底栏不敏感：统计内点行比例）
        final int topK = 10;
        int[] bestDys = new int[topK];
        float[] bestScores = new float[topK];
        for (int i = 0; i < topK; i++) {
            bestDys[i] = -1;
            bestScores[i] = Float.MAX_VALUE;
        }

        for (int dy = minDy; dy <= maxDy; dy += 2) {
            float score = evaluateBandOffsetRobust(prev.bandProfile, next.bandProfile, h, dy);
            if (score >= bestScores[topK - 1]) continue;

            int replaceIdx = -1;
            for (int i = 0; i < topK; i++) {
                if (bestDys[i] >= 0 && Math.abs(bestDys[i] - dy) <= 6) {
                    replaceIdx = (score < bestScores[i]) ? i : -2;
                    break;
                }
            }
            if (replaceIdx == -2) continue;

            if (replaceIdx >= 0) {
                bestDys[replaceIdx] = dy;
                bestScores[replaceIdx] = score;
                while (replaceIdx > 0 && bestScores[replaceIdx] < bestScores[replaceIdx - 1]) {
                    float ts = bestScores[replaceIdx];
                    int td = bestDys[replaceIdx];
                    bestScores[replaceIdx] = bestScores[replaceIdx - 1];
                    bestDys[replaceIdx] = bestDys[replaceIdx - 1];
                    bestScores[replaceIdx - 1] = ts;
                    bestDys[replaceIdx - 1] = td;
                    replaceIdx--;
                }
            } else {
                int pos = topK - 1;
                while (pos > 0 && score < bestScores[pos - 1]) {
                    bestScores[pos] = bestScores[pos - 1];
                    bestDys[pos] = bestDys[pos - 1];
                    pos--;
                }
                bestScores[pos] = score;
                bestDys[pos] = dy;
            }
        }

        // 2. 逐像素 + 逐行 2D 严格内点精配（彻底杜绝错位挤压与误匹配）
        StitchMatch best = null;
        for (int i = 0; i < topK; i++) {
            int center = bestDys[i];
            if (center < 0) continue;
            int lo = Math.max(minDy, center - 3);
            int hi = Math.min(maxDy, center + 3);
            for (int dy = lo; dy <= hi; dy++) {
                StitchMatch m = evaluate2DOffsetStrict(prev, next, dy);
                if (m != null && (best == null || m.score < best.score)) {
                    best = m;
                }
            }
        }
        return best;
    }

    /**
     * 鲁棒粗搜：使用截断行误差（对顶部/底部固定栏免疫），快速筛出候选偏移。
     */
    private static float evaluateBandOffsetRobust(int[] prevBand, int[] nextBand, int h, int dy) {
        int overlap = h - dy;
        long clippedDiffSum = 0;
        int matchedRows = 0;
        int totalRows = 0;

        for (int y = 0; y < overlap; y += 2) {
            int offP = (y + dy) * BANDS;
            int offN = y * BANDS;
            int rowDiff = 0;
            for (int b = 0; b < BANDS; b++) {
                rowDiff += Math.abs(prevBand[offP + b] - nextBand[offN + b]);
            }
            int rowMad = rowDiff / BANDS;
            // 单行误差上限截断在 30，避免固定底栏的大误差淹没真实重叠区
            clippedDiffSum += Math.min(30, rowMad);
            if (rowMad <= 6) matchedRows++;
            totalRows++;
        }
        if (totalRows == 0) return 999f;
        float matchRatio = (float) matchedRows / totalRows;
        float avgClipped = (float) clippedDiffSum / totalRows;
        return avgClipped + (1f - matchRatio) * 25f;
    }

    /**
     * 严格 2D 无损内点验证：
     * 1. 逐行找出连续一致的滚动重叠区间 [matchStartNext, matchEndNext]（自动排除固定顶栏/底白带）；
     * 2. 在该区间内校验：文字内容行数量、像素精确一致率 >= 91%、文字行像素一致率 >= 84%、NCC >= 0.94、MAD <= 5.5。
     */
    private static StitchMatch evaluate2DOffsetStrict(FrameFeature prev, FrameFeature next, int dy) {
        int h = prev.height;
        int overlap = h - dy;
        if (overlap < 60) return null;

        boolean[] inlier = new boolean[overlap];
        for (int y = 0; y < overlap; y++) {
            int offP = (y + dy) * SAMPLE_COLS;
            int offN = y * SAMPLE_COLS;
            int rowDiff = 0;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                rowDiff += Math.abs(prev.lumaGrid[offP + c] - next.lumaGrid[offN + c]);
            }
            inlier[y] = (rowDiff <= SAMPLE_COLS * 7); // 单行平均亮度差 <= 7
        }

        // 查找最长连续内点段（允许最多 4 行连续噪声，例如鼠标指针或闪烁光标）
        int bestStart = -1, bestEnd = -1, bestLen = 0;
        int curStart = -1, lastGood = -1, badGap = 0;
        for (int y = 0; y < overlap; y++) {
            if (inlier[y]) {
                if (curStart < 0) curStart = y;
                lastGood = y;
                badGap = 0;
            } else if (curStart >= 0) {
                badGap++;
                if (badGap > 4) {
                    int len = lastGood - curStart + 1;
                    if (len > bestLen) {
                        bestLen = len;
                        bestStart = curStart;
                        bestEnd = lastGood;
                    }
                    curStart = -1;
                    lastGood = -1;
                    badGap = 0;
                }
            }
        }
        if (curStart >= 0) {
            int len = lastGood - curStart + 1;
            if (len > bestLen) {
                bestLen = len;
                bestStart = curStart;
                bestEnd = lastGood;
            }
        }

        int minRun = Math.max(52, overlap / 3);
        if (bestLen < minRun || bestStart < 0) return null;

        long sumDiff = 0;
        long sumA = 0, sumB = 0;
        long sumAA = 0, sumBB = 0, sumAB = 0;
        int exactPixels = 0;
        int totalPixels = 0;
        int contentExactPixels = 0;
        int contentTotalPixels = 0;
        int contentRows = 0;

        for (int y = bestStart; y <= bestEnd; y++) {
            int offP = (y + dy) * SAMPLE_COLS;
            int offN = y * SAMPLE_COLS;
            boolean isContentRow = (prev.rowVariance[y + dy] >= 6 || next.rowVariance[y] >= 6);
            if (isContentRow) contentRows++;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                int a = prev.lumaGrid[offP + c];
                int b = next.lumaGrid[offN + c];
                int d = Math.abs(a - b);
                sumDiff += d;
                sumA += a;
                sumB += b;
                sumAA += (long) a * a;
                sumBB += (long) b * b;
                sumAB += (long) a * b;
                if (d <= 8) exactPixels++;
                totalPixels++;
                if (isContentRow) {
                    if (d <= 12) contentExactPixels++;
                    contentTotalPixels++;
                }
            }
        }

        // 必须包含足够的真实文字/图形内容行，杜绝纯白留白区误匹配
        if (totalPixels == 0 || contentRows < 8 || contentTotalPixels == 0) return null;

        float mad = (float) sumDiff / totalPixels;
        float exactRatio = (float) exactPixels / totalPixels;
        float contentExactRatio = (float) contentExactPixels / contentTotalPixels;

        double meanA = (double) sumA / totalPixels;
        double meanB = (double) sumB / totalPixels;
        double varA = (double) sumAA / totalPixels - meanA * meanA;
        double varB = (double) sumBB / totalPixels - meanB * meanB;
        if (varA < 8.0 || varB < 8.0) return null;

        double cov = (double) sumAB / totalPixels - meanA * meanB;
        float ncc = (float) (cov / Math.sqrt(varA * varB));

        // 严格无损数字截图验收标准：确保 0 像素误差对齐，不把文字挤在一起
        if (mad > 5.5f || ncc < 0.94f || exactRatio < 0.91f || contentExactRatio < 0.84f) {
            return null;
        }

        float score = mad + (1f - ncc) * 60f + (1f - contentExactRatio) * 30f;
        return new StitchMatch(dy, bestStart, bestEnd, score);
    }

    /**
     * 在已验证重叠区的 [minTrim, maxTrim] 范围内寻找最干净的空白行作为接缝：
     * - fromBottom=true: 寻找 y = h - s 处最接近纯白无字的行
     * - fromBottom=false: 寻找 y = s 处最接近纯白无字的行
     */
    private static int findBestBlankRowTrimInRange(int[] rowVariance, int h, int minTrim, int maxTrim, boolean fromBottom) {
        int bestTrim = minTrim;
        int bestVar = Integer.MAX_VALUE;
        for (int s = minTrim; s <= maxTrim; s++) {
            int y = fromBottom ? (h - s) : s;
            if (y <= 1 || y >= h - 1) continue;
            int localVar = rowVariance[y - 1] + rowVariance[y] * 2 + rowVariance[y + 1];
            if (localVar < bestVar) {
                bestVar = localVar;
                bestTrim = s;
                if (bestVar == 0) break;
            }
        }
        return bestTrim;
    }

    private static class BorderOverlayView extends View {
        private final Rect cropRectPx;
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] screenLoc = new int[2];
        private final float strokeW;
        private final float cornerLen;

        BorderOverlayView(Context ctx, Rect cropRectPx) {
            super(ctx);
            this.cropRectPx = cropRectPx;
            this.strokeW = MainActivity.dp(ctx, 2);
            this.cornerLen = MainActivity.dp(ctx, 16);

            borderPaint.setColor(Color.parseColor("#3B82F6"));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(strokeW);
            borderPaint.setPathEffect(new DashPathEffect(new float[]{14f, 8f}, 0f));

            cornerPaint.setColor(Color.parseColor("#2563EB"));
            cornerPaint.setStyle(Paint.Style.STROKE);
            cornerPaint.setStrokeWidth(MainActivity.dp(ctx, 3));
            cornerPaint.setStrokeCap(Paint.Cap.SQUARE);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            getLocationOnScreen(screenLoc);
            float pad = strokeW * 0.5f + 2f;
            float l = cropRectPx.left - screenLoc[0] - pad;
            float t = cropRectPx.top - screenLoc[1] - pad;
            float r = cropRectPx.right - screenLoc[0] + pad;
            float b = cropRectPx.bottom - screenLoc[1] + pad;

            canvas.drawRect(l, t, r, b, borderPaint);

            canvas.drawLine(l, t, l + cornerLen, t, cornerPaint);
            canvas.drawLine(l, t, l, t + cornerLen, cornerPaint);

            canvas.drawLine(r - cornerLen, t, r, t, cornerPaint);
            canvas.drawLine(r, t, r, t + cornerLen, cornerPaint);

            canvas.drawLine(l, b, l + cornerLen, b, cornerPaint);
            canvas.drawLine(l, b - cornerLen, l, b, cornerPaint);

            canvas.drawLine(r - cornerLen, b, r, b, cornerPaint);
            canvas.drawLine(r, b - cornerLen, r, b, cornerPaint);
        }
    }
}

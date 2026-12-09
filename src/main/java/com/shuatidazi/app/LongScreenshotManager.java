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
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LongScreenshotManager {
    private static final long MIN_CAPTURE_INTERVAL_MS = 1080L;
    private static final long PERIODIC_POLL_MS = 1200L;
    private static final long SCROLL_SETTLE_MS = 280L;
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
    private Bitmap topFrame;
    private FrameFeature topFeature;
    private Bitmap bottomFrame;
    private FrameFeature bottomFeature;
    private int totalHeight = 0;
    private int frameWidth = 0;
    private int frameHeight = 0;
    private int stitchedCount = 1;

    private volatile boolean active = true;
    private volatile boolean finishing = false;
    private volatile boolean captureInFlight = false;
    private volatile boolean autoScrolling = false;
    private int autoScrollNoChangeCount = 0;
    private long lastCaptureTimeMs = 0L;

    private BorderOverlayView borderView;
    private LinearLayout controlBar;
    private WindowManager.LayoutParams controlLp;
    private TextView tvStatus;
    private Button btnAutoScroll;

    private final Runnable scheduledCaptureRunnable = () -> triggerCapture(false);
    private final Runnable autoScrollRunnable = this::performAutoScrollStep;
    private final Runnable periodicPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active || finishing) return;
            if (!autoScrolling) {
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

    public static void finishFromShortcut(boolean directOcr) {
        LongScreenshotManager inst = activeInstance;
        if (inst != null && inst.active && !inst.finishing) {
            mainHandler.post(() -> inst.finishAndExport(directOcr));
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
        controlBar.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#EA0F172A"));
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), Color.parseColor("#3B82F6"));
        controlBar.setBackground(bg);

        tvStatus = new TextView(appCtx);
        tvStatus.setTextColor(Color.parseColor("#E2E8F0"));
        tvStatus.setTextSize(12.5f);
        tvStatus.setTypeface(null, Typeface.BOLD);
        tvStatus.setPadding(dp(2), 0, dp(2), dp(6));
        tvStatus.setText("📜 长截图中 · 1段 (" + frameWidth + "×" + totalHeight + ") · 可上下滚动页面");
        controlBar.addView(tvStatus, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout btnRow = new LinearLayout(appCtx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);

        Button btnCapture = makeBarBtn("📸 补截", "#334155", "#F8FAFC");
        btnCapture.setOnClickListener(v -> triggerCapture(true));
        addBarBtn(btnRow, btnCapture, 6);

        btnAutoScroll = makeBarBtn("⏬ 自动滚", "#0284C7", "#FFFFFF");
        btnAutoScroll.setOnClickListener(v -> toggleAutoScroll());
        addBarBtn(btnRow, btnAutoScroll, 6);

        Button btnOcr = makeBarBtn("📝 提取(Enter)", "#2563EB", "#FFFFFF");
        btnOcr.setOnClickListener(v -> finishAndExport(true));
        addBarBtn(btnRow, btnOcr, 6);

        Button btnEdit = makeBarBtn("🎨 处理(R)", "#0F766E", "#FFFFFF");
        btnEdit.setOnClickListener(v -> finishAndExport(false));
        addBarBtn(btnRow, btnEdit, 6);

        Button btnCancel = makeBarBtn("✕ 取消(Esc)", "#475569", "#F8FAFC");
        btnCancel.setOnClickListener(v -> cancel(true));
        addBarBtn(btnRow, btnCancel, 0);

        controlBar.addView(btnRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 支持拖动工具条以免遮挡页面内容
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

    private Button makeBarBtn(String text, String bgHex, String textHex) {
        Button b = MainActivity.createActionButton(appCtx, text, bgHex, textHex);
        b.setTextSize(12.5f);
        b.setSingleLine(true);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(10), 0, dp(10), 0);
        return b;
    }

    private void addBarBtn(LinearLayout row, Button btn, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        if (rightMarginDp > 0) lp.rightMargin = dp(rightMarginDp);
        row.addView(btn, lp);
    }

    private void startPolling() {
        mainHandler.postDelayed(periodicPollRunnable, PERIODIC_POLL_MS);
    }

    private void toggleAutoScroll() {
        if (!active || finishing) return;
        autoScrolling = !autoScrolling;
        autoScrollNoChangeCount = 0;
        mainHandler.removeCallbacks(autoScrollRunnable);
        updateAutoScrollButton();
        if (autoScrolling) {
            updateStatus("⏬ 自动滚动截图中…（无需放鼠标在框内，点击「停滚」可随时暂停）", "#93C5FD");
            mainHandler.postDelayed(autoScrollRunnable, 180L);
        } else {
            updateStatus("⏸ 已暂停自动滚动 · " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ")", "#CBD5E1");
        }
    }

    private void stopAutoScroll(String statusMsg, String colorHex) {
        autoScrolling = false;
        mainHandler.removeCallbacks(autoScrollRunnable);
        mainHandler.post(() -> {
            updateAutoScrollButton();
            if (statusMsg != null && tvStatus != null && active) {
                tvStatus.setText(statusMsg);
                tvStatus.setTextColor(Color.parseColor(colorHex));
            }
        });
    }

    private void updateAutoScrollButton() {
        if (btnAutoScroll == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(autoScrolling ? "#D97706" : "#0284C7"));
        bg.setCornerRadius(dp(8));
        btnAutoScroll.setBackground(bg);
        btnAutoScroll.setText(autoScrolling ? "⏸ 停滚" : "⏬ 自动滚");
    }

    private void performAutoScrollStep() {
        if (!active || finishing || !autoScrolling) return;
        synchronized (stitchLock) {
            if (totalHeight >= MAX_TOTAL_HEIGHT) {
                stopAutoScroll("⚠️ 已达最大长度(" + MAX_TOTAL_HEIGHT + "px)，请点击提取或处理", "#FBBF24");
                return;
            }
        }
        if (captureInFlight) {
            mainHandler.postDelayed(autoScrollRunnable, 350L);
            return;
        }
        float cx = cropRectPx.centerX();
        float h = cropRectPx.height();
        float startY = cropRectPx.bottom - Math.max(24f, h * 0.20f);
        float endY = cropRectPx.top + Math.max(24f, h * 0.30f);
        if (startY <= endY + 20f) {
            startY = cropRectPx.bottom - 12f;
            endY = cropRectPx.top + 12f;
        }
        boolean ok = ShortcutAccessibilityService.performScrollSwipe(cx, startY, endY, 420L, () -> {
            if (!active || finishing || !autoScrolling) return;
            long elapsed = SystemClock.uptimeMillis() - lastCaptureTimeMs;
            long wait = Math.max(320L, MIN_CAPTURE_INTERVAL_MS - elapsed + 40L);
            mainHandler.postDelayed(() -> {
                if (!active || finishing || !autoScrolling) return;
                triggerCapture(false);
            }, wait);
        });
        if (!ok) {
            stopAutoScroll("⚠️ 自动滚动不可用，请手动滚动或重开无障碍服务", "#FBBF24");
        }
    }

    private void scheduleCaptureAfterScroll() {
        mainHandler.removeCallbacks(scheduledCaptureRunnable);
        long now = SystemClock.uptimeMillis();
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
                    // 遇到系统频率限制时短暂后退
                    lastCaptureTimeMs = SystemClock.uptimeMillis() - MIN_CAPTURE_INTERVAL_MS + 450L;
                    captureInFlight = false;
                    if (autoScrolling && active && !finishing) {
                        mainHandler.postDelayed(() -> triggerCapture(false), 550L);
                    } else if (manual && active && !finishing) {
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
                if (madBottom < 1.5f || madTop < 1.5f) {
                    nextFrame.recycle();
                    if (autoScrolling) {
                        autoScrollNoChangeCount++;
                        if (autoScrollNoChangeCount >= 2) {
                            stopAutoScroll("✅ 已滚动到底部 · 共" + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ")", "#86EFAC");
                        } else {
                            mainHandler.postDelayed(autoScrollRunnable, 350L);
                        }
                    } else if (manual) {
                        updateStatus("📜 画面未变化 · " + stitchedCount + "段 (" + frameWidth + "×" + totalHeight + ")", "#CBD5E1");
                    }
                    return;
                }
                autoScrollNoChangeCount = 0;

                // 同时检测向下延伸与向上延伸，支持上下双向滚动拼接
                StitchMatch downMatch = findVerticalScrollOffset(bottomFeature, nextFeature);
                StitchMatch upMatch = findVerticalScrollOffset(nextFeature, topFeature);
                if (downMatch == null && upMatch == null) {
                    nextFrame.recycle();
                    if (autoScrolling) {
                        stopAutoScroll("⚠️ 自动滚动未对齐重叠区，已暂停（可略回滚后继续）", "#FBBF24");
                    } else {
                        updateStatus("⚠️ 未对齐重叠区（请稍慢上下滚动，或略回滚一点）", "#FBBF24");
                    }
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

                if (goDown) {
                    // 自动擦除停留在选区内的静态鼠标光标（用下一帧滚动后的干净背景覆盖）
                    eraseStaticCursorDown(bottomFrame, nextFrame, dy);

                    // 向下拼接：在上一底帧底部附近找空白行接缝
                    int seamTrim = 0;
                    if (!strips.isEmpty() && dy == chosen.dy) {
                        Bitmap lastStrip = strips.get(strips.size() - 1);
                        int maxTrim = Math.min(lastStrip.getHeight() - 6, Math.min(140, (frameHeight - dy) / 2));
                        if (maxTrim > 6) {
                            seamTrim = findBestBlankRowTrimBottom(bottomFeature.rowVariance, frameHeight, dy, maxTrim);
                        }
                        if (seamTrim > 0 && seamTrim < lastStrip.getHeight() - 4) {
                            Bitmap trimmedLast = Bitmap.createBitmap(lastStrip, 0, 0, frameWidth, lastStrip.getHeight() - seamTrim);
                            strips.set(strips.size() - 1, trimmedLast);
                            lastStrip.recycle();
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

                    if (bottomFrame != topFrame && !bottomFrame.isRecycled()) {
                        bottomFrame.recycle();
                    }
                    bottomFrame = nextFrame;
                    bottomFeature = nextFeature;
                } else {
                    // 向上拼接：在上一顶帧顶部附近找空白行接缝
                    int seamTrim = 0;
                    if (!strips.isEmpty() && dy == chosen.dy) {
                        Bitmap firstStrip = strips.get(0);
                        int maxTrim = Math.min(firstStrip.getHeight() - 6, Math.min(140, (frameHeight - dy) / 2));
                        if (maxTrim > 6) {
                            seamTrim = findBestBlankRowTrimTop(topFeature.rowVariance, frameHeight, dy, maxTrim);
                        }
                        if (seamTrim > 0 && seamTrim < firstStrip.getHeight() - 4) {
                            Bitmap trimmedFirst = Bitmap.createBitmap(
                                    firstStrip, 0, seamTrim, frameWidth, firstStrip.getHeight() - seamTrim);
                            strips.set(0, trimmedFirst);
                            firstStrip.recycle();
                        } else {
                            seamTrim = 0;
                        }
                    }

                    int stripH = dy + seamTrim;
                    Bitmap newTopStrip = Bitmap.createBitmap(nextFrame, 0, 0, frameWidth, stripH);
                    strips.add(0, newTopStrip);
                    totalHeight += dy;
                    stitchedCount++;

                    if (topFrame != bottomFrame && !topFrame.isRecycled()) {
                        topFrame.recycle();
                    }
                    topFrame = nextFrame;
                    topFeature = nextFeature;
                }

                final int count = stitchedCount;
                final int hNow = totalHeight;
                final int wNow = frameWidth;
                String dirTag = goDown ? "↓" : "↑";
                updateStatus("✅ 已拼接" + dirTag + " " + count + "段 (" + wNow + "×" + hNow + ")"
                        + (autoScrolling ? " · 自动滚动中…" : " · 可继续上下滚动"), "#86EFAC");
                if (autoScrolling) {
                    mainHandler.postDelayed(autoScrollRunnable, 220L);
                }
            }
        } catch (Throwable t) {
            if (!nextFrame.isRecycled()) nextFrame.recycle();
        } finally {
            captureInFlight = false;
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

    private void finishAndExport(boolean directOcr) {
        if (!active || finishing) return;
        finishing = true;
        active = false;
        autoScrolling = false;
        if (activeInstance == this) activeInstance = null;

        mainHandler.removeCallbacks(scheduledCaptureRunnable);
        mainHandler.removeCallbacks(periodicPollRunnable);
        mainHandler.removeCallbacks(autoScrollRunnable);
        detachOverlays();
        if (hidDock) PhraseDockManager.setTemporarilyHidden(false);

        Toast.makeText(appCtx, "⏳ 正在合成长截图...", Toast.LENGTH_SHORT).show();

        stitchExecutor.execute(() -> {
            Bitmap finalBmp = null;
            File outFile = null;
            Exception error = null;
            try {
                synchronized (stitchLock) {
                    if (strips.isEmpty() || frameWidth <= 0 || totalHeight <= 0) {
                        throw new Exception("无有效截图内容");
                    }
                    finalBmp = Bitmap.createBitmap(frameWidth, totalHeight, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(finalBmp);
                    int y = 0;
                    for (Bitmap strip : strips) {
                        if (strip != null && !strip.isRecycled()) {
                            canvas.drawBitmap(strip, 0, y, null);
                            y += strip.getHeight();
                        }
                    }
                }

                outFile = new File(appCtx.getCacheDir(), "area_crop_" + System.currentTimeMillis() + ".png");
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    finalBmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                }
            } catch (Exception e) {
                error = e;
            } finally {
                if (finalBmp != null && !finalBmp.isRecycled()) {
                    finalBmp.recycle();
                }
                cleanupBitmapsOnly();
                stitchExecutor.shutdown();
            }

            final File resultFile = outFile;
            final Exception finalErr = error;
            mainHandler.post(() -> {
                if (finalErr != null || resultFile == null) {
                    Toast.makeText(appCtx, "❌ 长截图合成失败: " + (finalErr != null ? finalErr.getMessage() : "未知错误"), Toast.LENGTH_LONG).show();
                    return;
                }
                Intent intent;
                if (directOcr) {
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
        autoScrolling = false;
        if (activeInstance == this) activeInstance = null;

        mainHandler.removeCallbacks(scheduledCaptureRunnable);
        mainHandler.removeCallbacks(periodicPollRunnable);
        mainHandler.removeCallbacks(autoScrollRunnable);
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
            }
        }
    }

    private void cleanupBitmapsOnly() {
        synchronized (stitchLock) {
            for (Bitmap b : strips) {
                if (b != null && !b.isRecycled()) b.recycle();
            }
            strips.clear();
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
     * 向下滚动拼接时，自动检测并擦除停留在截屏区域内的静态鼠标光标：
     * 原理：光标停在屏幕固定位置 (x, y) 时，prev(x, y) 与 next(x, y) 几乎相同，
     * 但与滚动后的页面内容 next(x, y - dy) 差异显著；用 next(x, y - dy) 的干净像素回填已拼接条带即可消除光标。
     */
    private void eraseStaticCursorDown(Bitmap prevBmp, Bitmap nextBmp, int dy) {
        if (prevBmp == null || nextBmp == null || strips.isEmpty()) return;
        int w = frameWidth;
        int h = frameHeight;
        if (dy <= 4 || dy >= h - 8) return;

        int[] pPx = new int[w * h];
        int[] nPx = new int[w * h];
        prevBmp.getPixels(pPx, 0, w, 0, 0, w, h);
        nextBmp.getPixels(nPx, 0, w, 0, 0, w, h);

        int minX = w, maxX = -1, minY = h, maxY = -1;
        int hits = 0;

        // 2x2 步长快速扫描静态异物（鼠标光标通常 16~64px）
        for (int y = dy; y < h; y += 2) {
            int rowCur = y * w;
            int rowClean = (y - dy) * w;
            for (int x = 0; x < w; x += 2) {
                int cPrev = pPx[rowCur + x];
                int cNextSame = nPx[rowCur + x];
                int dStatic = Math.abs(((cPrev >> 16) & 0xFF) - ((cNextSame >> 16) & 0xFF))
                        + Math.abs(((cPrev >> 8) & 0xFF) - ((cNextSame >> 8) & 0xFF))
                        + Math.abs((cPrev & 0xFF) - (cNextSame & 0xFF));
                if (dStatic > 28) continue;

                int cClean = nPx[rowClean + x];
                int dScroll = Math.abs(((cPrev >> 16) & 0xFF) - ((cClean >> 16) & 0xFF))
                        + Math.abs(((cPrev >> 8) & 0xFF) - ((cClean >> 8) & 0xFF))
                        + Math.abs((cPrev & 0xFF) - (cClean & 0xFF));
                if (dScroll < 85) continue;

                hits++;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            }
        }

        // 仅当检测到紧凑的光标大小区域（避免误伤大片固定底栏或悬浮窗）
        if (hits < 4 || hits > 1200) return;
        int bw = maxX - minX + 1;
        int bh = maxY - minY + 1;
        if (bw > 84 || bh > 84) return;

        int pad = 4;
        int rx0 = Math.max(0, minX - pad);
        int rx1 = Math.min(w, maxX + pad + 1);
        int ry0 = Math.max(dy, minY - pad);
        int ry1 = Math.min(h, maxY + pad + 1);
        int rw = rx1 - rx0;
        int rh = ry1 - ry0;
        if (rw <= 0 || rh <= 0) return;

        // 映射 prevBmp 内的 [ry0, ry1) 到已拼接 strips 中的全局坐标 [globalY0, globalY1)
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

    // ---- 高精度图像垂直拼接算法（8分带全行粗搜 + NCC/内容行2D精配 + 空白行智能接缝） ----

    private static class FrameFeature {
        final int height;
        final int[] lumaGrid;     // height * SAMPLE_COLS (0..255)
        final int[] bandProfile;  // height * BANDS (0..255)
        final int[] rowVariance;  // height: 每行水平相邻亮度差均值（用于区分文字行与空白行）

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

        // 跳过左右边缘（尤其是右侧滚动条），取中间 80% 宽度均匀采样 SAMPLE_COLS 列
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
        final float mad;
        final float inkMad;
        final float ncc;
        final float score;

        StitchMatch(int dy, float mad, float inkMad, float ncc, float score) {
            this.dy = dy;
            this.mad = mad;
            this.inkMad = inkMad;
            this.ncc = ncc;
            this.score = score;
        }
    }

    private static StitchMatch findVerticalScrollOffset(FrameFeature prev, FrameFeature next) {
        int h = prev.height;
        int minDy = Math.max(10, h / 45);
        int minOverlap = Math.max(64, h / 6);
        int maxDy = h - minOverlap;
        if (maxDy <= minDy) return null;

        // 1. 全覆盖 8-Band 粗搜索（dy 步长 2px，行步长 2px，绝不漏扫任何一行文字）
        final int topK = 8;
        int[] bestDys = new int[topK];
        float[] bestScores = new float[topK];
        for (int i = 0; i < topK; i++) {
            bestDys[i] = -1;
            bestScores[i] = Float.MAX_VALUE;
        }

        for (int dy = minDy; dy <= maxDy; dy += 2) {
            float score = evaluateBandOffset(prev.bandProfile, next.bandProfile, h, dy);
            if (score >= bestScores[topK - 1]) continue;

            // 若与已有候选距离过近（<= 6px），只保留更优者，保证候选多样性
            int replaceIdx = -1;
            for (int i = 0; i < topK; i++) {
                if (bestDys[i] >= 0 && Math.abs(bestDys[i] - dy) <= 6) {
                    if (score < bestScores[i]) {
                        replaceIdx = i;
                    } else {
                        replaceIdx = -2; // 已有更优邻居
                    }
                    break;
                }
            }
            if (replaceIdx == -2) continue;

            if (replaceIdx >= 0) {
                bestDys[replaceIdx] = dy;
                bestScores[replaceIdx] = score;
                // 重新冒泡保持升序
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

        // 2. 像素级 2D 精配（在最优候选 ±3px 范围内逐像素验证 64 列亮度 + NCC + 文字行误差）
        StitchMatch best = null;
        for (int i = 0; i < topK; i++) {
            int center = bestDys[i];
            if (center < 0) continue;
            int lo = Math.max(minDy, center - 3);
            int hi = Math.min(maxDy, center + 3);
            for (int dy = lo; dy <= hi; dy++) {
                StitchMatch m = evaluate2DOffset(prev, next, dy);
                if (m != null && (best == null || m.score < best.score)) {
                    best = m;
                }
            }
        }

        if (best == null) return null;
        // 严格验收门槛：拒绝错位或把不同文字行误判为重叠的情况
        if (best.mad > 10.5f || best.ncc < 0.90f || best.inkMad > 18.0f) {
            return null;
        }
        return best;
    }

    private static float evaluateBandOffset(int[] prevBand, int[] nextBand, int h, int dy) {
        int overlap = h - dy;
        int margin = Math.min(20, overlap / 12);
        int yStart = margin;
        int yEnd = overlap - margin;
        if (yEnd - yStart < 24) {
            yStart = 0;
            yEnd = overlap;
        }

        long sumDiff = 0;
        long sumA = 0, sumB = 0;
        long sumAA = 0, sumBB = 0, sumAB = 0;
        int n = 0;

        for (int y = yStart; y < yEnd; y += 2) {
            int offP = (y + dy) * BANDS;
            int offN = y * BANDS;
            for (int b = 0; b < BANDS; b++) {
                int a = prevBand[offP + b];
                int bb = nextBand[offN + b];
                sumDiff += Math.abs(a - bb);
                sumA += a;
                sumB += bb;
                sumAA += (long) a * a;
                sumBB += (long) bb * bb;
                sumAB += (long) a * bb;
                n++;
            }
        }
        if (n == 0) return 999f;

        float mad = (float) sumDiff / n;
        double meanA = (double) sumA / n;
        double meanB = (double) sumB / n;
        double varA = (double) sumAA / n - meanA * meanA;
        double varB = (double) sumBB / n - meanB * meanB;
        if (varA < 4.0 || varB < 4.0) {
            // 几乎纯白无内容，大幅惩罚避免误匹配
            return mad + 30f;
        }
        double cov = (double) sumAB / n - meanA * meanB;
        double ncc = cov / Math.sqrt(varA * varB);
        return mad + (float) (1.0 - ncc) * 45f;
    }

    private static StitchMatch evaluate2DOffset(FrameFeature prev, FrameFeature next, int dy) {
        int h = prev.height;
        int overlap = h - dy;
        int margin = Math.min(20, overlap / 12);
        int yStart = margin;
        int yEnd = overlap - margin;
        if (yEnd - yStart < 24) {
            yStart = 0;
            yEnd = overlap;
        }
        int rowStep = (yEnd - yStart > 300) ? 2 : 1;

        long sumDiff = 0;
        long sumA = 0, sumB = 0;
        long sumAA = 0, sumBB = 0, sumAB = 0;
        long inkDiff = 0;
        int inkCount = 0;
        int n = 0;

        for (int y = yStart; y < yEnd; y += rowStep) {
            int offP = (y + dy) * SAMPLE_COLS;
            int offN = y * SAMPLE_COLS;
            boolean isContentRow = (prev.rowVariance[y + dy] >= 6 || next.rowVariance[y] >= 6);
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
                n++;
                if (isContentRow) {
                    inkDiff += d;
                    inkCount++;
                }
            }
        }
        if (n == 0) return null;

        float mad = (float) sumDiff / n;
        float inkMad = (inkCount > 0) ? ((float) inkDiff / inkCount) : mad;
        double meanA = (double) sumA / n;
        double meanB = (double) sumB / n;
        double varA = (double) sumAA / n - meanA * meanA;
        double varB = (double) sumBB / n - meanB * meanB;
        if (varA < 6.0 || varB < 6.0) {
            return null;
        }
        double cov = (double) sumAB / n - meanA * meanB;
        float ncc = (float) (cov / Math.sqrt(varA * varB));
        float score = mad + inkMad * 0.5f + (1f - ncc) * 50f;
        return new StitchMatch(dy, mad, inkMad, ncc, score);
    }

    /**
     * 向下拼接：在上一底帧底部往上 [4, maxTrim] 范围内寻找最干净的空白行，
     * 返回应从上一帧底部裁掉的高度 s，使接缝精准落在两行文字之间的空白处。
     */
    private static int findBestBlankRowTrimBottom(int[] rowVariance, int h, int dy, int maxTrim) {
        int bestTrim = 0;
        int bestVar = Integer.MAX_VALUE;
        int limit = Math.min(maxTrim, h - dy - 6);
        for (int s = 4; s <= limit; s++) {
            int y = h - s;
            if (y <= 1 || y >= h - 1) continue;
            int localVar = rowVariance[y - 1] + rowVariance[y] * 2 + rowVariance[y + 1];
            if (localVar < bestVar) {
                bestVar = localVar;
                bestTrim = s;
                if (bestVar == 0) break;
            }
        }
        return (bestVar <= 12) ? bestTrim : 0;
    }

    /**
     * 向上拼接：在上一顶帧顶部往下 [4, maxTrim] 范围内寻找最干净的空白行，
     * 返回应从上一顶帧顶部裁掉的高度 s，使接缝落在空白行间。
     */
    private static int findBestBlankRowTrimTop(int[] rowVariance, int h, int dy, int maxTrim) {
        int bestTrim = 0;
        int bestVar = Integer.MAX_VALUE;
        int limit = Math.min(maxTrim, h - dy - 6);
        for (int s = 4; s <= limit; s++) {
            int y = s;
            if (y <= 1 || y >= h - 1) continue;
            int localVar = rowVariance[y - 1] + rowVariance[y] * 2 + rowVariance[y + 1];
            if (localVar < bestVar) {
                bestVar = localVar;
                bestTrim = s;
                if (bestVar == 0) break;
            }
        }
        return (bestVar <= 12) ? bestTrim : 0;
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
            // 严格绘制在选区外侧，确保截屏区域内无任何边框像素干扰
            float l = cropRectPx.left - screenLoc[0] - pad;
            float t = cropRectPx.top - screenLoc[1] - pad;
            float r = cropRectPx.right - screenLoc[0] + pad;
            float b = cropRectPx.bottom - screenLoc[1] + pad;

            canvas.drawRect(l, t, r, b, borderPaint);

            // 四角加粗 L 型标记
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

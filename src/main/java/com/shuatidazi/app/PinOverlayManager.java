package com.shuatidazi.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 仿 PixPin / Snipaste 屏幕贴图悬浮窗：
 * 支持多张同时置顶、拖拽移动、双指/滚轮缩放、透明度循环切换、一键保存复制、双击关闭。
 */
public final class PinOverlayManager {
    private static final int MAX_PINS = 6;
    private static final float[] ALPHA_LEVELS = {1.0f, 0.75f, 0.45f};
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final List<PinWindow> activePins = new ArrayList<>();

    private PinOverlayManager() {}

    /**
     * 将位图置顶贴到屏幕上（方法接管 bmp 所有权，若失败会自动回收）。
     */
    public static void pinBitmap(Context ctx, Bitmap bmp) {
        if (ctx == null || bmp == null || bmp.isRecycled()) return;
        final Context app = ctx.getApplicationContext();
        Runnable task = () -> pinOnMain(app, bmp);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
    }

    public static void closeAll() {
        Runnable task = () -> {
            List<PinWindow> copy = new ArrayList<>(activePins);
            for (PinWindow pw : copy) {
                pw.close();
            }
            activePins.clear();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
    }

    public static int activeCount() {
        return activePins.size();
    }

    private static int resolveOverlayType(Context app) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(app)) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        }
        if (ShortcutAccessibilityService.getInstance() != null) {
            return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return WindowManager.LayoutParams.TYPE_PHONE;
        }
        return -1;
    }

    private static void pinOnMain(Context app, Bitmap bmp) {
        int winType = resolveOverlayType(app);
        if (winType == -1) {
            bmp.recycle();
            Toast.makeText(app, "贴图需要悬浮窗或无障碍权限", Toast.LENGTH_LONG).show();
            return;
        }
        Context themed = new ContextThemeWrapper(app, android.R.style.Theme_DeviceDefault_Light);
        Context wmCtx = (winType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                && ShortcutAccessibilityService.getInstance() != null)
                ? ShortcutAccessibilityService.getInstance()
                : themed;
        WindowManager wm = (WindowManager) wmCtx.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            bmp.recycle();
            return;
        }

        // 超出上限时自动关闭最早的一张贴图，防止内存堆积
        while (activePins.size() >= MAX_PINS) {
            activePins.get(0).close();
        }

        PinWindow pw = new PinWindow(themed, wm, winType, bmp);
        if (pw.show()) {
            activePins.add(pw);
            Toast.makeText(app, "📌 已贴图置顶（拖拽移动 · 双指/滚轮缩放 · 双击关闭）", Toast.LENGTH_SHORT).show();
        } else {
            pw.close();
            Toast.makeText(app, "❌ 创建贴图悬浮窗失败", Toast.LENGTH_SHORT).show();
        }
    }

    private static final class PinWindow {
        private final Context ctx;
        private final WindowManager wm;
        private final int winType;
        private Bitmap bitmap;
        private FrameLayout root;
        private WindowManager.LayoutParams lp;
        private int alphaIdx = 0;
        private float aspectRatio;
        private int minW, maxW, maxH;
        private boolean closed = false;
        private boolean saving = false;

        PinWindow(Context ctx, WindowManager wm, int winType, Bitmap bmp) {
            this.ctx = ctx;
            this.wm = wm;
            this.winType = winType;
            this.bitmap = bmp;
            this.aspectRatio = (float) Math.max(1, bmp.getWidth()) / Math.max(1, bmp.getHeight());
        }

        boolean show() {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int screenW = dm.widthPixels;
            int screenH = dm.heightPixels;
            int statusH = MainActivity.getStatusBarHeight(ctx);

            minW = MainActivity.dp(ctx, 110);
            maxW = Math.max(minW, Math.round(screenW * 0.92f));
            maxH = Math.max(MainActivity.dp(ctx, 110), Math.round((screenH - statusH) * 0.88f));

            // 初始尺寸：保持原比例，不超过屏幕 55% 宽 / 58% 高
            int initMaxW = Math.round(screenW * 0.55f);
            int initMaxH = Math.round((screenH - statusH) * 0.58f);
            int w = bitmap.getWidth();
            int h = bitmap.getHeight();
            float scale = Math.min(1f, Math.min((float) initMaxW / Math.max(1, w), (float) initMaxH / Math.max(1, h)));
            int targetW = Math.max(minW, Math.round(w * scale));
            int targetH = Math.max(MainActivity.dp(ctx, 64), Math.round(targetW / aspectRatio));
            if (targetH > maxH) {
                targetH = maxH;
                targetW = Math.max(minW, Math.round(targetH * aspectRatio));
            }

            root = new FrameLayout(ctx);
            int pad = MainActivity.dp(ctx, 2);
            root.setPadding(pad, pad, pad, pad);
            GradientDrawable border = new GradientDrawable();
            border.setColor(Color.parseColor("#0F172A"));
            border.setCornerRadius(MainActivity.dp(ctx, 8));
            border.setStroke(MainActivity.dp(ctx, 2), Color.parseColor("#3B82F6"));
            root.setBackground(border);
            root.setElevation(MainActivity.dp(ctx, 10));

            ImageView iv = new ImageView(ctx);
            iv.setImageBitmap(bitmap);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            root.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            // 右上角极简悬浮操作条（透明度 / 保存复制 / 关闭）
            LinearLayout miniBar = new LinearLayout(ctx);
            miniBar.setOrientation(LinearLayout.HORIZONTAL);
            miniBar.setGravity(Gravity.CENTER_VERTICAL);
            miniBar.setPadding(MainActivity.dp(ctx, 4), MainActivity.dp(ctx, 2), MainActivity.dp(ctx, 4), MainActivity.dp(ctx, 2));
            GradientDrawable barBg = new GradientDrawable();
            barBg.setColor(Color.parseColor("#CC0F172A"));
            barBg.setCornerRadius(MainActivity.dp(ctx, 8));
            miniBar.setBackground(barBg);

            TextView btnAlpha = makeMiniBtn("◐", "#E2E8F0");
            btnAlpha.setOnClickListener(v -> cycleAlpha());
            miniBar.addView(btnAlpha);

            TextView btnSave = makeMiniBtn("💾", "#93C5FD");
            btnSave.setOnClickListener(v -> saveAndCopyPin());
            miniBar.addView(btnSave);

            TextView btnClose = makeMiniBtn("✕", "#FCA5A5");
            btnClose.setOnClickListener(v -> close());
            miniBar.addView(btnClose);

            FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.gravity = Gravity.TOP | Gravity.END;
            barLp.topMargin = MainActivity.dp(ctx, 4);
            barLp.rightMargin = MainActivity.dp(ctx, 4);
            root.addView(miniBar, barLp);

            lp = new WindowManager.LayoutParams(
                    targetW + pad * 2,
                    targetH + pad * 2,
                    winType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            int offset = (activePins.size() % 5) * MainActivity.dp(ctx, 24);
            lp.x = MainActivity.clamp((screenW - lp.width) / 2 + offset, 0, Math.max(0, screenW - lp.width));
            lp.y = MainActivity.clamp(statusH + MainActivity.dp(ctx, 48) + offset, statusH, Math.max(statusH, screenH - lp.height));

            attachTouchAndWheelHandlers(iv, statusH);

            try {
                wm.addView(root, lp);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }

        private TextView makeMiniBtn(String text, String colorHex) {
            TextView tv = new TextView(ctx);
            tv.setText(text);
            tv.setTextColor(Color.parseColor(colorHex));
            tv.setTextSize(13f);
            tv.setPadding(MainActivity.dp(ctx, 6), MainActivity.dp(ctx, 2), MainActivity.dp(ctx, 6), MainActivity.dp(ctx, 2));
            return tv;
        }

        private void cycleAlpha() {
            if (closed || root == null) return;
            alphaIdx = (alphaIdx + 1) % ALPHA_LEVELS.length;
            float a = ALPHA_LEVELS[alphaIdx];
            root.setAlpha(a);
            Toast.makeText(ctx, "透明度 " + Math.round(a * 100) + "%", Toast.LENGTH_SHORT).show();
        }

        private void saveAndCopyPin() {
            if (closed || saving || bitmap == null || bitmap.isRecycled()) return;
            saving = true;
            final Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            new Thread(() -> {
                Uri uri = null;
                Exception err = null;
                try {
                    uri = RedactActivity.saveBitmapToGallery(ctx, copy);
                } catch (Exception e) {
                    err = e;
                } finally {
                    if (copy != null && !copy.isRecycled()) copy.recycle();
                }
                final Uri resUri = uri;
                final Exception finalErr = err;
                mainHandler.post(() -> {
                    saving = false;
                    if (finalErr != null || resUri == null) {
                        Toast.makeText(ctx, "❌ 保存贴图失败", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    RedactActivity.copyImageUriToClipboard(ctx, resUri);
                    Toast.makeText(ctx, "✅ 已保存并复制贴图到剪贴板", Toast.LENGTH_SHORT).show();
                });
            }).start();
        }

        private void attachTouchAndWheelHandlers(View target, final int statusH) {
            final int touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            final ScaleGestureDetector scaleDetector = new ScaleGestureDetector(ctx,
                    new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override
                        public boolean onScale(ScaleGestureDetector detector) {
                            resizeByFactor(detector.getScaleFactor(), statusH);
                            return true;
                        }
                    });
            final GestureDetector doubleTapDetector = new GestureDetector(ctx,
                    new GestureDetector.SimpleOnGestureListener() {
                        @Override
                        public boolean onDoubleTap(MotionEvent e) {
                            close();
                            return true;
                        }
                    });

            target.setOnTouchListener(new View.OnTouchListener() {
                private float downRawX, downRawY;
                private int startX, startY;
                private boolean dragging;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    if (closed || lp == null || root == null) return false;
                    scaleDetector.onTouchEvent(e);
                    doubleTapDetector.onTouchEvent(e);
                    if (scaleDetector.isInProgress() || e.getPointerCount() > 1) {
                        dragging = false;
                        return true;
                    }
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downRawX = e.getRawX();
                            downRawY = e.getRawY();
                            startX = lp.x;
                            startY = lp.y;
                            dragging = false;
                            return true;
                        case MotionEvent.ACTION_MOVE: {
                            float dx = e.getRawX() - downRawX;
                            float dy = e.getRawY() - downRawY;
                            if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                                dragging = true;
                            }
                            if (dragging) {
                                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                                int maxX = Math.max(0, dm.widthPixels - lp.width);
                                int maxY = Math.max(statusH, dm.heightPixels - lp.height);
                                lp.x = MainActivity.clamp(startX + Math.round(dx), 0, maxX);
                                lp.y = MainActivity.clamp(startY + Math.round(dy), statusH, maxY);
                                updateLayoutSafe();
                            }
                            return true;
                        }
                        default:
                            return true;
                    }
                }
            });

            // 支持鼠标滚轮缩放贴图大小
            target.setOnGenericMotionListener((v, event) -> {
                if (closed || event == null || event.getAction() != MotionEvent.ACTION_SCROLL) return false;
                float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (vScroll != 0f) {
                    resizeByFactor(vScroll > 0 ? 1.12f : 0.89f, statusH);
                    return true;
                }
                return false;
            });
        }

        private void resizeByFactor(float factor, int statusH) {
            if (closed || lp == null || root == null) return;
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int oldW = lp.width;
            int oldH = lp.height;
            int newW = MainActivity.clamp(Math.round(oldW * factor), minW, maxW);
            int newH = Math.max(MainActivity.dp(ctx, 64), Math.round(newW / aspectRatio));
            if (newH > maxH) {
                newH = maxH;
                newW = MainActivity.clamp(Math.round(newH * aspectRatio), minW, maxW);
            }
            if (newW == oldW && newH == oldH) return;
            // 以窗口中心为锚点缩放
            int cx = lp.x + oldW / 2;
            int cy = lp.y + oldH / 2;
            lp.width = newW;
            lp.height = newH;
            lp.x = MainActivity.clamp(cx - newW / 2, 0, Math.max(0, dm.widthPixels - newW));
            lp.y = MainActivity.clamp(cy - newH / 2, statusH, Math.max(statusH, dm.heightPixels - newH));
            updateLayoutSafe();
        }

        private void updateLayoutSafe() {
            try {
                if (wm != null && root != null && lp != null) {
                    wm.updateViewLayout(root, lp);
                }
            } catch (Exception ignored) {
            }
        }

        void close() {
            if (closed) return;
            closed = true;
            activePins.remove(this);
            if (wm != null && root != null) {
                try {
                    wm.removeViewImmediate(root);
                } catch (Exception ignored) {
                }
            }
            root = null;
            lp = null;
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
            bitmap = null;
        }
    }
}

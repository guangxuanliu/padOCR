package com.shuatidazi.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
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

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 仿 PixPin 屏幕贴图悬浮窗：
 * 支持多张置顶、拖拽缩放、双击或点 ▁ 折叠贴边小浮标、🔒 锁定触摸穿透（保留右上角小解锁角标与悬浮球解锁）、
 * 一键 T 转 OCR / ✎ 转标注、透明度切换、保存复制。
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
            PhraseDockManager.refreshIfVisible(null);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
    }

    public static void unlockAll() {
        Runnable task = () -> {
            for (PinWindow pw : activePins) {
                if (pw.locked) {
                    pw.setClickThroughLocked(false);
                }
            }
            PhraseDockManager.refreshIfVisible(null);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
    }

    public static boolean hasLockedPins() {
        for (PinWindow pw : activePins) {
            if (!pw.closed && pw.locked) return true;
        }
        return false;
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

        while (activePins.size() >= MAX_PINS) {
            activePins.get(0).close();
        }

        PinWindow pw = new PinWindow(themed, wm, winType, bmp);
        if (pw.show()) {
            activePins.add(pw);
            Toast.makeText(app, "📌 已贴图（双击折叠贴边 · 🔒锁定穿透 · 滚轮/双指缩放）", Toast.LENGTH_SHORT).show();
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
        private ImageView iv;
        private LinearLayout miniBar;
        private LinearLayout foldedBadge;
        private GradientDrawable rootBorder;
        private WindowManager.LayoutParams lp;

        // 触摸穿透锁定时的右上角独立小解锁角标
        private TextView unlockChip;
        private WindowManager.LayoutParams unlockLp;

        private int alphaIdx = 0;
        private final float aspectRatio;
        private int minW, maxW, maxH;
        private boolean closed = false;
        private boolean saving = false;
        private boolean transferring = false;
        private boolean folded = false;
        private boolean locked = false;

        private int savedX, savedY, savedW, savedH;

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

            minW = MainActivity.dp(ctx, 164);
            maxW = Math.max(minW, Math.round(screenW * 0.92f));
            maxH = Math.max(MainActivity.dp(ctx, 110), Math.round((screenH - statusH) * 0.88f));

            int initMaxW = Math.round(screenW * 0.55f);
            int initMaxH = Math.round((screenH - statusH) * 0.58f);
            int w = bitmap.getWidth();
            int h = bitmap.getHeight();
            float scale = Math.min(1f, Math.min((float) initMaxW / Math.max(1, w), (float) initMaxH / Math.max(1, h)));
            int targetW = Math.max(minW, Math.round(w * scale));
            int targetH = Math.max(MainActivity.dp(ctx, 72), Math.round(targetW / aspectRatio));
            if (targetH > maxH) {
                targetH = maxH;
                targetW = Math.max(minW, Math.round(targetH * aspectRatio));
            }

            root = new FrameLayout(ctx);
            int pad = MainActivity.dp(ctx, 2);
            root.setPadding(pad, pad, pad, pad);
            rootBorder = new GradientDrawable();
            rootBorder.setColor(Color.parseColor("#0F172A"));
            rootBorder.setCornerRadius(MainActivity.dp(ctx, 8));
            rootBorder.setStroke(MainActivity.dp(ctx, 2), Color.parseColor("#3B82F6"));
            root.setBackground(rootBorder);
            root.setElevation(MainActivity.dp(ctx, 10));

            iv = new ImageView(ctx);
            iv.setImageBitmap(bitmap);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            root.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            // 右上角极简悬浮操作条：T(转OCR) / ✎(转标注) / ◐(透明度) / 🔒(穿透) / ▁(贴边折叠) / 💾(保存) / ✕(关闭)
            miniBar = new LinearLayout(ctx);
            miniBar.setOrientation(LinearLayout.HORIZONTAL);
            miniBar.setGravity(Gravity.CENTER_VERTICAL);
            miniBar.setPadding(MainActivity.dp(ctx, 3), MainActivity.dp(ctx, 2), MainActivity.dp(ctx, 3), MainActivity.dp(ctx, 2));
            GradientDrawable barBg = new GradientDrawable();
            barBg.setColor(Color.parseColor("#D90F172A"));
            barBg.setCornerRadius(MainActivity.dp(ctx, 8));
            miniBar.setBackground(barBg);

            TextView btnOcr = makeMiniBtn("T", "#60A5FA", true);
            btnOcr.setOnClickListener(v -> sendPinToActivity(true));
            miniBar.addView(btnOcr);

            TextView btnEdit = makeMiniBtn("✎", "#FDE047", false);
            btnEdit.setOnClickListener(v -> sendPinToActivity(false));
            miniBar.addView(btnEdit);

            TextView btnAlpha = makeMiniBtn("◐", "#E2E8F0", false);
            btnAlpha.setOnClickListener(v -> cycleAlpha());
            miniBar.addView(btnAlpha);

            TextView btnLock = makeMiniBtn("🔒", "#FBBF24", false);
            btnLock.setOnClickListener(v -> setClickThroughLocked(true));
            miniBar.addView(btnLock);

            TextView btnFold = makeMiniBtn("▁", "#93C5FD", true);
            btnFold.setOnClickListener(v -> foldToEdge(true));
            miniBar.addView(btnFold);

            TextView btnSave = makeMiniBtn("💾", "#A5B4FC", false);
            btnSave.setOnClickListener(v -> saveAndCopyPin());
            miniBar.addView(btnSave);

            TextView btnClose = makeMiniBtn("✕", "#FCA5A5", true);
            btnClose.setOnClickListener(v -> close());
            miniBar.addView(btnClose);

            FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.gravity = Gravity.TOP | Gravity.END;
            barLp.topMargin = MainActivity.dp(ctx, 4);
            barLp.rightMargin = MainActivity.dp(ctx, 4);
            root.addView(miniBar, barLp);

            // 折叠贴边时显示的小浮标胶囊
            foldedBadge = buildFoldedBadge(statusH);
            foldedBadge.setVisibility(View.GONE);
            root.addView(foldedBadge, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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

        private LinearLayout buildFoldedBadge(final int statusH) {
            LinearLayout badge = new LinearLayout(ctx);
            badge.setOrientation(LinearLayout.HORIZONTAL);
            badge.setGravity(Gravity.CENTER_VERTICAL);
            badge.setPadding(MainActivity.dp(ctx, 9), MainActivity.dp(ctx, 6), MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 6));

            ImageView thumb = new ImageView(ctx);
            thumb.setImageBitmap(bitmap);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(MainActivity.dp(ctx, 20), MainActivity.dp(ctx, 20));
            tLp.rightMargin = MainActivity.dp(ctx, 5);
            badge.addView(thumb, tLp);

            TextView tv = new TextView(ctx);
            tv.setText("📌贴图");
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(11.5f);
            tv.setTypeface(null, Typeface.BOLD);
            badge.addView(tv);

            final int touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            badge.setOnTouchListener(new View.OnTouchListener() {
                private float downRawX, downRawY;
                private int startX, startY;
                private boolean moved;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    if (closed || !folded || lp == null) return false;
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downRawX = e.getRawX();
                            downRawY = e.getRawY();
                            startX = lp.x;
                            startY = lp.y;
                            moved = false;
                            return true;
                        case MotionEvent.ACTION_MOVE: {
                            float dx = e.getRawX() - downRawX;
                            float dy = e.getRawY() - downRawY;
                            if (!moved && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                                moved = true;
                            }
                            if (moved) {
                                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                                int bw = Math.max(root.getWidth(), MainActivity.dp(ctx, 72));
                                int bh = Math.max(root.getHeight(), MainActivity.dp(ctx, 34));
                                lp.x = MainActivity.clamp(startX + Math.round(dx), 0, Math.max(0, dm.widthPixels - bw));
                                lp.y = MainActivity.clamp(startY + Math.round(dy), statusH, Math.max(statusH, dm.heightPixels - bh));
                                updateLayoutSafe();
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            if (moved) {
                                // 松手后自动吸附到最近一侧屏幕边缘
                                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                                int bw = Math.max(root.getWidth(), MainActivity.dp(ctx, 72));
                                lp.x = (lp.x + bw / 2 < dm.widthPixels / 2) ? 0 : Math.max(0, dm.widthPixels - bw);
                                updateLayoutSafe();
                            } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                                unfoldFromEdge();
                            }
                            return true;
                        default:
                            return true;
                    }
                }
            });
            return badge;
        }

        private TextView makeMiniBtn(String text, String colorHex, boolean bold) {
            TextView tv = new TextView(ctx);
            tv.setText(text);
            tv.setTextColor(Color.parseColor(colorHex));
            tv.setTextSize(12.5f);
            if (bold) tv.setTypeface(null, Typeface.BOLD);
            tv.setPadding(MainActivity.dp(ctx, 5), MainActivity.dp(ctx, 2), MainActivity.dp(ctx, 5), MainActivity.dp(ctx, 2));
            return tv;
        }

        private void foldToEdge(boolean showTip) {
            if (closed || folded || lp == null || root == null) return;
            if (locked) setClickThroughLocked(false);
            savedX = lp.x;
            savedY = lp.y;
            savedW = lp.width;
            savedH = lp.height;
            folded = true;

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            boolean snapRight = (savedX + savedW / 2) >= (dm.widthPixels / 2);

            iv.setVisibility(View.GONE);
            miniBar.setVisibility(View.GONE);
            foldedBadge.setVisibility(View.VISIBLE);
            root.setPadding(0, 0, 0, 0);
            root.setAlpha(0.92f);
            rootBorder.setColor(Color.parseColor("#E61E293B"));
            rootBorder.setCornerRadius(MainActivity.dp(ctx, 18));
            rootBorder.setStroke(MainActivity.dp(ctx, 1), Color.parseColor("#60A5FA"));

            foldedBadge.measure(
                    View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.AT_MOST));
            int badgeW = Math.max(MainActivity.dp(ctx, 76), foldedBadge.getMeasuredWidth());
            int badgeH = Math.max(MainActivity.dp(ctx, 34), foldedBadge.getMeasuredHeight());
            int statusH = MainActivity.getStatusBarHeight(ctx);

            lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.x = snapRight ? Math.max(0, dm.widthPixels - badgeW) : 0;
            lp.y = MainActivity.clamp(savedY, statusH, Math.max(statusH, dm.heightPixels - badgeH - MainActivity.dp(ctx, 12)));
            updateLayoutSafe();
            if (showTip) {
                Toast.makeText(ctx, "📌 已贴边收起，点击浮标原位展开", Toast.LENGTH_SHORT).show();
            }
        }

        private void unfoldFromEdge() {
            if (closed || !folded || lp == null || root == null) return;
            folded = false;
            int pad = MainActivity.dp(ctx, 2);
            root.setPadding(pad, pad, pad, pad);
            root.setAlpha(ALPHA_LEVELS[alphaIdx]);
            rootBorder.setColor(Color.parseColor("#0F172A"));
            rootBorder.setCornerRadius(MainActivity.dp(ctx, 8));
            rootBorder.setStroke(MainActivity.dp(ctx, 2), Color.parseColor("#3B82F6"));

            foldedBadge.setVisibility(View.GONE);
            iv.setVisibility(View.VISIBLE);
            miniBar.setVisibility(View.VISIBLE);

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int statusH = MainActivity.getStatusBarHeight(ctx);
            lp.width = savedW;
            lp.height = savedH;
            lp.x = MainActivity.clamp(savedX, 0, Math.max(0, dm.widthPixels - lp.width));
            lp.y = MainActivity.clamp(savedY, statusH, Math.max(statusH, dm.heightPixels - lp.height));
            updateLayoutSafe();
        }

        void setClickThroughLocked(boolean enable) {
            if (closed || lp == null || root == null || folded) return;
            if (this.locked == enable) return;
            this.locked = enable;
            if (enable) {
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                miniBar.setVisibility(View.GONE);
                float curAlpha = ALPHA_LEVELS[alphaIdx];
                root.setAlpha(Math.min(curAlpha, 0.58f));
                rootBorder.setStroke(MainActivity.dp(ctx, 1), Color.parseColor("#663B82F6"));
                updateLayoutSafe();
                attachUnlockChip();
                Toast.makeText(ctx, "🔒 已开启触摸穿透，点贴图右上角 🔒 解锁", Toast.LENGTH_SHORT).show();
            } else {
                detachUnlockChip();
                lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                miniBar.setVisibility(View.VISIBLE);
                root.setAlpha(ALPHA_LEVELS[alphaIdx]);
                rootBorder.setStroke(MainActivity.dp(ctx, 2), Color.parseColor("#3B82F6"));
                updateLayoutSafe();
                Toast.makeText(ctx, "🔓 已解除贴图触摸穿透", Toast.LENGTH_SHORT).show();
            }
            PhraseDockManager.refreshIfVisible(ctx);
        }

        private void attachUnlockChip() {
            detachUnlockChip();
            if (wm == null || lp == null) return;
            TextView chip = new TextView(ctx);
            chip.setText("🔒");
            chip.setTextSize(12f);
            chip.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#CC0F172A"));
            bg.setCornerRadius(MainActivity.dp(ctx, 14));
            bg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor("#FBBF24"));
            chip.setBackground(bg);

            int size = MainActivity.dp(ctx, 28);
            final int statusH = MainActivity.getStatusBarHeight(ctx);
            WindowManager.LayoutParams clp = new WindowManager.LayoutParams(
                    size,
                    size,
                    winType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            clp.gravity = Gravity.TOP | Gravity.START;
            clp.x = Math.max(0, lp.x + lp.width - size - MainActivity.dp(ctx, 2));
            clp.y = Math.max(statusH, lp.y + MainActivity.dp(ctx, 2));

            final int touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            chip.setOnTouchListener(new View.OnTouchListener() {
                private float downRawX, downRawY;
                private int startPinX, startPinY;
                private boolean moved;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    if (closed || lp == null || unlockLp == null) return false;
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downRawX = e.getRawX();
                            downRawY = e.getRawY();
                            startPinX = lp.x;
                            startPinY = lp.y;
                            moved = false;
                            return true;
                        case MotionEvent.ACTION_MOVE: {
                            float dx = e.getRawX() - downRawX;
                            float dy = e.getRawY() - downRawY;
                            if (!moved && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                                moved = true;
                            }
                            if (moved) {
                                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                                lp.x = MainActivity.clamp(startPinX + Math.round(dx), 0, Math.max(0, dm.widthPixels - lp.width));
                                lp.y = MainActivity.clamp(startPinY + Math.round(dy), statusH, Math.max(statusH, dm.heightPixels - lp.height));
                                updateLayoutSafe();
                                syncUnlockChipPosition();
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                            if (!moved) {
                                setClickThroughLocked(false);
                            }
                            return true;
                        default:
                            return true;
                    }
                }
            });

            try {
                wm.addView(chip, clp);
                unlockChip = chip;
                unlockLp = clp;
            } catch (Throwable ignored) {
                unlockChip = null;
                unlockLp = null;
            }
        }

        private void syncUnlockChipPosition() {
            if (wm == null || unlockChip == null || unlockLp == null || lp == null) return;
            int size = MainActivity.dp(ctx, 28);
            int statusH = MainActivity.getStatusBarHeight(ctx);
            unlockLp.x = Math.max(0, lp.x + lp.width - size - MainActivity.dp(ctx, 2));
            unlockLp.y = Math.max(statusH, lp.y + MainActivity.dp(ctx, 2));
            try {
                wm.updateViewLayout(unlockChip, unlockLp);
            } catch (Throwable ignored) {
            }
        }

        private void detachUnlockChip() {
            if (wm != null && unlockChip != null) {
                try {
                    wm.removeViewImmediate(unlockChip);
                } catch (Throwable ignored) {
                }
            }
            unlockChip = null;
            unlockLp = null;
        }

        private void sendPinToActivity(final boolean directOcr) {
            if (closed || transferring || bitmap == null || bitmap.isRecycled()) return;
            transferring = true;
            final Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            new Thread(() -> {
                File outFile = null;
                try {
                    outFile = new File(ctx.getCacheDir(), "area_crop_" + System.currentTimeMillis() + ".png");
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        copy.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    }
                } catch (Throwable ignored) {
                    outFile = null;
                } finally {
                    if (copy != null && !copy.isRecycled()) copy.recycle();
                }
                final File finalFile = outFile;
                mainHandler.post(() -> {
                    transferring = false;
                    if (finalFile == null || !finalFile.exists()) {
                        Toast.makeText(ctx, "❌ 导出贴图失败", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        if (directOcr) {
                            // 转 OCR 时自动贴边收起，避免遮挡核对浮窗，同时保留贴图可随时展开对照
                            foldToEdge(false);
                            Intent intent = new Intent(ctx.getApplicationContext(), MainActivity.class);
                            intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, finalFile.getAbsolutePath());
                            intent.putExtra(MainActivity.EXTRA_DIRECT_OCR, true);
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            ctx.getApplicationContext().startActivity(intent);
                        } else {
                            Intent intent = new Intent(ctx.getApplicationContext(), RedactActivity.class);
                            intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, finalFile.getAbsolutePath());
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            ctx.getApplicationContext().startActivity(intent);
                            close();
                        }
                    } catch (Throwable t) {
                        Toast.makeText(ctx, "❌ 启动失败: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                });
            }).start();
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
                            if (!folded && !locked) {
                                resizeByFactor(detector.getScaleFactor(), statusH);
                            }
                            return true;
                        }
                    });
            final GestureDetector doubleTapDetector = new GestureDetector(ctx,
                    new GestureDetector.SimpleOnGestureListener() {
                        @Override
                        public boolean onDoubleTap(MotionEvent e) {
                            if (!folded && !locked) {
                                foldToEdge(true);
                                return true;
                            }
                            return false;
                        }
                    });

            target.setOnTouchListener(new View.OnTouchListener() {
                private float downRawX, downRawY;
                private int startX, startY;
                private boolean dragging;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    if (closed || folded || locked || lp == null || root == null) return false;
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

            target.setOnGenericMotionListener((v, event) -> {
                if (closed || folded || locked || event == null || event.getAction() != MotionEvent.ACTION_SCROLL) {
                    return false;
                }
                float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (vScroll != 0f) {
                    resizeByFactor(vScroll > 0 ? 1.12f : 0.89f, statusH);
                    return true;
                }
                return false;
            });
        }

        private void resizeByFactor(float factor, int statusH) {
            if (closed || folded || lp == null || root == null) return;
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int oldW = lp.width;
            int oldH = lp.height;
            int newW = MainActivity.clamp(Math.round(oldW * factor), minW, maxW);
            int newH = Math.max(MainActivity.dp(ctx, 72), Math.round(newW / aspectRatio));
            if (newH > maxH) {
                newH = maxH;
                newW = MainActivity.clamp(Math.round(newH * aspectRatio), minW, maxW);
            }
            if (newW == oldW && newH == oldH) return;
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
            detachUnlockChip();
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

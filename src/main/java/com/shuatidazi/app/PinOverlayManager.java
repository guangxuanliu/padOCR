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
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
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

import com.shuatidazi.app.core.AppExecutors;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 仿 PixPin / Snipaste 屏幕贴图悬浮窗：
 * - 多张同时置顶、拖拽移动、双指/滚轮缩放、透明度循环切换；
 * - 折叠贴边小浮标（暂不查看时缩到屏幕边缘，点击原位展开）；
 * - 锁定触摸穿透（Click-through，仅保留角落解锁小徽标，也可从悬浮球一键解锁）；
 * - 一键转 OCR 提字（T）、转标注编辑（✎）、保存复制（💾）、双击关闭。
 */
public final class PinOverlayManager {
    private static final int MAX_PINS = 6;
    private static final float[] ALPHA_LEVELS = {1.0f, 0.75f, 0.45f};
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final List<PinWindow> activePins = new ArrayList<>();

    private PinOverlayManager() {}

    /** 将位图置顶贴到屏幕上（方法接管 bmp 所有权，若失败会自动回收）。 */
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
            PhraseDockManager.refreshPinUnlockBar();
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

    /** 临时隐藏/恢复全部置顶贴图（如打开命名保存弹窗时避免贴图遮挡输入）。 */
    public static boolean setTemporarilyHidden(final boolean hidden) {
        final boolean hadAny = !activePins.isEmpty();
        Runnable task = () -> {
            for (PinWindow pw : new ArrayList<>(activePins)) {
                pw.setTempHidden(hidden);
            }
            if (!hidden) {
                focusTopEscapablePin();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
        return hidden && hadAny;
    }

    /** 允许贴图拖出屏幕边缘，但至少保留 peek 像素在可见区域内方便拖回。 */
    static int[] computeClampedPosition(int x, int y, int w, int h, int screenW, int screenH, int statusH, int peek) {
        int p = Math.max(1, peek);
        int effPeekX = Math.min(p, Math.max(1, w));
        int effPeekY = Math.min(p, Math.max(1, h));
        int minX = -w + effPeekX;
        int maxX = screenW - effPeekX;
        if (minX > maxX) {
            minX = 0;
            maxX = Math.max(0, screenW - w);
        }
        int minY = statusH - h + effPeekY;
        int maxY = screenH - effPeekY;
        if (minY > maxY) {
            minY = statusH;
            maxY = Math.max(statusH, screenH - h);
        }
        return new int[]{
                Math.max(minX, Math.min(maxX, x)),
                Math.max(minY, Math.min(maxY, y))
        };
    }

    public static boolean hasEscapablePin() {
        for (int i = activePins.size() - 1; i >= 0; i--) {
            PinWindow pw = activePins.get(i);
            if (!pw.closed && !pw.folded && !pw.locked && !pw.tempHidden) return true;
        }
        return false;
    }

    /** 供无障碍服务调用：关闭最顶层可关闭（未折叠、未穿透锁定、未临时隐藏）的贴图。 */
    public static boolean handleEscape() {
        for (int i = activePins.size() - 1; i >= 0; i--) {
            PinWindow pw = activePins.get(i);
            if (!pw.closed && !pw.folded && !pw.locked && !pw.tempHidden) {
                pw.close();
                return true;
            }
        }
        return false;
    }

    public static String debugState() {
        return "count=" + activePins.size() + ", escapable=" + hasEscapablePin();
    }

    private static void releaseFocusAll(PinWindow except) {
        for (PinWindow pw : activePins) {
            if (pw != except && !pw.closed) {
                pw.setFocusable(false);
            }
        }
    }

    private static void promoteToTop(PinWindow pw) {
        if (pw == null || pw.closed) return;
        int idx = activePins.indexOf(pw);
        if (idx >= 0 && idx < activePins.size() - 1) {
            activePins.remove(idx);
            activePins.add(pw);
        }
        releaseFocusAll(pw);
    }

    private static void focusTopEscapablePin() {
        for (int i = activePins.size() - 1; i >= 0; i--) {
            PinWindow pw = activePins.get(i);
            if (!pw.closed && !pw.folded && !pw.locked && !pw.tempHidden) {
                releaseFocusAll(pw);
                pw.setFocusable(true);
                if (pw.root != null) {
                    pw.root.requestFocus();
                }
                return;
            }
        }
    }

    public static boolean hasLockedPins() {
        for (PinWindow pw : activePins) {
            if (!pw.closed && pw.locked) return true;
        }
        return false;
    }

    public static void unlockAll() {
        Runnable task = () -> {
            int unlocked = 0;
            for (PinWindow pw : new ArrayList<>(activePins)) {
                if (!pw.closed && pw.locked) {
                    pw.setClickThroughLocked(false);
                    unlocked++;
                }
            }
            PhraseDockManager.refreshPinUnlockBar();
            if (unlocked > 0 && !activePins.isEmpty()) {
                Toast.makeText(activePins.get(0).ctx, "🔓 已解锁全部穿透贴图", Toast.LENGTH_SHORT).show();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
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
        Context themed = UiKit.themedOverlayContext(app);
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

        releaseFocusAll(null);
        PinWindow pw = new PinWindow(themed, wm, winType, bmp);
        if (pw.show()) {
            activePins.add(pw);
            Toast.makeText(app, "📌 已贴图置顶（支持折叠贴边 · 穿透锁定 · 转OCR/编辑）", Toast.LENGTH_SHORT).show();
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
        private ImageView imageView;
        private LinearLayout miniBar;
        private TextView foldedBadge;
        private WindowManager.LayoutParams lp;
        private GradientDrawable borderBg;

        // 穿透锁定时的角落独立解锁小窗
        private TextView unlockBadgeView;
        private WindowManager.LayoutParams unlockLp;

        private int alphaIdx = 0;
        private float aspectRatio;
        private int minW, maxW, maxH;
        private int statusH;
        private boolean closed = false;
        private boolean busy = false;
        private boolean folded = false;
        private boolean locked = false;
        private boolean tempHidden = false;

        // 折叠前记忆的原始位置与尺寸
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
            statusH = MainActivity.getStatusBarHeight(ctx);

            minW = MainActivity.dp(ctx, 155);
            maxW = Math.max(minW, Math.round(screenW * 0.92f));
            maxH = Math.max(MainActivity.dp(ctx, 110), Math.round((screenH - statusH) * 0.88f));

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

            root = new FrameLayout(ctx) {
                private int consumedKeyCode = 0;
                private Object backInvokedCallback = null;

                @Override
                public boolean dispatchKeyEventPreIme(KeyEvent event) {
                    if (handleWindowEscapeKey(event)) return true;
                    return super.dispatchKeyEventPreIme(event);
                }

                @Override
                public boolean dispatchKeyEvent(KeyEvent event) {
                    if (handleWindowEscapeKey(event)) return true;
                    return super.dispatchKeyEvent(event);
                }

                @Override
                public boolean dispatchTouchEvent(MotionEvent ev) {
                    if (ev != null && ev.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                        setFocusable(false);
                    } else if (ev != null && !closed && !folded && !locked && !tempHidden) {
                        int act = ev.getActionMasked();
                        if (act == MotionEvent.ACTION_DOWN) {
                            promoteToTop(PinWindow.this);
                        } else if (act == MotionEvent.ACTION_UP && !isFocusable()) {
                            post(() -> {
                                if (!closed && !folded && !locked && !tempHidden && !busy && !isFocusable()) {
                                    setFocusable(true);
                                    requestFocus();
                                }
                            });
                        }
                    }
                    return super.dispatchTouchEvent(ev);
                }

                @Override
                protected void onAttachedToWindow() {
                    super.onAttachedToWindow();
                    if (!closed && !folded && !locked && !tempHidden && isFocusable()) {
                        requestFocus();
                        post(() -> {
                            if (!closed && !folded && !locked && !tempHidden && isFocusable()) {
                                requestFocus();
                            }
                        });
                    }
                    if (Build.VERSION.SDK_INT >= 33) {
                        backInvokedCallback = Api33BackCompat.register(this, PinWindow.this::handleBackInvoked);
                    }
                }

                @Override
                protected void onDetachedFromWindow() {
                    if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
                        Api33BackCompat.unregister(this, backInvokedCallback);
                        backInvokedCallback = null;
                    }
                    super.onDetachedFromWindow();
                }

                @Override
                protected void onConfigurationChanged(android.content.res.Configuration newConfig) {
                    super.onConfigurationChanged(newConfig);
                    post(PinWindow.this::onPinConfigChanged);
                }

                private boolean handleWindowEscapeKey(KeyEvent event) {
                    if (event == null || closed || folded || locked || tempHidden) return false;
                    int kc = event.getKeyCode();
                    if (kc != KeyEvent.KEYCODE_ESCAPE && kc != KeyEvent.KEYCODE_BACK) return false;
                    int act = event.getAction();
                    if (act == KeyEvent.ACTION_DOWN) {
                        if (event.getRepeatCount() == 0) {
                            consumedKeyCode = kc;
                            close();
                        }
                        return true;
                    }
                    if (act == KeyEvent.ACTION_UP) {
                        if (consumedKeyCode == kc) {
                            consumedKeyCode = 0;
                        } else {
                            close();
                        }
                        return true;
                    }
                    return true;
                }
            };
            root.setFocusable(true);
            root.setFocusableInTouchMode(true);
            int pad = MainActivity.dp(ctx, 2);
            root.setPadding(pad, pad, pad, pad);
            borderBg = new GradientDrawable();
            borderBg.setColor(Color.parseColor("#0F172A"));
            borderBg.setCornerRadius(MainActivity.dp(ctx, 8));
            borderBg.setStroke(MainActivity.dp(ctx, 2), Color.parseColor("#3B82F6"));
            root.setBackground(borderBg);
            root.setElevation(MainActivity.dp(ctx, 10));

            imageView = new ImageView(ctx);
            imageView.setImageBitmap(bitmap);
            imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            root.addView(imageView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            // 折叠态贴边小图钉浮标（默认隐藏）
            foldedBadge = new TextView(ctx);
            foldedBadge.setText("📌 展开");
            foldedBadge.setTextColor(Color.WHITE);
            foldedBadge.setTextSize(12f);
            foldedBadge.setTypeface(null, Typeface.BOLD);
            foldedBadge.setGravity(Gravity.CENTER);
            foldedBadge.setPadding(MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 7), MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 7));
            GradientDrawable foldBg = new GradientDrawable();
            foldBg.setColor(Color.parseColor("#E61E293B"));
            foldBg.setCornerRadius(MainActivity.dp(ctx, 18));
            foldBg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor("#60A5FA"));
            foldedBadge.setBackground(foldBg);
            foldedBadge.setVisibility(View.GONE);
            root.addView(foldedBadge, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            attachFoldedTouchHandler();

            // 右上角极简悬浮操作条：转 OCR / 转标注 / 折叠贴边 / 穿透锁定 / 透明度 / 保存 / 关闭
            miniBar = new LinearLayout(ctx);
            miniBar.setOrientation(LinearLayout.HORIZONTAL);
            miniBar.setGravity(Gravity.CENTER_VERTICAL);
            miniBar.setPadding(MainActivity.dp(ctx, 3), MainActivity.dp(ctx, 2), MainActivity.dp(ctx, 3), MainActivity.dp(ctx, 2));
            GradientDrawable barBg = new GradientDrawable();
            barBg.setColor(Color.parseColor("#D90F172A"));
            barBg.setCornerRadius(MainActivity.dp(ctx, 8));
            miniBar.setBackground(barBg);

            TextView btnOcr = makeMiniBtn("T", "#60A5FA", true, "文字提取");
            btnOcr.setOnClickListener(v -> sendPinToActivity(true));
            miniBar.addView(btnOcr);

            TextView btnEdit = makeMiniBtn("✎", "#6EE7B7", true, "图片处理");
            btnEdit.setOnClickListener(v -> sendPinToActivity(false));
            miniBar.addView(btnEdit);

            TextView btnFold = makeMiniBtn("⊟", "#FDE68A", false, "折叠贴边");
            btnFold.setOnClickListener(v -> foldToEdge());
            miniBar.addView(btnFold);

            TextView btnLock = makeMiniBtn("🔓", "#CBD5E1", false, "穿透锁定");
            btnLock.setOnClickListener(v -> setClickThroughLocked(true));
            miniBar.addView(btnLock);

            TextView btnAlpha = makeMiniBtn("◐", "#E2E8F0", false, "切换透明度");
            btnAlpha.setOnClickListener(v -> cycleAlpha());
            miniBar.addView(btnAlpha);

            TextView btnSaveAs = makeMiniBtn("名", "#FBBF24", true, "命名保存");
            btnSaveAs.setOnClickListener(v -> saveAsPin());
            miniBar.addView(btnSaveAs);

            TextView btnSave = makeMiniBtn("💾", "#93C5FD", false, "保存并复制");
            btnSave.setOnClickListener(v -> saveAndCopyPin());
            miniBar.addView(btnSave);

            TextView btnClose = makeMiniBtn("✕", "#FCA5A5", true, "关闭贴图");
            btnClose.setOnClickListener(v -> close());
            miniBar.addView(btnClose);

            // 双击角标栏同样折叠贴边
            final GestureDetector barDoubleTap = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    foldToEdge();
                    return true;
                }
            });
            miniBar.setOnTouchListener((v, ev) -> {
                barDoubleTap.onTouchEvent(ev);
                return false;
            });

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
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
            int offset = (activePins.size() % 5) * MainActivity.dp(ctx, 24);
            lp.x = MainActivity.clamp((screenW - lp.width) / 2 + offset, 0, Math.max(0, screenW - lp.width));
            lp.y = MainActivity.clamp(statusH + MainActivity.dp(ctx, 48) + offset, statusH, Math.max(statusH, screenH - lp.height));

            attachTouchAndWheelHandlers(imageView, statusH);

            try {
                wm.addView(root, lp);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }

        private TextView makeMiniBtn(String text, String colorHex, boolean bold, String tooltip) {
            TextView tv = new TextView(ctx);
            tv.setText(text);
            tv.setTextColor(Color.parseColor(colorHex));
            tv.setTextSize(12.5f);
            if (bold) tv.setTypeface(null, Typeface.BOLD);
            tv.setPadding(MainActivity.dp(ctx, 5), MainActivity.dp(ctx, 2), MainActivity.dp(ctx, 5), MainActivity.dp(ctx, 2));
            if (tooltip != null) {
                tv.setContentDescription(tooltip);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    tv.setTooltipText(tooltip);
                }
            }
            return tv;
        }

        private void setFocusable(boolean focusable) {
            if (lp == null) return;
            boolean cur = (lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
            if (cur == focusable) return;
            if (focusable) {
                lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            } else {
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            }
            updateLayoutSafe();
        }

        private boolean isFocusable() {
            return lp != null && (lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
        }

        private void handleBackInvoked() {
            if (!closed && !folded && !locked && !tempHidden) {
                close();
            }
        }

        private void setTempHidden(boolean hide) {
            if (closed || root == null || lp == null || tempHidden == hide) return;
            tempHidden = hide;
            if (hide) {
                root.setVisibility(View.GONE);
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                updateLayoutSafe();
                if (unlockBadgeView != null && unlockLp != null) {
                    unlockBadgeView.setVisibility(View.GONE);
                    unlockLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                    try {
                        wm.updateViewLayout(unlockBadgeView, unlockLp);
                    } catch (Exception ignored) {
                    }
                }
            } else {
                root.setVisibility(View.VISIBLE);
                if (!locked) {
                    lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                }
                updateLayoutSafe();
                if (unlockBadgeView != null && unlockLp != null) {
                    unlockBadgeView.setVisibility(View.VISIBLE);
                    unlockLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                    try {
                        wm.updateViewLayout(unlockBadgeView, unlockLp);
                    } catch (Exception ignored) {
                    }
                }
            }
        }

        private void foldToEdge() {
            if (closed || folded || locked || lp == null || root == null) return;
            folded = true;
            setFocusable(false);
            savedX = lp.x;
            savedY = lp.y;
            savedW = lp.width;
            savedH = lp.height;

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            boolean snapRight = (savedX + savedW / 2) > (dm.widthPixels / 2);

            imageView.setVisibility(View.GONE);
            miniBar.setVisibility(View.GONE);
            foldedBadge.setVisibility(View.VISIBLE);
            root.setPadding(0, 0, 0, 0);
            root.setBackground(null);
            root.setAlpha(0.90f);

            int badgeW = MainActivity.dp(ctx, 72);
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.x = snapRight ? Math.max(0, dm.widthPixels - badgeW - MainActivity.dp(ctx, 4)) : MainActivity.dp(ctx, 4);
            lp.y = MainActivity.clamp(savedY, statusH, Math.max(statusH, dm.heightPixels - MainActivity.dp(ctx, 52)));
            updateLayoutSafe();
        }

        private void expandFromEdge() {
            if (closed || !folded || lp == null || root == null) return;
            folded = false;
            int pad = MainActivity.dp(ctx, 2);
            root.setPadding(pad, pad, pad, pad);
            root.setBackground(borderBg);
            root.setAlpha(ALPHA_LEVELS[alphaIdx]);
            foldedBadge.setVisibility(View.GONE);
            imageView.setVisibility(View.VISIBLE);
            miniBar.setVisibility(View.VISIBLE);

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            lp.width = savedW;
            lp.height = savedH;
            int[] clamped = computeClampedPosition(
                    savedX, savedY, savedW, savedH,
                    dm.widthPixels, dm.heightPixels, statusH, MainActivity.dp(ctx, 44));
            lp.x = clamped[0];
            lp.y = clamped[1];
            updateLayoutSafe();
            promoteToTop(this);
            setFocusable(true);
            root.requestFocus();
        }

        private void attachFoldedTouchHandler() {
            final int touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            foldedBadge.setOnTouchListener(new View.OnTouchListener() {
                private float downRawX, downRawY;
                private int startX, startY;
                private boolean dragging;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    if (closed || !folded || lp == null) return false;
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
                                int w = Math.max(v.getWidth(), MainActivity.dp(ctx, 68));
                                int h = Math.max(v.getHeight(), MainActivity.dp(ctx, 36));
                                lp.x = MainActivity.clamp(startX + Math.round(dx), 0, Math.max(0, dm.widthPixels - w));
                                lp.y = MainActivity.clamp(startY + Math.round(dy), statusH, Math.max(statusH, dm.heightPixels - h));
                                updateLayoutSafe();
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                            if (!dragging) {
                                expandFromEdge();
                            } else {
                                // 松手自动贴近最近左右边缘
                                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                                int w = Math.max(v.getWidth(), MainActivity.dp(ctx, 68));
                                boolean right = (lp.x + w / 2) > (dm.widthPixels / 2);
                                lp.x = right ? Math.max(0, dm.widthPixels - w - MainActivity.dp(ctx, 4)) : MainActivity.dp(ctx, 4);
                                updateLayoutSafe();
                            }
                            return true;
                        default:
                            return true;
                    }
                }
            });
        }

        private void setClickThroughLocked(boolean enable) {
            if (closed || lp == null || root == null) return;
            if (folded) expandFromEdge();
            locked = enable;
            if (enable) {
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                miniBar.setVisibility(View.GONE);
                root.setAlpha(Math.min(ALPHA_LEVELS[alphaIdx], 0.58f));
                borderBg.setStroke(MainActivity.dp(ctx, 2), Color.parseColor("#14B8A6"));
                updateLayoutSafe();
                showUnlockCornerBadge();
                Toast.makeText(ctx, "🔒 已开启穿透锁定（可操作下方 App，点右上角 🔒 或悬浮球解锁）", Toast.LENGTH_SHORT).show();
            } else {
                lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                miniBar.setVisibility(View.VISIBLE);
                root.setAlpha(ALPHA_LEVELS[alphaIdx]);
                borderBg.setStroke(MainActivity.dp(ctx, 2), Color.parseColor("#3B82F6"));
                removeUnlockCornerBadge();
                updateLayoutSafe();
                promoteToTop(this);
                setFocusable(true);
                root.requestFocus();
            }
            PhraseDockManager.refreshPinUnlockBar();
        }

        private void showUnlockCornerBadge() {
            removeUnlockCornerBadge();
            if (closed || lp == null) return;
            TextView badge = new TextView(ctx);
            badge.setText("🔒 解锁");
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(11f);
            badge.setTypeface(null, Typeface.BOLD);
            badge.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 4), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 4));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#D90F766E"));
            bg.setCornerRadius(MainActivity.dp(ctx, 12));
            bg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor("#5EEAD4"));
            badge.setBackground(bg);
            badge.setElevation(MainActivity.dp(ctx, 12));

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int estW = MainActivity.dp(ctx, 64);
            final WindowManager.LayoutParams ulp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    winType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            ulp.gravity = Gravity.TOP | Gravity.START;
            ulp.x = MainActivity.clamp(lp.x + lp.width - estW - MainActivity.dp(ctx, 4), 0, Math.max(0, dm.widthPixels - estW));
            ulp.y = MainActivity.clamp(lp.y + MainActivity.dp(ctx, 4), statusH, Math.max(statusH, dm.heightPixels - MainActivity.dp(ctx, 36)));

            // 轻点解锁，拖动可移开避免挡住下方按钮
            final int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            badge.setOnTouchListener(new View.OnTouchListener() {
                private float downRawX, downRawY;
                private int startX, startY;
                private boolean dragging;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downRawX = e.getRawX();
                            downRawY = e.getRawY();
                            startX = ulp.x;
                            startY = ulp.y;
                            dragging = false;
                            return true;
                        case MotionEvent.ACTION_MOVE: {
                            float dx = e.getRawX() - downRawX;
                            float dy = e.getRawY() - downRawY;
                            if (!dragging && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                                dragging = true;
                            }
                            if (dragging) {
                                DisplayMetrics curDm = ctx.getResources().getDisplayMetrics();
                                int bw = Math.max(v.getWidth(), MainActivity.dp(ctx, 60));
                                int bh = Math.max(v.getHeight(), MainActivity.dp(ctx, 28));
                                ulp.x = MainActivity.clamp(startX + Math.round(dx), 0, Math.max(0, curDm.widthPixels - bw));
                                ulp.y = MainActivity.clamp(startY + Math.round(dy), statusH, Math.max(statusH, curDm.heightPixels - bh));
                                try {
                                    wm.updateViewLayout(badge, ulp);
                                } catch (Throwable ignored) {
                                }
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                            if (!dragging) {
                                setClickThroughLocked(false);
                            }
                            return true;
                        default:
                            return true;
                    }
                }
            });
            try {
                wm.addView(badge, ulp);
                unlockBadgeView = badge;
                unlockLp = ulp;
            } catch (Throwable ignored) {
                unlockBadgeView = null;
                unlockLp = null;
            }
        }

        private void removeUnlockCornerBadge() {
            if (unlockBadgeView != null && wm != null) {
                try {
                    wm.removeViewImmediate(unlockBadgeView);
                } catch (Throwable ignored) {
                }
            }
            unlockBadgeView = null;
            unlockLp = null;
        }

        /** 将贴图送往 OCR 提字（toOcr=true）或图片处理标注页（toOcr=false）。 */
        private void sendPinToActivity(final boolean toOcr) {
            if (closed || busy || bitmap == null || bitmap.isRecycled()) return;
            busy = true;
            final Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            AppExecutors.runIo(() -> {
                File outFile = null;
                Exception err = null;
                try {
                    outFile = new File(ctx.getCacheDir(), "area_crop_pin_" + System.currentTimeMillis() + ".png");
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        if (!copy.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                            throw new Exception("写入临时图片失败");
                        }
                        fos.flush();
                    }
                } catch (Exception e) {
                    err = e;
                    if (outFile != null && outFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        outFile.delete();
                    }
                    outFile = null;
                } finally {
                    if (copy != null && !copy.isRecycled()) copy.recycle();
                }
                final File readyFile = outFile;
                final Exception finalErr = err;
                mainHandler.post(() -> {
                    busy = false;
                    if (finalErr != null || readyFile == null) {
                        Toast.makeText(ctx, "❌ 导出贴图失败", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        setFocusable(false);
                        Intent intent = new Intent(ctx.getApplicationContext(),
                                toOcr ? MainActivity.class : RedactActivity.class);
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, readyFile.getAbsolutePath());
                        if (toOcr) {
                            intent.putExtra(MainActivity.EXTRA_DIRECT_OCR, true);
                        }
                        ctx.getApplicationContext().startActivity(intent);
                    } catch (Throwable t) {
                        Toast.makeText(ctx, "❌ 启动失败: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                });
            });
        }

        private void cycleAlpha() {
            if (closed || root == null) return;
            alphaIdx = (alphaIdx + 1) % ALPHA_LEVELS.length;
            float a = ALPHA_LEVELS[alphaIdx];
            root.setAlpha(a);
            Toast.makeText(ctx, "透明度 " + Math.round(a * 100) + "%", Toast.LENGTH_SHORT).show();
        }

        private void saveAsPin() {
            if (closed || busy || bitmap == null || bitmap.isRecycled()) return;
            Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (copy == null) {
                Toast.makeText(ctx, "❌ 读取贴图失败", Toast.LENGTH_SHORT).show();
                return;
            }
            setFocusable(false);
            SaveAsActivity.launch(ctx, copy);
        }

        private void saveAndCopyPin() {
            if (closed || busy || bitmap == null || bitmap.isRecycled()) return;
            busy = true;
            final Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            AppExecutors.runIo(() -> {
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
                    busy = false;
                    if (finalErr != null || resUri == null) {
                        Toast.makeText(ctx, "❌ 保存贴图失败", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    RedactActivity.copyImageUriToClipboard(ctx, resUri);
                    Toast.makeText(ctx, "✅ 已保存并复制贴图到剪贴板", Toast.LENGTH_SHORT).show();
                });
            });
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
                                int[] clamped = computeClampedPosition(
                                        startX + Math.round(dx), startY + Math.round(dy),
                                        lp.width, lp.height,
                                        dm.widthPixels, dm.heightPixels, statusH, MainActivity.dp(ctx, 44));
                                lp.x = clamped[0];
                                lp.y = clamped[1];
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
                if (closed || folded || locked || event == null || event.getAction() != MotionEvent.ACTION_SCROLL) return false;
                float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (vScroll != 0f) {
                    resizeByFactor(vScroll > 0 ? 1.12f : 0.89f, statusH);
                    return true;
                }
                return false;
            });
        }

        private void resizeByFactor(float factor, int statusH) {
            if (closed || folded || locked || lp == null || root == null) return;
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
            int cx = lp.x + oldW / 2;
            int cy = lp.y + oldH / 2;
            lp.width = newW;
            lp.height = newH;
            int[] clamped = computeClampedPosition(
                    cx - newW / 2, cy - newH / 2,
                    newW, newH,
                    dm.widthPixels, dm.heightPixels, statusH, MainActivity.dp(ctx, 44));
            lp.x = clamped[0];
            lp.y = clamped[1];
            updateLayoutSafe();
        }

        private void onPinConfigChanged() {
            if (closed || root == null || lp == null) return;
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int screenW = dm.widthPixels;
            int screenH = dm.heightPixels;
            if (screenW <= 0 || screenH <= 0) return;
            statusH = MainActivity.getStatusBarHeight(ctx);
            minW = MainActivity.dp(ctx, 155);
            maxW = Math.max(minW, Math.round(screenW * 0.92f));
            maxH = Math.max(MainActivity.dp(ctx, 110), Math.round((screenH - statusH) * 0.88f));
            int peek = MainActivity.dp(ctx, 44);

            if (savedW > 0 && savedH > 0) {
                int sw = MainActivity.clamp(savedW, minW, maxW);
                int sh = Math.max(MainActivity.dp(ctx, 64), Math.round(sw / aspectRatio));
                if (sh > maxH) {
                    sh = maxH;
                    sw = MainActivity.clamp(Math.round(sh * aspectRatio), minW, maxW);
                }
                savedW = sw;
                savedH = sh;
                int[] savedClamped = computeClampedPosition(savedX, savedY, savedW, savedH, screenW, screenH, statusH, peek);
                savedX = savedClamped[0];
                savedY = savedClamped[1];
            }

            if (folded) {
                int badgeW = Math.max(foldedBadge != null ? foldedBadge.getWidth() : 0, MainActivity.dp(ctx, 72));
                boolean snapRight = lp.x > screenW / 3;
                lp.x = snapRight ? Math.max(0, screenW - badgeW - MainActivity.dp(ctx, 4)) : MainActivity.dp(ctx, 4);
                lp.y = MainActivity.clamp(lp.y, statusH, Math.max(statusH, screenH - MainActivity.dp(ctx, 52)));
                updateLayoutSafe();
                return;
            }

            int nw = MainActivity.clamp(lp.width, minW, maxW);
            int nh = Math.max(MainActivity.dp(ctx, 64), Math.round(nw / aspectRatio));
            if (nh > maxH) {
                nh = maxH;
                nw = MainActivity.clamp(Math.round(nh * aspectRatio), minW, maxW);
            }
            lp.width = nw;
            lp.height = nh;
            int[] clamped = computeClampedPosition(lp.x, lp.y, nw, nh, screenW, screenH, statusH, peek);
            lp.x = clamped[0];
            lp.y = clamped[1];
            updateLayoutSafe();

            if (locked && unlockBadgeView != null && unlockLp != null && wm != null) {
                int bw = Math.max(unlockBadgeView.getWidth(), MainActivity.dp(ctx, 64));
                int bh = Math.max(unlockBadgeView.getHeight(), MainActivity.dp(ctx, 28));
                unlockLp.x = MainActivity.clamp(unlockLp.x, 0, Math.max(0, screenW - bw));
                unlockLp.y = MainActivity.clamp(unlockLp.y, statusH, Math.max(statusH, screenH - bh));
                try {
                    wm.updateViewLayout(unlockBadgeView, unlockLp);
                } catch (Throwable ignored) {
                }
            }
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
            boolean wasFocused = isFocusable();
            setFocusable(false);
            closed = true;
            activePins.remove(this);
            removeUnlockCornerBadge();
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
            PhraseDockManager.refreshPinUnlockBar();
            if (wasFocused) {
                focusTopEscapablePin();
            }
        }
    }

    /** Android 13+ (API 33+) 预测返回/系统返回回调，防止 focusable 贴图浮窗上的返回/Esc 被系统吞掉或透传。 */
    @android.annotation.TargetApi(33)
    private static final class Api33BackCompat {
        static Object register(View view, final Runnable onBack) {
            try {
                android.window.OnBackInvokedDispatcher dispatcher = view.findOnBackInvokedDispatcher();
                if (dispatcher == null) return null;
                android.window.OnBackInvokedCallback cb = onBack::run;
                dispatcher.registerOnBackInvokedCallback(
                        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
                return cb;
            } catch (Throwable ignored) {
                return null;
            }
        }

        static void unregister(View view, Object token) {
            try {
                android.window.OnBackInvokedDispatcher dispatcher = view.findOnBackInvokedDispatcher();
                if (dispatcher != null && token instanceof android.window.OnBackInvokedCallback) {
                    dispatcher.unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) token);
                }
            } catch (Throwable ignored) {
            }
        }
    }
}

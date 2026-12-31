package com.shuatidazi.app.verify;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import com.shuatidazi.app.OcrRouter;
import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.core.AppPrefs;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.model.EncodedImage;

/**
 * 核对浮窗宿主：自动在系统悬浮窗（WindowManager）与 Activity 内嵌浮窗之间透明切换，并持久化窗口几何尺寸。
 */
public final class VerifyWindowHost {
    private static View activeOverlayView;
    private static WindowManager activeOverlayWm;
    private static VerifyOverlayController activeController;

    private VerifyWindowHost() {}

    public interface FloatingController {
        int getX();
        int getY();
        int getWidth();
        int getHeight();
        void update(int x, int y, int width, int height);
        void saveBounds();
        void setFocusable(boolean focusable);
        boolean isFocusable();
        void dismiss();
    }

    public static void show(
            final Activity hostActivity,
            String initialText,
            OcrRouter.Route usedRoute,
            final EncodedImage cachedImage,
            final OcrRouter.Config cfg) {

        UiUtils.copyText(hostActivity, initialText, null);

        DisplayMetrics dm = hostActivity.getResources().getDisplayMetrics();
        final int screenW = dm.widthPixels;
        final int screenH = dm.heightPixels;
        final int statusBarH = UiUtils.getStatusBarHeight(hostActivity);
        final boolean isLand = screenW > screenH;
        final String prefix = isLand ? "float_l_" : "float_p_";

        int defW = isLand ? Math.round(screenW * 0.70f) : Math.round(screenW * 0.94f);
        defW = UiUtils.clamp(defW, UiUtils.dp(hostActivity, 330), screenW - UiUtils.dp(hostActivity, 16));
        int defH = Math.round(screenH * 0.52f);
        defH = UiUtils.clamp(defH, UiUtils.dp(hostActivity, 310), screenH - statusBarH - UiUtils.dp(hostActivity, 36));
        int defX = Math.max(0, (screenW - defW) / 2);
        int defY = UiUtils.clamp(
                screenH - defH - UiUtils.dp(hostActivity, 28),
                statusBarH + UiUtils.dp(hostActivity, 8),
                Math.max(statusBarH, screenH - UiUtils.dp(hostActivity, 100)));

        SharedPreferences sp = AppPrefs.get(hostActivity);
        int savedW = sp.getInt(prefix + "w", -1);
        int savedH = sp.getInt(prefix + "h", -1);
        int initW = (savedW > 0) ? UiUtils.clamp(savedW, UiUtils.dp(hostActivity, 260), screenW - UiUtils.dp(hostActivity, 12)) : defW;
        int initH = (savedH > 0) ? UiUtils.clamp(savedH, UiUtils.dp(hostActivity, 240), screenH - statusBarH - UiUtils.dp(hostActivity, 16)) : defH;
        int initX = (savedW > 0)
                ? UiUtils.clamp(sp.getInt(prefix + "x", defX), -initW / 3, screenW - UiUtils.dp(hostActivity, 100))
                : defX;
        int initY = (savedH > 0)
                ? UiUtils.clamp(sp.getInt(prefix + "y", defY), statusBarH, screenH - UiUtils.dp(hostActivity, 120))
                : defY;

        if (Settings.canDrawOverlays(hostActivity)) {
            removeActiveOverlay();
            final Context appCtx = UiKit.themedOverlayContext(hostActivity);
            final WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);

            int overlayType = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    initW,
                    initH,
                    overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = initX;
            lp.y = initY;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;

            final View[] holder = new View[1];
            FloatingController controller = new FloatingController() {
                @Override public int getX() { return lp.x; }
                @Override public int getY() { return lp.y; }
                @Override public int getWidth() { return lp.width; }
                @Override public int getHeight() { return lp.height; }

                @Override
                public void update(int x, int y, int width, int height) {
                    lp.x = x;
                    lp.y = y;
                    lp.width = width;
                    lp.height = height;
                    if (holder[0] != null) {
                        try {
                            wm.updateViewLayout(holder[0], lp);
                        } catch (Exception ignored) {
                        }
                    }
                }

                @Override
                public void saveBounds() {
                    if (lp.width <= 0 || lp.height <= 0) return;
                    DisplayMetrics curDm = appCtx.getResources().getDisplayMetrics();
                    String curPrefix = (curDm.widthPixels > curDm.heightPixels) ? "float_l_" : "float_p_";
                    AppPrefs.get(appCtx).edit()
                            .putInt(curPrefix + "x", lp.x)
                            .putInt(curPrefix + "y", lp.y)
                            .putInt(curPrefix + "w", lp.width)
                            .putInt(curPrefix + "h", lp.height)
                            .apply();
                }

                @Override
                public void setFocusable(boolean focusable) {
                    boolean cur = (lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
                    if (cur == focusable) return;
                    if (focusable) {
                        lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                    } else {
                        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                    }
                    if (holder[0] != null) {
                        try {
                            wm.updateViewLayout(holder[0], lp);
                        } catch (Exception ignored) {
                        }
                    }
                }

                @Override
                public boolean isFocusable() {
                    return (lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
                }

                @Override
                public void dismiss() {
                    removeActiveOverlay();
                }
            };

            VerifyOverlayController cardCtrl = new VerifyOverlayController(
                    appCtx, initialText, usedRoute, cachedImage, cfg, screenW, screenH, statusBarH, controller);
            View card = cardCtrl.buildView();
            holder[0] = card;
            wm.addView(card, lp);
            activeOverlayView = card;
            activeOverlayWm = wm;
            activeController = cardCtrl;
            hostActivity.finish();
        } else {
            hostActivity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            hostActivity.getWindow().setBackgroundDrawableResource(android.R.color.transparent);

            final FrameLayout root = new FrameLayout(hostActivity);
            root.setBackgroundColor(Color.TRANSPARENT);
            root.setClipChildren(false);
            root.setClipToPadding(false);

            final FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(initW, initH);
            flp.gravity = Gravity.TOP | Gravity.START;
            flp.leftMargin = initX;
            flp.topMargin = initY;

            final View[] holder = new View[1];
            final Context prefsCtx = hostActivity.getApplicationContext();
            FloatingController controller = new FloatingController() {
                @Override public int getX() { return flp.leftMargin; }
                @Override public int getY() { return flp.topMargin; }
                @Override public int getWidth() { return flp.width; }
                @Override public int getHeight() { return flp.height; }

                @Override
                public void update(int x, int y, int width, int height) {
                    flp.leftMargin = x;
                    flp.topMargin = y;
                    flp.width = width;
                    flp.height = height;
                    if (holder[0] != null) {
                        holder[0].setLayoutParams(flp);
                    }
                }

                @Override
                public void saveBounds() {
                    if (flp.width <= 0 || flp.height <= 0) return;
                    DisplayMetrics curDm = prefsCtx.getResources().getDisplayMetrics();
                    String curPrefix = (curDm.widthPixels > curDm.heightPixels) ? "float_l_" : "float_p_";
                    AppPrefs.get(prefsCtx).edit()
                            .putInt(curPrefix + "x", flp.leftMargin)
                            .putInt(curPrefix + "y", flp.topMargin)
                            .putInt(curPrefix + "w", flp.width)
                            .putInt(curPrefix + "h", flp.height)
                            .apply();
                }

                @Override public void setFocusable(boolean focusable) {}
                @Override public boolean isFocusable() { return true; }
                @Override public void dismiss() {
                    activeController = null;
                    hostActivity.finish();
                }
            };

            Context themedCtx = UiKit.themedOverlayContext(hostActivity);
            VerifyOverlayController cardCtrl = new VerifyOverlayController(
                    themedCtx, initialText, usedRoute, cachedImage, cfg, screenW, screenH, statusBarH, controller);
            View card = cardCtrl.buildView();
            holder[0] = card;
            root.addView(card, flp);
            hostActivity.setContentView(root);
            activeController = cardCtrl;
        }
    }

    /** 供无障碍服务调用：识别窗口显示时按 Esc 关闭（先收起子层）。返回 true 表示已处理。 */
    public static boolean handleEscape() {
        VerifyOverlayController c = activeController;
        if (c == null) {
            // 控制器引用丢失但悬浮窗仍在：直接移除，保证 Esc 一定能关掉
            if (activeOverlayView != null) {
                removeActiveOverlay();
                return true;
            }
            return false;
        }
        // 已最小化为贴边胶囊时不拦截 Esc/返回，让下层应用正常响应
        if (c.isMinimized()) return false;
        boolean handled = c.handleEscape();
        if (!handled) {
            activeController = null;
            if (activeOverlayView != null) {
                removeActiveOverlay();
                return true;
            }
        }
        return handled;
    }

    public static void refreshPhrasesIfShowing() {
        final VerifyOverlayController c = activeController;
        if (c == null) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            c.refreshPhrases();
        } else {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                VerifyOverlayController cur = activeController;
                if (cur != null) cur.refreshPhrases();
            });
        }
    }

    /** 诊断用：当前识别窗口状态。 */
    public static String debugState() {
        VerifyOverlayController c = activeController;
        return "controller=" + (c != null)
                + ", minimized=" + (c != null && c.isMinimized())
                + ", overlayView=" + (activeOverlayView != null);
    }

    /** 宿主 Activity 销毁时清理内嵌（非系统悬浮窗）模式下遗留的控制器引用。 */
    public static void onHostActivityDestroyed() {
        if (activeOverlayView == null) {
            VerifyOverlayController old = activeController;
            activeController = null;
            if (old != null) old.onForceRemoved();
        }
    }

    public static boolean isShowing() {
        return activeController != null;
    }

    public static void removeActiveOverlay() {
        VerifyOverlayController old = activeController;
        activeController = null;
        if (old != null) old.onForceRemoved();
        if (activeOverlayView != null && activeOverlayWm != null) {
            try {
                activeOverlayWm.removeView(activeOverlayView);
            } catch (Exception ignored) {
            }
        }
        activeOverlayView = null;
        activeOverlayWm = null;
    }
}

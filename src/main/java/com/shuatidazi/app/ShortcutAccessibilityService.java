package com.shuatidazi.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

public class ShortcutAccessibilityService extends AccessibilityService {
    private static volatile ShortcutAccessibilityService instance;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean isCapturing = false;
    private volatile boolean isCleaningClipboard = false;
    private boolean consumedAltA = false;
    private int consumedVerifyEscKeyCode = 0;
    private boolean consumedAltQ = false;
    private boolean consumedCtrlShiftV = false;
    private boolean consumedAltC = false;

    public interface LongShotCallback {
        void onCaptured(Bitmap bmp);
        void onFailed(int errorCode);
    }

    public interface ScrollGestureCallback {
        void onCompleted();
        void onCancelled();
        default void onHoldStageFailed() {
            onCompleted();
        }
    }

    public static boolean canPerformGestures() {
        ShortcutAccessibilityService svc = instance;
        if (svc == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        try {
            AccessibilityServiceInfo info = svc.getServiceInfo();
            return info != null
                    && (info.getCapabilities() & AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean performControlledScrollGesture(
            final float x,
            final float startY,
            final float endY,
            final long dragDurationMs,
            final long holdDurationMs,
            final ScrollGestureCallback callback) {
        return performControlledScrollGesture(x, startY, endY, dragDurationMs, holdDurationMs, true, callback);
    }

    public static boolean performControlledScrollGesture(
            final float x,
            final float startY,
            final float endY,
            final long dragDurationMs,
            final long holdDurationMs,
            final boolean allowContinueHold,
            final ScrollGestureCallback callback) {
        final ShortcutAccessibilityService svc = instance;
        if (svc == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        if (x < 1f || startY < 1f || endY < 1f || Math.abs(startY - endY) < 12f) return false;

        final long dragMs = Math.max(180L, dragDurationMs);
        final long holdMs = Math.max(120L, holdDurationMs);
        if (allowContinueHold) {
            if (Api26GestureCompat.dispatchContinueHoldGesture(svc, x, startY, endY, dragMs, holdMs, callback)) {
                return true;
            }
        }

        try {
            Path singlePath = new Path();
            singlePath.moveTo(x, startY);
            singlePath.lineTo(x, endY);
            // 末尾附加约 25% 弧长的水平 ±1.5px 微震刹车尾（远小于 touchSlop），使抬手前 dy==0、垂直速度归零，防止 WebView 惯性飞滚
            float swipeDist = Math.abs(startY - endY);
            float brakeArc = Math.min(220f, Math.max(80f, swipeDist * 0.35f));
            float segLen = 1.5f;
            float amp = (x >= 3f) ? segLen : -segLen;
            int steps = Math.max(2, Math.round(brakeArc / segLen));
            float traveled = 0f;
            for (int i = 0; i < steps && traveled < brakeArc; i++) {
                float targetX = ((i & 1) == 0) ? (x + amp) : x;
                singlePath.lineTo(targetX, endY);
                traveled += segLen;
            }
            if ((steps & 1) == 1) {
                singlePath.lineTo(x, endY);
            }
            long singleDuration = Math.max(540L, dragDurationMs + holdDurationMs);
            GestureDescription.StrokeDescription singleStroke =
                    new GestureDescription.StrokeDescription(singlePath, 0L, singleDuration, false);
            GestureDescription singleGesture = new GestureDescription.Builder()
                    .addStroke(singleStroke)
                    .build();
            return svc.dispatchGesture(singleGesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gd) {
                    if (callback != null) callback.onCompleted();
                }

                @Override
                public void onCancelled(GestureDescription gd) {
                    if (callback != null) callback.onCancelled();
                }
            }, svc.mainHandler);
        } catch (Throwable t) {
            return false;
        }
    }

    private static final class ScrollCandidate {
        final AccessibilityNodeInfo node;
        final int actionId;
        final boolean verticalSpecific;
        final long area;

        ScrollCandidate(AccessibilityNodeInfo node, int actionId, boolean verticalSpecific, long area) {
            this.node = node;
            this.actionId = actionId;
            this.verticalSpecific = verticalSpecific;
            this.area = area;
        }
    }

    public static boolean performNodeScrollForward(Rect targetRect) {
        ShortcutAccessibilityService svc = instance;
        if (svc == null || targetRect == null) return false;
        try {
            long targetArea = Math.max(1L, (long) targetRect.width() * targetRect.height());
            ScrollCandidate best = null;

            List<AccessibilityWindowInfo> windows = svc.getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null || win.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
                    AccessibilityNodeInfo root = win.getRoot();
                    if (root == null) continue;
                    ScrollCandidate cand = findBestScrollableNode(root, targetRect, targetArea);
                    if (cand != null && isBetterScrollCandidate(cand, best)) {
                        best = cand;
                    }
                }
            }
            if (best == null) {
                AccessibilityNodeInfo activeRoot = svc.getRootInActiveWindow();
                if (activeRoot != null) {
                    best = findBestScrollableNode(activeRoot, targetRect, targetArea);
                }
            }
            return best != null && best.node.performAction(best.actionId);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isBetterScrollCandidate(ScrollCandidate cand, ScrollCandidate cur) {
        if (cur == null) return true;
        if (cand.verticalSpecific != cur.verticalSpecific) {
            return cand.verticalSpecific;
        }
        return cand.area > cur.area;
    }

    private static ScrollCandidate findBestScrollableNode(
            AccessibilityNodeInfo root, Rect targetRect, long targetArea) {
        Deque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        ScrollCandidate best = null;
        int visited = 0;
        int scrollDownId = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.getId();
        int scrollUpId = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.getId();
        int scrollLeftId = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.getId();
        int scrollRightId = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.getId();
        while (!queue.isEmpty() && visited < 1200) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            visited++;
            if (node.isVisibleToUser()) {
                boolean hasScrollDown = supportsActionStatic(node, scrollDownId);
                boolean hasScrollUp = supportsActionStatic(node, scrollUpId);
                boolean hasScrollLeft = supportsActionStatic(node, scrollLeftId);
                boolean hasScrollRight = supportsActionStatic(node, scrollRightId);
                boolean horizontalOnly = (hasScrollLeft || hasScrollRight) && !hasScrollDown && !hasScrollUp;
                boolean hasScrollFwd = supportsActionStatic(node, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                if (!horizontalOnly && (hasScrollDown || hasScrollFwd || node.isScrollable())) {
                    long area = intersectionArea(node, targetRect);
                    if (area > 0L && (area * 5L >= targetArea || best == null)) {
                        int actionId = hasScrollDown ? scrollDownId : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                        ScrollCandidate cand = new ScrollCandidate(node, actionId, hasScrollDown, area);
                        if (isBetterScrollCandidate(cand, best)) {
                            best = cand;
                        }
                    }
                }
            }
            int count = node.getChildCount();
            for (int i = 0; i < count; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return best;
    }

    private static long intersectionArea(AccessibilityNodeInfo node, Rect targetRect) {
        Rect b = new Rect();
        node.getBoundsInScreen(b);
        int il = Math.max(b.left, targetRect.left);
        int it = Math.max(b.top, targetRect.top);
        int ir = Math.min(b.right, targetRect.right);
        int ib = Math.min(b.bottom, targetRect.bottom);
        if (ir <= il || ib <= it) return 0L;
        return (long) (ir - il) * (ib - it);
    }

    public static boolean isRunning() {
        return instance != null;
    }

    public static ShortcutAccessibilityService getInstance() {
        return instance;
    }

    /** 优先通过运行中的无障碍服务启动页面（规避后台 Application.startActivity 延迟或拦截）。 */
    public static void startActivityCompat(Context fallbackCtx, Intent intent) {
        if (intent == null) return;
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ShortcutAccessibilityService svc = instance;
        if (svc != null) {
            try {
                svc.startActivity(intent);
                return;
            } catch (Throwable ignored) {
            }
        }
        if (fallbackCtx != null) {
            fallbackCtx.getApplicationContext().startActivity(intent);
        }
    }

    /** 供悬浮球/触屏入口调用的一键净化并直接粘贴纯文本（无输入框光标时自动退化为仅净化剪贴板）。 */
    public static void triggerCleanClipboardFromUi(Context ctx) {
        ShortcutAccessibilityService svc = instance;
        if (svc != null) {
            svc.mainHandler.post(() -> svc.triggerCleanClipboard(true));
        } else if (ctx != null) {
            ClipboardCleanActivity.launch(ctx, false);
        }
    }

    /** 延迟将已净化的纯文本粘贴到当前聚焦输入框（用于 Ctrl+Shift+V / 悬浮球「纯文本」获焦还原后）。 */
    public static void schedulePastePlainText(final String cleanedText, long delayMs) {
        ShortcutAccessibilityService svc = instance;
        if (svc == null || cleanedText == null || cleanedText.isEmpty()) return;
        svc.mainHandler.postDelayed(() -> svc.pastePlainTextAtCursor(cleanedText, true), Math.max(20L, delayMs));
    }

    /** 供悬浮球或首页按钮调用的一键区域截屏入口（无需外接键盘 Alt+A）。 */
    public static boolean triggerAreaScreenshotFromUi(Context ctx) {
        ShortcutAccessibilityService svc = instance;
        if (svc == null) {
            if (ctx != null) {
                A11yWatchdog.checkSoon(ctx);
                Toast.makeText(ctx, "无障碍服务未连接，正在尝试自动重连，请几秒后重试", Toast.LENGTH_LONG).show();
            }
            return false;
        }
        svc.mainHandler.postDelayed(svc::triggerAreaScreenshot, 120L);
        return true;
    }

    public static void captureScreenForLongShot(
            final Rect cropRectPx,
            final Executor callbackExecutor,
            final LongShotCallback callback) {
        ShortcutAccessibilityService svc = instance;
        if (svc == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (callback != null) callback.onFailed(-1);
            return;
        }
        Executor exec = (callbackExecutor != null) ? callbackExecutor : svc.getMainExecutor();
        final Rect cropCopy = (cropRectPx != null) ? new Rect(cropRectPx) : null;
        Api30ScreenshotCompat.captureForLongShot(svc, exec, cropCopy, callback);
    }

    public static boolean insertTextAtCursor(Context ctx, String text) {
        if (text == null || text.isEmpty()) return false;

        ShortcutAccessibilityService svc = instance;
        if (svc == null) {
            MainActivity.copyText(ctx, text, null);
            Toast.makeText(ctx, "已复制常用语（开启无障碍服务后可直接插入光标）", Toast.LENGTH_SHORT).show();
            return false;
        }

        try {
            AccessibilityNodeInfo target = svc.findEditableFocusNode();
            if (target == null) {
                MainActivity.copyText(ctx, text, null);
                Toast.makeText(ctx, "已复制到剪贴板（未检测到输入框光标，请直接粘贴）", Toast.LENGTH_SHORT).show();
                return false;
            }

            if (supportsActionStatic(target, AccessibilityNodeInfo.ACTION_SET_TEXT)) {
                if (svc.insertViaSetText(target, text)) {
                    return true;
                }
            }

            ClipData prevClip = getClipboardPrimaryClip(ctx);
            MainActivity.copyText(ctx, text, null);
            boolean pasted = target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            if (pasted) {
                svc.mainHandler.postDelayed(() -> restoreClipboardPrimaryClip(ctx, prevClip), 400);
                return true;
            }

            Toast.makeText(ctx, "已复制到剪贴板，请直接粘贴", Toast.LENGTH_SHORT).show();
            return false;
        } catch (Throwable t) {
            MainActivity.copyText(ctx, text, null);
            Toast.makeText(ctx, "已复制到剪贴板，请直接粘贴", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private static ClipData getClipboardPrimaryClip(Context ctx) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                return cm.getPrimaryClip();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void restoreClipboardPrimaryClip(Context ctx, ClipData prevClip) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            if (prevClip != null) {
                cm.setPrimaryClip(prevClip);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                cm.clearPrimaryClip();
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        com.shuatidazi.app.core.CrashReporter.install(getApplicationContext());
        A11yWatchdog.schedule(getApplicationContext());
        LocalDataStore.syncOnStartupAsync(getApplicationContext(), ok -> {
            if (ok) PhraseDockManager.syncWithPreference(getApplicationContext());
        });
        mainHandler.post(() -> PhraseDockManager.syncWithPreference(getApplicationContext()));
        mainHandler.post(() -> HealthReminder.start(getApplicationContext()));
        mainHandler.post(() -> KeepAliveForegroundService.syncWithPreference(getApplicationContext()));
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 久坐提醒：任何触摸 / 点击 / 滚动 / 输入都视为"有操作"
        if (event == null) return;
        switch (event.getEventType()) {
            case AccessibilityEvent.TYPE_TOUCH_INTERACTION_START:
            case AccessibilityEvent.TYPE_TOUCH_INTERACTION_END:
                HealthReminder.onInteraction();
                LongScreenshotManager.onInteractionHint();
                break;
            case AccessibilityEvent.TYPE_VIEW_CLICKED:
            case AccessibilityEvent.TYPE_VIEW_LONG_CLICKED:
                HealthReminder.onInteraction();
                if (!getPackageName().equals(event.getPackageName())) {
                    LongScreenshotManager.onInteractionHint();
                }
                break;
            case AccessibilityEvent.TYPE_VIEW_SCROLLED: {
                HealthReminder.onInteraction();
                int scrollDeltaY = 0;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    scrollDeltaY = event.getScrollDeltaY();
                }
                LongScreenshotManager.onScrollEvent(scrollDeltaY);
                break;
            }
            case AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED:
            case AccessibilityEvent.TYPE_VIEW_FOCUSED:
                HealthReminder.onInteraction();
                break;
            default:
                break;
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        HealthReminder.flushStateIfStarted();
        A11yWatchdog.scheduleQuickRecovery(getApplicationContext());
        A11yWatchdog.schedule(getApplicationContext());
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        LongScreenshotManager.cancelActive();
        instance = null;
        HealthReminder.stop();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        LongScreenshotManager.cancelActive();
        instance = null;
        HealthReminder.stop();
        super.onDestroy();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) HealthReminder.onInteraction();

        boolean isEscOrBack = (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK);
        if (isEscOrBack && (SaveAsActivity.isOverlayShowing()
                || com.shuatidazi.app.verify.VerifyWindowHost.isShowing()
                || LongScreenshotManager.isActive()
                || PhraseDockManager.isKeyboardPickActive()
                || PinOverlayManager.hasEscapablePin())) {
            android.util.Log.d("ShuatiEsc", "key=" + KeyEvent.keyCodeToString(keyCode)
                    + " action=" + action + " repeat=" + event.getRepeatCount()
                    + " src=0x" + Integer.toHexString(event.getSource())
                    + " saveAsOverlay=" + SaveAsActivity.isOverlayShowing()
                    + " verify{" + com.shuatidazi.app.verify.VerifyWindowHost.debugState() + "}"
                    + " longShot=" + LongScreenshotManager.isActive()
                    + " dockPick=" + PhraseDockManager.isKeyboardPickActive()
                    + " pin{" + PinOverlayManager.debugState() + "}");
        }

        // 长截图模式下的快捷键：与普通截图保持一致（Esc/返回 取消、Enter 提取、R 处理、P 贴图、N/Shift+S 命名保存、C/S 保存复制、Z/Ctrl+Z 撤回）
        if (LongScreenshotManager.isActive()) {
            if (isEscOrBack) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    consumedVerifyEscKeyCode = keyCode;
                    LongScreenshotManager.cancelFromShortcut();
                }
                return true;
            }
            if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                    && !event.isAltPressed() && !event.isCtrlPressed() && !event.isShiftPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.finishFromShortcut(LongScreenshotManager.EXPORT_OCR);
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_R
                    && !event.isAltPressed() && !event.isCtrlPressed() && !event.isShiftPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.finishFromShortcut(LongScreenshotManager.EXPORT_EDIT);
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_P
                    && !event.isAltPressed() && !event.isCtrlPressed() && !event.isShiftPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.finishFromShortcut(LongScreenshotManager.EXPORT_PIN);
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_A
                    && !event.isAltPressed() && !event.isCtrlPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.finishFromShortcut(event.isShiftPressed()
                            ? LongScreenshotManager.EXPORT_AI_PICK
                            : LongScreenshotManager.EXPORT_AI);
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_H
                    && !event.isAltPressed() && !event.isCtrlPressed() && !event.isShiftPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.finishFromShortcut(LongScreenshotManager.EXPORT_SHARE);
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_N
                    && !event.isAltPressed() && !event.isCtrlPressed() && !event.isShiftPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.finishFromShortcut(LongScreenshotManager.EXPORT_SAVE_AS);
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_S
                    && event.isShiftPressed() && !event.isAltPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.finishFromShortcut(LongScreenshotManager.EXPORT_SAVE_AS);
                }
                return true;
            }
            if ((keyCode == KeyEvent.KEYCODE_C || keyCode == KeyEvent.KEYCODE_S)
                    && !event.isAltPressed() && !event.isShiftPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.finishFromShortcut(LongScreenshotManager.EXPORT_SAVE_COPY);
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_Z
                    && !event.isAltPressed() && !event.isShiftPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.undoFromShortcut();
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_SPACE
                    && !event.isAltPressed() && !event.isCtrlPressed() && !event.isShiftPressed()) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    LongScreenshotManager.toggleAutoScrollFromShortcut();
                }
                return true;
            }
        }

        // 2. 键盘全局唤出常用语（Alt + Q）及 1~9 快速插入 / Esc 收起
        if (PhraseDockManager.isKeyboardPickActive()) {
            if (isEscOrBack) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    consumedVerifyEscKeyCode = keyCode;
                    PhraseDockManager.collapseFromKeyboard(getApplicationContext());
                }
                return true;
            }
            if (!event.isAltPressed() && !event.isCtrlPressed() && !event.isShiftPressed()) {
                int digit = keyCodeToDigit1to9(keyCode);
                if (digit >= 1) {
                    if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                        PhraseDockManager.pickPhraseByNumber(getApplicationContext(), digit);
                    }
                    return true;
                }
            }
        }

        // 3. 识别中提示 / 识别结果浮窗（同时兼容部分平板键盘把 Esc 映射为 KEYCODE_BACK 的情况）
        if (isEscOrBack) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    if (handleEscapeForOcrUi()) {
                        consumedVerifyEscKeyCode = keyCode;
                        return true;
                    }
                    consumedVerifyEscKeyCode = 0;
                } else if (consumedVerifyEscKeyCode == keyCode) {
                    return true;
                }
            } else if (action == KeyEvent.ACTION_UP) {
                if (consumedVerifyEscKeyCode == keyCode) {
                    consumedVerifyEscKeyCode = 0;
                    return true;
                }
                if (handleEscapeForOcrUi()) {
                    return true;
                }
            }
        }

        if (keyCode == KeyEvent.KEYCODE_Q) {
            if (action == KeyEvent.ACTION_DOWN
                    && event.isAltPressed()
                    && !event.isCtrlPressed()
                    && !event.isShiftPressed()) {
                consumedAltQ = true;
                if (event.getRepeatCount() == 0) {
                    PhraseDockManager.toggleFromKeyboard(getApplicationContext());
                }
                return true;
            }
            if (action == KeyEvent.ACTION_UP && consumedAltQ) {
                consumedAltQ = false;
                return true;
            }
        }

        SharedPreferences sp = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);

        // 1. Alt + A 全局区域截屏 / Ctrl+Shift+V 纯文本粘贴 / Alt+C 原地净化剪贴板
        boolean enableAltA = sp.getBoolean(MainActivity.KEY_ENABLE_ALT_A, true);
        if (enableAltA && keyCode == KeyEvent.KEYCODE_A) {
            if (action == KeyEvent.ACTION_DOWN
                    && event.isAltPressed()
                    && !event.isCtrlPressed()
                    && !event.isShiftPressed()) {
                consumedAltA = true;
                if (event.getRepeatCount() == 0) {
                    triggerAreaScreenshot();
                }
                return true;
            }
            if (action == KeyEvent.ACTION_UP && consumedAltA) {
                consumedAltA = false;
                return true;
            }
        }

        if (enableAltA && keyCode == KeyEvent.KEYCODE_V) {
            if (action == KeyEvent.ACTION_DOWN
                    && event.isCtrlPressed()
                    && event.isShiftPressed()
                    && !event.isAltPressed()) {
                consumedCtrlShiftV = true;
                if (event.getRepeatCount() == 0) {
                    triggerCleanClipboard(true);
                }
                return true;
            }
            if (action == KeyEvent.ACTION_UP && consumedCtrlShiftV) {
                consumedCtrlShiftV = false;
                return true;
            }
        }

        if (enableAltA && keyCode == KeyEvent.KEYCODE_C) {
            if (action == KeyEvent.ACTION_DOWN
                    && event.isAltPressed()
                    && !event.isCtrlPressed()
                    && !event.isShiftPressed()) {
                consumedAltC = true;
                if (event.getRepeatCount() == 0) {
                    triggerCleanClipboard(false);
                }
                return true;
            }
            if (action == KeyEvent.ACTION_UP && consumedAltC) {
                consumedAltC = false;
                return true;
            }
        }

        return super.onKeyEvent(event);
    }

    /**
     * 通过 1×1 透明无障碍微窗瞬时获焦读取剪贴板（含 text/html 与 text/plain）并净化为纯文本；
     * 若个别定制 ROM 禁止微窗获焦，则自动回退到透明 ClipboardCleanActivity。
     */
    private void triggerCleanClipboard(final boolean pasteAfter) {
        if (isCleaningClipboard) return;
        isCleaningClipboard = true;
        final Runnable safetyUnlock = () -> isCleaningClipboard = false;
        mainHandler.postDelayed(safetyUnlock, 1500L);

        final WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) {
            mainHandler.removeCallbacks(safetyUnlock);
            isCleaningClipboard = false;
            ClipboardCleanActivity.launch(this, pasteAfter);
            return;
        }

        final AtomicBoolean done = new AtomicBoolean(false);
        final View[] viewHolder = new View[1];
        final Runnable fallbackToActivity = () -> {
            if (!done.compareAndSet(false, true)) return;
            removeProbeViewQuietly(wm, viewHolder[0]);
            mainHandler.removeCallbacks(safetyUnlock);
            isCleaningClipboard = false;
            ClipboardCleanActivity.launch(ShortcutAccessibilityService.this, pasteAfter);
        };

        View probe = new View(this) {
            @Override
            public void onWindowFocusChanged(boolean hasWindowFocus) {
                super.onWindowFocusChanged(hasWindowFocus);
                if (!hasWindowFocus) return;
                if (!done.compareAndSet(false, true)) return;
                mainHandler.removeCallbacks(fallbackToActivity);
                String cleaned = ClipboardCleanActivity.cleanCurrentClipboardNow(
                        ShortcutAccessibilityService.this, pasteAfter);
                removeProbeViewQuietly(wm, this);
                mainHandler.removeCallbacks(safetyUnlock);
                isCleaningClipboard = false;
                if (pasteAfter && cleaned != null) {
                    schedulePastePlainText(cleaned, 70L);
                }
            }
        };
        viewHolder[0] = probe;

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = 0;

        try {
            wm.addView(probe, lp);
            mainHandler.postDelayed(fallbackToActivity, 240L);
        } catch (Throwable t) {
            done.set(true);
            mainHandler.removeCallbacks(safetyUnlock);
            isCleaningClipboard = false;
            ClipboardCleanActivity.launch(this, pasteAfter);
        }
    }

    private static void removeProbeViewQuietly(WindowManager wm, View view) {
        if (wm == null || view == null) return;
        try {
            wm.removeView(view);
        } catch (Throwable ignored) {
        }
    }

    private void pastePlainTextAtCursor(final String cleanedText, boolean allowRetry) {
        if (cleanedText == null || cleanedText.isEmpty()) return;
        try {
            AccessibilityNodeInfo target = findEditableFocusNode();
            if (target != null) {
                // 优先走原生 ACTION_PASTE（对 Obsidian/WebView/EditText 兼容性最佳且保留撤销栈）
                if (target.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                    return;
                }
                if (supportsActionStatic(target, AccessibilityNodeInfo.ACTION_SET_TEXT)
                        && insertViaSetText(target, cleanedText)) {
                    return;
                }
            } else if (allowRetry) {
                // 透明微窗/兜底页刚关闭时部分 ROM 焦点还原略慢，补试一次再回退提示
                mainHandler.postDelayed(() -> pastePlainTextAtCursor(cleanedText, false), 140L);
                return;
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(this, "已净化为纯文本，请直接粘贴", Toast.LENGTH_SHORT).show();
    }

    /** 识别中提示 / 识别结果窗口 / 置顶贴图显示时，Esc 由此处理（兜底防止窗口失焦时透传到下层应用）。 */
    private static boolean handleEscapeForOcrUi() {
        try {
            if (SaveAsActivity.handleOverlayEscape()) return true;
            if (com.shuatidazi.app.verify.VerifyWindowHost.handleEscape()) return true;
            if (UiKit.cancelActiveLoadingHud()) return true;
            return PinOverlayManager.handleEscape();
        } catch (Throwable t) {
            return false;
        }
    }

    private static int keyCodeToDigit1to9(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_9) {
            return keyCode - KeyEvent.KEYCODE_1 + 1;
        }
        if (keyCode >= KeyEvent.KEYCODE_NUMPAD_1 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9) {
            return keyCode - KeyEvent.KEYCODE_NUMPAD_1 + 1;
        }
        return -1;
    }

    private void triggerAreaScreenshot() {
        if (LongScreenshotManager.isActive()) {
            LongScreenshotManager.cancelActive();
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            mainHandler.post(() -> Toast.makeText(
                    this, "Alt+A 静默区域截屏需要 Android 11 及以上系统", Toast.LENGTH_LONG).show());
            return;
        }
        if (isCapturing) return;
        isCapturing = true;

        final boolean hidDock = PhraseDockManager.setTemporarilyHidden(true);
        final Runnable fallbackUnlock = () -> {
            isCapturing = false;
            if (hidDock) PhraseDockManager.setTemporarilyHidden(false);
        };
        // 兜底解锁，防止极端情况下回调未触发导致锁定
        mainHandler.postDelayed(fallbackUnlock, 3500);

        Runnable captureTask = () -> performTakeScreenshot(hidDock, fallbackUnlock);
        if (hidDock) {
            mainHandler.postDelayed(captureTask, 130);
        } else {
            captureTask.run();
        }
    }

    private void performTakeScreenshot(final boolean restoreDock, final Runnable fallbackUnlock) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        Api30ScreenshotCompat.captureForAreaCrop(this, restoreDock, fallbackUnlock);
    }

    private AccessibilityNodeInfo findEditableFocusNode() {
        AccessibilityNodeInfo direct = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (isCandidateInput(direct)) return direct;

        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null) {
            for (AccessibilityWindowInfo win : windows) {
                if (win == null) continue;
                AccessibilityNodeInfo root = win.getRoot();
                if (root == null) continue;
                AccessibilityNodeInfo wf = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (isCandidateInput(wf)) return wf;
            }
            for (AccessibilityWindowInfo win : windows) {
                if (win == null) continue;
                AccessibilityNodeInfo root = win.getRoot();
                if (root == null) continue;
                AccessibilityNodeInfo bfs = findFocusedEditableInTree(root);
                if (bfs != null) return bfs;
            }
        }

        AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
        if (activeRoot != null) {
            AccessibilityNodeInfo af = activeRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (isCandidateInput(af)) return af;
            return findFocusedEditableInTree(activeRoot);
        }
        return null;
    }

    private AccessibilityNodeInfo findFocusedEditableInTree(AccessibilityNodeInfo root) {
        if (root == null) return null;
        Deque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            AccessibilityNodeInfo node = queue.poll();
            if (node == null) continue;
            if (node.isFocused() && isCandidateInput(node)) {
                return node;
            }
            int count = node.getChildCount();
            for (int i = 0; i < count; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return null;
    }

    private static boolean isCandidateInput(AccessibilityNodeInfo node) {
        if (node == null) return false;
        return node.isEditable()
                || supportsActionStatic(node, AccessibilityNodeInfo.ACTION_PASTE)
                || supportsActionStatic(node, AccessibilityNodeInfo.ACTION_SET_TEXT);
    }

    private static boolean supportsActionStatic(AccessibilityNodeInfo node, int actionId) {
        if (node == null) return false;
        List<AccessibilityNodeInfo.AccessibilityAction> actions = node.getActionList();
        if (actions == null) return false;
        for (AccessibilityNodeInfo.AccessibilityAction a : actions) {
            if (a != null && a.getId() == actionId) return true;
        }
        return false;
    }

    private boolean insertViaSetText(AccessibilityNodeInfo target, String insertText) {
        String existing = "";
        boolean isHint = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) && target.isShowingHintText();
        if (!isHint && target.getText() != null) {
            existing = target.getText().toString();
        }
        int selStart = target.getTextSelectionStart();
        int selEnd = target.getTextSelectionEnd();
        int start = (selStart >= 0 && selStart <= existing.length()) ? selStart : existing.length();
        int end = (selEnd >= 0 && selEnd <= existing.length()) ? selEnd : start;
        if (end < start) {
            int tmp = start;
            start = end;
            end = tmp;
        }
        String newText = existing.substring(0, start) + insertText + existing.substring(end);
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText);
        boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        if (ok) {
            int newCursor = start + insertText.length();
            Bundle selArgs = new Bundle();
            selArgs.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, newCursor);
            selArgs.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, newCursor);
            target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs);
        }
        return ok;
    }

    /** Android 8.0+ (API 26+) 双阶段 continueStroke 控速滚动手势封装，避免匿名内部类触发 Lint NewApi。 */
    @android.annotation.TargetApi(Build.VERSION_CODES.O)
    private static final class Api26GestureCompat {
        private Api26GestureCompat() {}

        static boolean dispatchContinueHoldGesture(
                final ShortcutAccessibilityService svc,
                final float x,
                final float startY,
                final float endY,
                final long dragMs,
                final long holdMs,
                final ScrollGestureCallback callback) {
            try {
                Path dragPath = new Path();
                dragPath.moveTo(x, startY);
                dragPath.lineTo(x, endY);
                final GestureDescription.StrokeDescription dragStroke =
                        new GestureDescription.StrokeDescription(dragPath, 0L, dragMs, true);
                GestureDescription dragGesture = new GestureDescription.Builder()
                        .addStroke(dragStroke)
                        .build();

                return svc.dispatchGesture(dragGesture, new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        try {
                            float holdEndY = (endY < startY) ? Math.max(1f, endY - 1f) : (endY + 1f);
                            Path holdPath = new Path();
                            holdPath.moveTo(x, endY);
                            holdPath.lineTo(x, holdEndY);
                            GestureDescription.StrokeDescription holdStroke =
                                    dragStroke.continueStroke(holdPath, 0L, holdMs, false);
                            GestureDescription holdGesture = new GestureDescription.Builder()
                                    .addStroke(holdStroke)
                                    .build();
                            boolean ok = svc.dispatchGesture(holdGesture, new GestureResultCallback() {
                                @Override
                                public void onCompleted(GestureDescription gd) {
                                    if (callback != null) callback.onCompleted();
                                }

                                @Override
                                public void onCancelled(GestureDescription gd) {
                                    if (callback != null) callback.onHoldStageFailed();
                                }
                            }, svc.mainHandler);
                            if (!ok && callback != null) {
                                callback.onHoldStageFailed();
                            }
                        } catch (Throwable t) {
                            if (callback != null) callback.onHoldStageFailed();
                        }
                    }

                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        if (callback != null) callback.onCancelled();
                    }
                }, svc.mainHandler);
            } catch (Throwable ignored) {
                // Fallback to single stroke if OEM ROM rejects willContinue=true
                return false;
            }
        }
    }

    /** Android 11+ (API 30+) 无障碍静默截屏封装，避免 Android 7-10 预校验 TakeScreenshotCallback 与 Lint NewApi。 */
    @android.annotation.TargetApi(Build.VERSION_CODES.R)
    private static final class Api30ScreenshotCompat {
        private Api30ScreenshotCompat() {}

        static void captureForLongShot(
                final ShortcutAccessibilityService svc,
                final Executor exec,
                final Rect cropCopy,
                final LongShotCallback callback) {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, exec, new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult screenshot) {
                    HardwareBuffer buffer = screenshot.getHardwareBuffer();
                    ColorSpace colorSpace = screenshot.getColorSpace();
                    Bitmap outBmp = null;
                    try {
                        Bitmap hwBmp = Bitmap.wrapHardwareBuffer(buffer, colorSpace);
                        if (hwBmp != null) {
                            Bitmap swBmp = hwBmp.copy(Bitmap.Config.ARGB_8888, false);
                            hwBmp.recycle();
                            if (swBmp != null) {
                                if (cropCopy != null) {
                                    int bw = swBmp.getWidth();
                                    int bh = swBmp.getHeight();
                                    int l = Math.max(0, Math.min(bw - 1, cropCopy.left));
                                    int t = Math.max(0, Math.min(bh - 1, cropCopy.top));
                                    int r = Math.max(l + 1, Math.min(bw, cropCopy.right));
                                    int b = Math.max(t + 1, Math.min(bh, cropCopy.bottom));
                                    int cw = r - l;
                                    int ch = b - t;
                                    if (cw >= 10 && ch >= 10) {
                                        outBmp = Bitmap.createBitmap(swBmp, l, t, cw, ch);
                                    }
                                    swBmp.recycle();
                                } else {
                                    outBmp = swBmp;
                                }
                            }
                        }
                    } catch (Exception e) {
                        outBmp = null;
                    } finally {
                        try {
                            buffer.close();
                        } catch (Exception ignored) {
                        }
                    }
                    if (callback != null) {
                        if (outBmp != null) callback.onCaptured(outBmp);
                        else callback.onFailed(-2);
                    } else if (outBmp != null) {
                        outBmp.recycle();
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    if (callback != null) callback.onFailed(errorCode);
                }
            });
        }

        static void captureForAreaCrop(
                final ShortcutAccessibilityService svc,
                final boolean restoreDock,
                final Runnable fallbackUnlock) {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.getMainExecutor(), new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult screenshot) {
                    svc.mainHandler.removeCallbacks(fallbackUnlock);
                    svc.isCapturing = false;
                    if (restoreDock) PhraseDockManager.setTemporarilyHidden(false);
                    HardwareBuffer buffer = screenshot.getHardwareBuffer();
                    ColorSpace colorSpace = screenshot.getColorSpace();
                    Bitmap swBmp = null;
                    try {
                        Bitmap hwBmp = Bitmap.wrapHardwareBuffer(buffer, colorSpace);
                        if (hwBmp != null) {
                            swBmp = hwBmp.copy(Bitmap.Config.ARGB_8888, false);
                            hwBmp.recycle();
                        }
                    } catch (Exception e) {
                        swBmp = null;
                    } finally {
                        try {
                            buffer.close();
                        } catch (Exception ignored) {
                        }
                    }

                    if (swBmp == null) {
                        Toast.makeText(svc, "❌ 截屏图像解码失败", Toast.LENGTH_SHORT).show();
                        return;
                    }

                    CropActivity.setPendingBitmap(swBmp);
                    Intent intent = new Intent(svc, CropActivity.class);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TASK
                            | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                    try {
                        svc.startActivity(intent);
                    } catch (Exception e) {
                        CropActivity.setPendingBitmap(null);
                        Toast.makeText(svc, "❌ 启动截屏界面失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    svc.mainHandler.removeCallbacks(fallbackUnlock);
                    svc.isCapturing = false;
                    if (restoreDock) PhraseDockManager.setTemporarilyHidden(false);
                    Toast.makeText(svc,
                            "❌ 截屏失败(code=" + errorCode + ")，请间隔1秒后重试", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }
}

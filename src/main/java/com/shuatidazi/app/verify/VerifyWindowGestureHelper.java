package com.shuatidazi.app.verify;

import android.content.Context;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.ScrollView;

import com.shuatidazi.app.core.UiUtils;

/**
 * 核对浮窗窗口手势与辅助容器（拖拽、双击最小化、贴边悬浮球拖动、右下角缩放与 API 33 预测返回兼容）。
 */
public final class VerifyWindowGestureHelper {
    public interface Callbacks {
        boolean isMinimized();
        boolean isDismissed();
        int getScreenW();
        int getScreenH();
        int getStatusBarH();
        void onClearEditorFocus();
        void onMinimize();
        void onExpand();
    }

    private VerifyWindowGestureHelper() {}

    public static void attach(
            Context ctx,
            VerifyWindowHost.FloatingController controller,
            View minimizedPill,
            View header,
            View footerDragArea,
            View resizeGrip,
            Callbacks callbacks) {
        final int minTouchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();

        minimizedPill.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (!callbacks.isMinimized() || callbacks.isDismissed()) return false;
                int screenW = callbacks.getScreenW();
                int screenH = callbacks.getScreenH();
                int statusBarH = callbacks.getStatusBarH();
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = controller.getX();
                        startY = controller.getY();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (!dragging && (Math.abs(dx) > minTouchSlop || Math.abs(dy) > minTouchSlop)) dragging = true;
                        if (dragging) {
                            int pw = Math.max(v.getWidth(), dp(ctx, 96));
                            int ph = Math.max(v.getHeight(), dp(ctx, 36));
                            int nx = UiUtils.clamp(startX + Math.round(dx), 0, Math.max(0, screenW - pw));
                            int ny = UiUtils.clamp(startY + Math.round(dy), statusBarH, Math.max(statusBarH, screenH - ph));
                            controller.update(nx, ny, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!dragging) {
                            callbacks.onExpand();
                        } else {
                            int pw = Math.max(v.getWidth(), dp(ctx, 96));
                            boolean right = (controller.getX() + pw / 2) > (screenW / 2);
                            int snapX = right ? Math.max(0, screenW - pw - dp(ctx, 4)) : dp(ctx, 4);
                            controller.update(snapX, controller.getY(), ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });

        final GestureDetector headerDoubleTap = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                callbacks.onMinimize();
                return true;
            }
        });

        View.OnTouchListener windowDragListener = new View.OnTouchListener() {
            private float startRawX, startRawY;
            private int startX, startY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (v == header) headerDoubleTap.onTouchEvent(event);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        callbacks.onClearEditorFocus();
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startX = controller.getX();
                        startY = controller.getY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = Math.round(event.getRawX() - startRawX);
                        int dy = Math.round(event.getRawY() - startRawY);
                        if (!dragged && (Math.abs(dx) > minTouchSlop || Math.abs(dy) > minTouchSlop)) dragged = true;
                        if (dragged) {
                            int peek = dp(ctx, 44);
                            controller.update(
                                    UiUtils.clamp(startX + dx, -controller.getWidth() + peek, callbacks.getScreenW() - peek),
                                    UiUtils.clamp(startY + dy, callbacks.getStatusBarH(), callbacks.getScreenH() - dp(ctx, 42)),
                                    controller.getWidth(),
                                    controller.getHeight());
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (dragged) controller.saveBounds();
                        return true;
                    default:
                        return false;
                }
            }
        };
        header.setOnTouchListener(windowDragListener);
        footerDragArea.setOnTouchListener(windowDragListener);

        resizeGrip.setOnTouchListener(new View.OnTouchListener() {
            private float startRawX, startRawY;
            private int startW, startH;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        callbacks.onClearEditorFocus();
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startW = controller.getWidth();
                        startH = controller.getHeight();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int nw = UiUtils.clamp(startW + Math.round(event.getRawX() - startRawX),
                                dp(ctx, 260), callbacks.getScreenW() - dp(ctx, 12));
                        int nh = UiUtils.clamp(startH + Math.round(event.getRawY() - startRawY),
                                dp(ctx, 220), callbacks.getScreenH() - callbacks.getStatusBarH() - dp(ctx, 16));
                        controller.update(controller.getX(), controller.getY(), nw, nh);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        controller.saveBounds();
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private static int dp(Context ctx, int v) {
        return UiUtils.dp(ctx, v);
    }

    /** 支持动态上限高度的滚动容器，确保弹出卡片顶部标题/关闭键与底部返回栏始终固定可见。 */
    public static final class MaxHeightScrollView extends ScrollView {
        private int maxHeight = -1;

        public MaxHeightScrollView(Context context) {
            super(context);
        }

        public void setMaxHeight(int maxHeight) {
            this.maxHeight = maxHeight;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            if (maxHeight >= 0) {
                int mode = MeasureSpec.getMode(heightMeasureSpec);
                int size = MeasureSpec.getSize(heightMeasureSpec);
                if (mode == MeasureSpec.UNSPECIFIED || size > maxHeight) {
                    heightMeasureSpec = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST);
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    /** Android 13+ (API 33+) 预测返回/系统返回回调，防止 focusable 浮窗上的返回/Esc 被系统吞掉或透传。 */
    @android.annotation.TargetApi(33)
    public static final class Api33BackCompat {
        private Api33BackCompat() {}

        public static Object register(View view, final Runnable onBack) {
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

        public static void unregister(View view, Object token) {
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

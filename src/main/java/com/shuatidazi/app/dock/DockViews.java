package com.shuatidazi.app.dock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.core.UiUtils;

/**
 * 常用语悬浮球专属轻量自绘 View 与 Drawable 集合（从 PhraseDockManager 拆出）。
 */
public final class DockViews {
    private DockViews() {}

    public interface HoverListener {
        void onHoverEnter();
        void onHoverMove();
        void onHoverExit();
    }

    public static final class DockRootLayout extends LinearLayout {
        private final HoverListener hoverListener;
        private Runnable configChangedListener;

        public DockRootLayout(Context context, HoverListener hoverListener) {
            super(context);
            this.hoverListener = hoverListener;
        }

        public void setOnConfigChangedListener(Runnable listener) {
            this.configChangedListener = listener;
        }

        @Override
        protected void onConfigurationChanged(android.content.res.Configuration newConfig) {
            super.onConfigurationChanged(newConfig);
            if (configChangedListener != null) {
                post(configChangedListener);
            }
        }

        @Override
        public boolean dispatchHoverEvent(MotionEvent event) {
            if (hoverListener != null) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_HOVER_ENTER:
                        hoverListener.onHoverEnter();
                        break;
                    case MotionEvent.ACTION_HOVER_MOVE:
                        hoverListener.onHoverMove();
                        break;
                    case MotionEvent.ACTION_HOVER_EXIT:
                        hoverListener.onHoverExit();
                        break;
                }
            }
            return super.dispatchHoverEvent(event);
        }
    }

    public static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        public MaxHeightScrollView(Context context, int maxHeightPx) {
            super(context);
            this.maxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int clampedSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, clampedSpec);
        }
    }

    /** 悬浮球背景：圆角胶囊 + 裁剪贴合的底部进度条与微亮填充。 */
    public static final class PillProgressDrawable extends Drawable {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillOverlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path clipPath = new Path();
        private final float radiusPx;
        private final float strokePx;
        private final float barHeightPx;
        private float progress = -1f;
        private boolean highlightFill = false;

        public PillProgressDrawable(Context ctx) {
            radiusPx = UiUtils.dp(ctx, 20);
            strokePx = UiUtils.dp(ctx, 1);
            barHeightPx = Math.max(UiUtils.dp(ctx, 3), Math.round(3.5f * ctx.getResources().getDisplayMetrics().density));
            bgPaint.setStyle(Paint.Style.FILL);
            bgPaint.setColor(Color.parseColor("#E61E293B"));
            fillOverlayPaint.setStyle(Paint.Style.FILL);
            fillOverlayPaint.setColor(Color.argb(46, 255, 255, 255));
            trackPaint.setStyle(Paint.Style.FILL);
            trackPaint.setColor(Color.argb(60, 255, 255, 255));
            barPaint.setStyle(Paint.Style.FILL);
            barPaint.setColor(Color.parseColor("#60A5FA"));
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(strokePx);
            strokePaint.setColor(Color.parseColor("#60A5FA"));
        }

        public void setStyle(int bgColor, int strokeColor, int barColor, float progress, boolean highlightFill) {
            bgPaint.setColor(bgColor);
            strokePaint.setColor(strokeColor);
            barPaint.setColor(barColor);
            this.progress = progress;
            this.highlightFill = highlightFill;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float inset = strokePx * 0.5f;
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);

            canvas.drawRoundRect(rect, radiusPx, radiusPx, bgPaint);

            if (progress >= 0f) {
                float p = Math.max(0f, Math.min(1f, progress));
                clipPath.reset();
                clipPath.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW);
                int save = canvas.save();
                canvas.clipPath(clipPath);

                float fillRight = rect.left + rect.width() * p;
                if (highlightFill && p > 0f) {
                    canvas.drawRect(rect.left, rect.top, fillRight, rect.bottom, fillOverlayPaint);
                }
                float barTop = rect.bottom - barHeightPx;
                canvas.drawRect(rect.left, barTop, rect.right, rect.bottom, trackPaint);
                if (p > 0f) {
                    canvas.drawRect(rect.left, barTop, fillRight, rect.bottom, barPaint);
                }
                canvas.restoreToCount(save);
            }

            canvas.drawRoundRect(rect, radiusPx, radiusPx, strokePaint);
        }

        @Override
        public void setAlpha(int alpha) {
            bgPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            bgPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** 展开面板内的圆角水平进度条。 */
    public static final class HealthProgressBar extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float progress = 0f;

        public HealthProgressBar(Context ctx) {
            super(ctx);
            trackPaint.setColor(Color.parseColor(UiKit.isDark(ctx) ? "#431407" : "#FED7AA"));
            fillPaint.setColor(Color.parseColor("#EA580C"));
        }

        public void setProgress(float progress, int fillColor) {
            this.progress = Math.max(0f, Math.min(1f, progress));
            fillPaint.setColor(fillColor);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h * 0.5f;
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, r, r, trackPaint);
            if (progress > 0f) {
                float fw = Math.max(h, w * progress);
                rect.set(0, 0, Math.min(w, fw), h);
                canvas.drawRoundRect(rect, r, r, fillPaint);
            }
        }
    }
}

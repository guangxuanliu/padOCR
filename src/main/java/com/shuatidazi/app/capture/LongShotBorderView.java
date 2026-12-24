package com.shuatidazi.app.capture;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

import com.shuatidazi.app.core.UiUtils;

/**
 * 长截图屏幕框选区域的虚线角标边界浮层。
 */
public final class LongShotBorderView extends View {
    public static final int STATE_READY = 0;
    public static final int STATE_ALIGNED = 1;
    public static final int STATE_WARNING = 2;

    private final Rect cropRectPx;
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] screenLoc = new int[2];
    private final float strokeW;
    private final float cornerStrokeW;
    private final float cornerLen;
    private int currentState = STATE_READY;

    public LongShotBorderView(Context ctx, Rect cropRectPx) {
        super(ctx);
        this.cropRectPx = cropRectPx;
        this.strokeW = UiUtils.dp(ctx, 2);
        this.cornerStrokeW = UiUtils.dp(ctx, 3);
        this.cornerLen = UiUtils.dp(ctx, 16);

        borderPaint.setColor(Color.parseColor("#3B82F6"));
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(strokeW);
        borderPaint.setPathEffect(new DashPathEffect(new float[]{14f, 8f}, 0f));

        cornerPaint.setColor(Color.parseColor("#2563EB"));
        cornerPaint.setStyle(Paint.Style.STROKE);
        cornerPaint.setStrokeWidth(cornerStrokeW);
        cornerPaint.setStrokeCap(Paint.Cap.SQUARE);
    }

    public void setState(int state) {
        if (currentState == state) return;
        currentState = state;
        if (state == STATE_ALIGNED) {
            borderPaint.setColor(Color.parseColor("#10B981"));
            borderPaint.setStrokeWidth(strokeW);
            cornerPaint.setColor(Color.parseColor("#059669"));
            cornerPaint.setStrokeWidth(cornerStrokeW);
        } else if (state == STATE_WARNING) {
            borderPaint.setColor(Color.parseColor("#F59E0B"));
            borderPaint.setStrokeWidth(strokeW * 1.35f);
            cornerPaint.setColor(Color.parseColor("#EF4444"));
            cornerPaint.setStrokeWidth(cornerStrokeW * 1.25f);
        } else {
            borderPaint.setColor(Color.parseColor("#3B82F6"));
            borderPaint.setStrokeWidth(strokeW);
            cornerPaint.setColor(Color.parseColor("#2563EB"));
            cornerPaint.setStrokeWidth(cornerStrokeW);
        }
        postInvalidate();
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

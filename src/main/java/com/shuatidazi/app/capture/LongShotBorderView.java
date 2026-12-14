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
    private final Rect cropRectPx;
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] screenLoc = new int[2];
    private final float strokeW;
    private final float cornerLen;

    public LongShotBorderView(Context ctx, Rect cropRectPx) {
        super(ctx);
        this.cropRectPx = cropRectPx;
        this.strokeW = UiUtils.dp(ctx, 2);
        this.cornerLen = UiUtils.dp(ctx, 16);

        borderPaint.setColor(Color.parseColor("#3B82F6"));
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(strokeW);
        borderPaint.setPathEffect(new DashPathEffect(new float[]{14f, 8f}, 0f));

        cornerPaint.setColor(Color.parseColor("#2563EB"));
        cornerPaint.setStyle(Paint.Style.STROKE);
        cornerPaint.setStrokeWidth(UiUtils.dp(ctx, 3));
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

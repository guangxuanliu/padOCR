package com.shuatidazi.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;

/** 仿 PixPin 紧凑矢量图标按钮（普通截图与长截图共用，支持鼠标悬停、按压与禁用态）。 */
public class CaptureActionButton extends View {
    public static final int ICON_OCR = 0;
    public static final int ICON_EDIT = 1;
    public static final int ICON_LONG_SHOT = 2;
    public static final int ICON_CANCEL = 3;
    public static final int ICON_CONFIRM = 4;
    public static final int ICON_UNDO = 6;
    public static final int ICON_PIN = 7;
    public static final int ICON_SAVE_AS = 8;
    public static final int ICON_AI = 9;
    public static final int ICON_SHARE = 10;

    private final int iconType;
    private final int baseColor;
    private String labelText;
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path iconPath = new Path();
    private final RectF bgRect = new RectF();
    private final float cornerRadius;
    private final float strokeNormal;
    private final float strokeBold;
    private final float borderStrokeW;
    private boolean hovered = false;

    public CaptureActionButton(Context ctx, int iconType, int iconColor, String tooltip) {
        this(ctx, iconType, iconColor, tooltip, null);
    }

    public CaptureActionButton(Context ctx, int iconType, int iconColor, String tooltip, String labelText) {
        super(ctx);
        this.iconType = iconType;
        this.baseColor = iconColor;
        this.labelText = (labelText == null || labelText.trim().isEmpty()) ? null : labelText;
        this.cornerRadius = MainActivity.dp(ctx, 8);
        float density = ctx.getResources().getDisplayMetrics().density;
        this.strokeNormal = Math.max(2f, 1.9f * density);
        this.strokeBold = Math.max(2.5f, 2.4f * density);
        this.borderStrokeW = Math.max(1f, 1.0f * density);

        iconPaint.setColor(iconColor);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);

        bgPaint.setStyle(Paint.Style.FILL);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(borderStrokeW);
        borderPaint.setColor(Color.parseColor("#5538BDF8"));

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(12f * density);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setColor(Color.parseColor("#E0F2FE"));

        setClickable(true);
        setFocusable(true);
        if (tooltip != null) {
            setContentDescription(tooltip);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setTooltipText(tooltip);
            }
        }
    }

    public void setLabelText(String labelText, String tooltip) {
        this.labelText = (labelText == null || labelText.trim().isEmpty()) ? null : labelText;
        if (tooltip != null) {
            setContentDescription(tooltip);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setTooltipText(tooltip);
            }
        }
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (labelText == null || labelText.isEmpty()) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        Context ctx = getContext();
        int padX = MainActivity.dp(ctx, 9);
        int iconBox = MainActivity.dp(ctx, 16);
        int gap = MainActivity.dp(ctx, 5);
        int desiredH = MainActivity.dp(ctx, 38);
        int desiredW = padX * 2 + iconBox + gap + Math.round(textPaint.measureText(labelText));
        setMeasuredDimension(resolveSize(desiredW, widthMeasureSpec), resolveSize(desiredH, heightMeasureSpec));
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.36f);
        if (!enabled) {
            hovered = false;
        }
        invalidate();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        if (event != null && isEnabled()) {
            int act = event.getActionMasked();
            if (act == MotionEvent.ACTION_HOVER_ENTER) {
                hovered = true;
                invalidate();
            } else if (act == MotionEvent.ACTION_HOVER_EXIT) {
                hovered = false;
                invalidate();
            }
        }
        return super.onHoverEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        boolean hasLabel = (labelText != null && !labelText.isEmpty());
        if (isEnabled()) {
            if (isPressed()) {
                bgPaint.setColor(Color.parseColor("#475569"));
                bgRect.set(1f, 1f, w - 1f, h - 1f);
                canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint);
            } else if (hovered) {
                bgPaint.setColor(Color.parseColor("#334155"));
                bgRect.set(1f, 1f, w - 1f, h - 1f);
                canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint);
            } else if (hasLabel) {
                float half = borderStrokeW * 0.5f + 0.5f;
                bgRect.set(half, half, w - half, h - half);
                bgPaint.setColor(Color.parseColor("#2238BDF8"));
                canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint);
                canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, borderPaint);
            }
        }

        iconPaint.setColor(baseColor);
        float cx;
        float cy = h * 0.5f;
        float s;
        if (hasLabel) {
            int padX = MainActivity.dp(getContext(), 9);
            int iconBox = MainActivity.dp(getContext(), 16);
            int gap = MainActivity.dp(getContext(), 5);
            cx = padX + iconBox * 0.5f;
            s = iconBox * 0.48f;
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = cy - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(labelText, padX + iconBox + gap, baseline, textPaint);
        } else {
            cx = w * 0.5f;
            s = Math.min(w, h) * 0.27f;
        }

        iconPath.reset();
        switch (iconType) {
            case ICON_OCR: {
                iconPaint.setStrokeWidth(strokeNormal);
                float leg = s * 0.44f;
                // 四角扫描框
                iconPath.moveTo(cx - s, cy - s + leg);
                iconPath.lineTo(cx - s, cy - s);
                iconPath.lineTo(cx - s + leg, cy - s);

                iconPath.moveTo(cx + s - leg, cy - s);
                iconPath.lineTo(cx + s, cy - s);
                iconPath.lineTo(cx + s, cy - s + leg);

                iconPath.moveTo(cx - s, cy + s - leg);
                iconPath.lineTo(cx - s, cy + s);
                iconPath.lineTo(cx - s + leg, cy + s);

                iconPath.moveTo(cx + s - leg, cy + s);
                iconPath.lineTo(cx + s, cy + s);
                iconPath.lineTo(cx + s, cy + s - leg);

                // 中间文字标识 T
                iconPath.moveTo(cx - s * 0.42f, cy - s * 0.36f);
                iconPath.lineTo(cx + s * 0.42f, cy - s * 0.36f);
                iconPath.moveTo(cx, cy - s * 0.36f);
                iconPath.lineTo(cx, cy + s * 0.46f);
                canvas.drawPath(iconPath, iconPaint);
                break;
            }
            case ICON_EDIT: {
                iconPaint.setStrokeWidth(strokeNormal);
                // 简洁画笔/编辑图标（斜向铅笔 + 底部基线）
                iconPath.moveTo(cx - s * 0.78f, cy + s * 0.78f);
                iconPath.lineTo(cx - s * 0.62f, cy + s * 0.20f);
                iconPath.lineTo(cx + s * 0.34f, cy - s * 0.76f);
                iconPath.lineTo(cx + s * 0.78f, cy - s * 0.32f);
                iconPath.lineTo(cx - s * 0.18f, cy + s * 0.64f);
                iconPath.close();
                canvas.drawPath(iconPath, iconPaint);

                canvas.drawLine(cx + s * 0.12f, cy - s * 0.54f, cx + s * 0.56f, cy - s * 0.10f, iconPaint);
                canvas.drawLine(cx + s * 0.12f, cy + s * 0.80f, cx + s * 0.82f, cy + s * 0.80f, iconPaint);
                break;
            }
            case ICON_LONG_SHOT: {
                iconPaint.setStrokeWidth(strokeNormal);
                // 上方截屏框 + 下方滚动双箭头
                RectF frame = new RectF(cx - s * 0.70f, cy - s * 0.88f, cx + s * 0.70f, cy + s * 0.10f);
                canvas.drawRoundRect(frame, s * 0.22f, s * 0.22f, iconPaint);

                iconPath.moveTo(cx - s * 0.42f, cy + s * 0.34f);
                iconPath.lineTo(cx, cy + s * 0.68f);
                iconPath.lineTo(cx + s * 0.42f, cy + s * 0.34f);

                iconPath.moveTo(cx - s * 0.42f, cy + s * 0.72f);
                iconPath.lineTo(cx, cy + s * 1.04f);
                iconPath.lineTo(cx + s * 0.42f, cy + s * 0.72f);
                canvas.drawPath(iconPath, iconPaint);
                break;
            }
            case ICON_UNDO: {
                iconPaint.setStrokeWidth(strokeNormal);
                // 左上弯箭头（撤回上一段）
                iconPath.moveTo(cx - s * 0.28f, cy - s * 0.76f);
                iconPath.lineTo(cx - s * 0.82f, cy - s * 0.26f);
                iconPath.lineTo(cx - s * 0.28f, cy + s * 0.24f);
                canvas.drawPath(iconPath, iconPaint);

                Path arcPath = new Path();
                arcPath.moveTo(cx - s * 0.76f, cy - s * 0.26f);
                arcPath.lineTo(cx + s * 0.18f, cy - s * 0.26f);
                RectF arcOval = new RectF(cx - s * 0.32f, cy - s * 0.26f, cx + s * 0.76f, cy + s * 0.74f);
                arcPath.arcTo(arcOval, -90f, 180f, false);
                arcPath.lineTo(cx - s * 0.20f, cy + s * 0.74f);
                canvas.drawPath(arcPath, iconPaint);
                break;
            }
            case ICON_PIN: {
                iconPaint.setStrokeWidth(strokeNormal);
                // 简洁图钉图标（顶部横帽 + 梯形针身 + 底部针尖）
                canvas.drawLine(cx - s * 0.56f, cy - s * 0.82f, cx + s * 0.56f, cy - s * 0.82f, iconPaint);
                iconPath.moveTo(cx - s * 0.38f, cy - s * 0.82f);
                iconPath.lineTo(cx - s * 0.38f, cy - s * 0.20f);
                iconPath.lineTo(cx - s * 0.72f, cy + s * 0.16f);
                iconPath.lineTo(cx + s * 0.72f, cy + s * 0.16f);
                iconPath.lineTo(cx + s * 0.38f, cy - s * 0.20f);
                iconPath.lineTo(cx + s * 0.38f, cy - s * 0.82f);
                canvas.drawPath(iconPath, iconPaint);
                canvas.drawLine(cx, cy + s * 0.16f, cx, cy + s * 0.92f, iconPaint);
                break;
            }
            case ICON_CANCEL: {
                iconPaint.setStrokeWidth(strokeBold);
                float r = s * 0.70f;
                canvas.drawLine(cx - r, cy - r, cx + r, cy + r, iconPaint);
                canvas.drawLine(cx + r, cy - r, cx - r, cy + r, iconPaint);
                break;
            }
            case ICON_SAVE_AS: {
                iconPaint.setStrokeWidth(strokeNormal);
                // 简洁软盘/另存为图标（斜切角外框 + 顶部卡槽 + 底部标签区）
                iconPath.moveTo(cx - s * 0.78f, cy - s * 0.80f);
                iconPath.lineTo(cx + s * 0.42f, cy - s * 0.80f);
                iconPath.lineTo(cx + s * 0.80f, cy - s * 0.42f);
                iconPath.lineTo(cx + s * 0.80f, cy + s * 0.80f);
                iconPath.lineTo(cx - s * 0.78f, cy + s * 0.80f);
                iconPath.close();
                canvas.drawPath(iconPath, iconPaint);

                // 顶部卡槽
                iconPath.reset();
                iconPath.moveTo(cx - s * 0.42f, cy - s * 0.80f);
                iconPath.lineTo(cx - s * 0.42f, cy - s * 0.30f);
                iconPath.lineTo(cx + s * 0.26f, cy - s * 0.30f);
                iconPath.lineTo(cx + s * 0.26f, cy - s * 0.80f);
                canvas.drawPath(iconPath, iconPaint);

                // 底部命名标签框
                RectF labelBox = new RectF(cx - s * 0.46f, cy + s * 0.14f, cx + s * 0.46f, cy + s * 0.80f);
                canvas.drawRect(labelBox, iconPaint);
                break;
            }
            case ICON_CONFIRM: {
                iconPaint.setStrokeWidth(strokeBold);
                iconPath.moveTo(cx - s * 0.80f, cy + s * 0.04f);
                iconPath.lineTo(cx - s * 0.20f, cy + s * 0.64f);
                iconPath.lineTo(cx + s * 0.86f, cy - s * 0.56f);
                canvas.drawPath(iconPath, iconPaint);
                break;
            }
            case ICON_AI: {
                iconPaint.setStrokeWidth(hasLabel ? Math.max(1.5f, strokeNormal * 0.8f) : strokeNormal);
                // 四角星闪光图标 + 右上小星点
                iconPath.moveTo(cx, cy - s * 0.92f);
                iconPath.quadTo(cx, cy, cx + s * 0.92f, cy);
                iconPath.quadTo(cx, cy, cx, cy + s * 0.92f);
                iconPath.quadTo(cx, cy, cx - s * 0.92f, cy);
                iconPath.quadTo(cx, cy, cx, cy - s * 0.92f);
                canvas.drawPath(iconPath, iconPaint);
                float sx = cx + s * 0.66f;
                float sy = cy - s * 0.66f;
                float sr = s * 0.22f;
                canvas.drawLine(sx - sr, sy, sx + sr, sy, iconPaint);
                canvas.drawLine(sx, sy - sr, sx, sy + sr, iconPaint);
                break;
            }
            case ICON_SHARE: {
                iconPaint.setStrokeWidth(strokeNormal);
                // 底部托盘 + 向上箭头（与 DockToolButton.ICON_SHARE 一致）
                iconPath.moveTo(cx, cy + s * 0.20f);
                iconPath.lineTo(cx, cy - s * 0.85f);
                iconPath.moveTo(cx - s * 0.48f, cy - s * 0.38f);
                iconPath.lineTo(cx, cy - s * 0.85f);
                iconPath.lineTo(cx + s * 0.48f, cy - s * 0.38f);
                iconPath.moveTo(cx - s * 0.80f, cy + s * 0.10f);
                iconPath.lineTo(cx - s * 0.80f, cy + s * 0.78f);
                iconPath.lineTo(cx + s * 0.80f, cy + s * 0.78f);
                iconPath.lineTo(cx + s * 0.80f, cy + s * 0.10f);
                canvas.drawPath(iconPath, iconPaint);
                break;
            }
            default:
                break;
        }
    }
}

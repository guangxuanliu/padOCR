package com.shuatidazi.app.redact;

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

import com.shuatidazi.app.core.UiUtils;

/** 仿 PixPin 悬浮工具坞矢量图标按钮（矢量图标 + 极简小标签 + 选中/悬停态）。 */
public final class DockToolButton extends View {
    public static final int ICON_CROP = 0;
    public static final int ICON_RECT = 1;
    public static final int ICON_BRUSH = 2;
    public static final int ICON_TEXT = 3;
    public static final int ICON_STAMP = 4;
    public static final int ICON_UNDO = 5;
    public static final int ICON_RESET = 6;
    public static final int ICON_AI = 7;
    public static final int ICON_SHARE = 8;
    public static final int ICON_CONFIRM = 9;
    public static final int ICON_ARROW = 10;
    public static final int ICON_STEP = 11;
    public static final int ICON_MOSAIC = 12;
    public static final int ICON_PIN = 13;
    public static final int ICON_HIGHLIGHT = 14;
    public static final int ICON_OCR = 15;
    public static final int ICON_SAVE_AS = 16;

    private final int iconType;
    private String label;
    private final int baseColor;
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF bgRect = new RectF();
    private final float radius;
    private final float strokeW;
    private boolean active = false;
    private boolean hovered = false;

    public DockToolButton(Context ctx, int iconType, String label, int baseColor) {
        super(ctx);
        this.iconType = iconType;
        this.label = label == null ? "" : label;
        this.baseColor = baseColor;
        this.radius = UiUtils.dp(ctx, 10);
        float d = ctx.getResources().getDisplayMetrics().density;
        this.strokeW = Math.max(1.8f, 1.65f * d);

        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        iconPaint.setStrokeWidth(strokeW);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(9.5f * d);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));

        bgPaint.setStyle(Paint.Style.FILL);
        setClickable(true);
        setFocusable(true);
        setContentDescription(this.label);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            setTooltipText(this.label);
        }
    }

    public void setLabel(String newLabel) {
        String safe = newLabel == null ? "" : newLabel;
        if (safe.equals(this.label)) return;
        this.label = safe;
        setContentDescription(safe);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            setTooltipText(safe);
        }
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int minSide = UiUtils.dp(getContext(), 44);
        int textNeed = Math.round(textPaint.measureText(label != null ? label : "") + UiUtils.dp(getContext(), 12));
        int desiredW = Math.max(minSide, textNeed);
        setMeasuredDimension(resolveSize(desiredW, widthMeasureSpec), resolveSize(minSide, heightMeasureSpec));
    }

    public void setSelectedState(boolean selected) {
        if (this.active != selected) {
            this.active = selected;
            invalidate();
        }
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        if (event != null) {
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

        if (active) {
            bgPaint.setColor(Color.parseColor("#2563EB"));
            bgRect.set(1f, 1f, w - 1f, h - 1f);
            canvas.drawRoundRect(bgRect, radius, radius, bgPaint);
        } else if (isPressed()) {
            bgPaint.setColor(Color.parseColor("#475569"));
            bgRect.set(1f, 1f, w - 1f, h - 1f);
            canvas.drawRoundRect(bgRect, radius, radius, bgPaint);
        } else if (hovered) {
            bgPaint.setColor(Color.parseColor("#334155"));
            bgRect.set(1f, 1f, w - 1f, h - 1f);
            canvas.drawRoundRect(bgRect, radius, radius, bgPaint);
        }

        int fg = active ? Color.WHITE : baseColor;
        iconPaint.setColor(fg);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeWidth(strokeW);

        float cx = w * 0.5f;
        float cy = h * 0.37f;
        float s = Math.min(w, h) * 0.19f;
        path.reset();

        switch (iconType) {
            case ICON_CROP: {
                path.moveTo(cx - s * 0.6f, cy - s * 1.05f);
                path.lineTo(cx - s * 0.6f, cy + s * 0.6f);
                path.lineTo(cx + s * 1.05f, cy + s * 0.6f);
                path.moveTo(cx - s * 1.05f, cy - s * 0.6f);
                path.lineTo(cx + s * 0.6f, cy - s * 0.6f);
                path.lineTo(cx + s * 0.6f, cy + s * 1.05f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_RECT: {
                RectF r = new RectF(cx - s, cy - s * 0.78f, cx + s, cy + s * 0.78f);
                canvas.drawRoundRect(r, s * 0.25f, s * 0.25f, iconPaint);
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setAlpha(90);
                canvas.drawRoundRect(r, s * 0.25f, s * 0.25f, iconPaint);
                iconPaint.setAlpha(255);
                break;
            }
            case ICON_BRUSH: {
                path.moveTo(cx - s * 0.85f, cy + s * 0.85f);
                path.lineTo(cx - s * 0.65f, cy + s * 0.25f);
                path.lineTo(cx + s * 0.35f, cy - s * 0.75f);
                path.lineTo(cx + s * 0.80f, cy - s * 0.30f);
                path.lineTo(cx - s * 0.20f, cy + s * 0.70f);
                path.close();
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_TEXT: {
                path.moveTo(cx - s * 0.75f, cy - s * 0.72f);
                path.lineTo(cx + s * 0.75f, cy - s * 0.72f);
                path.moveTo(cx, cy - s * 0.72f);
                path.lineTo(cx, cy + s * 0.85f);
                path.moveTo(cx - s * 0.36f, cy + s * 0.85f);
                path.lineTo(cx + s * 0.36f, cy + s * 0.85f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_STAMP: {
                canvas.drawCircle(cx, cy, s * 0.92f, iconPaint);
                path.moveTo(cx - s * 0.42f, cy + s * 0.44f);
                path.lineTo(cx, cy - s * 0.48f);
                path.lineTo(cx + s * 0.42f, cy + s * 0.44f);
                path.moveTo(cx - s * 0.26f, cy + s * 0.14f);
                path.lineTo(cx + s * 0.26f, cy + s * 0.14f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_UNDO: {
                path.moveTo(cx - s * 0.30f, cy - s * 0.78f);
                path.lineTo(cx - s * 0.88f, cy - s * 0.24f);
                path.lineTo(cx - s * 0.30f, cy + s * 0.30f);
                canvas.drawPath(path, iconPaint);
                Path arc = new Path();
                arc.moveTo(cx - s * 0.80f, cy - s * 0.24f);
                arc.lineTo(cx + s * 0.20f, cy - s * 0.24f);
                RectF oval = new RectF(cx - s * 0.30f, cy - s * 0.24f, cx + s * 0.82f, cy + s * 0.80f);
                arc.arcTo(oval, -90f, 180f, false);
                arc.lineTo(cx - s * 0.16f, cy + s * 0.80f);
                canvas.drawPath(arc, iconPaint);
                break;
            }
            case ICON_RESET: {
                RectF oval = new RectF(cx - s * 0.82f, cy - s * 0.82f, cx + s * 0.82f, cy + s * 0.82f);
                canvas.drawArc(oval, -50f, 285f, false, iconPaint);
                path.moveTo(cx + s * 0.18f, cy - s * 0.98f);
                path.lineTo(cx + s * 0.62f, cy - s * 0.56f);
                path.lineTo(cx + s * 0.12f, cy - s * 0.40f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_AI: {
                // 四角星闪光图标
                path.moveTo(cx, cy - s * 0.95f);
                path.quadTo(cx, cy, cx + s * 0.95f, cy);
                path.quadTo(cx, cy, cx, cy + s * 0.95f);
                path.quadTo(cx, cy, cx - s * 0.95f, cy);
                path.quadTo(cx, cy, cx, cy - s * 0.95f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_PIN: {
                // 图钉：顶部横帽 + 梯形针身 + 底部垂直针尖（避免圆头+斜柄被误认为放大镜）
                canvas.drawLine(cx - s * 0.56f, cy - s * 0.82f, cx + s * 0.56f, cy - s * 0.82f, iconPaint);
                path.moveTo(cx - s * 0.38f, cy - s * 0.82f);
                path.lineTo(cx - s * 0.38f, cy - s * 0.20f);
                path.lineTo(cx - s * 0.72f, cy + s * 0.16f);
                path.lineTo(cx + s * 0.72f, cy + s * 0.16f);
                path.lineTo(cx + s * 0.38f, cy - s * 0.20f);
                path.lineTo(cx + s * 0.38f, cy - s * 0.82f);
                canvas.drawPath(path, iconPaint);
                canvas.drawLine(cx, cy + s * 0.16f, cx, cy + s * 0.92f, iconPaint);
                break;
            }
            case ICON_SHARE: {
                path.moveTo(cx, cy + s * 0.20f);
                path.lineTo(cx, cy - s * 0.85f);
                path.moveTo(cx - s * 0.48f, cy - s * 0.38f);
                path.lineTo(cx, cy - s * 0.85f);
                path.lineTo(cx + s * 0.48f, cy - s * 0.38f);
                path.moveTo(cx - s * 0.80f, cy + s * 0.10f);
                path.lineTo(cx - s * 0.80f, cy + s * 0.78f);
                path.lineTo(cx + s * 0.80f, cy + s * 0.78f);
                path.lineTo(cx + s * 0.80f, cy + s * 0.10f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_CONFIRM: {
                iconPaint.setStrokeWidth(strokeW * 1.25f);
                path.moveTo(cx - s * 0.85f, cy + s * 0.05f);
                path.lineTo(cx - s * 0.20f, cy + s * 0.72f);
                path.lineTo(cx + s * 0.92f, cy - s * 0.60f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_ARROW: {
                path.moveTo(cx - s * 0.82f, cy + s * 0.82f);
                path.lineTo(cx + s * 0.82f, cy - s * 0.82f);
                path.moveTo(cx + s * 0.14f, cy - s * 0.82f);
                path.lineTo(cx + s * 0.82f, cy - s * 0.82f);
                path.lineTo(cx + s * 0.82f, cy - s * 0.14f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_STEP: {
                canvas.drawCircle(cx, cy, s * 0.92f, iconPaint);
                path.moveTo(cx - s * 0.22f, cy - s * 0.25f);
                path.lineTo(cx + s * 0.04f, cy - s * 0.48f);
                path.lineTo(cx + s * 0.04f, cy + s * 0.46f);
                path.moveTo(cx - s * 0.24f, cy + s * 0.46f);
                path.lineTo(cx + s * 0.30f, cy + s * 0.46f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_MOSAIC: {
                float cell = s * 0.62f;
                float x0 = cx - cell * 1.5f;
                float y0 = cy - cell * 1.5f;
                iconPaint.setStyle(Paint.Style.FILL);
                for (int rr = 0; rr < 3; rr++) {
                    for (int cc = 0; cc < 3; cc++) {
                        if ((rr + cc) % 2 == 0) {
                            iconPaint.setAlpha(230);
                        } else {
                            iconPaint.setAlpha(75);
                        }
                        canvas.drawRect(
                                x0 + cc * cell + 0.5f,
                                y0 + rr * cell + 0.5f,
                                x0 + (cc + 1) * cell - 0.5f,
                                y0 + (rr + 1) * cell - 0.5f,
                                iconPaint);
                    }
                }
                iconPaint.setAlpha(255);
                iconPaint.setStyle(Paint.Style.STROKE);
                canvas.drawRect(x0, y0, x0 + cell * 3f, y0 + cell * 3f, iconPaint);
                break;
            }
            case ICON_HIGHLIGHT: {
                // 荧光马克笔斜笔头 + 底部高亮横条
                path.moveTo(cx - s * 0.65f, cy + s * 0.45f);
                path.lineTo(cx + s * 0.25f, cy - s * 0.78f);
                path.lineTo(cx + s * 0.85f, cy - s * 0.30f);
                path.lineTo(cx - s * 0.05f, cy + s * 0.90f);
                path.close();
                canvas.drawPath(path, iconPaint);
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setAlpha(130);
                canvas.drawRoundRect(cx - s * 0.95f, cy + s * 0.62f, cx + s * 0.95f, cy + s * 1.02f, s * 0.18f, s * 0.18f, iconPaint);
                iconPaint.setAlpha(255);
                break;
            }
            case ICON_OCR: {
                // 取景框 + 居中 T
                float r0 = s * 0.92f;
                float leg = s * 0.42f;
                path.moveTo(cx - r0, cy - r0 + leg);
                path.lineTo(cx - r0, cy - r0);
                path.lineTo(cx - r0 + leg, cy - r0);
                path.moveTo(cx + r0 - leg, cy - r0);
                path.lineTo(cx + r0, cy - r0);
                path.lineTo(cx + r0, cy - r0 + leg);
                path.moveTo(cx - r0, cy + r0 - leg);
                path.lineTo(cx - r0, cy + r0);
                path.lineTo(cx - r0 + leg, cy + r0);
                path.moveTo(cx + r0 - leg, cy + r0);
                path.lineTo(cx + r0, cy + r0);
                path.lineTo(cx + r0, cy + r0 - leg);
                path.moveTo(cx - s * 0.44f, cy - s * 0.38f);
                path.lineTo(cx + s * 0.44f, cy - s * 0.38f);
                path.moveTo(cx, cy - s * 0.38f);
                path.lineTo(cx, cy + s * 0.46f);
                canvas.drawPath(path, iconPaint);
                break;
            }
            case ICON_SAVE_AS: {
                // 另存为（软盘外框 + 顶部卡槽 + 底部标签区）
                path.moveTo(cx - s * 0.82f, cy - s * 0.82f);
                path.lineTo(cx + s * 0.44f, cy - s * 0.82f);
                path.lineTo(cx + s * 0.82f, cy - s * 0.44f);
                path.lineTo(cx + s * 0.82f, cy + s * 0.82f);
                path.lineTo(cx - s * 0.82f, cy + s * 0.82f);
                path.close();
                canvas.drawPath(path, iconPaint);

                path.reset();
                path.moveTo(cx - s * 0.44f, cy - s * 0.82f);
                path.lineTo(cx - s * 0.44f, cy - s * 0.30f);
                path.lineTo(cx + s * 0.26f, cy - s * 0.30f);
                path.lineTo(cx + s * 0.26f, cy - s * 0.82f);
                canvas.drawPath(path, iconPaint);

                canvas.drawRect(cx - s * 0.46f, cy + s * 0.14f, cx + s * 0.46f, cy + s * 0.82f, iconPaint);
                break;
            }
            default:
                break;
        }

        textPaint.setColor(active ? Color.WHITE : Color.parseColor("#94A3B8"));
        if (iconType == ICON_CONFIRM || iconType == ICON_AI || iconType == ICON_SHARE
                || iconType == ICON_PIN || iconType == ICON_OCR || iconType == ICON_SAVE_AS) {
            textPaint.setColor(active ? Color.WHITE : baseColor);
        }
        canvas.drawText(label != null ? label : "", cx, h * 0.84f, textPaint);
    }
}

package com.shuatidazi.app.redact;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import com.shuatidazi.app.core.UiUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.shuatidazi.app.redact.RedactTools.*;

/**
 * 图片处理交互画布（裁剪、自适应背景遮框、涂鸦、荧光高亮、箭头、序号、马赛克、文字、选项印章、双指/滚轮缩放平移）。
 */
public class RedactCanvasView extends View {
    public interface TextInteractionListener {
        void onRequestNewText(float bmpX, float bmpY);
        void onRequestEditText(MaskAction existing);
        void onSelectedTextChanged(MaskAction selected);
    }

    public interface ZoomChangeListener {
        void onZoomChanged(int zoomPercent);
    }

    public interface CropChangeListener {
        void onCropSizeChanged(int widthPx, int heightPx);
    }

    private static final String[] LETTERS = {"A", "B", "C", "D", "E"};
    private static final int CROP_MODE_NONE = 0;
    private static final int CROP_MODE_RESIZE = 1;
    private static final int CROP_MODE_MOVE = 2;
    private static final int CROP_EDGE_L = 1;
    private static final int CROP_EDGE_T = 2;
    private static final int CROP_EDGE_R = 4;
    private static final int CROP_EDGE_B = 8;

    private final Object bmpLock = new Object();
    private volatile boolean released = false;
    private int activeReaders = 0;

    private Bitmap originalBmp;
    private final Runnable onStampAdvanced;
    private final Runnable onStepChanged;
    private final TextInteractionListener textListener;
    private final ZoomChangeListener zoomListener;
    private final CropChangeListener cropListener;

    private int currentTool = TOOL_NONE;
    private boolean panMode = true;
    private int stampIndex = 0;
    private int stampOptionCount = 4;
    private int stampSizeLevel = 1;

    // 荧光高亮笔默认：荧光黄 + 半透明 + 中宽
    private int highlightColor = HIGHLIGHT_COLORS[0];
    private int highlightSizeLevel = 55;
    private boolean highlightStraight = false;
    private boolean shiftHeld = false;

    // 箭头默认：红色 + 中粗（index 1）
    private int arrowColor = TEXT_COLORS[0];
    private int arrowSizeLevel = 33;

    // 序号默认：从 1 开始，红色 + 中号
    private int stepNumber = 1;
    private int stepSizeLevel = 1;
    private int stepColor = STEP_COLORS[0];

    // 马赛克默认：框选模式(0=框选, 1=涂抹) + 中粒度(1)
    private int mosaicMode = 0;
    private int mosaicSizeLevel = 50;

    // 裁剪状态（使用原图像素坐标系，缩放平移后依然精确）
    private final RectF cropRectBmp = new RectF();
    private final RectF cropDownRectBmp = new RectF();
    private final RectF cropViewRect = new RectF();
    private int cropDragMode = CROP_MODE_NONE;
    private int cropResizeMask = 0;
    private float cropDownViewX = 0f;
    private float cropDownViewY = 0f;

    // 缩放与平移状态
    private float baseScale = 1f;
    private float zoomFactor = 1f;
    private float panX = 0f;
    private float panY = 0f;
    private int overlayTopInsetPx = 0;
    private int overlayBottomInsetPx = 0;
    private final ScaleGestureDetector scaleDetector;
    private int touchPointerCount = 0;
    private boolean multiTouchPanning = false;
    private boolean singlePanning = false;
    private float lastPanX = 0f;
    private float lastPanY = 0f;

    // 涂鸦默认：白色 + 最粗（index 3）
    private int brushColor = Color.WHITE;
    private int brushSizeLevel = 100;

    // 文字默认：红色 + 中号（index 1）
    private int textColor = TEXT_COLORS[0];
    private int textSizeLevel = 33;
    private MaskAction selectedTextAction = null;
    private MaskAction draggingTextAction = null;
    private boolean textTouchMoved = false;
    private boolean textWasAlreadySelected = false;
    private float textDragOffsetX = 0f;
    private float textDragOffsetY = 0f;

    private final List<MaskAction> masks = new ArrayList<>();
    private final RectF imageRect = new RectF();
    private float scale = 1f;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint brushPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint previewFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint previewBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stampBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stampTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint userTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textSelBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cropDimPaint = new Paint();
    private final Paint cropBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cropGridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cropHandlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cropBadgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cropBadgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mosaicPaint = new Paint();
    private final Path arrowHeadPath = new Path();

    private float downBmpX, downBmpY;
    private float downViewX, downViewY;
    private RectF activeRect;
    private Path activePath;
    private int activeBrushColor = Color.WHITE;
    private float activeBrushWidth = 36f;
    private Path activeHighlightPath;
    private int activeHighlightColor = Color.argb(95, 250, 204, 21);
    private float activeHighlightWidth = 40f;
    private boolean activeHighlightIsStraight = false;
    private float activeHighlightEndX, activeHighlightEndY;

    // 箭头拖拽实时预览
    private boolean drawingArrow = false;
    private float activeArrowX2, activeArrowY2;

    // 马赛克实时预览（框选 / 涂抹）
    private RectF activeMosaicRect;
    private float activeMosaicBlockSize = 20f;
    private float lastMosaicBx, lastMosaicBy;
    private float[] activeMosaicXY;
    private int[] activeMosaicColors;
    private int activeMosaicCount = 0;
    private final Set<Long> activeMosaicVisited = new HashSet<>();

    public RedactCanvasView(Context context, Bitmap bitmap, Runnable onStampAdvanced,
                     Runnable onStepChanged,
                     TextInteractionListener textListener, ZoomChangeListener zoomListener,
                     CropChangeListener cropListener) {
        super(context);
        this.originalBmp = bitmap;
        this.onStampAdvanced = onStampAdvanced;
        this.onStepChanged = onStepChanged;
        this.textListener = textListener;
        this.zoomListener = zoomListener;
        this.cropListener = cropListener;

        this.scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                return touchPointerCount >= 2;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (touchPointerCount < 2) return false;
                applyZoomAt(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        this.scaleDetector.setQuickScaleEnabled(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            this.scaleDetector.setStylusScaleEnabled(false);
        }

        fillPaint.setColor(Color.WHITE);
        fillPaint.setStyle(Paint.Style.FILL);

        brushPaint.setColor(Color.WHITE);
        brushPaint.setStyle(Paint.Style.STROKE);
        brushPaint.setStrokeCap(Paint.Cap.ROUND);
        brushPaint.setStrokeJoin(Paint.Join.ROUND);

        highlightPaint.setStyle(Paint.Style.STROKE);
        highlightPaint.setStrokeCap(Paint.Cap.SQUARE);
        highlightPaint.setStrokeJoin(Paint.Join.ROUND);

        previewFillPaint.setColor(Color.parseColor("#B3FFFFFF"));
        previewFillPaint.setStyle(Paint.Style.FILL);

        previewBorderPaint.setColor(Color.parseColor("#2563EB"));
        previewBorderPaint.setStyle(Paint.Style.STROKE);
        previewBorderPaint.setStrokeWidth(4f);
        previewBorderPaint.setPathEffect(new DashPathEffect(new float[]{12f, 8f}, 0f));

        stampBorderPaint.setStyle(Paint.Style.STROKE);

        stampTextPaint.setTextAlign(Paint.Align.CENTER);
        stampTextPaint.setTypeface(Typeface.DEFAULT_BOLD);

        userTextPaint.setTextAlign(Paint.Align.LEFT);
        userTextPaint.setTypeface(Typeface.DEFAULT_BOLD);

        textSelBorderPaint.setColor(Color.parseColor("#38BDF8"));
        textSelBorderPaint.setStyle(Paint.Style.STROKE);
        textSelBorderPaint.setPathEffect(new DashPathEffect(new float[]{10f, 6f}, 0f));

        cropDimPaint.setColor(Color.parseColor("#99000000"));
        cropDimPaint.setStyle(Paint.Style.FILL);

        cropBorderPaint.setColor(Color.parseColor("#38BDF8"));
        cropBorderPaint.setStyle(Paint.Style.STROKE);
        cropBorderPaint.setStrokeWidth(UiUtils.dp(context, 2));

        cropGridPaint.setColor(Color.parseColor("#55FFFFFF"));
        cropGridPaint.setStyle(Paint.Style.STROKE);
        cropGridPaint.setStrokeWidth(Math.max(1f, UiUtils.dp(context, 1)));

        cropHandlePaint.setColor(Color.WHITE);
        cropHandlePaint.setStyle(Paint.Style.STROKE);
        cropHandlePaint.setStrokeCap(Paint.Cap.ROUND);
        cropHandlePaint.setStrokeJoin(Paint.Join.ROUND);
        cropHandlePaint.setStrokeWidth(Math.max(4f, UiUtils.dp(context, 4)));

        cropBadgeBgPaint.setColor(Color.parseColor("#CC0F172A"));
        cropBadgeTextPaint.setColor(Color.WHITE);
        cropBadgeTextPaint.setTextSize(UiUtils.dp(context, 12));

        arrowStrokePaint.setStyle(Paint.Style.STROKE);
        arrowStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        arrowStrokePaint.setStrokeJoin(Paint.Join.ROUND);

        arrowFillPaint.setStyle(Paint.Style.FILL);

        mosaicPaint.setStyle(Paint.Style.FILL);
        mosaicPaint.setAntiAlias(false);
    }

    public int getTool() { return currentTool; }

    public boolean hasEdits() { return !masks.isEmpty(); }

    public void setTool(int tool) {
        boolean cropModeChanged = (this.currentTool == TOOL_CROP) != (tool == TOOL_CROP);
        this.currentTool = tool;
        if (tool != TOOL_TEXT && selectedTextAction != null) {
            selectedTextAction = null;
        }
        if (tool == TOOL_CROP) {
            zoomFactor = 1f;
            panX = 0f;
            panY = 0f;
            resetCropRect();
            computeImageRect(getWidth(), getHeight());
            notifyZoom();
        } else if (cropModeChanged) {
            cropDragMode = CROP_MODE_NONE;
            cropResizeMask = 0;
            computeImageRect(getWidth(), getHeight());
        }
        invalidate();
    }

    public void resetCropRect() {
        if (originalBmp == null || originalBmp.isRecycled()) return;
        cropRectBmp.set(0f, 0f, originalBmp.getWidth(), originalBmp.getHeight());
        cropDragMode = CROP_MODE_NONE;
        cropResizeMask = 0;
        notifyCropSize();
        invalidate();
    }

    private void notifyCropSize() {
        if (cropListener != null && !cropRectBmp.isEmpty()) {
            cropListener.onCropSizeChanged(
                    Math.max(1, Math.round(cropRectBmp.width())),
                    Math.max(1, Math.round(cropRectBmp.height())));
        }
    }

    /**
     * 应用当前裁剪框。
     * @return 1 成功裁剪；0 裁剪框与原图一致无需裁剪；-1 裁剪区域过小
     */
    public int applyCrop() {
        if (released || originalBmp == null || originalBmp.isRecycled() || cropRectBmp.isEmpty()) return -1;
        int bw = originalBmp.getWidth();
        int bh = originalBmp.getHeight();
        int left = Math.max(0, Math.min(bw - 1, Math.round(cropRectBmp.left)));
        int top = Math.max(0, Math.min(bh - 1, Math.round(cropRectBmp.top)));
        int right = Math.max(left + 1, Math.min(bw, Math.round(cropRectBmp.right)));
        int bottom = Math.max(top + 1, Math.min(bh, Math.round(cropRectBmp.bottom)));
        int cw = right - left;
        int ch = bottom - top;
        if (cw < 10 || ch < 10) return -1;
        if (left == 0 && top == 0 && right == bw && bottom == bh) return 0;

        synchronized (bmpLock) {
            if (released || originalBmp == null || originalBmp.isRecycled()) return -1;
            Bitmap oldBmp = originalBmp;
            Bitmap cropped = Bitmap.createBitmap(oldBmp, left, top, cw, ch);
            offsetMasks(-left, -top);
            masks.add(MaskAction.createCrop(oldBmp, left, top));
            originalBmp = cropped;
        }
        selectedTextAction = null;
        zoomFactor = 1f;
        panX = 0f;
        panY = 0f;
        cropRectBmp.set(0f, 0f, cw, ch);
        computeImageRect(getWidth(), getHeight());
        notifyZoom();
        notifyCropSize();
        invalidate();
        return 1;
    }

    private void offsetMasks(float dx, float dy) {
        for (MaskAction m : masks) {
            if (m.type == MaskAction.TYPE_RECT && m.rect != null) {
                m.rect.offset(dx, dy);
            } else if ((m.type == MaskAction.TYPE_BRUSH || m.type == MaskAction.TYPE_HIGHLIGHT) && m.path != null) {
                m.path.offset(dx, dy);
            } else if (m.type == MaskAction.TYPE_STAMP) {
                m.cx += dx;
                m.cy += dy;
            } else if (m.type == MaskAction.TYPE_TEXT) {
                m.textX += dx;
                m.textY += dy;
            } else if (m.type == MaskAction.TYPE_ARROW) {
                m.x1 += dx;
                m.y1 += dy;
                m.x2 += dx;
                m.y2 += dy;
            } else if (m.type == MaskAction.TYPE_STEP) {
                m.cx += dx;
                m.cy += dy;
            } else if (m.type == MaskAction.TYPE_MOSAIC) {
                m.mosaicOffsetX += dx;
                m.mosaicOffsetY += dy;
            }
        }
    }

    public boolean isPanMode() { return panMode; }
    public void setPanMode(boolean panMode) { this.panMode = panMode; }

    private float getMaxZoom() {
        if (originalBmp == null || originalBmp.isRecycled()) return 8f;
        float aspect = (float) originalBmp.getHeight() / Math.max(1f, originalBmp.getWidth());
        return Math.max(8f, Math.min(18f, aspect * 2.5f));
    }

    public void zoomByCenter(float factor) {
        applyZoomAt(factor, getWidth() * 0.5f, getHeight() * 0.5f);
    }

    public void setOverlayInsets(int topInsetPx, int bottomInsetPx) {
        int safeTop = Math.max(0, topInsetPx);
        int safeBottom = Math.max(0, bottomInsetPx);
        if (this.overlayTopInsetPx == safeTop && this.overlayBottomInsetPx == safeBottom) return;
        this.overlayTopInsetPx = safeTop;
        this.overlayBottomInsetPx = safeBottom;
        if (getWidth() > 0 && getHeight() > 0) {
            computeImageRect(getWidth(), getHeight());
            invalidate();
        }
    }

    /**
     * 计算画布可用视口边界 {left, top, right, bottom}。
     * 裁剪模式下扣除顶部悬浮栏和底部工具坞+裁剪尺寸条高度，确保四边/底边手柄始终可拖拽。
     */
    public static float[] computeViewportBounds(
            int vw, int vh, boolean cropMode,
            int overlayTopPx, int overlayBottomPx,
            int defaultPadPx, int cropPadPx,
            int cropTopGapPx, int cropBottomGapPx, int minViewportPx) {
        if (vw <= 0 || vh <= 0) {
            return new float[]{0f, 0f, Math.max(1f, vw), Math.max(1f, vh)};
        }
        if (!cropMode) {
            float pad = Math.min(Math.max(0, defaultPadPx), Math.min(vw, vh) * 0.25f);
            return new float[]{pad, pad, Math.max(pad + 1f, vw - pad), Math.max(pad + 1f, vh - pad)};
        }
        float padX = Math.min(Math.max(0, cropPadPx), vw * 0.2f);
        float top = Math.max(cropPadPx, Math.max(0, overlayTopPx) + Math.max(0, cropTopGapPx));
        float bottomMargin = Math.max(cropPadPx, Math.max(0, overlayBottomPx) + Math.max(0, cropBottomGapPx));
        float bottom = vh - bottomMargin;
        float minH = Math.min(Math.max(1, minViewportPx), vh * 0.5f);
        if (bottom - top < minH) {
            top = Math.min(top, Math.max(cropPadPx * 0.5f, Math.max(0, overlayTopPx) + cropTopGapPx * 0.25f));
            bottomMargin = Math.min(bottomMargin, Math.max(cropPadPx * 0.5f, Math.max(0, overlayBottomPx) + cropBottomGapPx * 0.35f));
            bottom = vh - bottomMargin;
        }
        if (bottom - top < minH) {
            float deficit = minH - (bottom - top);
            top = Math.max(4f, top - deficit * 0.5f);
            bottom = Math.min(vh - 4f, top + minH);
            top = Math.max(4f, bottom - minH);
        }
        return new float[]{padX, top, Math.max(padX + 1f, vw - padX), Math.max(top + 1f, bottom)};
    }

    private float[] getViewportBounds(int vw, int vh) {
        Context ctx = getContext();
        return computeViewportBounds(
                vw, vh,
                currentTool == TOOL_CROP,
                overlayTopInsetPx,
                overlayBottomInsetPx,
                UiUtils.dp(ctx, 8),
                UiUtils.dp(ctx, 22),
                UiUtils.dp(ctx, 18),
                UiUtils.dp(ctx, 22),
                UiUtils.dp(ctx, 96));
    }

    public void toggleFitWidthOrReset() {
        if (originalBmp == null || originalBmp.isRecycled() || getWidth() <= 0 || getHeight() <= 0) return;
        if (zoomFactor > 1.05f) {
            zoomFactor = 1f;
            panX = 0f;
            panY = 0f;
            computeImageRect(getWidth(), getHeight());
            notifyZoom();
            invalidate();
        } else {
            float[] vp = getViewportBounds(getWidth(), getHeight());
            float availW = Math.max(1f, vp[2] - vp[0]);
            float availH = Math.max(1f, vp[3] - vp[1]);
            float fitWidthScale = availW / originalBmp.getWidth();
            float targetZoom = (baseScale > 0f) ? (fitWidthScale / baseScale) : 2f;
            if (targetZoom < 1.25f) targetZoom = 2f;
            zoomFactor = Math.max(1f, Math.min(getMaxZoom(), targetZoom));
            // 适宽放大时自动定位到图片顶部，方便从头预览长截图
            float drawH = originalBmp.getHeight() * baseScale * zoomFactor;
            panX = 0f;
            panY = Math.max(0f, (drawH - availH) * 0.5f);
            computeImageRect(getWidth(), getHeight());
            notifyZoom();
            invalidate();
        }
    }

    private void applyZoomAt(float factor, float focusX, float focusY) {
        if (originalBmp == null || originalBmp.isRecycled() || getWidth() <= 0 || getHeight() <= 0) return;
        if (imageRect.isEmpty()) computeImageRect(getWidth(), getHeight());
        float oldScale = scale;
        float newZoom = Math.max(1f, Math.min(getMaxZoom(), zoomFactor * factor));
        if (Math.abs(newZoom - zoomFactor) < 0.001f) return;

        // 保持缩放焦点对应的图片坐标不动
        float bmpFocusX = (focusX - imageRect.left) / Math.max(0.0001f, oldScale);
        float bmpFocusY = (focusY - imageRect.top) / Math.max(0.0001f, oldScale);

        zoomFactor = newZoom;
        float newScale = baseScale * zoomFactor;
        float drawW = originalBmp.getWidth() * newScale;
        float drawH = originalBmp.getHeight() * newScale;
        float newLeft = focusX - bmpFocusX * newScale;
        float newTop = focusY - bmpFocusY * newScale;

        float[] vp = getViewportBounds(getWidth(), getHeight());
        float vpCenterX = (vp[0] + vp[2]) * 0.5f;
        float vpCenterY = (vp[1] + vp[3]) * 0.5f;
        float centeredLeft = vpCenterX - drawW * 0.5f;
        float centeredTop = vpCenterY - drawH * 0.5f;
        panX = newLeft - centeredLeft;
        panY = newTop - centeredTop;

        computeImageRect(getWidth(), getHeight());
        notifyZoom();
        invalidate();
    }

    private void notifyZoom() {
        if (zoomListener != null) {
            zoomListener.onZoomChanged(Math.round(zoomFactor * 100f));
        }
    }

    public int getBrushSizeLevel() { return brushSizeLevel; }
    public void setBrushSizeLevel(int level) { this.brushSizeLevel = Math.max(0, Math.min(100, level)); }

    public int getBrushColor() { return brushColor; }
    public void setBrushColor(int color) { this.brushColor = color; }

    public int getHighlightSizeLevel() { return highlightSizeLevel; }
    public void setHighlightSizeLevel(int level) { this.highlightSizeLevel = Math.max(0, Math.min(100, level)); }
    public int getHighlightColor() { return highlightColor; }
    public void setHighlightColor(int color) { this.highlightColor = color; }
    public boolean isHighlightStraight() { return highlightStraight; }
    public void setHighlightStraight(boolean straight) { this.highlightStraight = straight; }
    public void setShiftHeld(boolean held) { this.shiftHeld = held; }

    public int getTextSizeLevel() { return textSizeLevel; }
    public void setTextSizeLevel(int level) {
        this.textSizeLevel = Math.max(0, Math.min(100, level));
        if (selectedTextAction != null) {
            selectedTextAction.textSizeLevel = this.textSizeLevel;
            selectedTextAction.textSizePx = computeTextSizePx(this.textSizeLevel);
            invalidate();
        }
    }

    public int getTextColor() { return textColor; }
    public void setTextColor(int color) {
        this.textColor = color;
        if (selectedTextAction != null) {
            selectedTextAction.fillColor = color;
            invalidate();
        }
    }

    public int getStampIndex() { return stampIndex; }
    public void setStampIndex(int idx) {
        int max = Math.max(4, Math.min(LETTERS.length, stampOptionCount));
        this.stampIndex = ((idx % max) + max) % max;
    }
    public int getStampOptionCount() { return stampOptionCount; }
    public void setStampOptionCount(int count) {
        this.stampOptionCount = (count == 5) ? 5 : 4;
        if (this.stampIndex >= this.stampOptionCount) {
            this.stampIndex = 0;
        }
    }

    public int getStampSizeLevel() { return stampSizeLevel; }
    public void setStampSizeLevel(int level) { this.stampSizeLevel = level; }

    public int getArrowSizeLevel() { return arrowSizeLevel; }
    public void setArrowSizeLevel(int level) { this.arrowSizeLevel = Math.max(0, Math.min(100, level)); }
    public int getArrowColor() { return arrowColor; }
    public void setArrowColor(int color) { this.arrowColor = color; }

    public int getStepNumber() { return stepNumber; }
    public void setStepNumber(int n) { this.stepNumber = Math.max(1, Math.min(99, n)); }
    public int getStepSizeLevel() { return stepSizeLevel; }
    public void setStepSizeLevel(int level) { this.stepSizeLevel = Math.max(0, Math.min(2, level)); }
    public int getStepColor() { return stepColor; }
    public void setStepColor(int color) { this.stepColor = color; }

    public int getMosaicMode() { return mosaicMode; }
    public void setMosaicMode(int mode) { this.mosaicMode = (mode == 1) ? 1 : 0; }
    public int getMosaicSizeLevel() { return mosaicSizeLevel; }
    public void setMosaicSizeLevel(int level) { this.mosaicSizeLevel = Math.max(0, Math.min(100, level)); }

    public void addTextAction(float bmpX, float bmpY, String content) {
        if (originalBmp == null || originalBmp.isRecycled()) return;
        float sizePx = computeTextSizePx(textSizeLevel);
        MaskAction action = MaskAction.createText(bmpX, bmpY, content, sizePx, textSizeLevel, textColor);
        // 确保初始文本框不超出右边界过多
        RectF bounds = computeTextBounds(action);
        if (bounds.right > originalBmp.getWidth() - 8f) {
            action.textX = Math.max(8f, originalBmp.getWidth() - bounds.width() - 8f);
        }
        if (bounds.bottom > originalBmp.getHeight() - 8f) {
            action.textY = Math.max(8f, originalBmp.getHeight() - bounds.height() - 8f);
        }
        masks.add(action);
        selectedTextAction = action;
        if (textListener != null) textListener.onSelectedTextChanged(selectedTextAction);
        invalidate();
    }

    public void updateTextAction(MaskAction action, String newContent) {
        if (action == null) return;
        action.textContent = newContent;
        invalidate();
    }

    public void removeAction(MaskAction action) {
        if (action == null) return;
        masks.remove(action);
        if (selectedTextAction == action) {
            selectedTextAction = null;
            if (textListener != null) textListener.onSelectedTextChanged(null);
        }
        invalidate();
    }

    public void undo() {
        if (!masks.isEmpty()) {
            MaskAction removed = masks.remove(masks.size() - 1);
            if (removed.type == MaskAction.TYPE_CROP) {
                Bitmap toRecycle = null;
                synchronized (bmpLock) {
                    if (removed.prevBmp != null && !removed.prevBmp.isRecycled()) {
                        toRecycle = originalBmp;
                        originalBmp = removed.prevBmp;
                        removed.prevBmp = null;
                        offsetMasks(removed.cropOffsetX, removed.cropOffsetY);
                    }
                    if (toRecycle != null && toRecycle != originalBmp && !toRecycle.isRecycled() && activeReaders == 0) {
                        toRecycle.recycle();
                    }
                }
                zoomFactor = 1f;
                panX = 0f;
                panY = 0f;
                computeImageRect(getWidth(), getHeight());
                notifyZoom();
                if (currentTool == TOOL_CROP) {
                    resetCropRect();
                }
            } else if (removed.type == MaskAction.TYPE_STAMP) {
                stampIndex = (stampIndex + stampOptionCount - 1) % stampOptionCount;
                if (onStampAdvanced != null) onStampAdvanced.run();
            } else if (removed.type == MaskAction.TYPE_STEP) {
                stepNumber = Math.max(1, removed.stepNum);
                if (onStepChanged != null) onStepChanged.run();
            }
            if (removed == selectedTextAction) {
                selectedTextAction = null;
                if (textListener != null) textListener.onSelectedTextChanged(null);
            }
            invalidate();
        }
    }

    public void resetAll() {
        synchronized (bmpLock) {
            Bitmap earliest = null;
            for (MaskAction m : masks) {
                if (m.type == MaskAction.TYPE_CROP && m.prevBmp != null && !m.prevBmp.isRecycled()) {
                    if (earliest == null) {
                        earliest = m.prevBmp;
                    } else if (activeReaders == 0) {
                        m.prevBmp.recycle();
                    }
                    m.prevBmp = null;
                }
            }
            if (earliest != null) {
                if (originalBmp != null && originalBmp != earliest && !originalBmp.isRecycled() && activeReaders == 0) {
                    originalBmp.recycle();
                }
                originalBmp = earliest;
            }
            masks.clear();
        }
        stampIndex = 0;
        stepNumber = 1;
        if (onStepChanged != null) onStepChanged.run();
        selectedTextAction = null;
        zoomFactor = 1f;
        panX = 0f;
        panY = 0f;
        computeImageRect(getWidth(), getHeight());
        notifyZoom();
        if (currentTool == TOOL_CROP) {
            resetCropRect();
        }
        invalidate();
    }

    public void release() {
        synchronized (bmpLock) {
            released = true;
            closeMosaicSource();
            if (activeReaders == 0) {
                recycleBitmapsLocked();
            }
        }
    }

    private void recycleBitmapsLocked() {
        for (MaskAction m : masks) {
            if (m.type == MaskAction.TYPE_CROP && m.prevBmp != null && !m.prevBmp.isRecycled()) {
                m.prevBmp.recycle();
                m.prevBmp = null;
            }
        }
        masks.clear();
        if (originalBmp != null && !originalBmp.isRecycled()) {
            originalBmp.recycle();
        }
        originalBmp = null;
    }

    private float lerp(float a, float b, float t) { return a + (b - a) * t; }

    private float computeBrushWidthBmp() {
        if (originalBmp == null || originalBmp.isRecycled()) return 32f;
        float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
        float t = brushSizeLevel / 100f;
        return Math.max(lerp(4f, 36f, t), baseDim * lerp(0.005f, 0.046f, t));
    }

    private float computeHighlightWidthBmp() {
        if (originalBmp == null || originalBmp.isRecycled()) return 38f;
        float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
        float t = highlightSizeLevel / 100f;
        return Math.max(lerp(12f, 54f, t), baseDim * lerp(0.014f, 0.064f, t));
    }

    private static int toHighlighterColor(int rgbColor) {
        return Color.argb(85, Color.red(rgbColor), Color.green(rgbColor), Color.blue(rgbColor));
    }

    private float computeTextSizePx(int level) {
        if (originalBmp == null || originalBmp.isRecycled()) return 36f;
        float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
        float t = Math.max(0, Math.min(100, level)) / 100f;
        // 0..33 对应原"小→中"，33..100 延伸到"特大"以上
        return Math.max(lerp(18f, 64f, t), baseDim * lerp(0.022f, 0.084f, t));
    }

    private float computeStampRadius() {
        float minDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
        float factor = (stampSizeLevel == 0) ? 0.028f : (stampSizeLevel == 2 ? 0.056f : 0.041f);
        return Math.max(18f, minDim * factor);
    }

    private float computeArrowStrokeBmp() {
        if (originalBmp == null || originalBmp.isRecycled()) return 8f;
        float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
        float t = arrowSizeLevel / 100f;
        return Math.max(lerp(3f, 18f, t), baseDim * lerp(0.003f, 0.020f, t));
    }

    private float computeStepRadius() {
        if (originalBmp == null || originalBmp.isRecycled()) return 26f;
        float minDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
        float factor = (stepSizeLevel == 0) ? 0.024f : (stepSizeLevel == 2 ? 0.048f : 0.035f);
        return Math.max(16f, minDim * factor);
    }

    private float computeMosaicBlockSize() {
        if (originalBmp == null || originalBmp.isRecycled()) return 20f;
        float minDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
        float t = mosaicSizeLevel / 100f;
        return Math.max(lerp(8f, 30f, t), minDim * lerp(0.010f, 0.034f, t));
    }

    /**
     * 取色源：取色时必须基于「原图 + 已绘制的所有标注」的合成结果，
     * 否则遮框/印章/马赛克会采到被遮挡之前的原始像素，导致底色“漏出来”。
     */
    private static final class SampleSource {
        final Bitmap bmp;
        final int ox, oy, fullW, fullH;
        final boolean owned;

        SampleSource(Bitmap bmp, int ox, int oy, int fullW, int fullH, boolean owned) {
            this.bmp = bmp;
            this.ox = ox;
            this.oy = oy;
            this.fullW = fullW;
            this.fullH = fullH;
            this.owned = owned;
        }

        int get(int x, int y) {
            x = Math.max(0, Math.min(fullW - 1, x));
            y = Math.max(0, Math.min(fullH - 1, y));
            int lx = Math.max(0, Math.min(bmp.getWidth() - 1, x - ox));
            int ly = Math.max(0, Math.min(bmp.getHeight() - 1, y - oy));
            return bmp.getPixel(lx, ly);
        }

        void close() {
            if (owned && !bmp.isRecycled()) bmp.recycle();
        }
    }

    private boolean hasVisibleMasks() {
        for (MaskAction m : masks) {
            if (m.type != MaskAction.TYPE_CROP) return true;
        }
        return false;
    }

    /** 打开指定区域（原图坐标）的取色源；无标注时直接读原图，零开销。用完必须 close()。 */
    private SampleSource openSampleSource(float l, float t, float r, float b) {
        Bitmap src = originalBmp;
        if (src == null || src.isRecycled()) return null;
        int fw = src.getWidth();
        int fh = src.getHeight();
        if (!hasVisibleMasks()) return new SampleSource(src, 0, 0, fw, fh, false);
        int left = Math.max(0, Math.min(fw - 1, (int) Math.floor(l)));
        int top = Math.max(0, Math.min(fh - 1, (int) Math.floor(t)));
        int right = Math.max(left + 1, Math.min(fw, (int) Math.ceil(r)));
        int bottom = Math.max(top + 1, Math.min(fh, (int) Math.ceil(b)));
        try {
            Bitmap region = Bitmap.createBitmap(right - left, bottom - top, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(region);
            c.translate(-left, -top);
            c.drawBitmap(src, 0f, 0f, null);
            for (MaskAction m : masks) {
                drawMaskAction(c, m, false);
            }
            return new SampleSource(region, left, top, fw, fh, true);
        } catch (OutOfMemoryError e) {
            return new SampleSource(src, 0, 0, fw, fh, false);
        }
    }

    private SampleSource activeMosaicSource;

    private void closeMosaicSource() {
        if (activeMosaicSource != null) {
            activeMosaicSource.close();
            activeMosaicSource = null;
        }
    }

    private MaskAction buildRectMosaicAction(RectF rect) {
        Bitmap src = originalBmp;
        if (src == null || src.isRecycled()) return null;
        int bw = src.getWidth();
        int bh = src.getHeight();
        float baseBlock = computeMosaicBlockSize();
        float area = Math.max(1f, rect.width() * rect.height());
        float block = Math.max(baseBlock, (float) Math.sqrt(area / 3600f));
        int c0 = Math.max(0, (int) Math.floor(rect.left / block));
        int r0 = Math.max(0, (int) Math.floor(rect.top / block));
        int c1 = Math.min((int) Math.ceil(bw / block) - 1, (int) Math.floor(rect.right / block));
        int r1 = Math.min((int) Math.ceil(bh / block) - 1, (int) Math.floor(rect.bottom / block));
        if (c1 < c0 || r1 < r0) return null;
        SampleSource ss = openSampleSource(c0 * block, r0 * block, (c1 + 1) * block, (r1 + 1) * block);
        if (ss == null) return null;
        int total = (c1 - c0 + 1) * (r1 - r0 + 1);
        float[] xy = new float[total * 2];
        int[] colors = new int[total];
        int count = 0;
        for (int row = r0; row <= r1; row++) {
            float y = row * block;
            int sy = Math.max(0, Math.min(bh - 1, Math.round(y + block * 0.5f)));
            for (int col = c0; col <= c1; col++) {
                float x = col * block;
                int sx = Math.max(0, Math.min(bw - 1, Math.round(x + block * 0.5f)));
                xy[count * 2] = x;
                xy[count * 2 + 1] = y;
                colors[count] = ss.get(sx, sy);
                count++;
            }
        }
        ss.close();
        if (count == 0) return null;
        return MaskAction.createMosaic(block, xy, colors, count);
    }

    private void appendMosaicBrushAt(float bx, float by) {
        Bitmap src = originalBmp;
        if (src == null || src.isRecycled() || activeMosaicBlockSize <= 0f) return;
        if (activeMosaicCount >= 5000) return;
        if (activeMosaicSource == null) {
            activeMosaicSource = openSampleSource(0f, 0f, src.getWidth(), src.getHeight());
            if (activeMosaicSource == null) return;
        }
        int bw = src.getWidth();
        int bh = src.getHeight();
        float block = activeMosaicBlockSize;
        float brushRadius = block * 1.15f;
        int c0 = Math.max(0, (int) Math.floor((bx - brushRadius) / block));
        int c1 = Math.min((int) Math.ceil(bw / block) - 1, (int) Math.floor((bx + brushRadius) / block));
        int r0 = Math.max(0, (int) Math.floor((by - brushRadius) / block));
        int r1 = Math.min((int) Math.ceil(bh / block) - 1, (int) Math.floor((by + brushRadius) / block));
        float rSq = (brushRadius + block * 0.4f) * (brushRadius + block * 0.4f);
        for (int row = r0; row <= r1; row++) {
            float cy = (row + 0.5f) * block;
            float dy = cy - by;
            for (int col = c0; col <= c1; col++) {
                if (activeMosaicCount >= 5000) return;
                float cx = (col + 0.5f) * block;
                float dx = cx - bx;
                if (dx * dx + dy * dy > rSq) continue;
                long key = (((long) row) << 32) | (col & 0xFFFFFFFFL);
                if (!activeMosaicVisited.add(key)) continue;
                if (activeMosaicXY == null || activeMosaicCount * 2 + 2 > activeMosaicXY.length) {
                    int newCap = (activeMosaicColors == null) ? 256 : Math.min(5000, activeMosaicColors.length * 2);
                    activeMosaicXY = (activeMosaicXY == null) ? new float[newCap * 2] : Arrays.copyOf(activeMosaicXY, newCap * 2);
                    activeMosaicColors = (activeMosaicColors == null) ? new int[newCap] : Arrays.copyOf(activeMosaicColors, newCap);
                }
                int sx = Math.max(0, Math.min(bw - 1, Math.round(cx)));
                int sy = Math.max(0, Math.min(bh - 1, Math.round(cy)));
                activeMosaicXY[activeMosaicCount * 2] = col * block;
                activeMosaicXY[activeMosaicCount * 2 + 1] = row * block;
                activeMosaicColors[activeMosaicCount] = activeMosaicSource.get(sx, sy);
                activeMosaicCount++;
            }
        }
    }

    private void appendMosaicBrushSegment(float x0, float y0, float x1, float y1) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float dist = (float) Math.hypot(dx, dy);
        float step = Math.max(4f, activeMosaicBlockSize * 0.5f);
        int steps = Math.max(1, (int) Math.ceil(dist / step));
        for (int i = 1; i <= steps; i++) {
            float t = (float) i / steps;
            appendMosaicBrushAt(x0 + dx * t, y0 + dy * t);
        }
    }

    private void drawArrow(Canvas c, float x1, float y1, float x2, float y2, float strokeW, int color) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1f) return;
        float ux = dx / len;
        float uy = dy / len;
        float headLen = Math.min(len * 0.55f, Math.max(strokeW * 3.8f, 22f));
        float headHalfW = headLen * 0.44f;
        float shaftEndX = x2 - ux * headLen * 0.72f;
        float shaftEndY = y2 - uy * headLen * 0.72f;

        // 渐粗箭头：尾端细、靠近箭头处粗，整体用一个填充多边形绘制
        float baseX = x2 - ux * headLen;
        float baseY = y2 - uy * headLen;
        float perpX = -uy;
        float perpY = ux;
        float tailHalf = Math.max(0.6f, strokeW * 0.12f);
        float neckHalf = strokeW * 0.55f;
        float headHalf = Math.max(headHalfW, neckHalf * 1.6f);
        float sx = shaftEndX, sy = shaftEndY;

        arrowHeadPath.reset();
        arrowHeadPath.moveTo(x1 + perpX * tailHalf, y1 + perpY * tailHalf);
        arrowHeadPath.lineTo(sx + perpX * neckHalf, sy + perpY * neckHalf);
        arrowHeadPath.lineTo(baseX + perpX * headHalf, baseY + perpY * headHalf);
        arrowHeadPath.lineTo(x2, y2);
        arrowHeadPath.lineTo(baseX - perpX * headHalf, baseY - perpY * headHalf);
        arrowHeadPath.lineTo(sx - perpX * neckHalf, sy - perpY * neckHalf);
        arrowHeadPath.lineTo(x1 - perpX * tailHalf, y1 - perpY * tailHalf);
        arrowHeadPath.close();

        arrowFillPaint.setColor(color);
        c.drawPath(arrowHeadPath, arrowFillPaint);
    }

    private void drawMosaicCells(Canvas c, float blockSize, float offsetX, float offsetY,
                                 float[] xy, int[] colors, int count) {
        if (xy == null || colors == null || count <= 0) return;
        float pad = 0.5f;
        for (int i = 0; i < count; i++) {
            float x = xy[i * 2] + offsetX;
            float y = xy[i * 2 + 1] + offsetY;
            mosaicPaint.setColor(colors[i]);
            c.drawRect(x, y, x + blockSize + pad, y + blockSize + pad, mosaicPaint);
        }
    }

    private RectF computeTextBounds(MaskAction m) {
        userTextPaint.setTextSize(m.textSizePx);
        String[] lines = (m.textContent == null ? "" : m.textContent).split("\n", -1);
        Paint.FontMetrics fm = userTextPaint.getFontMetrics();
        float lineH = (fm.descent - fm.ascent) * 1.18f;
        float maxW = 0f;
        for (String line : lines) {
            maxW = Math.max(maxW, userTextPaint.measureText(line));
        }
        float pad = Math.max(8f, m.textSizePx * 0.22f);
        float totalH = Math.max(lineH, lines.length * lineH);
        return new RectF(
                m.textX - pad,
                m.textY - pad,
                m.textX + Math.max(m.textSizePx, maxW) + pad,
                m.textY + totalH + pad * 0.5f);
    }

    private MaskAction hitTestText(float bmpX, float bmpY) {
        float extra = 14f / Math.max(0.2f, scale);
        for (int i = masks.size() - 1; i >= 0; i--) {
            MaskAction m = masks.get(i);
            if (m.type != MaskAction.TYPE_TEXT) continue;
            RectF r = computeTextBounds(m);
            r.inset(-extra, -extra);
            if (r.contains(bmpX, bmpY)) {
                return m;
            }
        }
        return null;
    }

    private static int pickMedianLuminanceColor(int[] samples, int count, int fallback) {
        if (count <= 0) return fallback;
        long[] packed = new long[count];
        for (int i = 0; i < count; i++) {
            int c = samples[i];
            int r = (c >> 16) & 0xFF;
            int g = (c >> 8) & 0xFF;
            int b = c & 0xFF;
            int lum = (r * 299 + g * 587 + b * 114);
            packed[i] = (((long) lum) << 32) | (c & 0xFFFFFFFFL);
        }
        Arrays.sort(packed);
        return (int) (packed[count / 2] & 0xFFFFFFFFL);
    }

    private int sampleAdaptiveRectBg(RectF rect) {
        Bitmap src = originalBmp;
        if (src == null || src.isRecycled()) return Color.WHITE;
        int w = src.getWidth();
        int h = src.getHeight();
        SampleSource ss = openSampleSource(rect.left - 6f, rect.top - 6f, rect.right + 6f, rect.bottom + 6f);
        if (ss == null) return Color.WHITE;
        int[] samples = new int[32];
        int count = 0;
        int off = 4;

        for (int i = 0; i < 8; i++) {
            float t = (i + 0.5f) / 8f;
            int sx = Math.round(rect.left + rect.width() * t);
            int sy = Math.round(rect.top + rect.height() * t);
            if (sx >= 0 && sx < w) {
                int ty = Math.max(0, Math.min(h - 1, Math.round(rect.top) - off));
                int by = Math.max(0, Math.min(h - 1, Math.round(rect.bottom) + off));
                samples[count++] = ss.get(sx, ty);
                samples[count++] = ss.get(sx, by);
            }
            if (sy >= 0 && sy < h) {
                int lx = Math.max(0, Math.min(w - 1, Math.round(rect.left) - off));
                int rx = Math.max(0, Math.min(w - 1, Math.round(rect.right) + off));
                samples[count++] = ss.get(lx, sy);
                samples[count++] = ss.get(rx, sy);
            }
        }
        ss.close();
        return pickMedianLuminanceColor(samples, count, Color.WHITE);
    }

    private int sampleAdaptiveRingBg(float cx, float cy, float ringRadius) {
        Bitmap src = originalBmp;
        if (src == null || src.isRecycled()) return Color.WHITE;
        int w = src.getWidth();
        int h = src.getHeight();
        SampleSource ss = openSampleSource(cx - ringRadius - 2f, cy - ringRadius - 2f,
                cx + ringRadius + 2f, cy + ringRadius + 2f);
        if (ss == null) return Color.WHITE;
        int[] samples = new int[16];
        int count = 0;
        for (int i = 0; i < 16; i++) {
            double ang = (Math.PI * 2.0 * i) / 16.0;
            int px = Math.max(0, Math.min(w - 1, Math.round(cx + (float) Math.cos(ang) * ringRadius)));
            int py = Math.max(0, Math.min(h - 1, Math.round(cy + (float) Math.sin(ang) * ringRadius)));
            samples[count++] = ss.get(px, py);
        }
        ss.close();
        return pickMedianLuminanceColor(samples, count, Color.WHITE);
    }

    private void drawMaskAction(Canvas c, MaskAction m, boolean drawSelectionBox) {
        if (m.type == MaskAction.TYPE_RECT) {
            fillPaint.setColor(m.fillColor);
            c.drawRect(m.rect, fillPaint);
        } else if (m.type == MaskAction.TYPE_BRUSH) {
            brushPaint.setColor(m.fillColor);
            brushPaint.setStrokeWidth(m.strokeWidth);
            c.drawPath(m.path, brushPaint);
        } else if (m.type == MaskAction.TYPE_HIGHLIGHT) {
            highlightPaint.setColor(m.fillColor);
            highlightPaint.setStrokeWidth(m.strokeWidth);
            c.drawPath(m.path, highlightPaint);
        } else if (m.type == MaskAction.TYPE_TEXT) {
            userTextPaint.setColor(m.fillColor);
            userTextPaint.setTextSize(m.textSizePx);
            String[] lines = (m.textContent == null ? "" : m.textContent).split("\n", -1);
            Paint.FontMetrics fm = userTextPaint.getFontMetrics();
            float lineH = (fm.descent - fm.ascent) * 1.18f;
            float baseline = m.textY - fm.ascent;
            for (String line : lines) {
                c.drawText(line, m.textX, baseline, userTextPaint);
                baseline += lineH;
            }
            if (drawSelectionBox && m == selectedTextAction) {
                RectF bounds = computeTextBounds(m);
                textSelBorderPaint.setStrokeWidth(Math.max(2f, 2.5f / Math.max(0.2f, scale)));
                c.drawRoundRect(bounds, 6f, 6f, textSelBorderPaint);
            }
        } else if (m.type == MaskAction.TYPE_STAMP) {
            fillPaint.setColor(m.fillColor);
            c.drawCircle(m.cx, m.cy, m.radius, fillPaint);
            int r = Color.red(m.fillColor);
            int g = Color.green(m.fillColor);
            int b = Color.blue(m.fillColor);
            boolean isDark = (r * 0.299 + g * 0.587 + b * 0.114) < 128.0;
            stampBorderPaint.setColor(Color.parseColor(isDark ? "#94A3B8" : "#475569"));
            stampBorderPaint.setStrokeWidth(Math.max(2f, m.radius * 0.1f));
            c.drawCircle(m.cx, m.cy, m.radius, stampBorderPaint);
            stampTextPaint.setColor(Color.parseColor(isDark ? "#F8FAFC" : "#111827"));
            stampTextPaint.setTextSize(m.radius * 1.25f);
            Paint.FontMetrics fm = stampTextPaint.getFontMetrics();
            float textY = m.cy - (fm.ascent + fm.descent) / 2f;
            c.drawText(m.label, m.cx, textY, stampTextPaint);
        } else if (m.type == MaskAction.TYPE_ARROW) {
            drawArrow(c, m.x1, m.y1, m.x2, m.y2, m.strokeWidth, m.fillColor);
        } else if (m.type == MaskAction.TYPE_STEP) {
            fillPaint.setColor(m.fillColor);
            c.drawCircle(m.cx, m.cy, m.radius, fillPaint);
            stampBorderPaint.setColor(Color.WHITE);
            stampBorderPaint.setStrokeWidth(Math.max(2f, m.radius * 0.12f));
            c.drawCircle(m.cx, m.cy, m.radius, stampBorderPaint);
            String numStr = String.valueOf(m.stepNum);
            stampTextPaint.setColor(Color.WHITE);
            stampTextPaint.setTextSize(m.radius * (numStr.length() > 1 ? 1.02f : 1.26f));
            Paint.FontMetrics fm = stampTextPaint.getFontMetrics();
            float textY = m.cy - (fm.ascent + fm.descent) / 2f;
            c.drawText(numStr, m.cx, textY, stampTextPaint);
        } else if (m.type == MaskAction.TYPE_MOSAIC) {
            drawMosaicCells(c, m.mosaicBlockSize, m.mosaicOffsetX, m.mosaicOffsetY,
                    m.mosaicCellXY, m.mosaicCellColors, m.mosaicCellCount);
        }
    }

    public Bitmap renderFinalBitmapSafe() {
        final List<MaskAction> snapshotMasks;
        synchronized (bmpLock) {
            if (released || originalBmp == null || originalBmp.isRecycled()) return null;
            activeReaders++;
            snapshotMasks = new ArrayList<>(masks);
        }
        try {
            Bitmap base = originalBmp;
            if (base == null || base.isRecycled()) return null;
            Bitmap out = base.copy(Bitmap.Config.ARGB_8888, true);
            Canvas c = new Canvas(out);
            for (MaskAction m : snapshotMasks) {
                drawMaskAction(c, m, false);
            }
            return out;
        } finally {
            synchronized (bmpLock) {
                activeReaders--;
                if (released && activeReaders == 0) {
                    recycleBitmapsLocked();
                }
            }
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeImageRect(w, h);
    }

    private void computeImageRect(int vw, int vh) {
        if (vw <= 0 || vh <= 0 || originalBmp == null || originalBmp.isRecycled()) return;
        float[] vp = getViewportBounds(vw, vh);
        float availW = Math.max(1f, vp[2] - vp[0]);
        float availH = Math.max(1f, vp[3] - vp[1]);
        float vpCenterX = (vp[0] + vp[2]) * 0.5f;
        float vpCenterY = (vp[1] + vp[3]) * 0.5f;
        float bw = originalBmp.getWidth();
        float bh = originalBmp.getHeight();
        baseScale = Math.min(availW / bw, availH / bh);
        scale = baseScale * zoomFactor;
        float drawW = bw * scale;
        float drawH = bh * scale;

        float maxPanX = Math.max(0f, (drawW - availW) * 0.5f);
        float maxPanY = Math.max(0f, (drawH - availH) * 0.5f);
        float minPanYBound = -maxPanY;
        float maxPanYBound = maxPanY;
        if (currentTool != TOOL_CROP && zoomFactor > 1.01f) {
            int clearPad = UiUtils.dp(getContext(), 12);
            float bottomClearTop = vh - overlayBottomInsetPx - clearPad;
            float topClearBottom = overlayTopInsetPx + clearPad;
            float centeredTop = vpCenterY - drawH * 0.5f;
            float centeredBottom = vpCenterY + drawH * 0.5f;
            minPanYBound = Math.min(minPanYBound, bottomClearTop - centeredBottom);
            maxPanYBound = Math.max(maxPanYBound, topClearBottom - centeredTop);
        }
        panX = Math.max(-maxPanX, Math.min(maxPanX, panX));
        panY = Math.max(minPanYBound, Math.min(maxPanYBound, panY));

        float left = vpCenterX - drawW * 0.5f + panX;
        float top = vpCenterY - drawH * 0.5f + panY;
        imageRect.set(left, top, left + drawW, top + drawH);
    }

    private float toBmpX(float vx) {
        if (originalBmp == null || originalBmp.isRecycled()) return 0f;
        float x = (vx - imageRect.left) / scale;
        return Math.max(0f, Math.min(originalBmp.getWidth(), x));
    }

    private float toBmpY(float vy) {
        if (originalBmp == null || originalBmp.isRecycled()) return 0f;
        float y = (vy - imageRect.top) / scale;
        return Math.max(0f, Math.min(originalBmp.getHeight(), y));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (released || originalBmp == null || originalBmp.isRecycled()) return;
        if (imageRect.isEmpty()) computeImageRect(getWidth(), getHeight());
        canvas.drawBitmap(originalBmp, null, imageRect, null);

        canvas.save();
        canvas.clipRect(imageRect);
        canvas.translate(imageRect.left, imageRect.top);
        canvas.scale(scale, scale);

        for (MaskAction m : masks) {
            drawMaskAction(canvas, m, true);
        }

        if (activeRect != null) {
            previewFillPaint.setColor(Color.parseColor("#B3FFFFFF"));
            previewBorderPaint.setColor(Color.parseColor("#2563EB"));
            canvas.drawRect(activeRect, previewFillPaint);
            previewBorderPaint.setStrokeWidth(Math.max(2f, 3f / scale));
            canvas.drawRect(activeRect, previewBorderPaint);
        }
        if (activePath != null) {
            brushPaint.setColor(activeBrushColor);
            brushPaint.setStrokeWidth(activeBrushWidth);
            canvas.drawPath(activePath, brushPaint);
        }
        if (activeHighlightPath != null) {
            highlightPaint.setColor(activeHighlightColor);
            highlightPaint.setStrokeWidth(activeHighlightWidth);
            if (activeHighlightIsStraight) {
                canvas.drawLine(downBmpX, downBmpY, activeHighlightEndX, activeHighlightEndY, highlightPaint);
            } else {
                canvas.drawPath(activeHighlightPath, highlightPaint);
            }
        }
        if (drawingArrow) {
            drawArrow(canvas, downBmpX, downBmpY, activeArrowX2, activeArrowY2,
                    computeArrowStrokeBmp(), arrowColor);
        }
        if (activeMosaicRect != null) {
            previewFillPaint.setColor(Color.parseColor("#551E293B"));
            previewBorderPaint.setColor(Color.parseColor("#38BDF8"));
            canvas.drawRect(activeMosaicRect, previewFillPaint);
            previewBorderPaint.setStrokeWidth(Math.max(2f, 3f / scale));
            canvas.drawRect(activeMosaicRect, previewBorderPaint);
        }
        if (activeMosaicCount > 0) {
            drawMosaicCells(canvas, activeMosaicBlockSize, 0f, 0f,
                    activeMosaicXY, activeMosaicColors, activeMosaicCount);
        }

        canvas.restore();

        if (currentTool == TOOL_CROP && !cropRectBmp.isEmpty()) {
            drawCropOverlay(canvas);
        }
    }

    private void updateCropViewRect() {
        cropViewRect.set(
                imageRect.left + cropRectBmp.left * scale,
                imageRect.top + cropRectBmp.top * scale,
                imageRect.left + cropRectBmp.right * scale,
                imageRect.top + cropRectBmp.bottom * scale);
    }

    private void drawCropOverlay(Canvas canvas) {
        updateCropViewRect();
        float l = cropViewRect.left;
        float t = cropViewRect.top;
        float r = cropViewRect.right;
        float b = cropViewRect.bottom;

        // 裁剪框外的图片区域压暗
        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, t, cropDimPaint);
        canvas.drawRect(imageRect.left, b, imageRect.right, imageRect.bottom, cropDimPaint);
        canvas.drawRect(imageRect.left, t, l, b, cropDimPaint);
        canvas.drawRect(r, t, imageRect.right, b, cropDimPaint);

        // 三分参考线
        float cw = r - l;
        float ch = b - t;
        if (cw > UiUtils.dp(getContext(), 36) && ch > UiUtils.dp(getContext(), 36)) {
            canvas.drawLine(l + cw / 3f, t, l + cw / 3f, b, cropGridPaint);
            canvas.drawLine(l + cw * 2f / 3f, t, l + cw * 2f / 3f, b, cropGridPaint);
            canvas.drawLine(l, t + ch / 3f, r, t + ch / 3f, cropGridPaint);
            canvas.drawLine(l, t + ch * 2f / 3f, r, t + ch * 2f / 3f, cropGridPaint);
        }

        // 裁剪框主边框
        canvas.drawRect(cropViewRect, cropBorderPaint);

        // 四角 L 形手柄 + 四边中点条形手柄（支持拖拽四边与四角）
        float cornerLen = Math.min(UiUtils.dp(getContext(), 16), Math.min(cw, ch) * 0.35f);
        float edgeHalf = Math.min(UiUtils.dp(getContext(), 12), Math.min(cw, ch) * 0.22f);

        // 左上角
        canvas.drawLine(l, t, l + cornerLen, t, cropHandlePaint);
        canvas.drawLine(l, t, l, t + cornerLen, cropHandlePaint);
        // 右上角
        canvas.drawLine(r, t, r - cornerLen, t, cropHandlePaint);
        canvas.drawLine(r, t, r, t + cornerLen, cropHandlePaint);
        // 左下角
        canvas.drawLine(l, b, l + cornerLen, b, cropHandlePaint);
        canvas.drawLine(l, b, l, b - cornerLen, cropHandlePaint);
        // 右下角
        canvas.drawLine(r, b, r - cornerLen, b, cropHandlePaint);
        canvas.drawLine(r, b, r, b - cornerLen, cropHandlePaint);

        // 四边中点手柄
        float midX = (l + r) * 0.5f;
        float midY = (t + b) * 0.5f;
        if (cw > cornerLen * 2.6f) {
            canvas.drawLine(midX - edgeHalf, t, midX + edgeHalf, t, cropHandlePaint);
            canvas.drawLine(midX - edgeHalf, b, midX + edgeHalf, b, cropHandlePaint);
        }
        if (ch > cornerLen * 2.6f) {
            canvas.drawLine(l, midY - edgeHalf, l, midY + edgeHalf, cropHandlePaint);
            canvas.drawLine(r, midY - edgeHalf, r, midY + edgeHalf, cropHandlePaint);
        }

        // 尺寸徽章
        int pxW = Math.max(1, Math.round(cropRectBmp.width()));
        int pxH = Math.max(1, Math.round(cropRectBmp.height()));
        String dimText = pxW + " × " + pxH;
        float tw = cropBadgeTextPaint.measureText(dimText);
        float pad = UiUtils.dp(getContext(), 6);
        float boxH = UiUtils.dp(getContext(), 22);
        float bx = Math.max(8f, Math.min(l, getWidth() - tw - pad * 2 - 8f));
        float minBadgeY = overlayTopInsetPx + UiUtils.dp(getContext(), 6);
        float maxBadgeY = Math.max(minBadgeY, getHeight() - overlayBottomInsetPx - boxH - UiUtils.dp(getContext(), 6));
        float by = (t - boxH - 6f >= minBadgeY) ? (t - boxH - 6f) : (t + 8f);
        by = Math.max(minBadgeY, Math.min(maxBadgeY, by));
        canvas.drawRoundRect(bx, by, bx + tw + pad * 2, by + boxH, 8f, 8f, cropBadgeBgPaint);
        canvas.drawText(dimText, bx + pad, by + boxH - UiUtils.dp(getContext(), 6), cropBadgeTextPaint);
    }

    private int hitTestCropEdges(float vx, float vy) {
        updateCropViewRect();
        float hit = UiUtils.dp(getContext(), 24);
        boolean inY = (vy >= cropViewRect.top - hit && vy <= cropViewRect.bottom + hit);
        boolean inX = (vx >= cropViewRect.left - hit && vx <= cropViewRect.right + hit);

        int mask = 0;
        if (inY) {
            float dl = Math.abs(vx - cropViewRect.left);
            float dr = Math.abs(vx - cropViewRect.right);
            if (dl <= hit && dl <= dr) mask |= CROP_EDGE_L;
            else if (dr <= hit) mask |= CROP_EDGE_R;
        }
        if (inX) {
            float dt = Math.abs(vy - cropViewRect.top);
            float db = Math.abs(vy - cropViewRect.bottom);
            if (dt <= hit && dt <= db) mask |= CROP_EDGE_T;
            else if (db <= hit) mask |= CROP_EDGE_B;
        }
        return mask;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (released || originalBmp == null || originalBmp.isRecycled()) return false;
        if (event.getAction() == MotionEvent.ACTION_SCROLL) {
            float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (Math.abs(vScroll) > 0f) {
                boolean ctrlPressed = (event.getMetaState() & KeyEvent.META_CTRL_ON) != 0;
                if (ctrlPressed || (zoomFactor <= 1.01f && vScroll > 0f)) {
                    float factor = vScroll > 0f ? 1.22f : 0.82f;
                    applyZoomAt(factor, event.getX(), event.getY());
                } else if (zoomFactor > 1.01f) {
                    // 放大状态下直接滑动鼠标滚轮即可上下浏览长截图
                    panY += vScroll * UiUtils.dp(getContext(), 90);
                    computeImageRect(getWidth(), getHeight());
                    invalidate();
                }
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    private void cancelInProgressDraw() {
        activeRect = null;
        activePath = null;
        activeHighlightPath = null;
        activeHighlightIsStraight = false;
        drawingArrow = false;
        activeMosaicRect = null;
        activeMosaicCount = 0;
        activeMosaicVisited.clear();
        closeMosaicSource();
        draggingTextAction = null;
        textTouchMoved = false;
        singlePanning = false;
        cropDragMode = CROP_MODE_NONE;
        cropResizeMask = 0;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (released || originalBmp == null || originalBmp.isRecycled()) return false;

        int actionMasked = event.getActionMasked();
        // 仅在多指手势下允许缩放，防止鼠标双击拖动误触发 QuickScale 导致边缩放边涂鸦/裁剪
        touchPointerCount = event.getPointerCount();
        scaleDetector.onTouchEvent(event);
        if (event.getPointerCount() >= 2 || scaleDetector.isInProgress()) {
            cancelInProgressDraw();
            if (event.getPointerCount() >= 2) {
                float fx = 0f, fy = 0f;
                int cnt = event.getPointerCount();
                for (int i = 0; i < cnt; i++) {
                    fx += event.getX(i);
                    fy += event.getY(i);
                }
                fx /= cnt;
                fy /= cnt;
                if (!multiTouchPanning || actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                    multiTouchPanning = true;
                    lastPanX = fx;
                    lastPanY = fy;
                } else if (actionMasked == MotionEvent.ACTION_MOVE) {
                    panX += (fx - lastPanX);
                    panY += (fy - lastPanY);
                    lastPanX = fx;
                    lastPanY = fy;
                    computeImageRect(getWidth(), getHeight());
                    invalidate();
                }
            } else {
                multiTouchPanning = true;
            }
            if (actionMasked == MotionEvent.ACTION_UP || actionMasked == MotionEvent.ACTION_CANCEL) {
                multiTouchPanning = false;
                touchPointerCount = 0;
            }
            return true;
        }
        if (multiTouchPanning) {
            if (actionMasked == MotionEvent.ACTION_UP || actionMasked == MotionEvent.ACTION_CANCEL) {
                multiTouchPanning = false;
                touchPointerCount = 0;
            }
            return true;
        }

        // 鼠标右键 / 中键拖动，或开启“✋移动”模式时，单指/左键拖动平移图片
        int btnState = event.getButtonState();
        boolean isMousePanBtn = (btnState & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_TERTIARY)) != 0;
        if (panMode || singlePanning || isMousePanBtn) {
            switch (actionMasked) {
                case MotionEvent.ACTION_DOWN:
                    singlePanning = true;
                    lastPanX = event.getX();
                    lastPanY = event.getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (singlePanning) {
                        panX += (event.getX() - lastPanX);
                        panY += (event.getY() - lastPanY);
                        lastPanX = event.getX();
                        lastPanY = event.getY();
                        computeImageRect(getWidth(), getHeight());
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    singlePanning = false;
                    return true;
                default:
                    return true;
            }
        }

        if (currentTool == TOOL_CROP) {
            float vx = event.getX();
            float vy = event.getY();
            switch (actionMasked) {
                case MotionEvent.ACTION_DOWN:
                    cropDownViewX = vx;
                    cropDownViewY = vy;
                    cropResizeMask = hitTestCropEdges(vx, vy);
                    if (cropResizeMask != 0) {
                        cropDragMode = CROP_MODE_RESIZE;
                        cropDownRectBmp.set(cropRectBmp);
                        invalidate();
                        return true;
                    }
                    if (cropViewRect.contains(vx, vy)) {
                        cropDragMode = CROP_MODE_MOVE;
                        cropDownRectBmp.set(cropRectBmp);
                        invalidate();
                        return true;
                    }
                    cropDragMode = CROP_MODE_NONE;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (cropDragMode != CROP_MODE_NONE && scale > 0f) {
                        float dxBmp = (vx - cropDownViewX) / scale;
                        float dyBmp = (vy - cropDownViewY) / scale;
                        float bw = originalBmp.getWidth();
                        float bh = originalBmp.getHeight();
                        if (cropDragMode == CROP_MODE_MOVE) {
                            float w = cropDownRectBmp.width();
                            float h = cropDownRectBmp.height();
                            float nl = Math.max(0f, Math.min(bw - w, cropDownRectBmp.left + dxBmp));
                            float nt = Math.max(0f, Math.min(bh - h, cropDownRectBmp.top + dyBmp));
                            cropRectBmp.set(nl, nt, nl + w, nt + h);
                        } else if (cropDragMode == CROP_MODE_RESIZE) {
                            float minSize = Math.min(Math.min(bw, bh), Math.max(20f, 24f / Math.max(0.1f, scale)));
                            float l = cropDownRectBmp.left;
                            float t = cropDownRectBmp.top;
                            float r = cropDownRectBmp.right;
                            float b = cropDownRectBmp.bottom;
                            if ((cropResizeMask & CROP_EDGE_L) != 0) {
                                l = Math.max(0f, Math.min(r - minSize, l + dxBmp));
                            }
                            if ((cropResizeMask & CROP_EDGE_R) != 0) {
                                r = Math.min(bw, Math.max(l + minSize, r + dxBmp));
                            }
                            if ((cropResizeMask & CROP_EDGE_T) != 0) {
                                t = Math.max(0f, Math.min(b - minSize, t + dyBmp));
                            }
                            if ((cropResizeMask & CROP_EDGE_B) != 0) {
                                b = Math.min(bh, Math.max(t + minSize, b + dyBmp));
                            }
                            cropRectBmp.set(l, t, r, b);
                        }
                        notifyCropSize();
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    cropDragMode = CROP_MODE_NONE;
                    cropResizeMask = 0;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }

        float bx = toBmpX(event.getX());
        float by = toBmpY(event.getY());

        if (currentTool == TOOL_STAMP) {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                float radius = computeStampRadius();
                int bgColor = sampleAdaptiveRingBg(bx, by, radius + 6f);
                masks.add(new MaskAction(bx, by, radius, LETTERS[stampIndex], bgColor));
                stampIndex = (stampIndex + 1) % stampOptionCount;
                if (onStampAdvanced != null) onStampAdvanced.run();
                invalidate();
            }
            return true;
        }

        if (currentTool == TOOL_STEP) {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                float radius = computeStepRadius();
                masks.add(MaskAction.createStep(bx, by, radius, stepNumber, stepColor));
                stepNumber = Math.min(99, stepNumber + 1);
                if (onStepChanged != null) onStepChanged.run();
                invalidate();
            }
            return true;
        }

        if (currentTool == TOOL_TEXT) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    downViewX = event.getX();
                    downViewY = event.getY();
                    textTouchMoved = false;
                    MaskAction hit = hitTestText(bx, by);
                    if (hit != null) {
                        textWasAlreadySelected = (hit == selectedTextAction);
                        selectedTextAction = hit;
                        textSizeLevel = hit.textSizeLevel;
                        textColor = hit.fillColor;
                        draggingTextAction = hit;
                        textDragOffsetX = bx - hit.textX;
                        textDragOffsetY = by - hit.textY;
                        if (textListener != null) textListener.onSelectedTextChanged(selectedTextAction);
                    } else {
                        draggingTextAction = null;
                        textWasAlreadySelected = false;
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (draggingTextAction != null) {
                        float dxv = event.getX() - downViewX;
                        float dyv = event.getY() - downViewY;
                        if (Math.hypot(dxv, dyv) > UiUtils.dp(getContext(), 6)) {
                            textTouchMoved = true;
                        }
                        if (textTouchMoved) {
                            draggingTextAction.textX = Math.max(0f, Math.min(originalBmp.getWidth() - 20f, bx - textDragOffsetX));
                            draggingTextAction.textY = Math.max(0f, Math.min(originalBmp.getHeight() - 20f, by - textDragOffsetY));
                            invalidate();
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (draggingTextAction != null) {
                        if (!textTouchMoved && textWasAlreadySelected && textListener != null) {
                            textListener.onRequestEditText(draggingTextAction);
                        }
                        draggingTextAction = null;
                    } else {
                        if (textListener != null) {
                            textListener.onRequestNewText(bx, by);
                        }
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    draggingTextAction = null;
                    return true;
                default:
                    return false;
            }
        }

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downBmpX = bx;
                downBmpY = by;
                if (currentTool == TOOL_RECT) {
                    activeRect = new RectF(bx, by, bx, by);
                } else if (currentTool == TOOL_BRUSH) {
                    activeBrushColor = brushColor;
                    activeBrushWidth = computeBrushWidthBmp();
                    activePath = new Path();
                    activePath.moveTo(bx, by);
                    activePath.lineTo(bx + 0.1f, by + 0.1f);
                } else if (currentTool == TOOL_HIGHLIGHT) {
                    activeHighlightColor = toHighlighterColor(highlightColor);
                    activeHighlightWidth = computeHighlightWidthBmp();
                    boolean metaShift = (event.getMetaState() & KeyEvent.META_SHIFT_ON) != 0;
                    activeHighlightIsStraight = highlightStraight || shiftHeld || metaShift;
                    activeHighlightEndX = bx;
                    activeHighlightEndY = by;
                    activeHighlightPath = new Path();
                    activeHighlightPath.moveTo(bx, by);
                    activeHighlightPath.lineTo(bx + 0.1f, by + 0.1f);
                } else if (currentTool == TOOL_ARROW) {
                    drawingArrow = true;
                    activeArrowX2 = bx;
                    activeArrowY2 = by;
                } else if (currentTool == TOOL_MOSAIC) {
                    if (mosaicMode == 0) {
                        activeMosaicRect = new RectF(bx, by, bx, by);
                    } else {
                        activeMosaicBlockSize = computeMosaicBlockSize();
                        activeMosaicCount = 0;
                        activeMosaicVisited.clear();
                        lastMosaicBx = bx;
                        lastMosaicBy = by;
                        appendMosaicBrushAt(bx, by);
                    }
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (currentTool == TOOL_RECT && activeRect != null) {
                    activeRect.set(
                            Math.min(downBmpX, bx),
                            Math.min(downBmpY, by),
                            Math.max(downBmpX, bx),
                            Math.max(downBmpY, by));
                } else if (currentTool == TOOL_BRUSH && activePath != null) {
                    activePath.lineTo(bx, by);
                } else if (currentTool == TOOL_HIGHLIGHT && activeHighlightPath != null) {
                    boolean metaShift = (event.getMetaState() & KeyEvent.META_SHIFT_ON) != 0;
                    if (highlightStraight || shiftHeld || metaShift) {
                        activeHighlightIsStraight = true;
                        // 接近水平时自动磁吸水平直线，划重点更整齐
                        float dx = bx - downBmpX;
                        float dy = by - downBmpY;
                        if (Math.abs(dx) > Math.abs(dy) * 2.2f) {
                            activeHighlightEndX = bx;
                            activeHighlightEndY = downBmpY;
                        } else if (Math.abs(dy) > Math.abs(dx) * 2.2f) {
                            activeHighlightEndX = downBmpX;
                            activeHighlightEndY = by;
                        } else {
                            activeHighlightEndX = bx;
                            activeHighlightEndY = by;
                        }
                    } else {
                        activeHighlightPath.lineTo(bx, by);
                    }
                } else if (currentTool == TOOL_ARROW && drawingArrow) {
                    activeArrowX2 = bx;
                    activeArrowY2 = by;
                } else if (currentTool == TOOL_MOSAIC) {
                    if (mosaicMode == 0 && activeMosaicRect != null) {
                        activeMosaicRect.set(
                                Math.min(downBmpX, bx),
                                Math.min(downBmpY, by),
                                Math.max(downBmpX, bx),
                                Math.max(downBmpY, by));
                    } else if (mosaicMode == 1) {
                        appendMosaicBrushSegment(lastMosaicBx, lastMosaicBy, bx, by);
                        lastMosaicBx = bx;
                        lastMosaicBy = by;
                    }
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (currentTool == TOOL_RECT && activeRect != null) {
                    if (activeRect.width() * scale >= 6f && activeRect.height() * scale >= 6f) {
                        RectF rectCopy = new RectF(activeRect);
                        int bgColor = sampleAdaptiveRectBg(rectCopy);
                        masks.add(new MaskAction(rectCopy, bgColor));
                    }
                    activeRect = null;
                } else if (currentTool == TOOL_BRUSH && activePath != null) {
                    masks.add(new MaskAction(activePath, activeBrushWidth, activeBrushColor));
                    activePath = null;
                } else if (currentTool == TOOL_HIGHLIGHT && activeHighlightPath != null) {
                    if (activeHighlightIsStraight) {
                        Path straight = new Path();
                        straight.moveTo(downBmpX, downBmpY);
                        straight.lineTo(activeHighlightEndX, activeHighlightEndY);
                        masks.add(MaskAction.createHighlight(straight, activeHighlightWidth, activeHighlightColor));
                    } else {
                        masks.add(MaskAction.createHighlight(activeHighlightPath, activeHighlightWidth, activeHighlightColor));
                    }
                    activeHighlightPath = null;
                    activeHighlightIsStraight = false;
                } else if (currentTool == TOOL_ARROW && drawingArrow) {
                    float distView = (float) Math.hypot(activeArrowX2 - downBmpX, activeArrowY2 - downBmpY) * scale;
                    if (distView >= 8f) {
                        masks.add(MaskAction.createArrow(
                                downBmpX, downBmpY, activeArrowX2, activeArrowY2,
                                computeArrowStrokeBmp(), arrowColor));
                    }
                    drawingArrow = false;
                } else if (currentTool == TOOL_MOSAIC) {
                    if (mosaicMode == 0 && activeMosaicRect != null) {
                        if (activeMosaicRect.width() * scale >= 6f && activeMosaicRect.height() * scale >= 6f) {
                            MaskAction m = buildRectMosaicAction(activeMosaicRect);
                            if (m != null) masks.add(m);
                        }
                        activeMosaicRect = null;
                    } else if (mosaicMode == 1 && activeMosaicCount > 0) {
                        float[] xyCopy = Arrays.copyOf(activeMosaicXY, activeMosaicCount * 2);
                        int[] colCopy = Arrays.copyOf(activeMosaicColors, activeMosaicCount);
                        masks.add(MaskAction.createMosaic(activeMosaicBlockSize, xyCopy, colCopy, activeMosaicCount));
                        activeMosaicCount = 0;
                        activeMosaicVisited.clear();
                    }
                    closeMosaicSource();
                }
                invalidate();
                return true;
            default:
                return false;
        }
    }
}

package com.shuatidazi.app.redact;

import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * 单步图片标注/遮挡/裁剪操作数据模型。
 */
public class MaskAction {
    public static final int TYPE_RECT = 0;
    public static final int TYPE_BRUSH = 1;
    public static final int TYPE_STAMP = 2;
    public static final int TYPE_TEXT = 3;
    public static final int TYPE_CROP = 4;
    public static final int TYPE_ARROW = 5;
    public static final int TYPE_STEP = 6;
    public static final int TYPE_MOSAIC = 7;
    public static final int TYPE_HIGHLIGHT = 8;

    public final int type;
    public final RectF rect;
    public final Path path;
    public float strokeWidth;
    public float cx, cy;
    public float radius;
    public final String label;

    public int fillColor;
    public float textX, textY;
    public float textSizePx;
    public int textSizeLevel;
    public String textContent;

    public float x1, y1, x2, y2;
    public int stepNum;

    public float mosaicBlockSize;
    public float mosaicOffsetX, mosaicOffsetY;
    public float[] mosaicCellXY;
    public int[] mosaicCellColors;
    public int mosaicCellCount;

    public Bitmap prevBmp;
    public float cropOffsetX, cropOffsetY;

    public MaskAction(RectF rect, int fillColor) {
        this.type = TYPE_RECT;
        this.rect = rect;
        this.path = null;
        this.strokeWidth = 0f;
        this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
        this.fillColor = fillColor;
    }

    public MaskAction(Path path, float strokeWidth, int fillColor) {
        this.type = TYPE_BRUSH;
        this.rect = null;
        this.path = path;
        this.strokeWidth = strokeWidth;
        this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
        this.fillColor = fillColor;
    }

    public MaskAction(float cx, float cy, float radius, String label, int fillColor) {
        this.type = TYPE_STAMP;
        this.rect = null;
        this.path = null;
        this.strokeWidth = 0f;
        this.cx = cx; this.cy = cy; this.radius = radius; this.label = label;
        this.fillColor = fillColor;
    }

    public static MaskAction createText(float x, float y, String text, float textSizePx, int sizeLevel, int color) {
        MaskAction a = new MaskAction(TYPE_TEXT);
        a.textX = x;
        a.textY = y;
        a.textContent = text;
        a.textSizePx = textSizePx;
        a.textSizeLevel = sizeLevel;
        a.fillColor = color;
        return a;
    }

    public static MaskAction createCrop(Bitmap prevBmp, float offsetX, float offsetY) {
        MaskAction a = new MaskAction(TYPE_CROP);
        a.prevBmp = prevBmp;
        a.cropOffsetX = offsetX;
        a.cropOffsetY = offsetY;
        return a;
    }

    public static MaskAction createArrow(float x1, float y1, float x2, float y2, float strokeWidth, int color) {
        MaskAction a = new MaskAction(TYPE_ARROW);
        a.x1 = x1;
        a.y1 = y1;
        a.x2 = x2;
        a.y2 = y2;
        a.strokeWidth = strokeWidth;
        a.fillColor = color;
        return a;
    }

    public static MaskAction createStep(float cx, float cy, float radius, int stepNum, int color) {
        MaskAction a = new MaskAction(TYPE_STEP);
        a.cx = cx;
        a.cy = cy;
        a.radius = radius;
        a.stepNum = stepNum;
        a.fillColor = color;
        return a;
    }

    public static MaskAction createMosaic(float blockSize, float[] cellXY, int[] cellColors, int cellCount) {
        MaskAction a = new MaskAction(TYPE_MOSAIC);
        a.mosaicBlockSize = blockSize;
        a.mosaicCellXY = cellXY;
        a.mosaicCellColors = cellColors;
        a.mosaicCellCount = cellCount;
        return a;
    }

    public static MaskAction createHighlight(Path path, float strokeWidth, int colorWithAlpha) {
        return new MaskAction(TYPE_HIGHLIGHT, path, strokeWidth, colorWithAlpha);
    }

    private MaskAction(int type, Path path, float strokeWidth, int fillColor) {
        this.type = type;
        this.rect = null;
        this.path = path;
        this.strokeWidth = strokeWidth;
        this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
        this.fillColor = fillColor;
    }

    private MaskAction(int type) {
        this.type = type;
        this.rect = null;
        this.path = null;
        this.strokeWidth = 0f;
        this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
    }
}

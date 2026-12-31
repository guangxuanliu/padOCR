package com.shuatidazi.app.capture;

import android.graphics.Rect;

/**
 * 长截图控制栏定位、悬停护盾矩形与自动滚动手势几何计算工具。
 */
public final class LongShotLayoutHelper {
    private LongShotLayoutHelper() {}

    public static int[] computeControlBarPosition(
            int cropL, int cropT, int cropR, int cropB,
            int safeL, int safeT, int safeR, int safeB,
            int barW, int barH, int gap) {
        return computeControlBarPosition(
                cropL, cropT, cropR, cropB,
                safeL, safeT, safeR, safeB,
                barW, barH, gap, false);
    }

    public static int[] computeControlBarPosition(
            int cropL, int cropT, int cropR, int cropB,
            int safeL, int safeT, int safeR, int safeB,
            int barW, int barH, int gap, boolean preferTopRightOnOverlap) {
        int maxX = Math.max(safeL, safeR - barW);
        int maxY = Math.max(safeT, safeB - barH);
        int centerX = (cropL + cropR) / 2 - barW / 2;
        int clampedCenterX = Math.max(safeL, Math.min(maxX, centerX));

        if (cropB + gap + barH <= safeB) {
            return new int[]{clampedCenterX, Math.max(safeT, cropB + gap)};
        }
        if (cropT - gap - barH >= safeT) {
            return new int[]{clampedCenterX, Math.min(maxY, cropT - gap - barH)};
        }
        if (cropR + gap + barW <= safeR) {
            int sideY = Math.max(safeT, Math.min(maxY, cropB - barH));
            return new int[]{Math.max(safeL, cropR + gap), sideY};
        }
        if (cropL - gap - barW >= safeL) {
            int sideY = Math.max(safeT, Math.min(maxY, cropB - barH));
            return new int[]{Math.min(maxX, cropL - gap - barW), sideY};
        }
        if (preferTopRightOnOverlap) {
            return new int[]{maxX, safeT};
        }
        return new int[]{clampedCenterX, maxY};
    }

    public static int[] computeAutoScrollSwipeY(
            int cropTop, int cropBottom, int displayH,
            int topBlockedBottomY, int navBarInsetPx, int minMarginPx) {
        return computeAutoScrollSwipeY(cropTop, cropBottom, displayH, topBlockedBottomY, navBarInsetPx, minMarginPx, 0.34f);
    }

    public static int[] computeAutoScrollSwipeY(
            int cropTop, int cropBottom, int displayH,
            int topBlockedBottomY, int navBarInsetPx, int minMarginPx, float stepRatio) {
        int safeTop = Math.max(cropTop + minMarginPx, topBlockedBottomY + minMarginPx);
        int safeBot = Math.min(cropBottom - minMarginPx, displayH - Math.max(navBarInsetPx, minMarginPx * 2) - minMarginPx);
        if (safeBot - safeTop < Math.max(40, minMarginPx * 2)) {
            safeTop = cropTop + (cropBottom - cropTop) / 5;
            safeBot = cropTop + ((cropBottom - cropTop) * 4) / 5;
        }
        int effSpan = Math.max(1, safeBot - safeTop);
        float clampedRatio = Math.max(0.18f, Math.min(0.45f, stepRatio));
        int step = Math.max(Math.min(effSpan, 80), Math.min(effSpan, Math.round((cropBottom - cropTop) * clampedRatio)));
        int mid = (safeTop + safeBot) / 2;
        int startY = Math.min(safeBot, mid + step / 2);
        int endY = Math.max(safeTop, startY - step);
        return new int[]{startY, endY};
    }

    public static int[] computeRightEdgeShieldRect(
            int cropL, int cropT, int cropR, int cropB,
            int displayW, int displayH, int stripW, int edgeThresholdPx) {
        if (stripW <= 0 || displayW <= stripW * 3 || displayH <= 0) {
            return null;
        }
        if (cropR >= displayW - Math.max(0, edgeThresholdPx)) {
            return new int[]{displayW - stripW, 0, displayW, displayH};
        }
        return null;
    }

    public static float computeAutoScrollTouchX(
            int cropL, int cropR, int displayW,
            float contentSpanLFrac, float contentSpanRFrac,
            int attemptIndex, int startY, int endY,
            int barL, int barT, int barR, int barB,
            int shieldL, int shieldT, int shieldR, int shieldB,
            int marginPx) {
        return computeAutoScrollTouchX(
                cropL, cropR, displayW,
                contentSpanLFrac, contentSpanRFrac,
                attemptIndex, startY, endY,
                barL, barT, barR, barB,
                shieldL, shieldT, shieldR, shieldB,
                0, 0, 0, 0,
                marginPx);
    }

    public static float computeAutoScrollTouchX(
            int cropL, int cropR, int displayW,
            float contentSpanLFrac, float contentSpanRFrac,
            int attemptIndex, int startY, int endY,
            int barL, int barT, int barR, int barB,
            int shieldL, int shieldT, int shieldR, int shieldB,
            int rightShieldL, int rightShieldT, int rightShieldR, int rightShieldB,
            int marginPx) {
        float cropW = Math.max(1f, cropR - cropL);
        float spanL = Math.max(0f, Math.min(1f, contentSpanLFrac));
        float spanR = Math.max(0f, Math.min(1f, contentSpanRFrac));
        if (spanR - spanL < 0.12f) {
            spanL = 0f;
            spanR = 1f;
        }
        float minX = Math.max(4f, cropL + 4f);
        float maxX = Math.min(Math.max(4f, displayW - 4f), cropR - 4f);
        if (maxX < minX) {
            return Math.max(4f, Math.min(Math.max(4f, displayW - 4f), (cropL + cropR) * 0.5f));
        }

        float[] fracs = {0.46f, 0.54f, 0.36f, 0.62f, 0.28f};
        int swipeTop = Math.min(startY, endY);
        int swipeBot = Math.max(startY, endY);
        boolean barOverlapsY = (barR > barL && barB > barT) && barT <= swipeBot && barB >= swipeTop;
        boolean shieldOverlapsY = (shieldR > shieldL && shieldB > shieldT) && shieldT <= swipeBot && shieldB >= swipeTop;
        boolean rightShieldOverlapsY = (rightShieldR > rightShieldL && rightShieldB > rightShieldT)
                && rightShieldT <= swipeBot && rightShieldB >= swipeTop;

        float firstValid = -1f;
        for (int i = 0; i < fracs.length; i++) {
            float f = fracs[(Math.max(0, attemptIndex) + i) % fracs.length];
            float mapped = spanL + (spanR - spanL) * f;
            float cand = cropL + cropW * mapped;
            cand = Math.max(minX, Math.min(maxX, cand));
            if (firstValid < 0f) firstValid = cand;

            boolean hitsBar = barOverlapsY && cand >= barL - marginPx && cand <= barR + marginPx;
            boolean hitsShield = shieldOverlapsY && cand >= shieldL - marginPx && cand <= shieldR + marginPx;
            boolean hitsRightShield = rightShieldOverlapsY
                    && cand >= rightShieldL - marginPx && cand <= rightShieldR + marginPx;
            if (!hitsBar && !hitsShield && !hitsRightShield) {
                return cand;
            }
        }
        return firstValid >= 0f ? firstValid : (minX + maxX) * 0.5f;
    }

    public static float[] computeContentSpanFracs(StitchEngine.FrameFeature feat) {
        if (feat == null) {
            return new float[]{0f, 1f};
        }
        int[] spanCols = StitchEngine.detectOuterFlatPillarboxSpan(feat, feat, StitchEngine.OverlayMask.NONE);
        float sampleStart = 0.02f;
        float sampleSpan = 0.92f;
        float leftFrac = (spanCols[0] <= 0) ? 0f : (sampleStart + sampleSpan * ((float) spanCols[0] / StitchEngine.SAMPLE_COLS));
        float rightFrac = (spanCols[1] >= StitchEngine.SAMPLE_COLS) ? 1f : (sampleStart + sampleSpan * ((float) spanCols[1] / StitchEngine.SAMPLE_COLS));
        return new float[]{leftFrac, rightFrac};
    }

    public static boolean canProbeUncoveredRows(Rect barRect, Rect cropRectPx, int frameHeight, int padPx) {
        if (barRect == null || cropRectPx == null || frameHeight <= 0) return false;
        int exTop = Math.max(0, barRect.top - cropRectPx.top - padPx);
        int exBot = Math.min(frameHeight, barRect.bottom - cropRectPx.top + padPx);
        int uncovered = frameHeight - Math.max(0, exBot - exTop);
        return uncovered >= Math.max(16, frameHeight / 8);
    }

    public static StitchEngine.OverlayMask buildCurrentOverlayMask(
            Rect barRect, Rect cropRectPx, int frameWidth, int frameHeight,
            int topSystemOverlayRows, int bottomSystemOverlayRows,
            boolean overlapsCrop, boolean hiddenBar,
            int padX, int padTop, int padBot) {
        if (!hiddenBar && overlapsCrop && barRect != null && cropRectPx != null) {
            int localL = barRect.left - cropRectPx.left - padX;
            int localT = barRect.top - cropRectPx.top - padTop;
            int localR = barRect.right - cropRectPx.left + padX;
            int localB = barRect.bottom - cropRectPx.top + padBot;
            return StitchEngine.OverlayMask.fromLocalOverlay(
                    frameWidth, frameHeight, topSystemOverlayRows, bottomSystemOverlayRows,
                    localL, localT, localR, localB);
        }
        return new StitchEngine.OverlayMask(topSystemOverlayRows, bottomSystemOverlayRows, -1, -1, -1, -1);
    }
}

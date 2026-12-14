package com.shuatidazi.app.model;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * 轻量空白/纯色截图快速检测器（耗时 <3ms）。
 */
public final class BitmapBlankDetector {
    private BitmapBlankDetector() {}

    public static boolean isLikelyBlankBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return true;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w < 4 || h < 4) return true;

        int stepX = Math.max(1, w / 240);
        int stepY = Math.max(1, h / 240);
        int[] row = new int[w];
        int[] prevRow = new int[w];
        boolean hasPrevRow = false;

        int minR = 255, maxR = 0;
        int minG = 255, maxG = 0;
        int minB = 255, maxB = 0;
        int edgeCount = 0;

        for (int y = 0; y < h; y += stepY) {
            bmp.getPixels(row, 0, w, 0, y, w, 1);
            int prevPx = row[0];
            for (int x = 0; x < w; x += stepX) {
                int px = row[x];
                int r = Color.red(px);
                int g = Color.green(px);
                int b = Color.blue(px);
                if (r < minR) minR = r;
                if (r > maxR) maxR = r;
                if (g < minG) minG = g;
                if (g > maxG) maxG = g;
                if (b < minB) minB = b;
                if (b > maxB) maxB = b;

                if (x > 0) {
                    int dr = Math.abs(r - Color.red(prevPx));
                    int dg = Math.abs(g - Color.green(prevPx));
                    int db = Math.abs(b - Color.blue(prevPx));
                    if (dr >= 18 || dg >= 18 || db >= 18) {
                        edgeCount++;
                    }
                }
                if (hasPrevRow) {
                    int upPx = prevRow[x];
                    int dr = Math.abs(r - Color.red(upPx));
                    int dg = Math.abs(g - Color.green(upPx));
                    int db = Math.abs(b - Color.blue(upPx));
                    if (dr >= 18 || dg >= 18 || db >= 18) {
                        edgeCount++;
                    }
                }
                prevPx = px;
                if (edgeCount >= 4 && (maxR - minR > 16 || maxG - minG > 16 || maxB - minB > 16)) {
                    return false;
                }
            }
            int[] tmp = prevRow;
            prevRow = row;
            row = tmp;
            hasPrevRow = true;
        }

        int maxSpread = Math.max(maxR - minR, Math.max(maxG - minG, maxB - minB));
        return maxSpread <= 14 || edgeCount < 2;
    }
}

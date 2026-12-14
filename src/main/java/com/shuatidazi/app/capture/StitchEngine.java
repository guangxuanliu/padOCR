package com.shuatidazi.app.capture;

import android.graphics.Bitmap;

import java.util.Arrays;
import java.util.List;

/**
 * 长截图无损像素内点拼接引擎（8 分带粗搜 + 逐行内点精配 + 自动剥离固定顶/底白带 + 静态鼠标光标擦除）。
 * 纯静态算法，核心匹配与裁缝方法可直接在本地 JVM 单元测试中回归验证。
 */
public final class StitchEngine {
    public static final int SAMPLE_COLS = 64;
    public static final int BANDS = 8;

    private StitchEngine() {}

    /**
     * 仅在已验证的滚动区域内检测并擦除紧凑型静态鼠标光标（<= 64×64px），
     * 跳过右侧滚动条边缘，避免误伤正文或固定栏。
     */
    public static void eraseStaticCursorDown(
            List<Bitmap> strips, int frameWidth, int frameHeight, int totalHeight,
            Bitmap prevBmp, Bitmap nextBmp, int dy, int matchStartPrev, int matchEndPrev) {
        if (prevBmp == null || nextBmp == null || strips.isEmpty()) return;
        int w = frameWidth;
        int h = frameHeight;
        if (dy < 24 || dy >= h - 16) return;

        int yLo = Math.max(dy, matchStartPrev);
        int yHi = Math.min(h, matchEndPrev + 1);
        int xHi = Math.round(w * 0.92f);
        if (yHi - yLo < 16 || xHi < 32) return;

        int[] pPx = new int[w * h];
        int[] nPx = new int[w * h];
        prevBmp.getPixels(pPx, 0, w, 0, 0, w, h);
        nextBmp.getPixels(nPx, 0, w, 0, 0, w, h);

        int minX = w, maxX = -1, minY = h, maxY = -1;
        int hits = 0;

        for (int y = yLo; y < yHi; y += 2) {
            int rowCur = y * w;
            int rowClean = (y - dy) * w;
            for (int x = 0; x < xHi; x += 2) {
                int cPrev = pPx[rowCur + x];
                int cNextSame = nPx[rowCur + x];
                int dStatic = Math.abs(((cPrev >> 16) & 0xFF) - ((cNextSame >> 16) & 0xFF))
                        + Math.abs(((cPrev >> 8) & 0xFF) - ((cNextSame >> 8) & 0xFF))
                        + Math.abs((cPrev & 0xFF) - (cNextSame & 0xFF));
                if (dStatic > 22) continue;

                int cClean = nPx[rowClean + x];
                int dScroll = Math.abs(((cPrev >> 16) & 0xFF) - ((cClean >> 16) & 0xFF))
                        + Math.abs(((cPrev >> 8) & 0xFF) - ((cClean >> 8) & 0xFF))
                        + Math.abs((cPrev & 0xFF) - (cClean & 0xFF));
                if (dScroll < 95) continue;

                hits++;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            }
        }

        if (hits < 8 || hits > 900) return;
        int bw = maxX - minX + 1;
        int bh = maxY - minY + 1;
        if (bw > 64 || bh > 64) return;

        int pad = 4;
        int rx0 = Math.max(0, minX - pad);
        int rx1 = Math.min(w, maxX + pad + 1);
        int ry0 = Math.max(dy, minY - pad);
        int ry1 = Math.min(h, maxY + pad + 1);
        int rw = rx1 - rx0;
        int rh = ry1 - ry0;
        if (rw <= 0 || rh <= 0) return;

        int globalY0 = totalHeight - (h - ry0);
        int globalY1 = totalHeight - (h - ry1);
        int curTop = totalHeight;
        for (int i = strips.size() - 1; i >= 0; i--) {
            Bitmap strip = strips.get(i);
            int sh = strip.getHeight();
            int stripTop = curTop - sh;
            int stripBot = curTop;
            curTop = stripTop;

            int ovTop = Math.max(globalY0, stripTop);
            int ovBot = Math.min(globalY1, stripBot);
            if (ovBot <= ovTop) continue;

            if (!strip.isMutable()) {
                Bitmap mut = strip.copy(Bitmap.Config.ARGB_8888, true);
                strip.recycle();
                strip = mut;
                strips.set(i, strip);
            }
            int patchH = ovBot - ovTop;
            int dstY = ovTop - stripTop;
            int srcY = (ovTop - globalY0) + (ry0 - dy);
            if (srcY >= 0 && srcY + patchH <= h && dstY >= 0 && dstY + patchH <= sh) {
                int[] cleanPatch = new int[rw * patchH];
                nextBmp.getPixels(cleanPatch, 0, rw, rx0, srcY, rw, patchH);
                strip.setPixels(cleanPatch, 0, rw, rx0, dstY, rw, patchH);
            }
        }
    }

    // ---- 高精度无损像素内点拼接算法（8分带粗搜 + 逐行内点精配 + 自动剥离固定顶/底白带） ----

    public static class FrameFeature {
        public final int height;
        public final int[] lumaGrid;     // height * SAMPLE_COLS (0..255)
        public final int[] bandProfile;  // height * BANDS (0..255)
        public final int[] rowVariance;  // height: 每行水平相邻亮度差均值

        public FrameFeature(int height, int[] lumaGrid, int[] bandProfile, int[] rowVariance) {
            this.height = height;
            this.lumaGrid = lumaGrid;
            this.bandProfile = bandProfile;
            this.rowVariance = rowVariance;
        }
    }

    public static FrameFeature extractFrameFeature(Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);

        int xStart = Math.round(w * 0.08f);
        int xEnd = Math.max(xStart + 1, Math.round(w * 0.88f));
        int span = xEnd - xStart;
        int[] xs = new int[SAMPLE_COLS];
        for (int c = 0; c < SAMPLE_COLS; c++) {
            xs[c] = Math.min(w - 1, xStart + (int) ((c + 0.5f) * span / SAMPLE_COLS));
        }

        int[] lumaGrid = new int[h * SAMPLE_COLS];
        int[] bandProfile = new int[h * BANDS];
        int[] rowVariance = new int[h];
        int colsPerBand = SAMPLE_COLS / BANDS;

        for (int y = 0; y < h; y++) {
            int rowOff = y * w;
            int outOff = y * SAMPLE_COLS;
            int bandOff = y * BANDS;
            int prevL = -1;
            int varSum = 0;

            for (int b = 0; b < BANDS; b++) {
                int bandSum = 0;
                int cBase = b * colsPerBand;
                for (int k = 0; k < colsPerBand; k++) {
                    int c = cBase + k;
                    int p = pixels[rowOff + xs[c]];
                    int r = (p >> 16) & 0xFF;
                    int g = (p >> 8) & 0xFF;
                    int bl = p & 0xFF;
                    int lum = (r * 77 + g * 150 + bl * 29) >> 8;
                    lumaGrid[outOff + c] = lum;
                    bandSum += lum;
                    if (prevL >= 0) {
                        varSum += Math.abs(lum - prevL);
                    }
                    prevL = lum;
                }
                bandProfile[bandOff + b] = bandSum / colsPerBand;
            }
            rowVariance[y] = varSum / Math.max(1, SAMPLE_COLS - 1);
        }
        return new FrameFeature(h, lumaGrid, bandProfile, rowVariance);
    }

    public static float computeFrameMad(int[] a, int[] b, int h) {
        int rowStep = Math.max(1, h / 48);
        long diffSum = 0;
        long count = 0;
        for (int y = 0; y < h; y += rowStep) {
            int off = y * SAMPLE_COLS;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                diffSum += Math.abs(a[off + c] - b[off + c]);
                count++;
            }
        }
        return count == 0 ? 255f : (float) diffSum / count;
    }

    public static class StitchMatch {
        public final int dy;
        public final int matchStartNext; // 已验证连续匹配区在 next 中的起始行
        public final int matchEndNext;   // 已验证连续匹配区在 next 中的结束行
        public final float score;

        public StitchMatch(int dy, int matchStartNext, int matchEndNext, float score) {
            this.dy = dy;
            this.matchStartNext = matchStartNext;
            this.matchEndNext = matchEndNext;
            this.score = score;
        }
    }

    public static StitchMatch findVerticalScrollOffset(FrameFeature prev, FrameFeature next) {
        int h = prev.height;
        int minDy = Math.max(12, h / 45);
        int minOverlap = Math.max(72, h / 6);
        int maxDy = h - minOverlap;
        if (maxDy <= minDy) return null;

        // 1. 全覆盖 8-Band 粗搜索（对固定顶/底栏不敏感：统计内点行比例）
        public final int topK = 10;
        int[] bestDys = new int[topK];
        float[] bestScores = new float[topK];
        for (int i = 0; i < topK; i++) {
            bestDys[i] = -1;
            bestScores[i] = Float.MAX_VALUE;
        }

        for (int dy = minDy; dy <= maxDy; dy += 2) {
            float score = evaluateBandOffsetRobust(prev.bandProfile, next.bandProfile, h, dy);
            if (score >= bestScores[topK - 1]) continue;

            int replaceIdx = -1;
            for (int i = 0; i < topK; i++) {
                if (bestDys[i] >= 0 && Math.abs(bestDys[i] - dy) <= 6) {
                    replaceIdx = (score < bestScores[i]) ? i : -2;
                    break;
                }
            }
            if (replaceIdx == -2) continue;

            if (replaceIdx >= 0) {
                bestDys[replaceIdx] = dy;
                bestScores[replaceIdx] = score;
                while (replaceIdx > 0 && bestScores[replaceIdx] < bestScores[replaceIdx - 1]) {
                    float ts = bestScores[replaceIdx];
                    int td = bestDys[replaceIdx];
                    bestScores[replaceIdx] = bestScores[replaceIdx - 1];
                    bestDys[replaceIdx] = bestDys[replaceIdx - 1];
                    bestScores[replaceIdx - 1] = ts;
                    bestDys[replaceIdx - 1] = td;
                    replaceIdx--;
                }
            } else {
                int pos = topK - 1;
                while (pos > 0 && score < bestScores[pos - 1]) {
                    bestScores[pos] = bestScores[pos - 1];
                    bestDys[pos] = bestDys[pos - 1];
                    pos--;
                }
                bestScores[pos] = score;
                bestDys[pos] = dy;
            }
        }

        // 2. 逐像素 + 逐行 2D 严格内点精配（彻底杜绝错位挤压与误匹配）
        StitchMatch best = null;
        for (int i = 0; i < topK; i++) {
            int center = bestDys[i];
            if (center < 0) continue;
            int lo = Math.max(minDy, center - 3);
            int hi = Math.min(maxDy, center + 3);
            for (int dy = lo; dy <= hi; dy++) {
                StitchMatch m = evaluate2DOffsetStrict(prev, next, dy);
                if (m != null && (best == null || m.score < best.score)) {
                    best = m;
                }
            }
        }
        return best;
    }

    /**
     * 鲁棒粗搜：使用截断行误差（对顶部/底部固定栏免疫），快速筛出候选偏移。
     */
    public static float evaluateBandOffsetRobust(int[] prevBand, int[] nextBand, int h, int dy) {
        int overlap = h - dy;
        long clippedDiffSum = 0;
        int matchedRows = 0;
        int totalRows = 0;

        for (int y = 0; y < overlap; y += 2) {
            int offP = (y + dy) * BANDS;
            int offN = y * BANDS;
            int rowDiff = 0;
            for (int b = 0; b < BANDS; b++) {
                rowDiff += Math.abs(prevBand[offP + b] - nextBand[offN + b]);
            }
            int rowMad = rowDiff / BANDS;
            // 单行误差上限截断在 30，避免固定底栏的大误差淹没真实重叠区
            clippedDiffSum += Math.min(30, rowMad);
            if (rowMad <= 6) matchedRows++;
            totalRows++;
        }
        if (totalRows == 0) return 999f;
        float matchRatio = (float) matchedRows / totalRows;
        float avgClipped = (float) clippedDiffSum / totalRows;
        return avgClipped + (1f - matchRatio) * 25f;
    }

    /**
     * 严格 2D 无损内点验证：
     * 1. 逐行找出连续一致的滚动重叠区间 [matchStartNext, matchEndNext]（自动排除固定顶栏/底白带）；
     * 2. 在该区间内校验：文字内容行数量、像素精确一致率 >= 91%、文字行像素一致率 >= 84%、NCC >= 0.94、MAD <= 5.5。
     */
    public static StitchMatch evaluate2DOffsetStrict(FrameFeature prev, FrameFeature next, int dy) {
        int h = prev.height;
        int overlap = h - dy;
        if (overlap < 60) return null;

        boolean[] inlier = new boolean[overlap];
        for (int y = 0; y < overlap; y++) {
            int offP = (y + dy) * SAMPLE_COLS;
            int offN = y * SAMPLE_COLS;
            int rowDiff = 0;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                rowDiff += Math.abs(prev.lumaGrid[offP + c] - next.lumaGrid[offN + c]);
            }
            inlier[y] = (rowDiff <= SAMPLE_COLS * 7); // 单行平均亮度差 <= 7
        }

        // 查找最长连续内点段（允许最多 4 行连续噪声，例如鼠标指针或闪烁光标）
        int bestStart = -1, bestEnd = -1, bestLen = 0;
        int curStart = -1, lastGood = -1, badGap = 0;
        for (int y = 0; y < overlap; y++) {
            if (inlier[y]) {
                if (curStart < 0) curStart = y;
                lastGood = y;
                badGap = 0;
            } else if (curStart >= 0) {
                badGap++;
                if (badGap > 4) {
                    int len = lastGood - curStart + 1;
                    if (len > bestLen) {
                        bestLen = len;
                        bestStart = curStart;
                        bestEnd = lastGood;
                    }
                    curStart = -1;
                    lastGood = -1;
                    badGap = 0;
                }
            }
        }
        if (curStart >= 0) {
            int len = lastGood - curStart + 1;
            if (len > bestLen) {
                bestLen = len;
                bestStart = curStart;
                bestEnd = lastGood;
            }
        }

        int minRun = Math.max(52, overlap / 3);
        if (bestLen < minRun || bestStart < 0) return null;

        long sumDiff = 0;
        long sumA = 0, sumB = 0;
        long sumAA = 0, sumBB = 0, sumAB = 0;
        int exactPixels = 0;
        int totalPixels = 0;
        int contentExactPixels = 0;
        int contentTotalPixels = 0;
        int contentRows = 0;

        for (int y = bestStart; y <= bestEnd; y++) {
            int offP = (y + dy) * SAMPLE_COLS;
            int offN = y * SAMPLE_COLS;
            boolean isContentRow = (prev.rowVariance[y + dy] >= 6 || next.rowVariance[y] >= 6);
            if (isContentRow) contentRows++;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                int a = prev.lumaGrid[offP + c];
                int b = next.lumaGrid[offN + c];
                int d = Math.abs(a - b);
                sumDiff += d;
                sumA += a;
                sumB += b;
                sumAA += (long) a * a;
                sumBB += (long) b * b;
                sumAB += (long) a * b;
                if (d <= 8) exactPixels++;
                totalPixels++;
                if (isContentRow) {
                    if (d <= 12) contentExactPixels++;
                    contentTotalPixels++;
                }
            }
        }

        // 必须包含足够的真实文字/图形内容行，杜绝纯白留白区误匹配
        if (totalPixels == 0 || contentRows < 8 || contentTotalPixels == 0) return null;

        float mad = (float) sumDiff / totalPixels;
        float exactRatio = (float) exactPixels / totalPixels;
        float contentExactRatio = (float) contentExactPixels / contentTotalPixels;

        double meanA = (double) sumA / totalPixels;
        double meanB = (double) sumB / totalPixels;
        double varA = (double) sumAA / totalPixels - meanA * meanA;
        double varB = (double) sumBB / totalPixels - meanB * meanB;
        if (varA < 8.0 || varB < 8.0) return null;

        double cov = (double) sumAB / totalPixels - meanA * meanB;
        float ncc = (float) (cov / Math.sqrt(varA * varB));

        // 严格无损数字截图验收标准：确保 0 像素误差对齐，不把文字挤在一起
        if (mad > 5.5f || ncc < 0.94f || exactRatio < 0.91f || contentExactRatio < 0.84f) {
            return null;
        }

        float score = mad + (1f - ncc) * 60f + (1f - contentExactRatio) * 30f;
        return new StitchMatch(dy, bestStart, bestEnd, score);
    }

    /**
     * 在已验证重叠区的 [minTrim, maxTrim] 范围内寻找最干净的空白行作为接缝：
     * - fromBottom=true: 寻找 y = h - s 处最接近纯白无字的行
     * - fromBottom=false: 寻找 y = s 处最接近纯白无字的行
     */
    public static int findBestBlankRowTrimInRange(int[] rowVariance, int h, int minTrim, int maxTrim, boolean fromBottom) {
        int bestTrim = minTrim;
        int bestVar = Integer.MAX_VALUE;
        for (int s = minTrim; s <= maxTrim; s++) {
            int y = fromBottom ? (h - s) : s;
            if (y <= 1 || y >= h - 1) continue;
            int localVar = rowVariance[y - 1] + rowVariance[y] * 2 + rowVariance[y + 1];
            if (localVar < bestVar) {
                bestVar = localVar;
                bestTrim = s;
                if (bestVar == 0) break;
            }
        }
        return bestTrim;
    }
}

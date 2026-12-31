package com.shuatidazi.app.capture;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 长截图无损像素内点拼接引擎（内容加权多带粗搜 + 逐行内点精配 + 稀疏文字/长空白跨区续接 + 自动剥离固定顶/底栏 + 静态鼠标光标擦除）。
 * 纯静态算法，核心匹配与裁缝方法可直接在本地 JVM 单元测试中回归验证。
 */
public final class StitchEngine {
    public static final int SAMPLE_COLS = 96;
    public static final int BANDS = 12;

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

    // ---- 高精度无损像素内点拼接算法（内容加权多带粗搜 + 逐行内点精配 + 稀疏文字/长空白跨区续接） ----

    public static class FrameFeature {
        public final int height;
        public final int[] lumaGrid;            // height * SAMPLE_COLS (0..255)
        public final int[] bandProfile;         // height * BANDS (0..255)
        public final int[] rowVariance;         // height: 每行水平相邻亮度差均值
        public final int[] rowMeanLuma;         // height: 每行平均亮度 (0..255)
        public final int[] rowContrast;         // height: 每行 maxLuma - minLuma (0..255)
        public final int[] rowBgLuma;           // height: 每行主背景亮度 (0..255)
        public final boolean[] rowHasDominantBg;// height: 是否存在占主导的纯色背景 (>=40/96 列接近 rowBgLuma)
        public final int[] rowHorizTransitions; // height: 相邻列亮度跳变 >= 20 的次数
        public final boolean[] texturedRow;     // height: 是否含真实横向文字/图形纹理 (>=4 次跳变)
        public final boolean[] contentRow;      // height: 是否包含真实文字/图形/分隔线特征

        public FrameFeature(int height, int[] lumaGrid, int[] bandProfile, int[] rowVariance) {
            this.height = height;
            this.lumaGrid = lumaGrid;
            this.bandProfile = bandProfile;
            this.rowVariance = rowVariance;
            this.rowMeanLuma = new int[height];
            this.rowContrast = new int[height];
            this.rowBgLuma = new int[height];
            this.rowHasDominantBg = new boolean[height];
            this.rowHorizTransitions = new int[height];
            this.texturedRow = new boolean[height];
            this.contentRow = new boolean[height];

            int[] hist = new int[16];
            for (int y = 0; y < height; y++) {
                int off = y * SAMPLE_COLS;
                int sum = 0;
                int minL = 255;
                int maxL = 0;
                int prevL = -1;
                int trans = 0;
                Arrays.fill(hist, 0);
                for (int c = 0; c < SAMPLE_COLS; c++) {
                    int lum = lumaGrid[off + c];
                    sum += lum;
                    if (lum < minL) minL = lum;
                    if (lum > maxL) maxL = lum;
                    if (prevL >= 0 && Math.abs(lum - prevL) >= 20) trans++;
                    prevL = lum;
                    hist[Math.max(0, Math.min(15, lum >> 4))]++;
                }
                rowMeanLuma[y] = sum / SAMPLE_COLS;
                rowContrast[y] = maxL - minL;
                rowHorizTransitions[y] = trans;
                texturedRow[y] = (trans >= 4);

                int bestBin = 0;
                int bestCount = -1;
                for (int b = 0; b < 16; b++) {
                    if (hist[b] > bestCount) {
                        bestCount = hist[b];
                        bestBin = b;
                    }
                }
                int bgSum = 0;
                int bgCount = 0;
                for (int c = 0; c < SAMPLE_COLS; c++) {
                    int lum = lumaGrid[off + c];
                    int bin = Math.max(0, Math.min(15, lum >> 4));
                    if (Math.abs(bin - bestBin) <= 1) {
                        bgSum += lum;
                        bgCount++;
                    }
                }
                rowBgLuma[y] = (bgCount > 0) ? (bgSum / bgCount) : rowMeanLuma[y];
                int tightBgCount = 0;
                int leftBgCount = 0;
                int rightBgCount = 0;
                int halfCols = SAMPLE_COLS / 2;
                int rowBg = rowBgLuma[y];
                for (int c = 0; c < SAMPLE_COLS; c++) {
                    if (Math.abs(lumaGrid[off + c] - rowBg) <= 18) {
                        tightBgCount++;
                        if (c < halfCols) leftBgCount++;
                        else rightBgCount++;
                    }
                }
                rowHasDominantBg[y] = (tightBgCount >= 46 && leftBgCount >= 15 && rightBgCount >= 15);
            }
            boolean[] hasHoriz = new boolean[height];
            for (int y = 0; y < height; y++) {
                hasHoriz[y] = (rowVariance[y] >= 3) || (rowContrast[y] >= 24);
            }
            for (int y = 0; y < height; y++) {
                // 仅在纯色分隔线/色块边界按垂直跳变标记内容行，避免将紧邻正文的纯白空白行误标为内容行
                boolean hasVertEdge = !hasHoriz[y] && (
                        (y > 0 && !hasHoriz[y - 1] && Math.abs(rowMeanLuma[y] - rowMeanLuma[y - 1]) >= 12)
                                || (y + 1 < height && !hasHoriz[y + 1] && Math.abs(rowMeanLuma[y] - rowMeanLuma[y + 1]) >= 12));
                contentRow[y] = hasHoriz[y] || hasVertEdge;
            }
        }
    }

    public static FrameFeature extractFrameFeature(Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);

        // 保留左侧题号/选项区（2% 起），仅避开最右侧 6% 滚动条区域
        int xStart = Math.round(w * 0.02f);
        int xEnd = Math.max(xStart + 1, Math.round(w * 0.94f));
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

    /**
     * 检测帧左右外侧的纯色静态黑边/白边（如平板横屏全屏微信小程序居中竖栏），
     * 返回有效内容列区间 [leftCol, rightCol)。若无显著纯色外边，返回 [0, SAMPLE_COLS)。
     */
    public static int[] detectOuterFlatPillarboxSpan(FrameFeature prev, FrameFeature next, OverlayMask rawMask) {
        if (prev == null || next == null || prev.height != next.height || prev.height <= 0) {
            return new int[]{0, SAMPLE_COLS};
        }
        OverlayMask mask = (rawMask == null) ? OverlayMask.NONE : rawMask;
        int h = prev.height;
        int yLo = Math.min(h / 2, mask.topIgnoreRows);
        int yHi = h - Math.min(h / 2, mask.bottomIgnoreRows);
        if (yHi - yLo < 40) {
            yLo = 0;
            yHi = h;
        }
        int rowStep = Math.max(1, (yHi - yLo) / 120);

        int[] minPrev = new int[SAMPLE_COLS];
        int[] maxPrev = new int[SAMPLE_COLS];
        int[] minNext = new int[SAMPLE_COLS];
        int[] maxNext = new int[SAMPLE_COLS];
        long[] sumPrev = new long[SAMPLE_COLS];
        long[] diffSum = new long[SAMPLE_COLS];
        int[] counts = new int[SAMPLE_COLS];
        Arrays.fill(minPrev, 255);
        Arrays.fill(minNext, 255);

        for (int y = yLo; y < yHi; y += rowStep) {
            int off = y * SAMPLE_COLS;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (mask.isOccluded(y, c)) continue;
                int a = prev.lumaGrid[off + c];
                int b = next.lumaGrid[off + c];
                if (a < minPrev[c]) minPrev[c] = a;
                if (a > maxPrev[c]) maxPrev[c] = a;
                if (b < minNext[c]) minNext[c] = b;
                if (b > maxNext[c]) maxNext[c] = b;
                sumPrev[c] += a;
                diffSum[c] += Math.abs(a - b);
                counts[c]++;
            }
        }

        boolean[] flatStatic = new boolean[SAMPLE_COLS];
        int[] meanPrev = new int[SAMPLE_COLS];
        for (int c = 0; c < SAMPLE_COLS; c++) {
            if (counts[c] < 4) continue;
            meanPrev[c] = (int) (sumPrev[c] / counts[c]);
            float sameMad = (float) diffSum[c] / counts[c];
            int vertRange = Math.max(maxPrev[c] - minPrev[c], maxNext[c] - minNext[c]);
            flatStatic[c] = (vertRange <= 12) && (sameMad <= 2.0f);
        }

        int leftEnd = 0;
        if (flatStatic[0]) {
            int ref = meanPrev[0];
            while (leftEnd < SAMPLE_COLS && flatStatic[leftEnd] && Math.abs(meanPrev[leftEnd] - ref) <= 12) {
                leftEnd++;
            }
        }

        int rightStart = SAMPLE_COLS;
        if (flatStatic[SAMPLE_COLS - 1]) {
            int ref = meanPrev[SAMPLE_COLS - 1];
            while (rightStart > leftEnd && flatStatic[rightStart - 1] && Math.abs(meanPrev[rightStart - 1] - ref) <= 12) {
                rightStart--;
            }
        }

        if (rightStart - leftEnd < 16) {
            return new int[]{0, SAMPLE_COLS};
        }

        int innerDynamicCols = 0;
        long innerSum = 0;
        int innerCnt = 0;
        for (int c = leftEnd; c < rightStart; c++) {
            if (counts[c] < 4) continue;
            float sameMad = (float) diffSum[c] / counts[c];
            int vertRange = Math.max(maxPrev[c] - minPrev[c], maxNext[c] - minNext[c]);
            if (vertRange >= 16 || sameMad >= 4.0f) {
                innerDynamicCols++;
            }
            innerSum += meanPrev[c];
            innerCnt++;
        }
        if (innerDynamicCols < 2 || innerCnt <= 0) {
            return new int[]{0, SAMPLE_COLS};
        }

        int rightWidth = SAMPLE_COLS - rightStart;
        // Case 1：左右两侧均有宽纯色静态边（例如横屏全屏居中竖栏小程序）
        if (leftEnd >= 6 && rightWidth >= 6) {
            return new int[]{leftEnd, rightStart};
        }

        // Case 2：单侧存在与内容区明显反差的宽纯色静态留边
        if (leftEnd >= 16 || rightWidth >= 16) {
            int innerMean = (int) (innerSum / innerCnt);
            int resL = 0;
            int resR = SAMPLE_COLS;
            if (leftEnd >= 16) {
                long sideSum = 0;
                for (int c = 0; c < leftEnd; c++) sideSum += meanPrev[c];
                int sideMean = (int) (sideSum / leftEnd);
                if (Math.abs(sideMean - innerMean) >= 30 && (resR - leftEnd) >= 16) {
                    resL = leftEnd;
                }
            }
            if (rightWidth >= 16) {
                long sideSum = 0;
                for (int c = rightStart; c < SAMPLE_COLS; c++) sideSum += meanPrev[c];
                int sideMean = (int) (sideSum / rightWidth);
                if (Math.abs(sideMean - innerMean) >= 30 && (rightStart - resL) >= 16) {
                    resR = rightStart;
                }
            }
            if (resR - resL >= 16) {
                return new int[]{resL, resR};
            }
        }
        return new int[]{0, SAMPLE_COLS};
    }

    /**
     * 计算两帧在有效内容列（剥离外侧纯色黑/白边与遮挡矩形）上的平均绝对亮度差。
     */
    public static float computeActiveFrameMad(FrameFeature prev, FrameFeature next, OverlayMask rawMask) {
        if (prev == null || next == null || prev.height != next.height || prev.height <= 0) {
            return 255f;
        }
        OverlayMask mask = (rawMask == null) ? OverlayMask.NONE : rawMask;
        int h = prev.height;
        int[] span = detectOuterFlatPillarboxSpan(prev, next, mask);
        int cStart = span[0];
        int cEnd = span[1];
        int yStart = Math.max(0, Math.min(h, mask.topIgnoreRows));
        int yEnd = Math.max(yStart, h - Math.max(0, mask.bottomIgnoreRows));
        if (yEnd - yStart < 24) {
            yStart = 0;
            yEnd = h;
        }
        int rowStep = Math.max(1, (yEnd - yStart) / 48);
        long diffSum = 0;
        long count = 0;
        for (int y = yStart; y < yEnd; y += rowStep) {
            int off = y * SAMPLE_COLS;
            for (int c = cStart; c < cEnd; c++) {
                if (mask.isOccluded(y, c)) continue;
                diffSum += Math.abs(prev.lumaGrid[off + c] - next.lumaGrid[off + c]);
                count++;
            }
        }
        if (count == 0) {
            return computeFrameMad(prev.lumaGrid, next.lumaGrid, h);
        }
        return (float) diffSum / count;
    }

    /**
     * 计算两帧亮度网格在未遮挡区域的平均绝对差（跳过 [excludeTop, excludeBottom) 行区间）。
     * 用于悬浮工具栏与截屏选区重叠时的“无隐藏变更探测”，避免空闲轮询导致工具栏反复闪烁。
     * 若未遮挡行数不足，返回 -1f。
     */
    public static float computeFrameMadExcludingRows(
            int[] a, int[] b, int h, int excludeTop, int excludeBottom) {
        if (a == null || b == null || h <= 0) return -1f;
        int exTop = Math.max(0, Math.min(h, excludeTop));
        int exBot = Math.max(exTop, Math.min(h, excludeBottom));
        int uncoveredRows = h - (exBot - exTop);
        if (uncoveredRows < Math.max(16, h / 8)) {
            return -1f;
        }
        int rowStep = Math.max(1, uncoveredRows / 48);
        long diffSum = 0;
        long count = 0;
        int seen = 0;
        for (int y = 0; y < h; y++) {
            if (y >= exTop && y < exBot) continue;
            if ((seen++ % rowStep) != 0) continue;
            int off = y * SAMPLE_COLS;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                diffSum += Math.abs(a[off + c] - b[off + c]);
                count++;
            }
        }
        return count == 0 ? -1f : (float) diffSum / count;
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

    public static class BlankBridgeResult {
        public final boolean isPureBlankPassThrough;
        public final int bgLuma;
        public final StitchMatch match;
        public final int staticTop;
        public final int staticBot;

        private BlankBridgeResult(boolean isPureBlankPassThrough, int bgLuma,
                                  StitchMatch match, int staticTop, int staticBot) {
            this.isPureBlankPassThrough = isPureBlankPassThrough;
            this.bgLuma = bgLuma;
            this.match = match;
            this.staticTop = staticTop;
            this.staticBot = staticBot;
        }

        public static BlankBridgeResult passThrough(int bgLuma) {
            return new BlankBridgeResult(true, bgLuma, null, 0, 0);
        }

        public static BlankBridgeResult bridged(int bgLuma, StitchMatch match, int staticTop, int staticBot) {
            return new BlankBridgeResult(false, bgLuma, match, staticTop, staticBot);
        }
    }

    /**
     * 悬浮控件与系统栏遮挡掩码：
     * - [topIgnoreRows, h - bottomIgnoreRows)：剔除状态栏、刘海与底部手势小白条；
     * - [rectTopRow, rectBotRow) × [rectLeftCol, rectRightCol)：剔除不隐藏的悬浮工具栏矩形。
     */
    public static final class OverlayMask {
        public static final OverlayMask NONE = new OverlayMask(0, 0, -1, -1, -1, -1);
        public final int topIgnoreRows;
        public final int bottomIgnoreRows;
        public final int rectLeftCol;
        public final int rectRightCol;
        public final int rectTopRow;
        public final int rectBotRow;

        public OverlayMask(int topIgnoreRows, int bottomIgnoreRows,
                           int rectLeftCol, int rectRightCol, int rectTopRow, int rectBotRow) {
            this.topIgnoreRows = Math.max(0, topIgnoreRows);
            this.bottomIgnoreRows = Math.max(0, bottomIgnoreRows);
            this.rectLeftCol = rectLeftCol;
            this.rectRightCol = rectRightCol;
            this.rectTopRow = rectTopRow;
            this.rectBotRow = rectBotRow;
        }

        public static OverlayMask fromLocalOverlay(
                int frameW, int frameH, int topIgnoreRows, int bottomIgnoreRows,
                int barLocalL, int barLocalT, int barLocalR, int barLocalB) {
            if (frameW <= 0 || frameH <= 0 || barLocalR <= barLocalL || barLocalB <= barLocalT) {
                return new OverlayMask(topIgnoreRows, bottomIgnoreRows, -1, -1, -1, -1);
            }
            int xStart = Math.round(frameW * 0.02f);
            int xEnd = Math.max(xStart + 1, Math.round(frameW * 0.94f));
            int span = Math.max(1, xEnd - xStart);
            int colL = (int) Math.floor(((float) (barLocalL - xStart) * SAMPLE_COLS) / span);
            int colR = (int) Math.ceil(((float) (barLocalR - xStart) * SAMPLE_COLS) / span);
            colL = Math.max(0, Math.min(SAMPLE_COLS, colL));
            colR = Math.max(colL, Math.min(SAMPLE_COLS, colR));
            int rowT = Math.max(0, Math.min(frameH, barLocalT));
            int rowB = Math.max(rowT, Math.min(frameH, barLocalB));
            if (colL >= colR || rowT >= rowB) {
                return new OverlayMask(topIgnoreRows, bottomIgnoreRows, -1, -1, -1, -1);
            }
            return new OverlayMask(topIgnoreRows, bottomIgnoreRows, colL, colR, rowT, rowB);
        }

        public boolean hasRect() {
            return rectLeftCol < rectRightCol && rectTopRow < rectBotRow;
        }

        public boolean isOccluded(int row, int col) {
            return rectLeftCol < rectRightCol
                    && row >= rectTopRow && row < rectBotRow
                    && col >= rectLeftCol && col < rectRightCol;
        }
    }

    /**
     * 两帧间检测到的静态边界掩码：
     * - [effTop, effBot)：剥离顶部/底部固定栏后的有效滚动行区间；
     * - activeCol[c]：剔除带纹理的固定侧边栏后的有效滚动列；
     * - activeBand[b]：粗搜时参与打分的有效列带。
     */
    public static final class StaticBounds {
        public final int effTop;
        public final int effBot;
        public final boolean[] activeCol;
        public final int activeColCount;
        public final boolean[] activeBand;
        private final int fullHeight;

        public StaticBounds(int fullHeight, int effTop, int effBot,
                            boolean[] activeCol, int activeColCount, boolean[] activeBand) {
            this.fullHeight = fullHeight;
            this.effTop = effTop;
            this.effBot = effBot;
            this.activeCol = activeCol;
            this.activeColCount = activeColCount;
            this.activeBand = activeBand;
        }

        public boolean hasStaticMask() {
            return effTop > 0 || effBot < fullHeight || activeColCount < SAMPLE_COLS;
        }

        public static StaticBounds fullFrame(int h) {
            return withVerticalMargins(h, 0, 0);
        }

        public static StaticBounds withVerticalMargins(int h, int topIgnore, int bottomIgnore) {
            int effTop = Math.max(0, Math.min(h, topIgnore));
            int effBot = Math.max(effTop, h - Math.max(0, bottomIgnore));
            if (effBot - effTop < 60 && h >= 60) {
                effTop = 0;
                effBot = h;
            }
            boolean[] cols = new boolean[SAMPLE_COLS];
            Arrays.fill(cols, true);
            boolean[] bands = new boolean[BANDS];
            Arrays.fill(bands, true);
            return new StaticBounds(h, effTop, effBot, cols, SAMPLE_COLS, bands);
        }
    }

    /** 滚动历史检查点（用于大幅往回滚超过上一帧锚点时的精确回滚对齐）。 */
    public static final class Checkpoint {
        public final int addedHeight;
        public final FrameFeature feature;

        public Checkpoint(int addedHeight, FrameFeature feature) {
            this.addedHeight = addedHeight;
            this.feature = feature;
        }
    }

    private static boolean isStaticRow(FrameFeature prev, FrameFeature next, int y, OverlayMask mask) {
        return isStaticRowInSpan(prev, next, y, mask, 0, SAMPLE_COLS);
    }

    private static boolean isStaticRowInSpan(
            FrameFeature prev, FrameFeature next, int y, OverlayMask mask, int cStart, int cEnd) {
        int off = y * SAMPLE_COLS;
        int same = 0;
        int avail = 0;
        for (int c = cStart; c < cEnd; c++) {
            if (mask.isOccluded(y, c)) continue;
            avail++;
            if (Math.abs(prev.lumaGrid[off + c] - next.lumaGrid[off + c]) <= 8) {
                same++;
            }
        }
        int minAvail = Math.min(16, Math.max(8, (cEnd - cStart) / 2));
        return avail >= minAvail && same * 100 >= avail * 88;
    }

    public static StaticBounds detectStaticBounds(FrameFeature prev, FrameFeature next) {
        return detectStaticBounds(prev, next, OverlayMask.NONE);
    }

    private static int[] detectVerticalStaticBoundsInSpan(
            FrameFeature prev, FrameFeature next, OverlayMask mask, int cStart, int cEnd) {
        int h = prev.height;
        boolean hasSpan = (cStart > 0 || cEnd < SAMPLE_COLS);
        int maxStaticY = (h * 35) / 100;
        int baseTop = Math.min(h / 2, mask.topIgnoreRows);
        int baseBot = Math.min(h / 2, mask.bottomIgnoreRows);

        int staticTop = baseTop;
        int badRun = 0;
        for (int y = baseTop; y < maxStaticY; y++) {
            if (isStaticRowInSpan(prev, next, y, mask, cStart, cEnd)) {
                badRun = 0;
                boolean hasContent = hasSpan
                        ? hasUnoccludedContentInSpan(prev, y, cStart, cEnd, mask)
                        : (prev.contentRow[y] || prev.rowContrast[y] >= 18 || prev.rowVariance[y] >= 3);
                if (hasContent) {
                    staticTop = y + 1;
                }
            } else {
                badRun++;
                if (badRun > 4) break;
            }
        }

        int staticBot = baseBot;
        badRun = 0;
        for (int y = h - 1 - baseBot; y >= h - maxStaticY; y--) {
            if (isStaticRowInSpan(prev, next, y, mask, cStart, cEnd)) {
                badRun = 0;
                boolean hasContent = hasSpan
                        ? hasUnoccludedContentInSpan(prev, y, cStart, cEnd, mask)
                        : (prev.contentRow[y] || prev.rowContrast[y] >= 18 || prev.rowVariance[y] >= 3);
                if (hasContent) {
                    staticBot = h - y;
                }
            } else {
                badRun++;
                if (badRun > 4) break;
            }
        }

        int effH = (h - staticBot) - staticTop;
        if (effH < Math.max(60, h / 4)) {
            staticTop = baseTop;
            staticBot = baseBot;
            if ((h - staticBot) - staticTop < 60) {
                staticTop = 0;
                staticBot = 0;
            }
        }
        return new int[]{staticTop, h - staticBot};
    }

    private static boolean[] buildActiveBands(boolean[] activeCol) {
        boolean[] activeBand = new boolean[BANDS];
        int colsPerBand = SAMPLE_COLS / BANDS;
        int activeBandCount = 0;
        for (int b = 0; b < BANDS; b++) {
            int cnt = 0;
            int base = b * colsPerBand;
            for (int k = 0; k < colsPerBand; k++) {
                if (activeCol[base + k]) cnt++;
            }
            if (cnt >= 4) {
                activeBand[b] = true;
                activeBandCount++;
            }
        }
        if (activeBandCount < 4) {
            for (int b = 0; b < BANDS; b++) {
                if (activeBand[b]) continue;
                int cnt = 0;
                int base = b * colsPerBand;
                for (int k = 0; k < colsPerBand; k++) {
                    if (activeCol[base + k]) cnt++;
                }
                if (cnt >= 2) {
                    activeBand[b] = true;
                    activeBandCount++;
                }
            }
        }
        if (activeBandCount < 2) {
            for (int b = 0; b < BANDS; b++) {
                if (activeBand[b]) continue;
                int cnt = 0;
                int base = b * colsPerBand;
                for (int k = 0; k < colsPerBand; k++) {
                    if (activeCol[base + k]) cnt++;
                }
                if (cnt >= 1) {
                    activeBand[b] = true;
                    activeBandCount++;
                }
            }
        }
        if (activeBandCount == 0) {
            Arrays.fill(activeBand, true);
        }
        return activeBand;
    }

    public static StaticBounds detectStaticBounds(FrameFeature prev, FrameFeature next, OverlayMask rawMask) {
        if (prev == null || next == null || prev.height != next.height || prev.height <= 0) {
            return StaticBounds.fullFrame(prev == null ? 0 : prev.height);
        }
        OverlayMask mask = (rawMask == null) ? OverlayMask.NONE : rawMask;
        int h = prev.height;
        int[] pillarSpan = detectOuterFlatPillarboxSpan(prev, next, mask);
        int pStart = pillarSpan[0];
        int pEnd = pillarSpan[1];
        boolean hasPillar = (pStart > 0 || pEnd < SAMPLE_COLS);

        int[] vBounds = detectVerticalStaticBoundsInSpan(prev, next, mask, pStart, pEnd);
        int effTop = vBounds[0];
        int effBot = vBounds[1];
        int effH = effBot - effTop;

        boolean[] activeCol = new boolean[SAMPLE_COLS];
        for (int c = pStart; c < pEnd; c++) {
            activeCol[c] = true;
        }
        int activeColCount = pEnd - pStart;

        int rowStep = Math.max(1, effH / 80);
        int[] minL = new int[SAMPLE_COLS];
        int[] maxL = new int[SAMPLE_COLS];
        int[] diffSum = new int[SAMPLE_COLS];
        int[] colRows = new int[SAMPLE_COLS];
        Arrays.fill(minL, 255);
        int anyRows = 0;
        for (int y = effTop; y < effBot; y += rowStep) {
            int off = y * SAMPLE_COLS;
            anyRows++;
            for (int c = pStart; c < pEnd; c++) {
                if (mask.isOccluded(y, c)) continue;
                int a = prev.lumaGrid[off + c];
                int b = next.lumaGrid[off + c];
                if (a < minL[c]) minL[c] = a;
                if (a > maxL[c]) maxL[c] = a;
                diffSum[c] += Math.abs(a - b);
                colRows[c]++;
            }
        }

        if (anyRows > 0) {
            boolean[] isTexturedStatic = new boolean[SAMPLE_COLS];
            boolean[] isChanging = new boolean[SAMPLE_COLS];
            int texturedStaticCols = 0;
            int changingCols = 0;
            for (int c = pStart; c < pEnd; c++) {
                if (colRows[c] < 4) continue;
                int colVertRange = maxL[c] - minL[c];
                float colSameMad = (float) diffSum[c] / colRows[c];
                if (colVertRange >= 24 && colSameMad <= 4.5f) {
                    isTexturedStatic[c] = true;
                    texturedStaticCols++;
                }
                if (colSameMad >= 6.0f) {
                    isChanging[c] = true;
                    changingCols++;
                }
            }

            if (changingCols >= 8 && texturedStaticCols >= 4) {
                for (int c = pStart; c < pEnd; c++) {
                    activeCol[c] = !isTexturedStatic[c];
                }
                // 桥接左/右边缘与静止列之间 <= 3 列的细窄纯色分隔缝
                int firstInactive = -1;
                int lastInactive = -1;
                for (int c = pStart; c < pEnd; c++) {
                    if (!activeCol[c]) {
                        if (firstInactive < 0) firstInactive = c;
                        lastInactive = c;
                    }
                }
                if (firstInactive > pStart && firstInactive - pStart <= 3) {
                    for (int c = pStart; c < firstInactive; c++) activeCol[c] = false;
                }
                if (lastInactive >= pStart && (pEnd - 1 - lastInactive) > 0
                        && (pEnd - 1 - lastInactive) <= 3) {
                    for (int c = lastInactive + 1; c < pEnd; c++) activeCol[c] = false;
                }
                // 桥接两个静止列之间 <= 3 列的窄缝
                int prevInact = -1;
                for (int c = pStart; c < pEnd; c++) {
                    if (!activeCol[c]) {
                        if (prevInact >= 0) {
                            int gap = c - prevInact - 1;
                            if (gap >= 1 && gap <= 3) {
                                for (int k = prevInact + 1; k < c; k++) activeCol[k] = false;
                            }
                        }
                        prevInact = c;
                    }
                }

                int remActive = 0;
                int remChanging = 0;
                for (int c = pStart; c < pEnd; c++) {
                    if (activeCol[c]) {
                        remActive++;
                        if (isChanging[c]) remChanging++;
                    }
                }
                int minRemActive = hasPillar
                        ? Math.max(16, (pEnd - pStart) / 2)
                        : Math.max(16, SAMPLE_COLS / 4);
                if (remActive >= minRemActive && remChanging >= 8) {
                    activeColCount = remActive;
                } else {
                    for (int c = 0; c < SAMPLE_COLS; c++) {
                        activeCol[c] = (c >= pStart && c < pEnd);
                    }
                    activeColCount = pEnd - pStart;
                }
            }
        }

        boolean[] activeBand = buildActiveBands(activeCol);
        return new StaticBounds(h, effTop, effBot, activeCol, activeColCount, activeBand);
    }

    /**
     * 判断两帧是否在视觉上等价未滚动（忽略状态栏时间跳动、闪烁光标、鼠标指针、局部滚动条变化及遮挡掩码）。
     */
    public static boolean isEffectivelyUnchanged(FrameFeature prev, FrameFeature next) {
        return isEffectivelyUnchanged(prev, next, OverlayMask.NONE);
    }

    public static boolean isEffectivelyUnchanged(FrameFeature prev, FrameFeature next, OverlayMask rawMask) {
        if (prev == null || next == null || prev.height != next.height || prev.height <= 0) {
            return false;
        }
        OverlayMask mask = (rawMask == null) ? OverlayMask.NONE : rawMask;
        int h = prev.height;
        int[] span = detectOuterFlatPillarboxSpan(prev, next, mask);
        int cStart = span[0];
        int cEnd = span[1];
        boolean hasPillar = (cStart > 0 || cEnd < SAMPLE_COLS);
        int minAvail = Math.min(16, Math.max(8, (cEnd - cStart) / 2));

        int yStart = Math.max(0, Math.min(h, mask.topIgnoreRows));
        int yEnd = Math.max(yStart, h - Math.max(0, mask.bottomIgnoreRows));
        if (yEnd - yStart < 24) {
            yStart = 0;
            yEnd = h;
        }
        int rowStep = Math.max(1, (yEnd - yStart) / 120);
        int totalRows = 0;
        int sameRows = 0;
        int contentRows = 0;
        int sameContentRows = 0;
        for (int y = yStart; y < yEnd; y += rowStep) {
            int off = y * SAMPLE_COLS;
            int goodCols = 0;
            int availCols = 0;
            for (int c = cStart; c < cEnd; c++) {
                if (mask.isOccluded(y, c)) continue;
                availCols++;
                if (Math.abs(prev.lumaGrid[off + c] - next.lumaGrid[off + c]) <= 10) {
                    goodCols++;
                }
            }
            if (availCols < minAvail) continue;
            boolean rowSame = (goodCols * 100 >= availCols * 92);
            totalRows++;
            if (rowSame) sameRows++;
            boolean isContent = (mask.hasRect() || hasPillar)
                    ? (hasUnoccludedContentInSpan(prev, y, cStart, cEnd, mask)
                            || hasUnoccludedContentInSpan(next, y, cStart, cEnd, mask))
                    : (prev.contentRow[y] || next.contentRow[y]);
            if (isContent) {
                contentRows++;
                if (rowSame) sameContentRows++;
            }
        }
        return totalRows > 0
                && sameRows * 100 >= totalRows * 90
                && (contentRows == 0 || sameContentRows * 100 >= contentRows * 88);
    }

    private static boolean hasUnoccludedContent(FrameFeature f, int y, OverlayMask mask) {
        return hasUnoccludedContentInSpan(f, y, 0, SAMPLE_COLS, mask);
    }

    private static boolean hasUnoccludedContentInSpan(
            FrameFeature f, int y, int cStart, int cEnd, OverlayMask mask) {
        int off = y * SAMPLE_COLS;
        int minL = 255;
        int maxL = 0;
        int prevL = -1;
        int varSum = 0;
        int adjCount = 0;
        for (int c = cStart; c < cEnd; c++) {
            if (mask.isOccluded(y, c)) {
                prevL = -1;
                continue;
            }
            int lum = f.lumaGrid[off + c];
            if (lum < minL) minL = lum;
            if (lum > maxL) maxL = lum;
            if (prevL >= 0) {
                varSum += Math.abs(lum - prevL);
                adjCount++;
            }
            prevL = lum;
        }
        if (maxL - minL >= 24) return true;
        return adjCount > 0 && (varSum / adjCount) >= 3;
    }

    private static int subPixelError(FrameFeature prev, FrameFeature next, int py, int ny, int c) {
        int offP = py * SAMPLE_COLS;
        int offN = ny * SAMPLE_COLS;
        int a = prev.lumaGrid[offP + c];
        int b = next.lumaGrid[offN + c];
        int d = Math.abs(a - b);
        if (d <= 10) return d;
        int aUp = (py > 0) ? prev.lumaGrid[offP - SAMPLE_COLS + c] : a;
        int aDn = (py + 1 < prev.height) ? prev.lumaGrid[offP + SAMPLE_COLS + c] : a;
        int aMidUp = (a + aUp) >> 1;
        int aMidDn = (a + aDn) >> 1;
        int lo = Math.min(a, Math.min(aMidUp, aMidDn));
        int hi = Math.max(a, Math.max(aMidUp, aMidDn));
        return (b < lo) ? (lo - b) : ((b > hi) ? (b - hi) : 0);
    }

    private static int sameColVerticalDiff(FrameFeature src, int sy, int targetLum, int c) {
        int off = sy * SAMPLE_COLS + c;
        int v0 = src.lumaGrid[off];
        int vUp = (sy > 0) ? src.lumaGrid[off - SAMPLE_COLS] : v0;
        int vDn = (sy + 1 < src.height) ? src.lumaGrid[off + SAMPLE_COLS] : v0;
        int lo = Math.min(v0, Math.min(vUp, vDn));
        int hi = Math.max(v0, Math.max(vUp, vDn));
        return (targetLum < lo) ? (lo - targetLum) : ((targetLum > hi) ? (targetLum - hi) : 0);
    }

    private static int verticalConflictDiff(FrameFeature prev, FrameFeature next, int py, int ny, int c) {
        int a = prev.lumaGrid[py * SAMPLE_COLS + c];
        int b = next.lumaGrid[ny * SAMPLE_COLS + c];
        return Math.max(
                sameColVerticalDiff(prev, py, b, c),
                sameColVerticalDiff(next, ny, a, c));
    }

    private static boolean isStationaryOverlayPixel(
            FrameFeature fAtScreenY, FrameFeature otherAtScreenY, int screenY, int c) {
        int idx = screenY * SAMPLE_COLS + c;
        int lum = fAtScreenY.lumaGrid[idx];
        int otherLum = otherAtScreenY.lumaGrid[idx];
        if (fAtScreenY.rowHasDominantBg[screenY]) {
            if (Math.abs(lum - fAtScreenY.rowBgLuma[screenY]) < 24) return false;
            if (Math.abs(lum - otherLum) > 18) return false;
            boolean upSame = (screenY > 0)
                    && Math.abs(fAtScreenY.lumaGrid[idx - SAMPLE_COLS]
                            - otherAtScreenY.lumaGrid[idx - SAMPLE_COLS]) <= 20;
            boolean dnSame = (screenY + 1 < fAtScreenY.height)
                    && Math.abs(fAtScreenY.lumaGrid[idx + SAMPLE_COLS]
                            - otherAtScreenY.lumaGrid[idx + SAMPLE_COLS]) <= 20;
            return upSame || dnSame;
        } else {
            if (Math.abs(lum - otherLum) > 12) return false;
            boolean upSame = (screenY > 0)
                    && Math.abs(fAtScreenY.lumaGrid[idx - SAMPLE_COLS]
                            - otherAtScreenY.lumaGrid[idx - SAMPLE_COLS]) <= 12;
            boolean dnSame = (screenY + 1 < fAtScreenY.height)
                    && Math.abs(fAtScreenY.lumaGrid[idx + SAMPLE_COLS]
                            - otherAtScreenY.lumaGrid[idx + SAMPLE_COLS]) <= 12;
            return upSame || dnSame;
        }
    }

    private static boolean hasActiveUnoccludedTexture(
            FrameFeature prev, int py, FrameFeature next, int ny, StaticBounds sb, OverlayMask mask) {
        if (countRowTransitions(prev, py, sb.activeCol, mask) >= 4) return true;
        return countRowTransitions(next, ny, sb.activeCol, mask) >= 4;
    }

    private static int countRowTransitions(FrameFeature f, int y, boolean[] activeCol, OverlayMask mask) {
        int off = y * SAMPLE_COLS;
        int prevL = -1;
        int trans = 0;
        for (int c = 0; c < SAMPLE_COLS; c++) {
            if (!activeCol[c] || mask.isOccluded(y, c)) {
                prevL = -1;
                continue;
            }
            int lum = f.lumaGrid[off + c];
            if (prevL >= 0 && Math.abs(lum - prevL) >= 20) {
                trans++;
            }
            prevL = lum;
        }
        return trans;
    }

    private static boolean isActiveContentRow(
            FrameFeature prev, int py, FrameFeature next, int ny, StaticBounds sb, OverlayMask mask) {
        if (sb.activeColCount == SAMPLE_COLS && !mask.hasRect()) {
            return prev.contentRow[py] || next.contentRow[ny];
        }
        return hasActiveColumnContent(prev, py, sb.activeCol, mask)
                || hasActiveColumnContent(next, ny, sb.activeCol, mask);
    }

    private static boolean hasActiveColumnContent(FrameFeature f, int y, boolean[] activeCol, OverlayMask mask) {
        int off = y * SAMPLE_COLS;
        int minL = 255;
        int maxL = 0;
        int prevL = -1;
        int varSum = 0;
        int adjCount = 0;
        for (int c = 0; c < SAMPLE_COLS; c++) {
            if (!activeCol[c] || mask.isOccluded(y, c)) {
                prevL = -1;
                continue;
            }
            int lum = f.lumaGrid[off + c];
            if (lum < minL) minL = lum;
            if (lum > maxL) maxL = lum;
            if (prevL >= 0) {
                varSum += Math.abs(lum - prevL);
                adjCount++;
            }
            prevL = lum;
        }
        if (maxL - minL >= 24) return true;
        return adjCount > 0 && (varSum / adjCount) >= 3;
    }

    /**
     * 判断两帧之间是否仅为极小未达到拼接下限的滚动（1 <= |dy| <= maxTinyDy），
     * 用于静默等待用户再滚动一点，避免误报「未对齐重叠区」。
     */
    public static boolean isTinyUnstitchedShift(FrameFeature prev, FrameFeature next, int maxTinyDy) {
        return isTinyUnstitchedShift(prev, next, maxTinyDy, OverlayMask.NONE);
    }

    public static boolean isTinyUnstitchedShift(
            FrameFeature prev, FrameFeature next, int maxTinyDy, OverlayMask rawMask) {
        if (prev == null || next == null || prev.height != next.height || maxTinyDy < 1) {
            return false;
        }
        OverlayMask mask = (rawMask == null) ? OverlayMask.NONE : rawMask;
        StaticBounds sb = detectStaticBounds(prev, next, mask);
        int effH = sb.effBot - sb.effTop;
        if (effH < 24) return false;
        int limit = Math.min(maxTinyDy, effH - 16);
        for (int dy = 1; dy <= limit; dy++) {
            if (matchesTinyShiftOneWay(prev, next, sb, mask, dy)
                    || matchesTinyShiftOneWay(next, prev, sb, mask, dy)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesTinyShiftOneWay(
            FrameFeature prev, FrameFeature next, StaticBounds sb, OverlayMask mask, int dy) {
        int overlap = sb.effBot - sb.effTop - dy;
        if (overlap < 16) return false;
        int step = Math.max(1, overlap / 100);
        int contentRows = 0;
        int goodContentRows = 0;
        int minAvailCols = Math.min(16, Math.max(8, sb.activeColCount / 2));
        for (int y = sb.effTop; y < sb.effBot - dy; y += step) {
            int py = y + dy;
            if (!isActiveContentRow(prev, py, next, y, sb, mask)) continue;
            contentRows++;
            int goodCols = 0;
            int availCols = 0;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (!sb.activeCol[c] || mask.isOccluded(y, c) || mask.isOccluded(py, c)) continue;
                availCols++;
                if (subPixelError(prev, next, py, y, c) <= 14) {
                    goodCols++;
                }
            }
            if (availCols >= minAvailCols && goodCols * 100 >= availCols * 84) {
                goodContentRows++;
            }
        }
        return contentRows >= 4 && goodContentRows * 100 >= contentRows * 82;
    }

    public static StitchMatch findVerticalScrollOffset(FrameFeature prev, FrameFeature next) {
        return findVerticalScrollOffset(prev, next, 0, OverlayMask.NONE);
    }

    public static StitchMatch findVerticalScrollOffset(FrameFeature prev, FrameFeature next, int scrollDeltaYHint) {
        return findVerticalScrollOffset(prev, next, scrollDeltaYHint, OverlayMask.NONE);
    }

    public static StitchMatch findVerticalScrollOffset(
            FrameFeature prev, FrameFeature next, int scrollDeltaYHint, OverlayMask rawMask) {
        if (prev == null || next == null || prev.height != next.height || prev.height <= 0) {
            return null;
        }
        OverlayMask mask = (rawMask == null) ? OverlayMask.NONE : rawMask;
        StaticBounds sb = detectStaticBounds(prev, next, mask);
        StitchMatch match = findVerticalScrollOffsetWithBounds(prev, next, sb, mask, scrollDeltaYHint);
        if (match == null && sb.hasStaticMask()) {
            if (sb.activeColCount < SAMPLE_COLS) {
                StaticBounds verticalFallback = StaticBounds.withVerticalMargins(
                        prev.height, mask.topIgnoreRows, mask.bottomIgnoreRows);
                StaticBounds colPreserved = new StaticBounds(
                        prev.height, verticalFallback.effTop, verticalFallback.effBot,
                        sb.activeCol, sb.activeColCount, sb.activeBand);
                match = findVerticalScrollOffsetWithBounds(prev, next, colPreserved, mask, scrollDeltaYHint);
            }
            if (match == null) {
                StaticBounds fallback = StaticBounds.withVerticalMargins(
                        prev.height, mask.topIgnoreRows, mask.bottomIgnoreRows);
                match = findVerticalScrollOffsetWithBounds(prev, next, fallback, mask, scrollDeltaYHint);
            }
        }
        if (match == null) {
            match = trySideOverlayRecovery(prev, next, mask, scrollDeltaYHint);
        }
        return match;
    }

    private static final int[][] SIDE_RECOVERY_SPANS = {
            {0, 72},  // 排除右侧 25%（如 Obsidian Floating TOC / 窄大纲）
            {0, 60},  // 排除右侧 37.5%（如 Obsidian 宽大纲侧栏）
            {24, 96}, // 排除左侧 25%（如左侧临时抽屉）
            {36, 96}  // 排除左侧 37.5%
    };

    private static StitchMatch trySideOverlayRecovery(
            FrameFeature prev, FrameFeature next, OverlayMask mask, int scrollDeltaYHint) {
        int h = prev.height;
        if (h < 120) return null;
        for (int[] span : SIDE_RECOVERY_SPANS) {
            int cStart = span[0];
            int cEnd = span[1];
            boolean[] activeCol = new boolean[SAMPLE_COLS];
            for (int c = cStart; c < cEnd; c++) {
                activeCol[c] = true;
            }
            int activeColCount = cEnd - cStart;
            boolean[] activeBand = buildActiveBands(activeCol);
            int[] vBounds = detectVerticalStaticBoundsInSpan(prev, next, mask, cStart, cEnd);
            StaticBounds sideBounds = new StaticBounds(
                    h, vBounds[0], vBounds[1], activeCol, activeColCount, activeBand);
            StitchMatch cand = findVerticalScrollOffsetWithBounds(prev, next, sideBounds, mask, scrollDeltaYHint);
            if (cand == null && (vBounds[0] > mask.topIgnoreRows || vBounds[1] < h - mask.bottomIgnoreRows)) {
                StaticBounds marginBounds = StaticBounds.withVerticalMargins(
                        h, mask.topIgnoreRows, mask.bottomIgnoreRows);
                sideBounds = new StaticBounds(
                        h, marginBounds.effTop, marginBounds.effBot, activeCol, activeColCount, activeBand);
                cand = findVerticalScrollOffsetWithBounds(prev, next, sideBounds, mask, scrollDeltaYHint);
            }
            if (cand != null && passesSideOverlayStrictGuard(prev, next, cand, sideBounds, mask, cStart, cEnd)) {
                return cand;
            }
        }
        return null;
    }

    private static boolean passesSideOverlayStrictGuard(
            FrameFeature prev, FrameFeature next, StitchMatch cand,
            StaticBounds sideBounds, OverlayMask mask, int cStart, int cEnd) {
        int effH = sideBounds.effBot - sideBounds.effTop;
        int matchLen = cand.matchEndNext - cand.matchStartNext + 1;
        if (matchLen < Math.max(80, effH / 4) || cand.score > 6.5f) {
            return false;
        }
        int dy = cand.dy;
        boolean[] activeCol = sideBounds.activeCol;

        long sumSubDiff = 0;
        long sumA = 0, sumB = 0;
        long sumAA = 0, sumBB = 0, sumAB = 0;
        int subExactPixels = 0;
        int totalPixels = 0;

        long cSumSubDiff = 0;
        long cSumA = 0, cSumB = 0;
        long cSumAA = 0, cSumBB = 0, cSumAB = 0;
        int contentTotalPixels = 0;

        int texturedRows = 0;
        int conflictRows = 0;
        int totalConflictCols = 0;
        int verticallyDistinctRows = 0;

        for (int ny = cand.matchStartNext; ny <= cand.matchEndNext; ny++) {
            int py = ny + dy;
            if (ny < 0 || ny >= next.height || py < 0 || py >= prev.height) return false;
            int offP = py * SAMPLE_COLS;
            int offN = ny * SAMPLE_COLS;
            boolean rowHasTex = hasActiveUnoccludedTexture(prev, py, next, ny, sideBounds, mask);
            if (rowHasTex) texturedRows++;
            boolean isContentRow = isActiveContentRow(prev, py, next, ny, sideBounds, mask);
            int rowConflicts = 0;
            for (int c = cStart; c < cEnd; c++) {
                if (!activeCol[c] || mask.isOccluded(ny, c) || mask.isOccluded(py, c)) continue;
                int a = prev.lumaGrid[offP + c];
                int b = next.lumaGrid[offN + c];
                int dSub = subPixelError(prev, next, py, ny, c);
                if (dSub >= 52
                        && subPixelError(next, prev, ny, py, c) >= 52
                        && verticalConflictDiff(prev, next, py, ny, c) >= 52) {
                    boolean statAtP = isStationaryOverlayPixel(prev, next, py, c);
                    boolean statAtN = isStationaryOverlayPixel(next, prev, ny, c);
                    if (!statAtP && !statAtN) {
                        rowConflicts++;
                    }
                }
                sumSubDiff += dSub;
                sumA += a;
                sumB += b;
                sumAA += (long) a * a;
                sumBB += (long) b * b;
                sumAB += (long) a * b;
                if (dSub <= 12) subExactPixels++;
                totalPixels++;
                if (isContentRow) {
                    cSumSubDiff += dSub;
                    cSumA += a;
                    cSumB += b;
                    cSumAA += (long) a * a;
                    cSumBB += (long) b * b;
                    cSumAB += (long) a * b;
                    contentTotalPixels++;
                }
            }
            if (rowConflicts >= 2) conflictRows++;
            totalConflictCols += rowConflicts;

            if (rowHasTex && ny - 2 >= cand.matchStartNext) {
                int offPrev2 = (ny - 2) * SAMPLE_COLS;
                int diffCols = 0;
                for (int c = cStart; c < cEnd; c++) {
                    if (!activeCol[c] || mask.isOccluded(ny, c) || mask.isOccluded(ny - 2, c)) continue;
                    if (Math.abs(next.lumaGrid[offN + c] - next.lumaGrid[offPrev2 + c]) >= 20) {
                        diffCols++;
                        if (diffCols >= 2) break;
                    }
                }
                if (diffCols >= 2) verticallyDistinctRows++;
            }
        }

        if (totalPixels == 0 || contentTotalPixels == 0) return false;
        if (texturedRows < 20 || verticallyDistinctRows < 10) return false;
        if (conflictRows > 0 || totalConflictCols > 2) return false;

        float subMad = (float) sumSubDiff / totalPixels;
        float subExactRatio = (float) subExactPixels / totalPixels;
        float contentSubMad = (float) cSumSubDiff / contentTotalPixels;
        if (subMad > 4.5f || contentSubMad > 6.5f || subExactRatio < 0.92f) {
            return false;
        }

        double meanA = (double) sumA / totalPixels;
        double meanB = (double) sumB / totalPixels;
        double varA = (double) sumAA / totalPixels - meanA * meanA;
        double varB = (double) sumBB / totalPixels - meanB * meanB;
        boolean hasGlobalVar = (varA >= 8.0 && varB >= 8.0);
        float globalNcc = -1f;
        if (hasGlobalVar) {
            double cov = (double) sumAB / totalPixels - meanA * meanB;
            globalNcc = (float) (cov / Math.sqrt(varA * varB));
        }
        double cMeanA = (double) cSumA / contentTotalPixels;
        double cMeanB = (double) cSumB / contentTotalPixels;
        double cVarA = (double) cSumAA / contentTotalPixels - cMeanA * cMeanA;
        double cVarB = (double) cSumBB / contentTotalPixels - cMeanB * cMeanB;
        boolean hasContentVar = (cVarA >= 10.0 && cVarB >= 10.0);
        float contentNcc = -1f;
        if (hasContentVar) {
            double cCov = (double) cSumAB / contentTotalPixels - cMeanA * cMeanB;
            contentNcc = (float) (cCov / Math.sqrt(cVarA * cVarB));
        }
        if (!hasGlobalVar && !hasContentVar) return false;
        float effectiveNcc;
        if (hasGlobalVar && hasContentVar) {
            effectiveNcc = Math.min(globalNcc, contentNcc);
        } else if (hasContentVar) {
            effectiveNcc = contentNcc;
        } else {
            effectiveNcc = globalNcc;
        }
        if (effectiveNcc < 0.94f) return false;

        // 证实被排除的外侧区域确实存在显著差异（如弹出的大纲面板），防止常规错位借由裁边蒙混过关
        int outerTotal = 0;
        int outerMismatch = 0;
        for (int ny = cand.matchStartNext; ny <= cand.matchEndNext; ny += 2) {
            int py = ny + dy;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (c >= cStart && c < cEnd) continue;
                if (mask.isOccluded(ny, c) || mask.isOccluded(py, c)) continue;
                outerTotal++;
                if (subPixelError(prev, next, py, ny, c) > 20) {
                    outerMismatch++;
                }
            }
        }
        return outerTotal >= 40 && outerMismatch * 100 >= outerTotal * 12;
    }

    private static StitchMatch findVerticalScrollOffsetWithBounds(
            FrameFeature prev, FrameFeature next, StaticBounds sb, OverlayMask mask, int scrollDeltaYHint) {
        int effH = sb.effBot - sb.effTop;
        int minDy = Math.max(6, Math.min(14, effH / 100));
        int minEffOverlap = Math.max(32, Math.min(64, effH / 16));
        int maxDy = effH - minEffOverlap;
        if (maxDy <= minDy) return null;

        boolean[] prevContentRows = computeActiveContentRows(prev, sb, mask);
        boolean[] nextContentRows = computeActiveContentRows(next, sb, mask);

        // 1. 全覆盖内容加权多带粗搜索（避开固定顶/底栏、侧边栏与悬浮工具栏）
        final int topK = 20;
        int[] bestDys = new int[topK];
        float[] bestScores = new float[topK];
        for (int i = 0; i < topK; i++) {
            bestDys[i] = -1;
            bestScores[i] = Float.MAX_VALUE;
        }

        for (int dy = minDy; dy <= maxDy; dy += 2) {
            float score = evaluateBandOffsetRobust(
                    prev, next, dy, sb, mask, prevContentRows, nextContentRows);
            if (score >= bestScores[topK - 1]) continue;

            int replaceIdx = -1;
            for (int i = 0; i < topK; i++) {
                if (bestDys[i] >= 0 && Math.abs(bestDys[i] - dy) <= 4) {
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

        // 2. 逐像素 + 逐行 2D 严格内点精配（支持 0.5px 亚像素容差、内容冲突拒绝与 2D 纹理熵校验）
        List<StitchMatch> candidates = new ArrayList<>(topK + 1);
        StitchMatch best = null;
        for (int i = 0; i < topK; i++) {
            int center = bestDys[i];
            if (center < 0) continue;
            int lo = Math.max(minDy, center - 3);
            int hi = Math.min(maxDy, center + 3);
            StitchMatch localBest = null;
            for (int dy = lo; dy <= hi; dy++) {
                StitchMatch m = evaluate2DOffsetStrict(prev, next, dy, sb, mask);
                if (m != null && (localBest == null || m.score < localBest.score)) {
                    localBest = m;
                }
            }
            if (localBest != null) {
                candidates.add(localBest);
                if (best == null || localBest.score < best.score) {
                    best = localBest;
                }
            }
        }
        if (scrollDeltaYHint >= minDy && scrollDeltaYHint <= maxDy) {
            int lo = Math.max(minDy, scrollDeltaYHint - 3);
            int hi = Math.min(maxDy, scrollDeltaYHint + 3);
            StitchMatch hintBest = null;
            for (int dy = lo; dy <= hi; dy++) {
                StitchMatch m = evaluate2DOffsetStrict(prev, next, dy, sb, mask);
                if (m != null && (hintBest == null || m.score < hintBest.score)) {
                    hintBest = m;
                }
            }
            if (hintBest != null) {
                candidates.add(hintBest);
                if (best == null || hintBest.score < best.score) {
                    best = hintBest;
                }
            }
        }

        if (best == null) return null;
        StitchMatch runnerUp = null;
        for (StitchMatch m : candidates) {
            if (Math.abs(m.dy - best.dy) > 6 && (runnerUp == null || m.score < runnerUp.score)) {
                runnerUp = m;
            }
        }
        boolean confident = (best.score <= 12f)
                || (runnerUp == null)
                || (best.score <= runnerUp.score * 0.72f);
        return confident ? best : null;
    }

    /**
     * 基于历史检查点求解大幅回滚后的新追加高度（返回 -1 表示未命中任何检查点）。
     */
    public static int findCheckpointRollbackNewAddedHeight(
            List<Checkpoint> checkpoints, int currentAddedHeight, FrameFeature next, boolean isDownDirection) {
        return findCheckpointRollbackNewAddedHeight(
                checkpoints, currentAddedHeight, next, isDownDirection, OverlayMask.NONE);
    }

    public static int findCheckpointRollbackNewAddedHeight(
            List<Checkpoint> checkpoints, int currentAddedHeight, FrameFeature next,
            boolean isDownDirection, OverlayMask mask) {
        if (checkpoints == null || checkpoints.isEmpty() || next == null || currentAddedHeight <= 0) {
            return -1;
        }
        for (int i = checkpoints.size() - 1; i >= 0; i--) {
            Checkpoint cp = checkpoints.get(i);
            if (cp == null || cp.feature == null || cp.addedHeight >= currentAddedHeight) continue;
            if (isEffectivelyUnchanged(cp.feature, next, mask)) {
                return cp.addedHeight;
            }
            if (isDownDirection) {
                StitchMatch fwd = findVerticalScrollOffset(cp.feature, next, 0, mask);
                if (fwd != null) {
                    int candidate = cp.addedHeight + fwd.dy;
                    if (candidate >= 0 && candidate < currentAddedHeight) {
                        return candidate;
                    }
                }
                StitchMatch bwd = findVerticalScrollOffset(next, cp.feature, 0, mask);
                if (bwd != null) {
                    int candidate = cp.addedHeight - bwd.dy;
                    if (candidate >= 0 && candidate < currentAddedHeight) {
                        return candidate;
                    }
                }
            } else {
                StitchMatch fwd = findVerticalScrollOffset(next, cp.feature, 0, mask);
                if (fwd != null) {
                    int candidate = cp.addedHeight + fwd.dy;
                    if (candidate >= 0 && candidate < currentAddedHeight) {
                        return candidate;
                    }
                }
                StitchMatch bwd = findVerticalScrollOffset(cp.feature, next, 0, mask);
                if (bwd != null) {
                    int candidate = cp.addedHeight - bwd.dy;
                    if (candidate >= 0 && candidate < currentAddedHeight) {
                        return candidate;
                    }
                }
            }
        }
        return -1;
    }

    private static boolean[] computeActiveContentRows(
            FrameFeature f, StaticBounds sb, OverlayMask mask) {
        if (sb.activeColCount == SAMPLE_COLS && !mask.hasRect()) {
            return f.contentRow;
        }
        boolean[] rows = new boolean[f.height];
        for (int y = 0; y < f.height; y++) {
            rows[y] = hasActiveColumnContent(f, y, sb.activeCol, mask);
        }
        return rows;
    }

    /**
     * 内容加权鲁棒粗搜：
     * 1. 截断单行误差，避免固定顶/底栏淹没真实重叠区；
     * 2. 重点考核内容行对齐度，纯空白互相对齐直接重罚，避免空白区假零分挤出真实偏移。
     */
    public static float evaluateBandOffsetRobust(FrameFeature prev, FrameFeature next, int dy) {
        return evaluateBandOffsetRobust(prev, next, dy, StaticBounds.fullFrame(prev.height), OverlayMask.NONE);
    }

    public static float evaluateBandOffsetRobust(FrameFeature prev, FrameFeature next, int dy, StaticBounds sb) {
        return evaluateBandOffsetRobust(prev, next, dy, sb, OverlayMask.NONE);
    }

    public static float evaluateBandOffsetRobust(
            FrameFeature prev, FrameFeature next, int dy, StaticBounds sb, OverlayMask rawMask) {
        OverlayMask mask = (rawMask == null) ? OverlayMask.NONE : rawMask;
        boolean[] prevContentRows = computeActiveContentRows(prev, sb, mask);
        boolean[] nextContentRows = computeActiveContentRows(next, sb, mask);
        return evaluateBandOffsetRobust(prev, next, dy, sb, mask, prevContentRows, nextContentRows);
    }

    private static float evaluateBandOffsetRobust(
            FrameFeature prev, FrameFeature next, int dy, StaticBounds sb, OverlayMask rawMask,
            boolean[] prevContentRows, boolean[] nextContentRows) {
        int effTop = sb.effTop;
        int effBot = sb.effBot;
        int overlap = effBot - effTop - dy;
        if (overlap <= 0) return 999f;

        OverlayMask mask = (rawMask == null) ? OverlayMask.NONE : rawMask;
        boolean hasMaskRect = mask.hasRect();

        long clippedDiffSum = 0;
        int matchedRows = 0;
        int totalRows = 0;

        long contentDiffSum = 0;
        int matchedContentRows = 0;
        int contentRows = 0;

        int[] prevBand = prev.bandProfile;
        int[] nextBand = next.bandProfile;
        boolean[] activeBand = sb.activeBand;
        int colsPerBand = SAMPLE_COLS / BANDS;

        for (int y = effTop; y < effBot - dy; y += 2) {
            int py = y + dy;
            int offP = py * BANDS;
            int offN = y * BANDS;
            boolean rowTouchesRect = hasMaskRect
                    && ((y >= mask.rectTopRow && y < mask.rectBotRow)
                    || (py >= mask.rectTopRow && py < mask.rectBotRow));
            int rowDiff = 0;
            int usedBands = 0;
            for (int b = 0; b < BANDS; b++) {
                if (!activeBand[b]) continue;
                if (rowTouchesRect) {
                    int bStart = b * colsPerBand;
                    int bEnd = bStart + colsPerBand;
                    if (bEnd > mask.rectLeftCol && bStart < mask.rectRightCol) {
                        continue;
                    }
                }
                int vp = prevBand[offP + b];
                int vn = nextBand[offN + b];
                rowDiff += Math.abs(vp - vn);
                usedBands++;
            }
            if (usedBands <= 0) continue;
            int rowMad = rowDiff / usedBands;
            clippedDiffSum += Math.min(30, rowMad);
            if (rowMad <= 6) matchedRows++;
            totalRows++;

            boolean isContent = prevContentRows[py] || nextContentRows[y];
            if (isContent) {
                contentRows++;
                contentDiffSum += Math.min(35, rowMad);
                if (rowMad <= 8) matchedContentRows++;
            }
        }
        if (totalRows == 0) return 999f;

        float avgClipped = (float) clippedDiffSum / totalRows;
        if (contentRows < 3) {
            return 900f + avgClipped;
        }
        float matchRatio = (float) matchedRows / totalRows;
        float avgContentDiff = (float) contentDiffSum / contentRows;
        float contentMatchRatio = (float) matchedContentRows / contentRows;
        float score = avgClipped * 0.45f + (1f - matchRatio) * 14f
                + avgContentDiff * 0.55f + (1f - contentMatchRatio) * 26f;
        if (matchedContentRows < 3) {
            score += 30f;
        }
        return score;
    }

    /**
     * 兼容旧签名的鲁棒粗搜接口。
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
     * 1. 逐行找出连续一致的滚动重叠区间 [matchStartNext, matchEndNext]（排除固定栏、侧边栏与悬浮工具栏）；
     * 2. 前景内容矛盾检测（拒绝同页脚不同页码 "2 | 套卷1" vs "4 | 套卷1"），同时豁免静止光标/滚动条；
     * 3. 缺口桥接要求两侧均含真实横向纹理 (>=2 行)，严防底部手势小白条把空白边缘错误桥接进重叠区；
     * 4. 2D 纹理熵校验（拒绝纯水平分隔线、PDF 灰分页缝、空表格竖线）。
     */
    public static StitchMatch evaluate2DOffsetStrict(FrameFeature prev, FrameFeature next, int dy) {
        return evaluate2DOffsetStrict(prev, next, dy, StaticBounds.fullFrame(prev.height), OverlayMask.NONE);
    }

    public static StitchMatch evaluate2DOffsetStrict(FrameFeature prev, FrameFeature next, int dy, StaticBounds sb) {
        return evaluate2DOffsetStrict(prev, next, dy, sb, OverlayMask.NONE);
    }

    public static StitchMatch evaluate2DOffsetStrict(
            FrameFeature prev, FrameFeature next, int dy, StaticBounds sb, OverlayMask rawMask) {
        int effTop = sb.effTop;
        int effBot = sb.effBot;
        int effOverlap = effBot - effTop - dy;
        if (effOverlap < 32) return null;

        OverlayMask mask = (rawMask == null) ? OverlayMask.NONE : rawMask;
        boolean[] activeCol = sb.activeCol;
        boolean[] inlier = new boolean[effOverlap];
        boolean[] rowHasTexture = new boolean[effOverlap];
        int[] conflictColsOnRow = new int[effOverlap];
        boolean[] conflictGrid = new boolean[effOverlap * SAMPLE_COLS];

        int minAvailCols = Math.min(16, Math.max(8, sb.activeColCount / 2));
        for (int i = 0; i < effOverlap; i++) {
            int ny = effTop + i;
            int py = ny + dy;
            int offP = py * SAMPLE_COLS;
            int offN = ny * SAMPLE_COLS;
            int availCols = 0;
            int goodCols = 0;
            int clippedSum = 0;
            int conflictCols = 0;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (!activeCol[c] || mask.isOccluded(ny, c) || mask.isOccluded(py, c)) continue;
                availCols++;
                int dSub = subPixelError(prev, next, py, ny, c);
                if (dSub <= 14) goodCols++;
                clippedSum += Math.min(40, dSub);

                if (dSub >= 52
                        && subPixelError(next, prev, ny, py, c) >= 52
                        && verticalConflictDiff(prev, next, py, ny, c) >= 52) {
                    boolean statAtP = isStationaryOverlayPixel(prev, next, py, c);
                    boolean statAtN = isStationaryOverlayPixel(next, prev, ny, c);
                    if (!statAtP && !statAtN) {
                        conflictCols++;
                        conflictGrid[i * SAMPLE_COLS + c] = true;
                    }
                }
            }
            conflictColsOnRow[i] = conflictCols;
            rowHasTexture[i] = hasActiveUnoccludedTexture(prev, py, next, ny, sb, mask);
            inlier[i] = (availCols >= minAvailCols)
                    && (goodCols * 100 >= availCols * 84)
                    && (clippedSum <= availCols * 9)
                    && (conflictCols <= Math.max(3, availCols / 16));
        }

        // 先收集连续 inlier 段及纹理行数；仅在两侧均含 >=2 行真实纹理且缺口 <= maxBadGap 时才合并
        int maxBadGap = Math.max(6, Math.min(14, effOverlap / 18));
        List<int[]> segs = new ArrayList<>();
        int sStart = -1;
        int sTex = 0;
        for (int i = 0; i < effOverlap; i++) {
            if (inlier[i]) {
                if (sStart < 0) {
                    sStart = i;
                    sTex = 0;
                }
                if (rowHasTexture[i]) sTex++;
            } else if (sStart >= 0) {
                segs.add(new int[]{sStart, i - 1, sTex});
                sStart = -1;
            }
        }
        if (sStart >= 0) {
            segs.add(new int[]{sStart, effOverlap - 1, sTex});
        }

        int bestStartIdx = -1, bestEndIdx = -1, bestLen = 0;
        int idx = 0;
        while (idx < segs.size()) {
            int[] first = segs.get(idx);
            int curStart = first[0];
            int curEnd = first[1];
            int curTex = first[2];
            while (idx + 1 < segs.size()) {
                int[] nxt = segs.get(idx + 1);
                int gap = nxt[0] - curEnd - 1;
                if (gap <= maxBadGap && curTex >= 2 && nxt[2] >= 2) {
                    curEnd = nxt[1];
                    curTex += nxt[2];
                    idx++;
                } else {
                    break;
                }
            }
            int len = curEnd - curStart + 1;
            if (len > bestLen) {
                bestLen = len;
                bestStartIdx = curStart;
                bestEndIdx = curEnd;
            }
            idx++;
        }

        int bestStart = effTop + bestStartIdx;
        int bestEnd = effTop + bestEndIdx;
        int minRun = (effOverlap < 72)
                ? Math.max(26, effOverlap - 12)
                : Math.max(40, effOverlap / 4);
        if (bestLen < minRun || bestStartIdx < 0) return null;

        long sumSubDiff = 0;
        long sumA = 0, sumB = 0;
        long sumAA = 0, sumBB = 0, sumAB = 0;
        int subExactPixels = 0;
        int totalPixels = 0;

        long cSumSubDiff = 0;
        long cSumA = 0, cSumB = 0;
        long cSumAA = 0, cSumBB = 0, cSumAB = 0;
        int contentSubExactPixels = 0;
        int contentTotalPixels = 0;
        int contentRows = 0;

        int texturedRows = 0;
        int conflictRows = 0;
        int totalConflictCols = 0;
        int[] colConflictCount = new int[SAMPLE_COLS];

        for (int ny = bestStart; ny <= bestEnd; ny++) {
            int i = ny - effTop;
            int py = ny + dy;
            int offP = py * SAMPLE_COLS;
            int offN = ny * SAMPLE_COLS;
            if (rowHasTexture[i]) texturedRows++;
            if (conflictColsOnRow[i] >= 2) conflictRows++;
            totalConflictCols += conflictColsOnRow[i];

            boolean isContentRow = isActiveContentRow(prev, py, next, ny, sb, mask);
            if (isContentRow) contentRows++;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (!activeCol[c] || mask.isOccluded(ny, c) || mask.isOccluded(py, c)) continue;
                if (conflictGrid[i * SAMPLE_COLS + c]) {
                    colConflictCount[c]++;
                }
                int a = prev.lumaGrid[offP + c];
                int b = next.lumaGrid[offN + c];
                int dSub = subPixelError(prev, next, py, ny, c);
                sumSubDiff += dSub;
                sumA += a;
                sumB += b;
                sumAA += (long) a * a;
                sumBB += (long) b * b;
                sumAB += (long) a * b;
                if (dSub <= 12) subExactPixels++;
                totalPixels++;
                if (isContentRow) {
                    cSumSubDiff += dSub;
                    cSumA += a;
                    cSumB += b;
                    cSumAA += (long) a * a;
                    cSumBB += (long) b * b;
                    cSumAB += (long) a * b;
                    if (dSub <= 14) contentSubExactPixels++;
                    contentTotalPixels++;
                }
            }
        }

        int maxColConflicts = 0;
        for (int c = 0; c < SAMPLE_COLS; c++) {
            if (colConflictCount[c] > maxColConflicts) {
                maxColConflicts = colConflictCount[c];
            }
        }

        int verticallyDistinctRows = 0;
        for (int ny = bestStart + 2; ny <= bestEnd; ny++) {
            int i = ny - effTop;
            if (!rowHasTexture[i]) continue;
            int offCur = ny * SAMPLE_COLS;
            int offPrev2 = (ny - 2) * SAMPLE_COLS;
            int diffCols = 0;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (!activeCol[c] || mask.isOccluded(ny, c) || mask.isOccluded(ny - 2, c)) continue;
                if (Math.abs(next.lumaGrid[offCur + c] - next.lumaGrid[offPrev2 + c]) >= 20) {
                    diffCols++;
                    if (diffCols >= 2) break;
                }
            }
            if (diffCols >= 2) verticallyDistinctRows++;
        }

        boolean smallOverlap = (effOverlap < 80 || bestLen < 60);
        int minContentRows = smallOverlap ? 6 : 5;
        if (totalPixels == 0 || contentRows < minContentRows || contentTotalPixels == 0) return null;

        // 2D 结构熵与前景冲突防跨页误匹配（拒绝空分隔线、灰缝、空表竖线、不同页码的同模板页脚）
        if (texturedRows < (smallOverlap ? 6 : 5)) return null;
        if (verticallyDistinctRows < (smallOverlap ? 4 : 3)) return null;
        int maxAllowedConflictRows = (texturedRows < 48) ? 0 : Math.max(1, bestLen / 90);
        int maxAllowedConflictCols = (texturedRows < 48) ? 2 : Math.max(3, texturedRows / 5);
        if (conflictRows > maxAllowedConflictRows
                || totalConflictCols > maxAllowedConflictCols
                || (texturedRows < 80 && maxColConflicts >= 3)) {
            return null;
        }

        float subMad = (float) sumSubDiff / totalPixels;
        float subExactRatio = (float) subExactPixels / totalPixels;
        float contentSubMad = (float) cSumSubDiff / contentTotalPixels;
        float contentSubExactRatio = (float) contentSubExactPixels / contentTotalPixels;

        double meanA = (double) sumA / totalPixels;
        double meanB = (double) sumB / totalPixels;
        double varA = (double) sumAA / totalPixels - meanA * meanA;
        double varB = (double) sumBB / totalPixels - meanB * meanB;
        boolean hasGlobalVar = (varA >= 8.0 && varB >= 8.0);
        float globalNcc = -1f;
        if (hasGlobalVar) {
            double cov = (double) sumAB / totalPixels - meanA * meanB;
            globalNcc = (float) (cov / Math.sqrt(varA * varB));
        }

        double cMeanA = (double) cSumA / contentTotalPixels;
        double cMeanB = (double) cSumB / contentTotalPixels;
        double cVarA = (double) cSumAA / contentTotalPixels - cMeanA * cMeanA;
        double cVarB = (double) cSumBB / contentTotalPixels - cMeanB * cMeanB;
        boolean hasContentVar = (cVarA >= 10.0 && cVarB >= 10.0);
        float contentNcc = -1f;
        if (hasContentVar) {
            double cCov = (double) cSumAB / contentTotalPixels - cMeanA * cMeanB;
            contentNcc = (float) (cCov / Math.sqrt(cVarA * cVarB));
        }

        if (!hasGlobalVar && !hasContentVar) return null;

        float minNcc = smallOverlap ? 0.92f : 0.88f;
        float maxSubMad = smallOverlap ? 5.5f : 7.0f;
        float maxContentSubMad = smallOverlap ? 8.0f : 10.0f;
        float minSubExact = smallOverlap ? 0.90f : 0.86f;
        float minContentSubExact = smallOverlap ? 0.84f : 0.78f;

        float effectiveNcc;
        if (hasGlobalVar && hasContentVar) {
            if (globalNcc < minNcc || contentNcc < minNcc - 0.03f) return null;
            effectiveNcc = Math.min(globalNcc, contentNcc);
        } else if (hasContentVar) {
            // 大面积纯白留白 + 少量文字时，全局方差被空白稀释，改用内容行严格 NCC 验收
            if (contentNcc < Math.max(0.90f, minNcc) || contentSubMad > 7.0f) return null;
            effectiveNcc = contentNcc;
        } else {
            if (globalNcc < minNcc) return null;
            effectiveNcc = globalNcc;
        }

        if (subMad > maxSubMad || contentSubMad > maxContentSubMad
                || subExactRatio < minSubExact || contentSubExactRatio < minContentSubExact) {
            return null;
        }

        float score = subMad * 0.4f + contentSubMad * 0.6f
                + (1f - effectiveNcc) * 60f
                + (1f - contentSubExactRatio) * 30f
                + (smallOverlap ? 1.5f : 0f);
        return new StitchMatch(dy, bestStart, bestEnd, score);
    }

    /**
     * 长空白区无缝跨区续接（仅在常规像素匹配返回 null 时作为兜底调用）：
     * 1. 若 next 整帧为与 prev 底部同色的纯空白区，返回 passThrough，提示继续滚动而不报错；
     * 2. 若 prev 底部与 next 顶部存在同色大空白区（且满足无损安全条件：有可信系统滚动量、经过纯白中间帧，或空白带合计 >= 半屏），
     *    在纯空白带内部无痕对接，绝不吞掉正常正文段落。
     */
    public static BlankBridgeResult tryBlankBridgeDown(
            FrameFeature prev, FrameFeature next,
            int scrollDeltaYHint, boolean passedIntermediateBlank, int prevBridgeBgLuma) {
        if (prev == null || next == null || prev.height != next.height) return null;
        int h = prev.height;
        if (h < 80) return null;
        if (scrollDeltaYHint < 0) return null; // 明确向上滚动时不触发向下跨空白拼接

        // 1. 识别选区顶部/底部可能存在的静态固定栏（仅在含真实非空白纹理且逐行一致时视作固定栏）
        int maxStatic = h / 4;
        int staticTop = 0;
        for (int y = 0; y < maxStatic; y++) {
            if (computeRowMad(prev, y, next, y) > 6) break;
            if (prev.rowContrast[y] >= 18 || prev.rowVariance[y] >= 3) {
                staticTop = y + 1;
            }
        }
        int staticBot = 0;
        for (int y = h - 1; y >= h - maxStatic; y--) {
            if (computeRowMad(prev, y, next, y) > 6) break;
            if (prev.rowContrast[y] >= 18 || prev.rowVariance[y] >= 3) {
                staticBot = h - y;
            }
        }

        int effTop = staticTop;
        int effBot = h - staticBot;
        int effH = effBot - effTop;
        if (effH < 80) return null;

        // 2. 测量 prev 底部连续纯空白带与 next 顶部连续纯空白带
        int prevBg = prev.rowMeanLuma[effBot - 1];
        int prevTrailingBlank = 0;
        for (int y = effBot - 1; y >= effTop; y--) {
            if (!isUniformBlankRow(prev, y, prevBg)) break;
            prevTrailingBlank++;
        }

        int nextBg = next.rowMeanLuma[effTop];
        int nextLeadingBlank = 0;
        for (int y = effTop; y < effBot; y++) {
            if (!isUniformBlankRow(next, y, nextBg)) break;
            nextLeadingBlank++;
        }

        if (prevTrailingBlank <= 0 || nextLeadingBlank <= 0) return null;
        if (Math.abs(prevBg - nextBg) > 8) return null;

        // 3. 若 next 有效滚动区整屏均为同色纯空白，标记已进入空白过渡区，保持锚点等待下文出现
        boolean nextAllBlank = (nextLeadingBlank >= effH - 8);
        if (nextAllBlank) {
            if (prevTrailingBlank >= Math.max(24, effH / 16)) {
                return BlankBridgeResult.passThrough(prevBg);
            }
            return null;
        }

        // 4. 确认 next 在空白带之后确实出现了新的非空白内容
        int nextContentRows = 0;
        for (int y = effTop + nextLeadingBlank; y < effBot; y++) {
            if (next.contentRow[y]) nextContentRows++;
        }
        if (nextContentRows < 6) return null;

        int chosenDy = -1;
        int overlapInBlank = Math.min(prevTrailingBlank, nextLeadingBlank);

        // 规则 1：系统无障碍滚动增量可用，且该偏移下的整个重叠区均落入同色纯空白带
        if (scrollDeltaYHint >= 20 && scrollDeltaYHint <= effH - 16) {
            int hintOverlap = effH - scrollDeltaYHint;
            if (hintOverlap <= prevTrailingBlank && hintOverlap <= nextLeadingBlank) {
                chosenDy = scrollDeltaYHint;
                overlapInBlank = hintOverlap;
            }
        }

        // 规则 2：已经观测到中间纯白过渡帧，且下文顶边仍在选区内（顶部保留同色空白边距）
        if (chosenDy < 0 && passedIntermediateBlank && Math.abs(prevBridgeBgLuma - prevBg) <= 8) {
            if (prevTrailingBlank >= Math.max(24, effH / 16)
                    && nextLeadingBlank >= Math.max(10, effH / 36)) {
                chosenDy = effH - overlapInBlank;
            }
        }

        // 规则 3：两帧直接跨越超长空白带（合计 >= 半屏且至少一侧 >= 1/3 屏），安全无损对接
        if (chosenDy < 0) {
            int minEdge = Math.max(24, effH / 20);
            if (prevTrailingBlank >= minEdge
                    && nextLeadingBlank >= minEdge
                    && (prevTrailingBlank + nextLeadingBlank) >= Math.max(120, effH / 2)
                    && Math.max(prevTrailingBlank, nextLeadingBlank) >= Math.max(80, effH / 3)) {
                chosenDy = effH - overlapInBlank;
            }
        }

        if (chosenDy < 16 || chosenDy >= effH) return null;

        int matchStartNext = effTop;
        int matchEndNext = Math.min(effBot - 1, effTop + Math.max(1, overlapInBlank) - 1);
        StitchMatch match = new StitchMatch(chosenDy, matchStartNext, matchEndNext, 0.5f);
        return BlankBridgeResult.bridged(prevBg, match, staticTop, staticBot);
    }

    private static boolean isUniformBlankRow(FrameFeature f, int y, int refBgLuma) {
        return !f.contentRow[y]
                && f.rowContrast[y] < 18
                && Math.abs(f.rowMeanLuma[y] - refBgLuma) <= 6;
    }

    private static int computeRowMad(FrameFeature a, int yA, FrameFeature b, int yB) {
        int offA = yA * SAMPLE_COLS;
        int offB = yB * SAMPLE_COLS;
        int diff = 0;
        for (int c = 0; c < SAMPLE_COLS; c++) {
            diff += Math.abs(a.lumaGrid[offA + c] - b.lumaGrid[offB + c]);
        }
        return diff / SAMPLE_COLS;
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

    /**
     * 在已验证重叠区的 [minTrim, maxTrim] 范围内寻找综合最干净且两帧完全一致的接缝行，
     * 避免把底部手势条、悬浮指示器或半行文字切入接缝。
     */
    public static int findBestCleanSeamTrim(
            FrameFeature prev, FrameFeature next, int dy, int minTrim, int maxTrim, boolean fromBottom) {
        if (prev == null || next == null || maxTrim < minTrim) return minTrim;
        int h = prev.height;
        int bestTrim = minTrim;
        int bestCost = Integer.MAX_VALUE;
        for (int s = minTrim; s <= maxTrim; s++) {
            int y = fromBottom ? (h - s) : s;
            int otherY = fromBottom ? (y - dy) : (y + dy);
            if (y <= 1 || y >= h - 1 || otherY < 0 || otherY >= next.height) continue;
            int cost = prev.rowVariance[y - 1]
                    + prev.rowVariance[y] * 2
                    + prev.rowVariance[y + 1]
                    + (prev.rowContrast[y] >> 2)
                    + computeRowMad(prev, y, next, otherY) * 4;
            if (cost < bestCost) {
                bestCost = cost;
                bestTrim = s;
                if (bestCost == 0) break;
            }
        }
        return bestTrim;
    }
}

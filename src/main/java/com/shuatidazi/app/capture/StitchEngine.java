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
        public final int[] lumaGrid;     // height * SAMPLE_COLS (0..255)
        public final int[] bandProfile;  // height * BANDS (0..255)
        public final int[] rowVariance;  // height: 每行水平相邻亮度差均值
        public final int[] rowMeanLuma;  // height: 每行平均亮度 (0..255)
        public final int[] rowContrast;  // height: 每行 maxLuma - minLuma (0..255)
        public final boolean[] contentRow; // height: 是否包含真实文字/图形/分隔线特征

        public FrameFeature(int height, int[] lumaGrid, int[] bandProfile, int[] rowVariance) {
            this.height = height;
            this.lumaGrid = lumaGrid;
            this.bandProfile = bandProfile;
            this.rowVariance = rowVariance;
            this.rowMeanLuma = new int[height];
            this.rowContrast = new int[height];
            this.contentRow = new boolean[height];

            for (int y = 0; y < height; y++) {
                int off = y * SAMPLE_COLS;
                int sum = 0;
                int minL = 255;
                int maxL = 0;
                for (int c = 0; c < SAMPLE_COLS; c++) {
                    int lum = lumaGrid[off + c];
                    sum += lum;
                    if (lum < minL) minL = lum;
                    if (lum > maxL) maxL = lum;
                }
                rowMeanLuma[y] = sum / SAMPLE_COLS;
                rowContrast[y] = maxL - minL;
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
            boolean[] cols = new boolean[SAMPLE_COLS];
            Arrays.fill(cols, true);
            boolean[] bands = new boolean[BANDS];
            Arrays.fill(bands, true);
            return new StaticBounds(h, 0, h, cols, SAMPLE_COLS, bands);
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

    private static boolean isStaticRow(FrameFeature prev, FrameFeature next, int y) {
        int off = y * SAMPLE_COLS;
        int same = 0;
        for (int c = 0; c < SAMPLE_COLS; c++) {
            if (Math.abs(prev.lumaGrid[off + c] - next.lumaGrid[off + c]) <= 8) {
                same++;
            }
        }
        return same * 100 >= SAMPLE_COLS * 88;
    }

    public static StaticBounds detectStaticBounds(FrameFeature prev, FrameFeature next) {
        if (prev == null || next == null || prev.height != next.height || prev.height <= 0) {
            return StaticBounds.fullFrame(prev == null ? 0 : prev.height);
        }
        int h = prev.height;
        int maxStaticY = (h * 35) / 100;

        int staticTop = 0;
        int badRun = 0;
        for (int y = 0; y < maxStaticY; y++) {
            if (isStaticRow(prev, next, y)) {
                badRun = 0;
                if (prev.contentRow[y] || prev.rowContrast[y] >= 18 || prev.rowVariance[y] >= 3) {
                    staticTop = y + 1;
                }
            } else {
                badRun++;
                if (badRun > 4) break;
            }
        }

        int staticBot = 0;
        badRun = 0;
        for (int y = h - 1; y >= h - maxStaticY; y--) {
            if (isStaticRow(prev, next, y)) {
                badRun = 0;
                if (prev.contentRow[y] || prev.rowContrast[y] >= 18 || prev.rowVariance[y] >= 3) {
                    staticBot = h - y;
                }
            } else {
                badRun++;
                if (badRun > 4) break;
            }
        }

        int effH = (h - staticBot) - staticTop;
        if (effH < Math.max(60, h / 4)) {
            staticTop = 0;
            staticBot = 0;
        }
        int effTop = staticTop;
        int effBot = h - staticBot;
        effH = effBot - effTop;

        boolean[] activeCol = new boolean[SAMPLE_COLS];
        Arrays.fill(activeCol, true);
        int activeColCount = SAMPLE_COLS;

        int rowStep = Math.max(1, effH / 80);
        int[] minL = new int[SAMPLE_COLS];
        int[] maxL = new int[SAMPLE_COLS];
        int[] diffSum = new int[SAMPLE_COLS];
        Arrays.fill(minL, 255);
        int rows = 0;
        for (int y = effTop; y < effBot; y += rowStep) {
            int off = y * SAMPLE_COLS;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                int a = prev.lumaGrid[off + c];
                int b = next.lumaGrid[off + c];
                if (a < minL[c]) minL[c] = a;
                if (a > maxL[c]) maxL[c] = a;
                diffSum[c] += Math.abs(a - b);
            }
            rows++;
        }

        if (rows > 0) {
            boolean[] isTexturedStatic = new boolean[SAMPLE_COLS];
            boolean[] isChanging = new boolean[SAMPLE_COLS];
            int texturedStaticCols = 0;
            int changingCols = 0;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                int colVertRange = maxL[c] - minL[c];
                float colSameMad = (float) diffSum[c] / rows;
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
                for (int c = 0; c < SAMPLE_COLS; c++) {
                    activeCol[c] = !isTexturedStatic[c];
                }
                // 桥接左/右边缘与静止列之间 <= 3 列的细窄纯色分隔缝
                int firstInactive = -1;
                int lastInactive = -1;
                for (int c = 0; c < SAMPLE_COLS; c++) {
                    if (!activeCol[c]) {
                        if (firstInactive < 0) firstInactive = c;
                        lastInactive = c;
                    }
                }
                if (firstInactive > 0 && firstInactive <= 3) {
                    for (int c = 0; c < firstInactive; c++) activeCol[c] = false;
                }
                if (lastInactive >= 0 && (SAMPLE_COLS - 1 - lastInactive) > 0
                        && (SAMPLE_COLS - 1 - lastInactive) <= 3) {
                    for (int c = lastInactive + 1; c < SAMPLE_COLS; c++) activeCol[c] = false;
                }
                // 桥接两个静止列之间 <= 3 列的窄缝
                int prevInact = -1;
                for (int c = 0; c < SAMPLE_COLS; c++) {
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
                for (int c = 0; c < SAMPLE_COLS; c++) {
                    if (activeCol[c]) {
                        remActive++;
                        if (isChanging[c]) remChanging++;
                    }
                }
                if (remActive >= Math.max(16, SAMPLE_COLS / 4) && remChanging >= 8) {
                    activeColCount = remActive;
                } else {
                    Arrays.fill(activeCol, true);
                    activeColCount = SAMPLE_COLS;
                }
            }
        }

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
        if (activeBandCount < 2) {
            Arrays.fill(activeBand, true);
        }
        return new StaticBounds(h, effTop, effBot, activeCol, activeColCount, activeBand);
    }

    /**
     * 判断两帧是否在视觉上等价未滚动（忽略状态栏时间跳动、闪烁光标、鼠标指针、局部滚动条变化）。
     */
    public static boolean isEffectivelyUnchanged(FrameFeature prev, FrameFeature next) {
        if (prev == null || next == null || prev.height != next.height || prev.height <= 0) {
            return false;
        }
        int h = prev.height;
        int rowStep = Math.max(1, h / 120);
        int totalRows = 0;
        int sameRows = 0;
        int contentRows = 0;
        int sameContentRows = 0;
        for (int y = 0; y < h; y += rowStep) {
            int off = y * SAMPLE_COLS;
            int goodCols = 0;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (Math.abs(prev.lumaGrid[off + c] - next.lumaGrid[off + c]) <= 10) {
                    goodCols++;
                }
            }
            boolean rowSame = (goodCols * 100 >= SAMPLE_COLS * 92);
            totalRows++;
            if (rowSame) sameRows++;
            if (prev.contentRow[y] || next.contentRow[y]) {
                contentRows++;
                if (rowSame) sameContentRows++;
            }
        }
        return totalRows > 0
                && sameRows * 100 >= totalRows * 90
                && (contentRows == 0 || sameContentRows * 100 >= contentRows * 88);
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

    private static boolean isActiveContentRow(FrameFeature prev, int py, FrameFeature next, int ny, StaticBounds sb) {
        if (sb.activeColCount == SAMPLE_COLS) {
            return prev.contentRow[py] || next.contentRow[ny];
        }
        return hasActiveColumnContent(prev, py, sb.activeCol) || hasActiveColumnContent(next, ny, sb.activeCol);
    }

    private static boolean hasActiveColumnContent(FrameFeature f, int y, boolean[] activeCol) {
        int off = y * SAMPLE_COLS;
        int minL = 255;
        int maxL = 0;
        int prevL = -1;
        int varSum = 0;
        int adjCount = 0;
        for (int c = 0; c < SAMPLE_COLS; c++) {
            if (!activeCol[c]) continue;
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
        if (prev == null || next == null || prev.height != next.height || maxTinyDy < 1) {
            return false;
        }
        StaticBounds sb = detectStaticBounds(prev, next);
        int effH = sb.effBot - sb.effTop;
        if (effH < 24) return false;
        int limit = Math.min(maxTinyDy, effH - 16);
        for (int dy = 1; dy <= limit; dy++) {
            if (matchesTinyShiftOneWay(prev, next, sb, dy)
                    || matchesTinyShiftOneWay(next, prev, sb, dy)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesTinyShiftOneWay(FrameFeature prev, FrameFeature next, StaticBounds sb, int dy) {
        int overlap = sb.effBot - sb.effTop - dy;
        if (overlap < 16) return false;
        int step = Math.max(1, overlap / 100);
        int contentRows = 0;
        int goodContentRows = 0;
        for (int y = sb.effTop; y < sb.effBot - dy; y += step) {
            int py = y + dy;
            if (!isActiveContentRow(prev, py, next, y, sb)) continue;
            contentRows++;
            int goodCols = 0;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (!sb.activeCol[c]) continue;
                if (subPixelError(prev, next, py, y, c) <= 14) {
                    goodCols++;
                }
            }
            if (goodCols * 100 >= sb.activeColCount * 84) {
                goodContentRows++;
            }
        }
        return contentRows >= 4 && goodContentRows * 100 >= contentRows * 82;
    }

    public static StitchMatch findVerticalScrollOffset(FrameFeature prev, FrameFeature next) {
        return findVerticalScrollOffset(prev, next, 0);
    }

    public static StitchMatch findVerticalScrollOffset(FrameFeature prev, FrameFeature next, int scrollDeltaYHint) {
        if (prev == null || next == null || prev.height != next.height || prev.height <= 0) {
            return null;
        }
        StaticBounds sb = detectStaticBounds(prev, next);
        StitchMatch match = findVerticalScrollOffsetWithBounds(prev, next, sb, scrollDeltaYHint);
        if (match == null && sb.hasStaticMask()) {
            match = findVerticalScrollOffsetWithBounds(prev, next, StaticBounds.fullFrame(prev.height), scrollDeltaYHint);
        }
        return match;
    }

    private static StitchMatch findVerticalScrollOffsetWithBounds(
            FrameFeature prev, FrameFeature next, StaticBounds sb, int scrollDeltaYHint) {
        int effH = sb.effBot - sb.effTop;
        int minDy = Math.max(6, Math.min(14, effH / 100));
        int minEffOverlap = Math.max(32, Math.min(64, effH / 16));
        int maxDy = effH - minEffOverlap;
        if (maxDy <= minDy) return null;

        // 1. 全覆盖内容加权多带粗搜索（避开固定顶/底栏与侧边栏）
        final int topK = 20;
        int[] bestDys = new int[topK];
        float[] bestScores = new float[topK];
        for (int i = 0; i < topK; i++) {
            bestDys[i] = -1;
            bestScores[i] = Float.MAX_VALUE;
        }

        for (int dy = minDy; dy <= maxDy; dy += 2) {
            float score = evaluateBandOffsetRobust(prev, next, dy, sb);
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

        // 2. 逐像素 + 逐行 2D 严格内点精配（同时支持 0.5px 亚像素容差与离群点容忍）
        List<StitchMatch> candidates = new ArrayList<>(topK + 1);
        StitchMatch best = null;
        for (int i = 0; i < topK; i++) {
            int center = bestDys[i];
            if (center < 0) continue;
            int lo = Math.max(minDy, center - 3);
            int hi = Math.min(maxDy, center + 3);
            StitchMatch localBest = null;
            for (int dy = lo; dy <= hi; dy++) {
                StitchMatch m = evaluate2DOffsetStrict(prev, next, dy, sb);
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
                StitchMatch m = evaluate2DOffsetStrict(prev, next, dy, sb);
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
        if (checkpoints == null || checkpoints.isEmpty() || next == null || currentAddedHeight <= 0) {
            return -1;
        }
        for (int i = checkpoints.size() - 1; i >= 0; i--) {
            Checkpoint cp = checkpoints.get(i);
            if (cp == null || cp.feature == null || cp.addedHeight >= currentAddedHeight) continue;
            if (isEffectivelyUnchanged(cp.feature, next)) {
                return cp.addedHeight;
            }
            if (isDownDirection) {
                StitchMatch fwd = findVerticalScrollOffset(cp.feature, next);
                if (fwd != null) {
                    int candidate = cp.addedHeight + fwd.dy;
                    if (candidate >= 0 && candidate < currentAddedHeight) {
                        return candidate;
                    }
                }
                StitchMatch bwd = findVerticalScrollOffset(next, cp.feature);
                if (bwd != null) {
                    int candidate = cp.addedHeight - bwd.dy;
                    if (candidate >= 0 && candidate < currentAddedHeight) {
                        return candidate;
                    }
                }
            } else {
                StitchMatch fwd = findVerticalScrollOffset(next, cp.feature);
                if (fwd != null) {
                    int candidate = cp.addedHeight + fwd.dy;
                    if (candidate >= 0 && candidate < currentAddedHeight) {
                        return candidate;
                    }
                }
                StitchMatch bwd = findVerticalScrollOffset(cp.feature, next);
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

    /**
     * 内容加权鲁棒粗搜：
     * 1. 截断单行误差，避免固定顶/底栏淹没真实重叠区；
     * 2. 重点考核内容行对齐度，纯空白互相对齐直接重罚，避免空白区假零分挤出真实偏移。
     */
    public static float evaluateBandOffsetRobust(FrameFeature prev, FrameFeature next, int dy) {
        return evaluateBandOffsetRobust(prev, next, dy, StaticBounds.fullFrame(prev.height));
    }

    public static float evaluateBandOffsetRobust(FrameFeature prev, FrameFeature next, int dy, StaticBounds sb) {
        int effTop = sb.effTop;
        int effBot = sb.effBot;
        int overlap = effBot - effTop - dy;
        if (overlap <= 0) return 999f;

        long clippedDiffSum = 0;
        int matchedRows = 0;
        int totalRows = 0;

        long contentDiffSum = 0;
        int matchedContentRows = 0;
        int contentRows = 0;

        int[] prevBand = prev.bandProfile;
        int[] nextBand = next.bandProfile;
        boolean[] prevContent = prev.contentRow;
        boolean[] nextContent = next.contentRow;
        boolean[] activeBand = sb.activeBand;
        boolean colMasked = (sb.activeColCount < SAMPLE_COLS);

        int activeBands = 0;
        for (int b = 0; b < BANDS; b++) {
            if (activeBand[b]) activeBands++;
        }
        if (activeBands <= 0) return 999f;

        for (int y = effTop; y < effBot - dy; y += 2) {
            int offP = (y + dy) * BANDS;
            int offN = y * BANDS;
            int rowDiff = 0;
            int minBP = 255, maxBP = 0, minBN = 255, maxBN = 0;
            for (int b = 0; b < BANDS; b++) {
                if (!activeBand[b]) continue;
                int vp = prevBand[offP + b];
                int vn = nextBand[offN + b];
                rowDiff += Math.abs(vp - vn);
                if (colMasked) {
                    if (vp < minBP) minBP = vp;
                    if (vp > maxBP) maxBP = vp;
                    if (vn < minBN) minBN = vn;
                    if (vn > maxBN) maxBN = vn;
                }
            }
            int rowMad = rowDiff / activeBands;
            clippedDiffSum += Math.min(30, rowMad);
            if (rowMad <= 6) matchedRows++;
            totalRows++;

            boolean isContent = colMasked
                    ? ((maxBP - minBP >= 14) || (maxBN - minBN >= 14))
                    : (prevContent[y + dy] || nextContent[y]);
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
     * 1. 逐行找出连续一致的滚动重叠区间 [matchStartNext, matchEndNext]（自动排除固定顶/底栏与侧边栏）；
     * 2. 支持 0.5px 垂直亚像素容差与局部离群点容忍（抗鼠标指针/闪烁光标/悬浮按钮）；
     * 3. 同时计算全局 NCC 与内容行 NCC：大面积留白 + 少量文字时不被空白稀释方差。
     */
    public static StitchMatch evaluate2DOffsetStrict(FrameFeature prev, FrameFeature next, int dy) {
        return evaluate2DOffsetStrict(prev, next, dy, StaticBounds.fullFrame(prev.height));
    }

    public static StitchMatch evaluate2DOffsetStrict(FrameFeature prev, FrameFeature next, int dy, StaticBounds sb) {
        int effTop = sb.effTop;
        int effBot = sb.effBot;
        int effOverlap = effBot - effTop - dy;
        if (effOverlap < 32) return null;

        int activeColCount = sb.activeColCount;
        boolean[] activeCol = sb.activeCol;
        boolean[] inlier = new boolean[effOverlap];
        for (int i = 0; i < effOverlap; i++) {
            int ny = effTop + i;
            int py = ny + dy;
            int goodCols = 0;
            int clippedSum = 0;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (!activeCol[c]) continue;
                int dSub = subPixelError(prev, next, py, ny, c);
                if (dSub <= 14) goodCols++;
                clippedSum += Math.min(40, dSub);
            }
            inlier[i] = (goodCols * 100 >= activeColCount * 84) && (clippedSum <= activeColCount * 9);
        }

        // 查找最长连续内点段（容忍鼠标指针/光标/小徽章造成的连续缺口）
        int maxBadGap = Math.max(6, Math.min(14, effOverlap / 18));
        int bestStart = -1, bestEnd = -1, bestLen = 0;
        int curStart = -1, lastGood = -1, badGap = 0;
        for (int i = 0; i < effOverlap; i++) {
            if (inlier[i]) {
                if (curStart < 0) curStart = i;
                lastGood = i;
                badGap = 0;
            } else if (curStart >= 0) {
                badGap++;
                if (badGap > maxBadGap) {
                    int len = lastGood - curStart + 1;
                    if (len > bestLen) {
                        bestLen = len;
                        bestStart = effTop + curStart;
                        bestEnd = effTop + lastGood;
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
                bestStart = effTop + curStart;
                bestEnd = effTop + lastGood;
            }
        }

        int minRun = (effOverlap < 72)
                ? Math.max(26, effOverlap - 12)
                : Math.max(40, effOverlap / 4);
        if (bestLen < minRun || bestStart < 0) return null;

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

        for (int ny = bestStart; ny <= bestEnd; ny++) {
            int py = ny + dy;
            int offP = py * SAMPLE_COLS;
            int offN = ny * SAMPLE_COLS;
            boolean isContentRow = isActiveContentRow(prev, py, next, ny, sb);
            if (isContentRow) contentRows++;
            for (int c = 0; c < SAMPLE_COLS; c++) {
                if (!activeCol[c]) continue;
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

        boolean smallOverlap = (effOverlap < 80 || bestLen < 60);
        int minContentRows = smallOverlap ? 6 : 5;
        if (totalPixels == 0 || contentRows < minContentRows || contentTotalPixels == 0) return null;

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
}

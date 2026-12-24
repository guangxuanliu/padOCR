package com.shuatidazi.app.capture;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class StitchEngineTest {

    @Test
    public void testFindBestBlankRowTrimFindsZeroVarianceGap() {
        int h = 100;
        int[] var = new int[h];
        for (int y = 0; y < h; y++) var[y] = 25;
        // 在 y = 79..81 处构造 3 行纯白空白缝隙，中心 y = 80（fromBottom 时 s = 100 - 80 = 20）
        for (int y = 79; y <= 81; y++) var[y] = 0;

        int trim = StitchEngine.findBestBlankRowTrimInRange(var, h, 10, 30, true);
        assertEquals(20, trim);
    }

    @Test
    public void testFindVerticalScrollOffsetOnSyntheticFrames() {
        int h = 240;
        int trueDy = 64;
        int totalH = h + trueDy + 20;
        int[][] page = buildRichPage(totalH);

        StitchEngine.FrameFeature prev = sliceFromLuma(page[0], 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(page[0], trueDy, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull(match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testFindVerticalScrollOffsetWithLongBlankAndShortLeftText() {
        int h = 600;
        int trueDy = 135;
        int totalH = h + trueDy + 40;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] pageLuma = new int[totalH * cols];
        Arrays.fill(pageLuma, 250);

        // 在大块纯白页面中，仅在 y = 160..186 放一行偏左的短文字（占左侧 12% 宽度），其余 85% 全是空白
        drawSparseTextBand(pageLuma, 160, 186, 2, 14, 1);
        // 下方远离重叠区放另一行新题干
        drawSparseTextBand(pageLuma, 660, 690, 2, 40, 7);

        StitchEngine.FrameFeature prev = sliceFromLuma(pageLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(pageLuma, trueDy, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("大块留白 + 左侧短文字应当精确对齐而非提示未对齐重叠区", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testFindVerticalScrollOffsetWithFastScrollSmallOverlap() {
        int h = 600;
        int trueDy = 536; // 仅保留 64px（约 10.6%）重叠区
        int totalH = h + trueDy + 20;
        int[][] page = buildRichPage(totalH);

        StitchEngine.FrameFeature prev = sliceFromLuma(page[0], 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(page[0], trueDy, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("快速滚动留 10% 重叠区也应准确对齐", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testFindVerticalScrollOffsetRejectsPureBlank() {
        int h = 400;
        int[] blank = new int[h * StitchEngine.SAMPLE_COLS];
        Arrays.fill(blank, 255);

        StitchEngine.FrameFeature prev = sliceFromLuma(blank, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(blank, 0, h);

        assertNull(StitchEngine.findVerticalScrollOffset(prev, next));
    }

    @Test
    public void testFindVerticalScrollOffsetWithFixedHeaderAndFooter() {
        int h = 480;
        int trueDy = 150;
        int totalH = h + trueDy + 40;
        int cols = StitchEngine.SAMPLE_COLS;
        int[][] page = buildRichPage(totalH);

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(page[0], 0, prevLuma, 0, h * cols);
        System.arraycopy(page[0], trueDy * cols, nextLuma, 0, h * cols);

        // 覆盖 60px 固定顶栏与 60px 固定底栏
        for (int y = 0; y < 60; y++) {
            for (int c = 0; c < cols; c++) {
                int bar = (c % 5 == 0) ? 80 : 210;
                prevLuma[y * cols + c] = bar;
                nextLuma[y * cols + c] = bar;
            }
        }
        for (int y = h - 60; y < h; y++) {
            for (int c = 0; c < cols; c++) {
                int bar = (c % 7 == 0) ? 60 : 230;
                prevLuma[y * cols + c] = bar;
                nextLuma[y * cols + c] = bar;
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull(match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testBlankBridgePassThroughOnPureBlankMiddleFrame() {
        int h = 600;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 252);
        Arrays.fill(nextLuma, 252);
        drawSparseTextBand(prevLuma, 20, 180, 4, 70, 3);

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.BlankBridgeResult res = StitchEngine.tryBlankBridgeDown(prev, next, 0, false, -1);
        assertNotNull(res);
        assertTrue(res.isPureBlankPassThrough);
        assertNull(res.match);
    }

    @Test
    public void testBlankBridgeDirectLargeBlankGap() {
        int h = 600;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 255);
        Arrays.fill(nextLuma, 255);

        // prev: 上方 160px 为题目 1，下方 440px 全白
        drawSparseTextBand(prevLuma, 20, 160, 4, 75, 2);
        // next: 上方 200px 全白，下方 400px 为解析内容
        drawSparseTextBand(nextLuma, 200, 560, 4, 75, 11);

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        assertNull(StitchEngine.findVerticalScrollOffset(prev, next));
        StitchEngine.BlankBridgeResult res = StitchEngine.tryBlankBridgeDown(prev, next, 0, false, -1);
        assertNotNull(res);
        assertFalse(res.isPureBlankPassThrough);
        assertNotNull(res.match);
        assertEquals(400, res.match.dy);
        assertEquals(0, res.staticBot);
    }

    @Test
    public void testBlankBridgeAfterIntermediatePureBlankFrame() {
        int h = 600;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 250);
        Arrays.fill(nextLuma, 250);

        drawSparseTextBand(prevLuma, 40, 350, 6, 80, 5);
        drawSparseTextBand(nextLuma, 40, 520, 6, 80, 19);

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.BlankBridgeResult res = StitchEngine.tryBlankBridgeDown(prev, next, 0, true, 250);
        assertNotNull(res);
        assertFalse(res.isPureBlankPassThrough);
        assertNotNull(res.match);
        assertEquals(560, res.match.dy);
    }

    @Test
    public void testBlankBridgeWithScrollDeltaYHint() {
        int h = 600;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 255);
        Arrays.fill(nextLuma, 255);

        // prev 底部 200px 空白，next 顶部 200px 空白；系统滚动量 450px（重叠区 150px 完全落入空白带）
        drawSparseTextBand(prevLuma, 40, 400, 6, 76, 4);
        drawSparseTextBand(nextLuma, 200, 560, 6, 76, 17);

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.BlankBridgeResult res = StitchEngine.tryBlankBridgeDown(prev, next, 450, false, -1);
        assertNotNull(res);
        assertFalse(res.isPureBlankPassThrough);
        assertNotNull(res.match);
        assertEquals(450, res.match.dy);
    }

    @Test
    public void testBlankBridgeRejectsSmallParagraphMargins() {
        int h = 600;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 255);
        Arrays.fill(nextLuma, 255);

        // 普通段间距仅 50px，若跳过了一整段正文绝不能误判为空白桥接
        drawSparseTextBand(prevLuma, 20, 550, 4, 80, 3);
        drawSparseTextBand(nextLuma, 50, 580, 4, 80, 13);

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        assertNull(StitchEngine.tryBlankBridgeDown(prev, next, 0, false, -1));
    }

    @Test
    public void testBlankBridgeRejectsUpwardScrollHint() {
        int h = 600;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 255);
        Arrays.fill(nextLuma, 255);

        drawSparseTextBand(prevLuma, 20, 160, 4, 75, 2);
        drawSparseTextBand(nextLuma, 200, 560, 4, 75, 11);

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        assertNull(StitchEngine.tryBlankBridgeDown(prev, next, -120, false, -1));
    }

    @Test
    public void testBlankBridgeWithStaticFooterStripped() {
        int h = 600;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 255);
        Arrays.fill(nextLuma, 255);

        drawSparseTextBand(prevLuma, 20, 160, 4, 75, 2);
        drawSparseTextBand(nextLuma, 200, 520, 4, 75, 11);
        // 底部 40px 固定栏
        for (int y = h - 40; y < h; y++) {
            for (int c = 0; c < cols; c++) {
                int bar = (c % 6 == 0) ? 70 : 225;
                prevLuma[y * cols + c] = bar;
                nextLuma[y * cols + c] = bar;
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.BlankBridgeResult res = StitchEngine.tryBlankBridgeDown(prev, next, 0, false, -1);
        assertNotNull(res);
        assertNotNull(res.match);
        assertEquals(40, res.staticBot);
        assertEquals(360, res.match.dy);
    }

    @Test
    public void testComputeFrameMadExcludingRowsIgnoresOverlayAndDetectsScroll() {
        int h = 600;
        int cols = StitchEngine.SAMPLE_COLS;
        int[][] page = buildRichPage(h + 80);
        int[] base = new int[h * cols];
        int[] sameWithOverlay = new int[h * cols];
        int[] scrolledWithOverlay = new int[h * cols];
        System.arraycopy(page[0], 0, base, 0, h * cols);
        System.arraycopy(page[0], 0, sameWithOverlay, 0, h * cols);
        System.arraycopy(page[0], 40 * cols, scrolledWithOverlay, 0, h * cols);

        // 在底部 [460, 580) 模拟暗色悬浮工具栏遮挡
        for (int y = 460; y < 580; y++) {
            Arrays.fill(sameWithOverlay, y * cols, (y + 1) * cols, 30);
            Arrays.fill(scrolledWithOverlay, y * cols, (y + 1) * cols, 30);
        }

        float madUnchanged = StitchEngine.computeFrameMadExcludingRows(base, sameWithOverlay, h, 450, 590);
        assertTrue("仅工具栏区域有差异时，未遮挡区 MAD 应为 0", madUnchanged >= 0f && madUnchanged < 0.1f);

        float madScrolled = StitchEngine.computeFrameMadExcludingRows(base, scrolledWithOverlay, h, 450, 590);
        assertTrue("页面实际滚动时，未遮挡区 MAD 应显著超过阈值", madScrolled > 10f);

        float madTooCovered = StitchEngine.computeFrameMadExcludingRows(base, sameWithOverlay, h, 0, h - 10);
        assertEquals(-1f, madTooCovered, 0.001f);
    }

    @Test
    public void testFullScreenStaticHeaderFooterAndLeftSidebar() {
        int h = 1000;
        int trueDy = 140;
        int totalH = h + trueDy + 60;
        int cols = StitchEngine.SAMPLE_COLS;
        int[][] page = buildRichPage(totalH);

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(page[0], 0, prevLuma, 0, h * cols);
        System.arraycopy(page[0], trueDy * cols, nextLuma, 0, h * cols);

        // 大尺寸固定顶栏 (200px)、固定底栏 (180px)、左侧 25% 带纹理固定导航栏
        for (int y = 0; y < 200; y++) {
            for (int c = 0; c < cols; c++) {
                int v = ((c * 7 + y) % 5 == 0) ? 55 : 225;
                prevLuma[y * cols + c] = v;
                nextLuma[y * cols + c] = v;
            }
        }
        for (int y = h - 180; y < h; y++) {
            for (int c = 0; c < cols; c++) {
                int v = ((c * 5 + y) % 6 == 0) ? 65 : 230;
                prevLuma[y * cols + c] = v;
                nextLuma[y * cols + c] = v;
            }
        }
        int sidebarCols = cols / 4; // 24 cols (25%)
        for (int y = 0; y < h; y++) {
            for (int c = 0; c < sidebarCols; c++) {
                int v = ((y / 12 + c) % 2 == 0) ? 45 : 205;
                prevLuma[y * cols + c] = v;
                nextLuma[y * cols + c] = v;
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("整屏含大顶/底栏及左侧 25% 固定导航栏时应精确对齐", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testFindVerticalScrollOffsetToleratesLargeStaticCursor() {
        int h = 600;
        int trueDy = 120;
        int totalH = h + trueDy + 40;
        int cols = StitchEngine.SAMPLE_COLS;
        int[][] page = buildRichPage(totalH);

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(page[0], 0, prevLuma, 0, h * cols);
        System.arraycopy(page[0], trueDy * cols, nextLuma, 0, h * cols);

        // 在重叠区域中央模拟 64×64 静止鼠标光标（横向约 6 列，纵向 64 行）
        for (int y = 220; y < 284; y++) {
            for (int c = 40; c < 46; c++) {
                prevLuma[y * cols + c] = 15;
                nextLuma[y * cols + c] = 15;
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("重叠区存在 64×64 静止光标时仍应准确对齐", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testFindVerticalScrollOffsetWithHalfPixelSubPixelShift() {
        int h = 600;
        int trueDy = 110;
        int totalH = h + trueDy + 60;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] pageLuma = new int[totalH * cols];
        Arrays.fill(pageLuma, 250);
        // 构造真实文字笔划块（相邻行高度相关），模拟浏览器/WebView 0.5px 亚像素滚动
        for (int band = 0; band < 12; band++) {
            int y0 = 20 + band * 60;
            for (int y = y0; y < y0 + 26; y++) {
                int rowBase = y * cols;
                for (int c = 8; c < 84; c++) {
                    boolean ink = (((c + band * 3) % 4) == 0) || (y >= y0 + 10 && y <= y0 + 15 && c % 3 != 0);
                    pageLuma[rowBase + c] = ink ? 35 : 250;
                }
            }
        }

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(pageLuma, 0, prevLuma, 0, h * cols);
        for (int y = 0; y < h; y++) {
            int srcA = (y + trueDy) * cols;
            int srcB = (y + trueDy + 1) * cols;
            int dst = y * cols;
            for (int c = 0; c < cols; c++) {
                nextLuma[dst + c] = (pageLuma[srcA + c] + pageLuma[srcB + c]) >> 1;
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("0.5px 亚像素垂直偏移也应稳定对齐", match);
        assertTrue("匹配偏移应接近 trueDy=" + trueDy + "，实际=" + match.dy,
                Math.abs(match.dy - trueDy) <= 1);
    }

    @Test
    public void testIsEffectivelyUnchangedIgnoresClockAndScrollbarButDetectsScroll() {
        int h = 600;
        int cols = StitchEngine.SAMPLE_COLS;
        int[][] page = buildRichPage(h + 40);
        int[] base = new int[h * cols];
        int[] localNoise = new int[h * cols];
        int[] scrolled = new int[h * cols];
        System.arraycopy(page[0], 0, base, 0, h * cols);
        System.arraycopy(page[0], 0, localNoise, 0, h * cols);
        System.arraycopy(page[0], 14 * cols, scrolled, 0, h * cols);

        // 模拟顶栏时间变化与最右侧滚动条/光标局部改动
        for (int y = 4; y < 22; y++) {
            for (int c = 2; c < 10; c++) {
                localNoise[y * cols + c] = 255 - localNoise[y * cols + c];
            }
        }
        for (int y = 200; y < 320; y++) {
            for (int c = cols - 3; c < cols; c++) {
                localNoise[y * cols + c] = 10;
            }
        }

        StitchEngine.FrameFeature fBase = sliceFromLuma(base, 0, h);
        StitchEngine.FrameFeature fNoise = sliceFromLuma(localNoise, 0, h);
        StitchEngine.FrameFeature fScroll = sliceFromLuma(scrolled, 0, h);

        assertTrue(StitchEngine.isEffectivelyUnchanged(fBase, fNoise));
        assertFalse(StitchEngine.isEffectivelyUnchanged(fBase, fScroll));
    }

    @Test
    public void testFindVerticalScrollOffsetSupportsSmallScrollOnTallScreen() {
        int h = 1600;
        int trueDy = 14; // 原 minDy = 1600/60 = 26 会直接漏掉
        int totalH = h + trueDy + 20;
        int[][] page = buildRichPage(totalH);

        StitchEngine.FrameFeature prev = sliceFromLuma(page[0], 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(page[0], trueDy, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("高分辨率屏幕上的小步滚动也应能精确匹配", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testFindCheckpointRollbackNewAddedHeight() {
        int h = 600;
        int totalH = 2200;
        int[][] page = buildRichPage(totalH);

        java.util.List<StitchEngine.Checkpoint> cps = new java.util.ArrayList<>();
        cps.add(new StitchEngine.Checkpoint(0, sliceFromLuma(page[0], 0, h)));
        cps.add(new StitchEngine.Checkpoint(400, sliceFromLuma(page[0], 400, h)));
        cps.add(new StitchEngine.Checkpoint(850, sliceFromLuma(page[0], 850, h)));
        cps.add(new StitchEngine.Checkpoint(1300, sliceFromLuma(page[0], 1300, h)));

        // 用户从 added=1300 一路回滚到 y=250（远超上一帧底锚点），应精确恢复到 250
        StitchEngine.FrameFeature rolledBack = sliceFromLuma(page[0], 250, h);
        int newAdded = StitchEngine.findCheckpointRollbackNewAddedHeight(cps, 1300, rolledBack, true);
        assertEquals(250, newAdded);

        // 用户一路滚回起点 y=0，应精确恢复到 0
        StitchEngine.FrameFeature backToStart = sliceFromLuma(page[0], 0, h);
        assertEquals(0, StitchEngine.findCheckpointRollbackNewAddedHeight(cps, 1300, backToStart, true));
    }

    private static int[][] buildRichPage(int totalH) {
        int cols = StitchEngine.SAMPLE_COLS;
        int[] pageLuma = new int[totalH * cols];
        for (int y = 0; y < totalH; y++) {
            int rowBase = y * cols;
            for (int c = 0; c < cols; c++) {
                long h = (y * 2654435761L) ^ (c * 2246822519L) ^ ((long) (y / 7) * 3266489917L);
                h ^= (h >>> 15);
                h *= 2246822519L;
                h ^= (h >>> 13);
                pageLuma[rowBase + c] = (int) (Math.abs(h) % 200) + 20;
            }
        }
        return new int[][]{pageLuma};
    }

    private static void drawSparseTextBand(int[] luma, int yStart, int yEnd, int cStart, int cEnd, int seed) {
        int cols = StitchEngine.SAMPLE_COLS;
        for (int y = yStart; y < yEnd; y++) {
            int rowBase = y * cols;
            for (int c = cStart; c < cEnd; c++) {
                boolean ink = (((y * 13 + c * 7 + seed * 31) % 5) == 0) || (((y + c * seed) % 7) == 0);
                luma[rowBase + c] = ink ? 35 : 250;
            }
        }
    }

    private static StitchEngine.FrameFeature sliceFromLuma(int[] pageLuma, int startY, int h) {
        int cols = StitchEngine.SAMPLE_COLS;
        int bands = StitchEngine.BANDS;
        int colPerBand = cols / bands;

        int[] luma = new int[h * cols];
        int[] band = new int[h * bands];
        int[] var = new int[h];

        System.arraycopy(pageLuma, startY * cols, luma, 0, h * cols);
        for (int y = 0; y < h; y++) {
            int rowBase = y * cols;
            int sumVar = 0;
            for (int c = 1; c < cols; c++) {
                sumVar += Math.abs(luma[rowBase + c] - luma[rowBase + c - 1]);
            }
            var[y] = sumVar / (cols - 1);
            int bBase = y * bands;
            for (int b = 0; b < bands; b++) {
                int s = 0;
                for (int c = b * colPerBand; c < (b + 1) * colPerBand; c++) {
                    s += luma[rowBase + c];
                }
                band[bBase + b] = s / colPerBand;
            }
        }
        return new StitchEngine.FrameFeature(h, luma, band, var);
    }
}

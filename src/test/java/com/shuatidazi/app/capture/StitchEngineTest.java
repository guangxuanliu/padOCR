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

    @Test
    public void testRejectsCrossPageSameFooterAndPageBreakWithDifferentPageNumber() {
        int h = 800;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 255);
        Arrays.fill(nextLuma, 255);

        // prev（第2页底部）：上方是第2/3题正文，y=510横线，y=520..538页脚 "2 | 套卷1"，y=556..559灰分隔带，下方空白
        drawDistinctTextBlock(prevLuma, 60, 480, 6, 86, 101);
        for (int c = 8; c < 88; c++) prevLuma[510 * cols + c] = 160;
        drawDistinctTextBlock(prevLuma, 520, 538, 44, 58, 999);
        drawDistinctTextBlock(prevLuma, 520, 538, 39, 42, 20); // 页码 "2"
        for (int y = 556; y <= 559; y++) Arrays.fill(prevLuma, y * cols, (y + 1) * cols, 236);

        // next（第4页底部 + 第5页第12题）：整体上移 dy=200 使横线、"| 套卷1" 和灰分隔带重合，但页码改为 "4" 且下方是第12题
        drawDistinctTextBlock(nextLuma, 20, 290, 6, 86, 202);
        for (int c = 8; c < 88; c++) nextLuma[310 * cols + c] = 160;
        drawDistinctTextBlock(nextLuma, 320, 338, 44, 58, 999);
        for (int y = 320; y < 338; y++) {
            for (int c = 39; c < 42; c++) {
                // 反相模拟不同页码数字（例如 "2" vs "4"）
                nextLuma[y * cols + c] = (prevLuma[(y + 200) * cols + c] < 100) ? 255 : 25;
            }
        }
        for (int y = 356; y <= 359; y++) Arrays.fill(nextLuma, y * cols, (y + 1) * cols, 236);
        drawDistinctTextBlock(nextLuma, 410, 760, 6, 86, 303);

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);
        assertNull("跨页仅页脚模板/横线/灰分隔带重合且3列页码不同时绝不能误拼接",
                StitchEngine.findVerticalScrollOffset(prev, next));

        // 极端情况：页码差异仅占 1 列（例如窄数字 "2" vs "4" 仅 6 行在该列反相）
        int[] nextNarrow = nextLuma.clone();
        for (int y = 320; y < 338; y++) {
            for (int c = 39; c < 42; c++) {
                nextNarrow[y * cols + c] = prevLuma[(y + 200) * cols + c];
            }
        }
        for (int y = 322; y < 328; y++) {
            nextNarrow[y * cols + 41] = (prevLuma[(y + 200) * cols + 41] < 100) ? 255 : 25;
        }
        StitchEngine.FrameFeature nextNarrowFeat = sliceFromLuma(nextNarrow, 0, h);
        assertNull("跨页仅页脚模板重合且窄至1列页码不同时也绝不能误拼接",
                StitchEngine.findVerticalScrollOffset(prev, nextNarrowFeat));

        // 对照组：真实相邻滚动 dy=180（页码一致且保留第2/3题末尾正文）应精确对齐
        int totalH = h + 220;
        int[] realPage = new int[totalH * cols];
        Arrays.fill(realPage, 255);
        drawDistinctTextBlock(realPage, 60, 480, 6, 86, 101);
        for (int c = 8; c < 88; c++) realPage[510 * cols + c] = 160;
        drawDistinctTextBlock(realPage, 520, 538, 44, 58, 999);
        drawDistinctTextBlock(realPage, 520, 538, 39, 42, 20);
        for (int y = 556; y <= 559; y++) Arrays.fill(realPage, y * cols, (y + 1) * cols, 236);
        drawDistinctTextBlock(realPage, 610, 960, 6, 86, 404);

        StitchEngine.FrameFeature realPrev = sliceFromLuma(realPage, 0, h);
        StitchEngine.FrameFeature realNext = sliceFromLuma(realPage, 180, h);
        StitchEngine.StitchMatch realMatch = StitchEngine.findVerticalScrollOffset(realPrev, realNext);
        assertNotNull("真实相邻页面滚动应准确对齐", realMatch);
        assertEquals(180, realMatch.dy);
    }

    @Test
    public void testRejectsPureBoilerplatePageSeparatorAndHorizontalRule() {
        int h = 800;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 255);
        Arrays.fill(nextLuma, 255);

        // prev 与 next 正文完全不同，仅在偏移 dy=220 处共享水平分隔线与灰底 PDF 页缝
        drawSparseTextBand(prevLuma, 40, 460, 6, 86, 5);
        for (int c = 0; c < cols; c++) prevLuma[540 * cols + c] = 150;
        for (int y = 570; y <= 574; y++) Arrays.fill(prevLuma, y * cols, (y + 1) * cols, 236);

        for (int c = 0; c < cols; c++) nextLuma[320 * cols + c] = 150;
        for (int y = 350; y <= 354; y++) Arrays.fill(nextLuma, y * cols, (y + 1) * cols, 236);
        drawSparseTextBand(nextLuma, 420, 760, 6, 86, 37);

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);
        assertNull("纯横线与灰底分页符不能触发拼接",
                StitchEngine.findVerticalScrollOffset(prev, next));
    }

    @Test
    public void testRejectsEmptyTableVerticalGridLinesWithoutMatchingCellText() {
        int h = 800;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        Arrays.fill(prevLuma, 255);
        Arrays.fill(nextLuma, 255);

        // 仅有重复的空表格竖线（缺乏纵向变化纹理）
        int[] gridCols = {10, 35, 60, 85};
        for (int y = 100; y < 650; y++) {
            for (int gc : gridCols) {
                prevLuma[y * cols + gc] = 80;
                nextLuma[y * cols + gc] = 80;
            }
        }
        // 顶部与底部的非重叠区放置不同题目
        drawSparseTextBand(prevLuma, 20, 90, 8, 88, 3);
        drawSparseTextBand(nextLuma, 660, 760, 8, 88, 27);

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);
        assertNull("无有效纵向特征变化的空表格竖线不应误匹配",
                StitchEngine.findVerticalScrollOffset(prev, next));
    }

    @Test
    public void testBottomGesturePillDoesNotBridgeIntoMarginAndSeamTrimsAbovePill() {
        int h = 800;
        int trueDy = 300;
        int totalH = h + trueDy + 60;
        int cols = StitchEngine.SAMPLE_COLS;
        int[][] page = buildRichPage(totalH);

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(page[0], 0, prevLuma, 0, h * cols);
        System.arraycopy(page[0], trueDy * cols, nextLuma, 0, h * cols);

        // 底部 h-28..h 为纯白留边，h-28..h-18 中央有系统手势小白条（黑芯）
        for (int y = h - 28; y < h; y++) {
            Arrays.fill(prevLuma, y * cols, (y + 1) * cols, 255);
            Arrays.fill(nextLuma, y * cols, (y + 1) * cols, 255);
        }
        for (int y = h - 28; y < h - 18; y++) {
            for (int c = 32; c < 64; c++) {
                prevLuma[y * cols + c] = 20;
                nextLuma[y * cols + c] = 20;
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("含底部手势条时应正常对齐滚动内容", match);
        assertEquals(trueDy, match.dy);
        int matchEndPrev = match.matchEndNext + match.dy;
        assertTrue("匹配区间不应跨过手势条桥接到下方白边，matchEndPrev=" + matchEndPrev,
                matchEndPrev < h - 28);

        int trim = StitchEngine.findBestCleanSeamTrim(prev, next, trueDy, 29, 100, true);
        assertTrue("最佳接缝裁切量应完全剔除底部手势条，实际 trim=" + trim, trim >= 29);
    }

    @Test
    public void testTopRightControlBarOverlayMaskMatchesWithoutHidingBar() {
        int frameW = 1920;
        int h = 900;
        int trueDy = 340;
        int totalH = h + trueDy + 60;
        int cols = StitchEngine.SAMPLE_COLS;
        int[][] page = buildRichPage(totalH);

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(page[0], 0, prevLuma, 0, h * cols);
        System.arraycopy(page[0], trueDy * cols, nextLuma, 0, h * cols);

        // 右上角悬浮控制栏（真实 1920px 坐标系下 [1020, 1820) × [20, 110)）及左侧未遮罩投影带 [980, 1020)
        int barLocalL = 1020;
        int barLocalR = 1820;
        int barLocalT = 20;
        int barLocalB = 110;
        int xStart = Math.round(frameW * 0.02f);
        int xEnd = Math.max(xStart + 1, Math.round(frameW * 0.94f));
        int span = xEnd - xStart;
        for (int y = barLocalT; y < barLocalB; y++) {
            for (int c = 0; c < cols; c++) {
                int sx = Math.min(frameW - 1, xStart + (int) ((c + 0.5f) * span / cols));
                if (sx >= barLocalL - 40 && sx < barLocalR) {
                    prevLuma[y * cols + c] = 30;
                    nextLuma[y * cols + c] = 30;
                }
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);
        StitchEngine.OverlayMask mask = StitchEngine.OverlayMask.fromLocalOverlay(
                frameW, h, 0, 24, barLocalL, barLocalT, barLocalR, barLocalB);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next, 0, mask);
        assertNotNull("携带右上角控制栏 OverlayMask（含左侧未遮罩阴影边）时无需隐藏即可精确对齐", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testCenteredNarrowMiniProgramWithBlackPillarboxesAndStaticHeaderFooter() {
        int h = 1600;
        int trueDy = 540;
        int totalH = h + trueDy + 80;
        int cols = StitchEngine.SAMPLE_COLS;
        int colL = 31;
        int colR = 65;

        int[] page = new int[totalH * cols];
        Arrays.fill(page, 12); // 外侧暗黑边
        for (int y = 0; y < totalH; y++) {
            Arrays.fill(page, y * cols + colL, y * cols + colR, 250);
        }
        for (int band = 0; band < 18; band++) {
            int y0 = 130 + band * 115;
            if (y0 + 36 >= totalH) break;
            drawDistinctTextBlock(page, y0, y0 + 36, colL + 2, colR - 2, 50 + band);
        }

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(page, 0, prevLuma, 0, h * cols);
        System.arraycopy(page, trueDy * cols, nextLuma, 0, h * cols);

        // 100px 固定顶栏 + 80px 固定底栏（仅在居中竖栏内）
        for (int y = 0; y < 100; y++) {
            for (int c = colL; c < colR; c++) {
                int v = ((c * 3 + y) % 5 == 0) ? 70 : 230;
                prevLuma[y * cols + c] = v;
                nextLuma[y * cols + c] = v;
            }
        }
        for (int y = h - 80; y < h; y++) {
            for (int c = colL; c < colR; c++) {
                int v = ((c * 7 + y) % 6 == 0) ? 80 : 235;
                prevLuma[y * cols + c] = v;
                nextLuma[y * cols + c] = v;
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        int[] span = StitchEngine.detectOuterFlatPillarboxSpan(prev, next, StitchEngine.OverlayMask.NONE);
        assertEquals(colL, span[0]);
        assertEquals(colR, span[1]);

        float activeMad = StitchEngine.computeActiveFrameMad(prev, next, StitchEngine.OverlayMask.NONE);
        assertTrue("剥离黑边后有效区域 MAD 应明显大于 1.5f，实际=" + activeMad, activeMad > 1.5f);
        assertFalse("居中竖栏滚动后不应误判为未变化", StitchEngine.isEffectivelyUnchanged(prev, next));

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("全屏黑边居中竖栏小程序含固定顶/底栏应精确对齐", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testCenteredNarrowMiniProgramWithWhitePillarboxes() {
        int h = 1600;
        int trueDy = 520;
        int totalH = h + trueDy + 80;
        int cols = StitchEngine.SAMPLE_COLS;
        int colL = 31;
        int colR = 65;

        int[] page = new int[totalH * cols];
        Arrays.fill(page, 248); // 外侧浅白留白
        for (int band = 0; band < 18; band++) {
            int y0 = 90 + band * 120;
            if (y0 + 30 >= totalH) break;
            drawSparseTextBand(page, y0, y0 + 30, colL + 2, colR - 2, 7 + band);
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(page, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(page, trueDy, h);

        int[] span = StitchEngine.detectOuterFlatPillarboxSpan(prev, next, StitchEngine.OverlayMask.NONE);
        assertTrue("白边左侧检测应接近 colL=" + colL + "，实际=" + span[0], span[0] >= colL);
        assertTrue("白边右侧检测应接近 colR=" + colR + "，实际=" + span[1], span[1] <= colR);

        float activeMad = StitchEngine.computeActiveFrameMad(prev, next, StitchEngine.OverlayMask.NONE);
        assertTrue("白边居中竖栏有效区域 MAD 应大于 1.5f，实际=" + activeMad, activeMad > 1.5f);
        assertFalse("白边居中竖栏滚动后不应误判为未变化", StitchEngine.isEffectivelyUnchanged(prev, next));

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("白边居中竖栏小程序含稀疏文字应精确对齐", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testObsidianWideReadableLineLengthWithUniformTextAndControlBarMask() {
        int frameW = 2560;
        int h = 1400;
        int trueDy = 360;
        int totalH = h + trueDy + 80;
        int cols = StitchEngine.SAMPLE_COLS;
        int colL = 20;
        int colR = 76;

        int[] page = new int[totalH * cols];
        Arrays.fill(page, 250);
        // 模拟 Obsidian 开启“缩减行宽”后的均匀细正文段落（每 3 列恰好 1 个笔划列，相邻 8 列均值差 < 14，
        // 旧 coarse 逻辑会把正文行误判为非内容行）；段落间空行与尾行长度自然变化保证 trueDy 唯一。
        int yCursor = 55;
        int band = 0;
        while (yCursor + 18 < totalH) {
            int lineRight = (band % 4 == 3) ? (colL + 18 + (band * 13) % 24) : colR;
            for (int y = yCursor; y < yCursor + 18; y++) {
                int off = y * cols;
                for (int c = colL; c < lineRight; c++) {
                    int block = (c - colL) / 3;
                    long hash = band * 2654435761L + (y - yCursor) * 2246822519L + block * 3266489917L;
                    hash ^= (hash >>> 13);
                    int slot = (int) (Math.abs(hash) % 3);
                    page[off + c] = (((c - colL) % 3) == slot) ? 192 : 250;
                }
            }
            yCursor += (band % 4 == 3) ? 62 : 40;
            band++;
        }

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(page, 0, prevLuma, 0, h * cols);
        System.arraycopy(page, trueDy * cols, nextLuma, 0, h * cols);

        // 模拟右上角悬浮控制栏遮挡
        int barL = 1780, barR = 2500, barT = 20, barB = 120;
        int xStart = Math.round(frameW * 0.02f);
        int xEnd = Math.max(xStart + 1, Math.round(frameW * 0.94f));
        int span = xEnd - xStart;
        for (int y = barT; y < barB; y++) {
            for (int c = 0; c < cols; c++) {
                int sx = Math.min(frameW - 1, xStart + (int) ((c + 0.5f) * span / cols));
                if (sx >= barL && sx < barR) {
                    prevLuma[y * cols + c] = 30;
                    nextLuma[y * cols + c] = 30;
                }
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);
        StitchEngine.OverlayMask mask = StitchEngine.OverlayMask.fromLocalOverlay(
                frameW, h, 20, 24, barL, barT, barR, barB);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next, 0, mask);
        assertNotNull("Obsidian 宽选区居中均匀正文 + 右上角控制栏掩码应精确对齐", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testObsidianDarkModeWideCropWithLowContrastTextAndOverlayMask() {
        int frameW = 2560;
        int h = 1400;
        int trueDy = 320;
        int totalH = h + trueDy + 80;
        int cols = StitchEngine.SAMPLE_COLS;
        int colL = 18;
        int colR = 78;

        int[] page = new int[totalH * cols];
        Arrays.fill(page, 28);
        int yCursor = 65;
        int band = 0;
        while (yCursor + 18 < totalH) {
            int lineRight = (band % 5 == 4) ? (colL + 16 + (band * 17) % 28) : colR;
            for (int y = yCursor; y < yCursor + 18; y++) {
                int off = y * cols;
                for (int c = colL; c < lineRight; c++) {
                    int block = (c - colL) / 3;
                    long hash = (band + 100) * 2654435761L + (y - yCursor) * 2246822519L + block * 3266489917L;
                    hash ^= (hash >>> 13);
                    int slot = (int) (Math.abs(hash) % 3);
                    page[off + c] = (((c - colL) % 3) == slot) ? 72 : 28;
                }
            }
            yCursor += (band % 5 == 4) ? 68 : 42;
            band++;
        }

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(page, 0, prevLuma, 0, h * cols);
        System.arraycopy(page, trueDy * cols, nextLuma, 0, h * cols);

        StitchEngine.OverlayMask mask = StitchEngine.OverlayMask.fromLocalOverlay(
                frameW, h, 16, 24, 1800, 16, 2500, 120);
        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next, 0, mask);
        assertNotNull("Obsidian 深色模式宽选区低对比度正文 + 控制栏掩码应精确对齐", match);
        assertEquals(trueDy, match.dy);
    }

    @Test
    public void testObsidianWideCropWithPoppedOutRightOutlinePanelRecoversCleanly() {
        int h = 1200;
        int trueDy = 300;
        int totalH = h + trueDy + 80;
        int cols = StitchEngine.SAMPLE_COLS;
        int[] page = new int[totalH * cols];
        Arrays.fill(page, 252);
        for (int band = 0; band < 24; band++) {
            int y0 = 50 + band * 64;
            if (y0 + 30 >= totalH) break;
            drawDistinctTextBlock(page, y0, y0 + 30, 4, 88, 120 + band);
        }

        int[] prevLuma = new int[h * cols];
        int[] nextLuma = new int[h * cols];
        System.arraycopy(page, 0, prevLuma, 0, h * cols);
        System.arraycopy(page, trueDy * cols, nextLuma, 0, h * cols);

        // 模拟第 0 帧无右侧大纲，第 1 帧右侧 28%（cols 68..96）突然弹出带文字的大纲浮层
        for (int y = 0; y < h; y++) {
            int off = y * cols;
            for (int c = 68; c < cols; c++) {
                boolean item = (y % 40 >= 12 && y % 40 <= 24) && ((c + y) % 3 == 0);
                nextLuma[off + c] = item ? 45 : 230;
            }
        }

        StitchEngine.FrameFeature prev = sliceFromLuma(prevLuma, 0, h);
        StitchEngine.FrameFeature next = sliceFromLuma(nextLuma, 0, h);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull("第 1 帧右侧弹出大纲面板时仍应通过单侧恢复通道精确对齐", match);
        assertEquals(trueDy, match.dy);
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

    private static void drawDistinctTextBlock(int[] luma, int yStart, int yEnd, int cStart, int cEnd, int blockId) {
        int cols = StitchEngine.SAMPLE_COLS;
        for (int y = yStart; y < yEnd; y++) {
            int lineOffset = (y - yStart) % 28;
            if (lineOffset >= 18) continue; // 18px 字高 + 10px 行距
            int lineIdx = (y - yStart) / 28;
            int rowBase = y * cols;
            for (int c = cStart; c < cEnd; c++) {
                long h = ((long) (lineOffset / 2) * 2654435761L)
                        ^ ((long) c * 2246822519L)
                        ^ ((long) (lineIdx + 1) * 3266489917L)
                        ^ ((long) (blockId + 17) * 668265263L);
                h ^= (h >>> 15);
                h *= 2246822519L;
                h ^= (h >>> 13);
                boolean ink = (Math.abs(h) % 100) < 32;
                luma[rowBase + c] = ink ? 35 : 255;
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

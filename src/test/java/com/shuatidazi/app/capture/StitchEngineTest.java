package com.shuatidazi.app.capture;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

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
        int cols = StitchEngine.SAMPLE_COLS;
        int bands = StitchEngine.BANDS;
        int trueDy = 64;

        // 构造一个带丰富纹理的虚拟长页，截取 [0..h) 与 [trueDy..trueDy+h) 两帧
        int totalH = h + trueDy + 20;
        int[] pageLuma = new int[totalH * cols];
        int[] pageBand = new int[totalH * bands];
        int[] pageVar = new int[totalH];

        for (int y = 0; y < totalH; y++) {
            int rowBase = y * cols;
            int sumVar = 0;
            for (int c = 0; c < cols; c++) {
                int v = ((y * 37 + c * 19 + (y / 11) * 53) % 200) + 20;
                pageLuma[rowBase + c] = v;
                if (c > 0) sumVar += Math.abs(v - pageLuma[rowBase + c - 1]);
            }
            pageVar[y] = sumVar / (cols - 1);
            int bBase = y * bands;
            int colPerBand = cols / bands;
            for (int b = 0; b < bands; b++) {
                int s = 0;
                for (int c = b * colPerBand; c < (b + 1) * colPerBand; c++) s += pageLuma[rowBase + c];
                pageBand[bBase + b] = s / colPerBand;
            }
        }

        StitchEngine.FrameFeature prev = sliceFeature(pageLuma, pageBand, pageVar, 0, h, cols, bands);
        StitchEngine.FrameFeature next = sliceFeature(pageLuma, pageBand, pageVar, trueDy, h, cols, bands);

        StitchEngine.StitchMatch match = StitchEngine.findVerticalScrollOffset(prev, next);
        assertNotNull(match);
        assertEquals(trueDy, match.dy);
    }

    private static StitchEngine.FrameFeature sliceFeature(
            int[] pageLuma, int[] pageBand, int[] pageVar, int startY, int h, int cols, int bands) {
        int[] luma = new int[h * cols];
        int[] band = new int[h * bands];
        int[] var = new int[h];
        System.arraycopy(pageLuma, startY * cols, luma, 0, h * cols);
        System.arraycopy(pageBand, startY * bands, band, 0, h * bands);
        System.arraycopy(pageVar, startY, var, 0, h);
        return new StitchEngine.FrameFeature(h, luma, band, var);
    }
}

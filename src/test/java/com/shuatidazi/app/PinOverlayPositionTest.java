package com.shuatidazi.app;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PinOverlayPositionTest {

    @Test
    public void testAllowsDraggingOffAllFourEdgesWithPeekMargin() {
        int screenW = 2560;
        int screenH = 1600;
        int statusH = 48;
        int w = 600;
        int h = 400;
        int peek = 88;

        // 左边缘拖出屏幕，保留 peek 可见
        int[] left = PinOverlayManager.computeClampedPosition(-900, 300, w, h, screenW, screenH, statusH, peek);
        assertEquals(-w + peek, left[0]);
        assertEquals(300, left[1]);

        // 右边缘拖出屏幕，保留 peek 可见
        int[] right = PinOverlayManager.computeClampedPosition(3000, 300, w, h, screenW, screenH, statusH, peek);
        assertEquals(screenW - peek, right[0]);
        assertEquals(300, right[1]);

        // 上边缘拖出状态栏上方，保留 peek 在 statusH 下方
        int[] top = PinOverlayManager.computeClampedPosition(400, -800, w, h, screenW, screenH, statusH, peek);
        assertEquals(400, top[0]);
        assertEquals(statusH - h + peek, top[1]);

        // 下边缘拖出屏幕底部，保留 peek 可见
        int[] bottom = PinOverlayManager.computeClampedPosition(400, 2200, w, h, screenW, screenH, statusH, peek);
        assertEquals(400, bottom[0]);
        assertEquals(screenH - peek, bottom[1]);
    }

    @Test
    public void testKeepsCenterPositionUnchanged() {
        int[] pos = PinOverlayManager.computeClampedPosition(500, 300, 600, 400, 2560, 1600, 48, 88);
        assertEquals(500, pos[0]);
        assertEquals(300, pos[1]);
    }

    @Test
    public void testTinyPinSmallerThanPeekUsesPinDimensions() {
        int[] pos = PinOverlayManager.computeClampedPosition(-500, -500, 40, 30, 1080, 1920, 48, 88);
        assertEquals(0, pos[0]);
        assertEquals(48, pos[1]);

        int[] posMax = PinOverlayManager.computeClampedPosition(2000, 3000, 40, 30, 1080, 1920, 48, 88);
        assertEquals(1080 - 40, posMax[0]);
        assertEquals(1920 - 30, posMax[1]);
    }
}

package com.shuatidazi.app.redact;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RedactCanvasViewportTest {

    @Test
    public void testCropModeReservesTopAndBottomOverlayInsets() {
        // 模拟平板 2560x1600，顶部状态+控制条 110px，底部工具坞+裁剪子属性条 240px
        float[] vp = RedactCanvasView.computeViewportBounds(
                2560, 1600, true,
                110, 240,
                16, 44, 36, 44, 192);
        assertEquals(44f, vp[0], 0.01f);
        assertEquals(146f, vp[1], 0.01f); // 110 + 36
        assertEquals(2516f, vp[2], 0.01f);
        assertEquals(1316f, vp[3], 0.01f); // 1600 - (240 + 44)
        assertTrue("裁剪区底边必须严格高于底部工具坞+尺寸条", vp[3] < 1600f - 240f);
        assertTrue("裁剪区顶边必须严格低于顶部栏", vp[1] > 110f);
    }

    @Test
    public void testNonCropModeUsesSymmetricDefaultPadding() {
        float[] vp = RedactCanvasView.computeViewportBounds(
                1200, 800, false,
                90, 180,
                16, 44, 36, 44, 192);
        assertEquals(16f, vp[0], 0.01f);
        assertEquals(16f, vp[1], 0.01f);
        assertEquals(1184f, vp[2], 0.01f);
        assertEquals(784f, vp[3], 0.01f);
    }

    @Test
    public void testTinySplitScreenCropFallbackRemainsValid() {
        float[] vp = RedactCanvasView.computeViewportBounds(
                600, 320, true,
                100, 220,
                16, 44, 36, 44, 192);
        assertTrue("左边界应小于右边界", vp[0] < vp[2]);
        assertTrue("顶边界应位于屏幕内且小于底边界", vp[1] >= 0f && vp[1] < vp[3]);
        assertTrue("底边界应位于屏幕内", vp[3] <= 320f);
        assertTrue("极小窗口也应保留可用裁剪高度", (vp[3] - vp[1]) >= 120f);
    }
}

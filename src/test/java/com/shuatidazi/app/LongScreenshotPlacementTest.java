package com.shuatidazi.app;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LongScreenshotPlacementTest {

    private static boolean rectsOverlap(int l1, int t1, int r1, int b1, int l2, int t2, int r2, int b2) {
        return l1 < r2 && l2 < r1 && t1 < b2 && t2 < b1;
    }

    @Test
    public void testPlacesBelowWhenRoomAvailable() {
        // 2560x1600 平板横屏，底部留有任务栏安全区 safeB=1500
        int[] pos = LongScreenshotManager.computeControlBarPosition(
                200, 120, 1400, 1000,
                24, 60, 2536, 1500,
                700, 144, 20);
        assertEquals(1020, pos[1]);
        assertFalse(rectsOverlap(pos[0], pos[1], pos[0] + 700, pos[1] + 144, 200, 120, 1400, 1000));
    }

    @Test
    public void testPlacesAboveWhenBottomBlockedByTaskbar() {
        // cropB=1380 离任务栏 safeB=1500 只剩 120px，放不下 144+20；上方有空间则自动放上方
        int[] pos = LongScreenshotManager.computeControlBarPosition(
                200, 300, 1400, 1380,
                24, 60, 2536, 1500,
                700, 144, 20);
        assertEquals(300 - 20 - 144, pos[1]);
        assertFalse(rectsOverlap(pos[0], pos[1], pos[0] + 700, pos[1] + 144, 200, 300, 1400, 1380));
    }

    @Test
    public void testPlacesRightForTallCropWithSideRoom() {
        // 竖向大选区：上下都放不下，但右侧空间充足 -> 放右侧完全不遮挡选区
        int[] pos = LongScreenshotManager.computeControlBarPosition(
                100, 80, 1500, 1480,
                24, 60, 2536, 1500,
                700, 144, 20);
        assertEquals(1520, pos[0]);
        assertFalse(rectsOverlap(pos[0], pos[1], pos[0] + 700, pos[1] + 144, 100, 80, 1500, 1480));
    }

    @Test
    public void testPlacesLeftWhenOnlyLeftSideHasRoom() {
        // 靠右的竖向大选区：上下右都放不下，但左侧空间充足 -> 放左侧完全不遮挡选区
        int[] pos = LongScreenshotManager.computeControlBarPosition(
                1000, 80, 2480, 1480,
                24, 60, 2536, 1500,
                700, 144, 20);
        assertEquals(1000 - 20 - 700, pos[0]);
        assertFalse(rectsOverlap(pos[0], pos[1], pos[0] + 700, pos[1] + 144, 1000, 80, 2480, 1480));
    }

    @Test
    public void testFullScreenFallbackStaysInsideSafeBounds() {
        int[] pos = LongScreenshotManager.computeControlBarPosition(
                0, 0, 2560, 1600,
                24, 60, 2536, 1500,
                700, 144, 20);
        assertTrue(pos[0] >= 24 && pos[0] + 700 <= 2536);
        assertEquals(1500 - 144, pos[1]);
    }

    @Test
    public void testFullScreenPreferTopRightAvoidsBottomIncomingZone() {
        int[] pos = LongScreenshotManager.computeControlBarPosition(
                0, 0, 2560, 1600,
                24, 60, 2536, 1500,
                700, 144, 20, true);
        assertEquals(2536 - 700, pos[0]);
        assertEquals(60, pos[1]);
    }

    @Test
    public void testComputeAutoScrollSwipeYStaysOutOfBottomGestureZoneAndTopBar() {
        int[] ys = LongScreenshotManager.computeAutoScrollSwipeY(
                0, 1600, 1600,
                220, 80, 24);
        int startY = ys[0];
        int endY = ys[1];
        assertTrue("startY should stay above bottom gesture zone: " + startY, startY < 1600 - 80);
        assertTrue("endY should stay below top bar: " + endY, endY >= 220);
        assertTrue("swipe should scroll down (finger moves up)", startY > endY);
        int dist = startY - endY;
        assertTrue("swipe distance should stay controlled (< 50% screen): " + dist, dist > 200 && dist < 800);
    }

    @Test
    public void testComputeAutoScrollTouchXStaysInsideCenteredMiniProgramColumn() {
        int displayW = 2560;
        float spanL = 0.32f;
        float spanR = 0.68f;
        int minAllowed = Math.round(displayW * spanL);
        int maxAllowed = Math.round(displayW * spanR);
        for (int attempt = 0; attempt < 5; attempt++) {
            float tx = LongScreenshotManager.computeAutoScrollTouchX(
                    0, displayW, displayW,
                    spanL, spanR,
                    attempt, 1100, 500,
                    1800, 40, 2520, 180,
                    0, 0, 0, 0,
                    24);
            assertTrue("attempt " + attempt + " landed outside Mini Program column: " + tx,
                    tx >= minAllowed && tx <= maxAllowed);
        }
    }

    @Test
    public void testComputeAutoScrollTouchXBiasesCenterLeftAndAvoidsObstacles() {
        int displayW = 2560;
        float defaultTx = LongScreenshotManager.computeAutoScrollTouchX(
                0, displayW, displayW,
                0f, 1f,
                0, 1100, 500,
                1800, 40, 2520, 180,
                0, 0, 0, 0,
                24);
        assertTrue("default attempt should stay left of center to avoid Obsidian right TOC: " + defaultTx,
                defaultTx < displayW * 0.50f && defaultTx > displayW * 0.35f);

        // Place hover shield directly over default 0.46 * 2560 = 1177.6 inside swipe Y [500, 1100]
        float avoidedShieldTx = LongScreenshotManager.computeAutoScrollTouchX(
                0, displayW, displayW,
                0f, 1f,
                0, 1100, 500,
                0, 0, 0, 0,
                1100, 700, 1260, 860,
                24);
        assertTrue("should dodge hover shield: " + avoidedShieldTx,
                avoidedShieldTx < 1100 - 24 || avoidedShieldTx > 1260 + 24);

        // Place overlapping control bar across [1050, 1500] x [600, 900]
        float avoidedBarTx = LongScreenshotManager.computeAutoScrollTouchX(
                0, displayW, displayW,
                0f, 1f,
                0, 1100, 500,
                1050, 600, 1500, 900,
                0, 0, 0, 0,
                24);
        assertTrue("should dodge overlapping control bar: " + avoidedBarTx,
                avoidedBarTx < 1050 - 24 || avoidedBarTx > 1500 + 24);
    }
}

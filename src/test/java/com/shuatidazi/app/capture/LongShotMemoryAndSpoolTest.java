package com.shuatidazi.app.capture;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class LongShotMemoryAndSpoolTest {

    @Test
    public void testColdStripSpoolingProtectsActiveBottomAndOppositeBoundary() {
        // 6 strips, each 1000x500 (2MB ARGB each = 12MB total); budget = 6MB; frameHeight = 500
        int[] heights = {500, 500, 500, 500, 500, 500};
        boolean[] spooled = new boolean[6];
        List<Integer> cold = LongShotMemoryPolicy.computeColdStripIndicesToSpool(
                heights, 1000, 500, true, spooled, 6L * 1024L * 1024L);
        // Should protect slot 0 (opposite boundary) and bottom >= 660px (slots 5 and 4)
        assertFalse(cold.contains(0));
        assertFalse(cold.contains(5));
        assertFalse(cold.contains(4));
        assertEquals(List.of(1, 2, 3), cold);
    }

    @Test
    public void testColdStripSpoolingProtectsActiveTopWhenScrollingUp() {
        int[] heights = {500, 500, 500, 500, 500, 500};
        boolean[] spooled = new boolean[6];
        List<Integer> cold = LongShotMemoryPolicy.computeColdStripIndicesToSpool(
                heights, 1000, 500, false, spooled, 6L * 1024L * 1024L);
        // Should protect slots 0, 1 (top hot window >= 660px) and slot 5 (opposite boundary)
        assertFalse(cold.contains(0));
        assertFalse(cold.contains(1));
        assertFalse(cold.contains(5));
        assertEquals(List.of(4, 3, 2), cold);
    }

    @Test
    public void testPreferRgb565ThresholdAndHeapPressure() {
        assertFalse(LongShotMemoryPolicy.shouldPreferRgb565ForMerge(1080, 2400, 512L * 1024 * 1024, 64L * 1024 * 1024));
        // 2000 x 12000 ARGB = 96MB > 48MB threshold
        assertTrue(LongShotMemoryPolicy.shouldPreferRgb565ForMerge(2000, 12000, 512L * 1024 * 1024, 64L * 1024 * 1024));
        // Small image under tight remaining heap (free = 20MB, 45% = 9MB; 1200x2000x4 = 9.6MB)
        assertTrue(LongShotMemoryPolicy.shouldPreferRgb565ForMerge(1200, 2000, 100L * 1024 * 1024, 80L * 1024 * 1024));
    }

    @Test
    public void testRawBufferSpoolRoundTripAndStaleDirSweep() throws Exception {
        File cacheDir = Files.createTempDirectory("ls_spool_test").toFile();
        try {
            File spoolFile = new File(new File(cacheDir, LongShotStripStore.SPOOL_DIR_PREFIX + "cur"), "s_1.raw");
            byte[] pixels = new byte[]{1, 2, 3, (byte) 255, 10, 20, 30, (byte) 200};
            assertTrue(LongShotStripStore.writeRawBuffer(spoolFile, 2, 1, pixels));

            LongShotStripStore.RawPixelData back = LongShotStripStore.readRawBuffer(spoolFile);
            assertNotNull(back);
            assertEquals(2, back.width);
            assertEquals(1, back.height);
            assertArrayEquals(pixels, back.rgbaBytes);

            File staleDir = new File(cacheDir, LongShotStripStore.SPOOL_DIR_PREFIX + "stale");
            assertTrue(staleDir.mkdirs());
            assertTrue(new File(staleDir, "old.raw").createNewFile());
            staleDir.setLastModified(System.currentTimeMillis() - LongShotMemoryPolicy.STALE_SPOOL_MAX_AGE_MS - 5000L);

            LongShotStripStore.sweepStaleSpoolDirs(cacheDir, LongShotMemoryPolicy.STALE_SPOOL_MAX_AGE_MS);
            assertFalse(staleDir.exists());
            assertTrue(spoolFile.exists());
        } finally {
            LongShotStripStore.deleteRecursively(cacheDir);
        }
    }
}

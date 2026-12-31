package com.shuatidazi.app.capture;

import java.util.ArrayList;
import java.util.List;

/**
 * 长截图内存峰值削峰策略（纯 Java，便于本地 JVM 单测）：
 * - 热窗口内的条带与最近 1 步撤回帧保留在内存中，保障滑动匹配与瞬时撤回流畅度；
 * - 远离当前拼接边缘的冷条带与更早的撤回帧按预算无损溢写到应用缓存目录；
 * - 超大图或堆内存紧张时自动选用 RGB_565 合成，避免 16000px 长图触发 OOM。
 */
public final class LongShotMemoryPolicy {
    public static final long DEFAULT_HOT_RAM_BUDGET_BYTES = 24L * 1024L * 1024L;
    public static final long RGB565_THRESHOLD_ARGB_BYTES = 48L * 1024L * 1024L;
    public static final int MAX_IN_MEMORY_UNDO_STEPS = 1;
    public static final long STALE_SPOOL_MAX_AGE_MS = 30L * 60L * 1000L;

    private LongShotMemoryPolicy() {}

    /**
     * 计算应从内存中溢写到磁盘的冷条带下标（按离当前活跃边缘最远优先）。
     *
     * @param stripHeights      各条带高度（像素）
     * @param frameWidth        条带宽度（像素）
     * @param frameHeight       单屏捕获高度（像素）
     * @param activeBottomEdge  true=向下拼接（保护底部窗口），false=向上拼接（保护顶部窗口）
     * @param isSpooled         各条带是否已溢写
     * @param hotRamBudgetBytes 允许保留在内存中的条带总字节上限（ARGB_8888 按每像素 4 字节估算）
     */
    public static List<Integer> computeColdStripIndicesToSpool(
            int[] stripHeights,
            int frameWidth,
            int frameHeight,
            boolean activeBottomEdge,
            boolean[] isSpooled,
            long hotRamBudgetBytes) {
        List<Integer> result = new ArrayList<>();
        if (stripHeights == null || isSpooled == null || frameWidth <= 0 || stripHeights.length <= 2) {
            return result;
        }
        int n = Math.min(stripHeights.length, isSpooled.length);
        long budget = Math.max(0L, hotRamBudgetBytes);
        long totalRamBytes = 0L;
        for (int i = 0; i < n; i++) {
            if (!isSpooled[i] && stripHeights[i] > 0) {
                totalRamBytes += (long) frameWidth * stripHeights[i] * 4L;
            }
        }
        if (totalRamBytes <= budget) {
            return result;
        }

        // 标记受保护的热窗口条带（活跃边缘至少保护 frameHeight + 160px，对端边缘至少保护 1 段）
        boolean[] protectedSlot = new boolean[n];
        int hotNeedPx = Math.max(160, frameHeight + 160);
        int hotAccPx = 0;
        if (activeBottomEdge) {
            protectedSlot[0] = true;
            for (int i = n - 1; i >= 0; i--) {
                protectedSlot[i] = true;
                hotAccPx += Math.max(0, stripHeights[i]);
                if (hotAccPx >= hotNeedPx) break;
            }
            for (int i = 1; i < n && totalRamBytes > budget; i++) {
                if (protectedSlot[i] || isSpooled[i]) continue;
                long bytes = (long) frameWidth * Math.max(0, stripHeights[i]) * 4L;
                result.add(i);
                totalRamBytes -= bytes;
            }
        } else {
            protectedSlot[n - 1] = true;
            for (int i = 0; i < n; i++) {
                protectedSlot[i] = true;
                hotAccPx += Math.max(0, stripHeights[i]);
                if (hotAccPx >= hotNeedPx) break;
            }
            for (int i = n - 2; i >= 0 && totalRamBytes > budget; i--) {
                if (protectedSlot[i] || isSpooled[i]) continue;
                long bytes = (long) frameWidth * Math.max(0, stripHeights[i]) * 4L;
                result.add(i);
                totalRamBytes -= bytes;
            }
        }
        return result;
    }

    /**
     * 判断最终合图是否应优先采用 RGB_565（内存直接减半，且长截图无透明通道需求）。
     */
    public static boolean shouldPreferRgb565ForMerge(
            int width, int height, long maxHeapBytes, long usedHeapBytes) {
        if (width <= 0 || height <= 0) return false;
        long argbBytes = (long) width * (long) height * 4L;
        if (argbBytes > RGB565_THRESHOLD_ARGB_BYTES) {
            return true;
        }
        if (maxHeapBytes > 0L) {
            long freeHeap = Math.max(0L, maxHeapBytes - Math.max(0L, usedHeapBytes));
            if (argbBytes > (long) (freeHeap * 0.45d)) {
                return true;
            }
        }
        return false;
    }
}

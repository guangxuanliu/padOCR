package com.shuatidazi.app.capture;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 长截图条带与撤回栈存储引擎（支持无损磁盘溢写与自适应 RGB_565 渐进合成）：
 * - 热窗口内的条带与最近 1 步撤回帧驻留内存，保证匹配与撤回响应速度；
 * - 超出预算的冷条带与较早撤回帧通过原始 RGBA 字节无损溢写至 cacheDir 会话目录，并立即 recycle；
 * - 最终合图时先释放全部非条带资源，按堆内存预算自动选择 RGB_565（并保留 OOM 降级兜底），逐段绘制即刻释放。
 */
public final class LongShotStripStore {
    public static final String SPOOL_DIR_PREFIX = "longshot_spool_";
    private static final int MAX_UNDO_STEPS = 8;

    private final File spoolDir;
    private final AtomicInteger fileSeq = new AtomicInteger(0);
    private final List<ManagedBitmap> strips = new ArrayList<>();
    private final Deque<UndoStep> undoStack = new ArrayDeque<>();
    private final int frameWidth;
    private final int frameHeight;
    private final long hotRamBudgetBytes;

    public static final class UndoStep {
        public final boolean isRollback;
        public final boolean isBottomEdge;
        public final int deltaHeight;
        public final int addedStripHeight;
        public ManagedBitmap restoredEdge;
        public ManagedBitmap prevEdgeFrame;
        public final StitchEngine.FrameFeature prevEdgeFeature;
        public final int prevDirection;
        public final int prevStitchedCount;
        public final int prevAddedTopHeight;
        public final int prevAddedBottomHeight;

        public UndoStep(boolean isRollback, boolean isBottomEdge, int deltaHeight, int addedStripHeight,
                        Bitmap restoredEdge, Bitmap prevEdgeFrame, StitchEngine.FrameFeature prevEdgeFeature,
                        int prevDirection, int prevStitchedCount, int prevAddedTopHeight, int prevAddedBottomHeight) {
            this.isRollback = isRollback;
            this.isBottomEdge = isBottomEdge;
            this.deltaHeight = deltaHeight;
            this.addedStripHeight = addedStripHeight;
            this.restoredEdge = restoredEdge != null ? new ManagedBitmap(restoredEdge) : null;
            this.prevEdgeFrame = prevEdgeFrame != null ? new ManagedBitmap(prevEdgeFrame) : null;
            this.prevEdgeFeature = prevEdgeFeature;
            this.prevDirection = prevDirection;
            this.prevStitchedCount = prevStitchedCount;
            this.prevAddedTopHeight = prevAddedTopHeight;
            this.prevAddedBottomHeight = prevAddedBottomHeight;
        }
    }

    /** 同时支持内存 Bitmap 与无损磁盘 Spool 文件的托管位图槽位。 */
    public static final class ManagedBitmap {
        public int width;
        public int height;
        private Bitmap bitmap;
        private File spoolFile;

        ManagedBitmap(Bitmap bmp) {
            this.bitmap = bmp;
            this.width = bmp != null ? bmp.getWidth() : 0;
            this.height = bmp != null ? bmp.getHeight() : 0;
        }

        boolean isSpooled() {
            return bitmap == null && spoolFile != null;
        }

        boolean isAlive() {
            return (bitmap != null && !bitmap.isRecycled()) || (spoolFile != null && spoolFile.exists());
        }

        boolean matchesBitmap(Bitmap target) {
            return target != null && bitmap == target;
        }

        Bitmap peekBitmap() {
            return bitmap;
        }

        void replaceBitmap(Bitmap newBmp) {
            if (spoolFile != null) {
                spoolFile.delete();
                spoolFile = null;
            }
            if (bitmap != null && bitmap != newBmp && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
            bitmap = newBmp;
            width = newBmp != null ? newBmp.getWidth() : 0;
            height = newBmp != null ? newBmp.getHeight() : 0;
        }

        void spoolTo(File targetFile) {
            if (bitmap == null || bitmap.isRecycled() || targetFile == null) return;
            try {
                int w = bitmap.getWidth();
                int h = bitmap.getHeight();
                int byteCount = bitmap.getByteCount();
                ByteBuffer buf = ByteBuffer.allocate(byteCount);
                bitmap.copyPixelsToBuffer(buf);
                byte[] arr = buf.array();
                if (writeRawBuffer(targetFile, w, h, arr)) {
                    bitmap.recycle();
                    bitmap = null;
                    spoolFile = targetFile;
                    width = w;
                    height = h;
                }
            } catch (Throwable ignored) {
                // 溢写失败时保留原内存 Bitmap，保证拼接不中断
            }
        }

        public Bitmap materializeAndReleaseSpool() {
            if (bitmap != null && !bitmap.isRecycled()) {
                Bitmap out = bitmap;
                bitmap = null;
                return out;
            }
            if (spoolFile == null) return null;
            File f = spoolFile;
            spoolFile = null;
            Bitmap restored = readSpoolBitmap(f);
            f.delete();
            return restored;
        }

        Bitmap materializeKeepAlive() {
            if (bitmap != null && !bitmap.isRecycled()) {
                return bitmap;
            }
            if (spoolFile == null) return null;
            File f = spoolFile;
            spoolFile = null;
            Bitmap restored = readSpoolBitmap(f);
            f.delete();
            bitmap = restored;
            if (restored != null) {
                width = restored.getWidth();
                height = restored.getHeight();
            }
            return restored;
        }

        void dispose(Bitmap protectedA, Bitmap protectedB) {
            if (spoolFile != null) {
                spoolFile.delete();
                spoolFile = null;
            }
            if (bitmap != null && !bitmap.isRecycled() && bitmap != protectedA && bitmap != protectedB) {
                bitmap.recycle();
            }
            bitmap = null;
        }
    }

    public LongShotStripStore(File cacheDir, int frameWidth, int frameHeight) {
        this(cacheDir, frameWidth, frameHeight, LongShotMemoryPolicy.DEFAULT_HOT_RAM_BUDGET_BYTES);
    }

    public LongShotStripStore(File cacheDir, int frameWidth, int frameHeight, long hotRamBudgetBytes) {
        this.frameWidth = frameWidth;
        this.frameHeight = frameHeight;
        this.hotRamBudgetBytes = Math.max(0L, hotRamBudgetBytes);
        sweepStaleSpoolDirs(cacheDir, LongShotMemoryPolicy.STALE_SPOOL_MAX_AGE_MS);
        this.spoolDir = cacheDir != null
                ? new File(cacheDir, SPOOL_DIR_PREFIX + System.currentTimeMillis() + "_" + System.nanoTime())
                : null;
    }

    /** 清理异常退出后残留的过期长截图溢写目录。 */
    public static void sweepStaleSpoolDirs(File cacheDir, long maxAgeMs) {
        if (cacheDir == null || !cacheDir.isDirectory()) return;
        File[] children = cacheDir.listFiles();
        if (children == null) return;
        long now = System.currentTimeMillis();
        for (File f : children) {
            if (f != null && f.isDirectory() && f.getName().startsWith(SPOOL_DIR_PREFIX)) {
                if (now - f.lastModified() >= maxAgeMs) {
                    deleteRecursively(f);
                }
            }
        }
    }

    public static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursively(c);
                }
            }
        }
        file.delete();
    }

    /** 纯字节写入（包可见，供 JVM 单测验证无损溢写往返）。 */
    public static boolean writeRawBuffer(File file, int width, int height, byte[] rgbaBytes) {
        if (file == null || rgbaBytes == null || width <= 0 || height <= 0) return false;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false;
        }
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file), 64 * 1024))) {
            dos.writeInt(width);
            dos.writeInt(height);
            dos.writeInt(rgbaBytes.length);
            dos.write(rgbaBytes);
            dos.flush();
            return true;
        } catch (IOException e) {
            file.delete();
            return false;
        }
    }

    public static final class RawPixelData {
        public final int width;
        public final int height;
        public final byte[] rgbaBytes;

        public RawPixelData(int width, int height, byte[] rgbaBytes) {
            this.width = width;
            this.height = height;
            this.rgbaBytes = rgbaBytes;
        }
    }

    /** 纯字节读取（包可见，供 JVM 单测验证无损溢写往返）。 */
    public static RawPixelData readRawBuffer(File file) {
        if (file == null || !file.isFile()) return null;
        try (DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 64 * 1024))) {
            int w = dis.readInt();
            int h = dis.readInt();
            int len = dis.readInt();
            if (w <= 0 || h <= 0 || len <= 0 || len > 128 * 1024 * 1024) {
                return null;
            }
            byte[] buf = new byte[len];
            dis.readFully(buf);
            return new RawPixelData(w, h, buf);
        } catch (IOException e) {
            return null;
        }
    }

    private static Bitmap readSpoolBitmap(File file) {
        RawPixelData data = readRawBuffer(file);
        if (data == null) return null;
        try {
            Bitmap bmp = Bitmap.createBitmap(data.width, data.height, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(ByteBuffer.wrap(data.rgbaBytes));
            return bmp;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private File nextSpoolFile() {
        if (spoolDir == null) return null;
        if (!spoolDir.exists() && !spoolDir.mkdirs()) return null;
        return new File(spoolDir, "s_" + fileSeq.incrementAndGet() + ".raw");
    }

    public boolean isEmpty() {
        return strips.isEmpty();
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public void addBottom(Bitmap strip) {
        if (strip != null && !strip.isRecycled()) {
            strips.add(new ManagedBitmap(strip));
        }
    }

    public void addTop(Bitmap strip) {
        if (strip != null && !strip.isRecycled()) {
            strips.add(0, new ManagedBitmap(strip));
        }
    }

    public void pushUndoStep(UndoStep step, Bitmap topAnchor, Bitmap bottomAnchor) {
        undoStack.push(step);
        while (undoStack.size() > MAX_UNDO_STEPS) {
            UndoStep oldest = undoStack.removeLast();
            recycleUndoStep(oldest, topAnchor, bottomAnchor);
        }
        spoolColdUndoSteps(topAnchor, bottomAnchor);
    }

    public UndoStep popUndoStep() {
        return undoStack.isEmpty() ? null : undoStack.pop();
    }

    public void recycleUndoStep(UndoStep step, Bitmap topAnchor, Bitmap bottomAnchor) {
        if (step == null) return;
        if (step.restoredEdge != null) {
            step.restoredEdge.dispose(null, null);
            step.restoredEdge = null;
        }
        if (step.prevEdgeFrame != null) {
            step.prevEdgeFrame.dispose(topAnchor, bottomAnchor);
            step.prevEdgeFrame = null;
        }
    }

    private void spoolColdUndoSteps(Bitmap topAnchor, Bitmap bottomAnchor) {
        int idx = 0;
        for (UndoStep step : undoStack) {
            if (idx >= LongShotMemoryPolicy.MAX_IN_MEMORY_UNDO_STEPS) {
                if (step.restoredEdge != null && !step.restoredEdge.isSpooled()) {
                    File f = nextSpoolFile();
                    if (f != null) step.restoredEdge.spoolTo(f);
                }
                if (step.prevEdgeFrame != null && !step.prevEdgeFrame.isSpooled()
                        && !step.prevEdgeFrame.matchesBitmap(topAnchor)
                        && !step.prevEdgeFrame.matchesBitmap(bottomAnchor)) {
                    File f = nextSpoolFile();
                    if (f != null) step.prevEdgeFrame.spoolTo(f);
                }
            }
            idx++;
        }
    }

    /** 仅对活跃边缘最近的 frameHeight 窗口进行光标擦除，不触碰已溢写冷条带。 */
    public void eraseStaticCursorOnBottomWindow(Bitmap prevBmp, Bitmap nextBmp, int dy, int matchStartPrev, int matchEndPrev) {
        if (strips.isEmpty() || prevBmp == null || nextBmp == null) return;
        int startIdx = strips.size();
        int windowH = 0;
        while (startIdx > 0 && windowH < frameHeight) {
            startIdx--;
            windowH += Math.max(0, strips.get(startIdx).height);
        }
        List<Bitmap> window = new ArrayList<>(strips.size() - startIdx);
        for (int i = startIdx; i < strips.size(); i++) {
            Bitmap b = strips.get(i).materializeKeepAlive();
            if (b != null) {
                window.add(b);
            } else {
                return;
            }
        }
        StitchEngine.eraseStaticCursorDown(window, frameWidth, frameHeight, windowH, prevBmp, nextBmp, dy, matchStartPrev, matchEndPrev);
        for (int i = 0; i < window.size(); i++) {
            ManagedBitmap slot = strips.get(startIdx + i);
            if (slot.peekBitmap() != window.get(i)) {
                slot.replaceBitmap(window.get(i));
            }
        }
    }

    public Bitmap extractFromBottom(int pixels, int totalHeight) {
        if (pixels <= 0 || strips.isEmpty() || frameWidth <= 0) return null;
        int actual = Math.min(pixels, totalHeight);
        if (actual <= 0) return null;
        Bitmap out = Bitmap.createBitmap(frameWidth, actual, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        int remain = actual;
        for (int i = strips.size() - 1; i >= 0 && remain > 0; i--) {
            ManagedBitmap slot = strips.get(i);
            Bitmap strip = slot.materializeKeepAlive();
            if (strip == null || strip.isRecycled()) continue;
            int sh = strip.getHeight();
            int take = Math.min(remain, sh);
            int srcTop = sh - take;
            int dstTop = remain - take;
            canvas.drawBitmap(strip, new Rect(0, srcTop, frameWidth, sh),
                    new Rect(0, dstTop, frameWidth, dstTop + take), null);
            remain -= take;
        }
        return out;
    }

    public Bitmap extractFromTop(int pixels, int totalHeight) {
        if (pixels <= 0 || strips.isEmpty() || frameWidth <= 0) return null;
        int actual = Math.min(pixels, totalHeight);
        if (actual <= 0) return null;
        Bitmap out = Bitmap.createBitmap(frameWidth, actual, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        int copied = 0;
        for (int i = 0; i < strips.size() && copied < actual; i++) {
            ManagedBitmap slot = strips.get(i);
            Bitmap strip = slot.materializeKeepAlive();
            if (strip == null || strip.isRecycled()) continue;
            int sh = strip.getHeight();
            int take = Math.min(actual - copied, sh);
            canvas.drawBitmap(strip, new Rect(0, 0, frameWidth, take),
                    new Rect(0, copied, frameWidth, copied + take), null);
            copied += take;
        }
        return out;
    }

    public void trimFromBottom(int pixelsToTrim) {
        int remain = pixelsToTrim;
        while (remain > 0 && !strips.isEmpty()) {
            int lastIdx = strips.size() - 1;
            ManagedBitmap slot = strips.get(lastIdx);
            Bitmap last = slot.materializeKeepAlive();
            if (last == null || last.isRecycled()) {
                strips.remove(lastIdx);
                continue;
            }
            int h = last.getHeight();
            if (remain >= h) {
                strips.remove(lastIdx);
                slot.dispose(null, null);
                remain -= h;
            } else {
                Bitmap trimmed = Bitmap.createBitmap(last, 0, 0, frameWidth, h - remain);
                slot.replaceBitmap(trimmed);
                remain = 0;
            }
        }
    }

    public void trimFromTop(int pixelsToTrim) {
        int remain = pixelsToTrim;
        while (remain > 0 && !strips.isEmpty()) {
            ManagedBitmap slot = strips.get(0);
            Bitmap first = slot.materializeKeepAlive();
            if (first == null || first.isRecycled()) {
                strips.remove(0);
                continue;
            }
            int h = first.getHeight();
            if (remain >= h) {
                strips.remove(0);
                slot.dispose(null, null);
                remain -= h;
            } else {
                Bitmap trimmed = Bitmap.createBitmap(first, 0, remain, frameWidth, h - remain);
                slot.replaceBitmap(trimmed);
                remain = 0;
            }
        }
    }

    /** 按内存预算溢写远离活跃边缘的冷条带与较早撤回帧（应在 stitchExecutor 后台线程调用）。 */
    public void compactColdMemory(boolean activeBottomEdge, Bitmap topAnchor, Bitmap bottomAnchor) {
        spoolColdUndoSteps(topAnchor, bottomAnchor);
        int n = strips.size();
        if (n <= 2) return;
        int[] heights = new int[n];
        boolean[] spooled = new boolean[n];
        for (int i = 0; i < n; i++) {
            ManagedBitmap slot = strips.get(i);
            heights[i] = slot.height;
            spooled[i] = slot.isSpooled();
        }
        List<Integer> cold = LongShotMemoryPolicy.computeColdStripIndicesToSpool(
                heights, frameWidth, frameHeight, activeBottomEdge, spooled, hotRamBudgetBytes);
        for (int idx : cold) {
            File target = nextSpoolFile();
            if (target == null) break;
            strips.get(idx).spoolTo(target);
        }
    }

    public boolean containsBitmapRef(Bitmap target) {
        if (target == null) return false;
        for (int i = 0; i < strips.size(); i++) {
            if (strips.get(i).matchesBitmap(target)) {
                return true;
            }
        }
        return false;
    }

    public void releaseUndoStack(Bitmap topAnchor, Bitmap bottomAnchor) {
        while (!undoStack.isEmpty()) {
            UndoStep step = undoStack.pop();
            if (step.restoredEdge != null) step.restoredEdge.dispose(null, null);
            if (step.prevEdgeFrame != null) step.prevEdgeFrame.dispose(topAnchor, bottomAnchor);
        }
    }

    /** 渐进式合成：先释放撤回栈，按需选用 RGB_565（含 OOM 降级），逐段绘制即回收并删除溢写文件。 */
    public Bitmap stitchIncrementally() throws Exception {
        if (strips.isEmpty() || frameWidth <= 0) {
            throw new Exception("无有效截图内容");
        }
        List<ManagedBitmap> localSlots = new ArrayList<>(strips.size());
        int actualHeight = 0;
        for (ManagedBitmap slot : strips) {
            if (slot != null && slot.isAlive() && slot.height > 0) {
                localSlots.add(slot);
                actualHeight += slot.height;
            }
        }
        strips.clear();
        if (actualHeight <= 0 || localSlots.isEmpty()) {
            throw new Exception("无有效截图内容");
        }

        Runtime rt = Runtime.getRuntime();
        long usedHeap = rt.totalMemory() - rt.freeMemory();
        boolean useRgb565 = LongShotMemoryPolicy.shouldPreferRgb565ForMerge(
                frameWidth, actualHeight, rt.maxMemory(), usedHeap);

        Bitmap finalBmp = null;
        try {
            try {
                finalBmp = Bitmap.createBitmap(
                        frameWidth, actualHeight, useRgb565 ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError oom) {
                if (useRgb565) throw oom;
                System.gc();
                finalBmp = Bitmap.createBitmap(frameWidth, actualHeight, Bitmap.Config.RGB_565);
            }

            Canvas canvas = new Canvas(finalBmp);
            int y = 0;
            for (int i = 0; i < localSlots.size(); i++) {
                ManagedBitmap slot = localSlots.get(i);
                if (slot != null) {
                    Bitmap strip = slot.materializeAndReleaseSpool();
                    if (strip != null && !strip.isRecycled()) {
                        int sh = strip.getHeight();
                        canvas.drawBitmap(strip, 0, y, null);
                        y += sh;
                        strip.recycle();
                    }
                }
                localSlots.set(i, null);
            }
            deleteRecursively(spoolDir);
            return finalBmp;
        } catch (Throwable t) {
            if (finalBmp != null && !finalBmp.isRecycled()) {
                finalBmp.recycle();
            }
            for (int i = 0; i < localSlots.size(); i++) {
                ManagedBitmap slot = localSlots.get(i);
                if (slot != null) slot.dispose(null, null);
                localSlots.set(i, null);
            }
            deleteRecursively(spoolDir);
            if (t instanceof Exception) throw (Exception) t;
            throw new Exception("长截图合成失败: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()), t);
        }
    }

    public void cleanupAll(Bitmap topAnchor, Bitmap bottomAnchor) {
        for (ManagedBitmap slot : strips) {
            if (slot != null) slot.dispose(null, null);
        }
        strips.clear();
        releaseUndoStack(topAnchor, bottomAnchor);
        deleteRecursively(spoolDir);
    }
}

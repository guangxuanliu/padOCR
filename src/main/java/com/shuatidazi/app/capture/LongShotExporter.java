package com.shuatidazi.app.capture;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.widget.Toast;

import com.shuatidazi.app.AiTargetStore;
import com.shuatidazi.app.LongScreenshotManager;
import com.shuatidazi.app.MainActivity;
import com.shuatidazi.app.PinOverlayManager;
import com.shuatidazi.app.RedactActivity;
import com.shuatidazi.app.SaveAsActivity;
import com.shuatidazi.app.ShortcutAccessibilityService;
import com.shuatidazi.app.redact.RedactExporter;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.ExecutorService;

/**
 * 长截图完成后的异步合图与多路导出分发器。
 */
public final class LongShotExporter {
    public interface StitchSupplier {
        Bitmap stitch() throws Exception;
    }

    private LongShotExporter() {}

    public static void export(
            final Context appCtx,
            final Handler mainHandler,
            final ExecutorService stitchExecutor,
            final int exportMode,
            final int frameWidth,
            final int totalHeight,
            final StitchSupplier stitchSupplier,
            final Runnable cleanupBitmaps) {

        if (exportMode == LongScreenshotManager.EXPORT_SAVE_AS) {
            int estW = Math.max(0, frameWidth);
            int estH = Math.max(0, totalHeight);
            String sizeHint = (estW > 0 && estH > 0) ? (estW + " × " + estH) : null;
            final AsyncResultHolder<Bitmap> holder = AsyncResultHolder.forBitmap();
            SaveAsActivity.launchAsync(appCtx, sizeHint, holder);

            stitchExecutor.execute(() -> {
                try {
                    if (holder.isCancelled()) return;
                    Bitmap stitched = stitchSupplier.stitch();
                    holder.complete(stitched);
                } catch (Throwable t) {
                    holder.fail(t);
                } finally {
                    cleanupBitmaps.run();
                    stitchExecutor.shutdown();
                }
            });
            return;
        }

        Toast.makeText(appCtx,
                exportMode == LongScreenshotManager.EXPORT_SAVE_COPY ? "⏳ 正在保存并复制长截图..."
                        : exportMode == LongScreenshotManager.EXPORT_PIN ? "⏳ 正在生成置顶贴图..."
                        : (exportMode == LongScreenshotManager.EXPORT_AI
                        || exportMode == LongScreenshotManager.EXPORT_SHARE
                        || exportMode == LongScreenshotManager.EXPORT_AI_PICK)
                        ? "⏳ 正在准备分享长截图..."
                        : "⏳ 正在合成长截图...",
                Toast.LENGTH_SHORT).show();

        stitchExecutor.execute(() -> {
            Bitmap finalBmp = null;
            Bitmap pinBmp = null;
            File outFile = null;
            Uri savedUri = null;
            Exception error = null;
            try {
                finalBmp = stitchSupplier.stitch();
                if (exportMode == LongScreenshotManager.EXPORT_PIN
                        || exportMode == LongScreenshotManager.EXPORT_AI_PICK) {
                    pinBmp = finalBmp;
                    finalBmp = null;
                } else if (exportMode == LongScreenshotManager.EXPORT_SAVE_COPY
                        || exportMode == LongScreenshotManager.EXPORT_AI
                        || exportMode == LongScreenshotManager.EXPORT_SHARE) {
                    savedUri = RedactActivity.saveBitmapToGallery(appCtx, finalBmp);
                    if (savedUri == null) {
                        throw new Exception("保存图片到相册失败");
                    }
                } else {
                    outFile = new File(appCtx.getCacheDir(), "area_crop_" + System.currentTimeMillis() + ".png");
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        finalBmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    }
                }
            } catch (Exception e) {
                error = e;
                if (pinBmp != null && !pinBmp.isRecycled()) {
                    pinBmp.recycle();
                    pinBmp = null;
                }
            } finally {
                if (finalBmp != null && !finalBmp.isRecycled()) {
                    finalBmp.recycle();
                }
                cleanupBitmaps.run();
                stitchExecutor.shutdown();
            }

            final File resultFile = outFile;
            final Uri resultUri = savedUri;
            final Bitmap resultPinBmp = pinBmp;
            final Exception finalErr = error;
            mainHandler.post(() -> dispatchResultOnMain(appCtx, exportMode, resultFile, resultUri, resultPinBmp, finalErr));
        });
    }

    private static void dispatchResultOnMain(
            Context appCtx,
            int exportMode,
            File resultFile,
            Uri resultUri,
            Bitmap resultPinBmp,
            Exception finalErr) {
        if (finalErr != null) {
            if (resultPinBmp != null && !resultPinBmp.isRecycled()) resultPinBmp.recycle();
            Toast.makeText(appCtx, "❌ 长截图导出失败: " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        if (exportMode == LongScreenshotManager.EXPORT_PIN) {
            if (resultPinBmp != null && !resultPinBmp.isRecycled()) {
                PinOverlayManager.pinBitmap(appCtx, resultPinBmp);
            }
            return;
        }
        if (exportMode == LongScreenshotManager.EXPORT_AI_PICK) {
            if (resultPinBmp != null && !resultPinBmp.isRecycled()) {
                SaveAsActivity.launchAiPicker(appCtx, resultPinBmp);
            }
            return;
        }
        if (exportMode == LongScreenshotManager.EXPORT_SAVE_COPY) {
            if (resultUri == null) {
                Toast.makeText(appCtx, "❌ 保存图片失败", Toast.LENGTH_LONG).show();
                return;
            }
            RedactActivity.copyImageUriToClipboard(appCtx, resultUri);
            Toast.makeText(appCtx, "✅ 已保存到相册并复制图片到剪贴板", Toast.LENGTH_SHORT).show();
            return;
        }
        if (exportMode == LongScreenshotManager.EXPORT_AI) {
            if (resultUri == null) {
                Toast.makeText(appCtx, "❌ 保存图片失败", Toast.LENGTH_LONG).show();
                return;
            }
            RedactExporter.launchAiImageShare(appCtx, resultUri, AiTargetStore.load(appCtx));
            return;
        }
        if (exportMode == LongScreenshotManager.EXPORT_SHARE) {
            if (resultUri == null) {
                Toast.makeText(appCtx, "❌ 保存图片失败", Toast.LENGTH_LONG).show();
                return;
            }
            RedactExporter.launchSystemImageShare(appCtx, resultUri);
            return;
        }
        if (resultFile == null) {
            Toast.makeText(appCtx, "❌ 长截图合成失败: 未知错误", Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent;
        if (exportMode == LongScreenshotManager.EXPORT_OCR) {
            intent = new Intent(appCtx, MainActivity.class);
            intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, resultFile.getAbsolutePath());
            intent.putExtra(MainActivity.EXTRA_DIRECT_OCR, true);
        } else {
            intent = new Intent(appCtx, RedactActivity.class);
            intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, resultFile.getAbsolutePath());
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ShortcutAccessibilityService.startActivityCompat(appCtx, intent);
        } catch (Exception e) {
            Toast.makeText(appCtx, "❌ 打开结果界面失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}

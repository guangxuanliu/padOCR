package com.shuatidazi.app.redact;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;

import com.shuatidazi.app.AiTargetStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Date;

/**
 * 图片保存至相册、图顶外扩来源标签合成、临时 OCR 缓存文件与剪贴板图片 URI 工具。
 */
public final class RedactExporter {
    private static final String GALLERY_REL_DIR = Environment.DIRECTORY_PICTURES + "/ShuatiBuddy";

    private RedactExporter() {}

    public static final class SaveResult {
        public final Uri uri;
        public final String displayName;

        public SaveResult(Uri uri, String displayName) {
            this.uri = uri;
            this.displayName = displayName;
        }
    }

    public static void copyImageUriToClipboard(Context context, Uri uri) {
        if (context == null || uri == null) return;
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newUri(context.getContentResolver(), "ShuatiBuddy", uri));
        }
    }

    public static void launchSystemImageShare(Context ctx, Uri imageUri) {
        if (ctx == null || imageUri == null) return;
        copyImageUriToClipboard(ctx, imageUri);
        try {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("image/png");
            share.putExtra(Intent.EXTRA_STREAM, imageUri);
            share.setClipData(ClipData.newUri(ctx.getContentResolver(), "ShuatiBuddy", imageUri));
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(share, "分享图片");
            if (!(ctx instanceof Activity)) {
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            ctx.startActivity(chooser);
        } catch (Throwable t) {
            Toast.makeText(ctx, "❌ 打开系统分享失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    public static void launchAiImageShare(Context ctx, Uri imageUri, AiTargetStore.Target target) {
        if (ctx == null || imageUri == null) return;
        copyImageUriToClipboard(ctx, imageUri);
        AiTargetStore.Target t = (target != null) ? target : AiTargetStore.load(ctx);
        AiTargetStore.launchWithImage(ctx, t, imageUri, "✅ 图片已复制，去 " + t.label + " 粘贴即可！");
    }

    public static Uri saveBitmapToGallery(Context context, Bitmap bitmap) throws Exception {
        SaveResult res = saveBitmapToGalleryWithOptions(context, bitmap, null, true, false);
        return res != null ? res.uri : null;
    }

    /**
     * 按自定义名称保存图片到相册 Pictures/ShuatiBuddy：
     * - customName 为空时退回默认 ShuatiBuddy_yyyyMMdd_HHmmss.png；
     * - appendTimestamp 为 true 时在文件名末尾追加 _yyyyMMdd_HHmmss，为 false 且重名时自动顺延 _2、_3；
     * - stampHeader 为 true 且 customName 非空时，在原图上方外扩一条不遮挡原图的「来源：xxx」标签条。
     */
    public static SaveResult saveBitmapToGalleryWithOptions(
            Context context,
            Bitmap bitmap,
            String customName,
            boolean appendTimestamp,
            boolean stampHeader) throws Exception {
        if (context == null || bitmap == null || bitmap.isRecycled()) {
            return null;
        }

        ContentResolver resolver = context.getContentResolver();
        Date now = new Date();
        String base = SaveNameStore.sanitizeFileNameBase(customName);
        String desiredName = SaveNameStore.buildDisplayFileName(base, appendTimestamp, now);
        if (!appendTimestamp && !base.isEmpty()) {
            desiredName = resolveUniqueDisplayName(resolver, desiredName, base, now);
        }

        Bitmap exportBmp = bitmap;
        Bitmap composedBmp = null;
        if (stampHeader) {
            String bannerLabel = SaveNameStore.formatBannerLabel(customName);
            if (!bannerLabel.isEmpty()) {
                composedBmp = createBitmapWithHeaderBanner(bitmap, bannerLabel);
                if (composedBmp != null) {
                    exportBmp = composedBmp;
                }
            }
        }

        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, desiredName);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.Images.Media.RELATIVE_PATH, GALLERY_REL_DIR);
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
            }

            Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return null;

            try (OutputStream os = resolver.openOutputStream(uri)) {
                if (os == null) throw new Exception("无法打开输出流");
                if (!exportBmp.compress(Bitmap.CompressFormat.PNG, 100, os)) {
                    throw new Exception("编码 PNG 图片失败");
                }
            } catch (Exception e) {
                try {
                    resolver.delete(uri, null, null);
                } catch (Throwable ignored) {
                }
                throw e;
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                resolver.update(uri, done, null, null);
            }

            String actualName = queryDisplayName(resolver, uri, desiredName);
            return new SaveResult(uri, actualName);
        } finally {
            if (composedBmp != null && !composedBmp.isRecycled()) {
                composedBmp.recycle();
            }
        }
    }

    /**
     * 在原图上方外扩一条高对比度来源标签条（绝不遮挡原图任何像素），
     * 确保发给不支持读取文件名的 AI 时也能准确区分来源。
     */
    public static Bitmap createBitmapWithHeaderBanner(Bitmap src, String label) {
        if (src == null || src.isRecycled() || label == null || label.trim().isEmpty()) {
            return null;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= 0 || h <= 0) return null;

        int bannerH = Math.max(38, Math.min(76, Math.round(w * 0.048f)));
        Bitmap out = Bitmap.createBitmap(w, h + bannerH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);

        // 1. 顶部深色高对比度底条
        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bgPaint.setColor(Color.parseColor("#1E293B"));
        canvas.drawRect(0f, 0f, w, bannerH, bgPaint);

        // 底部细分隔线
        Paint linePaint = new Paint();
        linePaint.setColor(Color.parseColor("#475569"));
        float lineH = Math.max(1f, bannerH * 0.03f);
        canvas.drawRect(0f, bannerH - lineH, w, bannerH, linePaint);

        // 左侧蓝色装饰竖条
        float padX = Math.max(10f, bannerH * 0.30f);
        float barW = Math.max(4f, bannerH * 0.095f);
        float barH = bannerH * 0.50f;
        float barTop = (bannerH - barH) * 0.5f;
        Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        accentPaint.setColor(Color.parseColor("#38BDF8"));
        canvas.drawRoundRect(new RectF(padX, barTop, padX + barW, barTop + barH), barW * 0.5f, barW * 0.5f, accentPaint);

        // 2. 来源文字（超宽时自动缩小字号，极窄图截断加省略号）
        float textStartX = padX + barW + Math.max(8f, bannerH * 0.22f);
        float availW = Math.max(24f, w - textStartX - padX);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.parseColor("#F8FAFC"));
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        float textSize = Math.max(14f, bannerH * 0.48f);
        textPaint.setTextSize(textSize);

        String drawText = label.trim();
        float minTextSize = 12f;
        while (textPaint.measureText(drawText) > availW && textSize > minTextSize) {
            textSize = Math.max(minTextSize, textSize - 1.5f);
            textPaint.setTextSize(textSize);
        }
        if (textPaint.measureText(drawText) > availW) {
            drawText = ellipsizeToWidth(drawText, textPaint, availW);
        }

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baselineY = bannerH * 0.5f - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(drawText, textStartX, baselineY, textPaint);

        // 3. 原图无损绘制在标签条下方
        canvas.drawBitmap(src, 0f, bannerH, null);
        return out;
    }

    private static String ellipsizeToWidth(String text, Paint paint, float maxW) {
        if (text == null || text.isEmpty()) return "";
        String ellipsis = "…";
        float ellW = paint.measureText(ellipsis);
        if (ellW >= maxW) return ellipsis;
        int end = text.length();
        while (end > 1 && paint.measureText(text, 0, end) + ellW > maxW) {
            end--;
        }
        return text.substring(0, end) + ellipsis;
    }

    private static String resolveUniqueDisplayName(ContentResolver resolver, String desiredName, String base, Date now) {
        if (!displayNameExists(resolver, desiredName)) {
            return desiredName;
        }
        for (int idx = 2; idx <= 99; idx++) {
            String candidate = SaveNameStore.withCollisionSuffix(desiredName, idx);
            if (!displayNameExists(resolver, candidate)) {
                return candidate;
            }
        }
        return SaveNameStore.buildDisplayFileName(base, true, now);
    }

    private static boolean displayNameExists(ContentResolver resolver, String displayName) {
        if (resolver == null || displayName == null || displayName.isEmpty()) return false;
        String selection;
        String[] args;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selection = MediaStore.Images.Media.DISPLAY_NAME + "=? AND ("
                    + MediaStore.Images.Media.RELATIVE_PATH + "=? OR "
                    + MediaStore.Images.Media.RELATIVE_PATH + "=?)";
            args = new String[]{displayName, GALLERY_REL_DIR + "/", GALLERY_REL_DIR};
        } else {
            selection = MediaStore.Images.Media.DISPLAY_NAME + "=?";
            args = new String[]{displayName};
        }
        try (Cursor c = resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Images.Media._ID},
                selection,
                args,
                null)) {
            return c != null && c.moveToFirst();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String queryDisplayName(ContentResolver resolver, Uri uri, String fallback) {
        if (resolver == null || uri == null) return fallback;
        try (Cursor c = resolver.query(uri, new String[]{MediaStore.Images.Media.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                if (name != null && !name.trim().isEmpty()) {
                    return name.trim();
                }
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    public static File writeTempOcrPng(Context context, Bitmap bitmap) throws Exception {
        File outFile = new File(context.getCacheDir(), "area_crop_redact_" + System.currentTimeMillis() + ".png");
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                throw new Exception("写入临时图片失败");
            }
            fos.flush();
            return outFile;
        } catch (Exception e) {
            if (outFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }
            throw e;
        }
    }
}

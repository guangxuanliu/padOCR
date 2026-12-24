package com.shuatidazi.app.core;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.InputStream;

/**
 * 大图安全采样解码工具：先读尺寸再按 inSampleSize 解码，并处理常见 EXIF 旋转方向，
 * 避免 4800 万像素等原图直接 decode 触发 OOM。
 */
public final class BitmapDecodeUtils {
    private BitmapDecodeUtils() {}

    public static Bitmap decodeSampledFromFile(String path, int maxW, int maxH, long maxPixels) {
        if (path == null || path.isEmpty()) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            opts.inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxW, maxH, maxPixels);

            Bitmap decoded = BitmapFactory.decodeFile(path, opts);
            if (decoded == null) return null;

            int rotation = readExifRotationFromFile(path);
            decoded = applyRotationIfNeeded(decoded, rotation);
            return scaleDownIfNeeded(decoded, maxW, maxH, maxPixels);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Bitmap decodeSampledFromUri(Context ctx, Uri uri, int maxW, int maxH, long maxPixels) {
        if (ctx == null || uri == null) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                BitmapFactory.decodeStream(is, null, bounds);
            }

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            opts.inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxW, maxH, maxPixels);

            Bitmap decoded;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                decoded = BitmapFactory.decodeStream(is, null, opts);
            }
            if (decoded == null) return null;

            int rotation = readExifRotationFromUri(ctx, uri);
            decoded = applyRotationIfNeeded(decoded, rotation);
            return scaleDownIfNeeded(decoded, maxW, maxH, maxPixels);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int computeInSampleSize(int outW, int outH, int maxW, int maxH, long maxPixels) {
        if (outW <= 0 || outH <= 0) return 1;
        int sample = 1;
        long targetMaxW = Math.max(1L, maxW) * 2L;
        long targetMaxH = Math.max(1L, maxH) * 2L;
        long targetMaxPx = Math.max(1L, maxPixels) * 4L;
        while ((outW / sample) > targetMaxW
                || (outH / sample) > targetMaxH
                || ((long) (outW / sample) * (outH / sample)) > targetMaxPx) {
            sample *= 2;
        }
        return Math.max(1, sample);
    }

    private static int readExifRotationFromFile(String path) {
        try {
            ExifInterface exif = new ExifInterface(path);
            return orientationToDegrees(exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int readExifRotationFromUri(Context ctx, Uri uri) {
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return 0;
            ExifInterface exif = new ExifInterface(is);
            return orientationToDegrees(exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int orientationToDegrees(int orientation) {
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                return 90;
            case ExifInterface.ORIENTATION_ROTATE_180:
                return 180;
            case ExifInterface.ORIENTATION_ROTATE_270:
                return 270;
            default:
                return 0;
        }
    }

    private static Bitmap applyRotationIfNeeded(Bitmap src, int degrees) {
        if (src == null || degrees == 0) return src;
        try {
            Matrix m = new Matrix();
            m.postRotate(degrees);
            Bitmap rotated = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            if (rotated != src) {
                src.recycle();
            }
            return rotated;
        } catch (Throwable ignored) {
            return src;
        }
    }

    private static Bitmap scaleDownIfNeeded(Bitmap src, int maxW, int maxH, long maxPixels) {
        if (src == null) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        float ratio = 1f;
        if (maxW > 0 && w > maxW) ratio = Math.min(ratio, (float) maxW / w);
        if (maxH > 0 && h > maxH) ratio = Math.min(ratio, (float) maxH / h);
        long pixels = (long) w * h;
        if (maxPixels > 0 && pixels > maxPixels) {
            ratio = Math.min(ratio, (float) Math.sqrt((double) maxPixels / pixels));
        }
        if (ratio < 0.999f) {
            Bitmap scaled = Bitmap.createScaledBitmap(
                    src, Math.max(1, Math.round(w * ratio)), Math.max(1, Math.round(h * ratio)), true);
            if (scaled != src) {
                src.recycle();
            }
            return scaled;
        }
        return src;
    }
}

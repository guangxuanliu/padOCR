package com.shuatidazi.app.redact;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * 图片保存至相册、写入临时 OCR 缓存文件与剪贴板图片 URI 工具。
 */
public final class RedactExporter {
    private RedactExporter() {}

    public static void copyImageUriToClipboard(Context context, Uri uri) {
        if (context == null || uri == null) return;
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newUri(context.getContentResolver(), "ShuatiBuddy", uri));
        }
    }

    public static Uri saveBitmapToGallery(Context context, Bitmap bitmap) throws Exception {
        ContentResolver resolver = context.getContentResolver();
        // 命名：软件名_年月日_时分秒，例如 ShuatiBuddy_20261218_014127.png（同秒重名时系统会自动加序号）
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                .format(new java.util.Date());
        String fileName = "ShuatiBuddy_" + stamp + ".png";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ShuatiBuddy");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }

        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return null;

        try (OutputStream os = resolver.openOutputStream(uri)) {
            if (os == null) throw new Exception("无法打开输出流");
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, os);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
        }
        return uri;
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

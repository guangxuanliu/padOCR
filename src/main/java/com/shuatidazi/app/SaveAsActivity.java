package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.widget.Toast;

import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.CrashReporter;
import com.shuatidazi.app.redact.RedactExporter;
import com.shuatidazi.app.redact.SaveNameDialog;

/**
 * 轻量透明承载页：供长截图悬浮窗、贴图悬浮窗等非 Activity 入口唤起「命名保存」弹窗，
 * 保证软/硬键盘焦点、回车确认与 Esc 取消在各品牌平板上稳定可用。
 */
public class SaveAsActivity extends Activity {
    private static final String EXTRA_MODE_AI_PICKER = "mode_ai_picker";
    private static Bitmap pendingBitmap;

    private Bitmap targetBitmap;
    private Dialog nameDialog;
    private UiKit.LoadingHud savingHud;
    private boolean hidPins = false;
    private volatile boolean handedToExport = false;

    /** 启动命名保存承载页（接管 bitmap 所有权，失败时自动回收）。 */
    public static void launch(Context ctx, Bitmap bitmap) {
        launchInternal(ctx, bitmap, false);
    }

    /** 启动快捷 AI 选择承载页并发送图片（接管 bitmap 所有权，失败时自动回收）。 */
    public static void launchAiPicker(Context ctx, Bitmap bitmap) {
        launchInternal(ctx, bitmap, true);
    }

    private static void launchInternal(Context ctx, Bitmap bitmap, boolean aiPickerMode) {
        if (ctx == null || bitmap == null || bitmap.isRecycled()) {
            return;
        }
        setPendingBitmap(bitmap);
        try {
            Intent intent = new Intent(ctx.getApplicationContext(), SaveAsActivity.class);
            intent.putExtra(EXTRA_MODE_AI_PICKER, aiPickerMode);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            ctx.getApplicationContext().startActivity(intent);
        } catch (Throwable t) {
            Bitmap stale = takePendingBitmap();
            if (stale != null && !stale.isRecycled()) {
                stale.recycle();
            }
            Toast.makeText(ctx.getApplicationContext(),
                    (aiPickerMode ? "❌ 无法打开 AI 选择窗口: " : "❌ 无法打开命名保存窗口: ") + t.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private static synchronized void setPendingBitmap(Bitmap bmp) {
        if (pendingBitmap != null && !pendingBitmap.isRecycled() && pendingBitmap != bmp) {
            pendingBitmap.recycle();
        }
        pendingBitmap = bmp;
    }

    private static synchronized Bitmap takePendingBitmap() {
        Bitmap bmp = pendingBitmap;
        pendingBitmap = null;
        return bmp;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReporter.install(this);
        handleLaunchIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (nameDialog != null && nameDialog.isShowing()) {
            try {
                nameDialog.dismiss();
            } catch (Throwable ignored) {
            }
            nameDialog = null;
        }
        if (!handedToExport && targetBitmap != null && !targetBitmap.isRecycled()) {
            targetBitmap.recycle();
            targetBitmap = null;
        }
        handedToExport = false;
        handleLaunchIntent(intent);
    }

    private void handleLaunchIntent(Intent intent) {
        targetBitmap = takePendingBitmap();
        if (targetBitmap == null || targetBitmap.isRecycled()) {
            finishSilently();
            return;
        }

        // 避免置顶贴图悬浮窗盖住弹窗
        if (!hidPins) {
            hidPins = PinOverlayManager.setTemporarilyHidden(true);
        }

        boolean aiPickerMode = (intent != null && intent.getBooleanExtra(EXTRA_MODE_AI_PICKER, false));
        if (aiPickerMode) {
            AiTargetDialogs.showPickerDialog(
                    this,
                    "🚀 发送长截图到 AI（并设为默认）",
                    this::performSendToAi,
                    this::finishSilently);
            return;
        }

        String sizeHint = targetBitmap.getWidth() + " × " + targetBitmap.getHeight();
        nameDialog = SaveNameDialog.show(this, sizeHint, new SaveNameDialog.Callback() {
            @Override
            public void onConfirm(String customName, boolean appendTimestamp, boolean stampHeader) {
                performSave(customName, appendTimestamp, stampHeader);
            }

            @Override
            public void onCancel() {
                finishSilently();
            }
        });
        if (nameDialog == null) {
            finishSilently();
        }
    }

    private void performSendToAi(final AiTargetStore.Target chosen) {
        if (handedToExport || targetBitmap == null || targetBitmap.isRecycled()) {
            finishSilently();
            return;
        }
        handedToExport = true;
        final Bitmap bmp = targetBitmap;
        targetBitmap = null;
        final Context appCtx = getApplicationContext();
        savingHud = UiKit.showLoadingHud(this, "正在准备发送...", null);

        AppExecutors.runIo(() -> {
            RedactExporter.SaveResult result = null;
            Exception error = null;
            try {
                result = RedactExporter.saveBitmapToGalleryWithOptions(appCtx, bmp, null, true, false);
            } catch (Exception e) {
                error = e;
            } finally {
                if (!bmp.isRecycled()) {
                    bmp.recycle();
                }
            }
            final RedactExporter.SaveResult finalRes = result;
            final Exception finalErr = error;
            runOnUiThread(() -> {
                if (savingHud != null) {
                    savingHud.dismiss();
                    savingHud = null;
                }
                if (finalErr != null || finalRes == null || finalRes.uri == null) {
                    String msg = finalErr != null ? finalErr.getMessage() : "保存图片失败";
                    Toast.makeText(appCtx, "❌ 发送失败: " + msg, Toast.LENGTH_LONG).show();
                } else {
                    RedactExporter.launchAiImageShare(appCtx, finalRes.uri, chosen);
                }
                finishSilently();
            });
        });
    }

    private void performSave(final String customName, final boolean appendTimestamp, final boolean stampHeader) {
        if (handedToExport || targetBitmap == null || targetBitmap.isRecycled()) {
            finishSilently();
            return;
        }
        handedToExport = true;
        final Bitmap bmp = targetBitmap;
        targetBitmap = null;
        final Context appCtx = getApplicationContext();
        savingHud = UiKit.showLoadingHud(this, "正在保存图片...", null);

        AppExecutors.runIo(() -> {
            RedactExporter.SaveResult result = null;
            Exception error = null;
            try {
                result = RedactExporter.saveBitmapToGalleryWithOptions(
                        appCtx, bmp, customName, appendTimestamp, stampHeader);
            } catch (Exception e) {
                error = e;
            } finally {
                if (!bmp.isRecycled()) {
                    bmp.recycle();
                }
            }
            final RedactExporter.SaveResult finalRes = result;
            final Exception finalErr = error;
            runOnUiThread(() -> {
                if (savingHud != null) {
                    savingHud.dismiss();
                    savingHud = null;
                }
                if (finalErr != null || finalRes == null || finalRes.uri == null) {
                    String msg = finalErr != null ? finalErr.getMessage() : "保存图片失败";
                    Toast.makeText(appCtx, "❌ 保存失败: " + msg, Toast.LENGTH_LONG).show();
                } else {
                    RedactExporter.copyImageUriToClipboard(appCtx, finalRes.uri);
                    Toast.makeText(appCtx, "✅ 已保存并复制：" + finalRes.displayName, Toast.LENGTH_SHORT).show();
                }
                finishSilently();
            });
        });
    }

    private void finishSilently() {
        if (!isFinishing() && !isDestroyed()) {
            finishAndRemoveTask();
            overridePendingTransition(0, 0);
        }
    }

    @Override
    protected void onDestroy() {
        if (nameDialog != null && nameDialog.isShowing()) {
            try {
                nameDialog.dismiss();
            } catch (Throwable ignored) {
            }
            nameDialog = null;
        }
        if (savingHud != null) {
            savingHud.dismiss();
            savingHud = null;
        }
        if (hidPins) {
            hidPins = false;
            PinOverlayManager.setTemporarilyHidden(false);
        }
        if (!handedToExport && targetBitmap != null && !targetBitmap.isRecycled()) {
            targetBitmap.recycle();
            targetBitmap = null;
        }
        super.onDestroy();
    }
}

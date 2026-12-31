package com.shuatidazi.app;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.shuatidazi.app.capture.AsyncResultHolder;
import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.CrashReporter;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.redact.RedactExporter;
import com.shuatidazi.app.redact.SaveNameDialog;

/**
 * 「命名保存」与快捷 AI 选择承载器：
 * - 优先直接挂载系统/无障碍悬浮窗弹窗（0ms 秒开，彻底规避长截图结束后后台 startActivity 延迟）；
 * - 仅在无悬浮窗且无无障碍权限时回退至轻量透明 Activity。
 */
public class SaveAsActivity extends Activity {
    private static final String EXTRA_MODE_AI_PICKER = "mode_ai_picker";
    private static final long STITCH_WAIT_TIMEOUT_MS = 60_000L;

    private static Bitmap pendingBitmap;
    private static AsyncResultHolder<Bitmap> pendingHolder;
    private static String pendingSizeHint;

    private static volatile View activeOverlayView;
    private static WindowManager activeOverlayWm;
    private static Runnable activeOverlayCancel;
    private static boolean activeOverlayHidPins = false;

    private Bitmap targetBitmap;
    private AsyncResultHolder<Bitmap> targetHolder;
    private String targetSizeHint;
    private Dialog nameDialog;
    private UiKit.LoadingHud savingHud;
    private boolean hidPins = false;
    private volatile boolean handedToExport = false;

    /** 启动命名保存窗口（接管 bitmap 所有权，失败时自动回收）。 */
    public static void launch(Context ctx, Bitmap bitmap) {
        if (ctx == null || bitmap == null || bitmap.isRecycled()) {
            return;
        }
        String hint = bitmap.getWidth() + " × " + bitmap.getHeight();
        launchAsync(ctx, hint, AsyncResultHolder.completedBitmap(bitmap));
    }

    /** 启动异步命名保存窗口：先秒弹输入框，用户确认后再等待后台合成结果并落盘。 */
    public static void launchAsync(Context ctx, String sizeHint, AsyncResultHolder<Bitmap> bitmapHolder) {
        if (ctx == null || bitmapHolder == null) {
            return;
        }
        if (tryShowSaveNameOverlay(ctx, sizeHint, bitmapHolder)) {
            return;
        }
        setPendingHolder(bitmapHolder, sizeHint);
        try {
            Intent intent = new Intent(ctx.getApplicationContext(), SaveAsActivity.class);
            intent.putExtra(EXTRA_MODE_AI_PICKER, false);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            ShortcutAccessibilityService.startActivityCompat(ctx, intent);
        } catch (Throwable t) {
            AsyncResultHolder<Bitmap> stale = takePendingHolder();
            if (stale != null) {
                stale.cancel();
            }
            Toast.makeText(ctx.getApplicationContext(),
                    "❌ 无法打开命名保存窗口: " + t.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** 启动快捷 AI 选择承载页并发送图片（接管 bitmap 所有权，失败时自动回收）。 */
    public static void launchAiPicker(Context ctx, Bitmap bitmap) {
        launchInternal(ctx, bitmap, true);
    }

    public static boolean isOverlayShowing() {
        return activeOverlayView != null;
    }

    /** 供无障碍服务在 Esc / 返回键按下时优先关闭命名保存悬浮窗。 */
    public static boolean handleOverlayEscape() {
        Runnable cancelAction = activeOverlayCancel;
        if (cancelAction != null) {
            AppExecutors.postMain(cancelAction);
            return true;
        }
        if (activeOverlayView != null) {
            AppExecutors.postMain(SaveAsActivity::dismissActiveOverlayOnly);
            return true;
        }
        return false;
    }

    private static int resolveOverlayType(Context app) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(app)) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        }
        if (ShortcutAccessibilityService.getInstance() != null) {
            return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        }
        return -1;
    }

    private static boolean tryShowSaveNameOverlay(
            final Context ctx,
            final String sizeHint,
            final AsyncResultHolder<Bitmap> bitmapHolder) {
        final Context app = ctx.getApplicationContext();
        final int winType = resolveOverlayType(app);
        if (winType == -1) {
            return false;
        }
        final Context themedCtx = UiKit.themedOverlayContext(app);
        final Context wmCtx = (winType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                && ShortcutAccessibilityService.getInstance() != null)
                ? ShortcutAccessibilityService.getInstance()
                : themedCtx;
        final WindowManager wm = (WindowManager) wmCtx.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            return false;
        }

        // 先关掉可能残留的旧命名保存悬浮窗并取消其未消费任务
        if (activeOverlayCancel != null) {
            activeOverlayCancel.run();
        } else {
            dismissActiveOverlayOnly();
        }

        final boolean[] confirmed = {false};
        final boolean[] finished = {false};
        final EditText[] inputRef = new EditText[1];
        final View[] rootRef = new View[1];

        final Runnable dismissOnly = () -> {
            if (rootRef[0] != null && activeOverlayView == rootRef[0]) {
                dismissActiveOverlayOnly();
            }
        };

        final Runnable cancelAndDismiss = () -> {
            if (finished[0]) return;
            finished[0] = true;
            dismissOnly.run();
            if (!confirmed[0]) {
                bitmapHolder.cancel();
            }
        };

        final Runnable requestDismiss = () -> {
            if (confirmed[0]) {
                finished[0] = true;
                dismissOnly.run();
            } else {
                cancelAndDismiss.run();
            }
        };

        FrameLayout backdrop = new FrameLayout(themedCtx) {
            private int consumedEscKeyCode = 0;
            private Object backInvokedCallback = null;

            @Override
            public boolean dispatchKeyEventPreIme(KeyEvent event) {
                if (handleEscKey(event)) return true;
                return super.dispatchKeyEventPreIme(event);
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (handleEscKey(event)) return true;
                return super.dispatchKeyEvent(event);
            }

            @Override
            protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                if (Build.VERSION.SDK_INT >= 33) {
                    backInvokedCallback = Api33BackCompat.register(this, cancelAndDismiss);
                }
            }

            @Override
            protected void onDetachedFromWindow() {
                if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
                    Api33BackCompat.unregister(this, backInvokedCallback);
                    backInvokedCallback = null;
                }
                super.onDetachedFromWindow();
            }

            private boolean handleEscKey(KeyEvent event) {
                if (event == null) return false;
                int kc = event.getKeyCode();
                if (kc != KeyEvent.KEYCODE_ESCAPE && kc != KeyEvent.KEYCODE_BACK) {
                    return false;
                }
                int act = event.getAction();
                if (act == KeyEvent.ACTION_DOWN) {
                    if (event.getRepeatCount() == 0) {
                        consumedEscKeyCode = kc;
                    }
                    return true;
                }
                if (act == KeyEvent.ACTION_UP) {
                    if (consumedEscKeyCode == kc || consumedEscKeyCode == 0) {
                        consumedEscKeyCode = 0;
                        cancelAndDismiss.run();
                    }
                    return true;
                }
                return true;
            }
        };
        backdrop.setBackgroundColor(Color.parseColor("#4D000000"));
        backdrop.setClickable(true);
        backdrop.setFocusable(true);
        backdrop.setFocusableInTouchMode(true);
        backdrop.setOnClickListener(v -> cancelAndDismiss.run());

        SaveNameDialog.Callback callback = new SaveNameDialog.Callback() {
            @Override
            public void onConfirm(String customName, boolean appendTimestamp, boolean stampHeader) {
                finished[0] = true;
                dismissOnly.run();
                saveHolderInBackground(app, bitmapHolder, customName, appendTimestamp, stampHeader);
            }

            @Override
            public void onCancel() {
                cancelAndDismiss.run();
            }
        };

        LinearLayout card = SaveNameDialog.buildDialogCard(
                themedCtx, sizeHint, callback, requestDismiss, inputRef, confirmed);
        card.setClickable(true);
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        int marginX = UiUtils.dp(themedCtx, 18);
        cardLp.leftMargin = marginX;
        cardLp.rightMargin = marginX;
        backdrop.addView(card, cardLp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                winType,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;

        boolean hidPinsNow = PinOverlayManager.setTemporarilyHidden(true);
        try {
            wm.addView(backdrop, lp);
        } catch (Throwable ignored) {
            if (hidPinsNow) {
                PinOverlayManager.setTemporarilyHidden(false);
            }
            return false;
        }

        rootRef[0] = backdrop;
        activeOverlayView = backdrop;
        activeOverlayWm = wm;
        activeOverlayCancel = cancelAndDismiss;
        activeOverlayHidPins = hidPinsNow;

        final EditText input = inputRef[0];
        if (input != null) {
            backdrop.post(() -> {
                if (activeOverlayView != backdrop) return;
                input.requestFocus();
                try {
                    InputMethodManager imm = (InputMethodManager) themedCtx.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                    }
                } catch (Throwable ignored) {
                }
            });
        }
        return true;
    }

    private static void dismissActiveOverlayOnly() {
        View view = activeOverlayView;
        WindowManager wm = activeOverlayWm;
        boolean restorePins = activeOverlayHidPins;
        activeOverlayView = null;
        activeOverlayWm = null;
        activeOverlayCancel = null;
        activeOverlayHidPins = false;
        if (view != null && wm != null) {
            try {
                wm.removeViewImmediate(view);
            } catch (Throwable ignored) {
                try {
                    wm.removeView(view);
                } catch (Throwable ignored2) {
                }
            }
        }
        if (restorePins) {
            PinOverlayManager.setTemporarilyHidden(false);
        }
    }

    private static void saveHolderInBackground(
            final Context appCtx,
            final AsyncResultHolder<Bitmap> bitmapHolder,
            final String customName,
            final boolean appendTimestamp,
            final boolean stampHeader) {
        if (!bitmapHolder.isReady()) {
            Toast.makeText(appCtx, "⏳ 正在后台保存长截图...", Toast.LENGTH_SHORT).show();
        }
        AppExecutors.runIo(() -> {
            Bitmap bmp = null;
            RedactExporter.SaveResult result = null;
            Exception error = null;
            try {
                bmp = bitmapHolder.takeOrAwait(STITCH_WAIT_TIMEOUT_MS);
                if (bmp == null || bmp.isRecycled()) {
                    throw new Exception("无有效截图内容");
                }
                result = RedactExporter.saveBitmapToGalleryWithOptions(
                        appCtx, bmp, customName, appendTimestamp, stampHeader);
            } catch (Exception e) {
                error = e;
            } finally {
                if (bmp != null && !bmp.isRecycled()) {
                    bmp.recycle();
                }
            }
            final RedactExporter.SaveResult finalRes = result;
            final Exception finalErr = error;
            AppExecutors.postMain(() -> {
                if (finalErr != null || finalRes == null || finalRes.uri == null) {
                    String msg = finalErr != null ? finalErr.getMessage() : "保存图片失败";
                    Toast.makeText(appCtx, "❌ 保存失败: " + msg, Toast.LENGTH_LONG).show();
                } else {
                    RedactExporter.copyImageUriToClipboard(appCtx, finalRes.uri);
                    Toast.makeText(appCtx, "✅ 已保存并复制：" + finalRes.displayName, Toast.LENGTH_SHORT).show();
                }
            });
        });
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
            ShortcutAccessibilityService.startActivityCompat(ctx, intent);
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

    private static synchronized void setPendingHolder(AsyncResultHolder<Bitmap> holder, String sizeHint) {
        if (pendingHolder != null && pendingHolder != holder) {
            pendingHolder.cancel();
        }
        pendingHolder = holder;
        pendingSizeHint = sizeHint;
    }

    private static synchronized AsyncResultHolder<Bitmap> takePendingHolder() {
        AsyncResultHolder<Bitmap> holder = pendingHolder;
        pendingHolder = null;
        return holder;
    }

    private static synchronized String takePendingSizeHint() {
        String hint = pendingSizeHint;
        pendingSizeHint = null;
        return hint;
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
        if (!handedToExport) {
            if (targetHolder != null) {
                targetHolder.cancel();
                targetHolder = null;
            }
            if (targetBitmap != null && !targetBitmap.isRecycled()) {
                targetBitmap.recycle();
                targetBitmap = null;
            }
        }
        handedToExport = false;
        handleLaunchIntent(intent);
    }

    private void handleLaunchIntent(Intent intent) {
        boolean aiPickerMode = (intent != null && intent.getBooleanExtra(EXTRA_MODE_AI_PICKER, false));
        if (aiPickerMode) {
            targetBitmap = takePendingBitmap();
            if (targetBitmap == null || targetBitmap.isRecycled()) {
                finishSilently();
                return;
            }
            if (!hidPins) {
                hidPins = PinOverlayManager.setTemporarilyHidden(true);
            }
            AiTargetDialogs.showPickerDialog(
                    this,
                    "🚀 发送长截图到 AI（并设为默认）",
                    this::performSendToAi,
                    this::finishSilently);
            return;
        }

        targetHolder = takePendingHolder();
        targetSizeHint = takePendingSizeHint();
        if (targetHolder == null) {
            Bitmap legacy = takePendingBitmap();
            if (legacy == null || legacy.isRecycled()) {
                finishSilently();
                return;
            }
            targetSizeHint = legacy.getWidth() + " × " + legacy.getHeight();
            targetHolder = AsyncResultHolder.completedBitmap(legacy);
        }

        // 避免置顶贴图悬浮窗盖住弹窗
        if (!hidPins) {
            hidPins = PinOverlayManager.setTemporarilyHidden(true);
        }

        nameDialog = SaveNameDialog.show(this, targetSizeHint, new SaveNameDialog.Callback() {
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
        if (handedToExport || targetHolder == null) {
            finishSilently();
            return;
        }
        handedToExport = true;
        final AsyncResultHolder<Bitmap> holder = targetHolder;
        targetHolder = null;
        final Context appCtx = getApplicationContext();
        savingHud = UiKit.showLoadingHud(this, "正在保存图片...", null);

        AppExecutors.runIo(() -> {
            Bitmap bmp = null;
            RedactExporter.SaveResult result = null;
            Exception error = null;
            try {
                bmp = holder.takeOrAwait(STITCH_WAIT_TIMEOUT_MS);
                if (bmp == null || bmp.isRecycled()) {
                    throw new Exception("无有效截图内容");
                }
                result = RedactExporter.saveBitmapToGalleryWithOptions(
                        appCtx, bmp, customName, appendTimestamp, stampHeader);
            } catch (Exception e) {
                error = e;
            } finally {
                if (bmp != null && !bmp.isRecycled()) {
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
        if (!handedToExport) {
            if (targetHolder != null) {
                targetHolder.cancel();
                targetHolder = null;
            }
            if (targetBitmap != null && !targetBitmap.isRecycled()) {
                targetBitmap.recycle();
                targetBitmap = null;
            }
        }
        super.onDestroy();
    }

    /** Android 13+ (API 33+) 预测返回/系统返回回调，保证命名保存悬浮窗上 Esc/返回键稳定取消。 */
    @TargetApi(33)
    private static final class Api33BackCompat {
        static Object register(View view, final Runnable onBack) {
            try {
                android.window.OnBackInvokedDispatcher dispatcher = view.findOnBackInvokedDispatcher();
                if (dispatcher == null) return null;
                android.window.OnBackInvokedCallback cb = onBack::run;
                dispatcher.registerOnBackInvokedCallback(
                        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
                return cb;
            } catch (Throwable ignored) {
                return null;
            }
        }

        static void unregister(View view, Object token) {
            try {
                android.window.OnBackInvokedDispatcher dispatcher = view.findOnBackInvokedDispatcher();
                if (dispatcher != null && token instanceof android.window.OnBackInvokedCallback) {
                    dispatcher.unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) token);
                }
            } catch (Throwable ignored) {
            }
        }
    }
}

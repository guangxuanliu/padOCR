package com.shuatidazi.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

public class MainActivity extends Activity {
    public static final String PREFS = "zhipu_ocr_prefs";
    public static final String KEY_ENABLE_ALT_A = "enable_alt_a_screenshot";
    public static final String KEY_ENABLE_ALT_Q = "enable_alt_q_phrase_dock";
    public static final String KEY_ENABLE_PHRASE_DOCK = "enable_phrase_dock";
    public static final String EXTRA_LOCAL_IMAGE_PATH = "local_image_path";
    public static final String EXTRA_DIRECT_OCR = "direct_ocr";
    public static final String AI_STUDIO_URL = "https://aistudio.google.com/prompts/new_chat";

    public static final String KEY_SHOW_VERIFY = "show_verify_dialog";
    public static final String KEY_AUTO_FALLBACK = "auto_fallback_model";
    private static final int REQ_CONFIGURE = 3001;

    private static View activeOverlayView;
    private static WindowManager activeOverlayWm;

    private volatile boolean isCancelled = false;
    private final AtomicReference<HttpURLConnection> activeConnRef = new AtomicReference<>();
    private Uri pendingImageUri;
    private String pendingLocalPath;
    private static volatile boolean crashHandlerInstalled = false;
    private static final String KEY_LAST_CRASH = "last_crash_log";

    public static class EncodedImage {
        final String mimeType;
        final byte[] bytes;

        EncodedImage(String mimeType, byte[] bytes) {
            this.mimeType = mimeType;
            this.bytes = bytes;
        }
    }

    private interface FloatingController {
        int getX();
        int getY();
        int getWidth();
        int getHeight();
        void update(int x, int y, int width, int height);
        void saveBounds();
        void dismiss();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        installCrashHandler(this);
        cleanupStaleCropCacheAsync(this);
        handleIntent(getIntent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        PhraseDockManager.syncWithPreference(getApplicationContext());
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CONFIGURE) return;
        OcrRouter.Config cfg = OcrRouter.loadConfig(this);
        if ((pendingImageUri != null || pendingLocalPath != null) && cfg.hasAnyConfiguredProvider()) {
            startOcr(pendingImageUri, pendingLocalPath, cfg);
        } else {
            finish();
        }
    }

    /** 尚未配置 API Key：跳转到「文字识别设置」，配置完成返回后自动继续识别。 */
    private void openConfigThenContinue(Uri imageUri, String localPath) {
        pendingImageUri = imageUri;
        pendingLocalPath = localPath;
        Toast.makeText(this, "请先填写至少一个平台的 API Key", Toast.LENGTH_LONG).show();
        startActivityForResult(new Intent(this, OcrSettingsActivity.class), REQ_CONFIGURE);
    }

    @Override
    protected void onDestroy() {
        isCancelled = true;
        disconnectInBackground(activeConnRef.getAndSet(null));
        super.onDestroy();
    }

    private static void disconnectInBackground(final HttpURLConnection conn) {
        if (conn == null) return;
        new Thread(() -> {
            try {
                conn.disconnect();
            } catch (Throwable ignored) {
            }
        }).start();
    }

    public static void deleteTempCropFileIfOwned(Context ctx, String localPath) {
        if (ctx == null || localPath == null || localPath.isEmpty()) return;
        try {
            File file = new File(localPath);
            File cacheDir = ctx.getCacheDir();
            if (file.exists() && file.isFile()
                    && file.getName().startsWith("area_crop_")
                    && cacheDir != null
                    && file.getParentFile() != null
                    && cacheDir.getAbsolutePath().equals(file.getParentFile().getAbsolutePath())) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void cleanupStaleCropCacheAsync(Context ctx) {
        final File cacheDir = ctx.getCacheDir();
        if (cacheDir == null) return;
        new Thread(() -> {
            try {
                File[] files = cacheDir.listFiles();
                if (files == null) return;
                long cutoff = System.currentTimeMillis() - 60L * 60L * 1000L;
                for (File f : files) {
                    if (f != null && f.isFile()
                            && f.getName().startsWith("area_crop_")
                            && f.lastModified() < cutoff) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            } catch (Throwable ignored) {
            }
        }).start();
    }

    private void handleIntent(Intent intent) {
        OcrRouter.Config cfg = OcrRouter.loadConfig(this);

        if (intent != null && intent.getBooleanExtra(ScreenshotTileService.EXTRA_TILE_SCREENSHOT, false)) {
            if (ShortcutAccessibilityService.isRunning()) {
                ShortcutAccessibilityService.triggerAreaScreenshotDelayed(this, 600L);
            } else {
                Toast.makeText(this, "请先开启「刷题搭子」无障碍服务以使用区域截屏", Toast.LENGTH_LONG).show();
                startActivity(new Intent(this, HomeActivity.class));
            }
            finish();
            return;
        }

        // 1. 来自 Alt+A 区域截屏页的直达请求
        if (intent != null && intent.hasExtra(EXTRA_LOCAL_IMAGE_PATH)) {
            String localPath = intent.getStringExtra(EXTRA_LOCAL_IMAGE_PATH);
            boolean directOcr = intent.getBooleanExtra(EXTRA_DIRECT_OCR, true);
            if (localPath == null || localPath.isEmpty()) {
                Toast.makeText(this, "未获取到裁剪图片", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            if (directOcr) {
                if (!cfg.hasAnyConfiguredProvider()) {
                    openConfigThenContinue(null, localPath);
                } else {
                    startOcr(null, localPath, cfg);
                }
            } else {
                Intent redactIntent = new Intent(this, RedactActivity.class);
                redactIntent.putExtra(EXTRA_LOCAL_IMAGE_PATH, localPath);
                startActivity(redactIntent);
                finish();
            }
            return;
        }

        // 2. 来自系统分享的图片
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())
                && intent.getType() != null && intent.getType().startsWith("image/")) {
            Uri imageUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (imageUri == null) {
                Toast.makeText(this, "未获取到截屏图片", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            showModeChooserDialog(imageUri, cfg);
        } else {
            // 从桌面图标进入：交给首页
            startActivity(new Intent(this, HomeActivity.class));
            finish();
        }
    }

    private void showModeChooserDialog(final Uri imageUri, final OcrRouter.Config cfg) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiKit.rounded(this, "#FFFFFF", 16, "#E2E8F0"));
        card.setElevation(dp(this, 12));
        card.setMinimumWidth(dp(this, 290));
        card.setPadding(dp(this, 8), dp(this, 12), dp(this, 8), dp(this, 8));

        TextView tvHeader = UiKit.text(this, "选择处理方式", 14.5f, UiKit.TEXT_MAIN, true);
        tvHeader.setPadding(dp(this, 12), dp(this, 2), dp(this, 12), dp(this, 10));
        card.addView(tvHeader);

        final Dialog[] dlgRef = new Dialog[1];

        card.addView(buildChooserRow("T", "#EFF6FF", "#2563EB", "提取文字", "自动优选模型识别并复制", v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            if (!cfg.hasAnyConfiguredProvider()) {
                openConfigThenContinue(imageUri, null);
            } else {
                startOcr(imageUri, null, cfg);
            }
        }));
        card.addView(UiKit.hairline(this, 56));
        card.addView(buildChooserRow("✂", "#F5F3FF", "#6D28D9", "裁剪选区", "先框选题目区域再处理", v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            launchCropFromUri(imageUri);
        }));
        card.addView(UiKit.hairline(this, 56));
        card.addView(buildChooserRow("✎", "#ECFDF5", "#0F766E", "图片处理", "遮框 · 涂鸦 · 文字 · 印章", v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            Intent redactIntent = new Intent(this, RedactActivity.class);
            redactIntent.setData(imageUri);
            redactIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(redactIntent);
            finish();
        }));

        card.addView(UiKit.hairline(this, 0));
        TextView btnCancel = UiKit.text(this, "取消", 14f, UiKit.TEXT_SUB, false);
        btnCancel.setGravity(Gravity.CENTER);
        btnCancel.setPadding(0, dp(this, 11), 0, dp(this, 8));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            finish();
        });
        card.addView(btnCancel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Dialog dialog = UiKit.createCleanDialog(this, card, true, 0.28f);
        dialog.setOnCancelListener(d -> finish());
        dlgRef[0] = dialog;
        dialog.show();
    }

    private View buildChooserRow(String iconText, String iconBg, String iconFg,
                                 String title, String sub, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(this, 10), dp(this, 10), dp(this, 12), dp(this, 10));
        row.setOnClickListener(listener);

        TextView icon = UiKit.text(this, iconText, 16f, iconFg, true);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(UiKit.rounded(this, iconBg, 10, null));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36));
        iLp.rightMargin = dp(this, 12);
        row.addView(icon, iLp);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.addView(UiKit.text(this, title, 14.5f, UiKit.TEXT_MAIN, true));
        mid.addView(UiKit.text(this, sub, 11.5f, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 1));
        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.addView(UiKit.text(this, "›", 18f, "#94A3B8", false));
        return row;
    }

    private void launchCropFromUri(final Uri imageUri) {
        final UiKit.LoadingHud loading = UiKit.showLoadingHud(this, "加载图片...", null);

        new Thread(() -> {
            Bitmap loaded = null;
            try (InputStream is = getContentResolver().openInputStream(imageUri)) {
                Bitmap raw = BitmapFactory.decodeStream(is);
                if (raw != null) {
                    int maxSide = 3000;
                    int w = raw.getWidth();
                    int h = raw.getHeight();
                    if (w > maxSide || h > maxSide) {
                        float ratio = Math.min((float) maxSide / w, (float) maxSide / h);
                        loaded = Bitmap.createScaledBitmap(raw, Math.round(w * ratio), Math.round(h * ratio), true);
                        if (loaded != raw) raw.recycle();
                    } else {
                        loaded = raw;
                    }
                }
            } catch (Exception ignored) {
                loaded = null;
            }

            final Bitmap finalBmp = loaded;
            runOnUiThread(() -> {
                loading.dismiss();
                if (isFinishing() || isDestroyed()) {
                    if (finalBmp != null && !finalBmp.isRecycled()) finalBmp.recycle();
                    return;
                }
                if (finalBmp == null) {
                    Toast.makeText(MainActivity.this, "无法读取分享的图片", Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                CropActivity.setPendingBitmap(finalBmp);
                Intent cropIntent = new Intent(MainActivity.this, CropActivity.class);
                cropIntent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
                startActivity(cropIntent);
                finish();
                overridePendingTransition(0, 0);
            });
        }).start();
    }

    private EncodedImage loadAndCompressImage(Uri imageUri, String localPath) throws Exception {
        Bitmap raw;
        try {
            if (localPath != null && !localPath.isEmpty()) {
                raw = BitmapFactory.decodeFile(localPath);
            } else {
                try (InputStream is = getContentResolver().openInputStream(imageUri)) {
                    raw = BitmapFactory.decodeStream(is);
                }
            }
        } finally {
            deleteTempCropFileIfOwned(this, localPath);
        }
        if (raw == null) throw new Exception("无法读取截屏图片");

        int maxSide = 1920;
        int w = raw.getWidth();
        int h = raw.getHeight();
        Bitmap scaled = raw;
        if (w > maxSide || h > maxSide) {
            float ratio = Math.min((float) maxSide / w, (float) maxSide / h);
            scaled = Bitmap.createScaledBitmap(raw, Math.round(w * ratio), Math.round(h * ratio), true);
            if (scaled != raw) {
                raw.recycle();
            }
        }

        int padPx = 80;
        Bitmap padded = Bitmap.createBitmap(
                scaled.getWidth() + padPx * 2,
                scaled.getHeight() + padPx * 2,
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(padded);
        canvas.drawColor(Color.WHITE);
        canvas.drawBitmap(scaled, padPx, padPx, null);
        scaled.recycle();

        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        padded.compress(Bitmap.CompressFormat.PNG, 100, pngOut);
        byte[] pngBytes = pngOut.toByteArray();
        if (pngBytes.length <= 1500 * 1024) {
            padded.recycle();
            return new EncodedImage("image/png", pngBytes);
        }

        ByteArrayOutputStream jpgOut = new ByteArrayOutputStream();
        padded.compress(Bitmap.CompressFormat.JPEG, 92, jpgOut);
        padded.recycle();
        return new EncodedImage("image/jpeg", jpgOut.toByteArray());
    }

    private void startOcr(final Uri imageUri, final String localPath, final OcrRouter.Config cfg) {
        isCancelled = false;
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final boolean showVerify = sp.getBoolean(KEY_SHOW_VERIFY, true);
        final boolean autoFallback = sp.getBoolean(KEY_AUTO_FALLBACK, true);

        final List<OcrRouter.Route> candidates = OcrRouter.buildCandidateRoutes(cfg, autoFallback);
        if (candidates.isEmpty()) {
            Toast.makeText(this, "请先配置所选渠道的 API Key", Toast.LENGTH_LONG).show();
            openConfigThenContinue(imageUri, localPath);
            return;
        }

        final OcrRouter.Route firstRoute = candidates.get(0);
        final UiKit.LoadingHud loadingHud = UiKit.showLoadingHud(
                this,
                "提取文字 · " + firstRoute.shortLabel,
                () -> {
                    isCancelled = true;
                    disconnectInBackground(activeConnRef.getAndSet(null));
                    finish();
                });

        new Thread(() -> {
            try {
                final EncodedImage image = loadAndCompressImage(imageUri, localPath);
                String recognizedText = null;
                OcrRouter.Route usedRoute = firstRoute;
                Exception lastError = null;
                Set<String> authFailedProviders = new HashSet<>();

                for (int i = 0; i < candidates.size(); i++) {
                    if (isCancelled) return;
                    final OcrRouter.Route currentRoute = candidates.get(i);
                    if (authFailedProviders.contains(currentRoute.providerId)) {
                        continue;
                    }
                    if (i > 0) {
                        runOnUiThread(() -> {
                            if (loadingHud.isShowing()) {
                                loadingHud.setMessage("切换通道 · " + currentRoute.shortLabel);
                            }
                        });
                    }
                    try {
                        String rawText = OcrRouter.callRoute(image, currentRoute, cfg, activeConnRef, () -> isCancelled);
                        recognizedText = OcrRouter.cleanOcrResult(rawText);
                        if (!recognizedText.isEmpty()) {
                            usedRoute = currentRoute;
                            break;
                        }
                        lastError = new OcrRouter.ApiException(currentRoute.providerName + " 未提取到文字", true, false);
                    } catch (OcrRouter.ApiException ae) {
                        lastError = ae;
                        if (isCancelled) return;
                        if (ae.authError) {
                            authFailedProviders.add(currentRoute.providerId);
                        } else if (!ae.retryable && !autoFallback) {
                            throw ae;
                        }
                    }
                }

                if (isCancelled) return;
                if (recognizedText == null || recognizedText.isEmpty()) {
                    throw (lastError != null) ? lastError : new Exception("所有候选渠道均识别失败");
                }

                final String finalResult = recognizedText;
                final OcrRouter.Route finalRoute = usedRoute;

                runOnUiThread(() -> {
                    loadingHud.dismiss();
                    if (showVerify) {
                        showFloatingVerifyWindow(finalResult, finalRoute, image, cfg);
                    } else {
                        copyText(MainActivity.this, finalResult, "已复制 · " + finalRoute.shortLabel);
                        new Handler(Looper.getMainLooper()).postDelayed(this::finish, 220);
                    }
                });
            } catch (Exception e) {
                if (isCancelled) return;
                final String errMsg = (e.getMessage() != null && !e.getMessage().trim().isEmpty())
                        ? e.getMessage().trim()
                        : e.getClass().getSimpleName();
                runOnUiThread(() -> {
                    loadingHud.dismiss();
                    if (isFinishing() || isDestroyed()) return;
                    showCopyableErrorDialog("文字识别失败", errMsg);
                });
            }
        }).start();
    }

    private void showCopyableErrorDialog(String title, final String errorText) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiKit.rounded(this, "#FFFFFF", 16, "#E2E8F0"));
        card.setElevation(dp(this, 12));
        card.setMinimumWidth(dp(this, 300));
        card.setPadding(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));

        TextView tvTitle = UiKit.text(this, title, 15f, "#B91C1C", true);
        card.addView(tvTitle);

        ScrollView sv = new ScrollView(this);
        TextView tv = UiKit.text(this, errorText, 13f, "#475569", false);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(this, 10), dp(this, 8), dp(this, 10), dp(this, 8));
        sv.addView(tv);
        sv.setBackground(UiKit.rounded(this, "#FEF2F2", 10, "#FECACA"));
        LinearLayout.LayoutParams svLp = UiKit.matchWrap(this, 10);
        svLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        card.addView(sv, svLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        final Dialog[] dlgRef = new Dialog[1];

        Button btnCopy = UiKit.pillButton(this, "复制信息", "#F1F5F9", "#334155", "#E2E8F0");
        btnCopy.setOnClickListener(v -> copyText(MainActivity.this, errorText, "已复制错误信息"));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(this, 34));
        cLp.rightMargin = dp(this, 8);
        actions.addView(btnCopy, cLp);

        Button btnClose = UiKit.pillButton(this, "关闭", UiKit.BLUE, "#FFFFFF", null);
        btnClose.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            finish();
        });
        actions.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(this, 34)));

        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.24f);
        dlg.setOnCancelListener(d -> finish());
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showFloatingVerifyWindow(
            String initialText,
            OcrRouter.Route usedRoute,
            final EncodedImage cachedImage,
            final OcrRouter.Config cfg) {

        copyText(this, initialText, null);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        final int screenW = dm.widthPixels;
        final int screenH = dm.heightPixels;
        final int statusBarH = getStatusBarHeight(this);
        final boolean isLand = screenW > screenH;
        final String prefix = isLand ? "float_l_" : "float_p_";

        int defW = isLand ? Math.round(screenW * 0.70f) : Math.round(screenW * 0.94f);
        defW = clamp(defW, dp(this, 330), screenW - dp(this, 16));
        int defH = Math.round(screenH * 0.52f);
        defH = clamp(defH, dp(this, 310), screenH - statusBarH - dp(this, 36));
        int defX = Math.max(0, (screenW - defW) / 2);
        int defY = clamp(screenH - defH - dp(this, 28), statusBarH + dp(this, 8), Math.max(statusBarH, screenH - dp(this, 100)));

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        int savedW = sp.getInt(prefix + "w", -1);
        int savedH = sp.getInt(prefix + "h", -1);
        int initW = (savedW > 0) ? clamp(savedW, dp(this, 300), screenW - dp(this, 12)) : defW;
        int initH = (savedH > 0) ? clamp(savedH, dp(this, 240), screenH - statusBarH - dp(this, 16)) : defH;
        int initX = (savedW > 0)
                ? clamp(sp.getInt(prefix + "x", defX), -initW / 3, screenW - dp(this, 80))
                : defX;
        int initY = (savedH > 0)
                ? clamp(sp.getInt(prefix + "y", defY), statusBarH, screenH - dp(this, 60))
                : defY;

        if (Settings.canDrawOverlays(this)) {
            removeActiveOverlay();
            final Context appCtx = new ContextThemeWrapper(
                    getApplicationContext(), android.R.style.Theme_DeviceDefault_Light);
            final WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);

            int overlayType = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    initW,
                    initH,
                    overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = initX;
            lp.y = initY;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;

            final View[] holder = new View[1];
            FloatingController controller = new FloatingController() {
                @Override
                public int getX() { return lp.x; }

                @Override
                public int getY() { return lp.y; }

                @Override
                public int getWidth() { return lp.width; }

                @Override
                public int getHeight() { return lp.height; }

                @Override
                public void update(int x, int y, int width, int height) {
                    lp.x = x;
                    lp.y = y;
                    lp.width = width;
                    lp.height = height;
                    if (holder[0] != null) {
                        try {
                            wm.updateViewLayout(holder[0], lp);
                        } catch (Exception ignored) {
                        }
                    }
                }

                @Override
                public void saveBounds() {
                    appCtx.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putInt(prefix + "x", lp.x)
                            .putInt(prefix + "y", lp.y)
                            .putInt(prefix + "w", lp.width)
                            .putInt(prefix + "h", lp.height)
                            .apply();
                }

                @Override
                public void dismiss() {
                    removeActiveOverlay();
                }
            };

            View card = buildVerifyCardView(appCtx, initialText, usedRoute, cachedImage, cfg, screenW, screenH, statusBarH, controller);
            holder[0] = card;
            wm.addView(card, lp);
            activeOverlayView = card;
            activeOverlayWm = wm;
            finish();
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            getWindow().setBackgroundDrawableResource(android.R.color.transparent);

            final FrameLayout root = new FrameLayout(this);
            root.setBackgroundColor(Color.TRANSPARENT);

            final FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(initW, initH);
            flp.gravity = Gravity.TOP | Gravity.START;
            flp.leftMargin = initX;
            flp.topMargin = initY;

            final View[] holder = new View[1];
            final Context prefsCtx = getApplicationContext();
            FloatingController controller = new FloatingController() {
                @Override
                public int getX() { return flp.leftMargin; }

                @Override
                public int getY() { return flp.topMargin; }

                @Override
                public int getWidth() { return flp.width; }

                @Override
                public int getHeight() { return flp.height; }

                @Override
                public void update(int x, int y, int width, int height) {
                    flp.leftMargin = x;
                    flp.topMargin = y;
                    flp.width = width;
                    flp.height = height;
                    if (holder[0] != null) {
                        holder[0].setLayoutParams(flp);
                    }
                }

                @Override
                public void saveBounds() {
                    prefsCtx.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putInt(prefix + "x", flp.leftMargin)
                            .putInt(prefix + "y", flp.topMargin)
                            .putInt(prefix + "w", flp.width)
                            .putInt(prefix + "h", flp.height)
                            .apply();
                }

                @Override
                public void dismiss() {
                    finish();
                }
            };

            Context themedCtx = new ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_Light);
            View card = buildVerifyCardView(themedCtx, initialText, usedRoute, cachedImage, cfg, screenW, screenH, statusBarH, controller);
            holder[0] = card;
            root.addView(card, flp);
            setContentView(root);
        }
    }

    private View buildVerifyCardView(
            final Context ctx,
            String initialText,
            OcrRouter.Route usedRoute,
            final EncodedImage cachedImage,
            final OcrRouter.Config cfg,
            final int screenW,
            final int screenH,
            final int statusBarH,
            final FloatingController controller) {

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final String[] currentShortRef = {usedRoute.shortLabel};
        final String[] currentRouteKeyRef = {usedRoute.routeKey};
        final String[] lastStatusCopyRef = {""};
        final boolean[] isRetrying = {false};
        final boolean[] dismissed = {false};
        final AtomicReference<HttpURLConnection> retryConnRef = new AtomicReference<>();

        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setElevation(dp(ctx, 14));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#FFFFFF"));
        cardBg.setCornerRadius(dp(ctx, 14));
        cardBg.setStroke(dp(ctx, 1), Color.parseColor("#CBD5E1"));
        card.setBackground(cardBg);

        float r = dp(ctx, 14);

        // 1. 极简顶栏（左侧拖动区 + 右侧模型切换胶囊 + 关闭）
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 6), dp(ctx, 8));

        GradientDrawable headerBg = new GradientDrawable();
        headerBg.setColor(Color.parseColor("#FAFBFC"));
        headerBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        header.setBackground(headerBg);

        TextView tvDrag = new TextView(ctx);
        tvDrag.setText("⠿");
        tvDrag.setTextColor(Color.parseColor("#94A3B8"));
        tvDrag.setTextSize(15f);
        tvDrag.setPadding(0, 0, dp(ctx, 6), 0);
        header.addView(tvDrag);

        TextView tvHeaderLabel = UiKit.text(ctx, "识别结果", 13f, "#475569", true);
        tvHeaderLabel.setSingleLine(true);
        header.addView(tvHeaderLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView tvModelChip = new TextView(ctx);
        tvModelChip.setText(currentShortRef[0] + " ▾");
        tvModelChip.setTextColor(Color.parseColor("#1D4ED8"));
        tvModelChip.setTextSize(12f);
        tvModelChip.setTypeface(null, Typeface.BOLD);
        tvModelChip.setSingleLine(true);
        tvModelChip.setMaxWidth(dp(ctx, 155));
        tvModelChip.setEllipsize(TextUtils.TruncateAt.END);
        tvModelChip.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        tvModelChip.setBackground(UiKit.rounded(ctx, "#EFF6FF", 12, "#BFDBFE"));
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.rightMargin = dp(ctx, 2);
        header.addView(tvModelChip, chipLp);

        Runnable closeWindow = () -> {
            dismissed[0] = true;
            disconnectInBackground(retryConnRef.getAndSet(null));
            controller.dismiss();
        };

        TextView btnClose = new TextView(ctx);
        btnClose.setText("✕");
        btnClose.setTextColor(Color.parseColor("#94A3B8"));
        btnClose.setTextSize(15f);
        btnClose.setGravity(Gravity.CENTER);
        btnClose.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        btnClose.setOnClickListener(v -> closeWindow.run());
        header.addView(btnClose);

        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(UiKit.hairline(ctx, 0));

        // 2. 主体容器（底层：状态条 + 编辑区；顶层：右侧按厂家分组的模型下拉列表，支持鼠标滚轮）
        FrameLayout bodyFrame = new FrameLayout(ctx);

        LinearLayout editorCol = new LinearLayout(ctx);
        editorCol.setOrientation(LinearLayout.VERTICAL);

        // 2.1 极简状态条（仅重识中/失败时显示，成功后自动收起）
        final LinearLayout retryStatusBar = new LinearLayout(ctx);
        retryStatusBar.setOrientation(LinearLayout.HORIZONTAL);
        retryStatusBar.setGravity(Gravity.CENTER_VERTICAL);
        retryStatusBar.setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6));
        retryStatusBar.setVisibility(View.GONE);

        final TextView tvRetryStatus = new TextView(ctx);
        tvRetryStatus.setTextSize(12f);
        tvRetryStatus.setTextIsSelectable(true);
        retryStatusBar.addView(tvRetryStatus, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnCopyStatus = UiKit.pillButton(ctx, "复制", "#FFFFFF", "#334155", "#CBD5E1");
        btnCopyStatus.setTextSize(11f);
        btnCopyStatus.setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0);
        btnCopyStatus.setOnClickListener(v -> {
            String toCopy = lastStatusCopyRef[0];
            if (toCopy == null || toCopy.isEmpty()) {
                toCopy = tvRetryStatus.getText().toString();
            }
            copyText(ctx, toCopy, "已复制状态信息");
        });
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 24));
        csLp.leftMargin = dp(ctx, 6);
        csLp.rightMargin = dp(ctx, 4);
        retryStatusBar.addView(btnCopyStatus, csLp);

        TextView btnCloseStatus = new TextView(ctx);
        btnCloseStatus.setText("✕");
        btnCloseStatus.setTextColor(Color.parseColor("#94A3B8"));
        btnCloseStatus.setTextSize(13f);
        btnCloseStatus.setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
        btnCloseStatus.setOnClickListener(v -> retryStatusBar.setVisibility(View.GONE));
        retryStatusBar.addView(btnCloseStatus);

        editorCol.addView(retryStatusBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2.2 纯净无边框文本编辑区
        final EditText etResult = new EditText(ctx);
        etResult.setText(initialText);
        etResult.setTextColor(Color.parseColor("#0F172A"));
        etResult.setTextSize(15.5f);
        etResult.setLineSpacing(dp(ctx, 3), 1.2f);
        etResult.setGravity(Gravity.TOP | Gravity.START);
        etResult.setBackground(null);
        etResult.setVerticalScrollBarEnabled(true);
        etResult.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        editorCol.addView(etResult, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final ArrayList<String> selectedEnglishWords = new ArrayList<>();
        final HorizontalScrollView wordPickerScroll = new HorizontalScrollView(ctx);
        wordPickerScroll.setHorizontalScrollBarEnabled(false);
        wordPickerScroll.setVisibility(View.GONE);
        final LinearLayout wordPickerRow = new LinearLayout(ctx);
        wordPickerRow.setOrientation(LinearLayout.HORIZONTAL);
        wordPickerRow.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        wordPickerScroll.addView(wordPickerRow);
        editorCol.addView(wordPickerScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 40)));

        // 2.2b 翻译/讲解面板（默认隐藏，与编辑区互斥显示）
        final ScrollView explainScroll = new ScrollView(ctx);
        explainScroll.setVisibility(View.GONE);
        final LinearLayout explainContent = new LinearLayout(ctx);
        explainContent.setOrientation(LinearLayout.VERTICAL);
        final TextView tvExplain = new TextView(ctx);
        tvExplain.setTextColor(Color.parseColor("#0F172A"));
        tvExplain.setTextSize(14.5f);
        tvExplain.setLineSpacing(dp(ctx, 3), 1.15f);
        tvExplain.setTextIsSelectable(true);
        tvExplain.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        explainContent.addView(tvExplain, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final String[] lastExplainSourceRef = {""};
        final Button btnAddVocab = UiKit.pillButton(ctx, "+ 生词本", "#EFF6FF", "#1D4ED8", "#BFDBFE");
        btnAddVocab.setVisibility(View.GONE);
        btnAddVocab.setOnClickListener(v -> {
            VocabStore.VocabItem item = VocabStore.parseFromAiExplain(lastExplainSourceRef[0], tvExplain.getText().toString());
            if (item == null || item.word.isEmpty()) {
                Toast.makeText(ctx, "请先点选英文词汇再加入生词本", Toast.LENGTH_SHORT).show();
                return;
            }
            VocabStore.addOrUpdate(ctx, item.word, item.phonetic, item.meaning);
            Toast.makeText(ctx, "已加入生词本：" + item.word, Toast.LENGTH_SHORT).show();
        });
        explainContent.addView(btnAddVocab, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 32)));
        explainScroll.addView(explainContent);
        editorCol.addView(explainScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bodyFrame.addView(editorCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2.3 右侧悬浮分组模型列表（点击外部自动关闭，原生支持鼠标滚轮纵向滚动）
        final FrameLayout modelMenuOverlay = new FrameLayout(ctx);
        modelMenuOverlay.setBackgroundColor(Color.parseColor("#140F172A"));
        modelMenuOverlay.setVisibility(View.GONE);
        modelMenuOverlay.setClickable(true);

        final Runnable hideModelMenu = () -> {
            modelMenuOverlay.setVisibility(View.GONE);
            if (!isRetrying[0]) {
                tvModelChip.setText(currentShortRef[0] + " ▾");
            }
        };
        modelMenuOverlay.setOnClickListener(v -> hideModelMenu.run());
        // 吞掉鼠标滚轮/悬停事件，避免穿透到下层识别结果文本一起滚动
        modelMenuOverlay.setOnGenericMotionListener((v, ev) -> true);

        LinearLayout menuCard = new LinearLayout(ctx);
        menuCard.setOrientation(LinearLayout.VERTICAL);
        menuCard.setBackground(UiKit.rounded(ctx, "#FFFFFF", 12, "#CBD5E1"));
        menuCard.setElevation(dp(ctx, 10));
        menuCard.setClickable(true);

        ScrollView menuScroll = new ScrollView(ctx);
        menuScroll.setVerticalScrollBarEnabled(true);
        LinearLayout menuList = new LinearLayout(ctx);
        menuList.setOrientation(LinearLayout.VERTICAL);
        menuList.setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
        menuScroll.addView(menuList);
        menuCard.addView(menuScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(
                dp(ctx, 224), ViewGroup.LayoutParams.WRAP_CONTENT);
        menuLp.gravity = Gravity.TOP | Gravity.END;
        menuLp.topMargin = dp(ctx, 6);
        menuLp.rightMargin = dp(ctx, 8);
        menuLp.bottomMargin = dp(ctx, 8);
        modelMenuOverlay.addView(menuCard, menuLp);

        bodyFrame.addView(modelMenuOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        card.addView(bodyFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final java.util.function.IntConsumer[] explainModeHandler = new java.util.function.IntConsumer[1];
        HorizontalScrollView verifyTools = new HorizontalScrollView(ctx);
        verifyTools.setHorizontalScrollBarEnabled(false);
        LinearLayout verifyToolRow = new LinearLayout(ctx);
        verifyToolRow.setOrientation(LinearLayout.HORIZONTAL);
        verifyToolRow.setGravity(Gravity.CENTER_VERTICAL);
        verifyToolRow.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        Button btnOriginal = UiKit.pillButton(ctx, "🖼 原图", "#F1F5F9", "#334155", "#E2E8F0");
        btnOriginal.setOnClickListener(v -> {
            if (cachedImage == null || cachedImage.bytes == null) return;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(cachedImage.bytes, 0, cachedImage.bytes.length, opts);
            int sample = 1;
            while (opts.outWidth / sample > screenW * 2 || opts.outHeight / sample > screenH * 2) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            Bitmap previewBitmap = BitmapFactory.decodeByteArray(cachedImage.bytes, 0, cachedImage.bytes.length, opts);
            if (previewBitmap == null) {
                Toast.makeText(ctx, "原图预览加载失败", Toast.LENGTH_SHORT).show();
                return;
            }
            ImageView preview = new ImageView(ctx);
            preview.setImageBitmap(previewBitmap);
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            preview.setBackgroundColor(Color.BLACK);
            Dialog previewDialog = UiKit.createCleanDialog(ctx, preview, true, 0.3f);
            previewDialog.setOnDismissListener(d -> {
                if (!previewBitmap.isRecycled()) previewBitmap.recycle();
            });
            previewDialog.show();
            if (previewDialog.getWindow() != null) {
                previewDialog.getWindow().setLayout(Math.round(screenW * 0.94f), Math.round(screenH * 0.82f));
            }
        });
        verifyToolRow.addView(btnOriginal, toolButtonLp(ctx));

        Button btnMergeLines = UiKit.pillButton(ctx, "合并换行", "#F1F5F9", "#334155", "#E2E8F0");
        btnMergeLines.setOnClickListener(v -> {
            String text = etResult.getText().toString().replace("\r\n", "\n").replace('\r', '\n');
            etResult.setText(text.replaceAll("(?<!\\n)\\n(?!\\n)", " "));
            etResult.setSelection(etResult.length());
        });
        verifyToolRow.addView(btnMergeLines, toolButtonLp(ctx));

        Button btnSpeak = UiKit.pillButton(ctx, "🔊 朗读", "#F1F5F9", "#334155", "#E2E8F0");
        btnSpeak.setOnClickListener(v -> {
            int ss = Math.min(etResult.getSelectionStart(), etResult.getSelectionEnd());
            int se = Math.max(etResult.getSelectionStart(), etResult.getSelectionEnd());
            String text = !selectedEnglishWords.isEmpty()
                    ? android.text.TextUtils.join(" ", selectedEnglishWords)
                    : (ss >= 0 && se > ss ? etResult.getText().subSequence(ss, se).toString() : etResult.getText().toString());
            TtsHelper.speak(ctx, text);
        });
        verifyToolRow.addView(btnSpeak, toolButtonLp(ctx));

        Button btnTapWords = UiKit.pillButton(ctx, "点词", "#F1F5F9", "#334155", "#E2E8F0");
        btnTapWords.setOnClickListener(v -> {
            boolean show = wordPickerScroll.getVisibility() != View.VISIBLE;
            if (show) {
                selectedEnglishWords.clear();
                wordPickerRow.removeAllViews();
                Set<String> seen = new HashSet<>();
                String[] words = etResult.getText().toString().split("[^A-Za-z'-]+");
                int count = 0;
                for (String word : words) {
                    if (word.isEmpty() || !seen.add(word.toLowerCase(java.util.Locale.ROOT))) continue;
                    Button wordButton = UiKit.pillButton(ctx, word, "#F1F5F9", "#334155", "#E2E8F0");
                    wordButton.setOnClickListener(wordView -> {
                        if (selectedEnglishWords.contains(word)) {
                            selectedEnglishWords.remove(word);
                            wordButton.setBackground(UiKit.rounded(ctx, "#F1F5F9", 18, "#E2E8F0"));
                            wordButton.setTextColor(Color.parseColor("#334155"));
                        } else {
                            selectedEnglishWords.add(word);
                            wordButton.setBackground(UiKit.rounded(ctx, "#DBEAFE", 18, "#93C5FD"));
                            wordButton.setTextColor(Color.parseColor("#1D4ED8"));
                        }
                    });
                    wordPickerRow.addView(wordButton, toolButtonLp(ctx));
                    if (++count >= 40) break;
                }
                if (count == 0) {
                    TextView emptyWords = UiKit.text(ctx, "未找到英文词汇", 12f, UiKit.TEXT_SUB, false);
                    wordPickerRow.addView(emptyWords);
                }
            }
            wordPickerScroll.setVisibility(show ? View.VISIBLE : View.GONE);
            btnTapWords.setText(show ? "完成点词" : "点词");
        });
        verifyToolRow.addView(btnTapWords, toolButtonLp(ctx));

        Button btnVocabMode = UiKit.pillButton(ctx, "词汇/词根", "#ECFDF5", "#047857", "#A7F3D0");
        btnVocabMode.setOnClickListener(v -> {
            if (explainModeHandler[0] != null) explainModeHandler[0].accept(OcrRouter.EXPLAIN_EN_VOCAB);
        });
        verifyToolRow.addView(btnVocabMode, toolButtonLp(ctx));

        Button btnSentenceMode = UiKit.pillButton(ctx, "长难句", "#EFF6FF", "#1D4ED8", "#BFDBFE");
        btnSentenceMode.setOnClickListener(v -> {
            if (explainModeHandler[0] != null) explainModeHandler[0].accept(OcrRouter.EXPLAIN_EN_SENTENCE);
        });
        verifyToolRow.addView(btnSentenceMode, toolButtonLp(ctx));
        verifyTools.addView(verifyToolRow);
        card.addView(verifyTools, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 40)));

        // 按厂家分组构建纵向列表（已配置渠道在前，未配置渠道在后）
        final List<LinearLayout> allModelRows = new ArrayList<>();
        final List<TextView> allModelChecks = new ArrayList<>();
        final List<TextView> allModelNames = new ArrayList<>();
        final List<OcrRouter.Route> allModelRoutes = new ArrayList<>();
        final List<Boolean> allModelHasKey = new ArrayList<>();

        final Runnable refreshRowHighlights = () -> {
            for (int i = 0; i < allModelRows.size(); i++) {
                LinearLayout rowView = allModelRows.get(i);
                TextView tvName = allModelNames.get(i);
                TextView tvCheck = allModelChecks.get(i);
                OcrRouter.Route rInfo = allModelRoutes.get(i);
                boolean ready = allModelHasKey.get(i);
                boolean isCurrent = rInfo.routeKey.equalsIgnoreCase(currentRouteKeyRef[0]);
                if (isCurrent) {
                    rowView.setBackground(UiKit.rounded(ctx, "#EFF6FF", 8, "#BFDBFE"));
                    tvName.setTextColor(Color.parseColor("#1D4ED8"));
                    tvName.setTypeface(null, Typeface.BOLD);
                    tvCheck.setVisibility(View.VISIBLE);
                } else {
                    rowView.setBackground(null);
                    tvName.setTextColor(Color.parseColor(ready ? "#1E293B" : "#94A3B8"));
                    tvName.setTypeface(null, Typeface.NORMAL);
                    tvCheck.setVisibility(View.INVISIBLE);
                }
            }
        };

        boolean addedAnyGroup = false;
        for (int pass = 0; pass < 2; pass++) {
            boolean wantReady = (pass == 0);
            for (final ModelStore.ProviderConfig prov : cfg.providers) {
                final boolean hasKey = cfg.isProviderReady(prov);
                if (hasKey != wantReady) continue;
                List<OcrRouter.Route> pRoutes = OcrRouter.getRoutesForProvider(cfg, prov.id);
                if (pRoutes.isEmpty()) continue;

                if (addedAnyGroup) {
                    View sep = UiKit.hairline(ctx, 6);
                    LinearLayout.LayoutParams sepLp = (LinearLayout.LayoutParams) sep.getLayoutParams();
                    sepLp.topMargin = dp(ctx, 4);
                    sepLp.bottomMargin = dp(ctx, 4);
                    menuList.addView(sep);
                }
                addedAnyGroup = true;

                // 厂家分组头
                LinearLayout groupHeader = new LinearLayout(ctx);
                groupHeader.setOrientation(LinearLayout.HORIZONTAL);
                groupHeader.setGravity(Gravity.CENTER_VERTICAL);
                groupHeader.setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 3));

                View dot = new View(ctx);
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                String dotColor = ModelStore.PROVIDER_MODELSCOPE.equals(prov.id) ? "#2563EB"
                        : (ModelStore.PROVIDER_SILICONFLOW.equals(prov.id) ? "#0D9488"
                        : (ModelStore.PROVIDER_ZHIPU.equals(prov.id) ? "#4F46E5" : "#64748B"));
                dotBg.setColor(Color.parseColor(hasKey ? dotColor : "#CBD5E1"));
                dot.setBackground(dotBg);
                LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7));
                dotLp.rightMargin = dp(ctx, 6);
                groupHeader.addView(dot, dotLp);

                groupHeader.addView(UiKit.text(ctx, prov.name, 11f, hasKey ? "#475569" : "#94A3B8", true),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (!hasKey) {
                    groupHeader.addView(UiKit.text(ctx, "未配置", 10f, "#94A3B8", false));
                }
                menuList.addView(groupHeader);

                for (final OcrRouter.Route targetRoute : pRoutes) {
                    final LinearLayout itemRow = new LinearLayout(ctx);
                    itemRow.setOrientation(LinearLayout.HORIZONTAL);
                    itemRow.setGravity(Gravity.CENTER_VERTICAL);
                    itemRow.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7));

                    final TextView tvName = UiKit.text(ctx, targetRoute.shortLabel, 12.5f,
                            hasKey ? "#1E293B" : "#94A3B8", false);
                    tvName.setSingleLine(true);
                    tvName.setEllipsize(TextUtils.TruncateAt.END);
                    itemRow.addView(tvName, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    if (targetRoute.paid) {
                        TextView paidTag = UiKit.text(ctx, "付费", 9.5f, "#92400E", true);
                        paidTag.setPadding(dp(ctx, 5), dp(ctx, 1), dp(ctx, 5), dp(ctx, 1));
                        paidTag.setBackground(UiKit.rounded(ctx, "#FEF3C7", 6, null));
                        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        pLp.leftMargin = dp(ctx, 4);
                        itemRow.addView(paidTag, pLp);
                    }

                    final TextView tvCheck = UiKit.text(ctx, "✓", 13f, "#2563EB", true);
                    tvCheck.setPadding(dp(ctx, 6), 0, 0, 0);
                    itemRow.addView(tvCheck);

                    allModelRows.add(itemRow);
                    allModelNames.add(tvName);
                    allModelChecks.add(tvCheck);
                    allModelRoutes.add(targetRoute);
                    allModelHasKey.add(hasKey);

                    // 鼠标悬停高亮
                    itemRow.setOnHoverListener((v, event) -> {
                        boolean isCurrent = targetRoute.routeKey.equalsIgnoreCase(currentRouteKeyRef[0]);
                        if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !isCurrent) {
                            itemRow.setBackground(UiKit.rounded(ctx, "#F1F5F9", 8, null));
                        } else if (event.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT && !isCurrent) {
                            itemRow.setBackground(null);
                        }
                        return false;
                    });

                    itemRow.setOnClickListener(v -> {
                        if (!cfg.isProviderReady(prov)) {
                            Toast.makeText(ctx, "请先配置「" + targetRoute.providerName + "」API Key"
                                    + (ModelStore.PROVIDER_CUSTOM.equals(prov.id) ? " 与接口地址" : ""), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (isRetrying[0]) return;
                        isRetrying[0] = true;
                        modelMenuOverlay.setVisibility(View.GONE);
                        tvModelChip.setText("重识中 · " + targetRoute.shortLabel);
                        lastStatusCopyRef[0] = "";
                        retryStatusBar.setBackgroundColor(Color.parseColor("#EFF6FF"));
                        tvRetryStatus.setTextColor(Color.parseColor("#1D4ED8"));
                        tvRetryStatus.setText("正在使用 " + targetRoute.shortLabel + " 重新识别...");
                        btnCopyStatus.setVisibility(View.GONE);
                        retryStatusBar.setVisibility(View.VISIBLE);
                        new Thread(() -> {
                            try {
                                String raw = OcrRouter.callRoute(cachedImage, targetRoute, cfg, retryConnRef, () -> dismissed[0]);
                                String cleaned = OcrRouter.cleanOcrResult(raw);
                                if (cleaned.isEmpty()) throw new Exception("未提取到文字");
                                mainHandler.post(() -> {
                                    if (dismissed[0]) return;
                                    currentShortRef[0] = targetRoute.shortLabel;
                                    currentRouteKeyRef[0] = targetRoute.routeKey;
                                    refreshRowHighlights.run();
                                    etResult.setText(cleaned);
                                    tvModelChip.setText(currentShortRef[0] + " ▾");
                                    lastStatusCopyRef[0] = cleaned;
                                    retryStatusBar.setBackgroundColor(Color.parseColor("#ECFDF5"));
                                    tvRetryStatus.setTextColor(Color.parseColor("#047857"));
                                    tvRetryStatus.setText("已切换为 " + targetRoute.shortLabel + " 并自动复制");
                                    btnCopyStatus.setVisibility(View.GONE);
                                    retryStatusBar.setVisibility(View.VISIBLE);
                                    copyText(ctx, cleaned, null);
                                    isRetrying[0] = false;
                                    mainHandler.postDelayed(() -> {
                                        if (!dismissed[0] && !isRetrying[0]) {
                                            retryStatusBar.setVisibility(View.GONE);
                                        }
                                    }, 2000);
                                });
                            } catch (Throwable e) {
                                if (dismissed[0]) return;
                                final String errMsg = (e.getMessage() != null && !e.getMessage().trim().isEmpty())
                                        ? e.getMessage().trim()
                                        : e.getClass().getSimpleName();
                                mainHandler.post(() -> {
                                    if (dismissed[0]) return;
                                    tvModelChip.setText(currentShortRef[0] + " ▾");
                                    String fullErr = targetRoute.shortLabel + " 重识失败: " + errMsg;
                                    lastStatusCopyRef[0] = fullErr;
                                    retryStatusBar.setBackgroundColor(Color.parseColor("#FEF2F2"));
                                    tvRetryStatus.setTextColor(Color.parseColor("#B91C1C"));
                                    tvRetryStatus.setText(fullErr);
                                    btnCopyStatus.setVisibility(View.VISIBLE);
                                    retryStatusBar.setVisibility(View.VISIBLE);
                                    isRetrying[0] = false;
                                });
                            }
                        }).start();
                    });

                    menuList.addView(itemRow, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            }
        }
        refreshRowHighlights.run();

        tvModelChip.setOnClickListener(v -> {
            if (isRetrying[0]) return;
            boolean show = modelMenuOverlay.getVisibility() != View.VISIBLE;
            modelMenuOverlay.setVisibility(show ? View.VISIBLE : View.GONE);
            tvModelChip.setText(currentShortRef[0] + (show ? " ▴" : " ▾"));
        });

        card.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(etResult.getWindowToken(), 0);
                }
                etResult.clearFocus();
            }
            return false;
        });

        // 3. 轻量底部工具条（字数统计 + 统一风格胶囊操作 + 精致矢量缩放角标）
        card.addView(UiKit.hairline(ctx, 0));

        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(ctx, 12), dp(ctx, 7), dp(ctx, 4), dp(ctx, 7));

        GradientDrawable footerBg = new GradientDrawable();
        footerBg.setColor(Color.parseColor("#FAFBFC"));
        footerBg.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        footer.setBackground(footerBg);

        final TextView tvCount = UiKit.text(ctx, initialText.length() + " 字 · 已复制", 11.5f, "#94A3B8", false);
        tvCount.setSingleLine(true);
        footer.addView(tvCount, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        etResult.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                tvCount.setText((s == null ? 0 : s.length()) + " 字");
            }
        });

        final Button btnExplain = UiKit.pillButton(ctx, "译/释", "#ECFDF5", "#047857", "#A7F3D0");
        btnExplain.setTextSize(12f);
        btnExplain.setSingleLine(true);
        final boolean[] explainShowing = {false};
        final boolean[] explaining = {false};
        java.util.function.IntConsumer runExplainMode = mode -> {
            if (explaining[0]) return;
            int ss = Math.min(etResult.getSelectionStart(), etResult.getSelectionEnd());
            int se = Math.max(etResult.getSelectionStart(), etResult.getSelectionEnd());
            String full = etResult.getText().toString();
            final String src;
            if (!selectedEnglishWords.isEmpty()) {
                src = android.text.TextUtils.join(" ", selectedEnglishWords).trim();
            } else {
                src = (ss >= 0 && se > ss ? full.substring(ss, se) : full).trim();
            }
            if (src.isEmpty()) return;
            if (mode == OcrRouter.EXPLAIN_EN_VOCAB && src.length() > 80) {
                Toast.makeText(ctx, "请先点选或框选一个英文单词/短语，再使用「词汇/词根」", Toast.LENGTH_SHORT).show();
                return;
            }
            final OcrRouter.Route route = OcrRouter.findRouteByKey(currentRouteKeyRef[0], cfg);
            if (route == null) {
                Toast.makeText(ctx, "未找到当前模型", Toast.LENGTH_SHORT).show();
                return;
            }
            explaining[0] = true;
            lastExplainSourceRef[0] = src;
            explainShowing[0] = true;
            etResult.setVisibility(View.GONE);
            explainScroll.setVisibility(View.VISIBLE);
            tvExplain.setText("正在解析…");
            btnAddVocab.setVisibility(View.GONE);
            btnExplain.setText("返回原文");
            new Thread(() -> {
                String out;
                boolean ok = true;
                try {
                    out = OcrRouter.explainTextStream(src, mode, route, cfg, retryConnRef, () -> dismissed[0],
                            partial -> mainHandler.post(() -> {
                                if (!dismissed[0] && explaining[0]) tvExplain.setText(partial);
                            })).trim();
                    out = OcrRouter.stripExplainMarkdown(out);
                } catch (Exception e) {
                    ok = false;
                    out = "解析失败：" + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                }
                final String result = out;
                final boolean success = ok;
                mainHandler.post(() -> {
                    explaining[0] = false;
                    if (dismissed[0]) return;
                    if (!success) {
                        tvExplain.setText(result);
                        btnAddVocab.setVisibility(View.GONE);
                        Toast.makeText(ctx, result, Toast.LENGTH_LONG).show();
                        return;
                    }
                    tvExplain.setText(result);
                    boolean canSaveWord = mode == OcrRouter.EXPLAIN_EN_VOCAB
                            && VocabStore.containsEnglishWords(src);
                    btnAddVocab.setVisibility(canSaveWord ? View.VISIBLE : View.GONE);
                });
            }).start();
        };
        explainModeHandler[0] = runExplainMode;
        btnExplain.setOnClickListener(v -> {
            if (explainShowing[0] && !explaining[0]) {
                explainShowing[0] = false;
                explainScroll.setVisibility(View.GONE);
                etResult.setVisibility(View.VISIBLE);
                btnExplain.setText("译/释");
                return;
            }
            if (!explaining[0]) runExplainMode.accept(OcrRouter.EXPLAIN_GENERAL);
        });
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 32));
        exLp.rightMargin = dp(ctx, 6);
        footer.addView(btnExplain, exLp);

        Button btnAiStudio = UiKit.pillButton(ctx, "AI Studio", "#F1F5F9", "#334155", "#E2E8F0");
        btnAiStudio.setTextSize(12f);
        btnAiStudio.setSingleLine(true);
        btnAiStudio.setOnClickListener(v -> {
            String edited = etResult.getText().toString().trim();
            copyText(ctx, edited, "已复制，去 AI Studio 粘贴即可");
            Intent webIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(AI_STUDIO_URL));
            webIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(webIntent);
            closeWindow.run();
        });
        LinearLayout.LayoutParams aiLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 32));
        aiLp.rightMargin = dp(ctx, 6);
        footer.addView(btnAiStudio, aiLp);

        Button btnShare = UiKit.pillButton(ctx, "分享", "#F1F5F9", "#334155", "#E2E8F0");
        btnShare.setTextSize(12f);
        btnShare.setSingleLine(true);
        btnShare.setOnClickListener(v -> {
            String edited = etResult.getText().toString().trim();
            copyText(ctx, edited, null);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, edited);
            Intent chooser = Intent.createChooser(share, "分享题目");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(chooser);
            closeWindow.run();
        });
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 32));
        shLp.rightMargin = dp(ctx, 6);
        footer.addView(btnShare, shLp);

        Button btnCopyOnly = UiKit.pillButton(ctx, "复制", UiKit.BLUE, "#FFFFFF", null);
        btnCopyOnly.setTextSize(12f);
        btnCopyOnly.setSingleLine(true);
        btnCopyOnly.setOnClickListener(v -> {
            String edited = etResult.getText().toString().trim();
            copyText(ctx, edited, "已复制到剪贴板");
            closeWindow.run();
        });
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 32));
        cpLp.rightMargin = dp(ctx, 2);
        footer.addView(btnCopyOnly, cpLp);

        View resizeGrip = UiKit.createResizeGripView(ctx);
        footer.addView(resizeGrip, new LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 32)));

        card.addView(footer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶部拖动并记忆位置
        header.setOnTouchListener(new View.OnTouchListener() {
            private float startRawX, startRawY;
            private int startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startX = controller.getX();
                        startY = controller.getY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - startRawX);
                        int dy = Math.round(event.getRawY() - startRawY);
                        int minX = -controller.getWidth() / 3;
                        int maxX = screenW - dp(ctx, 80);
                        int minY = statusBarH;
                        int maxY = screenH - dp(ctx, 60);
                        controller.update(
                                clamp(startX + dx, minX, maxX),
                                clamp(startY + dy, minY, maxY),
                                controller.getWidth(),
                                controller.getHeight());
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        controller.saveBounds();
                        return true;
                    default:
                        return false;
                }
            }
        });

        // 右下角缩放并记忆尺寸
        resizeGrip.setOnTouchListener(new View.OnTouchListener() {
            private float startRawX, startRawY;
            private int startW, startH;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startW = controller.getWidth();
                        startH = controller.getHeight();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - startRawX);
                        int dy = Math.round(event.getRawY() - startRawY);
                        int nw = clamp(startW + dx, dp(ctx, 300), screenW - dp(ctx, 12));
                        int nh = clamp(startH + dy, dp(ctx, 220), screenH - statusBarH - dp(ctx, 16));
                        controller.update(controller.getX(), controller.getY(), nw, nh);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        controller.saveBounds();
                        return true;
                    default:
                        return false;
                }
            }
        });

        return card;
    }

    public static Button createActionButton(Context ctx, String text, String bgColor, String textColor) {
        return UiKit.button(ctx, text, bgColor, textColor);
    }

    private static LinearLayout.LayoutParams toolButtonLp(Context ctx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 32));
        lp.rightMargin = dp(ctx, 6);
        return lp;
    }

    private static void removeActiveOverlay() {
        if (activeOverlayView != null && activeOverlayWm != null) {
            try {
                activeOverlayWm.removeView(activeOverlayView);
            } catch (Exception ignored) {
            }
        }
        activeOverlayView = null;
        activeOverlayWm = null;
    }

    public static void installCrashHandler(Context ctx) {
        if (crashHandlerInstalled || ctx == null) return;
        crashHandlerInstalled = true;
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                String trace = Log.getStackTraceString(throwable);
                app.getSharedPreferences(PREFS, MODE_PRIVATE)
                        .edit()
                        .putString(KEY_LAST_CRASH, trace)
                        .commit();
            } catch (Throwable ignored) {
            }
            if (prev != null) prev.uncaughtException(thread, throwable);
        });
    }

    public static void showLastCrashIfAny(final Activity act) {
        if (act == null || act.isFinishing()) return;
        SharedPreferences sp = act.getSharedPreferences(PREFS, MODE_PRIVATE);
        String log = sp.getString(KEY_LAST_CRASH, "");
        if (log == null || log.trim().isEmpty()) return;
        sp.edit().remove(KEY_LAST_CRASH).apply();
        new AlertDialog.Builder(act)
                .setTitle("检测到上次运行异常日志")
                .setMessage(log)
                .setPositiveButton("复制日志", (d, w) -> copyText(act, log, "已复制异常日志"))
                .setNegativeButton("关闭", null)
                .show();
    }

    public static void copyText(Context ctx, String text, String toastMsg) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("ShuatiBuddy", text));
            }
        } catch (Throwable ignored) {
        }
        if (toastMsg != null && !toastMsg.isEmpty()) {
            Toast.makeText(ctx, toastMsg, Toast.LENGTH_SHORT).show();
        }
    }

    public static int dp(Context ctx, int value) {
        return UiKit.dp(ctx, value);
    }

    public static int clamp(int val, int min, int max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, val));
    }

    public static int getStatusBarHeight(Context ctx) {
        int resId = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resId > 0) {
            return ctx.getResources().getDimensionPixelSize(resId);
        }
        return dp(ctx, 28);
    }
}

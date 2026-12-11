package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    public static final String PREFS = "zhipu_ocr_prefs";
    public static final String KEY_ENABLE_ALT_A = "enable_alt_a_screenshot";
    public static final String KEY_ENABLE_PHRASE_DOCK = "enable_phrase_dock";
    public static final String EXTRA_LOCAL_IMAGE_PATH = "local_image_path";
    public static final String EXTRA_DIRECT_OCR = "direct_ocr";
    public static final String EXTRA_TRIGGER_AREA_SCREENSHOT = "trigger_area_screenshot";
    public static final String EXTRA_REOPEN_HISTORY = "reopen_ocr_history";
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
        // 0.5 来自悬浮球「🕘 上次识别」的快捷回看
        if (intent != null && intent.getBooleanExtra(EXTRA_REOPEN_HISTORY, false)) {
            OcrHistoryStore.Entry latest = OcrHistoryStore.getLatest();
            if (latest == null) {
                Toast.makeText(this, "暂无最近识别历史", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            OcrRouter.Config cfg0 = OcrRouter.loadConfig(this);
            OcrRouter.Route route = OcrRouter.findRouteByKey(latest.routeKey, cfg0);
            if (route == null) {
                List<OcrRouter.Route> cands = OcrRouter.buildCandidateRoutes(cfg0, true);
                if (!cands.isEmpty()) route = cands.get(0);
            }
            if (route == null) {
                List<OcrRouter.Route> all = OcrRouter.getAllConfiguredRoutes(cfg0);
                if (!all.isEmpty()) route = all.get(0);
            }
            showFloatingVerifyWindow(latest.text, route, null, cfg0);
            return;
        }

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
        // 0. 来自状态栏快捷磁贴（TileService）的一键区域截屏
        if (intent != null && intent.getBooleanExtra(EXTRA_TRIGGER_AREA_SCREENSHOT, false)) {
            final Context app = getApplicationContext();
            finish();
            overridePendingTransition(0, 0);
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> ShortcutAccessibilityService.triggerAreaScreenshotFromUi(app), 360L);
            return;
        }

        // 0.5 来自悬浮球「🕘 上次识别」的快捷回看
        if (intent != null && intent.getBooleanExtra(EXTRA_REOPEN_HISTORY, false)) {
            OcrHistoryStore.Entry latest = OcrHistoryStore.getLatest();
            if (latest == null) {
                Toast.makeText(this, "暂无最近识别历史", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            OcrRouter.Config cfg0 = OcrRouter.loadConfig(this);
            OcrRouter.Route route = OcrRouter.findRouteByKey(latest.routeKey, cfg0);
            if (route == null) {
                List<OcrRouter.Route> cands = OcrRouter.buildCandidateRoutes(cfg0, true);
                if (!cands.isEmpty()) route = cands.get(0);
            }
            if (route == null) {
                List<OcrRouter.Route> all = OcrRouter.getAllConfiguredRoutes(cfg0);
                if (!all.isEmpty()) route = all.get(0);
            }
            showFloatingVerifyWindow(latest.text, route, null, cfg0);
            return;
        }

        OcrRouter.Config cfg = OcrRouter.loadConfig(this);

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
        LinearLayout card = UiKit.createDialogCard(this, 290);
        card.setPadding(dp(this, 8), dp(this, 12), dp(this, 8), dp(this, 8));

        TextView tvHeader = UiKit.text(this, "选择处理方式", 14.5f, UiKit.textMain(this), true);
        tvHeader.setPadding(dp(this, 12), dp(this, 2), dp(this, 12), dp(this, 10));
        card.addView(tvHeader);

        final Dialog[] dlgRef = new Dialog[1];

        card.addView(buildChooserRow("T", UiKit.blueSoftBg(this), UiKit.blueText(this), "提取文字", "自动优选模型识别并复制", v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            if (!cfg.hasAnyConfiguredProvider()) {
                openConfigThenContinue(imageUri, null);
            } else {
                startOcr(imageUri, null, cfg);
            }
        }));
        card.addView(UiKit.hairline(this, 56));
        card.addView(buildChooserRow("✂", UiKit.isDark(this) ? "#2E1065" : "#F5F3FF", UiKit.isDark(this) ? "#C4B5FD" : "#6D28D9", "裁剪选区", "先框选题目区域再处理", v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            launchCropFromUri(imageUri);
        }));
        card.addView(UiKit.hairline(this, 56));
        card.addView(buildChooserRow("✎", UiKit.greenSoftBg(this), UiKit.greenText(this), "图片处理", "遮框 · 涂鸦 · 荧光 · 印章", v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            Intent redactIntent = new Intent(this, RedactActivity.class);
            redactIntent.setData(imageUri);
            redactIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(redactIntent);
            finish();
        }));

        card.addView(UiKit.hairline(this, 0));
        TextView btnCancel = UiKit.text(this, "取消", 14f, UiKit.textSub(this), false);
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
        mid.addView(UiKit.text(this, title, 14.5f, UiKit.textMain(this), true));
        mid.addView(UiKit.text(this, sub, 11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 1));
        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.addView(UiKit.text(this, "›", 18f, UiKit.textMuted(this), false));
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

                OcrHistoryStore.record(finalResult, finalRoute.shortLabel, finalRoute.routeKey);
                PhraseDockManager.refreshHistoryShortcut();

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
        LinearLayout card = UiKit.createDialogCard(this, 300);

        TextView tvTitle = UiKit.text(this, title, 15f, UiKit.redText(this), true);
        card.addView(tvTitle);

        ScrollView sv = new ScrollView(this);
        TextView tv = UiKit.text(this, errorText, 13f, UiKit.textBody(this), false);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(this, 10), dp(this, 8), dp(this, 10), dp(this, 8));
        sv.addView(tv);
        sv.setBackground(UiKit.rounded(this, UiKit.redSoftBg(this), 10, UiKit.redSoftStroke(this)));
        LinearLayout.LayoutParams svLp = UiKit.matchWrap(this, 10);
        svLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        card.addView(sv, svLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        final Dialog[] dlgRef = new Dialog[1];

        Button btnCopy = UiKit.pillButton(this, "复制信息", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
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
            final Context appCtx = UiKit.themedOverlayContext(this);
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

            Context themedCtx = UiKit.themedOverlayContext(this);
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
        final String[] currentShortRef = {usedRoute != null ? usedRoute.shortLabel : "选模型"};
        final String[] currentRouteKeyRef = {usedRoute != null ? usedRoute.routeKey : ""};
        final int[] currentRoleRef = {OcrRouter.loadExplainRole(ctx)};
        final AiTargetStore.Target[] currentAiTargetRef = {AiTargetStore.load(ctx)};
        final String[] lastStatusCopyRef = {""};
        final boolean[] isRetrying = {false};
        final boolean[] dismissed = {false};
        final AtomicReference<HttpURLConnection> retryConnRef = new AtomicReference<>();
        final Bitmap[] previewBmpRef = {null};
        final boolean[] explainShowing = {false};
        final boolean[] explaining = {false};
        final boolean[] tapWordMode = {false};
        final String[] lastExplainSourceRef = {""};
        final String[] lastExplainResultRef = {""};
        final LinkedHashSet<Integer> selectedTokenIndices = new LinkedHashSet<>();
        final List<String> tapTokens = new ArrayList<>();

        final boolean dark = UiKit.isDark(ctx);

        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setElevation(dp(ctx, 14));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor(UiKit.bgCard(ctx)));
        cardBg.setCornerRadius(dp(ctx, 14));
        cardBg.setStroke(dp(ctx, 1), Color.parseColor(UiKit.border(ctx)));
        card.setBackground(cardBg);

        float r = dp(ctx, 14);

        // 1. 极简顶栏（充裕拖动区 + 右侧模型切换胶囊 + 关闭）
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(ctx, 12), dp(ctx, 7), dp(ctx, 6), dp(ctx, 7));

        GradientDrawable headerBg = new GradientDrawable();
        headerBg.setColor(Color.parseColor(UiKit.bgHeader(ctx)));
        headerBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        header.setBackground(headerBg);

        TextView tvDrag = new TextView(ctx);
        tvDrag.setText("⠿");
        tvDrag.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
        tvDrag.setTextSize(15f);
        tvDrag.setPadding(0, 0, dp(ctx, 6), 0);
        header.addView(tvDrag);

        TextView tvHeaderLabel = UiKit.text(ctx, "识别结果", 13f, UiKit.textSub(ctx), true);
        tvHeaderLabel.setSingleLine(true);
        header.addView(tvHeaderLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView tvModelChip = new TextView(ctx);
        tvModelChip.setText(currentShortRef[0] + " ▾");
        tvModelChip.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
        tvModelChip.setTextSize(12f);
        tvModelChip.setTypeface(null, Typeface.BOLD);
        tvModelChip.setSingleLine(true);
        tvModelChip.setMaxWidth(dp(ctx, 155));
        tvModelChip.setEllipsize(TextUtils.TruncateAt.END);
        tvModelChip.setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4));
        tvModelChip.setBackground(UiKit.rounded(ctx, UiKit.blueSoftBg(ctx), 12, UiKit.blueSoftStroke(ctx)));
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.rightMargin = dp(ctx, 2);
        header.addView(tvModelChip, chipLp);

        Runnable closeWindow = () -> {
            dismissed[0] = true;
            TtsHelper.stop();
            disconnectInBackground(retryConnRef.getAndSet(null));
            if (previewBmpRef[0] != null && !previewBmpRef[0].isRecycled()) {
                previewBmpRef[0].recycle();
                previewBmpRef[0] = null;
            }
            controller.dismiss();
        };

        TextView btnClose = new TextView(ctx);
        btnClose.setText("✕");
        btnClose.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
        btnClose.setTextSize(15f);
        btnClose.setGravity(Gravity.CENTER);
        btnClose.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        btnClose.setOnClickListener(v -> closeWindow.run());
        header.addView(btnClose);

        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(UiKit.hairline(ctx, 0));

        // 1.5 横滑快捷辅助条（常驻：原图对照 / 合并换行 / 朗读 / 历史 / AI角色；含英文时自动附带英语精学按钮）
        final HorizontalScrollView subToolbarScroll = new HorizontalScrollView(ctx);
        subToolbarScroll.setHorizontalScrollBarEnabled(false);
        subToolbarScroll.setBackgroundColor(Color.parseColor(UiKit.bgSurface(ctx)));
        LinearLayout subToolbar = new LinearLayout(ctx);
        subToolbar.setOrientation(LinearLayout.HORIZONTAL);
        subToolbar.setGravity(Gravity.CENTER_VERTICAL);
        subToolbar.setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5));

        final Button btnOrigImg = UiKit.pillButton(ctx, "🖼 原图", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnOrigImg.setTextSize(11.5f);
        LinearLayout.LayoutParams oiLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26));
        oiLp.rightMargin = dp(ctx, 6);
        subToolbar.addView(btnOrigImg, oiLp);

        final Button btnMergeLines = UiKit.pillButton(ctx, "¶ 合并换行", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnMergeLines.setTextSize(11.5f);
        LinearLayout.LayoutParams mlLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26));
        mlLp.rightMargin = dp(ctx, 6);
        subToolbar.addView(btnMergeLines, mlLp);

        final Button btnSpeak = UiKit.pillButton(ctx, "🔊 朗读", UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        btnSpeak.setTextSize(11.5f);
        LinearLayout.LayoutParams spkLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26));
        spkLp.rightMargin = dp(ctx, 6);
        subToolbar.addView(btnSpeak, spkLp);

        final Button btnHistory = UiKit.pillButton(ctx, "🕘 历史(" + OcrHistoryStore.count() + ")",
                UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnHistory.setTextSize(11.5f);
        LinearLayout.LayoutParams hiLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26));
        hiLp.rightMargin = dp(ctx, 6);
        subToolbar.addView(btnHistory, hiLp);

        final Button btnRoleChip = UiKit.pillButton(ctx, "🎭 " + OcrRouter.getExplainRoleShort(currentRoleRef[0]) + " ▾",
                UiKit.greenSoftBg(ctx), UiKit.greenText(ctx), UiKit.greenSoftStroke(ctx));
        btnRoleChip.setTextSize(11.5f);
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26));
        rcLp.rightMargin = dp(ctx, 6);
        subToolbar.addView(btnRoleChip, rcLp);

        final LinearLayout englishGroup = new LinearLayout(ctx);
        englishGroup.setOrientation(LinearLayout.HORIZONTAL);
        englishGroup.setGravity(Gravity.CENTER_VERTICAL);

        View enSep = new View(ctx);
        enSep.setBackgroundColor(Color.parseColor(UiKit.border(ctx)));
        LinearLayout.LayoutParams esLp = new LinearLayout.LayoutParams(Math.max(1, dp(ctx, 1)), dp(ctx, 16));
        esLp.rightMargin = dp(ctx, 6);
        englishGroup.addView(enSep, esLp);

        final Button btnTapWord = UiKit.pillButton(ctx, "👆 点词", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnTapWord.setTextSize(11.5f);
        LinearLayout.LayoutParams twLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26));
        twLp.rightMargin = dp(ctx, 6);
        englishGroup.addView(btnTapWord, twLp);

        final Button btnVocabRoot = UiKit.pillButton(ctx, "词汇/词根", UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        btnVocabRoot.setTextSize(11.5f);
        LinearLayout.LayoutParams vrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26));
        vrLp.rightMargin = dp(ctx, 6);
        englishGroup.addView(btnVocabRoot, vrLp);

        final Button btnLongSent = UiKit.pillButton(ctx, "长难句拆解",
                dark ? "#2E1065" : "#F5F3FF", dark ? "#C4B5FD" : "#6D28D9", dark ? "#5B21B6" : "#DDD6FE");
        btnLongSent.setTextSize(11.5f);
        LinearLayout.LayoutParams lsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26));
        lsLp.rightMargin = dp(ctx, 6);
        englishGroup.addView(btnLongSent, lsLp);

        final Button btnAddVocab = UiKit.pillButton(ctx, "+ 生词本", UiKit.amberSoftBg(ctx), UiKit.amberText(ctx), UiKit.amberSoftStroke(ctx));
        btnAddVocab.setTextSize(11.5f);
        englishGroup.addView(btnAddVocab, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26)));

        boolean hasEnInit = TtsHelper.containsEnglishWord(initialText);
        englishGroup.setVisibility(hasEnInit ? View.VISIBLE : View.GONE);
        subToolbar.addView(englishGroup);

        subToolbarScroll.addView(subToolbar);
        card.addView(subToolbarScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(UiKit.hairline(ctx, 0));

        // 2. 主体容器（底层：原图对照区 + 状态条 + 编辑区/点词区/流式解析区；顶层：右侧模型列表）
        FrameLayout bodyFrame = new FrameLayout(ctx);

        LinearLayout editorCol = new LinearLayout(ctx);
        editorCol.setOrientation(LinearLayout.VERTICAL);

        // 2.0 原图对照预览区（默认隐藏，点击顶栏「🖼原图」展开上下分屏对照）
        final FrameLayout origPreviewWrap = new FrameLayout(ctx);
        origPreviewWrap.setBackgroundColor(Color.parseColor(dark ? "#090E1A" : "#F1F5F9"));
        origPreviewWrap.setVisibility(View.GONE);
        final ImageView ivOrigPreview = new ImageView(ctx);
        ivOrigPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ivOrigPreview.setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
        origPreviewWrap.addView(ivOrigPreview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView tvPreviewHint = UiKit.text(ctx, "原图对照（点击收起）", 10.5f, "#FFFFFF", false);
        tvPreviewHint.setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2));
        tvPreviewHint.setBackground(UiKit.rounded(ctx, "#990F172A", 8, null));
        FrameLayout.LayoutParams phLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        phLp.gravity = Gravity.TOP | Gravity.END;
        phLp.topMargin = dp(ctx, 6);
        phLp.rightMargin = dp(ctx, 8);
        origPreviewWrap.addView(tvPreviewHint, phLp);

        final View origPreviewDivider = UiKit.hairline(ctx, 0);
        origPreviewDivider.setVisibility(View.GONE);
        editorCol.addView(origPreviewWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.72f));
        editorCol.addView(origPreviewDivider);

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

        final Button btnCopyStatus = UiKit.pillButton(ctx, "复制", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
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
        btnCloseStatus.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
        btnCloseStatus.setTextSize(13f);
        btnCloseStatus.setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
        btnCloseStatus.setOnClickListener(v -> retryStatusBar.setVisibility(View.GONE));
        retryStatusBar.addView(btnCloseStatus);

        editorCol.addView(retryStatusBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2.2 纯净无边框文本编辑区
        final EditText etResult = new EditText(ctx);
        etResult.setText(initialText);
        etResult.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
        etResult.setTextSize(15.5f);
        etResult.setLineSpacing(dp(ctx, 3), 1.2f);
        etResult.setGravity(Gravity.TOP | Gravity.START);
        etResult.setBackground(null);
        etResult.setVerticalScrollBarEnabled(true);
        etResult.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        editorCol.addView(etResult, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 2.2a 英文分词点选区（默认隐藏，点击「👆 点词」切换）
        final ScrollView tapWordScroll = new ScrollView(ctx);
        tapWordScroll.setVisibility(View.GONE);
        final LinearLayout tapWordWrap = new LinearLayout(ctx);
        tapWordWrap.setOrientation(LinearLayout.VERTICAL);
        tapWordWrap.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 10));

        LinearLayout tapHintRow = new LinearLayout(ctx);
        tapHintRow.setOrientation(LinearLayout.HORIZONTAL);
        tapHintRow.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tvTapSelected = UiKit.text(ctx, "轻点英文词块选取（支持连点多个词）", 11.5f, UiKit.textSub(ctx), false);
        tvTapSelected.setSingleLine(true);
        tvTapSelected.setEllipsize(TextUtils.TruncateAt.END);
        tapHintRow.addView(tvTapSelected, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView btnClearTap = UiKit.text(ctx, "清空", 11.5f, UiKit.blueText(ctx), true);
        btnClearTap.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
        tapHintRow.addView(btnClearTap);
        tapWordWrap.addView(tapHintRow, UiKit.matchWrap(ctx, 0));

        final WordFlowLayout wordFlow = new WordFlowLayout(ctx, dp(ctx, 6), dp(ctx, 6));
        tapWordWrap.addView(wordFlow, UiKit.matchWrap(ctx, 8));
        tapWordScroll.addView(tapWordWrap);
        editorCol.addView(tapWordScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 2.2b 翻译/词根/长难句 流式讲解面板（默认隐藏，与编辑区互斥显示）
        final LinearLayout explainPanel = new LinearLayout(ctx);
        explainPanel.setOrientation(LinearLayout.VERTICAL);
        explainPanel.setVisibility(View.GONE);

        LinearLayout explainTopBar = new LinearLayout(ctx);
        explainTopBar.setOrientation(LinearLayout.HORIZONTAL);
        explainTopBar.setGravity(Gravity.CENTER_VERTICAL);
        explainTopBar.setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));
        explainTopBar.setBackgroundColor(Color.parseColor(UiKit.bgSurface(ctx)));

        final TextView tvExplainMode = UiKit.text(ctx, "AI 讲解", 12f, UiKit.greenText(ctx), true);
        explainTopBar.addView(tvExplainMode, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnExplainRoleSwitch = UiKit.pillButton(ctx, "🎭 " + OcrRouter.getExplainRoleShort(currentRoleRef[0]) + " ▾",
                UiKit.greenSoftBg(ctx), UiKit.greenText(ctx), UiKit.greenSoftStroke(ctx));
        btnExplainRoleSwitch.setTextSize(11f);
        LinearLayout.LayoutParams erLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 25));
        erLp.rightMargin = dp(ctx, 6);
        explainTopBar.addView(btnExplainRoleSwitch, erLp);

        Button btnSaveExplainVocab = UiKit.pillButton(ctx, "+ 生词本", UiKit.amberSoftBg(ctx), UiKit.amberText(ctx), UiKit.amberSoftStroke(ctx));
        btnSaveExplainVocab.setTextSize(11f);
        LinearLayout.LayoutParams sevLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 25));
        sevLp.rightMargin = dp(ctx, 6);
        explainTopBar.addView(btnSaveExplainVocab, sevLp);

        Button btnCopyExplain = UiKit.pillButton(ctx, "复制解析", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnCopyExplain.setTextSize(11f);
        explainTopBar.addView(btnCopyExplain, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 25)));
        explainPanel.addView(explainTopBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        explainPanel.addView(UiKit.hairline(ctx, 0));

        final ScrollView explainScroll = new ScrollView(ctx);
        final TextView tvExplain = new TextView(ctx);
        tvExplain.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
        tvExplain.setTextSize(14.5f);
        tvExplain.setLineSpacing(dp(ctx, 3), 1.18f);
        tvExplain.setTextIsSelectable(true);
        tvExplain.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 14));
        explainScroll.addView(tvExplain);
        explainPanel.addView(explainScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        editorCol.addView(explainPanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bodyFrame.addView(editorCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2.3 右侧悬浮分组模型列表（点击外部自动关闭，原生支持鼠标滚轮纵向滚动）
        final FrameLayout modelMenuOverlay = new FrameLayout(ctx);
        modelMenuOverlay.setBackgroundColor(Color.parseColor(dark ? "#55000000" : "#140F172A"));
        modelMenuOverlay.setVisibility(View.GONE);
        modelMenuOverlay.setClickable(true);

        final Runnable hideModelMenu = () -> {
            modelMenuOverlay.setVisibility(View.GONE);
            if (!isRetrying[0]) {
                tvModelChip.setText(currentShortRef[0] + " ▾");
            }
        };
        modelMenuOverlay.setOnClickListener(v -> hideModelMenu.run());
        modelMenuOverlay.setOnGenericMotionListener((v, ev) -> true);

        LinearLayout menuCard = new LinearLayout(ctx);
        menuCard.setOrientation(LinearLayout.VERTICAL);
        menuCard.setBackground(UiKit.rounded(ctx, UiKit.bgCard(ctx), 12, UiKit.border(ctx)));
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

        // 2.4 通用弹出浮层容器（承载：最近识别历史 / AI 角色选择 / 快捷 AI 目标切换）
        final FrameLayout popupOverlay = new FrameLayout(ctx);
        popupOverlay.setBackgroundColor(Color.parseColor(dark ? "#66000000" : "#1C0F172A"));
        popupOverlay.setVisibility(View.GONE);
        popupOverlay.setClickable(true);
        popupOverlay.setOnClickListener(v -> popupOverlay.setVisibility(View.GONE));
        popupOverlay.setOnGenericMotionListener((v, ev) -> true);

        final LinearLayout popupCard = new LinearLayout(ctx);
        popupCard.setOrientation(LinearLayout.VERTICAL);
        popupCard.setBackground(UiKit.rounded(ctx, UiKit.bgCard(ctx), 12, UiKit.border(ctx)));
        popupCard.setElevation(dp(ctx, 12));
        popupCard.setClickable(true);
        popupCard.setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10));

        final ScrollView popupScroll = new ScrollView(ctx);
        popupScroll.setVerticalScrollBarEnabled(true);
        final LinearLayout popupList = new LinearLayout(ctx);
        popupList.setOrientation(LinearLayout.VERTICAL);
        popupScroll.addView(popupList);
        popupCard.addView(popupScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams popLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        popLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        popLp.leftMargin = dp(ctx, 10);
        popLp.rightMargin = dp(ctx, 10);
        popLp.topMargin = dp(ctx, 8);
        popLp.bottomMargin = dp(ctx, 10);
        popupOverlay.addView(popupCard, popLp);

        bodyFrame.addView(popupOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        card.addView(bodyFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 辅助方法：获取当前目标选区文本（优先点词选中 → EditText 选中 → 全文）
        final java.util.function.Supplier<String> getSelectedOrAll = () -> {
            if (tapWordMode[0] && !selectedTokenIndices.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (Integer idx : selectedTokenIndices) {
                    if (idx >= 0 && idx < tapTokens.size()) {
                        if (sb.length() > 0) sb.append(' ');
                        sb.append(tapTokens.get(idx));
                    }
                }
                String res = sb.toString().trim();
                if (!res.isEmpty()) return res;
            }
            int ss = Math.min(etResult.getSelectionStart(), etResult.getSelectionEnd());
            int se = Math.max(etResult.getSelectionStart(), etResult.getSelectionEnd());
            String full = etResult.getText().toString();
            if (ss >= 0 && se > ss && se <= full.length()) {
                String sel = full.substring(ss, se).trim();
                if (!sel.isEmpty()) return sel;
            }
            return full.trim();
        };

        final Runnable updateTapSelectedSummary = () -> {
            if (selectedTokenIndices.isEmpty()) {
                tvTapSelected.setText("轻点英文词块选取（支持连点多个词）");
                tvTapSelected.setTextColor(Color.parseColor(UiKit.textSub(ctx)));
            } else {
                tvTapSelected.setText("已选：" + getSelectedOrAll.get());
                tvTapSelected.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
            }
        };

        final Runnable rebuildTapWordChips = () -> {
            wordFlow.removeAllViews();
            tapTokens.clear();
            selectedTokenIndices.clear();
            String text = etResult.getText().toString();
            Matcher m = Pattern.compile("[A-Za-z]+(?:['’\\-][A-Za-z]+)*|[\\u4E00-\\u9FFF]+|\\d+(?:\\.\\d+)?").matcher(text);
            while (m.find()) {
                final int tokenIdx = tapTokens.size();
                final String tok = m.group();
                tapTokens.add(tok);
                final TextView chip = new TextView(ctx);
                chip.setText(tok);
                chip.setTextSize(14f);
                chip.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
                chip.setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5));
                chip.setBackground(UiKit.rounded(ctx, UiKit.bgSurface(ctx), 8, UiKit.border(ctx)));
                chip.setOnClickListener(v -> {
                    if (selectedTokenIndices.contains(tokenIdx)) {
                        selectedTokenIndices.remove(tokenIdx);
                        chip.setBackground(UiKit.rounded(ctx, UiKit.bgSurface(ctx), 8, UiKit.border(ctx)));
                        chip.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
                    } else {
                        selectedTokenIndices.add(tokenIdx);
                        chip.setBackground(UiKit.rounded(ctx, UiKit.BLUE, 8, null));
                        chip.setTextColor(Color.WHITE);
                    }
                    updateTapSelectedSummary.run();
                });
                wordFlow.addView(chip);
                if (tapTokens.size() >= 220) break;
            }
            updateTapSelectedSummary.run();
        };

        btnClearTap.setOnClickListener(v -> rebuildTapWordChips.run());

        // 原图对照开关
        final Runnable toggleOrigPreview = () -> {
            boolean showing = origPreviewWrap.getVisibility() == View.VISIBLE;
            if (showing) {
                origPreviewWrap.setVisibility(View.GONE);
                origPreviewDivider.setVisibility(View.GONE);
                btnOrigImg.setBackground(UiKit.rounded(ctx, UiKit.bgCard(ctx), 18, UiKit.border(ctx)));
                btnOrigImg.setTextColor(Color.parseColor(UiKit.textBody(ctx)));
            } else {
                if (cachedImage == null || cachedImage.bytes == null || cachedImage.bytes.length == 0) {
                    Toast.makeText(ctx, "暂无原图缓存", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (previewBmpRef[0] == null || previewBmpRef[0].isRecycled()) {
                    try {
                        previewBmpRef[0] = BitmapFactory.decodeByteArray(cachedImage.bytes, 0, cachedImage.bytes.length);
                    } catch (Throwable ignored) {
                    }
                }
                if (previewBmpRef[0] == null) {
                    Toast.makeText(ctx, "原图解码失败", Toast.LENGTH_SHORT).show();
                    return;
                }
                ivOrigPreview.setImageBitmap(previewBmpRef[0]);
                origPreviewWrap.setVisibility(View.VISIBLE);
                origPreviewDivider.setVisibility(View.VISIBLE);
                btnOrigImg.setBackground(UiKit.rounded(ctx, UiKit.blueSoftBg(ctx), 18, UiKit.blueSoftStroke(ctx)));
                btnOrigImg.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
            }
        };
        btnOrigImg.setOnClickListener(v -> toggleOrigPreview.run());
        origPreviewWrap.setOnClickListener(v -> toggleOrigPreview.run());

        // 合并多余换行
        btnMergeLines.setOnClickListener(v -> {
            String merged = OcrRouter.mergeLineBreaks(etResult.getText().toString());
            etResult.setText(merged);
            etResult.setSelection(merged.length());
            if (tapWordMode[0]) rebuildTapWordChips.run();
            OcrHistoryStore.updateLatest(merged, currentShortRef[0], currentRouteKeyRef[0]);
            copyText(ctx, merged, "已合并多余换行并复制");
        });

        // 原生 TTS 朗读
        btnSpeak.setOnClickListener(v -> {
            if (TtsHelper.isSpeaking()) {
                TtsHelper.stop();
                Toast.makeText(ctx, "已停止朗读", Toast.LENGTH_SHORT).show();
                return;
            }
            String toRead = explainShowing[0]
                    ? (lastExplainSourceRef[0].isEmpty() ? etResult.getText().toString().trim() : lastExplainSourceRef[0])
                    : getSelectedOrAll.get();
            if (toRead.isEmpty()) {
                Toast.makeText(ctx, "没有可朗读的内容", Toast.LENGTH_SHORT).show();
                return;
            }
            TtsHelper.speak(ctx, toRead);
        });

        // 存入生词本操作
        final Runnable saveCurrentToVocab = () -> {
            String word = explainShowing[0] ? lastExplainSourceRef[0] : getSelectedOrAll.get();
            if (word == null) word = "";
            word = word.trim();
            if (word.isEmpty()) {
                Toast.makeText(ctx, "请先点选或选中要收藏的英文单词/短语", Toast.LENGTH_SHORT).show();
                return;
            }
            if (word.length() > 80) {
                Toast.makeText(ctx, "选中内容过长，请先点击「👆 点词」选取具体单词或短语", Toast.LENGTH_LONG).show();
                return;
            }
            String explainForWord = word.equalsIgnoreCase(lastExplainSourceRef[0]) ? lastExplainResultRef[0] : "";
            String[] meta = VocabStore.parseWordMetaFromExplain(word, explainForWord);
            boolean isNew = VocabStore.upsert(ctx, word, meta[0], meta[1]);
            Toast.makeText(ctx,
                    (isNew ? "⭐ 已加入生词本：" : "⭐ 已更新生词本：") + word
                            + (meta[1].isEmpty() ? "（点词汇/词根可自动补全释义）" : ""),
                    Toast.LENGTH_SHORT).show();
        };
        btnAddVocab.setOnClickListener(v -> saveCurrentToVocab.run());
        btnSaveExplainVocab.setOnClickListener(v -> saveCurrentToVocab.run());
        btnCopyExplain.setOnClickListener(v -> {
            String txt = tvExplain.getText().toString().trim();
            if (!txt.isEmpty()) copyText(ctx, txt, "已复制解析内容");
        });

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
                    rowView.setBackground(UiKit.rounded(ctx, UiKit.blueSoftBg(ctx), 8, UiKit.blueSoftStroke(ctx)));
                    tvName.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
                    tvName.setTypeface(null, Typeface.BOLD);
                    tvCheck.setVisibility(View.VISIBLE);
                } else {
                    rowView.setBackground(null);
                    tvName.setTextColor(Color.parseColor(ready ? UiKit.textMain(ctx) : UiKit.textMuted(ctx)));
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
                dotBg.setColor(Color.parseColor(hasKey ? dotColor : UiKit.border(ctx)));
                dot.setBackground(dotBg);
                LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7));
                dotLp.rightMargin = dp(ctx, 6);
                groupHeader.addView(dot, dotLp);

                groupHeader.addView(UiKit.text(ctx, prov.name, 11f, hasKey ? UiKit.textSub(ctx) : UiKit.textMuted(ctx), true),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (!hasKey) {
                    groupHeader.addView(UiKit.text(ctx, "未配置", 10f, UiKit.textMuted(ctx), false));
                }
                menuList.addView(groupHeader);

                for (final OcrRouter.Route targetRoute : pRoutes) {
                    final LinearLayout itemRow = new LinearLayout(ctx);
                    itemRow.setOrientation(LinearLayout.HORIZONTAL);
                    itemRow.setGravity(Gravity.CENTER_VERTICAL);
                    itemRow.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7));

                    final TextView tvName = UiKit.text(ctx, targetRoute.shortLabel, 12.5f,
                            hasKey ? UiKit.textMain(ctx) : UiKit.textMuted(ctx), false);
                    tvName.setSingleLine(true);
                    tvName.setEllipsize(TextUtils.TruncateAt.END);
                    itemRow.addView(tvName, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    if (targetRoute.paid) {
                        TextView paidTag = UiKit.text(ctx, "付费", 9.5f, UiKit.amberText(ctx), true);
                        paidTag.setPadding(dp(ctx, 5), dp(ctx, 1), dp(ctx, 5), dp(ctx, 1));
                        paidTag.setBackground(UiKit.rounded(ctx, UiKit.amberSoftBg(ctx), 6, null));
                        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        pLp.leftMargin = dp(ctx, 4);
                        itemRow.addView(paidTag, pLp);
                    }

                    final TextView tvCheck = UiKit.text(ctx, "✓", 13f, UiKit.blueText(ctx), true);
                    tvCheck.setPadding(dp(ctx, 6), 0, 0, 0);
                    itemRow.addView(tvCheck);

                    allModelRows.add(itemRow);
                    allModelNames.add(tvName);
                    allModelChecks.add(tvCheck);
                    allModelRoutes.add(targetRoute);
                    allModelHasKey.add(hasKey);

                    itemRow.setOnHoverListener((v, event) -> {
                        boolean isCurrent = targetRoute.routeKey.equalsIgnoreCase(currentRouteKeyRef[0]);
                        if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !isCurrent) {
                            itemRow.setBackground(UiKit.rounded(ctx, UiKit.bgSubtle(ctx), 8, null));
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
                        if (cachedImage == null) {
                            currentShortRef[0] = targetRoute.shortLabel;
                            currentRouteKeyRef[0] = targetRoute.routeKey;
                            refreshRowHighlights.run();
                            tvModelChip.setText(currentShortRef[0] + " ▾");
                            modelMenuOverlay.setVisibility(View.GONE);
                            Toast.makeText(ctx, "已切换讲解模型为 " + targetRoute.shortLabel + "（历史记录不含原图）", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (isRetrying[0]) return;
                        isRetrying[0] = true;
                        modelMenuOverlay.setVisibility(View.GONE);
                        tvModelChip.setText("重识中 · " + targetRoute.shortLabel);
                        lastStatusCopyRef[0] = "";
                        retryStatusBar.setBackgroundColor(Color.parseColor(UiKit.blueSoftBg(ctx)));
                        tvRetryStatus.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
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
                                    OcrHistoryStore.updateLatest(cleaned, targetRoute.shortLabel, targetRoute.routeKey);
                                    if (tapWordMode[0]) rebuildTapWordChips.run();
                                    tvModelChip.setText(currentShortRef[0] + " ▾");
                                    lastStatusCopyRef[0] = cleaned;
                                    retryStatusBar.setBackgroundColor(Color.parseColor(UiKit.greenSoftBg(ctx)));
                                    tvRetryStatus.setTextColor(Color.parseColor(UiKit.greenText(ctx)));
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
                                    retryStatusBar.setBackgroundColor(Color.parseColor(UiKit.redSoftBg(ctx)));
                                    tvRetryStatus.setTextColor(Color.parseColor(UiKit.redText(ctx)));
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
            popupOverlay.setVisibility(View.GONE);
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
        footerBg.setColor(Color.parseColor(UiKit.bgHeader(ctx)));
        footerBg.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        footer.setBackground(footerBg);

        final TextView tvCount = UiKit.text(ctx, initialText.length() + " 字 · 已复制", 11.5f, UiKit.textMuted(ctx), false);
        tvCount.setSingleLine(true);
        footer.addView(tvCount, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        etResult.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String txt = s == null ? "" : s.toString();
                tvCount.setText(txt.length() + " 字");
                boolean hasEn = TtsHelper.containsEnglishWord(txt);
                englishGroup.setVisibility(hasEn ? View.VISIBLE : View.GONE);
            }
        });

        final Button btnExplain = UiKit.pillButton(ctx, "译/释", UiKit.greenSoftBg(ctx), UiKit.greenText(ctx), UiKit.greenSoftStroke(ctx));
        btnExplain.setTextSize(12f);
        btnExplain.setSingleLine(true);

        final int[] explainSeq = {0};

        final Runnable exitExplainView = () -> {
            explainSeq[0]++;
            if (explaining[0]) {
                disconnectInBackground(retryConnRef.getAndSet(null));
                explaining[0] = false;
            }
            explainShowing[0] = false;
            explainPanel.setVisibility(View.GONE);
            if (tapWordMode[0]) {
                tapWordScroll.setVisibility(View.VISIBLE);
                etResult.setVisibility(View.GONE);
            } else {
                etResult.setVisibility(View.VISIBLE);
                tapWordScroll.setVisibility(View.GONE);
            }
            btnExplain.setText("译/释");
        };

        // 统一起动 SSE 流式解析（支持三角色译/释、英语词汇/词根、英语长难句拆解）
        final java.util.function.IntConsumer startStreamingExplain = mode -> {
            final int mySeq = ++explainSeq[0];
            if (explaining[0]) {
                disconnectInBackground(retryConnRef.getAndSet(null));
            }
            final String src = getSelectedOrAll.get();
            if (src.isEmpty()) return;
            OcrRouter.Route route = OcrRouter.findRouteByKey(currentRouteKeyRef[0], cfg);
            if (route == null) {
                List<OcrRouter.Route> cands = OcrRouter.buildCandidateRoutes(cfg, true);
                for (OcrRouter.Route c : cands) {
                    if (!c.dedicatedOcr) { route = c; break; }
                }
            }
            if (route == null) {
                Toast.makeText(ctx, "请先配置至少一个通用模型", Toast.LENGTH_SHORT).show();
                return;
            }
            final OcrRouter.Route chosenRoute = route;
            final int role = currentRoleRef[0];
            String modeTitle = mode == OcrRouter.EXPLAIN_MODE_VOCAB ? "📖 词汇与词根精讲"
                    : (mode == OcrRouter.EXPLAIN_MODE_SENTENCE ? "🧩 长难句结构拆解"
                    : ("✨ " + OcrRouter.getExplainRoleName(role)));
            tvExplainMode.setText(modeTitle + " · " + chosenRoute.shortLabel);
            lastExplainSourceRef[0] = src;
            lastExplainResultRef[0] = "";

            explaining[0] = true;
            explainShowing[0] = true;
            etResult.setVisibility(View.GONE);
            tapWordScroll.setVisibility(View.GONE);
            explainPanel.setVisibility(View.VISIBLE);
            tvExplain.setText("⏳ 正在流式生成...");
            btnExplain.setText("返回原文");

            new Thread(() -> {
                String finalOut = "";
                boolean ok = true;
                try {
                    finalOut = OcrRouter.explainTextStream(
                            src,
                            mode,
                            role,
                            chosenRoute,
                            cfg,
                            retryConnRef,
                            () -> dismissed[0] || mySeq != explainSeq[0],
                            accumulated -> mainHandler.post(() -> {
                                if (dismissed[0] || mySeq != explainSeq[0]) return;
                                lastExplainResultRef[0] = accumulated;
                                tvExplain.setText(accumulated);
                            }));
                } catch (Exception e) {
                    ok = false;
                    finalOut = "解析失败：" + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                }
                final String result = finalOut;
                final boolean success = ok;
                mainHandler.post(() -> {
                    if (mySeq != explainSeq[0]) return;
                    explaining[0] = false;
                    if (dismissed[0] || !explainShowing[0]) return;
                    if (!success) {
                        if (lastExplainResultRef[0].isEmpty()) {
                            exitExplainView.run();
                            Toast.makeText(ctx, result, Toast.LENGTH_LONG).show();
                        } else {
                            tvExplain.setText(lastExplainResultRef[0] + "\n\n[" + result + "]");
                        }
                        return;
                    }
                    lastExplainResultRef[0] = result;
                    tvExplain.setText(result.isEmpty() ? "（模型未返回内容）" : result);
                });
            }).start();
        };

        // 🕘 最近识别历史浮层面板
        btnHistory.setOnClickListener(v -> {
            hideModelMenu.run();
            popupList.removeAllViews();
            List<OcrHistoryStore.Entry> list = OcrHistoryStore.getAll();

            LinearLayout head = new LinearLayout(ctx);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(UiKit.text(ctx, "🕘 最近识别历史（最多保留 10 条）", 13f, UiKit.textMain(ctx), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (!list.isEmpty()) {
                TextView btnClr = UiKit.text(ctx, "清空", 12f, UiKit.redText(ctx), true);
                btnClr.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
                btnClr.setOnClickListener(cv -> {
                    OcrHistoryStore.clear();
                    btnHistory.setText("🕘 历史(0)");
                    PhraseDockManager.refreshHistoryShortcut();
                    popupOverlay.setVisibility(View.GONE);
                });
                head.addView(btnClr);
            }
            popupList.addView(head, UiKit.matchWrap(ctx, 0));

            if (list.isEmpty()) {
                TextView empty = UiKit.text(ctx, "暂无识别历史", 12.5f, UiKit.textSub(ctx), false);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(0, dp(ctx, 18), 0, dp(ctx, 14));
                popupList.addView(empty);
            } else {
                for (int i = 0; i < list.size(); i++) {
                    final OcrHistoryStore.Entry item = list.get(i);
                    LinearLayout row = new LinearLayout(ctx);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));
                    row.setBackground(UiKit.rounded(ctx, UiKit.bgSurface(ctx), 9, UiKit.border(ctx)));

                    LinearLayout meta = new LinearLayout(ctx);
                    meta.setOrientation(LinearLayout.HORIZONTAL);
                    meta.addView(UiKit.text(ctx, item.modelShortLabel, 11f, UiKit.blueText(ctx), true),
                            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    meta.addView(UiKit.text(ctx, OcrHistoryStore.formatTimeAgo(item.timestampMs) + " · " + item.text.length() + "字",
                            10.5f, UiKit.textMuted(ctx), false));
                    row.addView(meta);

                    TextView preview = UiKit.text(ctx, item.text.replace("\n", " "), 12.5f, UiKit.textMain(ctx), false);
                    preview.setMaxLines(2);
                    preview.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(preview, UiKit.matchWrap(ctx, 3));

                    row.setOnClickListener(rv -> {
                        if (explainShowing[0]) exitExplainView.run();
                        etResult.setText(item.text);
                        etResult.setSelection(item.text.length());
                        if (tapWordMode[0]) rebuildTapWordChips.run();
                        copyText(ctx, item.text, "已加载历史记录并复制");
                        popupOverlay.setVisibility(View.GONE);
                    });
                    popupList.addView(row, UiKit.matchWrap(ctx, i == 0 ? 8 : 6));
                }
            }
            popupOverlay.setVisibility(View.VISIBLE);
        });

        // 🎭 AI 讲解角色切换面板（语言老师 / 医考辅学 / 考公行测）
        final String[] roleDescs = {
                "中英文翻译 · 生词音标例句 · 成语近义词",
                "提炼病例题眼 · 首选诊断机制 · 易混鉴别与口诀",
                "言语语境切入 · 成语侧重搭配 · 逻辑设错陷阱"
        };
        final Runnable showRolePicker = () -> {
            hideModelMenu.run();
            popupList.removeAllViews();
            popupList.addView(UiKit.text(ctx, "🎭 选择「译/释」AI 角色", 13.5f, UiKit.textMain(ctx), true));
            for (int i = 0; i < OcrRouter.EXPLAIN_ROLE_NAMES.length; i++) {
                final int rIdx = i;
                boolean sel = (rIdx == currentRoleRef[0]);
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
                row.setBackground(UiKit.rounded(ctx,
                        sel ? UiKit.greenSoftBg(ctx) : UiKit.bgSurface(ctx),
                        9,
                        sel ? UiKit.greenSoftStroke(ctx) : UiKit.border(ctx)));

                LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(UiKit.text(ctx, OcrRouter.EXPLAIN_ROLE_NAMES[i], 13.5f,
                        sel ? UiKit.greenText(ctx) : UiKit.textMain(ctx), true));
                col.addView(UiKit.text(ctx, roleDescs[i], 11f, UiKit.textSub(ctx), false), UiKit.matchWrap(ctx, 1));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (sel) row.addView(UiKit.text(ctx, "✓", 14f, UiKit.greenText(ctx), true));

                row.setOnClickListener(rv -> {
                    currentRoleRef[0] = rIdx;
                    OcrRouter.saveExplainRole(ctx, rIdx);
                    String chipLabel = "🎭 " + OcrRouter.getExplainRoleShort(rIdx) + " ▾";
                    btnRoleChip.setText(chipLabel);
                    btnExplainRoleSwitch.setText(chipLabel);
                    popupOverlay.setVisibility(View.GONE);
                    if (explainShowing[0]) {
                        startStreamingExplain.accept(OcrRouter.EXPLAIN_MODE_GENERAL);
                    } else {
                        Toast.makeText(ctx, "已切换为「" + OcrRouter.getExplainRoleName(rIdx) + "」", Toast.LENGTH_SHORT).show();
                    }
                });
                popupList.addView(row, UiKit.matchWrap(ctx, i == 0 ? 8 : 6));
            }
            popupOverlay.setVisibility(View.VISIBLE);
        };
        btnRoleChip.setOnClickListener(v -> showRolePicker.run());
        btnExplainRoleSwitch.setOnClickListener(v -> showRolePicker.run());

        // 点词切换按钮
        btnTapWord.setOnClickListener(v -> {
            if (explainShowing[0]) {
                exitExplainView.run();
            }
            tapWordMode[0] = !tapWordMode[0];
            if (tapWordMode[0]) {
                rebuildTapWordChips.run();
                etResult.setVisibility(View.GONE);
                tapWordScroll.setVisibility(View.VISIBLE);
                btnTapWord.setBackground(UiKit.rounded(ctx, UiKit.BLUE, 18, null));
                btnTapWord.setTextColor(Color.WHITE);
                btnTapWord.setText("✎ 编辑");
            } else {
                tapWordScroll.setVisibility(View.GONE);
                etResult.setVisibility(View.VISIBLE);
                btnTapWord.setBackground(UiKit.rounded(ctx, UiKit.bgCard(ctx), 18, UiKit.border(ctx)));
                btnTapWord.setTextColor(Color.parseColor(UiKit.textBody(ctx)));
                btnTapWord.setText("👆 点词");
            }
        });

        btnVocabRoot.setOnClickListener(v -> startStreamingExplain.accept(OcrRouter.EXPLAIN_MODE_VOCAB));
        btnLongSent.setOnClickListener(v -> startStreamingExplain.accept(OcrRouter.EXPLAIN_MODE_SENTENCE));

        btnExplain.setOnClickListener(v -> {
            if (explainShowing[0]) {
                exitExplainView.run();
                return;
            }
            startStreamingExplain.accept(OcrRouter.EXPLAIN_MODE_GENERAL);
        });
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 32));
        exLp.rightMargin = dp(ctx, 6);
        footer.addView(btnExplain, exLp);

        final Button btnAiStudio = UiKit.pillButton(ctx, currentAiTargetRef[0].label + " ▾",
                UiKit.bgSubtle(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnAiStudio.setTextSize(12f);
        btnAiStudio.setSingleLine(true);
        btnAiStudio.setOnClickListener(v -> {
            String edited = etResult.getText().toString().trim();
            AiTargetStore.Target target = currentAiTargetRef[0];
            copyText(ctx, edited, null);
            AiTargetStore.launch(ctx, target, "已复制，去 " + target.label + " 粘贴即可");
            closeWindow.run();
        });
        // 长按快捷切换默认 AI 目标（AI Studio / Gemini / DeepSeek / 千问 / 自定义）并立即跳转
        btnAiStudio.setOnLongClickListener(v -> {
            hideModelMenu.run();
            popupList.removeAllViews();
            popupList.addView(UiKit.text(ctx, "🚀 切换快捷跳转 AI（点击设为默认并直达）", 13f, UiKit.textMain(ctx), true));
            List<AiTargetStore.Target> list = new ArrayList<>();
            for (AiTargetStore.Target p : AiTargetStore.PRESETS) list.add(p);
            AiTargetStore.Target cur = currentAiTargetRef[0];
            boolean curInPresets = false;
            for (AiTargetStore.Target p : list) {
                if (p.id.equals(cur.id)) curInPresets = true;
            }
            if (!curInPresets) list.add(cur);

            for (int i = 0; i < list.size(); i++) {
                final AiTargetStore.Target t = list.get(i);
                boolean sel = t.id.equals(cur.id) && t.label.equals(cur.label);
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
                row.setBackground(UiKit.rounded(ctx,
                        sel ? UiKit.blueSoftBg(ctx) : UiKit.bgSurface(ctx),
                        9,
                        sel ? UiKit.blueSoftStroke(ctx) : UiKit.border(ctx)));

                LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(UiKit.text(ctx, t.label, 13.5f, sel ? UiKit.blueText(ctx) : UiKit.textMain(ctx), true));
                col.addView(UiKit.text(ctx, AiTargetStore.describe(t), 11f, UiKit.textSub(ctx), false), UiKit.matchWrap(ctx, 1));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (sel) row.addView(UiKit.text(ctx, "当前", 11f, UiKit.blueText(ctx), true));

                row.setOnClickListener(rv -> {
                    currentAiTargetRef[0] = t;
                    AiTargetStore.save(ctx, t);
                    btnAiStudio.setText(t.label + " ▾");
                    popupOverlay.setVisibility(View.GONE);
                    String edited = etResult.getText().toString().trim();
                    copyText(ctx, edited, null);
                    AiTargetStore.launch(ctx, t, "已切换默认 AI 为 " + t.label + " 并复制");
                    closeWindow.run();
                });
                popupList.addView(row, UiKit.matchWrap(ctx, i == 0 ? 8 : 6));
            }
            popupOverlay.setVisibility(View.VISIBLE);
            return true;
        });
        LinearLayout.LayoutParams aiLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 32));
        aiLp.rightMargin = dp(ctx, 6);
        footer.addView(btnAiStudio, aiLp);

        Button btnShare = UiKit.pillButton(ctx, "分享", UiKit.bgSubtle(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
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
        final String log = sp.getString(KEY_LAST_CRASH, "");
        if (log == null || log.trim().isEmpty()) return;
        sp.edit().remove(KEY_LAST_CRASH).apply();

        LinearLayout card = UiKit.createDialogCard(act, 310);
        card.addView(UiKit.text(act, "检测到上次运行异常日志", 15.5f, UiKit.redText(act), true));

        ScrollView sv = new ScrollView(act);
        TextView tv = UiKit.text(act, log, 11.5f, UiKit.textBody(act), false);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
        sv.addView(tv);
        sv.setBackground(UiKit.rounded(act, UiKit.bgSurface(act), 10, UiKit.border(act)));
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 240));
        svLp.topMargin = dp(act, 10);
        card.addView(sv, svLp);

        LinearLayout actions = new LinearLayout(act);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCopy = UiKit.pillButton(act, "复制日志", UiKit.blueSoftBg(act), UiKit.blueText(act), UiKit.blueSoftStroke(act));
        btnCopy.setOnClickListener(v -> copyText(act, log, "已复制异常日志"));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 34));
        cLp.rightMargin = dp(act, 8);
        actions.addView(btnCopy, cLp);

        Button btnClose = UiKit.pillButton(act, "关闭", UiKit.bgSubtle(act), UiKit.textBody(act), UiKit.border(act));
        btnClose.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        actions.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 34)));
        card.addView(actions, UiKit.matchWrap(act, 12));

        Dialog dlg = UiKit.createCleanDialog(act, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    /** 零依赖轻量流式布局：用于英文「分词点选」词块自动换行排布。 */
    private static final class WordFlowLayout extends ViewGroup {
        private final int hGap;
        private final int vGap;

        WordFlowLayout(Context context, int hGapPx, int vGapPx) {
            super(context);
            this.hGap = hGapPx;
            this.vGap = vGapPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxW = MeasureSpec.getSize(widthMeasureSpec);
            int widthMode = MeasureSpec.getMode(widthMeasureSpec);
            if (widthMode == MeasureSpec.UNSPECIFIED || maxW <= 0) {
                maxW = getResources().getDisplayMetrics().widthPixels;
            }
            int availW = Math.max(1, maxW - getPaddingLeft() - getPaddingRight());
            int x = 0;
            int y = 0;
            int rowH = 0;
            int childCount = getChildCount();
            for (int i = 0; i < childCount; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                child.measure(
                        MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (x > 0 && x + cw > availW) {
                    x = 0;
                    y += rowH + vGap;
                    rowH = 0;
                }
                x += cw + hGap;
                if (ch > rowH) rowH = ch;
            }
            int totalH = y + rowH + getPaddingTop() + getPaddingBottom();
            setMeasuredDimension(resolveSize(maxW, widthMeasureSpec), resolveSize(totalH, heightMeasureSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int availW = Math.max(1, (r - l) - getPaddingLeft() - getPaddingRight());
            int x = getPaddingLeft();
            int y = getPaddingTop();
            int rowH = 0;
            int childCount = getChildCount();
            for (int i = 0; i < childCount; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (x > getPaddingLeft() && (x - getPaddingLeft()) + cw > availW) {
                    x = getPaddingLeft();
                    y += rowH + vGap;
                    rowH = 0;
                }
                child.layout(x, y, x + cw, y + ch);
                x += cw + hGap;
                if (ch > rowH) rowH = ch;
            }
        }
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

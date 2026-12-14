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
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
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
import java.util.Locale;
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
        final boolean blankImage;

        EncodedImage(String mimeType, byte[] bytes) {
            this(mimeType, bytes, false);
        }

        EncodedImage(String mimeType, byte[] bytes, boolean blankImage) {
            this.mimeType = mimeType;
            this.bytes = bytes;
            this.blankImage = blankImage;
        }
    }

    private interface FloatingController {
        int getX();
        int getY();
        int getWidth();
        int getHeight();
        void update(int x, int y, int width, int height);
        void saveBounds();
        void setFocusable(boolean focusable);
        boolean isFocusable();
        void dismiss();
    }

    private interface BannerFeedback {
        void show(boolean success, boolean warn, String msg,
                  String act1Label, Runnable act1,
                  String act2Label, Runnable act2,
                  long autoHideMs);
    }

    private interface ExplainLauncher {
        void launch(int mode, String explicitSource);
    }

    private interface StringAction {
        void run(String value);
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

        // 在添加白边前先检测是否为纯色/空白背景，避免大模型对无文字画面产生幻觉
        if (OcrRouter.isLikelyBlankBitmap(scaled)) {
            scaled.recycle();
            return new EncodedImage("image/png", new byte[0], true);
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
                if (image.blankImage) {
                    runOnUiThread(() -> {
                        loadingHud.dismiss();
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(MainActivity.this, "未检测到文字内容（空白或纯色画面）", Toast.LENGTH_SHORT).show();
                        finish();
                    });
                    return;
                }
                String recognizedText = null;
                OcrRouter.Route usedRoute = firstRoute;
                Exception lastError = null;
                boolean explicitNoText = false;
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
                        if (OcrRouter.isExplicitNoTextResponse(rawText)) {
                            explicitNoText = true;
                            recognizedText = "";
                            break;
                        }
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
                if (explicitNoText && (recognizedText == null || recognizedText.isEmpty())) {
                    runOnUiThread(() -> {
                        loadingHud.dismiss();
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(MainActivity.this, "图片中未检测到有效文字", Toast.LENGTH_SHORT).show();
                        finish();
                    });
                    return;
                }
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
                ? clamp(sp.getInt(prefix + "x", defX), -initW / 3, screenW - dp(this, 100))
                : defX;
        int initY = (savedH > 0)
                ? clamp(sp.getInt(prefix + "y", defY), statusBarH, screenH - dp(this, 120))
                : defY;

        if (Settings.canDrawOverlays(this)) {
            removeActiveOverlay();
            final Context appCtx = UiKit.themedOverlayContext(this);
            final WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);

            int overlayType = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            // 默认带 FLAG_NOT_FOCUSABLE（不抢焦点，底层 App 可随时弹键盘）+ FLAG_LAYOUT_NO_LIMITS（允许最大限度移出屏幕核对原题）
            final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    initW,
                    initH,
                    overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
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
                    if (lp.width <= 0 || lp.height <= 0) return;
                    appCtx.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putInt(prefix + "x", lp.x)
                            .putInt(prefix + "y", lp.y)
                            .putInt(prefix + "w", lp.width)
                            .putInt(prefix + "h", lp.height)
                            .apply();
                }

                @Override
                public void setFocusable(boolean focusable) {
                    boolean cur = (lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
                    if (cur == focusable) return;
                    if (focusable) {
                        lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                    } else {
                        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                    }
                    if (holder[0] != null) {
                        try {
                            wm.updateViewLayout(holder[0], lp);
                        } catch (Exception ignored) {
                        }
                    }
                }

                @Override
                public boolean isFocusable() {
                    return (lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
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
                    if (flp.width <= 0 || flp.height <= 0) return;
                    prefsCtx.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putInt(prefix + "x", flp.leftMargin)
                            .putInt(prefix + "y", flp.topMargin)
                            .putInt(prefix + "w", flp.width)
                            .putInt(prefix + "h", flp.height)
                            .apply();
                }

                @Override
                public void setFocusable(boolean focusable) {
                }

                @Override
                public boolean isFocusable() {
                    return true;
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
        final boolean[] minimized = {false};
        final int[] savedExpandedBounds = {controller.getX(), controller.getY(), controller.getWidth(), controller.getHeight()};
        final String[] activePopupTag = {""};
        final AtomicReference<HttpURLConnection> retryConnRef = new AtomicReference<>();
        final boolean[] explainShowing = {false};
        final boolean[] explaining = {false};
        final boolean[] tapWordMode = {false};
        final String[] lastExplainSourceRef = {""};
        final String[] lastExplainResultRef = {""};
        final LinkedHashSet<Integer> selectedTokenIndices = new LinkedHashSet<>();
        final List<String> tapTokens = new ArrayList<>();

        final boolean dark = UiKit.isDark(ctx);

        final Runnable[] backKeyHandlerRef = new Runnable[1];
        final FrameLayout rootContainer = new FrameLayout(ctx) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event != null && event.getAction() == KeyEvent.ACTION_UP
                        && (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                        || event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE)) {
                    if (backKeyHandlerRef[0] != null) {
                        backKeyHandlerRef[0].run();
                        return true;
                    }
                }
                return super.dispatchKeyEvent(event);
            }
        };

        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setElevation(dp(ctx, 14));
        card.setFocusableInTouchMode(true);

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor(UiKit.bgCard(ctx)));
        cardBg.setCornerRadius(dp(ctx, 14));
        cardBg.setStroke(dp(ctx, 1), Color.parseColor(UiKit.border(ctx)));
        card.setBackground(cardBg);

        // 最小化贴边胶囊浮标（默认隐藏，点击还原）
        final TextView minimizedPill = new TextView(ctx);
        minimizedPill.setText("📄 识别结果");
        minimizedPill.setTextColor(Color.WHITE);
        minimizedPill.setTextSize(12.5f);
        minimizedPill.setTypeface(null, Typeface.BOLD);
        minimizedPill.setGravity(Gravity.CENTER);
        minimizedPill.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
        minimizedPill.setElevation(dp(ctx, 10));
        GradientDrawable minPillBg = new GradientDrawable();
        minPillBg.setColor(Color.parseColor("#E61E293B"));
        minPillBg.setCornerRadius(dp(ctx, 18));
        minPillBg.setStroke(dp(ctx, 1), Color.parseColor("#60A5FA"));
        minimizedPill.setBackground(minPillBg);
        minimizedPill.setVisibility(View.GONE);

        float r = dp(ctx, 14);

        // 1. 极简顶栏（充裕拖动区 + 右侧模型切换胶囊 + 最小化 + 关闭）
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
        tvModelChip.setMaxWidth(dp(ctx, 145));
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
            controller.dismiss();
        };

        final Runnable[] minimizeWindowRef = new Runnable[1];
        TextView btnMinimize = new TextView(ctx);
        btnMinimize.setText("—");
        btnMinimize.setTextColor(Color.parseColor(UiKit.textSub(ctx)));
        btnMinimize.setTextSize(14f);
        btnMinimize.setTypeface(null, Typeface.BOLD);
        btnMinimize.setGravity(Gravity.CENTER);
        btnMinimize.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        btnMinimize.setContentDescription("最小化");
        btnMinimize.setOnClickListener(v -> {
            if (minimizeWindowRef[0] != null) minimizeWindowRef[0].run();
        });
        header.addView(btnMinimize);

        TextView btnClose = new TextView(ctx);
        btnClose.setText("✕");
        btnClose.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
        btnClose.setTextSize(15f);
        btnClose.setGravity(Gravity.CENTER);
        btnClose.setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        btnClose.setContentDescription("关闭");
        btnClose.setOnClickListener(v -> closeWindow.run());
        header.addView(btnClose);

        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(UiKit.hairline(ctx, 0));

        // 1.5 横滑快捷辅助条（常驻：合并换行 / 朗读 / 历史 / AI角色；含英文时自动附带英语精学按钮）
        final HorizontalScrollView subToolbarScroll = new HorizontalScrollView(ctx);
        subToolbarScroll.setHorizontalScrollBarEnabled(false);
        subToolbarScroll.setBackgroundColor(Color.parseColor(UiKit.bgSurface(ctx)));
        LinearLayout subToolbar = new LinearLayout(ctx);
        subToolbar.setOrientation(LinearLayout.HORIZONTAL);
        subToolbar.setGravity(Gravity.CENTER_VERTICAL);
        subToolbar.setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5));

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

        // 2. 主体容器（底层：状态条 + 编辑区/点词区/流式解析区；顶层：右侧模型列表与通用浮层）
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

        // 2.1b 浮窗内嵌即时反馈条（用于生词本收藏/提示等，不受系统后台 Toast 拦截影响）
        final LinearLayout vocabBanner = new LinearLayout(ctx);
        vocabBanner.setOrientation(LinearLayout.HORIZONTAL);
        vocabBanner.setGravity(Gravity.CENTER_VERTICAL);
        vocabBanner.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
        vocabBanner.setVisibility(View.GONE);

        final TextView tvVocabBanner = new TextView(ctx);
        tvVocabBanner.setTextSize(12f);
        tvVocabBanner.setMaxLines(2);
        tvVocabBanner.setEllipsize(TextUtils.TruncateAt.END);
        vocabBanner.addView(tvVocabBanner, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnVocabBannerAct1 = UiKit.pillButton(ctx, "", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnVocabBannerAct1.setTextSize(11f);
        btnVocabBannerAct1.setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0);
        btnVocabBannerAct1.setVisibility(View.GONE);
        LinearLayout.LayoutParams vb1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 24));
        vb1Lp.leftMargin = dp(ctx, 6);
        vocabBanner.addView(btnVocabBannerAct1, vb1Lp);

        final Button btnVocabBannerAct2 = UiKit.pillButton(ctx, "", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnVocabBannerAct2.setTextSize(11f);
        btnVocabBannerAct2.setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0);
        btnVocabBannerAct2.setVisibility(View.GONE);
        LinearLayout.LayoutParams vb2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 24));
        vb2Lp.leftMargin = dp(ctx, 4);
        vocabBanner.addView(btnVocabBannerAct2, vb2Lp);

        TextView btnCloseVocabBanner = new TextView(ctx);
        btnCloseVocabBanner.setText("✕");
        btnCloseVocabBanner.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
        btnCloseVocabBanner.setTextSize(12.5f);
        btnCloseVocabBanner.setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
        btnCloseVocabBanner.setOnClickListener(v -> vocabBanner.setVisibility(View.GONE));
        vocabBanner.addView(btnCloseVocabBanner);

        editorCol.addView(vocabBanner, new LinearLayout.LayoutParams(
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

        final Button btnTapVocab = UiKit.pillButton(ctx, "+ 生词本", UiKit.amberSoftBg(ctx), UiKit.amberText(ctx), UiKit.amberSoftStroke(ctx));
        btnTapVocab.setTextSize(11f);
        btnTapVocab.setPadding(dp(ctx, 9), 0, dp(ctx, 9), 0);
        btnTapVocab.setVisibility(View.GONE);
        LinearLayout.LayoutParams tvbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 24));
        tvbLp.leftMargin = dp(ctx, 6);
        tvbLp.rightMargin = dp(ctx, 2);
        tapHintRow.addView(btnTapVocab, tvbLp);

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

        final Button btnSaveExplainVocab = UiKit.pillButton(ctx, "+ 生词本", UiKit.amberSoftBg(ctx), UiKit.amberText(ctx), UiKit.amberSoftStroke(ctx));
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

        final Runnable releaseWindowFocus = () -> {
            try {
                InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && rootContainer.getWindowToken() != null) {
                    imm.hideSoftInputFromWindow(rootContainer.getWindowToken(), 0);
                }
            } catch (Throwable ignored) {
            }
            etResult.clearFocus();
            controller.setFocusable(false);
        };

        final java.util.function.Consumer<EditText> attachEditableFocusGuard = et -> {
            et.setOnTouchListener((v, event) -> {
                int act = event.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    if (!controller.isFocusable()) {
                        controller.setFocusable(true);
                    }
                } else if (act == MotionEvent.ACTION_UP) {
                    if (!controller.isFocusable()) {
                        controller.setFocusable(true);
                    }
                    v.post(() -> {
                        v.requestFocus();
                        try {
                            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                            if (imm != null) {
                                imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
                            }
                        } catch (Throwable ignored) {
                        }
                    });
                }
                return false;
            });
        };

        // 2.3 右侧悬浮分组模型列表（带顶部关闭按钮 + 点击外部自动关闭，原生支持鼠标滚轮纵向滚动）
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

        LinearLayout menuTopBar = new LinearLayout(ctx);
        menuTopBar.setOrientation(LinearLayout.HORIZONTAL);
        menuTopBar.setGravity(Gravity.CENTER_VERTICAL);
        menuTopBar.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 6), dp(ctx, 4));
        menuTopBar.addView(UiKit.text(ctx, "切换识别模型", 12f, UiKit.textSub(ctx), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView btnCloseModelMenu = UiKit.text(ctx, "✕", 13.5f, UiKit.textMuted(ctx), true);
        btnCloseModelMenu.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2));
        btnCloseModelMenu.setOnClickListener(v -> hideModelMenu.run());
        menuTopBar.addView(btnCloseModelMenu);
        menuCard.addView(menuTopBar);
        menuCard.addView(UiKit.hairline(ctx, 0));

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
        menuLp.bottomMargin = dp(ctx, 16);
        modelMenuOverlay.addView(menuCard, menuLp);

        bodyFrame.addView(modelMenuOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2.4 通用弹出浮层容器（承载：最近识别历史 / AI 角色选择 / 快捷 AI 目标切换 / 生词快编）
        final FrameLayout popupOverlay = new FrameLayout(ctx);
        popupOverlay.setBackgroundColor(Color.parseColor(dark ? "#66000000" : "#1C0F172A"));
        popupOverlay.setVisibility(View.GONE);
        popupOverlay.setClickable(true);
        final Runnable hidePopupOverlay = () -> {
            popupOverlay.setVisibility(View.GONE);
            activePopupTag[0] = "";
            releaseWindowFocus.run();
        };
        popupOverlay.setOnClickListener(v -> hidePopupOverlay.run());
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
        popLp.bottomMargin = dp(ctx, 20);
        popupOverlay.addView(popupCard, popLp);

        bodyFrame.addView(popupOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        backKeyHandlerRef[0] = () -> {
            if (popupOverlay.getVisibility() == View.VISIBLE) {
                hidePopupOverlay.run();
            } else if (modelMenuOverlay.getVisibility() == View.VISIBLE) {
                hideModelMenu.run();
            } else {
                releaseWindowFocus.run();
            }
        };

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

        final java.util.function.Supplier<String> getVocabCandidateWord = () -> {
            String raw = explainShowing[0] ? lastExplainSourceRef[0] : getSelectedOrAll.get();
            return VocabStore.normalizeWord(raw);
        };

        final int[] vocabBannerSeq = {0};
        final String[] pendingVocabAutoSyncWord = {""};
        final String[] lastJustSavedWord = {""};
        final long[] lastJustSavedAt = {0L};
        final Runnable[] exitExplainRef = new Runnable[1];
        final Runnable[] enterTapWordModeRef = new Runnable[1];
        final ExplainLauncher[] explainLauncherRef = new ExplainLauncher[1];
        final List<TextView> tapChipViews = new ArrayList<>();

        final BannerFeedback showVocabBanner = (success, warn, msg, act1Label, act1, act2Label, act2, autoHideMs) -> {
            final int seq = ++vocabBannerSeq[0];
            String bg = success ? UiKit.greenSoftBg(ctx) : (warn ? UiKit.amberSoftBg(ctx) : UiKit.blueSoftBg(ctx));
            String fg = success ? UiKit.greenText(ctx) : (warn ? UiKit.amberText(ctx) : UiKit.blueText(ctx));
            vocabBanner.setBackgroundColor(Color.parseColor(bg));
            tvVocabBanner.setTextColor(Color.parseColor(fg));
            tvVocabBanner.setText(msg);

            if (act1Label != null && !act1Label.isEmpty() && act1 != null) {
                btnVocabBannerAct1.setText(act1Label);
                btnVocabBannerAct1.setVisibility(View.VISIBLE);
                btnVocabBannerAct1.setOnClickListener(v -> {
                    vocabBanner.setVisibility(View.GONE);
                    act1.run();
                });
            } else {
                btnVocabBannerAct1.setVisibility(View.GONE);
                btnVocabBannerAct1.setOnClickListener(null);
            }

            if (act2Label != null && !act2Label.isEmpty() && act2 != null) {
                btnVocabBannerAct2.setText(act2Label);
                btnVocabBannerAct2.setVisibility(View.VISIBLE);
                btnVocabBannerAct2.setOnClickListener(v -> {
                    vocabBanner.setVisibility(View.GONE);
                    act2.run();
                });
            } else {
                btnVocabBannerAct2.setVisibility(View.GONE);
                btnVocabBannerAct2.setOnClickListener(null);
            }

            vocabBanner.setVisibility(View.VISIBLE);
            vocabBanner.setAlpha(0f);
            vocabBanner.animate().alpha(1f).setDuration(140L).start();

            if (autoHideMs > 0L) {
                mainHandler.postDelayed(() -> {
                    if (!dismissed[0] && vocabBannerSeq[0] == seq) {
                        vocabBanner.setVisibility(View.GONE);
                    }
                }, autoHideMs);
            }
        };

        final Runnable openVocabBook = () -> {
            try {
                Intent i = new Intent(ctx, VocabActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            } catch (Throwable ignored) {
            }
            closeWindow.run();
        };

        final Runnable refreshTapChipStyles = () -> {
            if (tapChipViews.isEmpty()) return;
            Set<String> savedLower = new HashSet<>();
            for (VocabStore.Entry ve : VocabStore.load(ctx)) {
                savedLower.add(ve.word.toLowerCase(Locale.ROOT));
            }
            for (int i = 0; i < tapChipViews.size() && i < tapTokens.size(); i++) {
                TextView chip = tapChipViews.get(i);
                boolean sel = selectedTokenIndices.contains(i);
                if (sel) {
                    chip.setBackground(UiKit.rounded(ctx, UiKit.BLUE, 8, null));
                    chip.setTextColor(Color.WHITE);
                } else {
                    boolean inVocab = savedLower.contains(VocabStore.normalizeWord(tapTokens.get(i)).toLowerCase(Locale.ROOT));
                    if (inVocab) {
                        chip.setBackground(UiKit.rounded(ctx, UiKit.greenSoftBg(ctx), 8, UiKit.greenSoftStroke(ctx)));
                        chip.setTextColor(Color.parseColor(UiKit.greenText(ctx)));
                    } else {
                        chip.setBackground(UiKit.rounded(ctx, UiKit.bgSurface(ctx), 8, UiKit.border(ctx)));
                        chip.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
                    }
                }
            }
        };

        final Runnable refreshVocabButtons = () -> {
            String cand = getVocabCandidateWord.get();
            VocabStore.Entry existing = (!cand.isEmpty() && cand.length() <= 80)
                    ? VocabStore.findByWord(ctx, cand)
                    : null;
            boolean hasRicherExplain = false;
            if (existing != null && cand.equalsIgnoreCase(VocabStore.normalizeWord(lastExplainSourceRef[0]))
                    && !lastExplainResultRef[0].trim().isEmpty()) {
                String[] meta = VocabStore.parseWordMetaFromExplain(cand, lastExplainResultRef[0]);
                hasRicherExplain = (!meta[0].isEmpty() && existing.phonetic.isEmpty())
                        || (!meta[1].isEmpty() && existing.meaning.isEmpty());
            }

            final String mainLabel;
            final String tapLabel;
            final String bg;
            final String fg;
            final String stroke;
            if (existing != null && hasRicherExplain) {
                mainLabel = "↻ 补全释义";
                tapLabel = "↻ 补释义";
                bg = UiKit.blueSoftBg(ctx);
                fg = UiKit.blueText(ctx);
                stroke = UiKit.blueSoftStroke(ctx);
            } else if (existing != null) {
                mainLabel = "✓ 已在生词本";
                tapLabel = "✓ 已收藏";
                bg = UiKit.greenSoftBg(ctx);
                fg = UiKit.greenText(ctx);
                stroke = UiKit.greenSoftStroke(ctx);
            } else {
                mainLabel = "+ 生词本";
                tapLabel = "+ 收藏";
                bg = UiKit.amberSoftBg(ctx);
                fg = UiKit.amberText(ctx);
                stroke = UiKit.amberSoftStroke(ctx);
            }

            btnAddVocab.setText(mainLabel);
            btnAddVocab.setBackground(UiKit.rounded(ctx, bg, 18, stroke));
            btnAddVocab.setTextColor(Color.parseColor(fg));

            btnSaveExplainVocab.setText(mainLabel);
            btnSaveExplainVocab.setBackground(UiKit.rounded(ctx, bg, 18, stroke));
            btnSaveExplainVocab.setTextColor(Color.parseColor(fg));

            btnTapVocab.setText(tapLabel);
            btnTapVocab.setBackground(UiKit.rounded(ctx, bg, 18, stroke));
            btnTapVocab.setTextColor(Color.parseColor(fg));
            btnTapVocab.setVisibility(selectedTokenIndices.isEmpty() ? View.GONE : View.VISIBLE);
        };

        final Runnable updateTapSelectedSummary = () -> {
            if (selectedTokenIndices.isEmpty()) {
                tvTapSelected.setText("轻点英文词块选取（绿底为已收藏）");
                tvTapSelected.setTextColor(Color.parseColor(UiKit.textSub(ctx)));
            } else {
                tvTapSelected.setText("已选：" + getSelectedOrAll.get());
                tvTapSelected.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
            }
            refreshVocabButtons.run();
        };

        final Runnable rebuildTapWordChips = () -> {
            wordFlow.removeAllViews();
            tapTokens.clear();
            tapChipViews.clear();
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
                chip.setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5));
                chip.setOnClickListener(v -> {
                    if (selectedTokenIndices.contains(tokenIdx)) {
                        selectedTokenIndices.remove(tokenIdx);
                    } else {
                        selectedTokenIndices.add(tokenIdx);
                    }
                    refreshTapChipStyles.run();
                    updateTapSelectedSummary.run();
                });
                tapChipViews.add(chip);
                wordFlow.addView(chip);
                if (tapTokens.size() >= 220) break;
            }
            refreshTapChipStyles.run();
            updateTapSelectedSummary.run();
        };

        btnClearTap.setOnClickListener(v -> rebuildTapWordChips.run());

        // 合并多余换行
        btnMergeLines.setOnClickListener(v -> {
            releaseWindowFocus.run();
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

        // 浮窗内嵌生词快编面板（支持编辑、查重、移出、直达生词本，兼容系统悬浮窗）
        final StringAction[] showVocabQuickEditorRef = new StringAction[1];
        showVocabQuickEditorRef[0] = prefillRaw -> {
            hideModelMenu.run();
            popupList.removeAllViews();

            String norm = VocabStore.normalizeWord(prefillRaw);
            if (norm.length() > 80) norm = "";
            final VocabStore.Entry existing = norm.isEmpty() ? null : VocabStore.findByWord(ctx, norm);
            String explainForWord = (!norm.isEmpty() && norm.equalsIgnoreCase(VocabStore.normalizeWord(lastExplainSourceRef[0])))
                    ? lastExplainResultRef[0] : "";
            String[] parsedMeta = VocabStore.parseWordMetaFromExplain(norm, explainForWord);

            LinearLayout head = new LinearLayout(ctx);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(UiKit.text(ctx,
                    existing != null ? "📖 已在生词本中（可直接编辑）" : "📖 添加到生词本",
                    13.5f, UiKit.textMain(ctx), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView tvOpenBook = UiKit.text(ctx, "打开词本 ›", 12f, UiKit.blueText(ctx), true);
            tvOpenBook.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2));
            tvOpenBook.setOnClickListener(v -> {
                hidePopupOverlay.run();
                openVocabBook.run();
            });
            head.addView(tvOpenBook);

            TextView btnClosePop = UiKit.text(ctx, "✕", 14f, UiKit.textMuted(ctx), true);
            btnClosePop.setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 2), dp(ctx, 2));
            btnClosePop.setOnClickListener(v -> hidePopupOverlay.run());
            head.addView(btnClosePop);
            popupList.addView(head, UiKit.matchWrap(ctx, 0));

            popupList.addView(UiKit.text(ctx, "单词 / 短语", 11.5f, UiKit.textSub(ctx), true), UiKit.matchWrap(ctx, 8));
            final EditText etW = UiKit.input(ctx, "输入英文单词或短语");
            etW.setText(existing != null ? existing.word : norm);
            attachEditableFocusGuard.accept(etW);
            popupList.addView(etW, UiKit.matchWrap(ctx, 4));

            popupList.addView(UiKit.text(ctx, "音标（可选）", 11.5f, UiKit.textSub(ctx), true), UiKit.matchWrap(ctx, 8));
            final EditText etPh = UiKit.input(ctx, "例如：/ˌhaɪpərˈtenʃn/");
            String initPh = (existing != null && !existing.phonetic.isEmpty()) ? existing.phonetic : parsedMeta[0];
            etPh.setText(initPh);
            attachEditableFocusGuard.accept(etPh);
            popupList.addView(etPh, UiKit.matchWrap(ctx, 4));

            popupList.addView(UiKit.text(ctx, "释义 / 词根记忆（可选）", 11.5f, UiKit.textSub(ctx), true), UiKit.matchWrap(ctx, 8));
            final EditText etM = UiKit.multilineInput(ctx, "可留空，稍后一键 AI 补全", 3);
            String initM = (existing != null && !existing.meaning.isEmpty()) ? existing.meaning : parsedMeta[1];
            etM.setText(initM);
            attachEditableFocusGuard.accept(etM);
            popupList.addView(etM, UiKit.matchWrap(ctx, 4));

            LinearLayout actRow = new LinearLayout(ctx);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            actRow.setGravity(Gravity.CENTER_VERTICAL);

            Button btnSpeakPop = UiKit.pillButton(ctx, "🔊", UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
            btnSpeakPop.setTextSize(12f);
            btnSpeakPop.setOnClickListener(v -> {
                String w = VocabStore.normalizeWord(etW.getText().toString());
                if (!w.isEmpty()) TtsHelper.speak(ctx, w);
            });
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 30));
            spLp.rightMargin = dp(ctx, 6);
            actRow.addView(btnSpeakPop, spLp);

            if (existing != null) {
                Button btnRemovePop = UiKit.pillButton(ctx, "移出", UiKit.redSoftBg(ctx), UiKit.redText(ctx), UiKit.redSoftStroke(ctx));
                btnRemovePop.setTextSize(11.5f);
                btnRemovePop.setOnClickListener(v -> {
                    VocabStore.removeByWord(ctx, existing.word);
                    hidePopupOverlay.run();
                    refreshVocabButtons.run();
                    refreshTapChipStyles.run();
                    showVocabBanner.show(false, true, "已从生词本移出「" + existing.word + "」",
                            "撤销", () -> {
                                VocabStore.upsert(ctx, existing.word, existing.phonetic, existing.meaning);
                                refreshVocabButtons.run();
                                refreshTapChipStyles.run();
                                showVocabBanner.show(true, false, "✓ 已恢复「" + existing.word + "」",
                                        "查看词本", openVocabBook, null, null, 3500L);
                            }, null, null, 4500L);
                });
                LinearLayout.LayoutParams rmLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 30));
                rmLp.rightMargin = dp(ctx, 6);
                actRow.addView(btnRemovePop, rmLp);
            }

            actRow.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1f));

            Button btnCancelPop = UiKit.pillButton(ctx, "取消", UiKit.bgSubtle(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
            btnCancelPop.setTextSize(11.5f);
            btnCancelPop.setOnClickListener(v -> hidePopupOverlay.run());
            LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 30));
            ccLp.rightMargin = dp(ctx, 6);
            actRow.addView(btnCancelPop, ccLp);

            Button btnSavePop = UiKit.pillButton(ctx, "保存", UiKit.BLUE, "#FFFFFF", null);
            btnSavePop.setTextSize(11.5f);
            btnSavePop.setOnClickListener(v -> {
                final String w = VocabStore.normalizeWord(etW.getText().toString());
                if (w.isEmpty()) {
                    etW.setHint("请先输入单词或短语");
                    return;
                }
                String ph = etPh.getText().toString().trim();
                String mTxt = etM.getText().toString().trim();
                if (existing != null) {
                    VocabStore.updateById(ctx, existing.id, w, ph, mTxt);
                } else {
                    VocabStore.upsert(ctx, w, ph, mTxt);
                }
                hidePopupOverlay.run();
                refreshVocabButtons.run();
                refreshTapChipStyles.run();
                showVocabBanner.show(true, false,
                        (existing != null ? "✓ 已更新生词「" : "✓ 已加入生词本「") + w + "」",
                        mTxt.isEmpty() ? "✨ AI补释义" : "编辑",
                        mTxt.isEmpty() ? () -> {
                            pendingVocabAutoSyncWord[0] = w;
                            if (explainLauncherRef[0] != null) {
                                explainLauncherRef[0].launch(OcrRouter.EXPLAIN_MODE_VOCAB, w);
                            }
                        } : () -> showVocabQuickEditorRef[0].run(w),
                        "查看词本", openVocabBook, 4800L);
            });
            actRow.addView(btnSavePop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 30)));
            popupList.addView(actRow, UiKit.matchWrap(ctx, 12));

            activePopupTag[0] = "vocab";
            popupOverlay.setVisibility(View.VISIBLE);
        };
        final StringAction showVocabQuickEditor = showVocabQuickEditorRef[0];

        // 存入生词本操作（带触觉/动效、按钮变色、内嵌反馈条、过长自动切点词与 AI 自动补全释义）
        final java.util.function.Consumer<View> handleVocabClick = anchor -> {
            if (anchor != null) {
                try {
                    anchor.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                } catch (Throwable ignored) {
                }
                anchor.animate().cancel();
                anchor.animate().scaleX(1.08f).scaleY(1.08f).setDuration(85L)
                        .withEndAction(() -> anchor.animate().scaleX(1f).scaleY(1f).setDuration(110L).start())
                        .start();
            }

            final String word = getVocabCandidateWord.get();
            if (word.isEmpty()) {
                showVocabBanner.show(false, true, "请先点选或选中要收藏的单词/短语",
                        "👆 点词", () -> { if (enterTapWordModeRef[0] != null) enterTapWordModeRef[0].run(); },
                        "手动添加", () -> showVocabQuickEditor.run(""), 4500L);
                return;
            }
            if (word.length() > 80) {
                if (!explainShowing[0] && !tapWordMode[0] && enterTapWordModeRef[0] != null) {
                    enterTapWordModeRef[0].run();
                    showVocabBanner.show(false, true, "全文较长，已切至点词模式：轻点词块后再收藏",
                            "手动添加", () -> showVocabQuickEditor.run(""),
                            null, null, 6000L);
                } else {
                    showVocabBanner.show(false, true, "选中内容超过 80 字，请选具体单词或短语",
                            explainShowing[0] ? "👆 去点词" : null,
                            explainShowing[0] ? () -> {
                                if (exitExplainRef[0] != null) exitExplainRef[0].run();
                                if (enterTapWordModeRef[0] != null) enterTapWordModeRef[0].run();
                            } : null,
                            "手动添加", () -> showVocabQuickEditor.run(""), 5000L);
                }
                return;
            }

            final VocabStore.Entry existing = VocabStore.findByWord(ctx, word);
            final boolean isSameExplain = word.equalsIgnoreCase(VocabStore.normalizeWord(lastExplainSourceRef[0]));
            String explainForWord = isSameExplain ? lastExplainResultRef[0] : "";
            String[] meta = VocabStore.parseWordMetaFromExplain(word, explainForWord);
            boolean hasRicherMeta = existing != null && (
                    (!meta[0].isEmpty() && existing.phonetic.isEmpty())
                            || (!meta[1].isEmpty() && (existing.meaning.isEmpty() || !meta[1].equals(existing.meaning))));

            if (existing != null && !hasRicherMeta) {
                if (explaining[0] && isSameExplain) {
                    pendingVocabAutoSyncWord[0] = word;
                    showVocabBanner.show(false, false, "「" + word + "」已在生词本，讲解完成后自动同步释义",
                            "查看词本", openVocabBook, null, null, 4500L);
                    return;
                }
                // 防误双击：刚添加完 600ms 内重复点击仅保活成功提示，不误弹编辑框
                if (word.equalsIgnoreCase(lastJustSavedWord[0]) && System.currentTimeMillis() - lastJustSavedAt[0] < 600L) {
                    return;
                }
                showVocabQuickEditor.run(word);
                return;
            }

            boolean isNew = VocabStore.upsert(ctx, word, meta[0], meta[1]);
            lastJustSavedWord[0] = word;
            lastJustSavedAt[0] = System.currentTimeMillis();
            if (explaining[0] && isSameExplain) {
                pendingVocabAutoSyncWord[0] = word;
            }
            refreshVocabButtons.run();
            refreshTapChipStyles.run();

            int totalCount = VocabStore.countTotal(ctx);
            if (isNew) {
                if (!meta[1].isEmpty()) {
                    String msg = "✓ 已加入生词本「" + word + "」"
                            + (meta[0].isEmpty() ? "" : " " + meta[0])
                            + "（共 " + totalCount + " 词）";
                    showVocabBanner.show(true, false, msg,
                            "编辑", () -> showVocabQuickEditor.run(word),
                            "查看词本", openVocabBook, 5000L);
                } else if (explaining[0] && isSameExplain) {
                    showVocabBanner.show(true, false, "✓ 已加入生词本「" + word + "」，讲解完自动补释义",
                            "编辑", () -> showVocabQuickEditor.run(word),
                            "查看词本", openVocabBook, 5000L);
                } else {
                    showVocabBanner.show(true, false, "✓ 已加入生词本「" + word + "」（暂无释义）",
                            "✨ AI补释义", () -> {
                                pendingVocabAutoSyncWord[0] = word;
                                if (explainLauncherRef[0] != null) {
                                    explainLauncherRef[0].launch(OcrRouter.EXPLAIN_MODE_VOCAB, word);
                                }
                            },
                            "查看词本", openVocabBook, 5500L);
                }
            } else {
                showVocabBanner.show(true, false, "✓ 已同步音标与释义至「" + word + "」",
                        "编辑", () -> showVocabQuickEditor.run(word),
                        "查看词本", openVocabBook, 4800L);
            }
        };

        btnAddVocab.setOnClickListener(handleVocabClick::accept);
        btnSaveExplainVocab.setOnClickListener(handleVocabClick::accept);
        btnTapVocab.setOnClickListener(handleVocabClick::accept);

        View.OnLongClickListener openQuickEditorLongClick = v -> {
            showVocabQuickEditor.run(getVocabCandidateWord.get());
            return true;
        };
        btnAddVocab.setOnLongClickListener(openQuickEditorLongClick);
        btnSaveExplainVocab.setOnLongClickListener(openQuickEditorLongClick);
        btnTapVocab.setOnLongClickListener(openQuickEditorLongClick);

        etResult.setOnTouchListener((v, event) -> {
            int act = event.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                if (!controller.isFocusable()) {
                    controller.setFocusable(true);
                }
            } else if (act == MotionEvent.ACTION_UP) {
                if (!controller.isFocusable()) {
                    controller.setFocusable(true);
                }
                v.post(() -> {
                    v.requestFocus();
                    try {
                        InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) {
                            imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
                        }
                    } catch (Throwable ignored) {
                    }
                });
                mainHandler.postDelayed(refreshVocabButtons, 120L);
            }
            return false;
        });

        refreshVocabButtons.run();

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
                        : (ModelStore.PROVIDER_GOOGLE.equals(prov.id) ? "#EA4335"
                        : (ModelStore.PROVIDER_SILICONFLOW.equals(prov.id) ? "#0D9488"
                        : (ModelStore.PROVIDER_ZHIPU.equals(prov.id) ? "#4F46E5" : "#64748B")));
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
                                if (OcrRouter.isExplicitNoTextResponse(raw)) {
                                    throw new Exception("模型判断图片中无文字内容");
                                }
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
            releaseWindowFocus.run();
            hidePopupOverlay.run();
            boolean show = modelMenuOverlay.getVisibility() != View.VISIBLE;
            modelMenuOverlay.setVisibility(show ? View.VISIBLE : View.GONE);
            tvModelChip.setText(currentShortRef[0] + (show ? " ▴" : " ▾"));
        });

        rootContainer.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                releaseWindowFocus.run();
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
                refreshVocabButtons.run();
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
            refreshVocabButtons.run();
        };
        exitExplainRef[0] = exitExplainView;

        // 统一起动 SSE 流式解析（支持三角色译/释、英语词汇/词根、英语长难句拆解）
        final ExplainLauncher launchStreamingExplain = (mode, explicitSrc) -> {
            releaseWindowFocus.run();
            final int mySeq = ++explainSeq[0];
            if (explaining[0]) {
                disconnectInBackground(retryConnRef.getAndSet(null));
            }
            final String src = (explicitSrc != null && !explicitSrc.trim().isEmpty())
                    ? explicitSrc.trim()
                    : getSelectedOrAll.get();
            if (src.isEmpty()) return;
            OcrRouter.Route route = OcrRouter.findRouteByKey(currentRouteKeyRef[0], cfg);
            if (route == null) {
                List<OcrRouter.Route> cands = OcrRouter.buildCandidateRoutes(cfg, true);
                for (OcrRouter.Route c : cands) {
                    if (!c.dedicatedOcr) { route = c; break; }
                }
            }
            if (route == null) {
                showVocabBanner.show(false, true, "请先配置至少一个通用模型才能使用 AI 讲解",
                        null, null, null, null, 4000L);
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
            refreshVocabButtons.run();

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
                            showVocabBanner.show(false, true, result, null, null, null, null, 5000L);
                        } else {
                            tvExplain.setText(lastExplainResultRef[0] + "\n\n[" + result + "]");
                        }
                        return;
                    }
                    lastExplainResultRef[0] = result;
                    tvExplain.setText(result.isEmpty() ? "（模型未返回内容）" : result);

                    // 若该词等待自动补全释义，或已在生词本中但缺少释义，自动静默同步并给出明确反馈
                    final String normSrc = VocabStore.normalizeWord(src);
                    if (!normSrc.isEmpty() && normSrc.length() <= 80 && !result.trim().isEmpty()) {
                        VocabStore.Entry saved = VocabStore.findByWord(ctx, normSrc);
                        boolean wantAutoSync = normSrc.equalsIgnoreCase(pendingVocabAutoSyncWord[0])
                                || (mode == OcrRouter.EXPLAIN_MODE_VOCAB && saved != null && saved.meaning.isEmpty());
                        if (wantAutoSync) {
                            String[] meta = VocabStore.parseWordMetaFromExplain(normSrc, result);
                            if (!meta[0].isEmpty() || !meta[1].isEmpty()) {
                                VocabStore.upsert(ctx, normSrc, meta[0], meta[1]);
                                pendingVocabAutoSyncWord[0] = "";
                                refreshTapChipStyles.run();
                                showVocabBanner.show(true, false,
                                        "✨ 已自动补全生词「" + normSrc + "」的音标与释义",
                                        "编辑", () -> showVocabQuickEditor.run(normSrc),
                                        "查看词本", openVocabBook, 5000L);
                            }
                        }
                    }
                    refreshVocabButtons.run();
                });
            }).start();
        };
        explainLauncherRef[0] = launchStreamingExplain;
        final java.util.function.IntConsumer startStreamingExplain = mode -> launchStreamingExplain.launch(mode, null);

        // 🕘 最近识别历史浮层面板（支持再次点击切换关闭 + 顶部 ✕ + 底部返回）
        btnHistory.setOnClickListener(v -> {
            releaseWindowFocus.run();
            if (popupOverlay.getVisibility() == View.VISIBLE && "history".equals(activePopupTag[0])) {
                hidePopupOverlay.run();
                return;
            }
            hideModelMenu.run();
            popupList.removeAllViews();
            List<OcrHistoryStore.Entry> list = OcrHistoryStore.getAll();

            LinearLayout head = new LinearLayout(ctx);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(UiKit.text(ctx, "🕘 最近识别历史（最多 10 条）", 13f, UiKit.textMain(ctx), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (!list.isEmpty()) {
                TextView btnClr = UiKit.text(ctx, "清空", 12f, UiKit.redText(ctx), true);
                btnClr.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 8), dp(ctx, 2));
                btnClr.setOnClickListener(cv -> {
                    OcrHistoryStore.clear();
                    btnHistory.setText("🕘 历史(0)");
                    PhraseDockManager.refreshHistoryShortcut();
                    hidePopupOverlay.run();
                });
                head.addView(btnClr);
            }
            TextView btnCloseHist = UiKit.text(ctx, "✕", 14.5f, UiKit.textMuted(ctx), true);
            btnCloseHist.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
            btnCloseHist.setOnClickListener(cv -> hidePopupOverlay.run());
            head.addView(btnCloseHist);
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
                        hidePopupOverlay.run();
                    });
                    popupList.addView(row, UiKit.matchWrap(ctx, i == 0 ? 8 : 6));
                }
            }
            LinearLayout histFoot = new LinearLayout(ctx);
            histFoot.setOrientation(LinearLayout.HORIZONTAL);
            histFoot.setGravity(Gravity.END);
            Button btnHistBack = UiKit.pillButton(ctx, "返回", UiKit.bgSubtle(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
            btnHistBack.setTextSize(11.5f);
            btnHistBack.setOnClickListener(bv -> hidePopupOverlay.run());
            histFoot.addView(btnHistBack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 28)));
            popupList.addView(histFoot, UiKit.matchWrap(ctx, 10));

            activePopupTag[0] = "history";
            popupOverlay.setVisibility(View.VISIBLE);
        });

        // 🎭 AI 讲解角色切换面板（语言老师 / 医考辅学 / 考公行测；支持再次点击关闭 + 顶部 ✕ + 底部返回）
        final String[] roleDescs = {
                "中英文翻译 · 生词音标例句 · 成语近义词",
                "提炼病例题眼 · 首选诊断机制 · 易混鉴别与口诀",
                "言语语境切入 · 成语侧重搭配 · 逻辑设错陷阱"
        };
        final Runnable showRolePicker = () -> {
            releaseWindowFocus.run();
            if (popupOverlay.getVisibility() == View.VISIBLE && "role".equals(activePopupTag[0])) {
                hidePopupOverlay.run();
                return;
            }
            hideModelMenu.run();
            popupList.removeAllViews();

            LinearLayout roleHead = new LinearLayout(ctx);
            roleHead.setOrientation(LinearLayout.HORIZONTAL);
            roleHead.setGravity(Gravity.CENTER_VERTICAL);
            roleHead.addView(UiKit.text(ctx, "🎭 选择「译/释」AI 角色", 13.5f, UiKit.textMain(ctx), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView btnCloseRole = UiKit.text(ctx, "✕", 14.5f, UiKit.textMuted(ctx), true);
            btnCloseRole.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
            btnCloseRole.setOnClickListener(cv -> hidePopupOverlay.run());
            roleHead.addView(btnCloseRole);
            popupList.addView(roleHead, UiKit.matchWrap(ctx, 0));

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
                    hidePopupOverlay.run();
                    if (explainShowing[0]) {
                        startStreamingExplain.accept(OcrRouter.EXPLAIN_MODE_GENERAL);
                    } else {
                        Toast.makeText(ctx, "已切换为「" + OcrRouter.getExplainRoleName(rIdx) + "」", Toast.LENGTH_SHORT).show();
                    }
                });
                popupList.addView(row, UiKit.matchWrap(ctx, i == 0 ? 8 : 6));
            }
            LinearLayout roleFoot = new LinearLayout(ctx);
            roleFoot.setOrientation(LinearLayout.HORIZONTAL);
            roleFoot.setGravity(Gravity.END);
            Button btnRoleBack = UiKit.pillButton(ctx, "返回", UiKit.bgSubtle(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
            btnRoleBack.setTextSize(11.5f);
            btnRoleBack.setOnClickListener(bv -> hidePopupOverlay.run());
            roleFoot.addView(btnRoleBack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 28)));
            popupList.addView(roleFoot, UiKit.matchWrap(ctx, 10));

            activePopupTag[0] = "role";
            popupOverlay.setVisibility(View.VISIBLE);
        };
        btnRoleChip.setOnClickListener(v -> showRolePicker.run());
        btnExplainRoleSwitch.setOnClickListener(v -> showRolePicker.run());

        // 点词切换按钮
        final java.util.function.Consumer<Boolean> setTapWordMode = enable -> {
            releaseWindowFocus.run();
            if (explainShowing[0]) {
                exitExplainView.run();
            }
            tapWordMode[0] = enable;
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
            refreshVocabButtons.run();
        };
        enterTapWordModeRef[0] = () -> setTapWordMode.accept(true);
        btnTapWord.setOnClickListener(v -> setTapWordMode.accept(!tapWordMode[0]));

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
            releaseWindowFocus.run();
            hideModelMenu.run();
            popupList.removeAllViews();

            LinearLayout aiHead = new LinearLayout(ctx);
            aiHead.setOrientation(LinearLayout.HORIZONTAL);
            aiHead.setGravity(Gravity.CENTER_VERTICAL);
            aiHead.addView(UiKit.text(ctx, "🚀 切换快捷跳转 AI（点击直达）", 13f, UiKit.textMain(ctx), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView btnCloseAi = UiKit.text(ctx, "✕", 14.5f, UiKit.textMuted(ctx), true);
            btnCloseAi.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
            btnCloseAi.setOnClickListener(cv -> hidePopupOverlay.run());
            aiHead.addView(btnCloseAi);
            popupList.addView(aiHead, UiKit.matchWrap(ctx, 0));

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
                    hidePopupOverlay.run();
                    String edited = etResult.getText().toString().trim();
                    copyText(ctx, edited, null);
                    AiTargetStore.launch(ctx, t, "已切换默认 AI 为 " + t.label + " 并复制");
                    closeWindow.run();
                });
                popupList.addView(row, UiKit.matchWrap(ctx, i == 0 ? 8 : 6));
            }
            LinearLayout aiFoot = new LinearLayout(ctx);
            aiFoot.setOrientation(LinearLayout.HORIZONTAL);
            aiFoot.setGravity(Gravity.END);
            Button btnAiBack = UiKit.pillButton(ctx, "返回", UiKit.bgSubtle(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
            btnAiBack.setTextSize(11.5f);
            btnAiBack.setOnClickListener(bv -> hidePopupOverlay.run());
            aiFoot.addView(btnAiBack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 28)));
            popupList.addView(aiFoot, UiKit.matchWrap(ctx, 10));

            activePopupTag[0] = "ai_target";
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

        // 最小化贴边 / 还原逻辑
        final Runnable minimizeWindow = () -> {
            if (dismissed[0] || minimized[0]) return;
            minimized[0] = true;
            savedExpandedBounds[0] = controller.getX();
            savedExpandedBounds[1] = controller.getY();
            savedExpandedBounds[2] = controller.getWidth();
            savedExpandedBounds[3] = controller.getHeight();

            releaseWindowFocus.run();
            hideModelMenu.run();
            hidePopupOverlay.run();

            card.setVisibility(View.GONE);
            minimizedPill.setVisibility(View.VISIBLE);

            int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            minimizedPill.measure(spec, spec);
            int pillW = Math.max(minimizedPill.getMeasuredWidth(), dp(ctx, 96));
            int pillH = Math.max(minimizedPill.getMeasuredHeight(), dp(ctx, 36));
            boolean snapRight = (savedExpandedBounds[0] + savedExpandedBounds[2] / 2) > (screenW / 2);
            int targetX = snapRight ? Math.max(0, screenW - pillW - dp(ctx, 4)) : dp(ctx, 4);
            int targetY = clamp(savedExpandedBounds[1], statusBarH + dp(ctx, 4), Math.max(statusBarH + dp(ctx, 4), screenH - pillH - dp(ctx, 16)));
            controller.update(targetX, targetY, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        };
        minimizeWindowRef[0] = minimizeWindow;

        final Runnable expandWindow = () -> {
            if (dismissed[0] || !minimized[0]) return;
            minimized[0] = false;
            minimizedPill.setVisibility(View.GONE);
            card.setVisibility(View.VISIBLE);

            int w = savedExpandedBounds[2] > 0 ? savedExpandedBounds[2] : dp(ctx, 340);
            int h = savedExpandedBounds[3] > 0 ? savedExpandedBounds[3] : dp(ctx, 320);
            int peek = dp(ctx, 44);
            int rx = clamp(savedExpandedBounds[0], -w + peek, screenW - peek);
            int ry = clamp(savedExpandedBounds[1], statusBarH, screenH - dp(ctx, 42));
            controller.update(rx, ry, w, h);
        };

        final int minTouchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        minimizedPill.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (!minimized[0] || dismissed[0]) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = controller.getX();
                        startY = controller.getY();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (!dragging && (Math.abs(dx) > minTouchSlop || Math.abs(dy) > minTouchSlop)) {
                            dragging = true;
                        }
                        if (dragging) {
                            int pw = Math.max(v.getWidth(), dp(ctx, 96));
                            int ph = Math.max(v.getHeight(), dp(ctx, 36));
                            int nx = clamp(startX + Math.round(dx), 0, Math.max(0, screenW - pw));
                            int ny = clamp(startY + Math.round(dy), statusBarH, Math.max(statusBarH, screenH - ph));
                            controller.update(nx, ny, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!dragging) {
                            expandWindow.run();
                        } else {
                            int pw = Math.max(v.getWidth(), dp(ctx, 96));
                            boolean right = (controller.getX() + pw / 2) > (screenW / 2);
                            int snapX = right ? Math.max(0, screenW - pw - dp(ctx, 4)) : dp(ctx, 4);
                            controller.update(snapX, controller.getY(), ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });

        // 顶部拖动并记忆位置（支持最大限度移出左/右/下边缘，仅留 44dp 把手方便拉回；双击顶栏快速最小化）
        final GestureDetector headerDoubleTap = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                minimizeWindow.run();
                return true;
            }
        });
        View.OnTouchListener windowDragListener = new View.OnTouchListener() {
            private float startRawX, startRawY;
            private int startX, startY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (v == header) {
                    headerDoubleTap.onTouchEvent(event);
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        releaseWindowFocus.run();
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startX = controller.getX();
                        startY = controller.getY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = Math.round(event.getRawX() - startRawX);
                        int dy = Math.round(event.getRawY() - startRawY);
                        if (!dragged && (Math.abs(dx) > minTouchSlop || Math.abs(dy) > minTouchSlop)) {
                            dragged = true;
                        }
                        if (dragged) {
                            int peek = dp(ctx, 44);
                            int minX = -controller.getWidth() + peek;
                            int maxX = screenW - peek;
                            int minY = statusBarH;
                            int maxY = screenH - dp(ctx, 42);
                            controller.update(
                                    clamp(startX + dx, minX, maxX),
                                    clamp(startY + dy, minY, maxY),
                                    controller.getWidth(),
                                    controller.getHeight());
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (dragged) {
                            controller.saveBounds();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        };
        header.setOnTouchListener(windowDragListener);
        tvCount.setOnTouchListener(windowDragListener);

        // 右下角缩放并记忆尺寸
        resizeGrip.setOnTouchListener(new View.OnTouchListener() {
            private float startRawX, startRawY;
            private int startW, startH;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        releaseWindowFocus.run();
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

        rootContainer.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootContainer.addView(minimizedPill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return rootContainer;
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

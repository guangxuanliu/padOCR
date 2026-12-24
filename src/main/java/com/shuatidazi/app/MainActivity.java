package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.AppPrefs;
import com.shuatidazi.app.core.CrashReporter;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.model.EncodedImage;
import com.shuatidazi.app.verify.VerifyWindowHost;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 透明调度入口 Activity（分享图片 / Alt+A 区域截屏直达 / 磁贴触发 / 历史回看）。
 * 核对浮窗完整实现已拆至 com.shuatidazi.app.verify.* 包。
 */
public class MainActivity extends Activity {
    public static final String PREFS = AppPrefs.NAME;
    public static final String KEY_ENABLE_ALT_A = "enable_alt_a_screenshot";
    public static final String KEY_ENABLE_PHRASE_DOCK = "enable_phrase_dock";
    public static final String KEY_HIDE_FROM_RECENTS = "hide_from_recents";
    public static final String EXTRA_LOCAL_IMAGE_PATH = "local_image_path";
    public static final String EXTRA_DIRECT_OCR = "direct_ocr";
    public static final String EXTRA_TRIGGER_AREA_SCREENSHOT = "trigger_area_screenshot";
    public static final String EXTRA_REOPEN_HISTORY = "reopen_ocr_history";
    public static final String AI_STUDIO_URL = "https://aistudio.google.com/prompts/new_chat";

    public static final String KEY_SHOW_VERIFY = "show_verify_dialog";
    public static final String KEY_AUTO_FALLBACK = "auto_fallback_model";
    private static final int REQ_CONFIGURE = 3001;

    private volatile boolean isCancelled = false;
    private final AtomicReference<HttpURLConnection> activeConnRef = new AtomicReference<>();
    private Uri pendingImageUri;
    private String pendingLocalPath;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReporter.install(this);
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

    private void openConfigThenContinue(Uri imageUri, String localPath) {
        pendingImageUri = imageUri;
        pendingLocalPath = localPath;
        Toast.makeText(this, "请先填写至少一个平台的 API Key", Toast.LENGTH_LONG).show();
        startActivityForResult(new Intent(this, OcrSettingsActivity.class), REQ_CONFIGURE);
    }

    @Override
    protected void onDestroy() {
        isCancelled = true;
        AppExecutors.disconnectQuietly(activeConnRef.getAndSet(null));
        VerifyWindowHost.onHostActivityDestroyed();
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (keyCode == android.view.KeyEvent.KEYCODE_ESCAPE
                || keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            if (VerifyWindowHost.handleEscape()) return true;
            isCancelled = true;
            AppExecutors.disconnectQuietly(activeConnRef.getAndSet(null));
            finish();
            return true;
        }
        return super.onKeyDown(keyCode, event);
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
        AppExecutors.runIo(() -> {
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
        });
    }

    private void handleIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(EXTRA_TRIGGER_AREA_SCREENSHOT, false)) {
            final Context app = getApplicationContext();
            finish();
            overridePendingTransition(0, 0);
            AppExecutors.postMainDelayed(
                    () -> ShortcutAccessibilityService.triggerAreaScreenshotFromUi(app), 360L);
            return;
        }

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
            VerifyWindowHost.show(this, latest.text, route, null, cfg0);
            return;
        }

        OcrRouter.Config cfg = OcrRouter.loadConfig(this);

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
        card.addView(buildChooserRow("✂", UiKit.isDark(this) ? "#2E1065" : "#F5F3FF", UiKit.isDark(this) ? "#C4B5FD" : "#6D28D9",
                "裁剪选区", "先框选题目区域再处理", v -> {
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
        AppExecutors.runIo(() -> {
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
        });
    }

    static int[] computeOcrTargetSize(int w, int h) {
        if (w <= 0 || h <= 0) return new int[]{Math.max(1, w), Math.max(1, h)};
        final int maxSide = 4096;
        final long maxArea = 4_200_000L;
        if (w <= 2560 && h <= 2560 && (long) w * h <= maxArea) {
            return new int[]{w, h};
        }
        float sideRatio = Math.min((float) maxSide / w, (float) maxSide / h);
        float areaRatio = (float) Math.sqrt((double) maxArea / ((double) w * h));
        float ratio = Math.min(1f, Math.min(sideRatio, areaRatio));
        return new int[]{
                Math.max(1, Math.round(w * ratio)),
                Math.max(1, Math.round(h * ratio))
        };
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

        int w = raw.getWidth();
        int h = raw.getHeight();
        int[] target = computeOcrTargetSize(w, h);
        Bitmap scaled = raw;
        if (target[0] != w || target[1] != h) {
            scaled = Bitmap.createScaledBitmap(raw, target[0], target[1], true);
            if (scaled != raw) raw.recycle();
        }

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
        if (pngBytes.length <= 2000 * 1024) {
            padded.recycle();
            return new EncodedImage("image/png", pngBytes);
        }

        ByteArrayOutputStream jpgOut = new ByteArrayOutputStream();
        padded.compress(Bitmap.CompressFormat.JPEG, 95, jpgOut);
        padded.recycle();
        return new EncodedImage("image/jpeg", jpgOut.toByteArray());
    }

    private void startOcr(final Uri imageUri, final String localPath, final OcrRouter.Config cfg) {
        isCancelled = false;
        SharedPreferences sp = AppPrefs.get(this);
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
                    AppExecutors.disconnectQuietly(activeConnRef.getAndSet(null));
                    finish();
                });

        AppExecutors.runNetwork(() -> {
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
                    if (authFailedProviders.contains(currentRoute.providerId)) continue;

                    if (i > 0) {
                        runOnUiThread(() -> {
                            if (loadingHud.isShowing()) {
                                loadingHud.setMessage("切换通道 · " + currentRoute.shortLabel);
                            }
                        });
                    }
                    // 有其他备用候选时遇到 503 立即切换并进入熔断冷却；若是最后一个候选则短退避重试一次
                    boolean isLastCandidate = (i == candidates.size() - 1);
                    try {
                        String rawText = OcrRouter.callRoute(
                                image, currentRoute, cfg, activeConnRef, () -> isCancelled, isLastCandidate);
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
                        VerifyWindowHost.show(MainActivity.this, finalResult, finalRoute, image, cfg);
                    } else {
                        UiUtils.copyText(MainActivity.this, finalResult, "已复制 · " + finalRoute.shortLabel);
                        AppExecutors.postMainDelayed(this::finish, 220L);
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
        });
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
        btnCopy.setOnClickListener(v -> UiUtils.copyText(MainActivity.this, errorText, "已复制错误信息"));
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

    // ---- 保留兼容门面，委托至 core/* 工具类 ----

    public static Button createActionButton(Context ctx, String text, String bgColor, String textColor) {
        return UiKit.button(ctx, text, bgColor, textColor);
    }

    public static void installCrashHandler(Context ctx) {
        CrashReporter.install(ctx);
    }

    public static void showLastCrashIfAny(final Activity act) {
        CrashReporter.showLastCrashIfAny(act);
    }

    public static void copyText(Context ctx, String text, String toastMsg) {
        UiUtils.copyText(ctx, text, toastMsg);
    }

    public static int dp(Context ctx, int value) {
        return UiUtils.dp(ctx, value);
    }

    public static int clamp(int val, int min, int max) {
        return UiUtils.clamp(val, min, max);
    }

    public static int getStatusBarHeight(Context ctx) {
        return UiUtils.getStatusBarHeight(ctx);
    }
}

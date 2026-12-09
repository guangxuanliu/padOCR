package com.fenbi.zhipuocr;

import android.app.Activity;
import android.app.AlertDialog;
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
    public static final String KEY_ENABLE_PHRASE_DOCK = "enable_phrase_dock";
    public static final String EXTRA_LOCAL_IMAGE_PATH = "local_image_path";
    public static final String EXTRA_DIRECT_OCR = "direct_ocr";
    public static final String AI_STUDIO_URL = "https://aistudio.google.com/prompts/new_chat";

    private static final String KEY_SHOW_VERIFY = "show_verify_dialog";
    private static final String KEY_AUTO_FALLBACK = "auto_fallback_model";
    private static final int REQ_MANAGE_MODELS = 3001;

    private static View activeOverlayView;
    private static WindowManager activeOverlayWm;

    private volatile boolean isCancelled = false;
    private final AtomicReference<HttpURLConnection> activeConnRef = new AtomicReference<>();
    private Button btnOverlayPerm;
    private Button btnA11yPerm;
    private Runnable refreshConfigDialogCallback;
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
        refreshPermissionButtons();
        PhraseDockManager.syncWithPreference(getApplicationContext());
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MANAGE_MODELS && refreshConfigDialogCallback != null) {
            refreshConfigDialogCallback.run();
        }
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

    private String getAppVersionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Exception ignored) {
        }
        return "1.7";
    }

    private void refreshPermissionButtons() {
        if (btnOverlayPerm != null) {
            if (Settings.canDrawOverlays(this)) {
                btnOverlayPerm.setText("✅ 悬浮窗权限已开启（非模态浮窗 + 常用语悬浮球）");
            } else {
                btnOverlayPerm.setText("🔓 开启悬浮窗权限（非模态浮窗 + 常用语悬浮球）");
            }
        }
        if (btnA11yPerm != null) {
            if (ShortcutAccessibilityService.isRunning()) {
                btnA11yPerm.setText("✅ 无障碍快捷键已运行（Alt+A 区域截屏）");
            } else {
                btnA11yPerm.setText("♿ 开启无障碍服务（启用 Alt+A 全局区域截屏）");
            }
        }
    }

    private void handleIntent(Intent intent) {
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
                    showConfigDialog(null, localPath);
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
            showConfigDialog(null, null);
        }
    }

    private void showModeChooserDialog(final Uri imageUri, final OcrRouter.Config cfg) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(this, 18);
        box.setPadding(pad, dp(this, 14), pad, dp(this, 8));

        Button btnOcr = createActionButton(this, "📝 文字提取（自动优选多模型识别）", "#2563EB", "#FFFFFF");
        btnOcr.setTextSize(15);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(this, 50));
        lp1.bottomMargin = dp(this, 12);
        box.addView(btnOcr, lp1);

        Button btnCropFirst = createActionButton(this, "✂️ 先裁剪再处理（框选题目区域）", "#4F46E5", "#FFFFFF");
        btnCropFirst.setTextSize(15);
        LinearLayout.LayoutParams lpCrop = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(this, 50));
        lpCrop.bottomMargin = dp(this, 12);
        box.addView(btnCropFirst, lpCrop);

        Button btnRedact = createActionButton(this, "🎨 图片处理（遮框/消彩/ABCD印章 · 图推）", "#0F766E", "#FFFFFF");
        btnRedact.setTextSize(15);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(this, 50));
        box.addView(btnRedact, lp2);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("选择题目处理方式")
                .setView(box)
                .setNegativeButton("取消", (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .create();

        btnOcr.setOnClickListener(v -> {
            dialog.dismiss();
            if (!cfg.hasAnyConfiguredProvider()) {
                showConfigDialog(imageUri, null);
            } else {
                startOcr(imageUri, null, cfg);
            }
        });

        btnCropFirst.setOnClickListener(v -> {
            dialog.dismiss();
            launchCropFromUri(imageUri);
        });

        btnRedact.setOnClickListener(v -> {
            dialog.dismiss();
            Intent redactIntent = new Intent(this, RedactActivity.class);
            redactIntent.setData(imageUri);
            redactIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(redactIntent);
            finish();
        });

        dialog.show();
    }

    private void launchCropFromUri(final Uri imageUri) {
        final AlertDialog loading = new AlertDialog.Builder(this)
                .setMessage("⏳ 正在加载图片...")
                .setCancelable(false)
                .create();
        loading.show();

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
                if (loading.isShowing()) {
                    try {
                        loading.dismiss();
                    } catch (Exception ignored) {
                    }
                }
                if (isFinishing() || isDestroyed()) {
                    if (finalBmp != null && !finalBmp.isRecycled()) finalBmp.recycle();
                    return;
                }
                if (finalBmp == null) {
                    Toast.makeText(MainActivity.this, "❌ 无法读取分享的图片", Toast.LENGTH_SHORT).show();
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

    private void showConfigDialog(final Uri pendingImageUri, final String pendingLocalPath) {
        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final OcrRouter.Config initCfg = OcrRouter.loadConfig(this);

        ScrollView scrollView = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(this, 18);
        layout.setPadding(pad, pad, pad, pad);

        TextView tvRoute = new TextView(this);
        tvRoute.setText("1. 首选识别渠道 / 模型（未配置 Key 的平台自动跳过）:");
        tvRoute.setTypeface(null, Typeface.BOLD);
        layout.addView(tvRoute);

        final List<String> routeKeys = new ArrayList<>();
        final List<String> routeLabels = new ArrayList<>();
        final Spinner spModel = new Spinner(this);
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, routeLabels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spModel.setAdapter(adapter);
        layout.addView(spModel);

        Button btnManageModels = createActionButton(this, "🤖 模型与渠道管理（排序 / 增删 / API 导入导出）", "#2563EB", "#FFFFFF");
        btnManageModels.setTextSize(13.5f);
        LinearLayout.LayoutParams mmParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(this, 42));
        mmParams.topMargin = dp(this, 8);
        layout.addView(btnManageModels, mmParams);

        TextView tvKeysHeader = new TextView(this);
        tvKeysHeader.setText("\n2. 免费视觉平台 API Key（快速填写，留空则自动跳过该平台）:");
        tvKeysHeader.setTypeface(null, Typeface.BOLD);
        layout.addView(tvKeysHeader);

        TextView tvMs = new TextView(this);
        tvMs.setText("\n• 魔搭社区 (ModelScope) 访问令牌:");
        layout.addView(tvMs);
        final EditText etMsKey = new EditText(this);
        etMsKey.setSingleLine(true);
        etMsKey.setHint("ms-...（需在 modelscope.cn 绑定阿里云并完成个人实名）");
        layout.addView(etMsKey);

        TextView tvSf = new TextView(this);
        tvSf.setText("\n• 硅基流动 (SiliconFlow) API Key:");
        layout.addView(tvSf);
        final EditText etSfKey = new EditText(this);
        etSfKey.setSingleLine(true);
        etSfKey.setHint("sk-...（cloud.siliconflow.cn 实名后解锁全部免费模型）");
        layout.addView(etSfKey);

        TextView tvZp = new TextView(this);
        tvZp.setText("\n• 智谱开放平台 (BigModel) API Key:");
        layout.addView(tvZp);
        final EditText etZpKey = new EditText(this);
        etZpKey.setSingleLine(true);
        etZpKey.setHint("粘贴 open.bigmodel.cn 获取的 API Key");
        layout.addView(etZpKey);

        // 自定义 OpenAI 兼容渠道（可折叠）
        ModelStore.ProviderConfig initCustom = initCfg.getProvider(ModelStore.PROVIDER_CUSTOM);
        final boolean hasCustomInit = (initCustom != null && (!initCustom.baseUrl.isEmpty() || !initCustom.apiKey.isEmpty()))
                || initCfg.selectedRouteKey.startsWith(OcrRouter.PROVIDER_CUSTOM + ":");
        final TextView tvCustomToggle = new TextView(this);
        tvCustomToggle.setText((hasCustomInit ? "\n▼ " : "\n▶ ") + "3. 自定义 OpenAI 兼容渠道（可选，如 Gemini 代理）");
        tvCustomToggle.setTextColor(Color.parseColor("#1D4ED8"));
        tvCustomToggle.setTypeface(null, Typeface.BOLD);
        tvCustomToggle.setPadding(0, dp(this, 6), 0, dp(this, 4));
        layout.addView(tvCustomToggle);

        final LinearLayout customBox = new LinearLayout(this);
        customBox.setOrientation(LinearLayout.VERTICAL);
        customBox.setVisibility(hasCustomInit ? View.VISIBLE : View.GONE);

        final EditText etCustomUrl = new EditText(this);
        etCustomUrl.setSingleLine(true);
        etCustomUrl.setHint("Base URL 或完整地址，如 https://api.example.com/v1");
        customBox.addView(etCustomUrl);

        final EditText etCustomModel = new EditText(this);
        etCustomModel.setSingleLine(true);
        etCustomModel.setHint("模型 ID（可在「模型与渠道管理」中添加更多）");
        customBox.addView(etCustomModel);

        final EditText etCustomKey = new EditText(this);
        etCustomKey.setSingleLine(true);
        etCustomKey.setHint("自定义渠道 API Key");
        customBox.addView(etCustomKey);

        layout.addView(customBox);

        tvCustomToggle.setOnClickListener(v -> {
            boolean show = customBox.getVisibility() != View.VISIBLE;
            customBox.setVisibility(show ? View.VISIBLE : View.GONE);
            tvCustomToggle.setText((show ? "\n▼ " : "\n▶ ") + "3. 自定义 OpenAI 兼容渠道（可选，如 Gemini 代理）");
        });

        final Runnable applyKeysToStore = () -> {
            List<ModelStore.ProviderConfig> list = ModelStore.loadProviders(MainActivity.this);
            ModelStore.ProviderConfig msP = ModelStore.findProvider(list, ModelStore.PROVIDER_MODELSCOPE);
            ModelStore.ProviderConfig sfP = ModelStore.findProvider(list, ModelStore.PROVIDER_SILICONFLOW);
            ModelStore.ProviderConfig zpP = ModelStore.findProvider(list, ModelStore.PROVIDER_ZHIPU);
            ModelStore.ProviderConfig cuP = ModelStore.findProvider(list, ModelStore.PROVIDER_CUSTOM);
            if (msP != null) msP.apiKey = etMsKey.getText().toString().trim();
            if (sfP != null) sfP.apiKey = etSfKey.getText().toString().trim();
            if (zpP != null) zpP.apiKey = etZpKey.getText().toString().trim();
            if (cuP != null) {
                cuP.baseUrl = etCustomUrl.getText().toString().trim();
                cuP.apiKey = etCustomKey.getText().toString().trim();
            }
            ModelStore.saveProviders(MainActivity.this, list);

            String cm = etCustomModel.getText().toString().trim();
            if (!cm.isEmpty()) {
                sp.edit().putString(OcrRouter.KEY_CUSTOM_MODEL, cm).apply();
                List<ModelStore.ModelItem> curModels = ModelStore.loadModels(MainActivity.this);
                String rKey = ModelStore.PROVIDER_CUSTOM + ":" + cm;
                if (ModelStore.findModelByRouteKey(curModels, rKey) == null) {
                    curModels.add(new ModelStore.ModelItem(
                            ModelStore.PROVIDER_CUSTOM, cm, cm, "自定义模型",
                            false, false, true, false));
                    ModelStore.saveModels(MainActivity.this, curModels);
                }
            }
        };

        final Runnable bindConfigUi = () -> {
            OcrRouter.Config freshCfg = OcrRouter.loadConfig(MainActivity.this);
            routeKeys.clear();
            routeLabels.clear();
            routeKeys.add(OcrRouter.ROUTE_AUTO);
            routeLabels.add("自动按优先级调度（按「模型与渠道管理」顺序）");
            for (OcrRouter.Route r : OcrRouter.getAllConfiguredRoutes(freshCfg)) {
                routeKeys.add(r.routeKey);
                routeLabels.add(r.displayLabel);
            }
            adapter.notifyDataSetChanged();

            int selIdx = 0;
            for (int i = 0; i < routeKeys.size(); i++) {
                if (routeKeys.get(i).equalsIgnoreCase(freshCfg.selectedRouteKey)) {
                    selIdx = i;
                    break;
                }
            }
            spModel.setSelection(selIdx);

            etMsKey.setText(freshCfg.getApiKeyForProvider(ModelStore.PROVIDER_MODELSCOPE));
            etSfKey.setText(freshCfg.getApiKeyForProvider(ModelStore.PROVIDER_SILICONFLOW));
            etZpKey.setText(freshCfg.getApiKeyForProvider(ModelStore.PROVIDER_ZHIPU));
            ModelStore.ProviderConfig cuP = freshCfg.getProvider(ModelStore.PROVIDER_CUSTOM);
            etCustomUrl.setText(cuP != null ? cuP.baseUrl : "");
            etCustomKey.setText(cuP != null ? cuP.apiKey : "");
            List<OcrRouter.Route> customRoutes = OcrRouter.getRoutesForProvider(freshCfg, ModelStore.PROVIDER_CUSTOM);
            etCustomModel.setText(!customRoutes.isEmpty() ? customRoutes.get(0).modelId : sp.getString(OcrRouter.KEY_CUSTOM_MODEL, ""));
        };

        bindConfigUi.run();
        refreshConfigDialogCallback = bindConfigUi;

        btnManageModels.setOnClickListener(v -> {
            applyKeysToStore.run();
            int pos = spModel.getSelectedItemPosition();
            String selKey = (pos >= 0 && pos < routeKeys.size()) ? routeKeys.get(pos) : OcrRouter.ROUTE_AUTO;
            sp.edit().putString(OcrRouter.KEY_SELECTED_ROUTE, selKey).apply();
            startActivityForResult(new Intent(this, ModelManagerActivity.class), REQ_MANAGE_MODELS);
        });

        final CheckBox cbAutoFallback = new CheckBox(this);
        cbAutoFallback.setText("遇限流/报错自动按优先级切换备用渠道与模型重试");
        cbAutoFallback.setChecked(sp.getBoolean(KEY_AUTO_FALLBACK, true));
        LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fbLp.topMargin = dp(this, 8);
        layout.addView(cbAutoFallback, fbLp);

        final CheckBox cbVerify = new CheckBox(this);
        cbVerify.setText("识别后弹出可拖动/缩放核对浮窗 (推荐)");
        cbVerify.setChecked(sp.getBoolean(KEY_SHOW_VERIFY, true));
        layout.addView(cbVerify);

        final CheckBox cbAltA = new CheckBox(this);
        cbAltA.setText("键盘 Alt + A 全局区域截屏直达软件");
        cbAltA.setChecked(sp.getBoolean(KEY_ENABLE_ALT_A, true));
        layout.addView(cbAltA);

        final CheckBox cbPhraseDock = new CheckBox(this);
        cbPhraseDock.setText("桌面悬浮常用语球（悬停/点击展开，直接插入光标）");
        cbPhraseDock.setChecked(sp.getBoolean(KEY_ENABLE_PHRASE_DOCK, true));
        layout.addView(cbPhraseDock);

        Button btnManagePhrases = createActionButton(this, "💬 管理常用语（编辑 / 排序 / 导入导出）", "#0F766E", "#FFFFFF");
        btnManagePhrases.setTextSize(13.5f);
        LinearLayout.LayoutParams phParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(this, 42));
        phParams.topMargin = dp(this, 10);
        btnManagePhrases.setOnClickListener(v -> startActivity(new Intent(this, PhraseManagerActivity.class)));
        layout.addView(btnManagePhrases, phParams);

        final HealthSettingsUi healthUi = new HealthSettingsUi(this);
        layout.addView(healthUi.getView());

        btnA11yPerm = new Button(this);
        btnA11yPerm.setAllCaps(false);
        btnA11yPerm.setTextSize(12.5f);
        LinearLayout.LayoutParams a11yParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        a11yParams.topMargin = dp(this, 8);
        btnA11yPerm.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                Toast.makeText(this, "请找到「行测提字快捷键」并开启", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "请手动前往 系统设置 - 无障碍 开启", Toast.LENGTH_LONG).show();
            }
        });
        layout.addView(btnA11yPerm, a11yParams);

        btnOverlayPerm = new Button(this);
        btnOverlayPerm.setAllCaps(false);
        btnOverlayPerm.setTextSize(12.5f);
        LinearLayout.LayoutParams permParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        permParams.topMargin = dp(this, 6);
        btnOverlayPerm.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, "请在系统设置中手动开启悬浮窗权限", Toast.LENGTH_LONG).show();
            }
        });
        layout.addView(btnOverlayPerm, permParams);

        refreshPermissionButtons();
        scrollView.addView(layout);

        new AlertDialog.Builder(this)
                .setTitle("行测提字配置 (v" + getAppVersionName() + ")")
                .setView(scrollView)
                .setCancelable(false)
                .setPositiveButton("保存配置", (d, w) -> {
                    refreshConfigDialogCallback = null;
                    applyKeysToStore.run();
                    int pos = spModel.getSelectedItemPosition();
                    String selKey = (pos >= 0 && pos < routeKeys.size()) ? routeKeys.get(pos) : OcrRouter.ROUTE_AUTO;
                    sp.edit()
                            .putString(OcrRouter.KEY_SELECTED_ROUTE, selKey)
                            .putBoolean(KEY_SHOW_VERIFY, cbVerify.isChecked())
                            .putBoolean(KEY_AUTO_FALLBACK, cbAutoFallback.isChecked())
                            .putBoolean(KEY_ENABLE_ALT_A, cbAltA.isChecked())
                            .putBoolean(KEY_ENABLE_PHRASE_DOCK, cbPhraseDock.isChecked())
                            .apply();

                    healthUi.save();
                    PhraseDockManager.syncWithPreference(getApplicationContext());
                    OcrRouter.Config savedCfg = OcrRouter.loadConfig(this);
                    if (cbPhraseDock.isChecked() && !Settings.canDrawOverlays(this)) {
                        Toast.makeText(this, "请先开启悬浮窗权限以显示桌面常用语球", Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "✅ 配置已保存", Toast.LENGTH_SHORT).show();
                    }
                    if ((pendingImageUri != null || pendingLocalPath != null) && savedCfg.hasAnyConfiguredProvider()) {
                        startOcr(pendingImageUri, pendingLocalPath, savedCfg);
                    } else {
                        finish();
                    }
                })
                .setNegativeButton("关闭", (d, w) -> {
                    refreshConfigDialogCallback = null;
                    finish();
                })
                .show();
        showLastCrashIfAny(this);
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
            showConfigDialog(imageUri, localPath);
            return;
        }

        final OcrRouter.Route firstRoute = candidates.get(0);
        final AlertDialog loadingDialog = new AlertDialog.Builder(this)
                .setMessage("🚀 [" + OcrRouter.formatTitleTag(firstRoute) + "] 正在提取文字...")
                .setCancelable(false)
                .setNegativeButton("取消", (d, w) -> {
                    isCancelled = true;
                    disconnectInBackground(activeConnRef.getAndSet(null));
                    finish();
                })
                .create();
        loadingDialog.show();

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
                            if (loadingDialog.isShowing()) {
                                loadingDialog.setMessage("⚠️ 通道繁忙/受限，切换 [" + OcrRouter.formatTitleTag(currentRoute) + "] 重试中...");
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
                    if (loadingDialog.isShowing()) loadingDialog.dismiss();
                    if (showVerify) {
                        showFloatingVerifyWindow(finalResult, finalRoute, image, cfg);
                    } else {
                        copyText(MainActivity.this, finalResult, "✅ [" + OcrRouter.formatTitleTag(finalRoute) + "] 已自动复制到剪贴板！");
                        new Handler(Looper.getMainLooper()).postDelayed(this::finish, 220);
                    }
                });
            } catch (Exception e) {
                if (isCancelled) return;
                final String errMsg = (e.getMessage() != null && !e.getMessage().trim().isEmpty())
                        ? e.getMessage().trim()
                        : e.getClass().getSimpleName();
                runOnUiThread(() -> {
                    if (loadingDialog.isShowing()) loadingDialog.dismiss();
                    if (isFinishing() || isDestroyed()) return;
                    showCopyableErrorDialog("文字识别失败", errMsg);
                });
            }
        }).start();
    }

    private void showCopyableErrorDialog(String title, final String errorText) {
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(errorText);
        tv.setTextSize(13.5f);
        tv.setTextColor(Color.parseColor("#B91C1C"));
        tv.setTextIsSelectable(true);
        int pad = dp(this, 18);
        tv.setPadding(pad, dp(this, 12), pad, dp(this, 12));
        sv.addView(tv);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("❌ " + title)
                .setView(sv)
                .setPositiveButton("📋 复制错误信息", null)
                .setNegativeButton("关闭", (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .create();
        dlg.show();
        Button copyBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
        if (copyBtn != null) {
            copyBtn.setOnClickListener(v -> copyText(MainActivity.this, errorText, "✅ 已复制错误信息"));
        }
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
        final String[] currentTitleRef = {OcrRouter.formatTitleTag(usedRoute)};
        final String[] currentRouteKeyRef = {usedRoute.routeKey};
        final String[] lastStatusCopyRef = {""};
        final boolean[] isRetrying = {false};
        final boolean[] dismissed = {false};
        final AtomicReference<HttpURLConnection> retryConnRef = new AtomicReference<>();

        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setElevation(dp(ctx, 12));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#FFFFFF"));
        cardBg.setCornerRadius(dp(ctx, 12));
        cardBg.setStroke(dp(ctx, 1), Color.parseColor("#CBD5E1"));
        card.setBackground(cardBg);

        // 1. 顶部拖动标题栏 + 换模型按钮 + 关闭
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 6), dp(ctx, 7));

        GradientDrawable headerBg = new GradientDrawable();
        headerBg.setColor(Color.parseColor("#EFF6FF"));
        float r = dp(ctx, 12);
        headerBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        header.setBackground(headerBg);

        final TextView tvTitle = new TextView(ctx);
        tvTitle.setText("⠿ [" + currentTitleRef[0] + "]");
        tvTitle.setTextColor(Color.parseColor("#1E293B"));
        tvTitle.setTextSize(13f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setSingleLine(true);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnToggleRetry = createActionButton(ctx, "🔄 换模型", "#DBEAFE", "#1D4ED8");
        btnToggleRetry.setTextSize(12);
        btnToggleRetry.setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0);
        LinearLayout.LayoutParams retryBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 28));
        retryBtnLp.rightMargin = dp(ctx, 4);
        header.addView(btnToggleRetry, retryBtnLp);

        Runnable closeWindow = () -> {
            dismissed[0] = true;
            disconnectInBackground(retryConnRef.getAndSet(null));
            controller.dismiss();
        };

        TextView btnClose = new TextView(ctx);
        btnClose.setText("✕");
        btnClose.setTextColor(Color.parseColor("#64748B"));
        btnClose.setTextSize(16);
        btnClose.setGravity(Gravity.CENTER);
        btnClose.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 8), dp(ctx, 2));
        btnClose.setOnClickListener(v -> closeWindow.run());
        header.addView(btnClose);

        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1.5 可折叠的「换模型重识」栏（按渠道分行：魔搭 / 硅基 / 智谱 分开显示）
        final LinearLayout retryPanel = new LinearLayout(ctx);
        retryPanel.setOrientation(LinearLayout.VERTICAL);
        retryPanel.setBackgroundColor(Color.parseColor("#F1F5F9"));
        retryPanel.setVisibility(View.GONE);
        card.addView(retryPanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final LinearLayout retryStatusBar = new LinearLayout(ctx);
        retryStatusBar.setOrientation(LinearLayout.HORIZONTAL);
        retryStatusBar.setGravity(Gravity.CENTER_VERTICAL);
        retryStatusBar.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7));
        retryStatusBar.setVisibility(View.GONE);

        final TextView tvRetryStatus = new TextView(ctx);
        tvRetryStatus.setTextSize(12.5f);
        tvRetryStatus.setTextIsSelectable(true);
        retryStatusBar.addView(tvRetryStatus, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnCopyStatus = createActionButton(ctx, "复制", "#FFFFFF", "#1E293B");
        btnCopyStatus.setTextSize(11.5f);
        btnCopyStatus.setMinWidth(0);
        btnCopyStatus.setMinimumWidth(0);
        btnCopyStatus.setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0);
        btnCopyStatus.setOnClickListener(v -> {
            String toCopy = lastStatusCopyRef[0];
            if (toCopy == null || toCopy.isEmpty()) {
                toCopy = tvRetryStatus.getText().toString();
            }
            copyText(ctx, toCopy, "✅ 已复制状态信息");
        });
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 26));
        csLp.leftMargin = dp(ctx, 6);
        csLp.rightMargin = dp(ctx, 4);
        retryStatusBar.addView(btnCopyStatus, csLp);

        TextView btnCloseStatus = new TextView(ctx);
        btnCloseStatus.setText("✕");
        btnCloseStatus.setTextColor(Color.parseColor("#64748B"));
        btnCloseStatus.setTextSize(14);
        btnCloseStatus.setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
        btnCloseStatus.setOnClickListener(v -> retryStatusBar.setVisibility(View.GONE));
        retryStatusBar.addView(btnCloseStatus);

        card.addView(retryStatusBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. 中间可编辑文本区
        final EditText etResult = new EditText(ctx);
        etResult.setText(initialText);
        etResult.setTextColor(Color.parseColor("#111827"));
        etResult.setTextSize(16.5f);
        etResult.setLineSpacing(dp(ctx, 3), 1.15f);
        etResult.setGravity(Gravity.TOP | Gravity.START);
        etResult.setBackgroundColor(Color.WHITE);
        etResult.setVerticalScrollBarEnabled(true);
        etResult.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        card.addView(etResult, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final List<Button> allModelBtns = new ArrayList<>();
        final List<OcrRouter.Route> allModelRoutes = new ArrayList<>();
        final List<Boolean> allModelHasKey = new ArrayList<>();
        final Runnable refreshBtnHighlights = () -> {
            for (int i = 0; i < allModelBtns.size(); i++) {
                Button b = allModelBtns.get(i);
                OcrRouter.Route rInfo = allModelRoutes.get(i);
                boolean ready = allModelHasKey.get(i);
                boolean isCurrent = rInfo.routeKey.equalsIgnoreCase(currentRouteKeyRef[0]);
                String bgHex = isCurrent ? "#DBEAFE" : (rInfo.paid ? "#FEF3C7" : (ready ? "#FFFFFF" : "#E2E8F0"));
                String fgHex = isCurrent ? "#1D4ED8" : (rInfo.paid ? "#92400E" : (ready ? "#1E293B" : "#94A3B8"));
                GradientDrawable btnBg = new GradientDrawable();
                btnBg.setColor(Color.parseColor(bgHex));
                btnBg.setCornerRadius(dp(ctx, 8));
                if (isCurrent) {
                    btnBg.setStroke(dp(ctx, 1), Color.parseColor("#3B82F6"));
                }
                b.setBackground(btnBg);
                b.setTextColor(Color.parseColor(fgHex));
            }
        };

        List<LinearLayout> providerRowViews = new ArrayList<>();
        for (final ModelStore.ProviderConfig prov : cfg.providers) {
            List<OcrRouter.Route> pRoutes = OcrRouter.getRoutesForProvider(cfg, prov.id);
            if (pRoutes.isEmpty()) continue;

            LinearLayout oneRow = new LinearLayout(ctx);
            oneRow.setOrientation(LinearLayout.HORIZONTAL);
            oneRow.setGravity(Gravity.CENTER_VERTICAL);
            oneRow.setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));

            TextView tvProvBadge = new TextView(ctx);
            tvProvBadge.setText(prov.name);
            tvProvBadge.setTextColor(Color.WHITE);
            tvProvBadge.setTextSize(11f);
            tvProvBadge.setTypeface(null, Typeface.BOLD);
            tvProvBadge.setGravity(Gravity.CENTER);
            tvProvBadge.setPadding(dp(ctx, 6), dp(ctx, 4), dp(ctx, 6), dp(ctx, 4));
            GradientDrawable pBadgeBg = new GradientDrawable();
            String badgeColor = ModelStore.PROVIDER_MODELSCOPE.equals(prov.id) ? "#2563EB"
                    : (ModelStore.PROVIDER_SILICONFLOW.equals(prov.id) ? "#0D9488"
                    : (ModelStore.PROVIDER_ZHIPU.equals(prov.id) ? "#4F46E5" : "#475569"));
            pBadgeBg.setColor(Color.parseColor(badgeColor));
            pBadgeBg.setCornerRadius(dp(ctx, 6));
            tvProvBadge.setBackground(pBadgeBg);
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                    dp(ctx, 44), ViewGroup.LayoutParams.WRAP_CONTENT);
            badgeLp.rightMargin = dp(ctx, 6);
            oneRow.addView(tvProvBadge, badgeLp);

            HorizontalScrollView rowScroll = new HorizontalScrollView(ctx);
            rowScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout btnRow = new LinearLayout(ctx);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            rowScroll.addView(btnRow);
            oneRow.addView(rowScroll, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            boolean hasKey = cfg.isProviderReady(prov);
            for (final OcrRouter.Route targetRoute : pRoutes) {
                Button mBtn = createActionButton(ctx, targetRoute.shortLabel, "#FFFFFF", "#1E293B");
                mBtn.setTextSize(11.5f);
                mBtn.setMinWidth(0);
                mBtn.setMinimumWidth(0);
                mBtn.setPadding(dp(ctx, 9), 0, dp(ctx, 9), 0);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 28));
                mlp.rightMargin = dp(ctx, 6);
                allModelBtns.add(mBtn);
                allModelRoutes.add(targetRoute);
                allModelHasKey.add(hasKey);

                mBtn.setOnClickListener(v -> {
                    if (!cfg.isProviderReady(prov)) {
                        Toast.makeText(ctx, "请先配置「" + targetRoute.providerName + "」API Key"
                                + (ModelStore.PROVIDER_CUSTOM.equals(prov.id) ? " 与接口地址" : ""), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (isRetrying[0]) return;
                    isRetrying[0] = true;
                    btnToggleRetry.setEnabled(false);
                    btnToggleRetry.setText("⏳ 重识中");
                    retryPanel.setVisibility(View.GONE);
                    final String tag = OcrRouter.formatTitleTag(targetRoute);
                    tvTitle.setText("⏳ 正在用 [" + tag + "] 重识...");
                    lastStatusCopyRef[0] = "";
                    retryStatusBar.setBackgroundColor(Color.parseColor("#EFF6FF"));
                    tvRetryStatus.setTextColor(Color.parseColor("#1D4ED8"));
                    tvRetryStatus.setText("⏳ 正在请求 " + tag + " 重新识别...");
                    btnCopyStatus.setVisibility(View.GONE);
                    retryStatusBar.setVisibility(View.VISIBLE);
                    new Thread(() -> {
                        try {
                            String raw = OcrRouter.callRoute(cachedImage, targetRoute, cfg, retryConnRef, () -> dismissed[0]);
                            String cleaned = OcrRouter.cleanOcrResult(raw);
                            if (cleaned.isEmpty()) throw new Exception("未提取到文字");
                            mainHandler.post(() -> {
                                if (dismissed[0]) return;
                                currentTitleRef[0] = tag;
                                currentRouteKeyRef[0] = targetRoute.routeKey;
                                refreshBtnHighlights.run();
                                etResult.setText(cleaned);
                                tvTitle.setText("⠿ [" + tag + "]");
                                btnToggleRetry.setEnabled(true);
                                btnToggleRetry.setText("🔄 换模型");
                                lastStatusCopyRef[0] = cleaned;
                                retryStatusBar.setBackgroundColor(Color.parseColor("#ECFDF5"));
                                tvRetryStatus.setTextColor(Color.parseColor("#047857"));
                                tvRetryStatus.setText("✅ 已切换为 " + tag + " 重新识别并复制");
                                btnCopyStatus.setVisibility(View.GONE);
                                retryStatusBar.setVisibility(View.VISIBLE);
                                copyText(ctx, cleaned, "✅ 已用 " + targetRoute.shortLabel + " 重新识别！");
                                isRetrying[0] = false;
                            });
                        } catch (Throwable e) {
                            if (dismissed[0]) return;
                            final String errMsg = (e.getMessage() != null && !e.getMessage().trim().isEmpty())
                                    ? e.getMessage().trim()
                                    : e.getClass().getSimpleName();
                            mainHandler.post(() -> {
                                if (dismissed[0]) return;
                                tvTitle.setText("⠿ [" + currentTitleRef[0] + "]");
                                btnToggleRetry.setEnabled(true);
                                btnToggleRetry.setText("🔄 换模型");
                                String fullErr = "❌ " + targetRoute.shortLabel + " 重识失败: " + errMsg;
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
                btnRow.addView(mBtn, mlp);
            }
            providerRowViews.add(oneRow);
        }
        refreshBtnHighlights.run();

        for (int i = 0; i < providerRowViews.size(); i++) {
            retryPanel.addView(providerRowViews.get(i), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (i < providerRowViews.size() - 1) {
                View divider = new View(ctx);
                divider.setBackgroundColor(Color.parseColor("#E2E8F0"));
                retryPanel.addView(divider, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        }

        btnToggleRetry.setOnClickListener(v ->
                retryPanel.setVisibility(retryPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));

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

        // 3. 底部操作栏（复制 / 🌐 AI Studio / 分享） + 右下角缩放手柄
        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 4), dp(ctx, 8));

        GradientDrawable footerBg = new GradientDrawable();
        footerBg.setColor(Color.parseColor("#F8FAFC"));
        footerBg.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        footer.setBackground(footerBg);

        Button btnCopyOnly = createActionButton(ctx, "复制", "#E2E8F0", "#1E293B");
        btnCopyOnly.setTextSize(12);
        btnCopyOnly.setSingleLine(true);
        btnCopyOnly.setOnClickListener(v -> {
            String edited = etResult.getText().toString().trim();
            copyText(ctx, edited, "✅ 已复制到剪贴板！");
            closeWindow.run();
        });
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(ctx, 40), 0.85f);
        b1Lp.rightMargin = dp(ctx, 6);
        footer.addView(btnCopyOnly, b1Lp);

        Button btnAiStudio = createActionButton(ctx, "🌐AI Studio", "#0F766E", "#FFFFFF");
        btnAiStudio.setTextSize(12);
        btnAiStudio.setSingleLine(true);
        btnAiStudio.setOnClickListener(v -> {
            String edited = etResult.getText().toString().trim();
            copyText(ctx, edited, "✅ 已复制题目，去 AI Studio 粘贴即可！");
            Intent webIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(AI_STUDIO_URL));
            webIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(webIntent);
            closeWindow.run();
        });
        LinearLayout.LayoutParams b3Lp = new LinearLayout.LayoutParams(0, dp(ctx, 40), 1.25f);
        b3Lp.rightMargin = dp(ctx, 6);
        footer.addView(btnAiStudio, b3Lp);

        Button btnShare = createActionButton(ctx, "分享", "#475569", "#FFFFFF");
        btnShare.setTextSize(12);
        btnShare.setSingleLine(true);
        btnShare.setOnClickListener(v -> {
            String edited = etResult.getText().toString().trim();
            copyText(ctx, edited, null);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, edited);
            Intent chooser = Intent.createChooser(share, "分享题目到 Gemini / DeepSeek");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(chooser);
            closeWindow.run();
        });
        LinearLayout.LayoutParams b4Lp = new LinearLayout.LayoutParams(0, dp(ctx, 40), 0.85f);
        b4Lp.rightMargin = dp(ctx, 3);
        footer.addView(btnShare, b4Lp);

        TextView resizeGrip = new TextView(ctx);
        resizeGrip.setText("◢");
        resizeGrip.setTextColor(Color.parseColor("#64748B"));
        resizeGrip.setTextSize(18);
        resizeGrip.setGravity(Gravity.BOTTOM | Gravity.END);
        resizeGrip.setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 4), dp(ctx, 2));
        footer.addView(resizeGrip, new LinearLayout.LayoutParams(dp(ctx, 30), dp(ctx, 40)));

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
                        int nh = clamp(startH + dy, dp(ctx, 240), screenH - statusBarH - dp(ctx, 16));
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
        Button btn = new Button(ctx);
        btn.setText(text);
        btn.setTextColor(Color.parseColor(textColor));
        btn.setTextSize(14);
        btn.setAllCaps(false);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setPadding(dp(ctx, 5), 0, dp(ctx, 5), 0);
        btn.setMinHeight(0);
        btn.setMinimumHeight(0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgColor));
        bg.setCornerRadius(dp(ctx, 8));
        btn.setBackground(bg);
        return btn;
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
                cm.setPrimaryClip(ClipData.newPlainText("FenbiZhipuOCR", text));
            }
        } catch (Throwable ignored) {
        }
        if (toastMsg != null && !toastMsg.isEmpty()) {
            Toast.makeText(ctx, toastMsg, Toast.LENGTH_SHORT).show();
        }
    }

    public static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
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

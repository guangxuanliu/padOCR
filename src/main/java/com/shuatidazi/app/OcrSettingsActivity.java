package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.AppPrefs;
import com.shuatidazi.app.core.CrashReporter;
import com.shuatidazi.app.model.ModelHealthTracker;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 文字识别设置页（单一配置入口）：
 * 1. 识别行为（首选策略、核对浮窗、自动兜底）
 * 2. 服务渠道与 API Key（支持一键测试连接、拉取 /v1/models 模型列表、调整渠道优先级）
 * 3. 模型管理入口
 */
public class OcrSettingsActivity extends Activity {
    private static final int REQ_EXPORT_BACKUP = 5101;
    private static final int REQ_IMPORT_BACKUP = 5102;

    private SharedPreferences sp;
    private TextView tvSelectedRouteValue;
    private TextView tvAiTargetValue;
    private TextView tvExplainRoleValue;
    private Switch swVerify;
    private Switch swAutoFallback;
    private LinearLayout providerListContainer;
    private TextView tvModelSummary;
    private boolean syncingUi = false;
    private String pendingExportPayload;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReporter.install(this);
        setResult(RESULT_OK);
        sp = AppPrefs.get(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));
        root.addView(UiKit.topBar(this, "文字识别设置"));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, UiKit.dp(this, 24));

        // 卡片 1：识别行为
        LinearLayout behaviorCard = UiKit.card(this);
        behaviorCard.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 6), UiKit.dp(this, 14), UiKit.dp(this, 6));

        LinearLayout routeRow = new LinearLayout(this);
        routeRow.setOrientation(LinearLayout.HORIZONTAL);
        routeRow.setGravity(Gravity.CENTER_VERTICAL);
        routeRow.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));
        routeRow.setOnClickListener(v -> showRoutePickerDialog());

        LinearLayout routeLeft = new LinearLayout(this);
        routeLeft.setOrientation(LinearLayout.VERTICAL);
        routeLeft.addView(UiKit.text(this, "首选识别模型", 14.5f, UiKit.textMain(this), true));
        routeLeft.addView(UiKit.text(this, "未配置 Key 的渠道会自动跳过", 11.5f, UiKit.textSub(this), false),
                UiKit.matchWrap(this, 2));
        routeRow.addView(routeLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvSelectedRouteValue = UiKit.text(this, "自动按优先级", 13f, UiKit.blueText(this), true);
        tvSelectedRouteValue.setSingleLine(true);
        tvSelectedRouteValue.setMaxWidth(UiKit.dp(this, 150));
        tvSelectedRouteValue.setEllipsize(TextUtils.TruncateAt.END);
        routeRow.addView(tvSelectedRouteValue);

        routeRow.addView(UiKit.text(this, " ›", 18f, UiKit.textMuted(this), false));
        behaviorCard.addView(routeRow);

        behaviorCard.addView(UiKit.hairline(this, 0));

        swVerify = UiKit.addSwitchRow(this, behaviorCard, "识别后弹出核对浮窗", "支持最小化贴边、自由移出屏幕、流式译释与英语点词",
                sp.getBoolean(MainActivity.KEY_SHOW_VERIFY, true), checked -> {
                    if (syncingUi) return;
                    sp.edit().putBoolean(MainActivity.KEY_SHOW_VERIFY, checked).apply();
                    LocalDataStore.saveAsync(this);
                });

        behaviorCard.addView(UiKit.hairline(this, 0));

        swAutoFallback = UiKit.addSwitchRow(this, behaviorCard, "自动切换备用渠道", "遇限流或报错时按优先级自动重试",
                sp.getBoolean(MainActivity.KEY_AUTO_FALLBACK, true), checked -> {
                    if (syncingUi) return;
                    sp.edit().putBoolean(MainActivity.KEY_AUTO_FALLBACK, checked).apply();
                    LocalDataStore.saveAsync(this);
                });

        behaviorCard.addView(UiKit.hairline(this, 0));

        // 快捷跳转 AI 目标行
        LinearLayout aiRow = new LinearLayout(this);
        aiRow.setOrientation(LinearLayout.HORIZONTAL);
        aiRow.setGravity(Gravity.CENTER_VERTICAL);
        aiRow.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));
        aiRow.setOnClickListener(v -> showAiTargetPickerDialog());

        LinearLayout aiLeft = new LinearLayout(this);
        aiLeft.setOrientation(LinearLayout.VERTICAL);
        aiLeft.addView(UiKit.text(this, "快捷跳转 AI 目标", 14.5f, UiKit.textMain(this), true));
        aiLeft.addView(UiKit.text(this, "核对浮窗/图片处理点一下直达，长按可临时切换", 11.5f, UiKit.textSub(this), false),
                UiKit.matchWrap(this, 2));
        aiRow.addView(aiLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvAiTargetValue = UiKit.text(this, "AI Studio", 13f, UiKit.blueText(this), true);
        tvAiTargetValue.setSingleLine(true);
        tvAiTargetValue.setMaxWidth(UiKit.dp(this, 140));
        tvAiTargetValue.setEllipsize(TextUtils.TruncateAt.END);
        aiRow.addView(tvAiTargetValue);
        aiRow.addView(UiKit.text(this, " ›", 18f, UiKit.textMuted(this), false));
        behaviorCard.addView(aiRow);

        behaviorCard.addView(UiKit.hairline(this, 0));

        // 译/释 AI 角色行
        LinearLayout roleRow = new LinearLayout(this);
        roleRow.setOrientation(LinearLayout.HORIZONTAL);
        roleRow.setGravity(Gravity.CENTER_VERTICAL);
        roleRow.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));
        roleRow.setOnClickListener(v -> showExplainRolePickerDialog());

        LinearLayout roleLeft = new LinearLayout(this);
        roleLeft.setOrientation(LinearLayout.VERTICAL);
        roleLeft.addView(UiKit.text(this, "「译/释」AI 角色", 14.5f, UiKit.textMain(this), true));
        roleLeft.addView(UiKit.text(this, "语言老师 · 医考辅学 · 考公行测（浮窗内也可随时切）", 11.5f, UiKit.textSub(this), false),
                UiKit.matchWrap(this, 2));
        roleRow.addView(roleLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvExplainRoleValue = UiKit.text(this, "语言老师", 13f, UiKit.greenText(this), true);
        tvExplainRoleValue.setSingleLine(true);
        roleRow.addView(tvExplainRoleValue);
        roleRow.addView(UiKit.text(this, " ›", 18f, UiKit.textMuted(this), false));
        behaviorCard.addView(roleRow);

        body.addView(behaviorCard, UiKit.matchWrap(this, 0));

        // 卡片 2：服务渠道与 API Key
        LinearLayout providerHeader = new LinearLayout(this);
        providerHeader.setOrientation(LinearLayout.HORIZONTAL);
        providerHeader.setGravity(Gravity.CENTER_VERTICAL);
        providerHeader.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 16), UiKit.dp(this, 4), UiKit.dp(this, 6));
        providerHeader.addView(UiKit.text(this, "服务渠道与 API Key", 13f, UiKit.textSub(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        providerHeader.addView(UiKit.text(this, "点击配置/测速 · ▲▼ 调优先级", 11.5f, UiKit.textMuted(this), false));
        body.addView(providerHeader);

        LinearLayout providerCard = UiKit.card(this);
        providerCard.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
        providerListContainer = new LinearLayout(this);
        providerListContainer.setOrientation(LinearLayout.VERTICAL);
        providerCard.addView(providerListContainer);
        body.addView(providerCard, UiKit.matchWrap(this, 0));

        // 卡片 3：模型列表与优先级管理
        LinearLayout modelCard = UiKit.card(this);
        modelCard.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));
        LinearLayout modelRow = new LinearLayout(this);
        modelRow.setOrientation(LinearLayout.HORIZONTAL);
        modelRow.setGravity(Gravity.CENTER_VERTICAL);
        modelRow.setOnClickListener(v -> startActivity(new Intent(this, ModelManagerActivity.class)));

        LinearLayout modelInfo = new LinearLayout(this);
        modelInfo.setOrientation(LinearLayout.VERTICAL);
        modelInfo.addView(UiKit.text(this, "模型列表与优先级", 14.5f, UiKit.textMain(this), true));
        tvModelSummary = UiKit.text(this, "拖拽调整模型顺序 · 添加或编辑自定义模型", 12f, UiKit.textSub(this), false);
        modelInfo.addView(tvModelSummary, UiKit.matchWrap(this, 2));
        modelRow.addView(modelInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        modelRow.addView(UiKit.text(this, "›", 20f, UiKit.textMuted(this), false));
        modelCard.addView(modelRow);
        body.addView(modelCard, UiKit.matchWrap(this, 14));

        // 卡片 4：配置导入 / 导出（基于系统 SAF，免所有文件访问权限，支持口令加密）
        LinearLayout backupCard = UiKit.card(this);
        backupCard.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));
        backupCard.addView(UiKit.text(this, "配置备份与迁移（免存储权限）", 14f, UiKit.textMain(this), true));
        backupCard.addView(UiKit.text(this, "通过系统文件选择器导出或导入全部配置（支持隐藏 Key 或口令加密）", 11.5f, UiKit.textSub(this), false),
                UiKit.matchWrap(this, 2));
        LinearLayout bkRow = new LinearLayout(this);
        bkRow.setOrientation(LinearLayout.HORIZONTAL);
        bkRow.setGravity(Gravity.CENTER_VERTICAL);
        Button btnExport = UiKit.pillButton(this, "📤 导出备份", UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnExport.setTextSize(12f);
        btnExport.setOnClickListener(v -> showExportBackupDialog());
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32));
        exLp.rightMargin = UiKit.dp(this, 8);
        bkRow.addView(btnExport, exLp);

        Button btnImport = UiKit.pillButton(this, "📥 导入备份", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnImport.setTextSize(12f);
        btnImport.setOnClickListener(v -> launchSafImportPicker());
        bkRow.addView(btnImport, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        backupCard.addView(bkRow, UiKit.matchWrap(this, 10));
        body.addView(backupCard, UiKit.matchWrap(this, 14));

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        CrashReporter.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
    }

    private void refreshUi() {
        OcrRouter.Config cfg = OcrRouter.loadConfig(this);
        syncingUi = true;
        swVerify.setChecked(sp.getBoolean(MainActivity.KEY_SHOW_VERIFY, true));
        swAutoFallback.setChecked(sp.getBoolean(MainActivity.KEY_AUTO_FALLBACK, true));
        syncingUi = false;

        if (OcrRouter.ROUTE_AUTO.equals(cfg.selectedRouteKey)) {
            tvSelectedRouteValue.setText("自动按优先级");
        } else {
            OcrRouter.Route sel = OcrRouter.findRouteByKey(cfg.selectedRouteKey, cfg);
            tvSelectedRouteValue.setText(sel != null ? (sel.providerName + " · " + sel.shortLabel) : "自动按优先级");
        }
        if (tvAiTargetValue != null) {
            tvAiTargetValue.setText(AiTargetStore.load(this).label);
        }
        if (tvExplainRoleValue != null) {
            tvExplainRoleValue.setText(OcrRouter.getExplainRoleName(OcrRouter.loadExplainRole(this)));
        }

        int totalModels = cfg.models.size();
        int autoCount = 0;
        for (ModelStore.ModelItem m : cfg.models) {
            if (m.autoFallback) autoCount++;
        }
        tvModelSummary.setText("共 " + totalModels + " 个模型（" + autoCount + " 个参与自动调度）· 点击排序或增删");

        renderProviderRows(cfg);
    }

    private void renderProviderRows(OcrRouter.Config cfg) {
        providerListContainer.removeAllViews();
        final List<ModelStore.ProviderConfig> providers = cfg.providers;
        for (int i = 0; i < providers.size(); i++) {
            final int index = i;
            final ModelStore.ProviderConfig p = providers.get(i);
            final boolean ready = cfg.isProviderReady(p);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 11), UiKit.dp(this, 8), UiKit.dp(this, 11));
            row.setOnClickListener(v -> showEditProviderDialog(p.id));

            View dot = new View(this);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(Color.parseColor(getProviderColorHex(p.id)));
            dot.setBackground(dotBg);
            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(UiKit.dp(this, 9), UiKit.dp(this, 9));
            dotLp.rightMargin = UiKit.dp(this, 10);
            row.addView(dot, dotLp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);

            LinearLayout titleLine = new LinearLayout(this);
            titleLine.setOrientation(LinearLayout.HORIZONTAL);
            titleLine.setGravity(Gravity.CENTER_VERTICAL);
            titleLine.addView(UiKit.text(this, p.name, 14.5f, UiKit.textMain(this), true));

            TextView badge = UiKit.text(this, ready ? "已配置" : "未配置", 10.5f,
                    ready ? UiKit.greenText(this) : UiKit.textMuted(this), true);
            badge.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 1), UiKit.dp(this, 6), UiKit.dp(this, 1));
            badge.setBackground(UiKit.rounded(this, ready ? UiKit.greenSoftBg(this) : UiKit.bgSubtle(this), 8, null));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.leftMargin = UiKit.dp(this, 8);
            titleLine.addView(badge, bLp);
            info.addView(titleLine);

            String sub = ready ? maskKey(p.apiKey) : getProviderHint(p.id);
            TextView tvSub = UiKit.text(this, sub, 11.5f, UiKit.textSub(this), false);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(tvSub, UiKit.matchWrap(this, 2));

            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView btnUp = UiKit.text(this, "▲", 11f, i == 0 ? UiKit.border(this) : UiKit.textSub(this), false);
            btnUp.setGravity(Gravity.CENTER);
            btnUp.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6));
            if (i > 0) {
                btnUp.setOnClickListener(v -> moveProvider(index, index - 1));
            }
            row.addView(btnUp);

            TextView btnDown = UiKit.text(this, "▼", 11f, i == providers.size() - 1 ? UiKit.border(this) : UiKit.textSub(this), false);
            btnDown.setGravity(Gravity.CENTER);
            btnDown.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6));
            if (i < providers.size() - 1) {
                btnDown.setOnClickListener(v -> moveProvider(index, index + 1));
            }
            row.addView(btnDown);

            row.addView(UiKit.text(this, "›", 18f, UiKit.textMuted(this), false));

            providerListContainer.addView(row);
            if (i < providers.size() - 1) {
                providerListContainer.addView(UiKit.hairline(this, 28));
            }
        }
    }

    private void moveProvider(int fromIdx, int toIdx) {
        List<ModelStore.ProviderConfig> providers = ModelStore.loadProviders(this);
        if (fromIdx < 0 || toIdx < 0 || fromIdx >= providers.size() || toIdx >= providers.size()) return;
        ModelStore.ProviderConfig moved = providers.remove(fromIdx);
        providers.add(toIdx, moved);
        List<ModelStore.ModelItem> models = ModelStore.loadModels(this);
        ModelStore.sortModelsByProviderOrder(models, providers);
        ModelStore.saveProviders(this, providers);
        ModelStore.saveModels(this, models);
        refreshUi();
    }

    private void showRoutePickerDialog() {
        final OcrRouter.Config cfg = OcrRouter.loadConfig(this);
        final List<String> keys = new ArrayList<>();
        final List<String> titles = new ArrayList<>();
        final List<String> subs = new ArrayList<>();

        keys.add(OcrRouter.ROUTE_AUTO);
        titles.add("自动按优先级调度");
        subs.add("按渠道与模型优先级顺序自动选择");

        for (OcrRouter.Route r : OcrRouter.getAllConfiguredRoutes(cfg)) {
            if (!r.supportsVision()) continue;
            keys.add(r.routeKey);
            titles.add(r.providerName + " · " + r.shortLabel);
            subs.add(r.modelId + " · " + r.capabilityLabel());
        }

        LinearLayout card = UiKit.createDialogCard(this, 310);
        card.addView(UiKit.text(this, "选择首选识别模型", 15f, UiKit.textMain(this), true));

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

        final Dialog[] dlgRef = new Dialog[1];

        for (int i = 0; i < keys.size(); i++) {
            final String key = keys.get(i);
            boolean selected = key.equalsIgnoreCase(cfg.selectedRouteKey);

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 9), UiKit.dp(this, 10), UiKit.dp(this, 9));
            if (selected) {
                item.setBackground(UiKit.rounded(this, UiKit.blueSoftBg(this), 10, UiKit.blueSoftStroke(this)));
            }

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(UiKit.text(this, titles.get(i), 13.5f, selected ? UiKit.blueText(this) : UiKit.textMain(this), true));
            TextView sub = UiKit.text(this, subs.get(i), 11f, UiKit.textSub(this), false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(sub, UiKit.matchWrap(this, 1));
            item.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (selected) {
                item.addView(UiKit.text(this, "✓", 15f, UiKit.blueText(this), true));
            }
            item.setOnClickListener(v -> {
                sp.edit().putString(OcrRouter.KEY_SELECTED_ROUTE, key).apply();
                LocalDataStore.saveAsync(this);
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                refreshUi();
            });
            list.addView(item, UiKit.matchWrap(this, i == 0 ? 8 : 4));
        }

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 320));
        card.addView(sv, svLp);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        footer.addView(btnCancel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        card.addView(footer, UiKit.matchWrap(this, 10));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showExplainRolePickerDialog() {
        String[] subs = {
                "中英文翻译 · 生词音标例句 · 成语近义词",
                "提炼病例题眼 · 首选诊断机制 · 易混鉴别与记忆口诀",
                "言语语境切入 · 成语侧重搭配 · 逻辑设错陷阱辨析"
        };
        UiKit.showOptionListDialog(this, "🎭 选择「译/释」AI 角色",
                OcrRouter.EXPLAIN_ROLE_NAMES, subs, idx -> {
                    OcrRouter.saveExplainRole(this, idx);
                    refreshUi();
                    Toast.makeText(this, "已设为「" + OcrRouter.getExplainRoleName(idx) + "」", Toast.LENGTH_SHORT).show();
                });
    }

    private void showAiTargetPickerDialog() {
        String[] titles = {
                "Google AI Studio（PWA / 网页）",
                "Gemini App",
                "DeepSeek App",
                "千问 App（通义千问）",
                "📱 从已安装应用选择（含桌面 PWA）...",
                "🌐 自定义网址..."
        };
        String[] subs = {
                "优先唤起已安装的 AI Studio PWA，否则打开网页",
                "com.google.android.apps.bard（未安装时打开网页）",
                "com.deepseek.chat（未安装时打开网页）",
                "com.aliyun.tongyi（未安装时打开网页）",
                "若你的 AI Studio PWA 或其他 AI 应用包名不同，可直接点选",
                "填入任意 AI 网页地址与按钮名称"
        };
        UiKit.showOptionListDialog(this, "🚀 选择快捷跳转 AI 目标", titles, subs, idx -> {
            if (idx < AiTargetStore.PRESETS.length) {
                AiTargetStore.Target chosen = AiTargetStore.PRESETS[idx];
                AiTargetStore.save(this, chosen);
                refreshUi();
                Toast.makeText(this, "✅ 快捷 AI 已设为：" + chosen.label, Toast.LENGTH_SHORT).show();
            } else if (idx == 4) {
                showInstalledAppPickerDialog();
            } else {
                showCustomAiUrlDialog();
            }
        });
    }

    private void showInstalledAppPickerDialog() {
        final List<AiTargetStore.InstalledApp> apps = AiTargetStore.listLauncherApps(this);
        if (apps.isEmpty()) {
            Toast.makeText(this, "未获取到已安装应用列表，请改用上方预设或自定义网址", Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, "📱 选择已安装应用 / PWA", 15f, UiKit.textMain(this), true));

        final EditText etFilter = UiKit.input(this, "搜索应用名，如 AI Studio / Gemini / 千问");
        card.addView(etFilter, UiKit.matchWrap(this, 8));

        ScrollView sv = new ScrollView(this);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

        final Dialog[] dlgRef = new Dialog[1];
        final Runnable renderFilter = () -> {
            list.removeAllViews();
            String q = etFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for (final AiTargetStore.InstalledApp app : apps) {
                if (!q.isEmpty()
                        && !app.label.toLowerCase(Locale.ROOT).contains(q)
                        && !app.packageName.toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
                shown++;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
                row.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 8, UiKit.border(this)));
                row.addView(UiKit.text(this, app.label, 13.5f, UiKit.textMain(this), true));
                TextView tvPkg = UiKit.text(this, app.packageName, 11f, UiKit.textSub(this), false);
                tvPkg.setSingleLine(true);
                tvPkg.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(tvPkg, UiKit.matchWrap(this, 1));
                row.setOnClickListener(v -> {
                    String shortLbl = app.label.length() > 10 ? app.label.substring(0, 10) : app.label;
                    AiTargetStore.save(this, new AiTargetStore.Target(
                            AiTargetStore.ID_CUSTOM_APP, shortLbl, app.packageName, ""));
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    refreshUi();
                    Toast.makeText(this, "✅ 快捷 AI 已设为：" + app.label, Toast.LENGTH_SHORT).show();
                });
                list.addView(row, UiKit.matchWrap(this, 5));
                if (shown >= 80) break;
            }
            if (shown == 0) {
                TextView empty = UiKit.text(this, "未找到匹配应用", 13f, UiKit.textSub(this), false);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(0, UiKit.dp(this, 24), 0, UiKit.dp(this, 24));
                list.addView(empty);
            }
        };
        etFilter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { renderFilter.run(); }
        });
        renderFilter.run();

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 300));
        svLp.topMargin = UiKit.dp(this, 6);
        card.addView(sv, svLp);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        Button btnClose = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnClose.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        footer.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        card.addView(footer, UiKit.matchWrap(this, 10));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showCustomAiUrlDialog() {
        AiTargetStore.Target cur = AiTargetStore.load(this);
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, "🌐 自定义快捷 AI 网址", 15.5f, UiKit.textMain(this), true));

        card.addView(UiKit.text(this, "按钮简称（如：豆包 / Kimi）", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etLabel = UiKit.input(this, "例如：AI Studio");
        etLabel.setText(cur.label);
        card.addView(etLabel, UiKit.matchWrap(this, 4));

        card.addView(UiKit.text(this, "跳转网址 (URL)", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etUrl = UiKit.input(this, "https://...");
        etUrl.setText(cur.url.isEmpty() ? MainActivity.AI_STUDIO_URL : cur.url);
        card.addView(etUrl, UiKit.matchWrap(this, 4));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String lbl = etLabel.getText().toString().trim();
            String u = etUrl.getText().toString().trim();
            if (u.isEmpty()) {
                Toast.makeText(this, "请输入跳转网址", Toast.LENGTH_SHORT).show();
                return;
            }
            if (lbl.isEmpty()) lbl = "AI";
            AiTargetStore.save(this, new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_URL, lbl, "", u));
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            refreshUi();
            Toast.makeText(this, "✅ 快捷 AI 已设为：" + lbl, Toast.LENGTH_SHORT).show();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showEditProviderDialog(final String providerId) {
        final List<ModelStore.ProviderConfig> providers = ModelStore.loadProviders(this);
        final ModelStore.ProviderConfig p = ModelStore.findProvider(providers, providerId);
        if (p == null) return;
        final boolean isCustom = ModelStore.PROVIDER_CUSTOM.equals(p.id);

        LinearLayout card = UiKit.createDialogCard(this, 320);

        card.addView(UiKit.text(this, "配置 " + p.name, 15.5f, UiKit.textMain(this), true));
        card.addView(UiKit.text(this, getProviderHint(p.id), 12f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));

        card.addView(UiKit.text(this, "API Key", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 12));
        final EditText etKey = UiKit.input(this, "粘贴 API Key（留空则跳过此渠道）");
        etKey.setText(p.apiKey);
        card.addView(etKey, UiKit.matchWrap(this, 5));

        card.addView(UiKit.text(this, "接口地址 (Base URL)", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etUrl = UiKit.input(this, "如 https://api.example.com/v1");
        etUrl.setText(p.baseUrl);
        card.addView(etUrl, UiKit.matchWrap(this, 5));

        final EditText etCustomModel;
        if (isCustom) {
            LinearLayout mLabelRow = new LinearLayout(this);
            mLabelRow.setOrientation(LinearLayout.HORIZONTAL);
            mLabelRow.setGravity(Gravity.CENTER_VERTICAL);
            mLabelRow.addView(UiKit.text(this, "默认模型 ID（可选）", 12.5f, UiKit.textBody(this), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button btnFetchModels = UiKit.pillButton(this, "📋 拉取模型", UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
            btnFetchModels.setTextSize(11.5f);
            mLabelRow.addView(btnFetchModels, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28)));
            card.addView(mLabelRow, UiKit.matchWrap(this, 10));

            etCustomModel = UiKit.input(this, "如 gemini-2.5-flash");
            OcrRouter.Config cfg = OcrRouter.loadConfig(this);
            List<OcrRouter.Route> cRoutes = OcrRouter.getRoutesForProvider(cfg, ModelStore.PROVIDER_CUSTOM);
            etCustomModel.setText(!cRoutes.isEmpty()
                    ? cRoutes.get(0).modelId
                    : sp.getString(OcrRouter.KEY_CUSTOM_MODEL, ""));
            card.addView(etCustomModel, UiKit.matchWrap(this, 5));

            btnFetchModels.setOnClickListener(v -> fetchAndPickModel(
                    etUrl.getText().toString().trim(),
                    etKey.getText().toString().trim(),
                    picked -> etCustomModel.setText(picked)));
        } else {
            etCustomModel = null;
        }

        // 测试连接结果提示条
        final TextView tvTestStatus = UiKit.text(this, "", 12f, UiKit.textSub(this), false);
        tvTestStatus.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 7), UiKit.dp(this, 10), UiKit.dp(this, 7));
        tvTestStatus.setVisibility(View.GONE);
        card.addView(tvTestStatus, UiKit.matchWrap(this, 10));

        // 辅助行：测试连接 + 默认地址
        LinearLayout toolsRow = new LinearLayout(this);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        toolsRow.setGravity(Gravity.CENTER_VERTICAL);

        final Button btnTest = UiKit.pillButton(this, "⚡ 测试连接", UiKit.greenSoftBg(this), UiKit.greenText(this), UiKit.greenSoftStroke(this));
        btnTest.setTextSize(12f);
        btnTest.setOnClickListener(v -> {
            final String u = etUrl.getText().toString().trim();
            final String k = etKey.getText().toString().trim();
            final String prefM = (etCustomModel != null) ? etCustomModel.getText().toString().trim() : "";
            btnTest.setEnabled(false);
            btnTest.setText("测速中…");
            tvTestStatus.setVisibility(View.VISIBLE);
            tvTestStatus.setBackground(UiKit.rounded(this, UiKit.blueSoftBg(this), 8, UiKit.blueSoftStroke(this)));
            tvTestStatus.setTextColor(Color.parseColor(UiKit.blueText(this)));
            tvTestStatus.setText("⏳ 正在验证 API Key 与连通性...");

            final OcrRouter.Config cfgSnap = OcrRouter.loadConfig(this);
            AppExecutors.runNetwork(() -> {
                String msg;
                boolean ok;
                try {
                    msg = "✅ " + OcrRouter.testProviderConnection(p.id, u, k, prefM, cfgSnap);
                    ok = true;
                } catch (Exception ex) {
                    msg = "❌ " + (ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
                    ok = false;
                }
                final String finalMsg = msg;
                final boolean finalOk = ok;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    btnTest.setEnabled(true);
                    btnTest.setText("⚡ 测试连接");
                    tvTestStatus.setVisibility(View.VISIBLE);
                    tvTestStatus.setBackground(UiKit.rounded(this,
                            finalOk ? UiKit.greenSoftBg(this) : UiKit.redSoftBg(this),
                            8,
                            finalOk ? UiKit.greenSoftStroke(this) : UiKit.redSoftStroke(this)));
                    tvTestStatus.setTextColor(Color.parseColor(finalOk ? UiKit.greenText(this) : UiKit.redText(this)));
                    tvTestStatus.setText(finalMsg);
                });
            });
        });
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32));
        tLp.rightMargin = UiKit.dp(this, 8);
        toolsRow.addView(btnTest, tLp);

        if (!isCustom) {
            Button btnDef = UiKit.pillButton(this, "恢复默认地址", UiKit.bgSubtle(this), UiKit.textSub(this), UiKit.border(this));
            btnDef.setTextSize(12f);
            btnDef.setOnClickListener(v -> etUrl.setText(ModelStore.getDefaultBaseUrl(p.id)));
            toolsRow.addView(btnDef, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        }
        card.addView(toolsRow, UiKit.matchWrap(this, 10));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String u = etUrl.getText().toString().trim();
            if (u.isEmpty() && !isCustom) {
                u = ModelStore.getDefaultBaseUrl(p.id);
            }
            p.baseUrl = u;
            p.apiKey = etKey.getText().toString().trim();
            ModelStore.saveProviders(this, providers);

            if (isCustom && etCustomModel != null) {
                String cm = etCustomModel.getText().toString().trim();
                if (!cm.isEmpty()) {
                    sp.edit().putString(OcrRouter.KEY_CUSTOM_MODEL, cm).apply();
                    List<ModelStore.ModelItem> models = ModelStore.loadModels(this);
                    String rKey = ModelStore.PROVIDER_CUSTOM + ":" + cm;
                    if (ModelStore.findModelByRouteKey(models, rKey) == null) {
                        models.add(new ModelStore.ModelItem(
                                ModelStore.PROVIDER_CUSTOM, cm, cm, "自定义模型",
                                false, false, true, false));
                        ModelStore.saveModels(this, models);
                    }
                }
            }
            LocalDataStore.saveAsync(this);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            refreshUi();
            Toast.makeText(this, "已保存 " + p.name + " 配置", Toast.LENGTH_SHORT).show();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));

        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    public interface ModelPickCallback {
        void onModelPicked(String modelId);
    }

    /** 通用的远程 /v1/models 拉取与筛选选择弹窗（OcrSettingsActivity 与 ModelManagerActivity 共用）。 */
    public static void fetchAndPickModel(final Activity act, final String baseUrl, final String apiKey,
                                         final ModelPickCallback callback) {
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            Toast.makeText(act, "请先填写接口地址 (Base URL)", Toast.LENGTH_SHORT).show();
            return;
        }
        final UiKit.LoadingHud hud = UiKit.showLoadingHud(act, "正在拉取模型列表...", null);
        AppExecutors.runNetwork(() -> {
            List<String> models = null;
            Exception err = null;
            try {
                models = OcrRouter.fetchModelsList(baseUrl, apiKey);
            } catch (Exception e) {
                err = e;
            }
            final List<String> finalModels = models;
            final Exception finalErr = err;
            act.runOnUiThread(() -> {
                hud.dismiss();
                if (act.isFinishing() || act.isDestroyed()) return;
                if (finalErr != null) {
                    Toast.makeText(act, "❌ " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
                    return;
                }
                if (finalModels == null || finalModels.isEmpty()) {
                    Toast.makeText(act, "接口未返回可用模型列表", Toast.LENGTH_SHORT).show();
                    return;
                }
                showModelPickerDialog(act, baseUrl, finalModels, callback);
            });
        });
    }

    private void fetchAndPickModel(String baseUrl, String apiKey, ModelPickCallback cb) {
        fetchAndPickModel(this, baseUrl, apiKey, cb);
    }

    private static void showModelPickerDialog(final Activity act, final String baseUrl, final List<String> allModels,
                                              final ModelPickCallback callback) {
        LinearLayout card = UiKit.createDialogCard(act, 320);
        card.addView(UiKit.text(act, "选择模型（共 " + allModels.size() + " 个）", 15f, UiKit.textMain(act), true));
        UiKit.addFreeModelsLink(act, card, baseUrl);

        final EditText etFilter = UiKit.input(act, "输入关键词过滤模型，如 gemini / qwen / gpt");
        card.addView(etFilter, UiKit.matchWrap(act, 8));

        ScrollView sv = new ScrollView(act);
        final LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

        final Dialog[] dlgRef = new Dialog[1];
        final Runnable renderFilter = () -> {
            list.removeAllViews();
            String q = etFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for (final String id : allModels) {
                if (!q.isEmpty() && !id.toLowerCase(Locale.ROOT).contains(q)) continue;
                shown++;
                int cls = com.shuatidazi.app.model.ModelPricing.classify(baseUrl, id);
                String tagText = com.shuatidazi.app.model.ModelPricing.label(cls);
                String cap = com.shuatidazi.app.model.ModelCatalog.inferCapability(baseUrl, id);
                String capText = ModelStore.getCapabilityLabel(cap);
                TextView row = UiKit.text(act, id + "   [" + capText + " · " + tagText + "]", 13f,
                        cls == com.shuatidazi.app.model.ModelPricing.PAID ? UiKit.amberText(act) : UiKit.textMain(act), false);
                row.setPadding(UiKit.dp(act, 10), UiKit.dp(act, 9), UiKit.dp(act, 10), UiKit.dp(act, 9));
                row.setBackground(UiKit.rounded(act, UiKit.bgSurface(act), 8, UiKit.border(act)));
                row.setOnClickListener(v -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    if (callback != null) callback.onModelPicked(id);
                });
                list.addView(row, UiKit.matchWrap(act, 5));
                if (shown >= 120) break;
            }
            if (shown == 0) {
                TextView empty = UiKit.text(act, "未匹配到相关模型", 13f, UiKit.textSub(act), false);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(0, UiKit.dp(act, 24), 0, UiKit.dp(act, 24));
                list.addView(empty);
            }
        };
        etFilter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { renderFilter.run(); }
        });
        renderFilter.run();

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(act, 300));
        svLp.topMargin = UiKit.dp(act, 6);
        card.addView(sv, svLp);

        LinearLayout footer = new LinearLayout(act);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        Button btnClose = UiKit.pillButton(act, "关闭", UiKit.bgSubtle(act), UiKit.textBody(act), UiKit.border(act));
        btnClose.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        footer.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 32)));
        card.addView(footer, UiKit.matchWrap(act, 10));

        Dialog dlg = UiKit.createCleanDialog(act, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showExportBackupDialog() {
        LinearLayout card = UiKit.createDialogCard(this, 310);
        card.addView(UiKit.text(this, "📤 导出配置备份", 15.5f, UiKit.textMain(this), true));
        card.addView(UiKit.text(this, "包含模型清单、常用语、久坐设置、倒数日与生词本", 12f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));

        final Switch swIncludeKeys = UiKit.addSwitchRow(this, card, "包含 API Key", "跨设备自用请开启；分享给他人请关闭", true, null);

        card.addView(UiKit.text(this, "加密口令（可选，留空为明文 JSON）", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etPass = UiKit.input(this, "留空不加密；输入口令则使用 AES-256-GCM 加密");
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        card.addView(etPass, UiKit.matchWrap(this, 4));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, cLp);

        Button btnGo = UiKit.pillButton(this, "选择保存位置", UiKit.BLUE, "#FFFFFF", null);
        btnGo.setOnClickListener(v -> {
            try {
                boolean incKeys = swIncludeKeys.isChecked();
                String pass = etPass.getText().toString().trim();
                pendingExportPayload = LocalDataStore.buildExportPayload(this, incKeys, pass);
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/json");
                intent.putExtra(Intent.EXTRA_TITLE, pass.isEmpty() ? "shuatibuddy_backup.json" : "shuatibuddy_backup.enc.json");
                startActivityForResult(intent, REQ_EXPORT_BACKUP);
            } catch (Exception e) {
                Toast.makeText(this, "❌ 生成备份失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
        actions.addView(btnGo, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void launchSafImportPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQ_IMPORT_BACKUP);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开文件选择器: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (requestCode == REQ_EXPORT_BACKUP && pendingExportPayload != null) {
            final String payload = pendingExportPayload;
            pendingExportPayload = null;
            AppExecutors.runIo(() -> {
                Exception err = null;
                try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os == null) throw new Exception("无法写入目标文件");
                    os.write(payload.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                } catch (Exception e) {
                    err = e;
                }
                final Exception finalErr = err;
                runOnUiThread(() -> {
                    if (finalErr != null) {
                        Toast.makeText(this, "❌ 导出失败: " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "✅ 配置备份已导出", Toast.LENGTH_SHORT).show();
                    }
                });
            });
        } else if (requestCode == REQ_IMPORT_BACKUP) {
            AppExecutors.runIo(() -> {
                String raw = null;
                Exception err = null;
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    if (is == null) throw new Exception("无法读取所选文件");
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    }
                    raw = sb.toString();
                } catch (Exception e) {
                    err = e;
                }
                final String finalRaw = raw;
                final Exception finalErr = err;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (finalErr != null) {
                        Toast.makeText(this, "❌ 读取失败: " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (LocalDataStore.isEncryptedPayload(finalRaw)) {
                        showDecryptImportDialog(finalRaw);
                    } else {
                        performImportPayload(finalRaw, null);
                    }
                });
            });
        }
    }

    private void showDecryptImportDialog(final String encryptedRaw) {
        LinearLayout card = UiKit.createDialogCard(this, 300);
        card.addView(UiKit.text(this, "🔒 输入备份解密口令", 15.5f, UiKit.textMain(this), true));
        final EditText etPass = UiKit.input(this, "请输入导出时设置的口令");
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        card.addView(etPass, UiKit.matchWrap(this, 10));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, cLp);

        Button btnOk = UiKit.pillButton(this, "解密导入", UiKit.BLUE, "#FFFFFF", null);
        btnOk.setOnClickListener(v -> {
            String pass = etPass.getText().toString().trim();
            if (pass.isEmpty()) {
                Toast.makeText(this, "请输入口令", Toast.LENGTH_SHORT).show();
                return;
            }
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            performImportPayload(encryptedRaw, pass);
        });
        actions.addView(btnOk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void performImportPayload(final String raw, final String passphrase) {
        AppExecutors.runIo(() -> {
            boolean ok = false;
            Exception err = null;
            try {
                ok = LocalDataStore.importPayload(this, raw, passphrase);
            } catch (Exception e) {
                err = e;
            }
            final boolean finalOk = ok;
            final Exception finalErr = err;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalErr != null) {
                    Toast.makeText(this, "❌ " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
                } else if (finalOk) {
                    ModelHealthTracker.clearAll();
                    refreshUi();
                    Toast.makeText(this, "✅ 已成功导入全部配置", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "❌ 备份文件格式无效", Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private static String getProviderColorHex(String id) {
        return ModelStore.getProviderColorHex(id);
    }

    private static String getProviderHint(String id) {
        return ModelStore.getProviderHint(id);
    }

    private static String maskKey(String key) {
        if (key == null || key.trim().isEmpty()) return "未设置";
        String k = key.trim();
        if (k.length() <= 8) return "••••";
        return k.substring(0, 4) + "••••" + k.substring(k.length() - 4);
    }
}

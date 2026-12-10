package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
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

import java.util.ArrayList;
import java.util.List;

/**
 * 文字识别设置页（单一配置入口）：
 * 1. 识别行为（首选策略、核对浮窗、自动兜底）
 * 2. 服务渠道与 API Key（唯一 Key 配置处，并支持调整渠道优先级）
 * 3. 模型管理入口（专注模型增删与排序，不再重复配置 Key）
 */
public class OcrSettingsActivity extends Activity {
    private SharedPreferences sp;
    private TextView tvSelectedRouteValue;
    private Switch swVerify;
    private Switch swAutoFallback;
    private LinearLayout providerListContainer;
    private TextView tvModelSummary;
    private boolean syncingUi = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        setResult(RESULT_OK);
        sp = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.BG_PAGE));
        root.addView(UiKit.topBar(this, "文字识别设置"));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, UiKit.dp(this, 24));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 卡片 1：识别行为
        LinearLayout behaviorCard = UiKit.card(this);
        behaviorCard.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 6), UiKit.dp(this, 14), UiKit.dp(this, 6));

        // 首选模型行
        LinearLayout routeRow = new LinearLayout(this);
        routeRow.setOrientation(LinearLayout.HORIZONTAL);
        routeRow.setGravity(Gravity.CENTER_VERTICAL);
        routeRow.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));
        routeRow.setOnClickListener(v -> showRoutePickerDialog());

        LinearLayout routeLeft = new LinearLayout(this);
        routeLeft.setOrientation(LinearLayout.VERTICAL);
        routeLeft.addView(UiKit.text(this, "首选识别模型", 14.5f, UiKit.TEXT_MAIN, true));
        routeLeft.addView(UiKit.text(this, "未配置 Key 的渠道会自动跳过", 11.5f, UiKit.TEXT_SUB, false),
                UiKit.matchWrap(this, 2));
        routeRow.addView(routeLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvSelectedRouteValue = UiKit.text(this, "自动按优先级", 13f, UiKit.BLUE, true);
        tvSelectedRouteValue.setSingleLine(true);
        tvSelectedRouteValue.setMaxWidth(UiKit.dp(this, 150));
        tvSelectedRouteValue.setEllipsize(TextUtils.TruncateAt.END);
        routeRow.addView(tvSelectedRouteValue);

        TextView arrow = UiKit.text(this, " ›", 18f, "#94A3B8", false);
        routeRow.addView(arrow);
        behaviorCard.addView(routeRow);

        behaviorCard.addView(UiKit.hairline(this, 0));

        swVerify = addSwitchRow(behaviorCard, "识别后弹出核对浮窗", "支持编辑、一键换模型与快捷复制",
                sp.getBoolean(MainActivity.KEY_SHOW_VERIFY, true), checked -> {
                    sp.edit().putBoolean(MainActivity.KEY_SHOW_VERIFY, checked).apply();
                    LocalDataStore.saveAsync(this);
                });

        behaviorCard.addView(UiKit.hairline(this, 0));

        swAutoFallback = addSwitchRow(behaviorCard, "自动切换备用渠道", "遇限流或报错时按优先级自动重试",
                sp.getBoolean(MainActivity.KEY_AUTO_FALLBACK, true), checked -> {
                    sp.edit().putBoolean(MainActivity.KEY_AUTO_FALLBACK, checked).apply();
                    LocalDataStore.saveAsync(this);
                });

        body.addView(behaviorCard, UiKit.matchWrap(this, 0));

        // 卡片 2：服务渠道与 API Key（唯一配置入口）
        LinearLayout providerHeader = new LinearLayout(this);
        providerHeader.setOrientation(LinearLayout.HORIZONTAL);
        providerHeader.setGravity(Gravity.CENTER_VERTICAL);
        providerHeader.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 16), UiKit.dp(this, 4), UiKit.dp(this, 6));
        providerHeader.addView(UiKit.text(this, "服务渠道与 API Key", 13f, UiKit.TEXT_SUB, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        providerHeader.addView(UiKit.text(this, "点击配置 · ▲▼ 调优先级", 11.5f, "#94A3B8", false));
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
        modelInfo.addView(UiKit.text(this, "模型列表与优先级", 14.5f, UiKit.TEXT_MAIN, true));
        tvModelSummary = UiKit.text(this, "拖拽调整模型顺序 · 添加或编辑自定义模型", 12f, UiKit.TEXT_SUB, false);
        modelInfo.addView(tvModelSummary, UiKit.matchWrap(this, 2));
        modelRow.addView(modelInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        modelRow.addView(UiKit.text(this, "›", 20f, "#94A3B8", false));
        modelCard.addView(modelRow);
        body.addView(modelCard, UiKit.matchWrap(this, 14));

        setContentView(root);
        MainActivity.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
    }

    private interface ToggleCallback {
        void onChanged(boolean checked);
    }

    private Switch addSwitchRow(LinearLayout parent, String title, String sub, boolean init, ToggleCallback cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(UiKit.text(this, title, 14.5f, UiKit.TEXT_MAIN, true));
        left.addView(UiKit.text(this, sub, 11.5f, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 2));
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = UiKit.toggle(this, init);
        sw.setOnCheckedChangeListener((b, isChecked) -> {
            if (!syncingUi && cb != null) cb.onChanged(isChecked);
        });
        row.addView(sw);
        parent.addView(row);
        return sw;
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

            // 渠道色点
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
            titleLine.addView(UiKit.text(this, p.name, 14.5f, UiKit.TEXT_MAIN, true));

            TextView badge = UiKit.text(this, ready ? "已配置" : "未配置", 10.5f,
                    ready ? "#15803D" : "#94A3B8", true);
            badge.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 1), UiKit.dp(this, 6), UiKit.dp(this, 1));
            badge.setBackground(UiKit.rounded(this, ready ? "#DCFCE7" : "#F1F5F9", 8, null));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.leftMargin = UiKit.dp(this, 8);
            titleLine.addView(badge, bLp);
            info.addView(titleLine);

            String sub = ready ? maskKey(p.apiKey) : getProviderHint(p.id);
            TextView tvSub = UiKit.text(this, sub, 11.5f, UiKit.TEXT_SUB, false);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(tvSub, UiKit.matchWrap(this, 2));

            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // 轻量上下调序按钮
            TextView btnUp = UiKit.text(this, "▲", 11f, i == 0 ? "#CBD5E1" : "#64748B", false);
            btnUp.setGravity(Gravity.CENTER);
            btnUp.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6));
            if (i > 0) {
                btnUp.setOnClickListener(v -> moveProvider(index, index - 1));
            }
            row.addView(btnUp);

            TextView btnDown = UiKit.text(this, "▼", 11f, i == providers.size() - 1 ? "#CBD5E1" : "#64748B", false);
            btnDown.setGravity(Gravity.CENTER);
            btnDown.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6));
            if (i < providers.size() - 1) {
                btnDown.setOnClickListener(v -> moveProvider(index, index + 1));
            }
            row.addView(btnDown);

            row.addView(UiKit.text(this, "›", 18f, "#94A3B8", false));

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
            keys.add(r.routeKey);
            titles.add(r.providerName + " · " + r.shortLabel);
            subs.add(r.modelId);
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiKit.rounded(this, "#FFFFFF", 16, "#E2E8F0"));
        card.setElevation(UiKit.dp(this, 12));
        card.setMinimumWidth(UiKit.dp(this, 310));
        card.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 14), UiKit.dp(this, 14), UiKit.dp(this, 10));

        card.addView(UiKit.text(this, "选择首选识别模型", 15f, UiKit.TEXT_MAIN, true));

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
                item.setBackground(UiKit.rounded(this, "#EFF6FF", 10, "#BFDBFE"));
            }

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(UiKit.text(this, titles.get(i), 13.5f, selected ? UiKit.BLUE : UiKit.TEXT_MAIN, true));
            TextView sub = UiKit.text(this, subs.get(i), 11f, UiKit.TEXT_SUB, false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(sub, UiKit.matchWrap(this, 1));
            item.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (selected) {
                item.addView(UiKit.text(this, "✓", 15f, UiKit.BLUE, true));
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

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.25f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showEditProviderDialog(final String providerId) {
        final List<ModelStore.ProviderConfig> providers = ModelStore.loadProviders(this);
        final ModelStore.ProviderConfig p = ModelStore.findProvider(providers, providerId);
        if (p == null) return;
        final boolean isCustom = ModelStore.PROVIDER_CUSTOM.equals(p.id);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiKit.rounded(this, "#FFFFFF", 16, "#E2E8F0"));
        card.setElevation(UiKit.dp(this, 12));
        card.setMinimumWidth(UiKit.dp(this, 310));
        card.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14));

        card.addView(UiKit.text(this, "配置 " + p.name, 15.5f, UiKit.TEXT_MAIN, true));
        card.addView(UiKit.text(this, getProviderHint(p.id), 12f, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 2));

        card.addView(UiKit.text(this, "API Key", 12.5f, "#334155", true), UiKit.matchWrap(this, 12));
        final EditText etKey = UiKit.input(this, "粘贴 API Key（留空则跳过此渠道）");
        etKey.setText(p.apiKey);
        card.addView(etKey, UiKit.matchWrap(this, 5));

        card.addView(UiKit.text(this, "接口地址 (Base URL)", 12.5f, "#334155", true), UiKit.matchWrap(this, 10));
        final EditText etUrl = UiKit.input(this, "如 https://api.example.com/v1");
        etUrl.setText(p.baseUrl);
        card.addView(etUrl, UiKit.matchWrap(this, 5));

        final EditText etCustomModel;
        if (isCustom) {
            card.addView(UiKit.text(this, "默认模型 ID（可选）", 12.5f, "#334155", true), UiKit.matchWrap(this, 10));
            etCustomModel = UiKit.input(this, "如 gemini-2.5-flash");
            OcrRouter.Config cfg = OcrRouter.loadConfig(this);
            List<OcrRouter.Route> cRoutes = OcrRouter.getRoutesForProvider(cfg, ModelStore.PROVIDER_CUSTOM);
            etCustomModel.setText(!cRoutes.isEmpty()
                    ? cRoutes.get(0).modelId
                    : sp.getString(OcrRouter.KEY_CUSTOM_MODEL, ""));
            card.addView(etCustomModel, UiKit.matchWrap(this, 5));
        } else {
            etCustomModel = null;
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        final Dialog[] dlgRef = new Dialog[1];

        if (!isCustom) {
            Button btnDef = UiKit.pillButton(this, "默认地址", "#F1F5F9", "#64748B", "#E2E8F0");
            btnDef.setOnClickListener(v -> etUrl.setText(ModelStore.getDefaultBaseUrl(p.id)));
            actions.addView(btnDef, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        }

        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        Button btnCancel = UiKit.pillButton(this, "取消", "#F1F5F9", "#475569", "#E2E8F0");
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

        card.addView(actions, UiKit.matchWrap(this, 16));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.25f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private static String getProviderColorHex(String id) {
        if (ModelStore.PROVIDER_MODELSCOPE.equals(id)) return "#2563EB";
        if (ModelStore.PROVIDER_SILICONFLOW.equals(id)) return "#0D9488";
        if (ModelStore.PROVIDER_ZHIPU.equals(id)) return "#4F46E5";
        return "#64748B";
    }

    private static String getProviderHint(String id) {
        if (ModelStore.PROVIDER_MODELSCOPE.equals(id)) return "modelscope.cn 免费（实名后可用）";
        if (ModelStore.PROVIDER_SILICONFLOW.equals(id)) return "cloud.siliconflow.cn 免费 OCR 模型";
        if (ModelStore.PROVIDER_ZHIPU.equals(id)) return "open.bigmodel.cn 免费视觉模型";
        return "自定义 OpenAI 兼容接口（如 Gemini 代理）";
    }

    private static String maskKey(String key) {
        if (key == null || key.trim().isEmpty()) return "未设置";
        String k = key.trim();
        if (k.length() <= 8) return "••••";
        return k.substring(0, 4) + "••••" + k.substring(k.length() - 4);
    }
}

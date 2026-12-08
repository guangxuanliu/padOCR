package com.fenbi.zhipuocr;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class ModelManagerActivity extends Activity {
    private static final int REQ_EXPORT_MODELS = 2001;
    private static final int REQ_IMPORT_MODELS = 2002;

    private static final int TAB_MODELS = 0;
    private static final int TAB_PROVIDERS = 1;

    private List<ModelStore.ProviderConfig> providers;
    private List<ModelStore.ModelItem> models;
    private int currentTab = TAB_MODELS;

    private Button btnTabModels;
    private Button btnTabProviders;
    private LinearLayout modelSubBar;
    private TextView tvTip;
    private ScrollView scrollView;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        reloadData();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F8FAFC"));

        // 顶部栏
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.WHITE);
        topBar.setElevation(dp(4));
        topBar.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("🤖 模型与渠道管理");
        tvTitle.setTextColor(Color.parseColor("#0F172A"));
        tvTitle.setTextSize(16.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        topBar.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnImport = makeCompactBtn("导入", "#DBEAFE", "#1D4ED8");
        btnImport.setOnClickListener(v -> showImportMenu());
        LinearLayout.LayoutParams impLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        impLp.rightMargin = dp(6);
        topBar.addView(btnImport, impLp);

        Button btnExport = makeCompactBtn("导出", "#DCFCE7", "#15803D");
        btnExport.setOnClickListener(v -> showExportMenu());
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        expLp.rightMargin = dp(6);
        topBar.addView(btnExport, expLp);

        Button btnDone = makeCompactBtn("完成", "#E2E8F0", "#1E293B");
        btnDone.setOnClickListener(v -> finish());
        topBar.addView(btnDone, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Tab 切换栏
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(Color.parseColor("#EEF2FF"));
        tabBar.setPadding(dp(12), dp(8), dp(12), dp(8));

        btnTabModels = MainActivity.createActionButton(this, "📋 模型优先级", "#2563EB", "#FFFFFF");
        btnTabModels.setTextSize(13.5f);
        btnTabModels.setOnClickListener(v -> switchTab(TAB_MODELS));
        LinearLayout.LayoutParams t1Lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        t1Lp.rightMargin = dp(8);
        tabBar.addView(btnTabModels, t1Lp);

        btnTabProviders = MainActivity.createActionButton(this, "🏢 渠道顺序 & API Key", "#FFFFFF", "#334155");
        btnTabProviders.setTextSize(13.5f);
        btnTabProviders.setOnClickListener(v -> switchTab(TAB_PROVIDERS));
        tabBar.addView(btnTabProviders, new LinearLayout.LayoutParams(0, dp(38), 1f));

        root.addView(tabBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 模型操作子栏（仅在模型 Tab 显示）
        modelSubBar = new LinearLayout(this);
        modelSubBar.setOrientation(LinearLayout.HORIZONTAL);
        modelSubBar.setGravity(Gravity.CENTER_VERTICAL);
        modelSubBar.setPadding(dp(14), dp(8), dp(14), dp(2));

        Button btnAddModel = makeCompactBtn("+ 添加模型", "#2563EB", "#FFFFFF");
        btnAddModel.setOnClickListener(v -> showEditModelDialog(-1));
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        addLp.rightMargin = dp(8);
        modelSubBar.addView(btnAddModel, addLp);

        Button btnSortByProvider = makeCompactBtn("按渠道顺序整理", "#E0E7FF", "#3730A3");
        btnSortByProvider.setOnClickListener(v -> {
            ModelStore.sortModelsByProviderOrder(models, providers);
            persistModels();
            renderCurrentList();
            Toast.makeText(this, "已按当前渠道顺序重排模型", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        sortLp.rightMargin = dp(8);
        modelSubBar.addView(btnSortByProvider, sortLp);

        Button btnResetModels = makeCompactBtn("恢复预设模型", "#FEE2E2", "#B91C1C");
        btnResetModels.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("恢复预设模型列表？")
                .setMessage("将恢复默认模型清单与优先级，已保存的各平台 API Key 不会丢失。")
                .setPositiveButton("恢复", (d, w) -> {
                    models = new ArrayList<>(ModelStore.getDefaultModels());
                    ModelStore.sortModelsByProviderOrder(models, providers);
                    persistModels();
                    renderCurrentList();
                    Toast.makeText(this, "✅ 已恢复预设模型列表", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show());
        modelSubBar.addView(btnResetModels, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));

        root.addView(modelSubBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvTip = new TextView(this);
        tvTip.setTextColor(Color.parseColor("#64748B"));
        tvTip.setTextSize(12);
        tvTip.setPadding(dp(14), dp(6), dp(14), dp(4));
        root.addView(tvTip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scrollView = new ScrollView(this);
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(dp(14), dp(6), dp(14), dp(18));
        scrollView.addView(listContainer);

        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        switchTab(TAB_MODELS);
        MainActivity.showLastCrashIfAny(this);
    }

    private void reloadData() {
        providers = new ArrayList<>(ModelStore.loadProviders(this));
        models = new ArrayList<>(ModelStore.loadModels(this));
    }

    private void switchTab(int tab) {
        currentTab = tab;
        setBtnStyle(btnTabModels, tab == TAB_MODELS ? "#2563EB" : "#FFFFFF", tab == TAB_MODELS ? "#FFFFFF" : "#334155");
        setBtnStyle(btnTabProviders, tab == TAB_PROVIDERS ? "#2563EB" : "#FFFFFF", tab == TAB_PROVIDERS ? "#FFFFFF" : "#334155");
        modelSubBar.setVisibility(tab == TAB_MODELS ? View.VISIBLE : View.GONE);
        tvTip.setText(tab == TAB_MODELS
                ? "按住左侧 ⠿ 上下拖动调整识别优先顺序 · 点「自动」可切换是否参与限流兜底"
                : "按住左侧 ⠿ 调整渠道优先顺序（拖动后自动同步重排模型队列）· 点击右侧配置 API Key");
        renderCurrentList();
    }

    private void renderCurrentList() {
        if (currentTab == TAB_MODELS) {
            renderModelList();
        } else {
            renderProviderList();
        }
    }

    private void renderModelList() {
        listContainer.removeAllViews();
        if (models.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无模型，请点击上方「+ 添加模型」或「恢复预设模型」");
            empty.setTextColor(Color.parseColor("#64748B"));
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(40), dp(16), dp(40));
            listContainer.addView(empty);
            return;
        }

        final int rowGapPx = dp(8);
        for (int i = 0; i < models.size(); i++) {
            final ModelStore.ModelItem item = models.get(i);
            final ModelStore.ProviderConfig prov = ModelStore.findProvider(providers, item.providerId);
            final String provName = prov != null ? prov.name : ModelStore.getDefaultProviderName(item.providerId);

            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(9), dp(8), dp(9));
            applyRowStyle(row, false);

            TextView dragHandle = createDragHandle();
            row.addView(dragHandle, new LinearLayout.LayoutParams(
                    dp(40), ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);

            LinearLayout headLine = new LinearLayout(this);
            headLine.setOrientation(LinearLayout.HORIZONTAL);
            headLine.setGravity(Gravity.CENTER_VERTICAL);

            TextView badge = new TextView(this);
            badge.setText(provName);
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(10.5f);
            badge.setTypeface(null, Typeface.BOLD);
            badge.setPadding(dp(6), dp(2), dp(6), dp(2));
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(Color.parseColor(getProviderColorHex(item.providerId)));
            badgeBg.setCornerRadius(dp(5));
            badge.setBackground(badgeBg);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.rightMargin = dp(6);
            headLine.addView(badge, bLp);

            TextView tvName = new TextView(this);
            tvName.setText((i + 1) + ". " + item.shortLabel);
            tvName.setTextColor(Color.parseColor("#0F172A"));
            tvName.setTextSize(13.5f);
            tvName.setTypeface(null, Typeface.BOLD);
            tvName.setSingleLine(true);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            headLine.addView(tvName, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            infoCol.addView(headLine);

            TextView tvSub = new TextView(this);
            StringBuilder sub = new StringBuilder(item.modelId);
            if (item.dedicatedOcr) sub.append(" · 专用OCR");
            if (item.disableThinking) sub.append(" · 关思考");
            if (item.paid) sub.append(" · 付费");
            if (item.note != null && !item.note.trim().isEmpty()) {
                sub.append("\n").append(item.note.trim());
            }
            tvSub.setText(sub.toString());
            tvSub.setTextColor(Color.parseColor("#475569"));
            tvSub.setTextSize(11.5f);
            tvSub.setMaxLines(2);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(tvSub);

            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoLp.leftMargin = dp(2);
            infoLp.rightMargin = dp(6);
            row.addView(infoCol, infoLp);

            Button btnAuto = makeCompactBtn(
                    item.autoFallback ? "自动" : "手动",
                    item.autoFallback ? "#DCFCE7" : "#F1F5F9",
                    item.autoFallback ? "#15803D" : "#64748B");
            btnAuto.setTextSize(11.5f);
            btnAuto.setOnClickListener(v -> {
                item.autoFallback = !item.autoFallback;
                persistModels();
                renderModelList();
            });
            LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            autoLp.rightMargin = dp(5);
            row.addView(btnAuto, autoLp);

            Button btnEdit = makeCompactBtn("编辑", "#DBEAFE", "#1D4ED8");
            btnEdit.setTextSize(11.5f);
            btnEdit.setOnClickListener(v -> {
                int idx = listContainer.indexOfChild(row);
                if (idx >= 0) showEditModelDialog(idx);
            });
            LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            editLp.rightMargin = dp(5);
            row.addView(btnEdit, editLp);

            Button btnDel = makeCompactBtn("删", "#FEE2E2", "#B91C1C");
            btnDel.setTextSize(11.5f);
            btnDel.setOnClickListener(v -> {
                int idx = listContainer.indexOfChild(row);
                if (idx >= 0 && idx < models.size()) {
                    models.remove(idx);
                    persistModels();
                    renderModelList();
                }
            });
            row.addView(btnDel, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));

            attachDragReorder(dragHandle, row, rowGapPx, models.size(), (fromIdx, toIdx) -> {
                ModelStore.ModelItem moved = models.remove(fromIdx);
                models.add(toIdx, moved);
                persistModels();
                listContainer.post(this::renderModelList);
            });

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = rowGapPx;
            listContainer.addView(row, rowLp);
        }
    }

    private void renderProviderList() {
        listContainer.removeAllViews();
        final int rowGapPx = dp(10);
        for (int i = 0; i < providers.size(); i++) {
            final ModelStore.ProviderConfig p = providers.get(i);
            boolean hasKey = p.apiKey != null && !p.apiKey.trim().isEmpty();

            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(6), dp(12), dp(10), dp(12));
            applyRowStyle(row, false);

            TextView dragHandle = createDragHandle();
            row.addView(dragHandle, new LinearLayout.LayoutParams(
                    dp(42), ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);

            LinearLayout titleLine = new LinearLayout(this);
            titleLine.setOrientation(LinearLayout.HORIZONTAL);
            titleLine.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvName = new TextView(this);
            tvName.setText((i + 1) + ". " + p.name + " (" + p.id + ")");
            tvName.setTextColor(Color.parseColor("#0F172A"));
            tvName.setTextSize(14.5f);
            tvName.setTypeface(null, Typeface.BOLD);
            titleLine.addView(tvName, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvStatus = new TextView(this);
            tvStatus.setText(hasKey ? "已配置" : "未填Key");
            tvStatus.setTextColor(Color.parseColor(hasKey ? "#15803D" : "#94A3B8"));
            tvStatus.setTextSize(11.5f);
            tvStatus.setTypeface(null, Typeface.BOLD);
            titleLine.addView(tvStatus);
            infoCol.addView(titleLine);

            TextView tvUrl = new TextView(this);
            tvUrl.setText("接口: " + (p.baseUrl.isEmpty() ? "未填写" : p.baseUrl));
            tvUrl.setTextColor(Color.parseColor("#475569"));
            tvUrl.setTextSize(12);
            tvUrl.setSingleLine(true);
            tvUrl.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(tvUrl);

            TextView tvKey = new TextView(this);
            tvKey.setText("Key: " + maskKey(p.apiKey));
            tvKey.setTextColor(Color.parseColor("#64748B"));
            tvKey.setTextSize(12);
            infoCol.addView(tvKey);

            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoLp.leftMargin = dp(4);
            infoLp.rightMargin = dp(8);
            row.addView(infoCol, infoLp);

            Button btnConfig = makeCompactBtn("配置 Key", "#2563EB", "#FFFFFF");
            btnConfig.setTextSize(12);
            btnConfig.setOnClickListener(v -> {
                int idx = listContainer.indexOfChild(row);
                if (idx >= 0 && idx < providers.size()) showEditProviderDialog(idx);
            });
            row.addView(btnConfig, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

            attachDragReorder(dragHandle, row, rowGapPx, providers.size(), (fromIdx, toIdx) -> {
                ModelStore.ProviderConfig moved = providers.remove(fromIdx);
                providers.add(toIdx, moved);
                ModelStore.sortModelsByProviderOrder(models, providers);
                persistProviders();
                persistModels();
                listContainer.post(this::renderProviderList);
            });

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = rowGapPx;
            listContainer.addView(row, rowLp);
        }
    }

    private interface ReorderCallback {
        void onReordered(int fromIdx, int toIdx);
    }

    private void attachDragReorder(
            View dragHandle,
            final View row,
            final int rowGapPx,
            final int itemCount,
            final ReorderCallback callback) {

        dragHandle.setOnTouchListener(new View.OnTouchListener() {
            private float startRawY;
            private int startIdx = -1;
            private int targetIdx = -1;
            private float[] centers;
            private float minDy, maxDy;
            private float dragUnitH;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                try {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN: {
                            startIdx = listContainer.indexOfChild(row);
                            int count = listContainer.getChildCount();
                            if (startIdx < 0 || startIdx >= itemCount || count <= 1) {
                                startIdx = -1;
                                return false;
                            }
                            targetIdx = startIdx;
                            startRawY = event.getRawY();
                            centers = new float[count];
                            for (int k = 0; k < count; k++) {
                                View ch = listContainer.getChildAt(k);
                                centers[k] = (ch.getTop() + ch.getBottom()) * 0.5f;
                            }
                            View first = listContainer.getChildAt(0);
                            View last = listContainer.getChildAt(count - 1);
                            dragUnitH = row.getHeight() + rowGapPx;
                            minDy = first.getTop() - row.getTop() - dp(4);
                            maxDy = last.getBottom() - row.getBottom() + dp(4);

                            if (scrollView != null) scrollView.requestDisallowInterceptTouchEvent(true);
                            applyRowStyle(row, true);
                            row.setTranslationZ(dp(8));
                            row.setElevation(dp(8));
                            return true;
                        }
                        case MotionEvent.ACTION_MOVE: {
                            if (startIdx < 0 || centers == null) return false;
                            if (scrollView != null) scrollView.requestDisallowInterceptTouchEvent(true);
                            float dy = event.getRawY() - startRawY;
                            if (dy < minDy) dy = minDy;
                            if (dy > maxDy) dy = maxDy;
                            row.setTranslationY(dy);

                            float draggedCenter = centers[startIdx] + dy;
                            int newTarget = startIdx;
                            if (dy > 0) {
                                for (int k = startIdx + 1; k < centers.length; k++) {
                                    if (draggedCenter > centers[k]) newTarget = k;
                                }
                            } else if (dy < 0) {
                                for (int k = startIdx - 1; k >= 0; k--) {
                                    if (draggedCenter < centers[k]) newTarget = k;
                                }
                            }

                            if (newTarget != targetIdx) {
                                targetIdx = newTarget;
                                for (int k = 0; k < listContainer.getChildCount(); k++) {
                                    if (k == startIdx) continue;
                                    View ch = listContainer.getChildAt(k);
                                    float shift = 0f;
                                    if (targetIdx > startIdx && k > startIdx && k <= targetIdx) {
                                        shift = -dragUnitH;
                                    } else if (targetIdx < startIdx && k >= targetIdx && k < startIdx) {
                                        shift = dragUnitH;
                                    }
                                    ch.animate().translationY(shift).setDuration(110).start();
                                }
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL: {
                            if (scrollView != null) scrollView.requestDisallowInterceptTouchEvent(false);
                            if (startIdx >= 0) {
                                for (int k = 0; k < listContainer.getChildCount(); k++) {
                                    View ch = listContainer.getChildAt(k);
                                    ch.animate().cancel();
                                    ch.setTranslationY(0f);
                                }
                                row.setTranslationZ(0f);
                                row.setElevation(0f);
                                applyRowStyle(row, false);
                                if (targetIdx >= 0 && targetIdx != startIdx && targetIdx < itemCount) {
                                    callback.onReordered(startIdx, targetIdx);
                                }
                            }
                            startIdx = -1;
                            targetIdx = -1;
                            centers = null;
                            return true;
                        }
                        default:
                            return false;
                    }
                } catch (Throwable t) {
                    startIdx = -1;
                    targetIdx = -1;
                    centers = null;
                    return false;
                }
            }
        });
    }

    private void showEditModelDialog(final int editIdx) {
        final ModelStore.ModelItem existing = (editIdx >= 0 && editIdx < models.size())
                ? models.get(editIdx) : null;

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);

        TextView tvP = new TextView(this);
        tvP.setText("所属渠道:");
        box.addView(tvP);

        final List<String> pids = new ArrayList<>();
        final List<String> pnames = new ArrayList<>();
        for (ModelStore.ProviderConfig p : providers) {
            pids.add(p.id);
            pnames.add(p.name + " (" + p.id + ")");
        }
        final Spinner spProvider = new Spinner(this);
        ArrayAdapter<String> pAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, pnames);
        pAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spProvider.setAdapter(pAdapter);
        if (existing != null) {
            int sel = pids.indexOf(existing.providerId);
            if (sel >= 0) spProvider.setSelection(sel);
        }
        box.addView(spProvider);

        TextView tvId = new TextView(this);
        tvId.setText("\n模型 ID（完整填写，如 Qwen/Qwen4-35B-A3B）:");
        box.addView(tvId);
        final EditText etModelId = new EditText(this);
        etModelId.setSingleLine(true);
        etModelId.setHint("例如 Qwen/Qwen4-35B-A3B");
        if (existing != null) etModelId.setText(existing.modelId);
        box.addView(etModelId);

        TextView tvAlias = new TextView(this);
        tvAlias.setText("\n短标签（显示在换模型按钮上）:");
        box.addView(tvAlias);
        final EditText etShort = new EditText(this);
        etShort.setSingleLine(true);
        etShort.setHint("例如 Qwen4-35B");
        if (existing != null) etShort.setText(existing.shortLabel);
        box.addView(etShort);

        TextView tvNote = new TextView(this);
        tvNote.setText("\n备注说明（可选）:");
        box.addView(tvNote);
        final EditText etNote = new EditText(this);
        etNote.setSingleLine(true);
        etNote.setHint("例如 主力首选·极速多模态");
        if (existing != null) etNote.setText(existing.note);
        box.addView(etNote);

        final CheckBox cbAuto = new CheckBox(this);
        cbAuto.setText("参与自动调度与限流兜底");
        cbAuto.setChecked(existing == null || existing.autoFallback);
        box.addView(cbAuto);

        final CheckBox cbDedicated = new CheckBox(this);
        cbDedicated.setText("专用 OCR 模型（使用简短 Markdown/LaTeX 提示词）");
        cbDedicated.setChecked(existing != null && existing.dedicatedOcr);
        box.addView(cbDedicated);

        final CheckBox cbNoThink = new CheckBox(this);
        cbNoThink.setText("尝试关闭思考模式（适用于 Qwen4/3.5/3.8/GLM-4.6V）");
        cbNoThink.setChecked(existing != null && existing.disableThinking);
        box.addView(cbNoThink);

        final CheckBox cbPaid = new CheckBox(this);
        cbPaid.setText("标记为按量付费模型（按钮高亮提醒）");
        cbPaid.setChecked(existing != null && existing.paid);
        box.addView(cbPaid);

        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "添加模型" : "编辑模型")
                .setView(sv)
                .setPositiveButton("保存", (d, w) -> {
                    String pid = pids.get(spProvider.getSelectedItemPosition());
                    String mid = etModelId.getText().toString().trim();
                    String sLabel = etShort.getText().toString().trim();
                    String note = etNote.getText().toString().trim();
                    if (mid.isEmpty()) {
                        Toast.makeText(this, "模型 ID 不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (sLabel.isEmpty()) sLabel = mid;
                    if (existing == null) {
                        models.add(new ModelStore.ModelItem(
                                pid, mid, sLabel, note,
                                cbDedicated.isChecked(), cbNoThink.isChecked(),
                                cbAuto.isChecked(), cbPaid.isChecked()));
                    } else {
                        existing.providerId = pid;
                        existing.modelId = mid;
                        existing.shortLabel = sLabel;
                        existing.note = note;
                        existing.dedicatedOcr = cbDedicated.isChecked();
                        existing.disableThinking = cbNoThink.isChecked();
                        existing.autoFallback = cbAuto.isChecked();
                        existing.paid = cbPaid.isChecked();
                    }
                    persistModels();
                    renderModelList();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showEditProviderDialog(final int idx) {
        final ModelStore.ProviderConfig p = providers.get(idx);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);

        TextView tvUrl = new TextView(this);
        tvUrl.setText("接口 Base URL / 完整地址:");
        box.addView(tvUrl);

        final EditText etUrl = new EditText(this);
        etUrl.setSingleLine(true);
        etUrl.setText(p.baseUrl);
        etUrl.setHint("例如 https://api-inference.modelscope.cn/v1");
        box.addView(etUrl);

        TextView tvKey = new TextView(this);
        tvKey.setText("\nAPI Key / 访问令牌:");
        box.addView(tvKey);

        final EditText etKey = new EditText(this);
        etKey.setSingleLine(true);
        etKey.setText(p.apiKey);
        etKey.setHint("粘贴该平台的 API Key（留空则自动跳过该平台）");
        box.addView(etKey);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("配置渠道：" + p.name + " (" + p.id + ")")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String u = etUrl.getText().toString().trim();
                    if (u.isEmpty() && !ModelStore.PROVIDER_CUSTOM.equals(p.id)) {
                        u = ModelStore.getDefaultBaseUrl(p.id);
                    }
                    p.baseUrl = u;
                    p.apiKey = etKey.getText().toString().trim();
                    persistProviders();
                    renderProviderList();
                })
                .setNegativeButton("取消", null);

        if (!ModelStore.PROVIDER_CUSTOM.equals(p.id)) {
            builder.setNeutralButton("恢复默认地址", (d, w) -> {
                p.baseUrl = ModelStore.getDefaultBaseUrl(p.id);
                p.apiKey = etKey.getText().toString().trim();
                persistProviders();
                renderProviderList();
            });
        }
        builder.show();
    }

    private void showExportMenu() {
        String[] options = {
                "💾 导出配置为本地 JSON 文件（含 API Key 与排序）",
                "📋 复制配置 JSON 到剪贴板"
        };
        new AlertDialog.Builder(this)
                .setTitle("导出模型与 API 配置")
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        try {
                            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            intent.addCategory(Intent.CATEGORY_OPENABLE);
                            intent.setType("application/json");
                            intent.putExtra(Intent.EXTRA_TITLE, "padOCR_models_config.json");
                            startActivityForResult(intent, REQ_EXPORT_MODELS);
                        } catch (Exception e) {
                            Toast.makeText(this, "❌ 无法打开文件选择器: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    } else {
                        String json = ModelStore.exportConfigJson(this);
                        MainActivity.copyText(this, json, "✅ 已复制配置 JSON（含 API Key，请注意保管）");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showImportMenu() {
        String[] options = {
                "📂 从本地 JSON 文件导入",
                "📋 从剪贴板 / 文本粘贴 JSON 导入"
        };
        new AlertDialog.Builder(this)
                .setTitle("导入模型与 API 配置")
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        try {
                            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            intent.addCategory(Intent.CATEGORY_OPENABLE);
                            intent.setType("*/*");
                            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "*/*"});
                            startActivityForResult(intent, REQ_IMPORT_MODELS);
                        } catch (Exception e) {
                            Toast.makeText(this, "❌ 无法打开文件选择器: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    } else {
                        showPasteImportDialog();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showPasteImportDialog() {
        final EditText etJson = new EditText(this);
        etJson.setMinLines(6);
        etJson.setMaxLines(12);
        etJson.setGravity(Gravity.TOP | Gravity.START);
        etJson.setHint("粘贴导出的模型配置 JSON...");

        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                    String clipText = clip.getItemAt(0).getText().toString().trim();
                    if (clipText.startsWith("{")) {
                        etJson.setText(clipText);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);
        box.addView(etJson);

        new AlertDialog.Builder(this)
                .setTitle("粘贴 JSON 导入")
                .setView(box)
                .setPositiveButton("解析导入", (d, w) -> handleImportedJson(etJson.getText().toString()))
                .setNegativeButton("取消", null)
                .show();
    }

    private void handleImportedJson(String rawJson) {
        try {
            final ModelStore.ParsedImport parsed = ModelStore.parseConfigJson(rawJson);
            new AlertDialog.Builder(this)
                    .setTitle("确认导入配置")
                    .setMessage("解析到 " + parsed.providers.size() + " 个渠道、" + parsed.models.size() + " 个模型。\n\n"
                            + "• 覆盖导入：完全恢复备份的渠道顺序、API Key 与模型顺序\n"
                            + "• 合并补全：仅补充当前空白的 Key 并追加缺失模型")
                    .setPositiveButton("覆盖导入", (d, w) -> {
                        ModelStore.applyImportOverwrite(this, parsed);
                        reloadData();
                        renderCurrentList();
                        Toast.makeText(this, "✅ 已覆盖导入模型与 API 配置", Toast.LENGTH_LONG).show();
                    })
                    .setNeutralButton("合并补全", (d, w) -> {
                        ModelStore.applyImportMerge(this, parsed);
                        reloadData();
                        renderCurrentList();
                        Toast.makeText(this, "✅ 已合并导入配置", Toast.LENGTH_LONG).show();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } catch (Exception e) {
            Toast.makeText(this, "❌ JSON 解析失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();

        if (requestCode == REQ_EXPORT_MODELS) {
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os == null) throw new Exception("无法写入文件");
                String json = ModelStore.exportConfigJson(this);
                os.write(json.getBytes(StandardCharsets.UTF_8));
                os.flush();
                Toast.makeText(this, "✅ 已导出模型与 API 配置到本地文件", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "❌ 导出失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT_MODELS) {
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) throw new Exception("无法读取文件");
                BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append("\n");
                }
                handleImportedJson(sb.toString());
            } catch (Exception e) {
                Toast.makeText(this, "❌ 读取文件失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    private void persistProviders() {
        ModelStore.saveProviders(this, providers);
    }

    private void persistModels() {
        ModelStore.saveModels(this, models);
    }

    private TextView createDragHandle() {
        TextView dragHandle = new TextView(this);
        dragHandle.setText("⠿");
        dragHandle.setTextColor(Color.parseColor("#64748B"));
        dragHandle.setTextSize(20);
        dragHandle.setGravity(Gravity.CENTER);
        dragHandle.setMinHeight(dp(44));
        dragHandle.setPadding(dp(6), dp(8), dp(6), dp(8));
        return dragHandle;
    }

    private Button makeCompactBtn(String text, String bgHex, String textHex) {
        Button b = MainActivity.createActionButton(this, text, bgHex, textHex);
        b.setTextSize(12);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(9), 0, dp(9), 0);
        return b;
    }

    private void setBtnStyle(Button btn, String bgHex, String textHex) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(8));
        btn.setBackground(bg);
        btn.setTextColor(Color.parseColor(textHex));
    }

    private void applyRowStyle(View row, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(active ? "#EFF6FF" : "#FFFFFF"));
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), Color.parseColor(active ? "#3B82F6" : "#E2E8F0"));
        row.setBackground(bg);
    }

    private static String getProviderColorHex(String providerId) {
        if (ModelStore.PROVIDER_MODELSCOPE.equals(providerId)) return "#2563EB";
        if (ModelStore.PROVIDER_SILICONFLOW.equals(providerId)) return "#0D9488";
        if (ModelStore.PROVIDER_ZHIPU.equals(providerId)) return "#4F46E5";
        return "#475569";
    }

    private static String maskKey(String key) {
        if (key == null || key.trim().isEmpty()) return "未设置";
        String k = key.trim();
        if (k.length() <= 8) return "****";
        return k.substring(0, 4) + "****" + k.substring(k.length() - 4);
    }

    private int dp(int v) {
        return MainActivity.dp(this, v);
    }
}

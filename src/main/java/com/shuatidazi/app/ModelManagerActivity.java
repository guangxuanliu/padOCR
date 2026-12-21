package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.CrashReporter;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.model.EncodedImage;
import com.shuatidazi.app.model.ModelCatalog;
import com.shuatidazi.app.model.ModelHealthTracker;
import com.shuatidazi.app.model.ModelPricing;
import com.shuatidazi.app.model.OcrClient;
import com.shuatidazi.app.model.OcrTextUtils;
import com.shuatidazi.app.ui.DragReorderHelper;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 模型列表与优先级管理页：
 * - 支持多模态 / 纯文本 / 专用 OCR 三类能力分层与快捷筛选；
 * - 支持单模型精确测活（文本探针 + 极小图识图探针）与原始错误诊断；
 * - 支持拖拽排序、增删改、按渠道整理、恢复预设；
 * - 支持从已配置渠道批量拉取 /v1/models 按能力筛选多选导入；
 * - 支持同步远端 model_catalog.json（免发版更新预设清单）。
 */
public class ModelManagerActivity extends Activity {
    private static final int FILTER_ALL = 0;
    private static final int FILTER_VISION = 1;
    private static final int FILTER_CHAT = 2;
    private static final int FILTER_TEXT_ONLY = 3;

    private List<ModelStore.ProviderConfig> providers;
    private List<ModelStore.ModelItem> models;
    private int activeFilter = FILTER_ALL;

    private ScrollView scrollView;
    private LinearLayout filterRow;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReporter.install(this);
        reloadData();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnAdd = UiKit.pillButton(this, "+ 添加", UiKit.BLUE, "#FFFFFF", null);
        btnAdd.setOnClickListener(v -> showEditModelDialog(-1));
        root.addView(UiKit.topBar(this, "模型列表与优先级", btnAdd));

        LinearLayout contentWrap = new LinearLayout(this);
        contentWrap.setOrientation(LinearLayout.VERTICAL);

        TextView tvTip = UiKit.text(this,
                "按住 ⠿ 排序 · 点击行编辑 · 点击「测」或状态标签可实测单模型可用性",
                11.5f, UiKit.textSub(this), false);
        tvTip.setPadding(dp(14), dp(10), dp(14), dp(4));
        contentWrap.addView(tvTip);

        HorizontalScrollView toolScroll = new HorizontalScrollView(this);
        toolScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        toolRow.setPadding(dp(14), dp(4), dp(14), dp(4));

        addToolPill(toolRow, "📋 批量拉取导入", UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this),
                v -> showBatchImportProviderPicker());
        addToolPill(toolRow, "🔄 云端清单同步", UiKit.greenSoftBg(this), UiKit.greenText(this), UiKit.greenSoftStroke(this),
                v -> showRemoteCatalogSyncDialog());
        addToolPill(toolRow, "按渠道整理", UiKit.bgCard(this), UiKit.textBody(this), UiKit.border(this), v -> {
            ModelStore.sortModelsByProviderOrder(models, providers);
            persistModels();
            renderModelList();
            Toast.makeText(this, "已按渠道顺序整理模型", Toast.LENGTH_SHORT).show();
        });
        addToolPill(toolRow, "清熔断冷却", UiKit.amberSoftBg(this), UiKit.amberText(this), UiKit.amberSoftStroke(this), v -> {
            ModelHealthTracker.clearAll();
            renderModelList();
            Toast.makeText(this, "已清除全部模型熔断冷却状态", Toast.LENGTH_SHORT).show();
        });
        addToolPill(toolRow, "恢复预设", UiKit.redSoftBg(this), UiKit.redText(this), UiKit.redSoftStroke(this),
                v -> showResetConfirmDialog());

        toolScroll.addView(toolRow);
        contentWrap.addView(toolScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 能力筛选胶囊行
        HorizontalScrollView filterScroll = new HorizontalScrollView(this);
        filterScroll.setHorizontalScrollBarEnabled(false);
        filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        filterRow.setPadding(dp(14), dp(4), dp(14), dp(4));
        filterScroll.addView(filterRow);
        contentWrap.addView(filterScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(dp(14), dp(6), dp(14), dp(20));
        contentWrap.addView(listContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scrollView = UiKit.wrapResponsiveScroll(this, contentWrap);

        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        renderFilterChips();
        renderModelList();
        CrashReporter.showLastCrashIfAny(this);
    }

    private void renderFilterChips() {
        filterRow.removeAllViews();
        int total = models.size();
        int visionCnt = 0;
        int chatCnt = 0;
        int textOnlyCnt = 0;
        for (ModelStore.ModelItem m : models) {
            if (m.supportsVision()) visionCnt++;
            if (m.supportsChat()) chatCnt++;
            if (ModelStore.CAP_TEXT.equals(m.capability)) textOnlyCnt++;
        }
        String[] labels = {
                "全部 (" + total + ")",
                "可识图 (" + visionCnt + ")",
                "可对话 (" + chatCnt + ")",
                "纯文本 (" + textOnlyCnt + ")"
        };
        for (int i = 0; i < labels.length; i++) {
            final int f = i;
            boolean sel = (activeFilter == f);
            Button btn = UiKit.pillButton(
                    this,
                    labels[i],
                    sel ? UiKit.BLUE : UiKit.bgCard(this),
                    sel ? "#FFFFFF" : UiKit.textSub(this),
                    sel ? null : UiKit.border(this));
            btn.setTextSize(11f);
            btn.setOnClickListener(v -> {
                if (activeFilter == f) return;
                activeFilter = f;
                renderFilterChips();
                renderModelList();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(27));
            lp.rightMargin = dp(6);
            filterRow.addView(btn, lp);
        }
    }

    private boolean matchesFilter(ModelStore.ModelItem m) {
        if (activeFilter == FILTER_VISION) return m.supportsVision();
        if (activeFilter == FILTER_CHAT) return m.supportsChat();
        if (activeFilter == FILTER_TEXT_ONLY) return ModelStore.CAP_TEXT.equals(m.capability);
        return true;
    }

    private void addToolPill(LinearLayout parent, String label, String bg, String fg, String stroke, View.OnClickListener l) {
        Button btn = UiKit.pillButton(this, label, bg, fg, stroke);
        btn.setTextSize(11.5f);
        btn.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29));
        lp.rightMargin = dp(6);
        parent.addView(btn, lp);
    }

    private void reloadData() {
        providers = new ArrayList<>(ModelStore.loadProviders(this));
        models = new ArrayList<>(ModelStore.loadModels(this));
    }

    private void showResetConfirmDialog() {
        UiKit.showConfirmDialog(
                this,
                "恢复预设模型列表？",
                "将恢复内置清单的默认模型与顺序，已填写的 API Key 不会丢失。",
                "恢复",
                true,
                () -> {
                    models = new ArrayList<>(ModelStore.getDefaultModels(this));
                    ModelStore.sortModelsByProviderOrder(models, providers);
                    ModelHealthTracker.clearAll();
                    persistModels();
                    renderFilterChips();
                    renderModelList();
                    Toast.makeText(this, "已恢复预设模型列表", Toast.LENGTH_SHORT).show();
                });
    }

    private void showBatchImportProviderPicker() {
        final List<ModelStore.ProviderConfig> ready = new ArrayList<>();
        for (ModelStore.ProviderConfig p : providers) {
            boolean ok = p.apiKey != null && !p.apiKey.trim().isEmpty()
                    && (!ModelStore.PROVIDER_CUSTOM.equals(p.id) || (p.baseUrl != null && !p.baseUrl.trim().isEmpty()));
            if (ok) ready.add(p);
        }
        if (ready.isEmpty()) {
            Toast.makeText(this, "请先在「文字识别设置」中至少配置一个渠道的 API Key", Toast.LENGTH_LONG).show();
            return;
        }
        String[] labels = new String[ready.size()];
        String[] subs = new String[ready.size()];
        for (int i = 0; i < ready.size(); i++) {
            labels[i] = ready.get(i).name;
            subs[i] = ready.get(i).baseUrl != null && !ready.get(i).baseUrl.isEmpty()
                    ? ready.get(i).baseUrl : "拉取 /v1/models";
        }
        UiKit.showOptionListDialog(this, "选择要批量拉取模型的渠道", labels, subs, idx -> {
            ModelStore.ProviderConfig prov = ready.get(idx);
            fetchAndBatchImportModels(prov);
        });
    }

    private void fetchAndBatchImportModels(final ModelStore.ProviderConfig prov) {
        final UiKit.LoadingHud hud = UiKit.showLoadingHud(this, "正在拉取 " + prov.name + " 模型列表...", null);
        AppExecutors.runNetwork(() -> {
            List<String> fetched = null;
            Exception err = null;
            try {
                fetched = OcrRouter.fetchModelsList(prov.baseUrl, prov.apiKey);
            } catch (Exception e) {
                err = e;
            }
            final List<String> finalList = fetched;
            final Exception finalErr = err;
            runOnUiThread(() -> {
                hud.dismiss();
                if (isFinishing() || isDestroyed()) return;
                if (finalErr != null) {
                    Toast.makeText(this, "❌ " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
                    return;
                }
                if (finalList == null || finalList.isEmpty()) {
                    Toast.makeText(this, "接口未返回可用模型列表", Toast.LENGTH_SHORT).show();
                    return;
                }
                showBatchPickDialog(prov, finalList);
            });
        });
    }

    private void showBatchPickDialog(final ModelStore.ProviderConfig prov, final List<String> allModels) {
        LinearLayout card = UiKit.createDialogCard(this, 330);
        card.addView(UiKit.text(this, "批量导入 · " + prov.name + "（共 " + allModels.size() + " 个）", 15f, UiKit.textMain(this), true));
        card.addView(UiKit.text(this,
                "已自动识别「多模态 / 专用OCR / 纯文本」：纯文本模型用于 AI 速问与译释，截屏识图会自动跳过",
                11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));

        UiKit.addFreeModelsLink(this, card, prov.baseUrl);
        final EditText etFilter = UiKit.input(this, "关键词过滤，如 gemini / qwen / deepseek / vl");
        card.addView(etFilter, UiKit.matchWrap(this, 8));

        // 弹窗内能力筛选胶囊（全部 / 可识图 / 纯文本）
        final int[] capFilter = {0}; // 0=全部 1=可识图 2=纯文本
        final LinearLayout capBar = new LinearLayout(this);
        capBar.setOrientation(LinearLayout.HORIZONTAL);
        capBar.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(capBar, UiKit.matchWrap(this, 6));

        final Set<String> selectedIds = new LinkedHashSet<>();
        ScrollView sv = new ScrollView(this);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

        final Runnable[] renderRef = new Runnable[1];
        final Runnable renderCapBar = () -> {
            capBar.removeAllViews();
            String[] names = {"全部", "可识图", "纯文本"};
            for (int i = 0; i < names.length; i++) {
                final int idx = i;
                boolean sel = capFilter[0] == idx;
                Button b = UiKit.pillButton(
                        this, names[i],
                        sel ? UiKit.BLUE : UiKit.bgSubtle(this),
                        sel ? "#FFFFFF" : UiKit.textSub(this),
                        sel ? null : UiKit.border(this));
                b.setTextSize(11f);
                b.setOnClickListener(v -> {
                    capFilter[0] = idx;
                    if (renderRef[0] != null) renderRef[0].run();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
                lp.rightMargin = dp(6);
                capBar.addView(b, lp);
            }
        };

        renderRef[0] = () -> {
            renderCapBar.run();
            list.removeAllViews();
            String q = etFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for (final String id : allModels) {
                if (!q.isEmpty() && !id.toLowerCase(Locale.ROOT).contains(q)) continue;
                String inferredCap = ModelCatalog.inferCapability(prov.baseUrl, id);
                boolean visionCapable = !ModelStore.CAP_TEXT.equals(inferredCap);
                if (capFilter[0] == 1 && !visionCapable) continue;
                if (capFilter[0] == 2 && visionCapable) continue;

                shown++;
                boolean exists = ModelStore.findModelByRouteKey(models, prov.id + ":" + id) != null;
                int cls = ModelPricing.classify(prov.baseUrl, id);

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(8), dp(6), dp(8), dp(6));
                row.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 8, UiKit.border(this)));

                CheckBox cb = new CheckBox(this);
                cb.setChecked(exists || selectedIds.contains(id));
                cb.setEnabled(!exists);
                cb.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    if (isChecked) selectedIds.add(id);
                    else selectedIds.remove(id);
                });
                row.addView(cb);

                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                TextView tvId = UiKit.text(this, id, 12.5f, exists ? UiKit.textMuted(this) : UiKit.textMain(this), visionCapable && !exists);
                tvId.setSingleLine(true);
                tvId.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(tvId);
                if (exists) {
                    col.addView(UiKit.text(this, "已在列表中", 10.5f, UiKit.textMuted(this), false));
                } else {
                    String capDesc = ModelStore.CAP_OCR.equals(inferredCap)
                            ? "专用OCR（仅识图）"
                            : (ModelStore.CAP_MULTIMODAL.equals(inferredCap)
                            ? "多模态（识图+对话）"
                            : "纯文本（仅对话/译释）");
                    String tag = ModelPricing.label(cls) + " · " + capDesc;
                    String color = cls == ModelPricing.FREE ? UiKit.greenText(this)
                            : cls == ModelPricing.PAID ? UiKit.amberText(this) : UiKit.textSub(this);
                    col.addView(UiKit.text(this, tag, 10.5f, color, false));
                }
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (!exists) {
                    row.setOnClickListener(v -> cb.setChecked(!cb.isChecked()));
                }
                list.addView(row, UiKit.matchWrap(this, 5));
                if (shown >= 120) break;
            }
            if (shown == 0) {
                TextView empty = UiKit.text(this, "未匹配到相关模型", 13f, UiKit.textSub(this), false);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(0, dp(24), 0, dp(24));
                list.addView(empty);
            }
        };
        etFilter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { renderRef[0].run(); }
        });
        renderRef[0].run();

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(290));
        svLp.topMargin = dp(6);
        card.addView(sv, svLp);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        cLp.rightMargin = dp(8);
        footer.addView(btnCancel, cLp);

        Button btnImport = UiKit.pillButton(this, "导入选中", UiKit.BLUE, "#FFFFFF", null);
        btnImport.setOnClickListener(v -> {
            if (selectedIds.isEmpty()) {
                Toast.makeText(this, "请先勾选至少一个模型", Toast.LENGTH_SHORT).show();
                return;
            }
            int added = 0;
            for (String mid : selectedIds) {
                if (ModelStore.findModelByRouteKey(models, prov.id + ":" + mid) != null) continue;
                String cap = ModelCatalog.inferCapability(prov.baseUrl, mid);
                boolean isOcr = ModelStore.CAP_OCR.equals(cap);
                boolean disThink = !isOcr && !ModelCatalog.THINKING_NONE.equals(prov.defaultThinkingStyle);
                models.add(new ModelStore.ModelItem(
                        prov.id,
                        mid,
                        OcrTextUtils.deriveShortLabel(mid),
                        "批量导入",
                        isOcr,
                        disThink,
                        true,
                        ModelPricing.classify(prov.baseUrl, mid) == ModelPricing.PAID,
                        ModelCatalog.inferThinkingStyle(prov.id, mid, disThink),
                        ModelCatalog.inferMaxTokens(prov.id, mid),
                        false,
                        cap));
                added++;
            }
            if (added > 0) {
                persistModels();
                renderFilterChips();
                renderModelList();
                Toast.makeText(this, "已导入 " + added + " 个模型", Toast.LENGTH_SHORT).show();
            }
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        footer.addView(btnImport, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        card.addView(footer, UiKit.matchWrap(this, 10));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showRemoteCatalogSyncDialog() {
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, "🔄 同步云端模型清单", 15.5f, UiKit.textMain(this), true));
        card.addView(UiKit.text(this,
                "填入 model_catalog.json 的直链地址（如 GitHub Raw），无需重装 APK 即可更新推荐模型、清理下线预设（保留您的 API Key 与自建模型）。",
                12f, UiKit.textSub(this), false), UiKit.matchWrap(this, 4));

        final EditText etUrl = UiKit.input(this, "https://.../model_catalog.json");
        etUrl.setText(ModelStore.getRemoteCatalogUrl(this));
        card.addView(etUrl, UiKit.matchWrap(this, 10));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        cLp.rightMargin = dp(8);
        actions.addView(btnCancel, cLp);

        Button btnSync = UiKit.pillButton(this, "立即同步", UiKit.BLUE, "#FFFFFF", null);
        btnSync.setOnClickListener(v -> {
            final String url = etUrl.getText().toString().trim();
            if (url.isEmpty()) {
                Toast.makeText(this, "请填写清单 JSON 地址", Toast.LENGTH_SHORT).show();
                return;
            }
            ModelStore.saveRemoteCatalogUrl(this, url);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            final UiKit.LoadingHud hud = UiKit.showLoadingHud(this, "正在同步云端模型清单...", null);
            AppExecutors.runNetwork(() -> {
                Exception err = null;
                int ver = 0;
                int count = 0;
                try {
                    ModelCatalog cat = ModelCatalog.fetchRemote(url);
                    ver = cat.catalogVersion;
                    count = cat.models.size();
                    ModelStore.syncWithCatalog(this, cat, false);
                } catch (Exception e) {
                    err = e;
                }
                final Exception finalErr = err;
                final int finalVer = ver;
                final int finalCount = count;
                runOnUiThread(() -> {
                    hud.dismiss();
                    if (isFinishing() || isDestroyed()) return;
                    if (finalErr != null) {
                        Toast.makeText(this, "❌ " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
                    } else {
                        reloadData();
                        renderFilterChips();
                        renderModelList();
                        Toast.makeText(this, "✅ 已同步清单 v" + finalVer + "（" + finalCount + " 个预设）", Toast.LENGTH_LONG).show();
                    }
                });
            });
        });
        actions.addView(btnSync, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void renderModelList() {
        listContainer.removeAllViews();
        List<Integer> visibleIndices = new ArrayList<>();
        for (int i = 0; i < models.size(); i++) {
            if (matchesFilter(models.get(i))) visibleIndices.add(i);
        }
        if (visibleIndices.isEmpty()) {
            String msg = models.isEmpty()
                    ? "暂无模型，点击右上角「+ 添加」或「恢复预设」"
                    : "当前筛选条件下暂无模型，可点击「批量拉取导入」添加";
            TextView empty = UiKit.text(this, msg, 13.5f, UiKit.textSub(this), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(48), dp(16), dp(48));
            listContainer.addView(empty);
            return;
        }

        final boolean canDrag = (activeFilter == FILTER_ALL);
        final int rowGapPx = dp(8);
        for (int vi = 0; vi < visibleIndices.size(); vi++) {
            final int modelIdx = visibleIndices.get(vi);
            final ModelStore.ModelItem item = models.get(modelIdx);
            final ModelStore.ProviderConfig prov = ModelStore.findProvider(providers, item.providerId);
            final String provName = prov != null ? prov.name : ModelStore.getDefaultProviderName(item.providerId);
            final String provColor = prov != null ? prov.colorHex : ModelStore.getProviderColorHex(item.providerId);

            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(10), dp(10), dp(10));
            DragReorderHelper.applyDefaultCardRowStyle(this, row, false);

            TextView dragHandle = DragReorderHelper.createDragHandle(this);
            if (!canDrag) {
                dragHandle.setAlpha(0.28f);
            }
            row.addView(dragHandle, new LinearLayout.LayoutParams(
                    dp(34), ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setOnClickListener(v -> {
                int curIdx = models.indexOf(item);
                if (curIdx >= 0) showEditModelDialog(curIdx);
            });

            LinearLayout headLine = new LinearLayout(this);
            headLine.setOrientation(LinearLayout.HORIZONTAL);
            headLine.setGravity(Gravity.CENTER_VERTICAL);

            TextView badge = new TextView(this);
            badge.setText(provName);
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(10f);
            badge.setTypeface(null, Typeface.BOLD);
            badge.setPadding(dp(6), dp(2), dp(6), dp(2));
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(Color.parseColor(provColor));
            badgeBg.setCornerRadius(dp(6));
            badge.setBackground(badgeBg);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.rightMargin = dp(6);
            headLine.addView(badge, bLp);

            TextView tvName = UiKit.text(this, (modelIdx + 1) + ". " + item.shortLabel, 14f, UiKit.textMain(this), true);
            tvName.setSingleLine(true);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            headLine.addView(tvName, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            String healthBadge = ModelHealthTracker.getStatusBadge(item.routeKey(), item.providerId);
            if (!healthBadge.isEmpty()) {
                boolean severe = ModelHealthTracker.isSevereBadge(item.routeKey());
                TextView hb = UiKit.text(this, healthBadge, 9.5f,
                        severe ? UiKit.redText(this) : UiKit.amberText(this), true);
                hb.setPadding(dp(6), dp(2), dp(6), dp(2));
                hb.setBackground(UiKit.rounded(this,
                        severe ? UiKit.redSoftBg(this) : UiKit.amberSoftBg(this), 6,
                        severe ? UiKit.redSoftStroke(this) : UiKit.amberSoftStroke(this)));
                hb.setOnClickListener(v -> showSingleModelDiagnoseDialog(item));
                LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hLp.leftMargin = dp(4);
                headLine.addView(hb, hLp);
            }
            infoCol.addView(headLine);

            StringBuilder sub = new StringBuilder(item.modelId);
            sub.append(" · ").append(item.capabilityLabel());
            if (item.disableThinking) sub.append(" · 低思考");
            if (item.paid) sub.append(" · 付费");
            TextView tvSub = UiKit.text(this, sub.toString(), 11.5f, UiKit.textSub(this), false);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(tvSub, UiKit.matchWrap(this, 2));

            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoLp.rightMargin = dp(6);
            row.addView(infoCol, infoLp);

            Button btnTest = UiKit.pillButton(
                    this, "测",
                    UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
            btnTest.setTextSize(11.5f);
            btnTest.setPadding(dp(9), 0, dp(9), 0);
            btnTest.setOnClickListener(v -> showSingleModelDiagnoseDialog(item));
            LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
            testLp.rightMargin = dp(5);
            row.addView(btnTest, testLp);

            Button btnAuto = UiKit.pillButton(this,
                    item.autoFallback ? "自动" : "手动",
                    item.autoFallback ? UiKit.greenSoftBg(this) : UiKit.bgSubtle(this),
                    item.autoFallback ? UiKit.greenText(this) : UiKit.textSub(this),
                    item.autoFallback ? UiKit.greenSoftStroke(this) : UiKit.border(this));
            btnAuto.setTextSize(11.5f);
            btnAuto.setPadding(dp(10), 0, dp(10), 0);
            btnAuto.setOnClickListener(v -> {
                item.autoFallback = !item.autoFallback;
                persistModels();
                renderModelList();
            });
            row.addView(btnAuto, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));

            if (canDrag) {
                DragReorderHelper.attach(this, scrollView, listContainer, dragHandle, row, rowGapPx, models.size(),
                        null,
                        (fromIdx, toIdx) -> {
                            ModelStore.ModelItem moved = models.remove(fromIdx);
                            models.add(toIdx, moved);
                            persistModels();
                            listContainer.post(this::renderModelList);
                        });
            }

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = rowGapPx;
            listContainer.addView(row, rowLp);
        }
    }

    /** 单模型精确测活与错误诊断弹窗（区分无推理 / 真下线 / 高峰繁忙 / 不支持识图）。 */
    private void showSingleModelDiagnoseDialog(final ModelStore.ModelItem item) {
        final ModelStore.ProviderConfig prov = ModelStore.findProvider(providers, item.providerId);
        final String provName = prov != null ? prov.name : ModelStore.getDefaultProviderName(item.providerId);

        LinearLayout card = UiKit.createDialogCard(this, 326);
        card.addView(UiKit.text(this, "⚡ 单模型诊断 · " + item.shortLabel, 15.5f, UiKit.textMain(this), true));
        TextView tvMeta = UiKit.text(this, provName + " · " + item.modelId + " · " + item.capabilityLabel(),
                11.5f, UiKit.textSub(this), false);
        tvMeta.setTextIsSelectable(true);
        card.addView(tvMeta, UiKit.matchWrap(this, 2));

        final TextView tvStatus = UiKit.text(this, "", 12.5f, UiKit.textBody(this), false);
        tvStatus.setPadding(dp(10), dp(9), dp(10), dp(9));
        tvStatus.setTextIsSelectable(true);
        card.addView(tvStatus, UiKit.matchWrap(this, 10));

        final TextView tvRaw = UiKit.text(this, "", 11f, UiKit.textSub(this), false);
        tvRaw.setPadding(dp(10), dp(7), dp(10), dp(7));
        tvRaw.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 8, UiKit.border(this)));
        tvRaw.setTextIsSelectable(true);
        tvRaw.setVisibility(View.GONE);
        card.addView(tvRaw, UiKit.matchWrap(this, 6));

        final Button btnSwitchText = UiKit.pillButton(
                this, "一键改为「纯文本」模型",
                UiKit.amberSoftBg(this), UiKit.amberText(this), UiKit.amberSoftStroke(this));
        btnSwitchText.setVisibility(View.GONE);
        card.addView(btnSwitchText, UiKit.matchWrap(this, 8));

        // 展示历史健康记录（如果有）
        ModelHealthTracker.RouteHealth h = ModelHealthTracker.getRouteHealth(item.routeKey());
        if (h != null && (!h.lastErrorBrief.isEmpty() || h.lastSuccessAtMs > 0L)) {
            if (!h.lastErrorBrief.isEmpty()) {
                tvStatus.setBackground(UiKit.rounded(this,
                        ModelHealthTracker.isSevereBadge(item.routeKey()) ? UiKit.redSoftBg(this) : UiKit.amberSoftBg(this),
                        10,
                        ModelHealthTracker.isSevereBadge(item.routeKey()) ? UiKit.redSoftStroke(this) : UiKit.amberSoftStroke(this)));
                tvStatus.setTextColor(Color.parseColor(
                        ModelHealthTracker.isSevereBadge(item.routeKey()) ? UiKit.redText(this) : UiKit.amberText(this)));
                StringBuilder sb = new StringBuilder("最近记录：").append(h.lastErrorBrief);
                if (h.lastHttpCode > 0) sb.append("（HTTP ").append(h.lastHttpCode).append("）");
                tvStatus.setText(sb.toString());
                if (!h.lastRawError.isEmpty()) {
                    tvRaw.setText("原始返回：" + h.lastRawError);
                    tvRaw.setVisibility(View.VISIBLE);
                }
            } else {
                tvStatus.setBackground(UiKit.rounded(this, UiKit.greenSoftBg(this), 10, UiKit.greenSoftStroke(this)));
                tvStatus.setTextColor(Color.parseColor(UiKit.greenText(this)));
                tvStatus.setText("✅ 最近调用正常" + (h.lastLatencyMs > 0 ? (" · " + h.lastLatencyMs + "ms") : ""));
            }
        } else {
            tvStatus.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.border(this)));
            tvStatus.setTextColor(Color.parseColor(UiKit.textSub(this)));
            tvStatus.setText("点击下方按钮发起一次真实请求，验证该模型当前是可用、繁忙还是无推理服务。");
        }

        LinearLayout testRow = new LinearLayout(this);
        testRow.setOrientation(LinearLayout.HORIZONTAL);
        testRow.setGravity(Gravity.CENTER_VERTICAL);

        final Button btnTextProbe = UiKit.pillButton(
                this, "⚡ 测对话连通",
                UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnTextProbe.setTextSize(12f);

        final Button btnVisionProbe = UiKit.pillButton(
                this, "🖼 测识图能力",
                UiKit.greenSoftBg(this), UiKit.greenText(this), UiKit.greenSoftStroke(this));
        btnVisionProbe.setTextSize(12f);

        final Dialog[] dlgRef = new Dialog[1];

        btnSwitchText.setOnClickListener(v -> {
            item.capability = ModelStore.CAP_TEXT;
            item.dedicatedOcr = false;
            ModelHealthTracker.clearRouteHealth(item.routeKey());
            persistModels();
            renderFilterChips();
            renderModelList();
            Toast.makeText(this, "已将「" + item.shortLabel + "」设为纯文本模型", Toast.LENGTH_SHORT).show();
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });

        View.OnClickListener launchProbe = v -> {
            final boolean withImage = (v == btnVisionProbe);
            btnTextProbe.setEnabled(false);
            btnVisionProbe.setEnabled(false);
            btnSwitchText.setVisibility(View.GONE);
            tvRaw.setVisibility(View.GONE);
            tvStatus.setBackground(UiKit.rounded(this, UiKit.blueSoftBg(this), 10, UiKit.blueSoftStroke(this)));
            tvStatus.setTextColor(Color.parseColor(UiKit.blueText(this)));
            tvStatus.setText(withImage
                    ? "⏳ 正在发送内置测试图验证识图通路..."
                    : "⏳ 正在发送极简文本探针验证连通性...");

            final OcrRouter.Config cfgSnap = OcrRouter.loadConfig(this);
            final OcrRouter.Route route = OcrRouter.findRouteByKey(item.routeKey(), cfgSnap);
            final EncodedImage probeImg = withImage ? createTinyVisionProbeImage() : null;

            AppExecutors.runNetwork(() -> {
                OcrClient.ProbeResult res = OcrRouter.probeSingleModel(route, cfgSnap, probeImg);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    btnTextProbe.setEnabled(true);
                    btnVisionProbe.setEnabled(true);
                    renderModelList();

                    if (res.success) {
                        tvStatus.setBackground(UiKit.rounded(this, UiKit.greenSoftBg(this), 10, UiKit.greenSoftStroke(this)));
                        tvStatus.setTextColor(Color.parseColor(UiKit.greenText(this)));
                        StringBuilder okMsg = new StringBuilder("✅ ")
                                .append(res.friendlyMessage)
                                .append(" · ").append(res.latencyMs).append("ms (HTTP 200)");
                        if (!res.replyPreview.isEmpty()) {
                            okMsg.append("\n模型回复：").append(res.replyPreview);
                        }
                        tvStatus.setText(okMsg.toString());
                    } else {
                        boolean severe = res.category.contains("无推理") || res.category.contains("下线");
                        tvStatus.setBackground(UiKit.rounded(this,
                                severe ? UiKit.redSoftBg(this) : UiKit.amberSoftBg(this),
                                10,
                                severe ? UiKit.redSoftStroke(this) : UiKit.amberSoftStroke(this)));
                        tvStatus.setTextColor(Color.parseColor(severe ? UiKit.redText(this) : UiKit.amberText(this)));
                        StringBuilder errMsg = new StringBuilder("❌ ")
                                .append(res.category)
                                .append(" · ").append(res.latencyMs).append("ms");
                        if (res.httpCode > 0) errMsg.append(" (HTTP ").append(res.httpCode).append(")");
                        errMsg.append("\n").append(res.friendlyMessage);
                        tvStatus.setText(errMsg.toString());

                        if (!res.rawDetail.isEmpty()) {
                            tvRaw.setText("原始返回：" + res.rawDetail);
                            tvRaw.setVisibility(View.VISIBLE);
                        }
                        if (withImage && res.category.contains("不支持图片") && !ModelStore.CAP_TEXT.equals(item.capability)) {
                            btnSwitchText.setVisibility(View.VISIBLE);
                        }
                    }
                });
            });
        };

        btnTextProbe.setOnClickListener(launchProbe);
        btnVisionProbe.setOnClickListener(launchProbe);

        LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        tpLp.rightMargin = dp(8);
        testRow.addView(btnTextProbe, tpLp);
        testRow.addView(btnVisionProbe, new LinearLayout.LayoutParams(0, dp(34), 1f));
        card.addView(testRow, UiKit.matchWrap(this, 12));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);

        Button btnClearOne = UiKit.pillButton(this, "清此状态", UiKit.bgSubtle(this), UiKit.textSub(this), UiKit.border(this));
        btnClearOne.setTextSize(12f);
        btnClearOne.setOnClickListener(v -> {
            ModelHealthTracker.clearRouteHealth(item.routeKey());
            renderModelList();
            Toast.makeText(this, "已清除「" + item.shortLabel + "」的异常状态", Toast.LENGTH_SHORT).show();
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        clLp.rightMargin = dp(8);
        footer.addView(btnClearOne, clLp);

        Button btnClose = UiKit.pillButton(this, "关闭", UiKit.BLUE, "#FFFFFF", null);
        btnClose.setTextSize(12f);
        btnClose.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        footer.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        card.addView(footer, UiKit.matchWrap(this, 12));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    /** 生成一张极小（72×36）白底黑字 "OK" 的 PNG，用于验证模型是否真正支持图片输入。 */
    private static EncodedImage createTinyVisionProbeImage() {
        Bitmap bmp = Bitmap.createBitmap(72, 36, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(bmp);
            c.drawColor(Color.WHITE);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.BLACK);
            p.setTextSize(22f);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("OK", 36f, 26f, p);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 90, baos);
            return new EncodedImage("image/png", baos.toByteArray());
        } finally {
            bmp.recycle();
        }
    }

    private void showEditModelDialog(final int editIdx) {
        final ModelStore.ModelItem existing = (editIdx >= 0 && editIdx < models.size())
                ? models.get(editIdx) : null;

        LinearLayout card = UiKit.createDialogCard(this, 320);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(UiKit.text(this, existing == null ? "添加模型" : "编辑模型", 15.5f, UiKit.textMain(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Dialog[] dlgRef = new Dialog[1];
        if (existing != null) {
            Button btnDiag = UiKit.pillButton(this, "⚡ 测活诊断", UiKit.greenSoftBg(this), UiKit.greenText(this), UiKit.greenSoftStroke(this));
            btnDiag.setTextSize(11.5f);
            btnDiag.setOnClickListener(v -> {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                showSingleModelDiagnoseDialog(existing);
            });
            titleRow.addView(btnDiag, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));
        }
        card.addView(titleRow);

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        box.addView(UiKit.text(this, "所属渠道", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final List<String> pids = new ArrayList<>();
        final List<String> pnames = new ArrayList<>();
        for (ModelStore.ProviderConfig p : providers) {
            pids.add(p.id);
            pnames.add(p.name);
        }
        final Spinner spProvider = new Spinner(this);
        ArrayAdapter<String> pAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, pnames);
        pAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spProvider.setAdapter(pAdapter);
        spProvider.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.inputBorder(this)));
        spProvider.setPadding(dp(8), dp(6), dp(8), dp(6));
        if (existing != null) {
            int sel = pids.indexOf(existing.providerId);
            if (sel >= 0) spProvider.setSelection(sel);
        }
        box.addView(spProvider, UiKit.matchWrap(this, 4));

        LinearLayout midLabelRow = new LinearLayout(this);
        midLabelRow.setOrientation(LinearLayout.HORIZONTAL);
        midLabelRow.setGravity(Gravity.CENTER_VERTICAL);
        midLabelRow.addView(UiKit.text(this, "模型 ID", 12.5f, UiKit.textBody(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button btnFetch = UiKit.pillButton(this, "📋 拉取列表", UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnFetch.setTextSize(11.5f);
        midLabelRow.addView(btnFetch, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));
        box.addView(midLabelRow, UiKit.matchWrap(this, 10));

        final EditText etModelId = UiKit.input(this, "例如 Qwen/Qwen4-35B-A3B");
        if (existing != null) etModelId.setText(existing.modelId);
        box.addView(etModelId, UiKit.matchWrap(this, 4));

        box.addView(UiKit.text(this, "短名称", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etShort = UiKit.input(this, "例如 Qwen4-35B");
        if (existing != null) etShort.setText(existing.shortLabel);
        box.addView(etShort, UiKit.matchWrap(this, 4));

        // 能力类型三选一（多模态 / 纯文本 / 专用 OCR）
        box.addView(UiKit.text(this, "模型能力（用于自动分流）", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final String[] capValues = {ModelStore.CAP_MULTIMODAL, ModelStore.CAP_TEXT, ModelStore.CAP_OCR};
        final String[] capLabels = {"多模态（识图+对话）", "纯文本（仅对话）", "专用OCR（仅识图）"};
        final Spinner spCap = new Spinner(this);
        ArrayAdapter<String> capAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, capLabels);
        capAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spCap.setAdapter(capAdapter);
        spCap.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.inputBorder(this)));
        spCap.setPadding(dp(8), dp(6), dp(8), dp(6));
        if (existing != null) {
            for (int ci = 0; ci < capValues.length; ci++) {
                if (capValues[ci].equals(existing.capability)) {
                    spCap.setSelection(ci);
                    break;
                }
            }
        }
        box.addView(spCap, UiKit.matchWrap(this, 4));

        btnFetch.setOnClickListener(v -> {
            int pos = spProvider.getSelectedItemPosition();
            if (pos < 0 || pos >= pids.size()) return;
            ModelStore.ProviderConfig prov = ModelStore.findProvider(providers, pids.get(pos));
            if (prov == null) return;
            OcrSettingsActivity.fetchAndPickModel(this, prov.baseUrl, prov.apiKey, picked -> {
                String oldId = etModelId.getText().toString().trim();
                String curShort = etShort.getText().toString().trim();
                boolean autoGenerated = curShort.isEmpty()
                        || (!oldId.isEmpty() && curShort.equals(OcrTextUtils.deriveShortLabel(oldId)));
                etModelId.setText(picked);
                if (autoGenerated) {
                    etShort.setText(OcrTextUtils.deriveShortLabel(picked));
                }
                String inferred = ModelCatalog.inferCapability(prov.baseUrl, picked);
                for (int ci = 0; ci < capValues.length; ci++) {
                    if (capValues[ci].equals(inferred)) {
                        spCap.setSelection(ci);
                        break;
                    }
                }
            });
        });

        final Switch swAuto = addDialogSwitch(box, "参与自动调度与兜底", existing == null || existing.autoFallback);
        final Switch swNoThink = addDialogSwitch(box, "关闭/降低思考耗时（OCR 推荐开启）", existing != null && existing.disableThinking);
        final Switch swPaid = addDialogSwitch(box, "标记为付费模型", existing != null && existing.paid);

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        card.addView(sv, svLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        if (existing != null) {
            Button btnDel = UiKit.pillButton(this, "删除", UiKit.redSoftBg(this), UiKit.redText(this), UiKit.redSoftStroke(this));
            btnDel.setOnClickListener(v -> {
                models.remove(editIdx);
                persistModels();
                renderFilterChips();
                renderModelList();
                if (dlgRef[0] != null) dlgRef[0].dismiss();
            });
            actions.addView(btnDel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        }

        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        cLp.rightMargin = dp(8);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String pid = pids.get(spProvider.getSelectedItemPosition());
            String mid = etModelId.getText().toString().trim();
            String sLabel = etShort.getText().toString().trim();
            if (mid.isEmpty()) {
                Toast.makeText(this, "模型 ID 不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            if (sLabel.isEmpty()) sLabel = OcrTextUtils.deriveShortLabel(mid);
            int capIdx = Math.max(0, Math.min(capValues.length - 1, spCap.getSelectedItemPosition()));
            String cap = capValues[capIdx];
            boolean isOcr = ModelStore.CAP_OCR.equals(cap);
            boolean disThink = swNoThink.isChecked();
            String style = ModelCatalog.inferThinkingStyle(pid, mid, disThink);
            int maxTok = ModelCatalog.inferMaxTokens(pid, mid);
            if (existing == null) {
                models.add(new ModelStore.ModelItem(
                        pid, mid, sLabel, "",
                        isOcr, disThink,
                        swAuto.isChecked(), swPaid.isChecked(),
                        style, maxTok, false, cap));
            } else {
                existing.providerId = pid;
                existing.modelId = mid;
                existing.shortLabel = sLabel;
                existing.capability = cap;
                existing.dedicatedOcr = isOcr;
                existing.disableThinking = disThink;
                existing.thinkingStyle = style;
                existing.maxTokens = maxTok;
                existing.autoFallback = swAuto.isChecked();
                existing.paid = swPaid.isChecked();
            }
            ModelHealthTracker.clearProviderHealth(pid);
            persistModels();
            renderFilterChips();
            renderModelList();
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.25f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private Switch addDialogSwitch(LinearLayout parent, String label, boolean checked) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(2));
        row.addView(UiKit.text(this, label, 13f, UiKit.textMain(this), false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = UiKit.toggle(this, checked);
        row.addView(sw);
        parent.addView(row);
        return sw;
    }

    private void persistModels() {
        ModelStore.saveModels(this, models);
    }

    private int dp(int v) {
        return UiUtils.dp(this, v);
    }
}

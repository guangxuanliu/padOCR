package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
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
import com.shuatidazi.app.model.ModelCatalog;
import com.shuatidazi.app.model.ModelHealthTracker;
import com.shuatidazi.app.model.ModelPricing;
import com.shuatidazi.app.model.OcrTextUtils;
import com.shuatidazi.app.ui.DragReorderHelper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 模型列表与优先级管理页：
 * - 支持拖拽排序、增删改、按渠道整理、恢复预设；
 * - 支持从已配置渠道批量拉取 /v1/models 多选导入；
 * - 支持同步远端 model_catalog.json（免发版更新预设清单）；
 * - 显示运行时健康熔断状态（冷却/疑下线）。
 */
public class ModelManagerActivity extends Activity {
    private List<ModelStore.ProviderConfig> providers;
    private List<ModelStore.ModelItem> models;

    private ScrollView scrollView;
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

        TextView tvTip = UiKit.text(this, "按住 ⠿ 排序 · 点击行编辑 · 自动调度将跳过冷却中的繁忙模型", 11.5f, UiKit.textSub(this), false);
        tvTip.setPadding(dp(14), dp(10), dp(14), dp(4));
        contentWrap.addView(tvTip);

        HorizontalScrollView toolScroll = new HorizontalScrollView(this);
        toolScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        toolRow.setPadding(dp(14), dp(4), dp(14), dp(6));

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

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(dp(14), dp(6), dp(14), dp(20));
        contentWrap.addView(listContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scrollView = UiKit.wrapResponsiveScroll(this, contentWrap);

        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        renderModelList();
        CrashReporter.showLastCrashIfAny(this);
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
        card.addView(UiKit.text(this, "视觉/多模态推荐模型已自动置顶；免费/付费标识与「能否实际调用」仅供参考，以官方为准（部分模型能拉到但无推理服务）", 11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));

        UiKit.addFreeModelsLink(this, card, prov.baseUrl);
        final EditText etFilter = UiKit.input(this, "关键词过滤，如 gemini / gemma / qwen / vl");
        card.addView(etFilter, UiKit.matchWrap(this, 8));

        final Set<String> selectedIds = new LinkedHashSet<>();
        ScrollView sv = new ScrollView(this);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

        final Runnable renderFilter = () -> {
            list.removeAllViews();
            String q = etFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for (final String id : allModels) {
                if (!q.isEmpty() && !id.toLowerCase(Locale.ROOT).contains(q)) continue;
                shown++;
                boolean exists = ModelStore.findModelByRouteKey(models, prov.id + ":" + id) != null;
                boolean vision = ModelPricing.isVision(prov.baseUrl, id);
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
                TextView tvId = UiKit.text(this, id, 12.5f, exists ? UiKit.textMuted(this) : UiKit.textMain(this), vision && !exists);
                tvId.setSingleLine(true);
                tvId.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(tvId);
                if (exists) {
                    col.addView(UiKit.text(this, "已在列表中", 10.5f, UiKit.textMuted(this), false));
                } else {
                    String tag = ModelPricing.label(cls) + (vision ? " · 视觉/多模态" : " · 疑似纯文本，识图可能不可用");
                    String color = cls == ModelPricing.FREE ? UiKit.greenText(this)
                            : cls == ModelPricing.PAID ? UiKit.amberText(this) : UiKit.textMuted(this);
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
            @Override public void afterTextChanged(Editable s) { renderFilter.run(); }
        });
        renderFilter.run();

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300));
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
                boolean isOcr = mid.toLowerCase(Locale.ROOT).contains("ocr");
                boolean disThink = !isOcr && !ModelCatalog.THINKING_NONE.equals(prov.defaultThinkingStyle);
                models.add(new ModelStore.ModelItem(
                        prov.id,
                        mid,
                        OcrTextUtils.deriveShortLabel(mid),
                        "批量导入",
                        isOcr,
                        disThink,
                        true,
                        ModelPricing.classify(prov.baseUrl, mid) == ModelPricing.PAID));
                added++;
            }
            if (added > 0) {
                persistModels();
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
        if (models.isEmpty()) {
            TextView empty = UiKit.text(this, "暂无模型，点击右上角「+ 添加」或「恢复预设」", 13.5f, UiKit.textSub(this), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(48), dp(16), dp(48));
            listContainer.addView(empty);
            return;
        }

        final int rowGapPx = dp(8);
        for (int i = 0; i < models.size(); i++) {
            final ModelStore.ModelItem item = models.get(i);
            final ModelStore.ProviderConfig prov = ModelStore.findProvider(providers, item.providerId);
            final String provName = prov != null ? prov.name : ModelStore.getDefaultProviderName(item.providerId);
            final String provColor = prov != null ? prov.colorHex : ModelStore.getProviderColorHex(item.providerId);

            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(10), dp(10), dp(10));
            DragReorderHelper.applyDefaultCardRowStyle(this, row, false);

            TextView dragHandle = DragReorderHelper.createDragHandle(this);
            row.addView(dragHandle, new LinearLayout.LayoutParams(
                    dp(38), ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setOnClickListener(v -> {
                int idx = listContainer.indexOfChild(row);
                if (idx >= 0) showEditModelDialog(idx);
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

            TextView tvName = UiKit.text(this, (i + 1) + ". " + item.shortLabel, 14f, UiKit.textMain(this), true);
            tvName.setSingleLine(true);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            headLine.addView(tvName, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            String healthBadge = ModelHealthTracker.getStatusBadge(item.routeKey(), item.providerId);
            if (!healthBadge.isEmpty()) {
                boolean dep = ModelHealthTracker.isSuspectedDeprecated(item.routeKey());
                TextView hb = UiKit.text(this, healthBadge, 9.5f,
                        dep ? UiKit.redText(this) : UiKit.amberText(this), true);
                hb.setPadding(dp(5), dp(1), dp(5), dp(1));
                hb.setBackground(UiKit.rounded(this,
                        dep ? UiKit.redSoftBg(this) : UiKit.amberSoftBg(this), 6, null));
                LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hLp.leftMargin = dp(4);
                headLine.addView(hb, hLp);
            }
            infoCol.addView(headLine);

            StringBuilder sub = new StringBuilder(item.modelId);
            if (item.dedicatedOcr) sub.append(" · OCR");
            if (item.disableThinking) sub.append(" · 低思考");
            if (item.paid) sub.append(" · 付费");
            TextView tvSub = UiKit.text(this, sub.toString(), 11.5f, UiKit.textSub(this), false);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(tvSub, UiKit.matchWrap(this, 2));

            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoLp.rightMargin = dp(8);
            row.addView(infoCol, infoLp);

            Button btnAuto = UiKit.pillButton(this,
                    item.autoFallback ? "自动" : "手动",
                    item.autoFallback ? UiKit.greenSoftBg(this) : UiKit.bgSubtle(this),
                    item.autoFallback ? UiKit.greenText(this) : UiKit.textSub(this),
                    item.autoFallback ? UiKit.greenSoftStroke(this) : UiKit.border(this));
            btnAuto.setTextSize(11.5f);
            btnAuto.setOnClickListener(v -> {
                item.autoFallback = !item.autoFallback;
                persistModels();
                renderModelList();
            });
            row.addView(btnAuto, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));

            DragReorderHelper.attach(this, scrollView, listContainer, dragHandle, row, rowGapPx, models.size(),
                    null,
                    (fromIdx, toIdx) -> {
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

    private void showEditModelDialog(final int editIdx) {
        final ModelStore.ModelItem existing = (editIdx >= 0 && editIdx < models.size())
                ? models.get(editIdx) : null;

        LinearLayout card = UiKit.createDialogCard(this, 320);

        card.addView(UiKit.text(this, existing == null ? "添加模型" : "编辑模型", 15.5f, UiKit.textMain(this), true));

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

        btnFetch.setOnClickListener(v -> {
            int pos = spProvider.getSelectedItemPosition();
            if (pos < 0 || pos >= pids.size()) return;
            ModelStore.ProviderConfig prov = ModelStore.findProvider(providers, pids.get(pos));
            if (prov == null) return;
            OcrSettingsActivity.fetchAndPickModel(this, prov.baseUrl, prov.apiKey, picked -> {
                String oldId = etModelId.getText().toString().trim();
                String curShort = etShort.getText().toString().trim();
                // 短名称为空，或仍是由旧模型 ID 自动生成的（用户未手动改过）时，随新模型自动更新
                boolean autoGenerated = curShort.isEmpty()
                        || (!oldId.isEmpty() && curShort.equals(OcrTextUtils.deriveShortLabel(oldId)));
                etModelId.setText(picked);
                if (autoGenerated) {
                    etShort.setText(OcrTextUtils.deriveShortLabel(picked));
                }
            });
        });

        final Switch swAuto = addDialogSwitch(box, "参与自动调度与兜底", existing == null || existing.autoFallback);
        final Switch swDedicated = addDialogSwitch(box, "专用 OCR 模型提示词", existing != null && existing.dedicatedOcr);
        final Switch swNoThink = addDialogSwitch(box, "关闭/降低思考耗时", existing != null && existing.disableThinking);
        final Switch swPaid = addDialogSwitch(box, "标记为付费模型", existing != null && existing.paid);

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        card.addView(sv, svLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        final Dialog[] dlgRef = new Dialog[1];

        if (existing != null) {
            Button btnDel = UiKit.pillButton(this, "删除", UiKit.redSoftBg(this), UiKit.redText(this), UiKit.redSoftStroke(this));
            btnDel.setOnClickListener(v -> {
                models.remove(editIdx);
                persistModels();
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
            boolean disThink = swNoThink.isChecked();
            String style = ModelCatalog.inferThinkingStyle(pid, mid, disThink);
            int maxTok = ModelCatalog.inferMaxTokens(pid, mid);
            if (existing == null) {
                models.add(new ModelStore.ModelItem(
                        pid, mid, sLabel, "",
                        swDedicated.isChecked(), disThink,
                        swAuto.isChecked(), swPaid.isChecked(),
                        style, maxTok, false));
            } else {
                existing.providerId = pid;
                existing.modelId = mid;
                existing.shortLabel = sLabel;
                existing.dedicatedOcr = swDedicated.isChecked();
                existing.disableThinking = disThink;
                existing.thinkingStyle = style;
                existing.maxTokens = maxTok;
                existing.autoFallback = swAuto.isChecked();
                existing.paid = swPaid.isChecked();
            }
            ModelHealthTracker.clearProviderHealth(pid);
            persistModels();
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

package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 模型列表与优先级管理页（专注模型排序与增删改；渠道 API Key 统一在「文字识别设置」配置，不再重复）。
 */
public class ModelManagerActivity extends Activity {
    private List<ModelStore.ProviderConfig> providers;
    private List<ModelStore.ModelItem> models;

    private ScrollView scrollView;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        reloadData();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnAdd = UiKit.pillButton(this, "+ 添加", UiKit.BLUE, "#FFFFFF", null);
        btnAdd.setOnClickListener(v -> showEditModelDialog(-1));
        root.addView(UiKit.topBar(this, "模型列表与优先级", btnAdd));

        LinearLayout contentWrap = new LinearLayout(this);
        contentWrap.setOrientation(LinearLayout.VERTICAL);

        // 轻量操作条
        LinearLayout subBar = new LinearLayout(this);
        subBar.setOrientation(LinearLayout.HORIZONTAL);
        subBar.setGravity(Gravity.CENTER_VERTICAL);
        subBar.setPadding(dp(14), dp(10), dp(14), dp(4));

        TextView tvTip = UiKit.text(this, "按住 ⠿ 排序 · 点击行编辑", 12f, UiKit.textSub(this), false);
        subBar.addView(tvTip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnSort = UiKit.pillButton(this, "按渠道整理", UiKit.bgCard(this), UiKit.textBody(this), UiKit.border(this));
        btnSort.setTextSize(11.5f);
        btnSort.setOnClickListener(v -> {
            ModelStore.sortModelsByProviderOrder(models, providers);
            persistModels();
            renderModelList();
            Toast.makeText(this, "已按渠道顺序整理模型", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        sLp.rightMargin = dp(6);
        subBar.addView(btnSort, sLp);

        Button btnReset = UiKit.pillButton(this, "恢复预设", UiKit.redSoftBg(this), UiKit.redText(this), UiKit.redSoftStroke(this));
        btnReset.setTextSize(11.5f);
        btnReset.setOnClickListener(v -> showResetConfirmDialog());
        subBar.addView(btnReset, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));

        contentWrap.addView(subBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(dp(14), dp(8), dp(14), dp(20));
        contentWrap.addView(listContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scrollView = UiKit.wrapResponsiveScroll(this, contentWrap);

        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        renderModelList();
        MainActivity.showLastCrashIfAny(this);
    }

    private void reloadData() {
        providers = new ArrayList<>(ModelStore.loadProviders(this));
        models = new ArrayList<>(ModelStore.loadModels(this));
    }

    private void showResetConfirmDialog() {
        UiKit.showConfirmDialog(
                this,
                "恢复预设模型列表？",
                "将恢复默认模型清单与顺序，已填写的 API Key 不会丢失。",
                "恢复",
                true,
                () -> {
                    models = new ArrayList<>(ModelStore.getDefaultModels());
                    ModelStore.sortModelsByProviderOrder(models, providers);
                    persistModels();
                    renderModelList();
                    Toast.makeText(this, "已恢复预设模型列表", Toast.LENGTH_SHORT).show();
                });
    }

    private void renderModelList() {
        listContainer.removeAllViews();
        if (models.isEmpty()) {
            TextView empty = UiKit.text(this, "暂无模型，点击右上角「+ 添加」或「恢复预设」", 13.5f, UiKit.TEXT_SUB, false);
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

            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(10), dp(10), dp(10));
            applyRowStyle(row, false);

            TextView dragHandle = createDragHandle();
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
            badgeBg.setColor(Color.parseColor(getProviderColorHex(item.providerId)));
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
            infoCol.addView(headLine);

            StringBuilder sub = new StringBuilder(item.modelId);
            if (item.dedicatedOcr) sub.append(" · OCR");
            if (item.disableThinking) sub.append(" · 关思考");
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
                etModelId.setText(picked);
                if (etShort.getText().toString().trim().isEmpty()) {
                    int slash = picked.lastIndexOf('/');
                    etShort.setText(slash >= 0 && slash < picked.length() - 1 ? picked.substring(slash + 1) : picked);
                }
            });
        });

        final Switch swAuto = addDialogSwitch(box, "参与自动调度与兜底", existing == null || existing.autoFallback);
        final Switch swDedicated = addDialogSwitch(box, "专用 OCR 模型提示词", existing != null && existing.dedicatedOcr);
        final Switch swNoThink = addDialogSwitch(box, "关闭思考模式", existing != null && existing.disableThinking);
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
            if (sLabel.isEmpty()) sLabel = mid;
            if (existing == null) {
                models.add(new ModelStore.ModelItem(
                        pid, mid, sLabel, "",
                        swDedicated.isChecked(), swNoThink.isChecked(),
                        swAuto.isChecked(), swPaid.isChecked()));
            } else {
                existing.providerId = pid;
                existing.modelId = mid;
                existing.shortLabel = sLabel;
                existing.dedicatedOcr = swDedicated.isChecked();
                existing.disableThinking = swNoThink.isChecked();
                existing.autoFallback = swAuto.isChecked();
                existing.paid = swPaid.isChecked();
            }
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

    private TextView createDragHandle() {
        TextView dragHandle = new TextView(this);
        dragHandle.setText("⠿");
        dragHandle.setTextColor(Color.parseColor(UiKit.textMuted(this)));
        dragHandle.setTextSize(18);
        dragHandle.setGravity(Gravity.CENTER);
        dragHandle.setMinHeight(dp(40));
        dragHandle.setPadding(dp(6), dp(6), dp(6), dp(6));
        return dragHandle;
    }

    private void applyRowStyle(View row, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(active ? UiKit.blueSoftBg(this) : UiKit.bgCard(this)));
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Color.parseColor(active ? "#3B82F6" : UiKit.border(this)));
        row.setBackground(bg);
    }

    private static String getProviderColorHex(String providerId) {
        if (ModelStore.PROVIDER_MODELSCOPE.equals(providerId)) return "#2563EB";
        if (ModelStore.PROVIDER_GOOGLE.equals(providerId)) return "#16A34A";
        if (ModelStore.PROVIDER_SILICONFLOW.equals(providerId)) return "#0D9488";
        if (ModelStore.PROVIDER_ZHIPU.equals(providerId)) return "#4F46E5";
        return "#64748B";
    }

    private int dp(int v) {
        return MainActivity.dp(this, v);
    }
}

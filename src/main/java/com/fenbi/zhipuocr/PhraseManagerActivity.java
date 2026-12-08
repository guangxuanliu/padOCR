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
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class PhraseManagerActivity extends Activity {
    private static final int REQ_EXPORT_JSON = 1001;
    private static final int REQ_IMPORT_JSON = 1002;

    private List<PhraseStore.Phrase> phrases;
    private ScrollView scrollView;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        phrases = new ArrayList<>(PhraseStore.load(this));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F8FAFC"));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.WHITE);
        topBar.setElevation(dp(4));
        topBar.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("💬 常用语管理");
        tvTitle.setTextColor(Color.parseColor("#0F172A"));
        tvTitle.setTextSize(16.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        topBar.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnImport = MainActivity.createActionButton(this, "导入", "#DBEAFE", "#1D4ED8");
        btnImport.setTextSize(12.5f);
        btnImport.setMinWidth(0);
        btnImport.setMinimumWidth(0);
        btnImport.setPadding(dp(10), 0, dp(10), 0);
        btnImport.setOnClickListener(v -> showImportMenu());
        LinearLayout.LayoutParams impLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        impLp.rightMargin = dp(6);
        topBar.addView(btnImport, impLp);

        Button btnExport = MainActivity.createActionButton(this, "导出", "#DCFCE7", "#15803D");
        btnExport.setTextSize(12.5f);
        btnExport.setMinWidth(0);
        btnExport.setMinimumWidth(0);
        btnExport.setPadding(dp(10), 0, dp(10), 0);
        btnExport.setOnClickListener(v -> showExportMenu());
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        expLp.rightMargin = dp(6);
        topBar.addView(btnExport, expLp);

        Button btnAdd = MainActivity.createActionButton(this, "+ 添加", "#2563EB", "#FFFFFF");
        btnAdd.setTextSize(12.5f);
        btnAdd.setMinWidth(0);
        btnAdd.setMinimumWidth(0);
        btnAdd.setPadding(dp(10), 0, dp(10), 0);
        btnAdd.setOnClickListener(v -> showEditDialog(-1));
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        addLp.rightMargin = dp(6);
        topBar.addView(btnAdd, addLp);

        Button btnDone = MainActivity.createActionButton(this, "完成", "#E2E8F0", "#1E293B");
        btnDone.setTextSize(12.5f);
        btnDone.setMinWidth(0);
        btnDone.setMinimumWidth(0);
        btnDone.setPadding(dp(10), 0, dp(10), 0);
        btnDone.setOnClickListener(v -> finish());
        topBar.addView(btnDone, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvTip = new TextView(this);
        tvTip.setText("按住左侧 ⠿ 可上下拖动排序 · 悬浮球移入或点击即可展开并插入光标");
        tvTip.setTextColor(Color.parseColor("#64748B"));
        tvTip.setTextSize(12);
        tvTip.setPadding(dp(14), dp(8), dp(14), dp(4));
        root.addView(tvTip);

        scrollView = new ScrollView(this);
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(dp(14), dp(6), dp(14), dp(18));
        scrollView.addView(listContainer);

        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        renderList();
        MainActivity.showLastCrashIfAny(this);
    }

    private void renderList() {
        listContainer.removeAllViews();
        if (phrases.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无常用语，点击右上角「+ 添加」创建");
            empty.setTextColor(Color.parseColor("#64748B"));
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(40), dp(16), dp(40));
            listContainer.addView(empty);
            return;
        }

        final int rowGapPx = dp(8);
        for (int i = 0; i < phrases.size(); i++) {
            final PhraseStore.Phrase item = phrases.get(i);
            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(6), dp(10), dp(10), dp(10));
            applyRowStyle(row, false);

            TextView dragHandle = new TextView(this);
            dragHandle.setText("⠿");
            dragHandle.setTextColor(Color.parseColor("#64748B"));
            dragHandle.setTextSize(20);
            dragHandle.setGravity(Gravity.CENTER);
            dragHandle.setMinHeight(dp(44));
            dragHandle.setPadding(dp(8), dp(8), dp(8), dp(8));
            row.addView(dragHandle, new LinearLayout.LayoutParams(
                    dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            if (!item.title.trim().isEmpty()) {
                TextView tvHead = new TextView(this);
                tvHead.setText(item.title.trim());
                tvHead.setTextColor(Color.parseColor("#0F172A"));
                tvHead.setTextSize(14);
                tvHead.setTypeface(null, Typeface.BOLD);
                tvHead.setSingleLine(true);
                tvHead.setEllipsize(TextUtils.TruncateAt.END);
                textCol.addView(tvHead);
            }
            TextView tvBody = new TextView(this);
            tvBody.setText(item.content);
            tvBody.setTextColor(Color.parseColor(item.title.trim().isEmpty() ? "#0F172A" : "#475569"));
            tvBody.setTextSize(13);
            tvBody.setMaxLines(2);
            tvBody.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tvBody);

            LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textLp.leftMargin = dp(4);
            textLp.rightMargin = dp(8);
            row.addView(textCol, textLp);

            Button btnEdit = MainActivity.createActionButton(this, "编辑", "#DBEAFE", "#1D4ED8");
            btnEdit.setTextSize(12);
            btnEdit.setMinWidth(0);
            btnEdit.setMinimumWidth(0);
            btnEdit.setPadding(dp(10), 0, dp(10), 0);
            btnEdit.setOnClickListener(v -> {
                int idx = listContainer.indexOfChild(row);
                if (idx >= 0) showEditDialog(idx);
            });
            LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            editLp.rightMargin = dp(6);
            row.addView(btnEdit, editLp);

            Button btnDel = MainActivity.createActionButton(this, "删", "#FEE2E2", "#B91C1C");
            btnDel.setTextSize(12);
            btnDel.setMinWidth(0);
            btnDel.setMinimumWidth(0);
            btnDel.setPadding(dp(10), 0, dp(10), 0);
            btnDel.setOnClickListener(v -> {
                int idx = listContainer.indexOfChild(row);
                if (idx >= 0 && idx < phrases.size()) {
                    phrases.remove(idx);
                    persistAndSync();
                    renderList();
                }
            });
            row.addView(btnDel, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));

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
                                if (startIdx < 0 || startIdx >= phrases.size() || count <= 1) {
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
                                    if (targetIdx >= 0 && targetIdx != startIdx && targetIdx < phrases.size()) {
                                        PhraseStore.Phrase moved = phrases.remove(startIdx);
                                        phrases.add(targetIdx, moved);
                                        persistAndSync();
                                        listContainer.post(PhraseManagerActivity.this::renderList);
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
                        Toast.makeText(PhraseManagerActivity.this, "❌ 拖动异常: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        return false;
                    }
                }
            });

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = rowGapPx;
            listContainer.addView(row, rowLp);
        }
    }

    private void applyRowStyle(View row, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(active ? "#EFF6FF" : "#FFFFFF"));
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), Color.parseColor(active ? "#3B82F6" : "#E2E8F0"));
        row.setBackground(bg);
    }

    private void showEditDialog(final int editIdx) {
        final PhraseStore.Phrase existing = (editIdx >= 0 && editIdx < phrases.size())
                ? phrases.get(editIdx)
                : null;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);

        TextView tv1 = new TextView(this);
        tv1.setText("简短标题（可选，留空则直接显示正文）:");
        box.addView(tv1);

        final EditText etTitle = new EditText(this);
        etTitle.setSingleLine(true);
        etTitle.setHint("例如：独立推理");
        if (existing != null) etTitle.setText(existing.title);
        box.addView(etTitle);

        TextView tv2 = new TextView(this);
        tv2.setText("\n常用语内容（点击悬浮项时直接插入光标处）:");
        box.addView(tv2);

        final EditText etContent = new EditText(this);
        etContent.setMinLines(4);
        etContent.setGravity(Gravity.TOP | Gravity.START);
        etContent.setHint("输入需要快捷插入的文字...");
        if (existing != null) etContent.setText(existing.content);
        box.addView(etContent);

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "添加常用语" : "编辑常用语")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String t = etTitle.getText().toString().trim();
                    String c = etContent.getText().toString();
                    if (c.trim().isEmpty()) {
                        Toast.makeText(this, "常用语内容不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (existing == null) {
                        phrases.add(new PhraseStore.Phrase(t, c));
                    } else {
                        existing.title = t;
                        existing.content = c;
                    }
                    persistAndSync();
                    renderList();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void persistAndSync() {
        PhraseStore.save(this, phrases);
        PhraseDockManager.refreshIfVisible(this);
    }

    private void showExportMenu() {
        if (phrases.isEmpty()) {
            Toast.makeText(this, "当前没有可导出的常用语", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] options = {"💾 导出为本地 JSON 文件（卸载/更新不丢失）", "📋 复制 JSON 到剪贴板"};
        new AlertDialog.Builder(this)
                .setTitle("导出常用语 (" + phrases.size() + " 条)")
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        try {
                            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            intent.addCategory(Intent.CATEGORY_OPENABLE);
                            intent.setType("application/json");
                            intent.putExtra(Intent.EXTRA_TITLE, "padOCR_phrases.json");
                            startActivityForResult(intent, REQ_EXPORT_JSON);
                        } catch (Exception e) {
                            Toast.makeText(this, "❌ 无法打开文件选择器: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    } else {
                        String json = PhraseStore.exportJson(phrases);
                        MainActivity.copyText(this, json, "✅ 已复制常用语 JSON 到剪贴板");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showImportMenu() {
        String[] options = {"📂 从本地 JSON 文件导入", "📋 从剪贴板 / 文本粘贴 JSON 导入"};
        new AlertDialog.Builder(this)
                .setTitle("导入常用语")
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        try {
                            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            intent.addCategory(Intent.CATEGORY_OPENABLE);
                            intent.setType("*/*");
                            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "*/*"});
                            startActivityForResult(intent, REQ_IMPORT_JSON);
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
        etJson.setHint("粘贴导出的 JSON 内容...");

        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                    String clipText = clip.getItemAt(0).getText().toString().trim();
                    if (clipText.startsWith("{") || clipText.startsWith("[")) {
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
            final List<PhraseStore.Phrase> imported = PhraseStore.parseJson(rawJson);
            if (imported.isEmpty()) {
                Toast.makeText(this, "未解析到有效常用语", Toast.LENGTH_SHORT).show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("确认导入 " + imported.size() + " 条常用语")
                    .setMessage("选择导入方式：\n• 追加合并：保留现有常用语并去重添加\n• 覆盖替换：清空现有列表后替换为导入内容")
                    .setPositiveButton("追加合并", (d, w) -> {
                        int added = PhraseStore.mergePhrases(phrases, imported);
                        persistAndSync();
                        renderList();
                        Toast.makeText(this, "✅ 已新增 " + added + " 条常用语（共 " + phrases.size() + " 条）", Toast.LENGTH_LONG).show();
                    })
                    .setNeutralButton("覆盖替换", (d, w) -> {
                        phrases.clear();
                        phrases.addAll(imported);
                        persistAndSync();
                        renderList();
                        Toast.makeText(this, "✅ 已覆盖导入 " + phrases.size() + " 条常用语", Toast.LENGTH_LONG).show();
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

        if (requestCode == REQ_EXPORT_JSON) {
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os == null) throw new Exception("无法写入文件");
                String json = PhraseStore.exportJson(phrases);
                os.write(json.getBytes(StandardCharsets.UTF_8));
                os.flush();
                Toast.makeText(this, "✅ 已导出 " + phrases.size() + " 条常用语到本地文件", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "❌ 导出失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT_JSON) {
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

    private int dp(int v) {
        return MainActivity.dp(this, v);
    }
}

package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class PhraseManagerActivity extends Activity {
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
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnAdd = UiKit.pillButton(this, "+ 添加", UiKit.blue(this), "#FFFFFF", null);
        btnAdd.setOnClickListener(v -> showEditDialog(-1));
        root.addView(UiKit.topBar(this, "💬 常用语管理", btnAdd));

        LinearLayout contentCol = new LinearLayout(this);
        contentCol.setOrientation(LinearLayout.VERTICAL);
        contentCol.setPadding(dp(14), dp(10), dp(14), dp(22));

        TextView tvTip = UiKit.text(this,
                "按住左侧 ⠿ 拖动排序 · 悬浮球单击展开 / 外接键盘 Alt + Q 唤出后按数字键 1~9 直接上屏",
                12f, UiKit.textSub(this), false);
        tvTip.setPadding(dp(2), 0, dp(2), dp(8));
        contentCol.addView(tvTip);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        contentCol.addView(listContainer);

        scrollView = UiKit.wrapResponsiveScroll(this, contentCol, 680);
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        renderList();
        MainActivity.showLastCrashIfAny(this);
    }

    private void renderList() {
        listContainer.removeAllViews();
        if (phrases.isEmpty()) {
            TextView empty = UiKit.text(this, "暂无常用语，点击右上角「+ 添加」创建", 14, UiKit.textSub(this), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(44), dp(16), dp(44));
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

            TextView dragHandle = UiKit.text(this, "⠿", 20, UiKit.textSub(this), false);
            dragHandle.setGravity(Gravity.CENTER);
            dragHandle.setMinHeight(dp(44));
            dragHandle.setPadding(dp(8), dp(8), dp(8), dp(8));
            row.addView(dragHandle, new LinearLayout.LayoutParams(
                    dp(40), ViewGroup.LayoutParams.WRAP_CONTENT));

            if (i < 9) {
                TextView numTag = UiKit.text(this, String.valueOf(i + 1), 11f, UiKit.blueText(this), true);
                numTag.setGravity(Gravity.CENTER);
                numTag.setBackground(UiKit.rounded(this, UiKit.blueBg(this), 6, UiKit.blueStroke(this)));
                LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(dp(20), dp(20));
                nLp.rightMargin = dp(6);
                row.addView(numTag, nLp);
            }

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            textCol.setOnClickListener(v -> {
                int idx = listContainer.indexOfChild(row);
                if (idx >= 0) showEditDialog(idx);
            });
            if (!item.title.trim().isEmpty()) {
                TextView tvHead = UiKit.text(this, item.title.trim(), 14f, UiKit.textMain(this), true);
                tvHead.setSingleLine(true);
                tvHead.setEllipsize(TextUtils.TruncateAt.END);
                textCol.addView(tvHead);
            }
            TextView tvBody = UiKit.text(this, item.content, 13f,
                    item.title.trim().isEmpty() ? UiKit.textMain(this) : UiKit.textSub(this), false);
            tvBody.setMaxLines(2);
            tvBody.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tvBody, UiKit.matchWrap(this, item.title.trim().isEmpty() ? 0 : 2));

            LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textLp.leftMargin = dp(2);
            textLp.rightMargin = dp(8);
            row.addView(textCol, textLp);

            Button btnEdit = UiKit.pillButton(this, "编辑", UiKit.blueBg(this), UiKit.blueText(this), UiKit.blueStroke(this));
            btnEdit.setTextSize(12);
            btnEdit.setPadding(dp(10), 0, dp(10), 0);
            btnEdit.setOnClickListener(v -> {
                int idx = listContainer.indexOfChild(row);
                if (idx >= 0) showEditDialog(idx);
            });
            LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            editLp.rightMargin = dp(6);
            row.addView(btnEdit, editLp);

            Button btnDel = UiKit.pillButton(this, "删除", UiKit.redBg(this), UiKit.redText(this), UiKit.redStroke(this));
            btnDel.setTextSize(12);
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
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));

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
        bg.setColor(Color.parseColor(active ? UiKit.blueBg(this) : UiKit.bgCard(this)));
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Color.parseColor(active ? UiKit.blue(this) : UiKit.border(this)));
        row.setBackground(bg);
    }

    private void showEditDialog(final int editIdx) {
        final PhraseStore.Phrase existing = (editIdx >= 0 && editIdx < phrases.size())
                ? phrases.get(editIdx)
                : null;

        LinearLayout card = UiKit.dialogCard(this, 320);
        card.addView(UiKit.text(this, existing == null ? "添加常用语" : "编辑常用语", 15.5f, UiKit.textMain(this), true));

        card.addView(UiKit.text(this, "简短标题（可选，留空则直接显示正文）", 12.5f, UiKit.textSub(this), true),
                UiKit.matchWrap(this, 12));
        final EditText etTitle = UiKit.input(this, "例如：独立推理");
        if (existing != null) etTitle.setText(existing.title);
        card.addView(etTitle, UiKit.matchWrap(this, 5));

        card.addView(UiKit.text(this, "常用语内容（点击悬浮项或按数字键直接插入光标处）", 12.5f, UiKit.textSub(this), true),
                UiKit.matchWrap(this, 12));
        final EditText etContent = UiKit.multilineInput(this, "输入需要快捷插入的文字...", 4);
        if (existing != null) etContent.setText(existing.content);
        card.addView(etContent, UiKit.matchWrap(this, 5));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.secondaryPill(this, "取消");
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        cLp.rightMargin = dp(8);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.blue(this), "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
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
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        card.addView(actions, UiKit.matchWrap(this, 16));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.28f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void persistAndSync() {
        PhraseStore.save(this, phrases);
        PhraseDockManager.refreshIfVisible(this);
    }

    private int dp(int v) {
        return MainActivity.dp(this, v);
    }
}

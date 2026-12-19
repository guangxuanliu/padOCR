package com.shuatidazi.app.redact;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.verify.WordFlowLayout;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 简洁轻量的「命名保存」弹窗：
 * - 单行输入文件名 + 一键清空 + 实时文件名预览；
 * - 历史常用名称流式胶囊（点击填入输入框，长按删除）；
 * - 两个持久化复选框：追加年月日时分秒防重、图顶外扩来源标签条。
 */
public final class SaveNameDialog {
    private SaveNameDialog() {}

    public interface Callback {
        void onConfirm(String customName, boolean appendTimestamp, boolean stampHeader);

        default void onCancel() {}
    }

    public static Dialog show(Activity activity, String sizeHint, Callback callback) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return null;
        }

        final Date previewNow = new Date();
        final boolean[] confirmed = {false};
        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout card = UiKit.createDialogCard(activity, 340);

        // 标题行
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = UiKit.text(activity, "命名保存", 16f, UiKit.textMain(activity), true);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (sizeHint != null && !sizeHint.trim().isEmpty()) {
            TextView tvSize = UiKit.text(activity, sizeHint.trim(), 11.5f, UiKit.textSub(activity), false);
            tvSize.setPadding(dp(activity, 8), dp(activity, 2), dp(activity, 8), dp(activity, 2));
            tvSize.setBackground(UiKit.rounded(activity, UiKit.bgSubtle(activity), 10, null));
            header.addView(tvSize);
        }
        card.addView(header, UiKit.matchWrap(activity, 0));

        // 输入框 + 内嵌清空按钮
        FrameLayout inputWrap = new FrameLayout(activity);
        final EditText input = UiKit.input(activity, "输入名称（如：码上成公、Obsidian）");
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 34), dp(activity, 10));
        inputWrap.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView btnClear = new TextView(activity);
        btnClear.setText("×");
        btnClear.setTextColor(Color.parseColor(UiKit.textMuted(activity)));
        btnClear.setTextSize(17f);
        btnClear.setGravity(Gravity.CENTER);
        btnClear.setVisibility(View.GONE);
        btnClear.setOnClickListener(v -> {
            input.setText("");
            input.requestFocus();
        });
        FrameLayout.LayoutParams clearLp = new FrameLayout.LayoutParams(dp(activity, 32), dp(activity, 32));
        clearLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        clearLp.rightMargin = dp(activity, 3);
        inputWrap.addView(btnClear, clearLp);

        card.addView(inputWrap, UiKit.matchWrap(activity, 10));

        // 实时文件名预览
        final TextView tvPreview = UiKit.text(activity, "", 11.5f, UiKit.textSub(activity), false);
        tvPreview.setSingleLine(true);
        tvPreview.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        card.addView(tvPreview, UiKit.matchWrap(activity, 6));

        // 历史常用名区域（无历史时隐藏）
        final LinearLayout historySection = new LinearLayout(activity);
        historySection.setOrientation(LinearLayout.VERTICAL);

        TextView tvHistoryLabel = UiKit.text(
                activity, "常用名称 · 点击填入，长按删除", 11.5f, UiKit.textSub(activity), false);
        historySection.addView(tvHistoryLabel, UiKit.matchWrap(activity, 10));

        final WordFlowLayout chipFlow = new WordFlowLayout(activity, dp(activity, 6), dp(activity, 6));
        ScrollView chipScroll = new ScrollView(activity);
        chipScroll.setVerticalScrollBarEnabled(false);
        chipScroll.addView(chipFlow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams chipWrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipWrapLp.topMargin = dp(activity, 6);
        historySection.addView(chipScroll, chipWrapLp);

        card.addView(historySection, UiKit.matchWrap(activity, 0));

        // 细分隔线
        View sep = UiKit.hairline(activity, 0);
        LinearLayout.LayoutParams sepLp = (LinearLayout.LayoutParams) sep.getLayoutParams();
        sepLp.topMargin = dp(activity, 12);
        sepLp.bottomMargin = dp(activity, 6);
        card.addView(sep, sepLp);

        // 复选框 1：追加年月日时分秒
        final CheckBox cbAppendTs = makeCheckBox(activity, SaveNameStore.isAppendTimestamp(activity));
        LinearLayout rowTs = makeCheckRow(
                activity,
                cbAppendTs,
                "追加年月日时分秒",
                "避免多轮对比时文件重名");
        card.addView(rowTs, UiKit.matchWrap(activity, 0));

        // 复选框 2：图顶外扩来源标签条
        final CheckBox cbStampHeader = makeCheckBox(activity, SaveNameStore.isStampHeader(activity));
        LinearLayout rowStamp = makeCheckRow(
                activity,
                cbStampHeader,
                "图顶加来源标签",
                "画布上方外扩标题条，不遮原图，确保 AI 识别来源");
        card.addView(rowStamp, UiKit.matchWrap(activity, 2));

        // 状态刷新函数（预览 + 历史胶囊高亮）
        final List<String> historyItems = new ArrayList<>(SaveNameStore.loadHistory(activity));
        final List<TextView> chipViews = new ArrayList<>();

        final Runnable updatePreview = () -> {
            String raw = input.getText().toString();
            String trimmed = raw.trim();
            btnClear.setVisibility(raw.isEmpty() ? View.GONE : View.VISIBLE);
            boolean appendTs = cbAppendTs.isChecked();

            if (trimmed.isEmpty()) {
                tvPreview.setTextColor(Color.parseColor(UiKit.textMuted(activity)));
                tvPreview.setText("示例：" + SaveNameStore.buildDisplayFileName("码上成公", appendTs, previewNow));
            } else {
                String clean = SaveNameStore.sanitizeFileNameBase(trimmed);
                if (clean.isEmpty()) {
                    tvPreview.setTextColor(Color.parseColor(UiKit.redText(activity)));
                    tvPreview.setText("名称仅包含无效符号，请重新输入");
                } else {
                    tvPreview.setTextColor(Color.parseColor(UiKit.textSub(activity)));
                    tvPreview.setText("将保存为：" + SaveNameStore.buildDisplayFileName(clean, appendTs, previewNow));
                }
            }

            // 同步高亮与当前输入一致的常用名胶囊
            for (int i = 0; i < chipViews.size() && i < historyItems.size(); i++) {
                boolean active = !trimmed.isEmpty() && trimmed.equals(historyItems.get(i));
                styleChip(activity, chipViews.get(i), active);
            }
        };

        final Runnable[] rebuildChipsRef = new Runnable[1];
        rebuildChipsRef[0] = () -> {
            chipFlow.removeAllViews();
            chipViews.clear();
            if (historyItems.isEmpty()) {
                historySection.setVisibility(View.GONE);
                return;
            }
            historySection.setVisibility(View.VISIBLE);
            String curText = input.getText().toString().trim();
            for (int i = 0; i < historyItems.size(); i++) {
                final String name = historyItems.get(i);
                TextView chip = new TextView(activity);
                chip.setText(name);
                chip.setTextSize(12.5f);
                chip.setSingleLine(true);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                chip.setMaxWidth(dp(activity, 220));
                chip.setPadding(dp(activity, 10), dp(activity, 5), dp(activity, 10), dp(activity, 5));
                styleChip(activity, chip, !curText.isEmpty() && curText.equals(name));

                chip.setOnClickListener(v -> {
                    input.setText(name);
                    input.setSelection(name.length());
                    input.requestFocus();
                });
                chip.setOnLongClickListener(v -> {
                    SaveNameStore.removeName(activity, name);
                    historyItems.remove(name);
                    rebuildChipsRef[0].run();
                    Toast.makeText(activity, "已移除常用名「" + name + "」", Toast.LENGTH_SHORT).show();
                    return true;
                });

                chipFlow.addView(chip);
                chipViews.add(chip);
            }
        };

        rebuildChipsRef[0].run();
        updatePreview.run();

        cbAppendTs.setOnCheckedChangeListener((buttonView, isChecked) -> {
            SaveNameStore.setAppendTimestamp(activity, isChecked);
            updatePreview.run();
        });
        cbStampHeader.setOnCheckedChangeListener((buttonView, isChecked) ->
                SaveNameStore.setStampHeader(activity, isChecked));

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                updatePreview.run();
            }
        });

        final Runnable submit = () -> {
            if (confirmed[0]) return;
            String raw = input.getText().toString().trim();
            String clean = SaveNameStore.sanitizeFileNameBase(raw);
            if (clean.isEmpty()) {
                Toast.makeText(activity, "请输入有效的文件名", Toast.LENGTH_SHORT).show();
                input.requestFocus();
                return;
            }
            boolean appendTs = cbAppendTs.isChecked();
            boolean stampHeader = cbStampHeader.isChecked();
            SaveNameStore.recordName(activity, clean);
            SaveNameStore.setOptionsInternal(activity, appendTs, stampHeader, true);
            confirmed[0] = true;
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            if (callback != null) {
                callback.onConfirm(raw, appendTs, stampHeader);
            }
        };

        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                submit.run();
                return true;
            }
            return false;
        });
        input.setOnKeyListener((v, keyCode, event) -> {
            if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                    && event != null && event.getAction() == KeyEvent.ACTION_DOWN) {
                submit.run();
                return true;
            }
            return false;
        });

        // 底部按钮行
        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        Button btnCancel = UiKit.pillButton(
                activity, "取消", UiKit.bgSubtle(activity), UiKit.textBody(activity), UiKit.border(activity));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 36));
        cancelLp.rightMargin = dp(activity, 8);
        actions.addView(btnCancel, cancelLp);

        Button btnSave = UiKit.pillButton(activity, "保存并复制", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> submit.run());
        actions.addView(btnSave, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 36)));

        card.addView(actions, UiKit.matchWrap(activity, 14));

        Dialog dialog = UiKit.createCleanDialog(activity, card, true, 0.30f);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_ESCAPE && event != null && event.getAction() == KeyEvent.ACTION_UP) {
                d.dismiss();
                return true;
            }
            return false;
        });
        dialog.setOnDismissListener(d -> {
            if (!confirmed[0] && callback != null) {
                callback.onCancel();
            }
        });
        dlgRef[0] = dialog;
        dialog.show();
        input.requestFocus();
        return dialog;
    }

    private static CheckBox makeCheckBox(Activity act, boolean checked) {
        CheckBox cb = new CheckBox(act);
        cb.setChecked(checked);
        cb.setPadding(0, 0, 0, 0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{}
            };
            cb.setButtonTintList(new ColorStateList(states, new int[]{
                    Color.parseColor(UiKit.BLUE),
                    Color.parseColor(UiKit.textMuted(act))
            }));
        }
        return cb;
    }

    private static LinearLayout makeCheckRow(Activity act, final CheckBox cb, String title, String sub) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(act, 4), 0, dp(act, 4));

        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.rightMargin = dp(act, 4);
        row.addView(cb, cbLp);

        LinearLayout texts = new LinearLayout(act);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(UiKit.text(act, title, 13.5f, UiKit.textMain(act), false));
        if (sub != null && !sub.isEmpty()) {
            texts.addView(UiKit.text(act, sub, 11f, UiKit.textSub(act), false), UiKit.matchWrap(act, 1));
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setOnClickListener(v -> cb.setChecked(!cb.isChecked()));
        return row;
    }

    private static void styleChip(Activity act, TextView chip, boolean active) {
        if (active) {
            chip.setBackground(UiKit.rounded(act, UiKit.blueSoftBg(act), 14, UiKit.blueSoftStroke(act)));
            chip.setTextColor(Color.parseColor(UiKit.blueText(act)));
            chip.setTypeface(null, Typeface.BOLD);
        } else {
            chip.setBackground(UiKit.rounded(act, UiKit.bgSubtle(act), 14, UiKit.border(act)));
            chip.setTextColor(Color.parseColor(UiKit.textBody(act)));
            chip.setTypeface(null, Typeface.NORMAL);
        }
    }

    private static int dp(Activity act, int v) {
        return UiKit.dp(act, v);
    }
}

package com.shuatidazi.app.redact;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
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

        final boolean[] confirmed = {false};
        final EditText[] inputRef = new EditText[1];
        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout card = buildDialogCard(
                activity,
                sizeHint,
                callback,
                () -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                },
                inputRef,
                confirmed);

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
        if (inputRef[0] != null) {
            inputRef[0].requestFocus();
        }
        return dialog;
    }

    /**
     * 构建可复用的「命名保存」卡片视图，既可嵌入 Activity Dialog，也可直接挂载到系统/无障碍悬浮窗。
     */
    public static LinearLayout buildDialogCard(
            final Context ctx,
            String sizeHint,
            final Callback callback,
            final Runnable requestDismiss,
            EditText[] outInput,
            boolean[] outConfirmed) {

        final Date previewNow = new Date();
        final boolean[] confirmed = (outConfirmed != null && outConfirmed.length > 0)
                ? outConfirmed
                : new boolean[]{false};

        LinearLayout card = UiKit.createDialogCard(ctx, 340);

        // 标题行
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = UiKit.text(ctx, "命名保存", 16f, UiKit.textMain(ctx), true);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (sizeHint != null && !sizeHint.trim().isEmpty()) {
            TextView tvSize = UiKit.text(ctx, sizeHint.trim(), 11.5f, UiKit.textSub(ctx), false);
            tvSize.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 8), dp(ctx, 2));
            tvSize.setBackground(UiKit.rounded(ctx, UiKit.bgSubtle(ctx), 10, null));
            header.addView(tvSize);
        }
        card.addView(header, UiKit.matchWrap(ctx, 0));

        // 输入框 + 内嵌清空按钮
        FrameLayout inputWrap = new FrameLayout(ctx);
        final EditText input = UiKit.input(ctx, "输入名称（如：码上成公、Obsidian）");
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 34), dp(ctx, 10));
        if (outInput != null && outInput.length > 0) {
            outInput[0] = input;
        }
        inputWrap.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView btnClear = new TextView(ctx);
        btnClear.setText("×");
        btnClear.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
        btnClear.setTextSize(17f);
        btnClear.setGravity(Gravity.CENTER);
        btnClear.setVisibility(View.GONE);
        btnClear.setOnClickListener(v -> {
            input.setText("");
            input.requestFocus();
        });
        FrameLayout.LayoutParams clearLp = new FrameLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32));
        clearLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        clearLp.rightMargin = dp(ctx, 3);
        inputWrap.addView(btnClear, clearLp);

        card.addView(inputWrap, UiKit.matchWrap(ctx, 10));

        // 实时文件名预览
        final TextView tvPreview = UiKit.text(ctx, "", 11.5f, UiKit.textSub(ctx), false);
        tvPreview.setSingleLine(true);
        tvPreview.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        card.addView(tvPreview, UiKit.matchWrap(ctx, 6));

        // 历史常用名区域（无历史时隐藏）
        final LinearLayout historySection = new LinearLayout(ctx);
        historySection.setOrientation(LinearLayout.VERTICAL);

        TextView tvHistoryLabel = UiKit.text(
                ctx, "常用名称 · 点击填入，长按删除", 11.5f, UiKit.textSub(ctx), false);
        historySection.addView(tvHistoryLabel, UiKit.matchWrap(ctx, 10));

        final WordFlowLayout chipFlow = new WordFlowLayout(ctx, dp(ctx, 6), dp(ctx, 6));
        ScrollView chipScroll = new ScrollView(ctx);
        chipScroll.setVerticalScrollBarEnabled(false);
        chipScroll.addView(chipFlow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams chipWrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipWrapLp.topMargin = dp(ctx, 6);
        historySection.addView(chipScroll, chipWrapLp);

        card.addView(historySection, UiKit.matchWrap(ctx, 0));

        // 细分隔线
        View sep = UiKit.hairline(ctx, 0);
        LinearLayout.LayoutParams sepLp = (LinearLayout.LayoutParams) sep.getLayoutParams();
        sepLp.topMargin = dp(ctx, 12);
        sepLp.bottomMargin = dp(ctx, 6);
        card.addView(sep, sepLp);

        // 复选框 1：追加年月日时分秒
        final CheckBox cbAppendTs = makeCheckBox(ctx, SaveNameStore.isAppendTimestamp(ctx));
        LinearLayout rowTs = makeCheckRow(
                ctx,
                cbAppendTs,
                "追加年月日时分秒",
                "避免多轮对比时文件重名");
        card.addView(rowTs, UiKit.matchWrap(ctx, 0));

        // 复选框 2：图顶外扩来源标签条
        final CheckBox cbStampHeader = makeCheckBox(ctx, SaveNameStore.isStampHeader(ctx));
        LinearLayout rowStamp = makeCheckRow(
                ctx,
                cbStampHeader,
                "图顶加来源标签",
                "画布上方外扩标题条，不遮原图，确保 AI 识别来源");
        card.addView(rowStamp, UiKit.matchWrap(ctx, 2));

        // 状态刷新函数（预览 + 历史胶囊高亮）
        final List<String> historyItems = new ArrayList<>(SaveNameStore.loadHistory(ctx));
        final List<TextView> chipViews = new ArrayList<>();

        final Runnable updatePreview = () -> {
            String raw = input.getText().toString();
            String trimmed = raw.trim();
            btnClear.setVisibility(raw.isEmpty() ? View.GONE : View.VISIBLE);
            boolean appendTs = cbAppendTs.isChecked();

            if (trimmed.isEmpty()) {
                tvPreview.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
                tvPreview.setText("示例：" + SaveNameStore.buildDisplayFileName("码上成公", appendTs, previewNow));
            } else {
                String clean = SaveNameStore.sanitizeFileNameBase(trimmed);
                if (clean.isEmpty()) {
                    tvPreview.setTextColor(Color.parseColor(UiKit.redText(ctx)));
                    tvPreview.setText("名称仅包含无效符号，请重新输入");
                } else {
                    tvPreview.setTextColor(Color.parseColor(UiKit.textSub(ctx)));
                    tvPreview.setText("将保存为：" + SaveNameStore.buildDisplayFileName(clean, appendTs, previewNow));
                }
            }

            // 同步高亮与当前输入一致的常用名胶囊
            for (int i = 0; i < chipViews.size() && i < historyItems.size(); i++) {
                boolean active = !trimmed.isEmpty() && trimmed.equals(historyItems.get(i));
                styleChip(ctx, chipViews.get(i), active);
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
                TextView chip = new TextView(ctx);
                chip.setText(name);
                chip.setTextSize(12.5f);
                chip.setSingleLine(true);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                chip.setMaxWidth(dp(ctx, 220));
                chip.setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5));
                styleChip(ctx, chip, !curText.isEmpty() && curText.equals(name));

                chip.setOnClickListener(v -> {
                    input.setText(name);
                    input.setSelection(name.length());
                    input.requestFocus();
                });
                chip.setOnLongClickListener(v -> {
                    SaveNameStore.removeName(ctx, name);
                    historyItems.remove(name);
                    rebuildChipsRef[0].run();
                    Toast.makeText(ctx, "已移除常用名「" + name + "」", Toast.LENGTH_SHORT).show();
                    return true;
                });

                chipFlow.addView(chip);
                chipViews.add(chip);
            }
        };

        rebuildChipsRef[0].run();
        updatePreview.run();

        cbAppendTs.setOnCheckedChangeListener((buttonView, isChecked) -> {
            SaveNameStore.setAppendTimestamp(ctx, isChecked);
            updatePreview.run();
        });
        cbStampHeader.setOnCheckedChangeListener((buttonView, isChecked) ->
                SaveNameStore.setStampHeader(ctx, isChecked));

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
                Toast.makeText(ctx, "请输入有效的文件名", Toast.LENGTH_SHORT).show();
                input.requestFocus();
                return;
            }
            boolean appendTs = cbAppendTs.isChecked();
            boolean stampHeader = cbStampHeader.isChecked();
            SaveNameStore.recordName(ctx, clean);
            SaveNameStore.setOptionsInternal(ctx, appendTs, stampHeader, true);
            confirmed[0] = true;
            if (requestDismiss != null) requestDismiss.run();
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
        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        Button btnCancel = UiKit.pillButton(
                ctx, "取消", UiKit.bgSubtle(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnCancel.setOnClickListener(v -> {
            if (requestDismiss != null) requestDismiss.run();
        });
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 36));
        cancelLp.rightMargin = dp(ctx, 8);
        actions.addView(btnCancel, cancelLp);

        Button btnSave = UiKit.pillButton(ctx, "保存并复制", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> submit.run());
        actions.addView(btnSave, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 36)));

        card.addView(actions, UiKit.matchWrap(ctx, 14));
        return card;
    }

    private static CheckBox makeCheckBox(Context ctx, boolean checked) {
        CheckBox cb = new CheckBox(ctx);
        cb.setChecked(checked);
        cb.setPadding(0, 0, 0, 0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{}
            };
            cb.setButtonTintList(new ColorStateList(states, new int[]{
                    Color.parseColor(UiKit.BLUE),
                    Color.parseColor(UiKit.textMuted(ctx))
            }));
        }
        return cb;
    }

    private static LinearLayout makeCheckRow(Context ctx, final CheckBox cb, String title, String sub) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(ctx, 4), 0, dp(ctx, 4));

        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.rightMargin = dp(ctx, 4);
        row.addView(cb, cbLp);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(UiKit.text(ctx, title, 13.5f, UiKit.textMain(ctx), false));
        if (sub != null && !sub.isEmpty()) {
            texts.addView(UiKit.text(ctx, sub, 11f, UiKit.textSub(ctx), false), UiKit.matchWrap(ctx, 1));
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setOnClickListener(v -> cb.setChecked(!cb.isChecked()));
        return row;
    }

    private static void styleChip(Context ctx, TextView chip, boolean active) {
        if (active) {
            chip.setBackground(UiKit.rounded(ctx, UiKit.blueSoftBg(ctx), 14, UiKit.blueSoftStroke(ctx)));
            chip.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
            chip.setTypeface(null, Typeface.BOLD);
        } else {
            chip.setBackground(UiKit.rounded(ctx, UiKit.bgSubtle(ctx), 14, UiKit.border(ctx)));
            chip.setTextColor(Color.parseColor(UiKit.textBody(ctx)));
            chip.setTypeface(null, Typeface.NORMAL);
        }
    }

    private static int dp(Context ctx, int v) {
        return UiKit.dp(ctx, v);
    }
}

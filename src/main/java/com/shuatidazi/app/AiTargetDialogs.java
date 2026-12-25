package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.text.Editable;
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
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * 统一的快捷 AI 目标选择弹窗（设置页 / 图片编辑页 / 区域截屏 / 长截图共用）。
 * 支持预设大模型、持久化保存的自定义应用与网址、删除自定义项、以及从已安装应用或自定义 URL 添加。
 */
public final class AiTargetDialogs {
    private AiTargetDialogs() {}

    public static void showPickerDialog(
            final Activity act,
            String title,
            final Consumer<AiTargetStore.Target> onPicked) {
        showPickerDialog(act, title, onPicked, null);
    }

    public static void showPickerDialog(
            final Activity act,
            String title,
            final Consumer<AiTargetStore.Target> onPicked,
            final Runnable onCancel) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;

        final boolean[] handled = {false};
        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout card = UiKit.createDialogCard(act, 320);
        String heading = (title == null || title.trim().isEmpty()) ? "🚀 选择快捷跳转 AI 目标" : title.trim();
        card.addView(UiKit.text(act, heading, 15.5f, UiKit.textMain(act), true));
        card.addView(UiKit.text(act, "单击按钮直达当前 AI · 长按可随时切换预设、桌面 PWA 或任意应用",
                11.5f, UiKit.textSub(act), false), UiKit.matchWrap(act, 3));

        final int maxListH = Math.min(
                UiKit.dp(act, 360),
                Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.52f));
        ScrollView sv = new ScrollView(act) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int hMode = MeasureSpec.getMode(heightMeasureSpec);
                int hSize = MeasureSpec.getSize(heightMeasureSpec);
                int cap = (hMode == MeasureSpec.UNSPECIFIED) ? maxListH : Math.min(hSize, maxListH);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(true);

        final LinearLayout listContainer = new LinearLayout(act);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            listContainer.removeAllViews();
            AiTargetStore.Target cur = AiTargetStore.load(act);
            List<AiTargetStore.Target> targets = AiTargetStore.getSelectableTargets(act);

            for (int i = 0; i < targets.size(); i++) {
                final AiTargetStore.Target t = targets.get(i);
                boolean selected = AiTargetStore.sameTarget(t, cur);

                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(UiKit.dp(act, 10), UiKit.dp(act, 8), UiKit.dp(act, 8), UiKit.dp(act, 8));
                row.setBackground(UiKit.rounded(act,
                        selected ? UiKit.blueSoftBg(act) : UiKit.bgSurface(act),
                        10,
                        selected ? UiKit.blueSoftStroke(act) : UiKit.border(act)));

                LinearLayout col = new LinearLayout(act);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(UiKit.text(act, t.label, 13.5f,
                        selected ? UiKit.blueText(act) : UiKit.textMain(act), true));
                TextView sub = UiKit.text(act, AiTargetStore.describe(t), 11f, UiKit.textSub(act), false);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(sub, UiKit.matchWrap(act, 1));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (selected) {
                    TextView badge = UiKit.text(act, "当前", 11f, UiKit.blueText(act), true);
                    badge.setPadding(UiKit.dp(act, 6), 0, UiKit.dp(act, 4), 0);
                    row.addView(badge);
                }

                if (!AiTargetStore.isPresetId(t.id)) {
                    TextView btnDel = UiKit.text(act, "✕", 13.5f, UiKit.textMuted(act), true);
                    btnDel.setGravity(Gravity.CENTER);
                    btnDel.setPadding(UiKit.dp(act, 8), UiKit.dp(act, 4), UiKit.dp(act, 6), UiKit.dp(act, 4));
                    btnDel.setContentDescription("删除 " + t.label);
                    btnDel.setOnClickListener(dv -> {
                        AiTargetStore.removeCustomTarget(act, t);
                        Toast.makeText(act, "已移除：" + t.label, Toast.LENGTH_SHORT).show();
                        renderRef[0].run();
                    });
                    row.addView(btnDel);
                }

                row.setOnClickListener(rv -> {
                    handled[0] = true;
                    AiTargetStore.save(act, t);
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    if (onPicked != null) onPicked.accept(t);
                });
                listContainer.addView(row, UiKit.matchWrap(act, i == 0 ? 8 : 5));
            }

            LinearLayout.LayoutParams sepLp = UiKit.matchWrap(act, 10);
            sepLp.bottomMargin = UiKit.dp(act, 6);
            listContainer.addView(UiKit.hairline(act, 0), sepLp);

            listContainer.addView(buildActionRow(
                    act,
                    "📱 从已安装应用选择（含桌面 PWA）...",
                    "选择 AI Studio PWA、豆包、Kimi 或任意 App",
                    v -> {
                        handled[0] = true;
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                        showInstalledAppPickerDialog(act, onPicked, onCancel);
                    }), UiKit.matchWrap(act, 0));

            listContainer.addView(buildActionRow(
                    act,
                    "🌐 添加自定义 AI 网址...",
                    "填入任意 AI 网页地址与按钮简称",
                    v -> {
                        handled[0] = true;
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                        showCustomAiUrlDialog(act, onPicked, onCancel);
                    }), UiKit.matchWrap(act, 6));
        };
        renderRef[0].run();

        card.addView(sv, UiKit.matchWrap(act, 2));

        LinearLayout footer = new LinearLayout(act);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        Button btnCancel = UiKit.pillButton(act, "取消", UiKit.bgSubtle(act), UiKit.textBody(act), UiKit.border(act));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        footer.addView(btnCancel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 34)));
        card.addView(footer, UiKit.matchWrap(act, 12));

        Dialog dlg = UiKit.createCleanDialog(act, card, true, 0.30f);
        dlg.setOnDismissListener(d -> {
            if (!handled[0] && onCancel != null) {
                onCancel.run();
            }
        });
        dlgRef[0] = dlg;
        dlg.show();
    }

    private static View buildActionRow(Activity act, String title, String sub, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dp(act, 10), UiKit.dp(act, 8), UiKit.dp(act, 10), UiKit.dp(act, 8));
        row.setBackground(UiKit.rounded(act, UiKit.bgSurface(act), 10, UiKit.border(act)));
        row.setOnClickListener(listener);

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(UiKit.text(act, title, 13f, UiKit.textMain(act), true));
        col.addView(UiKit.text(act, sub, 11f, UiKit.textSub(act), false), UiKit.matchWrap(act, 1));
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(UiKit.text(act, "›", 17f, UiKit.textMuted(act), false));
        return row;
    }

    private static void showInstalledAppPickerDialog(
            final Activity act,
            final Consumer<AiTargetStore.Target> onPicked,
            final Runnable onCancel) {
        if (act == null || act.isFinishing() || act.isDestroyed()) {
            if (onCancel != null) onCancel.run();
            return;
        }
        final List<AiTargetStore.InstalledApp> apps = AiTargetStore.listLauncherApps(act);
        if (apps.isEmpty()) {
            Toast.makeText(act, "未获取到已安装应用列表，请改用上方预设或自定义网址", Toast.LENGTH_LONG).show();
            if (onCancel != null) onCancel.run();
            return;
        }

        final boolean[] handled = {false};
        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout card = UiKit.createDialogCard(act, 320);
        card.addView(UiKit.text(act, "📱 选择已安装应用 / PWA", 15f, UiKit.textMain(act), true));

        final EditText etFilter = UiKit.input(act, "搜索应用名，如 AI Studio / Gemini / 千问");
        card.addView(etFilter, UiKit.matchWrap(act, 8));

        ScrollView sv = new ScrollView(act);
        final LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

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
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(UiKit.dp(act, 10), UiKit.dp(act, 8), UiKit.dp(act, 10), UiKit.dp(act, 8));
                row.setBackground(UiKit.rounded(act, UiKit.bgSurface(act), 8, UiKit.border(act)));
                row.addView(UiKit.text(act, app.label, 13.5f, UiKit.textMain(act), true));
                TextView tvPkg = UiKit.text(act, app.packageName, 11f, UiKit.textSub(act), false);
                tvPkg.setSingleLine(true);
                tvPkg.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(tvPkg, UiKit.matchWrap(act, 1));
                row.setOnClickListener(v -> {
                    String shortLbl = app.label.length() > 10 ? app.label.substring(0, 10) : app.label;
                    AiTargetStore.Target chosen = new AiTargetStore.Target(
                            AiTargetStore.ID_CUSTOM_APP, shortLbl, app.packageName, "");
                    handled[0] = true;
                    AiTargetStore.save(act, chosen);
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    if (onPicked != null) onPicked.accept(chosen);
                });
                list.addView(row, UiKit.matchWrap(act, 5));
                if (shown >= 80) break;
            }
            if (shown == 0) {
                TextView empty = UiKit.text(act, "未找到匹配应用", 13f, UiKit.textSub(act), false);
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
        Button btnClose = UiKit.pillButton(act, "取消", UiKit.bgSubtle(act), UiKit.textBody(act), UiKit.border(act));
        btnClose.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        footer.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 32)));
        card.addView(footer, UiKit.matchWrap(act, 10));

        Dialog dlg = UiKit.createCleanDialog(act, card, true, 0.30f);
        dlg.setOnDismissListener(d -> {
            if (!handled[0] && onCancel != null) {
                onCancel.run();
            }
        });
        dlgRef[0] = dlg;
        dlg.show();
    }

    private static void showCustomAiUrlDialog(
            final Activity act,
            final Consumer<AiTargetStore.Target> onPicked,
            final Runnable onCancel) {
        if (act == null || act.isFinishing() || act.isDestroyed()) {
            if (onCancel != null) onCancel.run();
            return;
        }
        final boolean[] handled = {false};
        final Dialog[] dlgRef = new Dialog[1];

        AiTargetStore.Target cur = AiTargetStore.load(act);
        LinearLayout card = UiKit.createDialogCard(act, 320);
        card.addView(UiKit.text(act, "🌐 自定义快捷 AI 网址", 15.5f, UiKit.textMain(act), true));

        card.addView(UiKit.text(act, "按钮简称（如：豆包 / Kimi）", 12.5f, UiKit.textBody(act), true),
                UiKit.matchWrap(act, 10));
        final EditText etLabel = UiKit.input(act, "例如：AI Studio");
        if (AiTargetStore.ID_CUSTOM_URL.equals(cur.id)) {
            etLabel.setText(cur.label);
        }
        card.addView(etLabel, UiKit.matchWrap(act, 4));

        card.addView(UiKit.text(act, "跳转网址 (URL)", 12.5f, UiKit.textBody(act), true),
                UiKit.matchWrap(act, 10));
        final EditText etUrl = UiKit.input(act, "https://...");
        if (AiTargetStore.ID_CUSTOM_URL.equals(cur.id) && !cur.url.isEmpty()) {
            etUrl.setText(cur.url);
        }
        card.addView(etUrl, UiKit.matchWrap(act, 4));

        LinearLayout actions = new LinearLayout(act);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        Button btnCancel = UiKit.pillButton(act, "取消", UiKit.bgSubtle(act), UiKit.textBody(act), UiKit.border(act));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 34));
        cLp.rightMargin = UiKit.dp(act, 8);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(act, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String lbl = etLabel.getText().toString().trim();
            String u = etUrl.getText().toString().trim();
            if (u.isEmpty()) {
                Toast.makeText(act, "请输入跳转网址", Toast.LENGTH_SHORT).show();
                return;
            }
            if (lbl.isEmpty()) lbl = "AI";
            AiTargetStore.Target chosen = new AiTargetStore.Target(
                    AiTargetStore.ID_CUSTOM_URL, lbl, "", u);
            handled[0] = true;
            AiTargetStore.save(act, chosen);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            if (onPicked != null) onPicked.accept(chosen);
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 34)));
        card.addView(actions, UiKit.matchWrap(act, 14));

        Dialog dlg = UiKit.createCleanDialog(act, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlg.setOnDismissListener(d -> {
            if (!handled[0] && onCancel != null) {
                onCancel.run();
            }
        });
        dlgRef[0] = dlg;
        dlg.show();
    }
}

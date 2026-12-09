package com.fenbi.zhipuocr;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** 配置页「健康护脊提醒」可折叠设置区块。 */
public class HealthSettingsUi {
    private final Context ctx;
    private final LinearLayout root;
    private final CheckBox cbEnabled, cbDock, cbAlt;
    private final EditText etFocus, etWarn, etRest, etIdle, etSnoozeMin, etSnoozeMax, etStretch;

    public HealthSettingsUi(final Context ctx) {
        this.ctx = ctx;
        HealthReminder.Config c = HealthReminder.loadConfig(ctx);

        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);

        final TextView toggle = new TextView(ctx);
        toggle.setTextColor(Color.parseColor("#1D4ED8"));
        toggle.setTypeface(null, Typeface.BOLD);
        toggle.setPadding(0, MainActivity.dp(ctx, 12), 0, MainActivity.dp(ctx, 4));
        root.addView(toggle);

        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(c.enabled ? View.VISIBLE : View.GONE);
        root.addView(box);

        final String title = "4. 健康护脊提醒（久坐定时）";
        toggle.setText((c.enabled ? "▼ " : "▶ ") + title);
        toggle.setOnClickListener(v -> {
            boolean show = box.getVisibility() != View.VISIBLE;
            box.setVisibility(show ? View.VISIBLE : View.GONE);
            toggle.setText((show ? "▼ " : "▶ ") + title);
        });

        cbEnabled = check("开启久坐提醒（需无障碍服务 + 悬浮窗权限）", c.enabled, box);
        etFocus = numRow(box, "单轮专注时长（分钟）", c.focusMin);
        etWarn = numRow(box, "临近提醒提前预警（分钟）", c.warnMin);
        etRest = numRow(box, "有效休息时长（分钟）", c.restMin);
        etIdle = numRow(box, "亮屏无操作判定离开（分钟，0=仅以锁屏判定）", c.idleMin);
        etSnoozeMin = numRow(box, "单次推迟时长（分钟）", c.snoozeMin);
        etSnoozeMax = numRow(box, "单轮最多推迟次数（0=禁止推迟）", c.snoozeMax);
        cbDock = check("悬浮球显示已学时长 / 预警变色", c.dockLink, box);
        cbAlt = check("休息后交替推荐「坐姿学习 ↔ 站立学习」", c.postureAlt, box);

        final Button btnPosture = MainActivity.createActionButton(ctx,
                "当前姿势：" + HealthReminder.currentPostureName(ctx) + "（点击切换）", "#E2E8F0", "#334155");
        btnPosture.setTextSize(12.5f);
        btnPosture.setOnClickListener(v -> {
            HealthReminder.togglePosture(ctx);
            btnPosture.setText("当前姿势：" + HealthReminder.currentPostureName(ctx) + "（点击切换）");
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, MainActivity.dp(ctx, 36));
        bp.bottomMargin = MainActivity.dp(ctx, 6);
        box.addView(btnPosture, bp);

        TextView tvStretch = new TextView(ctx);
        tvStretch.setText("自定义拉伸清单（一行一条，可清空）:");
        box.addView(tvStretch);
        etStretch = new EditText(ctx);
        etStretch.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        etStretch.setSingleLine(false);
        etStretch.setMinLines(4);
        etStretch.setGravity(Gravity.TOP | Gravity.START);
        etStretch.setText(c.stretch);
        box.addView(etStretch);
    }

    public View getView() { return root; }

    private CheckBox check(String text, boolean checked, LinearLayout parent) {
        CheckBox cb = new CheckBox(ctx);
        cb.setText(text);
        cb.setChecked(checked);
        parent.addView(cb);
        return cb;
    }

    private EditText numRow(LinearLayout parent, String label, int value) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(13);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        EditText et = new EditText(ctx);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setSingleLine(true);
        et.setGravity(Gravity.CENTER);
        et.setText(String.valueOf(value));
        row.addView(et, new LinearLayout.LayoutParams(MainActivity.dp(ctx, 72), ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(row);
        return et;
    }

    private static int parse(EditText et, int def, int min) {
        try {
            int v = Integer.parseInt(et.getText().toString().trim());
            return Math.max(min, Math.min(v, 1440));
        } catch (Exception e) {
            return def;
        }
    }

    /** 保存并立即生效。 */
    public void save() {
        HealthReminder.Config c = new HealthReminder.Config();
        c.enabled = cbEnabled.isChecked();
        c.focusMin = parse(etFocus, 35, 1);
        c.warnMin = parse(etWarn, 3, 0);
        c.restMin = parse(etRest, 5, 1);
        c.idleMin = parse(etIdle, 10, 0);
        c.snoozeMin = parse(etSnoozeMin, 5, 1);
        c.snoozeMax = parse(etSnoozeMax, 2, 0);
        c.dockLink = cbDock.isChecked();
        c.postureAlt = cbAlt.isChecked();
        c.stretch = etStretch.getText().toString();
        HealthReminder.saveConfig(ctx, c);
        if (c.enabled && !Settings.canDrawOverlays(ctx)) {
            Toast.makeText(ctx, "久坐提醒需要先开启悬浮窗权限", Toast.LENGTH_LONG).show();
        } else if (c.enabled && !ShortcutAccessibilityService.isRunning()) {
            Toast.makeText(ctx, "久坐提醒需要开启无障碍服务才会计时", Toast.LENGTH_LONG).show();
        }
    }
}

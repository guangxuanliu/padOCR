package com.shuatidazi.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** 健康护脊提醒（久坐定时）设置页：数值配置、一键复位、拉伸清单导入导出。 */
public class HealthSettingsActivity extends Activity {
    private static final int REQ_EXPORT = 2001;
    private static final int REQ_IMPORT = 2002;

    private CheckBox cbEnabled, cbDock, cbAlt;
    private EditText etFocus, etWarn, etRest, etIdle, etSnoozeMin, etSnoozeMax, etStretch;
    private Button btnPosture;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        HealthReminder.Config c = HealthReminder.loadConfig(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.BG_PAGE));

        Button btnReset = UiKit.smallButton(this, "↺ 一键复位", "#FEE2E2", "#B91C1C");
        btnReset.setOnClickListener(v -> confirmReset());
        root.addView(UiKit.topBar(this, "🧘 久坐提醒", btnReset));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, pad);
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 卡片 1：开关
        LinearLayout c1 = UiKit.card(this);
        cbEnabled = check("开启久坐提醒（需无障碍服务 + 悬浮窗权限）", c.enabled, c1);
        cbDock = check("悬浮球显示已学时长 / 预警变色", c.dockLink, c1);
        cbAlt = check("休息后交替推荐「坐姿学习 ↔ 站立学习」", c.postureAlt, c1);
        btnPosture = UiKit.button(this, postureText(), "#E2E8F0", "#334155");
        btnPosture.setTextSize(12.5f);
        btnPosture.setOnClickListener(v -> {
            HealthReminder.togglePosture(this);
            btnPosture.setText(postureText());
        });
        LinearLayout.LayoutParams bp = UiKit.matchWrap(this, 8);
        bp.height = UiKit.dp(this, 38);
        c1.addView(btnPosture, bp);
        body.addView(c1, UiKit.matchWrap(this, 0));

        // 卡片 2：时间参数
        LinearLayout c2 = UiKit.card(this);
        c2.addView(UiKit.text(this, "时间参数", 14.5f, UiKit.TEXT_MAIN, true));
        etFocus = numRow(c2, "单轮专注时长（分钟）", c.focusMin);
        etWarn = numRow(c2, "临近提醒提前预警（分钟）", c.warnMin);
        etRest = numRow(c2, "有效休息时长（分钟）", c.restMin);
        etIdle = numRow(c2, "亮屏无操作判定离开（分钟，0=仅以锁屏判定）", c.idleMin);
        etSnoozeMin = numRow(c2, "单次推迟时长（分钟）", c.snoozeMin);
        etSnoozeMax = numRow(c2, "单轮最多推迟次数（0=禁止推迟）", c.snoozeMax);
        body.addView(c2, UiKit.matchWrap(this, 12));

        // 卡片 3：拉伸清单
        LinearLayout c3 = UiKit.card(this);
        c3.addView(UiKit.text(this, "自定义拉伸清单（一行一条）", 14.5f, UiKit.TEXT_MAIN, true));
        etStretch = new EditText(this);
        etStretch.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        etStretch.setSingleLine(false);
        etStretch.setMinLines(5);
        etStretch.setGravity(Gravity.TOP | Gravity.START);
        etStretch.setText(c.stretch);
        c3.addView(etStretch, UiKit.matchWrap(this, 6));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button bImport = UiKit.smallButton(this, "导入", "#DBEAFE", "#1D4ED8");
        Button bExport = UiKit.smallButton(this, "导出", "#DCFCE7", UiKit.GREEN);
        Button bDefault = UiKit.smallButton(this, "恢复默认清单", "#E2E8F0", "#1E293B");
        bImport.setOnClickListener(v -> showImportMenu());
        bExport.setOnClickListener(v -> showExportMenu());
        bDefault.setOnClickListener(v -> etStretch.setText(HealthReminder.DEFAULT_STRETCH));
        row.addView(bImport, rowBtnLp(0));
        row.addView(bExport, rowBtnLp(UiKit.dp(this, 8)));
        row.addView(bDefault, rowBtnLp(UiKit.dp(this, 8)));
        c3.addView(row, UiKit.matchWrap(this, 8));
        body.addView(c3, UiKit.matchWrap(this, 12));

        setContentView(root);
    }

    private LinearLayout.LayoutParams rowBtnLp(int leftMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 36));
        p.leftMargin = leftMargin;
        return p;
    }

    private String postureText() {
        return "当前姿势：" + HealthReminder.currentPostureName(this) + "（点击切换）";
    }

    private CheckBox check(String text, boolean checked, LinearLayout parent) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setChecked(checked);
        parent.addView(cb);
        return cb;
    }

    private EditText numRow(LinearLayout parent, String label, int value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = UiKit.text(this, label, 13, "#334155", false);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setSingleLine(true);
        et.setGravity(Gravity.CENTER);
        et.setText(String.valueOf(value));
        row.addView(et, new LinearLayout.LayoutParams(UiKit.dp(this, 72), ViewGroup.LayoutParams.WRAP_CONTENT));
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

    // ---------------- 复位 ----------------

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("一键复位")
                .setMessage("将所有时间参数与开关恢复为默认值（专注 35 / 预警 3 / 休息 5 / 离开判定 10 / 推迟 5 分钟 × 2 次）。\n拉伸清单与「是否开启」保持不变。")
                .setPositiveButton("复位", (d, w) -> {
                    HealthReminder.Config def = HealthReminder.defaultConfig();
                    etFocus.setText(String.valueOf(def.focusMin));
                    etWarn.setText(String.valueOf(def.warnMin));
                    etRest.setText(String.valueOf(def.restMin));
                    etIdle.setText(String.valueOf(def.idleMin));
                    etSnoozeMin.setText(String.valueOf(def.snoozeMin));
                    etSnoozeMax.setText(String.valueOf(def.snoozeMax));
                    cbDock.setChecked(def.dockLink);
                    cbAlt.setChecked(def.postureAlt);
                    Toast.makeText(this, "✅ 已复位为默认值", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 拉伸清单导入导出（统一 JSON，导入兼容纯文本） ----------------

    private List<String> currentStretchLines() {
        List<String> list = new ArrayList<>();
        for (String line : etStretch.getText().toString().split("\n")) {
            String s = line.trim();
            if (!s.isEmpty()) list.add(s);
        }
        return list;
    }

    private String exportStretchJson(List<String> lines) {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            JSONArray arr = new JSONArray();
            for (String s : lines) arr.put(s);
            root.put("stretch", arr);
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    private List<String> parseImportedStretch(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return out;
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                JSONArray arr = trimmed.startsWith("[")
                        ? new JSONArray(trimmed)
                        : new JSONObject(trimmed).optJSONArray("stretch");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String s = arr.optString(i, "").trim();
                        if (!s.isEmpty()) out.add(s);
                    }
                    return out;
                }
            } catch (Exception ignored) {
            }
        }
        for (String line : trimmed.split("\n")) {
            String s = line.trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append("\n");
            sb.append(lines.get(i));
        }
        return sb.toString();
    }

    private void showExportMenu() {
        List<String> lines = currentStretchLines();
        if (lines.isEmpty()) {
            Toast.makeText(this, "当前清单为空，无可导出内容", Toast.LENGTH_SHORT).show();
            return;
        }
        UiKit.showExportMenu(
                this,
                "导出拉伸清单 (" + lines.size() + " 条)",
                "刷题搭子_拉伸清单.json",
                exportStretchJson(lines),
                "✅ 已复制拉伸清单 JSON 到剪贴板",
                REQ_EXPORT);
    }

    private void showImportMenu() {
        UiKit.showImportMenu(
                this,
                "导入拉伸清单",
                REQ_IMPORT,
                "粘贴导出的拉伸清单 JSON（或一行一条的纯文本）...",
                false,
                this::applyImportedText);
    }

    private void applyImportedText(final String raw) {
        final List<String> imported = parseImportedStretch(raw);
        if (imported.isEmpty()) {
            Toast.makeText(this, "未解析到有效拉伸动作", Toast.LENGTH_SHORT).show();
            return;
        }
        UiKit.showImportConfirm(
                this,
                "确认导入 " + imported.size() + " 条拉伸动作",
                "解析到 " + imported.size() + " 条拉伸动作。",
                "清空现有清单后替换为导入内容",
                "保留现有清单并去重追加",
                () -> {
                    etStretch.setText(joinLines(imported));
                    Toast.makeText(this, "✅ 已覆盖导入 " + imported.size() + " 条拉伸动作", Toast.LENGTH_LONG).show();
                },
                () -> {
                    LinkedHashSet<String> merged = new LinkedHashSet<>(currentStretchLines());
                    int before = merged.size();
                    merged.addAll(imported);
                    int added = merged.size() - before;
                    etStretch.setText(joinLines(new ArrayList<>(merged)));
                    Toast.makeText(this, "✅ 已新增 " + added + " 条拉伸动作（共 " + merged.size() + " 条）", Toast.LENGTH_LONG).show();
                });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_EXPORT) {
            try {
                List<String> lines = currentStretchLines();
                UiKit.writeText(this, uri, exportStretchJson(lines));
                Toast.makeText(this, "✅ 已导出 " + lines.size() + " 条拉伸动作到本地文件", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "❌ 导出失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT) {
            try {
                applyImportedText(UiKit.readText(this, uri));
            } catch (Exception e) {
                Toast.makeText(this, "❌ 读取文件失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------------- 保存（离开页面自动生效） ----------------

    @Override
    protected void onPause() {
        super.onPause();
        save();
    }

    private void save() {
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
        HealthReminder.saveConfig(this, c);
        if (isFinishing() && c.enabled) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "久坐提醒需要先开启悬浮窗权限（首页有权限向导）", Toast.LENGTH_LONG).show();
            } else if (!ShortcutAccessibilityService.isRunning()) {
                Toast.makeText(this, "久坐提醒需要开启无障碍服务才会计时（首页有权限向导）", Toast.LENGTH_LONG).show();
            }
        }
    }
}

package com.shuatidazi.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 应用首页：权限向导 + 倒数日概览 + 各功能入口。取代原先塞满所有配置的主对话框。 */
public class HomeActivity extends Activity {
    private LinearLayout permContainer;
    private LinearLayout countdownCard;
    private SharedPreferences sp;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        sp = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.parseColor(UiKit.BG_PAGE));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 16);
        body.setPadding(pad, UiKit.dp(this, 28), pad, pad);
        sv.addView(body);

        // 标题
        body.addView(UiKit.text(this, "刷题搭子", 26, UiKit.TEXT_MAIN, true));
        body.addView(UiKit.text(this,
                "截图提字 · 选项遮挡 · 常用语 · 久坐提醒 · 倒数日    v" + versionName(), 12, UiKit.TEXT_SUB, false),
                UiKit.matchWrap(this, 2));

        // 倒数日概览
        countdownCard = new LinearLayout(this);
        countdownCard.setOrientation(LinearLayout.VERTICAL);
        body.addView(countdownCard, UiKit.matchWrap(this, 16));

        // 权限向导
        permContainer = new LinearLayout(this);
        permContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(permContainer, UiKit.matchWrap(this, 12));

        // 快捷开关
        LinearLayout toggles = UiKit.card(this);
        toggles.addView(UiKit.text(this, "快捷功能", 14.5f, UiKit.TEXT_MAIN, true));
        toggles.addView(switchRow("键盘 Alt + A 全局区域截屏直达软件", MainActivity.KEY_ENABLE_ALT_A, false));
        toggles.addView(switchRow("桌面悬浮常用语球（点击展开，直接插入光标）", MainActivity.KEY_ENABLE_PHRASE_DOCK, true));
        body.addView(toggles, UiKit.matchWrap(this, 12));

        // 功能入口
        LinearLayout menu = UiKit.card(this);
        menu.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
        menu.addView(menuRow("🔍", "文字识别设置", "API Key · 渠道与模型 · 识别行为", OcrSettingsActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("💬", "常用语管理", "编辑 · 排序 · 导入导出", PhraseManagerActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("🧘", "久坐提醒", "定时休息 · 拉伸清单 · 一键复位", HealthSettingsActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("⏳", "倒数日", "考试日期倒计时 · 桌面小部件", CountdownActivity.class));
        body.addView(menu, UiKit.matchWrap(this, 12));

        // 使用提示
        TextView tip = UiKit.text(this,
                "使用方法：在刷题 App 截图后，从系统截图预览点「分享」选择「刷题搭子」；或在外接键盘上按 Alt + A 直接框选题目区域。",
                12, UiKit.TEXT_SUB, false);
        tip.setPadding(UiKit.dp(this, 4), 0, UiKit.dp(this, 4), 0);
        body.addView(tip, UiKit.matchWrap(this, 14));

        setContentView(sv);
        MainActivity.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderCountdown();
        renderPermissions();
        PhraseDockManager.syncWithPreference(getApplicationContext());
    }

    private String versionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Exception ignored) {
        }
        return "2.0";
    }

    // ---------------- 倒数日概览 ----------------

    private void renderCountdown() {
        countdownCard.removeAllViews();
        CountdownStore.Event e = CountdownStore.nextUpcoming(this);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(UiKit.rounded(this, UiKit.BLUE, 16, null));
        int p = UiKit.dp(this, 18);
        card.setPadding(p, p, p, p);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        if (e == null) {
            left.addView(UiKit.text(this, "⏳ 倒数日", 13, "#DBEAFE", false));
            left.addView(UiKit.text(this, "添加你的考试日期", 18, "#FFFFFF", true), UiKit.matchWrap(this, 4));
            card.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(UiKit.text(this, "＋", 30, "#FFFFFF", true));
        } else {
            left.addView(UiKit.text(this, "距离 " + e.name, 14, "#DBEAFE", false));
            left.addView(UiKit.text(this, e.dateText(), 12, "#BFDBFE", false), UiKit.matchWrap(this, 4));
            card.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            int d = e.daysLeft();
            card.addView(UiKit.text(this, d == 0 ? "就是今天" : String.valueOf(d), d == 0 ? 24 : 38, "#FFFFFF", true));
            if (d > 0) {
                TextView unit = UiKit.text(this, " 天", 14, "#DBEAFE", false);
                unit.setPadding(0, UiKit.dp(this, 14), 0, 0);
                card.addView(unit);
            }
        }
        card.setOnClickListener(v -> startActivity(new Intent(this, CountdownActivity.class)));
        countdownCard.addView(card);
    }

    // ---------------- 权限向导 ----------------

    private void renderPermissions() {
        permContainer.removeAllViews();
        final boolean overlayOk = PermissionHelper.isOverlayGranted(this);
        final boolean a11yOk = PermissionHelper.isA11yEnabled(this);

        LinearLayout card = UiKit.card(this);
        if (overlayOk && a11yOk) {
            card.addView(UiKit.text(this, "✅ 权限已全部就绪", 14, UiKit.GREEN, true));
            permContainer.addView(card);
            return;
        }
        card.addView(UiKit.text(this, "🔐 权限设置（" + ((overlayOk ? 1 : 0) + (a11yOk ? 1 : 0)) + "/2）", 14.5f, UiKit.TEXT_MAIN, true));
        card.addView(UiKit.text(this, "完成下面步骤后，核对浮窗、常用语球、Alt+A 截屏与久坐提醒才能正常工作。",
                12, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 2));

        card.addView(permRow("悬浮窗权限", "核对浮窗 / 常用语悬浮球", overlayOk, "去开启",
                v -> PermissionHelper.openOverlaySettings(this)), UiKit.matchWrap(this, 10));
        card.addView(permRow("无障碍服务", "Alt+A 截屏 / 直接插入文字 / 久坐计时", a11yOk,
                PermissionHelper.canSelfEnable(this) ? "一键开启" : "开启向导",
                v -> onA11yClick()), UiKit.matchWrap(this, 8));
        permContainer.addView(card);
    }

    private View permRow(String title, String sub, boolean ok, String btnText, View.OnClickListener l) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(UiKit.text(this, (ok ? "✅ " : "⭕ ") + title, 14, UiKit.TEXT_MAIN, true));
        left.addView(UiKit.text(this, sub, 12, UiKit.TEXT_SUB, false));
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!ok) {
            Button b = UiKit.smallButton(this, btnText, UiKit.BLUE, "#FFFFFF");
            b.setOnClickListener(l);
            row.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 36)));
        }
        return row;
    }

    private void onA11yClick() {
        if (PermissionHelper.canSelfEnable(this)) {
            if (PermissionHelper.selfEnableA11y(this)) {
                Toast.makeText(this, "✅ 已开启无障碍服务", Toast.LENGTH_SHORT).show();
                renderPermissions();
            } else {
                showA11yGuide();
            }
        } else {
            showA11yGuide();
        }
    }

    /** 无障碍权限向导：把「受限制的设置」的多步操作按顺序列出，每步一个按钮。 */
    private void showA11yGuide() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 18);
        box.setPadding(pad, UiKit.dp(this, 8), pad, 0);

        boolean restricted = Build.VERSION.SDK_INT >= 33;
        if (restricted) {
            box.addView(UiKit.text(this,
                    "Android 13+ 对手动安装的应用默认限制无障碍，需要先「允许受限制的设置」，请依次操作：",
                    13, "#334155", false));
            addStep(box, "① 先打开无障碍设置，点一下「刷题搭子」（会提示受限，点确定即可）",
                    "打开无障碍设置", v -> PermissionHelper.openAccessibilitySettings(this));
            addStep(box, "② 打开应用信息页，点右上角 ⋮ →「允许受限制的设置」（需验证锁屏密码）",
                    "打开应用信息", v -> PermissionHelper.openAppInfo(this));
            addStep(box, "③ 回到无障碍设置，打开「刷题搭子快捷键」开关并允许",
                    "再次打开无障碍设置", v -> PermissionHelper.openAccessibilitySettings(this));
        } else {
            box.addView(UiKit.text(this, "在无障碍设置中找到「刷题搭子快捷键」并开启即可。", 13, "#334155", false));
            addStep(box, "打开无障碍设置", "前往开启", v -> PermissionHelper.openAccessibilitySettings(this));
        }

        TextView adb = UiKit.text(this,
                "\n💡 一劳永逸：用电脑执行一次下面的命令（USB 调试），之后点「一键开启」即可，无需再进系统设置：\n"
                        + PermissionHelper.adbGrantCommand(this),
                11.5f, UiKit.TEXT_SUB, false);
        adb.setTextIsSelectable(true);
        box.addView(adb);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("♿ 开启无障碍服务")
                .setView(scroll)
                .setPositiveButton("复制 ADB 命令", (d, w) ->
                        MainActivity.copyText(this, PermissionHelper.adbGrantCommand(this), "✅ 已复制 ADB 命令"))
                .setNegativeButton("关闭", null)
                .show();
    }

    private void addStep(LinearLayout box, String desc, String btnText, View.OnClickListener l) {
        box.addView(UiKit.text(this, desc, 13, UiKit.TEXT_MAIN, true), UiKit.matchWrap(this, 12));
        Button b = UiKit.button(this, btnText, "#DBEAFE", "#1D4ED8");
        b.setTextSize(13);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = UiKit.matchWrap(this, 6);
        lp.height = UiKit.dp(this, 38);
        box.addView(b, lp);
    }

    // ---------------- 通用行 ----------------

    private View switchRow(String text, final String key, final boolean needsOverlay) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextSize(13.5f);
        cb.setChecked(sp.getBoolean(key, true));
        cb.setOnCheckedChangeListener((b, checked) -> {
            sp.edit().putBoolean(key, checked).apply();
            if (needsOverlay) {
                PhraseDockManager.syncWithPreference(getApplicationContext());
                if (checked && !PermissionHelper.isOverlayGranted(this)) {
                    Toast.makeText(this, "请先开启悬浮窗权限以显示常用语球", Toast.LENGTH_LONG).show();
                }
            }
        });
        return cb;
    }

    private View menuRow(String icon, String title, String sub, final Class<?> target) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int p = UiKit.dp(this, 12);
        row.setPadding(p, p, p, p);

        row.addView(UiKit.text(this, icon, 22, UiKit.TEXT_MAIN, false),
                new LinearLayout.LayoutParams(UiKit.dp(this, 40), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.addView(UiKit.text(this, title, 15.5f, UiKit.TEXT_MAIN, true));
        mid.addView(UiKit.text(this, sub, 12, UiKit.TEXT_SUB, false));
        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.addView(UiKit.text(this, "›", 22, "#94A3B8", false));
        row.setOnClickListener(v -> startActivity(new Intent(this, target)));
        return row;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(Color.parseColor("#F1F5F9"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 2);
        lp.leftMargin = UiKit.dp(this, 52);
        v.setLayoutParams(lp);
        return v;
    }
}

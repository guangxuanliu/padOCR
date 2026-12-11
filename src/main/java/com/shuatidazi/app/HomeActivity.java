package com.shuatidazi.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 应用首页：备考仪表盘（倒数日 + 今日专注）+ 权限向导 + 快捷开关 + 各功能入口。 */
public class HomeActivity extends Activity {
    private LinearLayout dashboardContainer;
    private LinearLayout permContainer;
    private SharedPreferences sp;
    private CheckBox cbAltA;
    private CheckBox cbAltQ;
    private CheckBox cbPhraseDock;
    private boolean syncingUi = false;
    private boolean autoReboundTried = false;
    private int a11yPollCount = 0;
    private final Runnable a11yRefreshTask = () -> {
        if (!isFinishing() && !isDestroyed()) {
            renderPermissions();
        }
    };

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

        // 标题 + 快捷截屏入口
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(UiKit.text(this, "刷题搭子", 26, UiKit.TEXT_MAIN, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button btnQuickShot = UiKit.smallButton(this, "📸 截屏", "#DBEAFE", "#1D4ED8");
        btnQuickShot.setOnClickListener(v -> ShortcutAccessibilityService.triggerAreaScreenshotFromUi(this));
        titleRow.addView(btnQuickShot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        Button btnTile = UiKit.smallButton(this, "＋磁贴", "#F1F5F9", "#334155");
        btnTile.setOnClickListener(v -> ScreenshotTileService.requestAddTile(this));
        LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        tileLp.leftMargin = UiKit.dp(this, 6);
        titleRow.addView(btnTile, tileLp);
        body.addView(titleRow, UiKit.matchWrap(this, 0));

        // 备考仪表盘（主考试倒数日 + 今日专注概览）
        dashboardContainer = new LinearLayout(this);
        dashboardContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(dashboardContainer, UiKit.matchWrap(this, 12));

        // 权限向导
        permContainer = new LinearLayout(this);
        permContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(permContainer, UiKit.matchWrap(this, 12));

        // 快捷开关
        LinearLayout toggles = UiKit.card(this);
        toggles.addView(UiKit.text(this, "快捷功能", 14.5f, UiKit.TEXT_MAIN, true));
        cbAltA = switchRow("键盘 Alt + A 全局区域截屏直达软件", MainActivity.KEY_ENABLE_ALT_A, false);
        cbAltQ = switchRow("键盘 Alt + Q 唤出常用语 · 数字键 1–9 插入", MainActivity.KEY_ENABLE_ALT_Q, false);
        cbPhraseDock = switchRow("桌面悬浮常用语球（点击展开，直接插入光标）", MainActivity.KEY_ENABLE_PHRASE_DOCK, true);
        toggles.addView(cbAltA);
        toggles.addView(cbAltQ);
        toggles.addView(cbPhraseDock);
        body.addView(toggles, UiKit.matchWrap(this, 12));

        // 功能入口
        LinearLayout menu = UiKit.card(this);
        menu.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
        menu.addView(menuRow("🔍", "文字识别设置", "API Key · 渠道与模型 · 识别行为", OcrSettingsActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("💬", "常用语管理", "编辑 · 排序 · 自动本地持久化", PhraseManagerActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("🧘", "久坐提醒", "专注热力图 · 场景预设 · 护眼提醒", HealthSettingsActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("⏳", "倒数日", "考试日期倒计时 · 桌面小部件", CountdownActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("📖", "生词速记本", "遮挡自测 · 原生朗读 · 导出 CSV / TXT / Markdown", VocabActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("ℹ️", "关于", "版本信息 · 功能简介 · 使用方法", AboutActivity.class));
        body.addView(menu, UiKit.matchWrap(this, 12));

        setContentView(sv);
        MainActivity.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        a11yPollCount = 0;
        if (LocalDataStore.syncOnStartup(this)) {
            refreshToggleStates();
            Toast.makeText(this, "✅ 已从本地持久化文件自动恢复数据", Toast.LENGTH_LONG).show();
        }
        renderDashboard();
        renderPermissions();
        PhraseDockManager.syncWithPreference(getApplicationContext());
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (permContainer != null) permContainer.removeCallbacks(a11yRefreshTask);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PermissionHelper.REQ_LEGACY_STORAGE) {
            if (LocalDataStore.syncOnStartup(this)) {
                refreshToggleStates();
                Toast.makeText(this, "✅ 已从本地持久化文件自动恢复数据", Toast.LENGTH_LONG).show();
            }
            renderPermissions();
        }
    }

    private void refreshToggleStates() {
        syncingUi = true;
        if (cbAltA != null) cbAltA.setChecked(sp.getBoolean(MainActivity.KEY_ENABLE_ALT_A, true));
        if (cbAltQ != null) cbAltQ.setChecked(sp.getBoolean(MainActivity.KEY_ENABLE_ALT_Q, true));
        if (cbPhraseDock != null) cbPhraseDock.setChecked(sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true));
        syncingUi = false;
    }

    // ---------------- 备考仪表盘 ----------------

    private void renderDashboard() {
        if (dashboardContainer == null) return;
        dashboardContainer.removeAllViews();

        LinearLayout card = UiKit.card(this);

        // 1. 主考试倒数日区
        CountdownStore.Event nextExam = CountdownStore.featured(this);
        LinearLayout examRow = new LinearLayout(this);
        examRow.setOrientation(LinearLayout.HORIZONTAL);
        examRow.setGravity(Gravity.CENTER_VERTICAL);
        examRow.setOnClickListener(v -> startActivity(new Intent(this, CountdownActivity.class)));

        if (nextExam != null) {
            int days = nextExam.daysLeft();
            String accent = days <= 7 ? "#DC2626" : (days <= 30 ? "#EA580C" : UiKit.BLUE);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            boolean starred = CountdownStore.isStarred(this, nextExam.id);
            left.addView(UiKit.text(this, (starred ? "⭐ " : "🎯 ") + nextExam.name, 16, UiKit.TEXT_MAIN, true));
            left.addView(UiKit.text(this, nextExam.dateWithWeekday() + " · 点击管理倒数日",
                    12, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 2));
            left.addView(UiKit.text(this, nextExam.preparationProgressLabel(),
                    11.5f, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 4));
            ProgressBar prepProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            prepProgress.setMax(100);
            prepProgress.setProgress(nextExam.preparationProgressPercent());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                prepProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.parseColor(UiKit.BLUE)));
            }
            LinearLayout.LayoutParams prepLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 4));
            prepLp.topMargin = UiKit.dp(this, 4);
            left.addView(prepProgress, prepLp);
            CountdownStore.Event nearest = CountdownStore.nextUpcoming(this);
            if (nearest != null && nearest.id != nextExam.id) {
                left.addView(UiKit.text(this,
                        "近期节点：" + nearest.name + " " + CountdownStore.daysLabel(nearest),
                        11.5f, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 3));
            }
            examRow.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout right = new LinearLayout(this);
            right.setOrientation(LinearLayout.HORIZONTAL);
            right.setGravity(Gravity.BOTTOM);
            right.addView(UiKit.text(this, days == 0 ? "今天" : String.valueOf(days), 28, accent, true));
            if (days > 0) {
                TextView unit = UiKit.text(this, " 天", 13, accent, true);
                unit.setPadding(0, 0, 0, UiKit.dp(this, 3));
                right.addView(unit);
            }
            examRow.addView(right);
        } else {
            examRow.addView(UiKit.text(this, "🎯 添加目标考试倒数日，让备考更有节奏", 14, UiKit.TEXT_MAIN, true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            examRow.addView(UiKit.text(this, "去添加 ›", 13, UiKit.BLUE, true));
        }
        card.addView(examRow);

        // 分隔线
        View sep = new View(this);
        sep.setBackgroundColor(Color.parseColor("#F1F5F9"));
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 2);
        sepLp.topMargin = UiKit.dp(this, 10);
        sepLp.bottomMargin = UiKit.dp(this, 10);
        card.addView(sep, sepLp);

        // 2. 今日专注概览 + 模考免打扰快捷切换
        long todayMs = HealthReminder.getTodayFocusMs(this);
        int todayRounds = HealthReminder.getTodayRounds(this);
        boolean hrOn = HealthReminder.isEnabled(this);
        boolean dndOn = HealthReminder.isDndActive();

        LinearLayout focusRow = new LinearLayout(this);
        focusRow.setOrientation(LinearLayout.HORIZONTAL);
        focusRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout focusInfo = new LinearLayout(this);
        focusInfo.setOrientation(LinearLayout.VERTICAL);
        focusInfo.setOnClickListener(v -> startActivity(new Intent(this, HealthSettingsActivity.class)));

        String focusTitle = "⏱ 今日专注 " + HealthReminder.formatDurationShort(todayMs);
        if (todayRounds > 0) focusTitle += " · " + todayRounds + " 轮";
        focusInfo.addView(UiKit.text(this, focusTitle, 13.5f, UiKit.TEXT_MAIN, true));
        int goalMin = HealthReminder.getDailyGoalMinutes(this);
        int goalPercent = goalMin > 0
                ? (int) Math.min(100L, todayMs * 100L / (goalMin * 60000L)) : 0;
        focusInfo.addView(UiKit.text(this,
                "每日目标 " + goalPercent + "% · " + HealthReminder.formatDurationShort(goalMin * 60000L),
                11f, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 2));
        ProgressBar goalProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        goalProgress.setMax(100);
        goalProgress.setProgress(goalPercent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            goalProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.parseColor(UiKit.GREEN)));
        }
        LinearLayout.LayoutParams goalLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 4));
        goalLp.topMargin = UiKit.dp(this, 4);
        focusInfo.addView(goalProgress, goalLp);

        String subText;
        if (!hrOn) {
            subText = "久坐护脊提醒未开启 · 点击前往设置";
        } else if (dndOn) {
            long leftMin = Math.max(1L, (HealthReminder.getDndRemainingMs() + 59999L) / 60000L);
            subText = "🔕 " + HealthReminder.getDndLabel() + "中（剩余 " + leftMin + " 分钟）";
        } else {
            subText = "🧘 久坐护脊计时运行中 · 点击查看统计与设置";
        }
        focusInfo.addView(UiKit.text(this, subText, 12, dndOn ? "#EA580C" : UiKit.TEXT_SUB, false),
                UiKit.matchWrap(this, 2));
        focusRow.addView(focusInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (hrOn) {
            Button btnDnd = UiKit.smallButton(
                    this,
                    dndOn ? "🔔 恢复" : "🔕 模考预设",
                    dndOn ? "#DCFCE7" : "#F1F5F9",
                    dndOn ? "#15803D" : "#334155");
            btnDnd.setOnClickListener(v -> {
                if (HealthReminder.isDndActive()) {
                    HealthReminder.cancelDnd();
                    renderDashboard();
                } else {
                    showExamPresetDialog();
                }
            });
            focusRow.addView(btnDnd, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        }

        card.addView(focusRow);
        dashboardContainer.addView(card);
    }

    private void showExamPresetDialog() {
        HealthReminder.ExamDndPreset[] presets = HealthReminder.EXAM_DND_PRESETS;
        String[] items = new String[presets.length];
        for (int i = 0; i < presets.length; i++) {
            items[i] = presets[i].name + "（" + presets[i].minutes + " 分钟免打扰）";
        }
        new AlertDialog.Builder(this)
                .setTitle("🔕 选择模考免打扰场景")
                .setItems(items, (d, which) -> {
                    HealthReminder.ExamDndPreset p = presets[which];
                    HealthReminder.startDnd(p.minutes, p.name);
                    renderDashboard();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 权限向导 ----------------

    private void renderPermissions() {
        permContainer.removeCallbacks(a11yRefreshTask);
        permContainer.removeAllViews();
        final boolean overlayOk = PermissionHelper.isOverlayGranted(this);
        final boolean a11yRunning = ShortcutAccessibilityService.isRunning();
        final boolean a11ySettingOn = PermissionHelper.isA11yEnabled(this);
        final boolean storageOk = PermissionHelper.isStorageGranted(this);

        LinearLayout card = UiKit.card(this);
        if (overlayOk && a11yRunning && storageOk) {
            card.addView(UiKit.text(this, "✅ 权限已全部就绪", 14, UiKit.GREEN, true));
            card.addView(UiKit.text(this,
                    "💾 本地持久化已开启（" + LocalDataStore.getDisplayPath() + "），卸载重装后自动恢复",
                    11.5f, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 3));
            permContainer.addView(card);
            return;
        }
        int readyCount = (overlayOk ? 1 : 0) + (a11yRunning ? 1 : 0) + (storageOk ? 1 : 0);
        card.addView(UiKit.text(this, "🔐 权限设置（" + readyCount + "/3）", 14.5f, UiKit.TEXT_MAIN, true));
        card.addView(UiKit.text(this, "完成下面步骤后，核对浮窗、常用语球、截屏、久坐提醒与跨卸载数据持久化才能正常工作。",
                12, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 2));

        card.addView(permRow("悬浮窗权限", "核对浮窗 / 常用语悬浮球", overlayOk, "去开启",
                v -> PermissionHelper.openOverlaySettings(this)), UiKit.matchWrap(this, 10));

        if (!a11yRunning && a11ySettingOn) {
            if (!autoReboundTried && PermissionHelper.canSelfEnable(this)) {
                autoReboundTried = true;
                PermissionHelper.restartA11yService(this);
            }
            // 覆盖安装后系统列表仍为“已开启”，但系统可能延迟几秒或需重开才会重新绑定服务
            card.addView(permRow(
                    "无障碍服务（等待系统重连）",
                    PermissionHelper.canSelfEnable(this)
                            ? "正在自动重连无障碍服务，请稍候..."
                            : "覆盖安装后请先关闭再重开无障碍开关（授权 ADB 后可自动重连）",
                    false,
                    PermissionHelper.canSelfEnable(this) ? "一键重连" : "去重开",
                    v -> onA11yReconnectClick()), UiKit.matchWrap(this, 8));
            if (a11yPollCount < 8) {
                a11yPollCount++;
                permContainer.postDelayed(a11yRefreshTask, 1200);
            }
        } else {
            card.addView(permRow("无障碍服务", "Alt+A 截屏 / 直接插入文字 / 久坐计时", a11yRunning,
                    PermissionHelper.canSelfEnable(this) ? "一键开启" : "开启向导",
                    v -> onA11yClick()), UiKit.matchWrap(this, 8));
        }
        card.addView(permRow("本地数据持久化", "卸载重装自动恢复配置、常用语与倒数日", storageOk, "去开启",
                v -> PermissionHelper.requestStoragePermission(this)), UiKit.matchWrap(this, 8));
        permContainer.addView(card);
    }

    private void onA11yReconnectClick() {
        if (PermissionHelper.canSelfEnable(this) && PermissionHelper.restartA11yService(this)) {
            Toast.makeText(this, "⏳ 正在重新连接无障碍服务...", Toast.LENGTH_SHORT).show();
            a11yPollCount = 0;
            permContainer.postDelayed(a11yRefreshTask, 600);
        } else {
            Toast.makeText(this, "请在无障碍设置中关闭再重新开启「刷题搭子快捷键」", Toast.LENGTH_LONG).show();
            PermissionHelper.openAccessibilitySettings(this);
        }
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

    private CheckBox switchRow(String text, final String key, final boolean needsOverlay) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextSize(13.5f);
        cb.setChecked(sp.getBoolean(key, true));
        cb.setOnCheckedChangeListener((b, checked) -> {
            if (syncingUi) return;
            sp.edit().putBoolean(key, checked).apply();
            LocalDataStore.saveAsync(this);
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

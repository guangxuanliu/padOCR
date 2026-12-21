package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.review.EbbinghausCalendar;

import java.util.List;
import java.util.TreeMap;

/** 应用首页：备考仪表盘（星标主目标 + 备考进度 + 今日专注与目标进度）+ 权限向导 + 现代开关 + 双栏平板适配。 */
public class HomeActivity extends Activity {
    private LinearLayout dashboardContainer;
    private LinearLayout permContainer;
    private SharedPreferences sp;
    private Switch swAltA;
    private Switch swPhraseDock;
    private Switch swHideRecents;
    private TextView tvVocabMenuSub;
    private TextView tvReviewMenuSub;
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
        UiKit.applySystemBars(this);
        sp = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);

        boolean twoCol = UiKit.isTabletLandscape(this);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 16);
        body.setPadding(pad, UiKit.dp(this, 22), pad, UiKit.dp(this, 24));

        // 标题 + 快捷键速查 + 快捷截屏入口
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(UiKit.text(this, "刷题搭子", 26, UiKit.textMain(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnShortcuts = UiKit.pillButton(this, "⌨️ 快捷键", UiKit.bgCard(this), UiKit.textBody(this), UiKit.border(this));
        btnShortcuts.setOnClickListener(v -> AboutActivity.showShortcutsDialog(this));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        scLp.rightMargin = UiKit.dp(this, 8);
        titleRow.addView(btnShortcuts, scLp);

        Button btnQuickShot = UiKit.pillButton(this, "📸 区域截屏", UiKit.bluePillBg(this), UiKit.bluePillText(this), UiKit.blueSoftStroke(this));
        btnQuickShot.setOnClickListener(v -> ShortcutAccessibilityService.triggerAreaScreenshotFromUi(this));
        titleRow.addView(btnQuickShot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        body.addView(titleRow, UiKit.matchWrap(this, 0));

        // 备考仪表盘容器
        dashboardContainer = new LinearLayout(this);
        dashboardContainer.setOrientation(LinearLayout.VERTICAL);

        // 权限向导容器
        permContainer = new LinearLayout(this);
        permContainer.setOrientation(LinearLayout.VERTICAL);

        // 快捷开关卡片（统一使用现代 UiKit.toggle）
        LinearLayout toggles = UiKit.card(this);
        toggles.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 6));
        toggles.addView(UiKit.text(this, "快捷功能", 14.5f, UiKit.textMain(this), true));
        swAltA = UiKit.addSwitchRow(this, toggles, "键盘快捷键（截屏 · 常用语 · 纯文本粘贴）",
                "Alt+A 截屏 · Alt+Q 常用语 · Ctrl+Shift+V 纯文本粘贴 · Alt+C 净化剪贴板",
                sp.getBoolean(MainActivity.KEY_ENABLE_ALT_A, true),
                checked -> onSwitchChanged(MainActivity.KEY_ENABLE_ALT_A, checked, false));
        toggles.addView(UiKit.hairline(this, 0));
        swPhraseDock = UiKit.addSwitchRow(this, toggles, "桌面悬浮常用语球",
                "单击展开 · 双击/长按区域截屏 · 闲置自动贴边半隐",
                sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true),
                checked -> onSwitchChanged(MainActivity.KEY_ENABLE_PHRASE_DOCK, checked, true));
        toggles.addView(UiKit.hairline(this, 0));
        swHideRecents = UiKit.addSwitchRow(this, toggles, "后台多任务隐藏卡片",
                "从最近任务列表隐藏，清理后台时不易误杀无障碍与悬浮球",
                sp.getBoolean(MainActivity.KEY_HIDE_FROM_RECENTS, true),
                checked -> onHideRecentsChanged(checked));

        // 功能入口卡片
        LinearLayout menu = UiKit.card(this);
        menu.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
        menu.addView(menuRow("🔍", "文字识别设置", "API Key 测速 · 快捷 AI 目标 · 译/释角色", OcrSettingsActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("✨", "AI 速问", "多轮问答 · 翻译润色 · 实测模型连通性", AiChatActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("💬", "常用语管理", "编辑 · 排序 · Alt+Q 键盘快捷唤出", PhraseManagerActivity.class));
        menu.addView(divider());
        View vocabRow = menuRow("📖", "生词速记本", "英语发音 · 遮挡自测 · 导出 CSV/Markdown", VocabActivity.class);
        tvVocabMenuSub = (TextView) vocabRow.getTag();
        menu.addView(vocabRow);
        menu.addView(divider());
        menu.addView(menuRow("🧘", "久坐提醒与掐表", "专注热力图 · 模块掐表预设 · 考场倒计时", HealthSettingsActivity.class));
        menu.addView(divider());
        menu.addView(menuRow("⏳", "倒数日", "星标主目标 · 备考进度 · 桌面小部件", CountdownActivity.class));
        menu.addView(divider());
        View reviewRow = menuRow("📅", "艾宾浩斯复习", "今日回看日期 · 可选模块备忘 · 桌面小部件", ReviewCalendarActivity.class);
        tvReviewMenuSub = (TextView) reviewRow.getTag();
        menu.addView(reviewRow);
        menu.addView(divider());
        menu.addView(menuRow("ℹ️", "关于与快捷键", "快捷键速查 · 手势说明 · 版本信息", AboutActivity.class));

        if (twoCol) {
            // 平板横屏双栏清爽排版
            LinearLayout columns = new LinearLayout(this);
            columns.setOrientation(LinearLayout.HORIZONTAL);

            LinearLayout leftCol = new LinearLayout(this);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.addView(dashboardContainer, UiKit.matchWrap(this, 0));
            leftCol.addView(permContainer, UiKit.matchWrap(this, 12));

            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.addView(toggles, UiKit.matchWrap(this, 0));
            rightCol.addView(menu, UiKit.matchWrap(this, 12));

            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.04f);
            lLp.rightMargin = UiKit.dp(this, 14);
            columns.addView(leftCol, lLp);
            columns.addView(rightCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.96f));
            body.addView(columns, UiKit.matchWrap(this, 14));
        } else {
            body.addView(dashboardContainer, UiKit.matchWrap(this, 12));
            body.addView(permContainer, UiKit.matchWrap(this, 12));
            body.addView(toggles, UiKit.matchWrap(this, 12));
            body.addView(menu, UiKit.matchWrap(this, 12));
        }

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body, twoCol ? 980 : 680);
        setContentView(sv);
        MainActivity.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        A11yWatchdog.schedule(this);
        a11yPollCount = 0;
        if (LocalDataStore.syncOnStartup(this)) {
            refreshToggleStates();
            Toast.makeText(this, "✅ 已从本地持久化文件自动恢复数据", Toast.LENGTH_LONG).show();
        }
        UiKit.syncRecentsVisibility(this);
        renderDashboard();
        renderPermissions();
        refreshVocabSummary();
        refreshReviewSummary();
        ReviewWidgetProvider.refreshAll(this);
        ReviewReminderReceiver.reschedule(this);
        PhraseDockManager.syncWithPreference(getApplicationContext());
    }

    private void refreshVocabSummary() {
        if (tvVocabMenuSub == null) return;
        int total = VocabStore.countTotal(this);
        if (total > 0) {
            int learning = VocabStore.countLearning(this);
            tvVocabMenuSub.setText("待复习 " + learning + " 词 · 共 " + total + " 词 · 遮挡自测与导出");
        } else {
            tvVocabMenuSub.setText("英语发音 · 遮挡自测 · 导出 CSV/Markdown");
        }
    }

    private void refreshReviewSummary() {
        if (tvReviewMenuSub == null) return;
        List<EbbinghausCalendar.ReviewDateEntry> entries = ReviewCalendarStore.todayReviewDates(this);
        if (entries.isEmpty()) {
            tvReviewMenuSub.setText("今天是本轮起点 · 明天起按曲线提示回看日期");
            return;
        }
        String line = EbbinghausCalendar.formatSummaryLine(entries, " · ");
        tvReviewMenuSub.setText("今日回看：" + line);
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

    private void onSwitchChanged(String key, boolean checked, boolean needsOverlay) {
        if (syncingUi) return;
        sp.edit().putBoolean(key, checked).apply();
        LocalDataStore.saveAsync(this);
        if (needsOverlay) {
            PhraseDockManager.syncWithPreference(getApplicationContext());
            if (checked && !PermissionHelper.isOverlayGranted(this)) {
                Toast.makeText(this, "请先开启悬浮窗权限以显示常用语球", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void onHideRecentsChanged(boolean checked) {
        if (syncingUi) return;
        sp.edit().putBoolean(MainActivity.KEY_HIDE_FROM_RECENTS, checked).apply();
        UiKit.syncRecentsVisibility(this);
        LocalDataStore.saveAsync(this);
    }

    private void refreshToggleStates() {
        syncingUi = true;
        if (swAltA != null) swAltA.setChecked(sp.getBoolean(MainActivity.KEY_ENABLE_ALT_A, true));
        if (swPhraseDock != null) swPhraseDock.setChecked(sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true));
        if (swHideRecents != null) swHideRecents.setChecked(sp.getBoolean(MainActivity.KEY_HIDE_FROM_RECENTS, true));
        syncingUi = false;
    }

    // ---------------- 备考仪表盘 ----------------

    private void renderDashboard() {
        if (dashboardContainer == null) return;
        dashboardContainer.removeAllViews();

        LinearLayout card = UiKit.card(this);

        // 1. 主考试倒数日区（支持星标主目标 + 备考进度条 + 近期临近节点提示）
        CountdownStore.Event primaryExam = CountdownStore.primaryEvent(this);
        LinearLayout examWrap = new LinearLayout(this);
        examWrap.setOrientation(LinearLayout.VERTICAL);
        examWrap.setOnClickListener(v -> startActivity(new Intent(this, CountdownActivity.class)));

        LinearLayout examRow = new LinearLayout(this);
        examRow.setOrientation(LinearLayout.HORIZONTAL);
        examRow.setGravity(Gravity.CENTER_VERTICAL);

        if (primaryExam != null) {
            int days = primaryExam.daysLeft();
            String accent = days <= 7 ? "#DC2626" : (days <= 30 ? "#EA580C" : UiKit.blueText(this));

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            String prefixIcon = primaryExam.starred ? "⭐ " : "🎯 ";
            left.addView(UiKit.text(this, prefixIcon + primaryExam.name, 16, UiKit.textMain(this), true));
            left.addView(UiKit.text(this, primaryExam.dateWithWeekday() + " · 点击管理倒数日",
                    12, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));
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
            examWrap.addView(examRow);

            // 备考进度条
            int pct = primaryExam.progressPercent();
            if (pct >= 0) {
                LinearLayout progInfo = new LinearLayout(this);
                progInfo.setOrientation(LinearLayout.HORIZONTAL);
                progInfo.addView(UiKit.text(this, "备考进度 " + pct + "% · " + CountdownStore.daysLabel(primaryExam),
                        11.5f, UiKit.textSub(this), false),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                examWrap.addView(progInfo, UiKit.matchWrap(this, 6));

                CountdownActivity.SlimProgressBar bar = new CountdownActivity.SlimProgressBar(
                        this, pct / 100f, Color.parseColor(UiKit.BLUE), Color.parseColor(UiKit.bgSubtle(this)));
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 5));
                bLp.topMargin = UiKit.dp(this, 4);
                examWrap.addView(bar, bLp);
            }

            // 近期临近节点提示（如打印准考证、报名截止等）
            CountdownStore.Event secondary = CountdownStore.nextSecondaryUpcoming(this, primaryExam.id);
            if (secondary != null) {
                TextView tvSubNode = UiKit.text(this,
                        "📌 近期节点：" + secondary.name + " · " + CountdownStore.daysLabel(secondary),
                        11.5f, UiKit.amberText(this), true);
                tvSubNode.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 4), UiKit.dp(this, 8), UiKit.dp(this, 4));
                tvSubNode.setBackground(UiKit.rounded(this, UiKit.amberSoftBg(this), 8, UiKit.amberSoftStroke(this)));
                examWrap.addView(tvSubNode, UiKit.matchWrap(this, 8));
            }
        } else {
            examRow.addView(UiKit.text(this, "🎯 添加目标考试倒数日，让备考更有节奏", 14, UiKit.textMain(this), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            examRow.addView(UiKit.text(this, "去添加 ›", 13, UiKit.blueText(this), true));
            examWrap.addView(examRow);
        }
        card.addView(examWrap);

        // 分隔线
        View sep = UiKit.hairline(this, 0);
        LinearLayout.LayoutParams sepLp = (LinearLayout.LayoutParams) sep.getLayoutParams();
        sepLp.topMargin = UiKit.dp(this, 10);
        sepLp.bottomMargin = UiKit.dp(this, 10);
        card.addView(sep);

        // 2. 今日专注概览 + 每日目标进度条 + 模考免打扰快捷切换
        long todayMs = HealthReminder.getTodayFocusMs(this);
        int todayRounds = HealthReminder.getTodayRounds(this);
        int dailyGoalMin = HealthReminder.getDailyGoalMin(this);
        boolean hrOn = HealthReminder.isEnabled(this);
        boolean dndOn = HealthReminder.isDndActive();
        boolean leisureOn = HealthReminder.isLeisureMode(this);

        LinearLayout focusRow = new LinearLayout(this);
        focusRow.setOrientation(LinearLayout.HORIZONTAL);
        focusRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout focusInfo = new LinearLayout(this);
        focusInfo.setOrientation(LinearLayout.VERTICAL);
        focusInfo.setOnClickListener(v -> startActivity(new Intent(this, HealthSettingsActivity.class)));

        LinearLayout focusTitleLine = new LinearLayout(this);
        focusTitleLine.setOrientation(LinearLayout.HORIZONTAL);
        focusTitleLine.setGravity(Gravity.CENTER_VERTICAL);
        String focusTitle = "⏱ 今日专注 " + HealthReminder.formatDurationShort(todayMs);
        if (todayRounds > 0) focusTitle += " · " + todayRounds + " 轮";
        focusTitleLine.addView(UiKit.text(this, focusTitle, 13.5f, UiKit.textMain(this), true));

        if (dailyGoalMin > 0 && todayMs >= dailyGoalMin * 60000L) {
            TextView badge = UiKit.text(this, "🏆 已达标", 10.5f, UiKit.greenText(this), true);
            badge.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 1), UiKit.dp(this, 6), UiKit.dp(this, 1));
            badge.setBackground(UiKit.rounded(this, UiKit.greenSoftBg(this), 8, null));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.leftMargin = UiKit.dp(this, 6);
            focusTitleLine.addView(badge, bLp);
        }
        focusInfo.addView(focusTitleLine);

        String subText;
        String subColor;
        if (!hrOn) {
            subText = "久坐护脊提醒未开启 · 点击前往设置";
            subColor = UiKit.textSub(this);
        } else if (leisureOn) {
            subText = "🎮 休闲模式中 · 已暂停久坐计时与提醒";
            subColor = UiKit.blueText(this);
        } else if (dndOn) {
            long leftMin = Math.max(1L, (HealthReminder.getDndRemainingMs() + 59999L) / 60000L);
            subText = "🔕 " + HealthReminder.getDndLabel() + "中（剩余 " + leftMin + " 分钟）";
            subColor = "#EA580C";
        } else {
            subText = "🧘 久坐护脊计时运行中 · 点击查看统计与设置";
            subColor = UiKit.textSub(this);
        }
        focusInfo.addView(UiKit.text(this, subText, 12, subColor, false),
                UiKit.matchWrap(this, 2));
        focusRow.addView(focusInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (hrOn) {
            if (leisureOn) {
                Button btnResumeStudy = UiKit.pillButton(
                        this,
                        "📚 恢复学习",
                        UiKit.greenSoftBg(this),
                        UiKit.greenText(this),
                        UiKit.greenSoftStroke(this));
                btnResumeStudy.setOnClickListener(v -> {
                    HealthReminder.exitLeisureMode(this);
                    renderDashboard();
                });
                focusRow.addView(btnResumeStudy, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
            } else if (dndOn) {
                Button btnDnd = UiKit.pillButton(
                        this,
                        "🔔 恢复",
                        UiKit.greenSoftBg(this),
                        UiKit.greenText(this),
                        UiKit.greenSoftStroke(this));
                btnDnd.setOnClickListener(v -> {
                    HealthReminder.cancelDnd();
                    renderDashboard();
                });
                focusRow.addView(btnDnd, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
            } else {
                Button btnLeisure = UiKit.pillButton(
                        this,
                        "🎮 休闲",
                        UiKit.blueSoftBg(this),
                        UiKit.blueText(this),
                        UiKit.blueSoftStroke(this));
                btnLeisure.setOnClickListener(v -> {
                    HealthReminder.startLeisureMode(this);
                    renderDashboard();
                });
                LinearLayout.LayoutParams leLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32));
                leLp.rightMargin = UiKit.dp(this, 6);
                focusRow.addView(btnLeisure, leLp);

                Button btnDnd = UiKit.pillButton(
                        this,
                        "🔕 模考",
                        UiKit.bgSubtle(this),
                        UiKit.textBody(this),
                        UiKit.border(this));
                btnDnd.setOnClickListener(v -> showExamPresetDialog());
                focusRow.addView(btnDnd, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
            }
        }

        card.addView(focusRow);

        // 每日目标极简进度条
        if (dailyGoalMin > 0) {
            float ratio = (float) todayMs / (dailyGoalMin * 60000f);
            int pct = Math.min(100, Math.round(ratio * 100f));
            boolean reached = todayMs >= dailyGoalMin * 60000L;
            TextView tvGoal = UiKit.text(this,
                    "每日目标 " + HealthReminder.formatDurationShort(dailyGoalMin * 60000L) + " · " + pct + "%",
                    11f, reached ? UiKit.greenText(this) : UiKit.textMuted(this), false);
            card.addView(tvGoal, UiKit.matchWrap(this, 7));

            CountdownActivity.SlimProgressBar goalBar = new CountdownActivity.SlimProgressBar(
                    this, ratio,
                    Color.parseColor(reached ? "#16A34A" : UiKit.BLUE),
                    Color.parseColor(UiKit.bgSubtle(this)));
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 5));
            gLp.topMargin = UiKit.dp(this, 4);
            card.addView(goalBar, gLp);
        }

        // 3. 今日艾宾浩斯复习日期紧凑摘要（轻量纯提醒，可开关）
        ReviewCalendarStore.Config revCfg = ReviewCalendarStore.loadConfig(this);
        if (revCfg.showOnHome) {
            View revSep = UiKit.hairline(this, 0);
            LinearLayout.LayoutParams rSepLp = (LinearLayout.LayoutParams) revSep.getLayoutParams();
            rSepLp.topMargin = UiKit.dp(this, 10);
            rSepLp.bottomMargin = UiKit.dp(this, 10);
            card.addView(revSep);

            String todayRevKey = EbbinghausCalendar.todayKey(System.currentTimeMillis(), revCfg.dayCutoffHour);
            List<EbbinghausCalendar.ReviewDateEntry> revEntries = EbbinghausCalendar.computeReviewDates(
                    todayRevKey, revCfg.intervals, revCfg.startDateKey, false);
            TreeMap<String, String> revMemos = ReviewCalendarStore.loadMemos(this);

            LinearLayout revWrap = new LinearLayout(this);
            revWrap.setOrientation(LinearLayout.VERTICAL);
            revWrap.setOnClickListener(v -> startActivity(new Intent(this, ReviewCalendarActivity.class)));

            LinearLayout revHead = new LinearLayout(this);
            revHead.setOrientation(LinearLayout.HORIZONTAL);
            revHead.setGravity(Gravity.CENTER_VERTICAL);
            revHead.addView(UiKit.text(this, "📅 今日艾宾浩斯复习", 13.5f, UiKit.textMain(this), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            revHead.addView(UiKit.text(this, "查看 ›", 12f, UiKit.blueText(this), true));
            revWrap.addView(revHead);

            if (revEntries.isEmpty()) {
                revWrap.addView(UiKit.text(this, "今天是本轮复习第 1 天，明天起将按曲线提示回看日期",
                        12f, UiKit.textSub(this), false), UiKit.matchWrap(this, 4));
            } else {
                TextView tvDates = UiKit.text(this,
                        EbbinghausCalendar.formatSummaryLine(revEntries, "  ·  "),
                        13f, UiKit.bluePillText(this), true);
                tvDates.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 6), UiKit.dp(this, 10), UiKit.dp(this, 6));
                tvDates.setBackground(UiKit.rounded(this, UiKit.blueSoftBg(this), 8, UiKit.blueSoftStroke(this)));
                revWrap.addView(tvDates, UiKit.matchWrap(this, 6));

                String memoHint = ReviewCalendarStore.firstMemoHintForEntries(revMemos, revEntries);
                if (!memoHint.isEmpty()) {
                    TextView tvMemoHint = UiKit.text(this, "📝 " + memoHint, 11.5f, UiKit.textSub(this), false);
                    tvMemoHint.setSingleLine(true);
                    tvMemoHint.setEllipsize(TextUtils.TruncateAt.END);
                    revWrap.addView(tvMemoHint, UiKit.matchWrap(this, 4));
                }
            }
            card.addView(revWrap);
        }

        dashboardContainer.addView(card);
    }

    private void showExamPresetDialog() {
        HealthReminder.ExamDndPreset[] presets = HealthReminder.EXAM_DND_PRESETS;
        String[] items = new String[presets.length + 1];
        String[] subs = new String[presets.length + 1];
        for (int i = 0; i < presets.length; i++) {
            items[i] = presets[i].name + "（" + presets[i].minutes + " 分钟）";
            subs[i] = presets[i].minutes > 15 ? "免打扰计时 · 剩 15 分钟悬浮球轻闪提醒涂卡" : "短时倒计时免打扰";
        }
        items[presets.length] = "+ 自定义考场时长...";
        subs[presets.length] = "自由输入名称与分钟数";

        UiKit.showOptionListDialog(this, "🔕 选择无感考场倒计时", items, subs, which -> {
            if (which == presets.length) {
                HealthSettingsActivity.showCustomExamDialog(this, (name, mins) -> {
                    HealthReminder.startDnd(mins, name);
                    renderDashboard();
                });
            } else {
                HealthReminder.ExamDndPreset p = presets[which];
                HealthReminder.startDnd(p.minutes, p.name);
                renderDashboard();
            }
        });
    }

    // ---------------- 权限向导 ----------------

    private void renderPermissions() {
        permContainer.removeCallbacks(a11yRefreshTask);
        permContainer.removeAllViews();
        final boolean overlayOk = PermissionHelper.isOverlayGranted(this);
        final boolean a11yRunning = ShortcutAccessibilityService.isRunning();
        final boolean a11ySettingOn = PermissionHelper.isA11yEnabled(this);
        final boolean storageOk = PermissionHelper.isStorageGranted(this);
        final boolean batteryOk = A11yWatchdog.isIgnoringBatteryOptimizations(this);

        LinearLayout card = UiKit.card(this);
        if (overlayOk && a11yRunning && storageOk && batteryOk) {
            card.addView(UiKit.text(this, "✅ 权限已全部就绪", 14, UiKit.greenText(this), true));
            card.addView(UiKit.text(this,
                    "💾 本地持久化已开启（" + LocalDataStore.getDisplayPath() + "），卸载重装后自动恢复",
                    11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 3));
            permContainer.addView(card);
            return;
        }
        int readyCount = (overlayOk ? 1 : 0) + (a11yRunning ? 1 : 0) + (storageOk ? 1 : 0) + (batteryOk ? 1 : 0);
        card.addView(UiKit.text(this, "🔐 权限设置（" + readyCount + "/4）", 14.5f, UiKit.textMain(this), true));
        card.addView(UiKit.text(this, "完成下面步骤后，核对浮窗、常用语球、截屏、久坐提醒与跨卸载数据持久化才能正常工作。",
                12, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));

        card.addView(permRow("悬浮窗权限", "核对浮窗 / 常用语悬浮球 / 屏幕贴图", overlayOk, "去开启",
                v -> PermissionHelper.openOverlaySettings(this)), UiKit.matchWrap(this, 10));

        if (!a11yRunning && a11ySettingOn) {
            if (!autoReboundTried && PermissionHelper.canSelfEnable(this)) {
                autoReboundTried = true;
                PermissionHelper.restartA11yService(this);
            }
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
            card.addView(permRow("无障碍服务", "Alt+A/Q 快捷键 / 状态栏磁贴截屏 / 久坐计时", a11yRunning,
                    PermissionHelper.canSelfEnable(this) ? "一键开启" : "开启向导",
                    v -> onA11yClick()), UiKit.matchWrap(this, 8));
        }
        card.addView(permRow("本地数据持久化", "卸载重装自动恢复配置、常用语、生词本与倒数日", storageOk, "去开启",
                v -> PermissionHelper.requestStoragePermission(this)), UiKit.matchWrap(this, 8));
        card.addView(permRow("后台保活（电池优化）", "防止系统在后台杀掉无障碍服务，午休回来截屏失效", batteryOk, "去设置",
                v -> PermissionHelper.requestIgnoreBatteryOptimizations(this)), UiKit.matchWrap(this, 8));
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
        left.addView(UiKit.text(this, (ok ? "✅ " : "⭕ ") + title, 14, UiKit.textMain(this), true));
        left.addView(UiKit.text(this, sub, 12, UiKit.textSub(this), false));
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!ok) {
            Button b = UiKit.pillButton(this, btnText, UiKit.BLUE, "#FFFFFF", null);
            b.setOnClickListener(l);
            row.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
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

    /** 无障碍权限向导（统一使用 UiKit 圆角弹窗）。 */
    private void showA11yGuide() {
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, "♿ 开启无障碍服务", 15.5f, UiKit.textMain(this), true));

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(box);

        boolean restricted = Build.VERSION.SDK_INT >= 33;
        if (restricted) {
            box.addView(UiKit.text(this,
                    "Android 13+ 对手动安装的应用默认限制无障碍，需要先「允许受限制的设置」，请依次操作：",
                    13, UiKit.textBody(this), false), UiKit.matchWrap(this, 8));
            addStep(box, "① 先打开无障碍设置，点一下「刷题搭子」（会提示受限，点确定即可）",
                    "打开无障碍设置", v -> PermissionHelper.openAccessibilitySettings(this));
            addStep(box, "② 打开应用信息页，点右上角 ⋮ →「允许受限制的设置」（需验证锁屏密码）",
                    "打开应用信息", v -> PermissionHelper.openAppInfo(this));
            addStep(box, "③ 回到无障碍设置，打开「刷题搭子快捷键」开关并允许",
                    "再次打开无障碍设置", v -> PermissionHelper.openAccessibilitySettings(this));
        } else {
            box.addView(UiKit.text(this, "在无障碍设置中找到「刷题搭子快捷键」并开启即可。",
                    13, UiKit.textBody(this), false), UiKit.matchWrap(this, 8));
            addStep(box, "打开无障碍设置", "前往开启", v -> PermissionHelper.openAccessibilitySettings(this));
        }

        TextView adb = UiKit.text(this,
                "\n💡 一劳永逸：用电脑执行一次下面的命令（USB 调试），之后点「一键开启」即可：\n"
                        + PermissionHelper.adbGrantCommand(this),
                11.5f, UiKit.textSub(this), false);
        adb.setTextIsSelectable(true);
        box.addView(adb);

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        svLp.weight = 1f;
        card.addView(scroll, svLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnClose = UiKit.pillButton(this, "关闭", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnClose.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnClose, cLp);

        Button btnCopy = UiKit.pillButton(this, "复制 ADB 命令", UiKit.BLUE, "#FFFFFF", null);
        btnCopy.setOnClickListener(v -> {
            MainActivity.copyText(this, PermissionHelper.adbGrantCommand(this), "✅ 已复制 ADB 命令");
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        actions.addView(btnCopy, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void addStep(LinearLayout box, String desc, String btnText, View.OnClickListener l) {
        box.addView(UiKit.text(this, desc, 13, UiKit.textMain(this), true), UiKit.matchWrap(this, 10));
        Button b = UiKit.pillButton(this, btnText, UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        b.setTextSize(13);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = UiKit.matchWrap(this, 6);
        lp.height = UiKit.dp(this, 36);
        box.addView(b, lp);
    }

    private View menuRow(String icon, String title, String sub, final Class<?> target) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int p = UiKit.dp(this, 12);
        row.setPadding(p, p, p, p);

        row.addView(UiKit.text(this, icon, 22, UiKit.textMain(this), false),
                new LinearLayout.LayoutParams(UiKit.dp(this, 40), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.addView(UiKit.text(this, title, 15.5f, UiKit.textMain(this), true));
        TextView tvSub = UiKit.text(this, sub, 12, UiKit.textSub(this), false);
        mid.addView(tvSub);
        row.setTag(tvSub);
        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.addView(UiKit.text(this, "›", 22, UiKit.textMuted(this), false));
        row.setOnClickListener(v -> startActivity(new Intent(this, target)));
        return row;
    }

    private View divider() {
        return UiKit.hairline(this, 52);
    }
}

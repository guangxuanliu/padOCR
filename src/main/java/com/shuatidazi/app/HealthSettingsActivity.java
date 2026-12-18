package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** 健康护脊提醒（久坐定时）设置页：7/30天专注热力图、每日目标、考场倒计时（含自定义与15m涂卡提示）、提示音开关、拉伸清单。 */
public class HealthSettingsActivity extends Activity {
    private Switch swEnabled, swLeisure, swDock, swAlt, swEyeCare, swRestSound, swDimRest;
    private boolean syncingLeisureUi = false;
    private Button btnEndDnd;
    private EditText etFocus, etWarn, etRest, etIdle, etSnoozeMin, etSnoozeMax, etDailyGoal, etStretch;
    private Button btnPosture;

    // 专注统计视图
    private Button btnTab7, btnTab30;
    private TextView tvKpiToday, tvKpiTotalLabel, tvKpiTotal, tvKpiStreak, tvChartDetail;
    private LinearLayout goalProgressWrap;
    private TextView tvGoalSummary;
    private CountdownActivity.SlimProgressBar goalBar;
    private FocusStatsChartView chartView;
    private int statsRangeDays = 7;

    // 模考免打扰状态栏
    private LinearLayout dndActiveBanner;
    private TextView tvDndActive;

    // 模块掐表预设列表容器
    private LinearLayout modulePresetListContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        HealthReminder.Config c = HealthReminder.loadConfig(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnReset = UiKit.pillButton(this, "↺ 复位", UiKit.redSoftBg(this), UiKit.redText(this), UiKit.redSoftStroke(this));
        btnReset.setOnClickListener(v -> confirmReset());
        root.addView(UiKit.topBar(this, "🧘 久坐提醒", btnReset));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, UiKit.dp(this, 24));

        // 卡片 0：7/30 天专注统计 & 热力图 & 每日目标完成度
        body.addView(buildStatsCard(), UiKit.matchWrap(this, 0));

        // 卡片 1：现代开关列表（含休闲模式 + 护眼 20-20-20 + 休息结束提示音）
        LinearLayout c1 = UiKit.card(this);
        c1.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 6), UiKit.dp(this, 14), UiKit.dp(this, 12));
        swEnabled = UiKit.addSwitchRow(this, c1, "开启久坐护脊提醒", "需开启无障碍服务与悬浮窗权限", c.enabled,
                checked -> {
                    save();
                    syncLeisureSwitch();
                    refreshDndBanner();
                });
        c1.addView(UiKit.hairline(this, 0));
        swLeisure = UiKit.addSwitchRow(this, c1, "🎮 休闲 / 娱乐模式（暂停计时）",
                "拿着平板娱乐放松时开启，暂停提醒且不计入今日专注时长",
                HealthReminder.isLeisureMode(this),
                checked -> {
                    if (syncingLeisureUi) return;
                    if (checked) {
                        if (!swEnabled.isChecked()) {
                            syncingLeisureUi = true;
                            swLeisure.setChecked(false);
                            syncingLeisureUi = false;
                            Toast.makeText(this, "久坐提醒尚未开启，当前未在计时", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        HealthReminder.startLeisureMode(this);
                    } else {
                        HealthReminder.exitLeisureMode(this);
                    }
                    refreshDndBanner();
                });
        c1.addView(UiKit.hairline(this, 0));
        swDock = UiKit.addSwitchRow(this, c1, "悬浮球显示时长与预警变色", "底部进度条直观呈现本轮节奏", c.dockLink, null);
        c1.addView(UiKit.hairline(this, 0));
        swEyeCare = UiKit.addSwitchRow(this, c1, "护眼 20-20-20 轻提醒", "每 20 分钟悬浮球温和闪烁 20 秒提醒远眺", c.eyeCare20, null);
        c1.addView(UiKit.hairline(this, 0));
        swRestSound = UiKit.addSwitchRow(this, c1, "休息 / 模考结束轻柔提示音", "离座远眺或考场倒计时结束时轻响与短震动（静音模式不发声）", c.restEndSound,
                checked -> {
                    if (checked) HealthReminder.playGentleChimePreview(this);
                });
        c1.addView(UiKit.hairline(this, 0));
        swDimRest = UiKit.addSwitchRow(this, c1, "休息时自动调暗屏幕", "休息遮罩期间降低本应用窗口亮度以省电，休息结束自动恢复（无需额外权限）", c.dimOnRest, null);
        c1.addView(UiKit.hairline(this, 0));
        swAlt = UiKit.addSwitchRow(this, c1, "交替推荐坐姿与站立学习", "每完成一轮休息后自动切换建议姿势", c.postureAlt, null);

        btnPosture = UiKit.pillButton(this, postureText(), UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnPosture.setTextSize(12.5f);
        btnPosture.setOnClickListener(v -> {
            HealthReminder.togglePosture(this);
            btnPosture.setText(postureText());
        });
        LinearLayout.LayoutParams bp = UiKit.matchWrap(this, 8);
        bp.height = UiKit.dp(this, 36);
        c1.addView(btnPosture, bp);
        body.addView(c1, UiKit.matchWrap(this, 12));

        // 卡片 2：多场景专注预设（日常节奏 + 无感考场倒计时/自定义时长）
        body.addView(buildPresetsCard(), UiKit.matchWrap(this, 12));

        // 卡片 2.5：行测 / 技能模块掐表预设管理（可自定义各模块时长）
        body.addView(buildModuleTimerCard(), UiKit.matchWrap(this, 12));

        // 卡片 3：时间参数与每日专注目标
        LinearLayout c2 = UiKit.card(this);
        c2.addView(UiKit.text(this, "时间参数与每日目标", 14.5f, UiKit.textMain(this), true));
        etDailyGoal = numRow(c2, "每日专注目标时长（分钟，0=不设目标）", c.dailyGoalMin);
        etFocus = numRow(c2, "单轮专注时长（分钟）", c.focusMin);
        etWarn = numRow(c2, "临近提醒提前预警（分钟）", c.warnMin);
        etRest = numRow(c2, "有效休息时长（分钟）", c.restMin);
        etIdle = numRow(c2, "亮屏无操作判定离开（分钟，0=仅锁屏判定）", c.idleMin);
        etSnoozeMin = numRow(c2, "单次推迟时长（分钟）", c.snoozeMin);
        etSnoozeMax = numRow(c2, "单轮最多推迟次数（0=禁止推迟）", c.snoozeMax);
        body.addView(c2, UiKit.matchWrap(this, 12));

        // 卡片 4：拉伸清单
        LinearLayout c3 = UiKit.card(this);
        c3.addView(UiKit.text(this, "自定义拉伸清单（一行一条）", 14.5f, UiKit.textMain(this), true));
        etStretch = UiKit.multilineInput(this, "输入拉伸放松动作清单...", 5);
        etStretch.setText(c.stretch);
        c3.addView(etStretch, UiKit.matchWrap(this, 8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button bDefault = UiKit.pillButton(this, "恢复默认清单", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        bDefault.setOnClickListener(v -> etStretch.setText(HealthReminder.DEFAULT_STRETCH));
        row.addView(bDefault, rowBtnLp(0));
        c3.addView(row, UiKit.matchWrap(this, 8));
        body.addView(c3, UiKit.matchWrap(this, 12));

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        refreshStatsCard();
        refreshDndBanner();
        refreshModulePresetList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncLeisureSwitch();
        refreshStatsCard();
        refreshDndBanner();
        refreshModulePresetList();
    }

    private void syncLeisureSwitch() {
        if (swLeisure == null) return;
        syncingLeisureUi = true;
        swLeisure.setChecked(HealthReminder.isLeisureMode(this));
        syncingLeisureUi = false;
    }

    // ---------------- 7/30 天专注统计卡片 ----------------

    private View buildStatsCard() {
        LinearLayout card = UiKit.card(this);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(UiKit.text(this, "📊 专注统计", 15f, UiKit.textMain(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnTab7 = UiKit.pillButton(this, "近 7 天", UiKit.BLUE, "#FFFFFF", null);
        btnTab7.setOnClickListener(v -> {
            statsRangeDays = 7;
            refreshStatsCard();
        });
        LinearLayout.LayoutParams t7Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28));
        t7Lp.rightMargin = UiKit.dp(this, 6);
        header.addView(btnTab7, t7Lp);

        btnTab30 = UiKit.pillButton(this, "近 30 天", UiKit.bgSubtle(this), UiKit.textSub(this), UiKit.border(this));
        btnTab30.setOnClickListener(v -> {
            statsRangeDays = 30;
            refreshStatsCard();
        });
        header.addView(btnTab30, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28)));
        card.addView(header);

        // KPI 摘要行
        LinearLayout kpiRow = new LinearLayout(this);
        kpiRow.setOrientation(LinearLayout.HORIZONTAL);

        tvKpiToday = addKpiBox(kpiRow, "今日专注", "0分钟", 0);
        LinearLayout totalBox = new LinearLayout(this);
        totalBox.setOrientation(LinearLayout.VERTICAL);
        totalBox.setGravity(Gravity.CENTER);
        totalBox.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 8), UiKit.dp(this, 6), UiKit.dp(this, 8));
        totalBox.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.border(this)));
        tvKpiTotalLabel = UiKit.text(this, "近7天总计", 11f, UiKit.textSub(this), false);
        tvKpiTotalLabel.setGravity(Gravity.CENTER);
        tvKpiTotal = UiKit.text(this, "0分钟", 14.5f, UiKit.blueText(this), true);
        tvKpiTotal.setGravity(Gravity.CENTER);
        totalBox.addView(tvKpiTotalLabel);
        totalBox.addView(tvKpiTotal, UiKit.matchWrap(this, 2));
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tbLp.leftMargin = UiKit.dp(this, 8);
        kpiRow.addView(totalBox, tbLp);

        tvKpiStreak = addKpiBox(kpiRow, "连续打卡", "0 天", 8);
        card.addView(kpiRow, UiKit.matchWrap(this, 10));

        // 每日目标完成度条
        goalProgressWrap = new LinearLayout(this);
        goalProgressWrap.setOrientation(LinearLayout.VERTICAL);
        tvGoalSummary = UiKit.text(this, "", 12f, UiKit.textSub(this), false);
        goalProgressWrap.addView(tvGoalSummary);
        goalBar = new CountdownActivity.SlimProgressBar(this, 0f,
                Color.parseColor(UiKit.BLUE), Color.parseColor(UiKit.bgSubtle(this)));
        LinearLayout.LayoutParams gbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 6));
        gbLp.topMargin = UiKit.dp(this, 5);
        goalProgressWrap.addView(goalBar, gbLp);
        card.addView(goalProgressWrap, UiKit.matchWrap(this, 10));

        // 图表 / 热力图画布
        chartView = new FocusStatsChartView(this, stat -> {
            if (stat != null && tvChartDetail != null) {
                tvChartDetail.setText(formatDayDetail(stat));
            }
        });
        LinearLayout.LayoutParams chartLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 170));
        chartLp.topMargin = UiKit.dp(this, 10);
        card.addView(chartView, chartLp);

        tvChartDetail = UiKit.text(this, "点击柱子或方格查看当日详情", 12f, UiKit.textSub(this), false);
        tvChartDetail.setGravity(Gravity.CENTER);
        card.addView(tvChartDetail, UiKit.matchWrap(this, 6));

        return card;
    }

    private TextView addKpiBox(LinearLayout parent, String label, String val, int leftMarginDp) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 8), UiKit.dp(this, 6), UiKit.dp(this, 8));
        box.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.border(this)));
        TextView tvL = UiKit.text(this, label, 11f, UiKit.textSub(this), false);
        tvL.setGravity(Gravity.CENTER);
        TextView tvV = UiKit.text(this, val, 14.5f, UiKit.textMain(this), true);
        tvV.setGravity(Gravity.CENTER);
        box.addView(tvL);
        box.addView(tvV, UiKit.matchWrap(this, 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (leftMarginDp > 0) lp.leftMargin = UiKit.dp(this, leftMarginDp);
        parent.addView(box, lp);
        return tvV;
    }

    private void refreshStatsCard() {
        if (chartView == null) return;
        boolean is7 = (statsRangeDays == 7);
        btnTab7.setBackground(UiKit.rounded(this, is7 ? UiKit.BLUE : UiKit.bgSubtle(this), 18, is7 ? null : UiKit.border(this)));
        btnTab7.setTextColor(Color.parseColor(is7 ? "#FFFFFF" : UiKit.textSub(this)));
        btnTab30.setBackground(UiKit.rounded(this, !is7 ? UiKit.BLUE : UiKit.bgSubtle(this), 18, !is7 ? null : UiKit.border(this)));
        btnTab30.setTextColor(Color.parseColor(!is7 ? "#FFFFFF" : UiKit.textSub(this)));

        List<HealthReminder.DayStat> stats = HealthReminder.getRecentDayStats(this, statsRangeDays);
        long totalMs = 0L;
        int totalRounds = 0;
        for (HealthReminder.DayStat s : stats) {
            totalMs += s.focusMs;
            totalRounds += s.rounds;
        }
        long todayMs = HealthReminder.getTodayFocusMs(this);
        int streak = HealthReminder.getStreakDays(this);

        tvKpiToday.setText(HealthReminder.formatDurationShort(todayMs));
        tvKpiTotalLabel.setText(is7 ? "近7天总计" : "近30天总计");
        tvKpiTotal.setText(HealthReminder.formatDurationShort(totalMs));
        tvKpiStreak.setText(streak + " 天");

        int goalMin = HealthReminder.getDailyGoalMin(this);
        if (goalMin > 0 && goalProgressWrap != null) {
            goalProgressWrap.setVisibility(View.VISIBLE);
            float ratio = (float) todayMs / (goalMin * 60000f);
            int pct = Math.min(100, Math.round(ratio * 100f));
            boolean reached = todayMs >= goalMin * 60000L;
            tvGoalSummary.setText(reached
                    ? "🏆 今日目标已达成（目标 " + HealthReminder.formatDurationShort(goalMin * 60000L) + " · 100%）"
                    : "🎯 每日目标进度 " + pct + "%（目标 " + HealthReminder.formatDurationShort(goalMin * 60000L) + "）");
            tvGoalSummary.setTextColor(Color.parseColor(reached ? UiKit.greenText(this) : UiKit.textSub(this)));
            goalBar.setProgress(ratio, Color.parseColor(reached ? "#16A34A" : UiKit.BLUE));
        } else if (goalProgressWrap != null) {
            goalProgressWrap.setVisibility(View.GONE);
        }

        ViewGroup.LayoutParams lp = chartView.getLayoutParams();
        lp.height = UiKit.dp(this, is7 ? 164 : 210);
        chartView.setLayoutParams(lp);
        chartView.setData(stats, !is7);

        if (!stats.isEmpty()) {
            HealthReminder.DayStat latest = stats.get(stats.size() - 1);
            String summary = formatDayDetail(latest);
            if (totalRounds > 0) {
                summary += "  ·  区间共 " + totalRounds + " 轮";
            }
            tvChartDetail.setText(summary);
        }
    }

    private String formatDayDetail(HealthReminder.DayStat stat) {
        String shortDate = stat.date.length() >= 10 ? stat.date.substring(5) : stat.date;
        if (stat.focusMs <= 0L && stat.rounds <= 0) {
            return shortDate + "：暂无专注记录";
        }
        String s = shortDate + "：专注 " + HealthReminder.formatDurationShort(stat.focusMs);
        if (stat.rounds > 0) s += " · " + stat.rounds + " 轮";
        return s;
    }

    // ---------------- 多场景专注预设卡片 ----------------

    private View buildPresetsCard() {
        LinearLayout card = UiKit.card(this);
        card.addView(UiKit.text(this, "🎯 多场景专注与考场倒计时", 14.5f, UiKit.textMain(this), true));

        card.addView(UiKit.text(this, "日常节奏（点击一键填入下方参数）", 12f, UiKit.textSub(this), false),
                UiKit.matchWrap(this, 6));
        HorizontalScrollView hsv1 = new HorizontalScrollView(this);
        hsv1.setHorizontalScrollBarEnabled(false);
        LinearLayout focusRow = new LinearLayout(this);
        focusRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < HealthReminder.FOCUS_PRESETS.length; i++) {
            final HealthReminder.FocusPreset p = HealthReminder.FOCUS_PRESETS[i];
            Button b = UiKit.pillButton(this, p.name + " · " + p.desc, UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
            b.setOnClickListener(v -> applyFocusPreset(p));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
            if (i > 0) lp.leftMargin = UiKit.dp(this, 8);
            focusRow.addView(b, lp);
        }
        hsv1.addView(focusRow);
        card.addView(hsv1, UiKit.matchWrap(this, 6));

        card.addView(UiKit.text(this, "无感考场倒计时（免打扰，距结束剩 15 分钟悬浮球轻闪提醒涂卡）", 12f, UiKit.textSub(this), false),
                UiKit.matchWrap(this, 10));
        HorizontalScrollView hsv2 = new HorizontalScrollView(this);
        hsv2.setHorizontalScrollBarEnabled(false);
        LinearLayout examRow = new LinearLayout(this);
        examRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < HealthReminder.EXAM_DND_PRESETS.length; i++) {
            final HealthReminder.ExamDndPreset p = HealthReminder.EXAM_DND_PRESETS[i];
            Button b = UiKit.pillButton(this, "🔕 " + p.name + " " + p.minutes + "m",
                    UiKit.amberSoftBg(this), UiKit.amberText(this), UiKit.amberSoftStroke(this));
            b.setOnClickListener(v -> startExamPreset(p.name, p.minutes));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
            if (i > 0) lp.leftMargin = UiKit.dp(this, 8);
            examRow.addView(b, lp);
        }
        Button btnCustomExam = UiKit.pillButton(this, "+ 自定义时长", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCustomExam.setOnClickListener(v -> showCustomExamDialog(this, (name, mins) -> startExamPreset(name, mins)));
        LinearLayout.LayoutParams ceLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        ceLp.leftMargin = UiKit.dp(this, 8);
        examRow.addView(btnCustomExam, ceLp);

        hsv2.addView(examRow);
        card.addView(hsv2, UiKit.matchWrap(this, 6));

        dndActiveBanner = new LinearLayout(this);
        dndActiveBanner.setOrientation(LinearLayout.HORIZONTAL);
        dndActiveBanner.setGravity(Gravity.CENTER_VERTICAL);
        dndActiveBanner.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
        dndActiveBanner.setBackground(UiKit.rounded(this, UiKit.amberSoftBg(this), 10, UiKit.amberSoftStroke(this)));
        tvDndActive = UiKit.text(this, "", 12.5f, UiKit.amberText(this), true);
        dndActiveBanner.addView(tvDndActive, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnEndDnd = UiKit.pillButton(this, "🔔 结束", UiKit.greenSoftBg(this), UiKit.greenText(this), UiKit.greenSoftStroke(this));
        btnEndDnd.setOnClickListener(v -> {
            if (HealthReminder.isLeisureMode(this)) {
                HealthReminder.exitLeisureMode(this);
                syncLeisureSwitch();
            } else {
                HealthReminder.cancelDnd();
            }
            refreshDndBanner();
        });
        dndActiveBanner.addView(btnEndDnd, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28)));
        dndActiveBanner.setVisibility(View.GONE);
        card.addView(dndActiveBanner, UiKit.matchWrap(this, 8));

        return card;
    }

    // ---------------- 模块掐表预设管理卡片 ----------------

    private View buildModuleTimerCard() {
        LinearLayout card = UiKit.card(this);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(UiKit.text(this, "⏱ 模块掐表器预设", 14.5f, UiKit.textMain(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnResetMod = UiKit.pillButton(this, "默认", UiKit.bgSubtle(this), UiKit.textSub(this), UiKit.border(this));
        btnResetMod.setTextSize(11.5f);
        btnResetMod.setOnClickListener(v -> {
            ModuleTimerManager.savePresets(this, ModuleTimerManager.getDefaultPresets());
            refreshModulePresetList();
            Toast.makeText(this, "已恢复默认模块掐表预设", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams rmLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28));
        rmLp.rightMargin = UiKit.dp(this, 6);
        header.addView(btnResetMod, rmLp);

        Button btnAddMod = UiKit.pillButton(this, "+ 添加模块", UiKit.BLUE, "#FFFFFF", null);
        btnAddMod.setTextSize(11.5f);
        btnAddMod.setOnClickListener(v -> showEditModulePresetDialog(-1));
        header.addView(btnAddMod, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28)));
        card.addView(header);

        card.addView(UiKit.text(this, "悬浮球展开点击「⏱ 掐表」即可启动，支持记录做题数与单题均时（时长填 0 表示正计时秒表）",
                11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 4));

        modulePresetListContainer = new LinearLayout(this);
        modulePresetListContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(modulePresetListContainer, UiKit.matchWrap(this, 8));

        return card;
    }

    private void refreshModulePresetList() {
        if (modulePresetListContainer == null) return;
        modulePresetListContainer.removeAllViews();
        final List<ModuleTimerManager.ModulePreset> list = ModuleTimerManager.loadPresets(this);
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            final ModuleTimerManager.ModulePreset p = list.get(i);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 7), UiKit.dp(this, 8), UiKit.dp(this, 7));
            row.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.border(this)));

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.addView(UiKit.text(this, p.name, 13.5f, UiKit.textMain(this), true));
            info.addView(UiKit.text(this, p.minutes <= 0 ? "正向秒表计时" : ("倒计时 " + p.minutes + " 分钟"),
                    11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 1));
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button btnStart = UiKit.pillButton(this, "▶ 启动", UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
            btnStart.setTextSize(11.5f);
            btnStart.setOnClickListener(v -> ModuleTimerManager.start(this, p.name, p.minutes));
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28));
            sLp.rightMargin = UiKit.dp(this, 6);
            row.addView(btnStart, sLp);

            Button btnEdit = UiKit.pillButton(this, "编辑", UiKit.bgCard(this), UiKit.textBody(this), UiKit.border(this));
            btnEdit.setTextSize(11.5f);
            btnEdit.setOnClickListener(v -> showEditModulePresetDialog(idx));
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28));
            eLp.rightMargin = UiKit.dp(this, 6);
            row.addView(btnEdit, eLp);

            Button btnDel = UiKit.pillButton(this, "删", UiKit.redSoftBg(this), UiKit.redText(this), UiKit.redSoftStroke(this));
            btnDel.setTextSize(11.5f);
            btnDel.setOnClickListener(v -> {
                if (list.size() <= 1) {
                    Toast.makeText(this, "至少保留一个模块预设", Toast.LENGTH_SHORT).show();
                    return;
                }
                list.remove(idx);
                ModuleTimerManager.savePresets(this, list);
                refreshModulePresetList();
            });
            row.addView(btnDel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28)));

            LinearLayout.LayoutParams rLp = UiKit.matchWrap(this, i == 0 ? 0 : 6);
            modulePresetListContainer.addView(row, rLp);
        }
    }

    private void showEditModulePresetDialog(final int editIdx) {
        final List<ModuleTimerManager.ModulePreset> list = ModuleTimerManager.loadPresets(this);
        final ModuleTimerManager.ModulePreset existing = (editIdx >= 0 && editIdx < list.size()) ? list.get(editIdx) : null;

        LinearLayout card = UiKit.createDialogCard(this, 300);
        card.addView(UiKit.text(this, existing == null ? "添加模块掐表预设" : "编辑模块掐表预设", 15.5f, UiKit.textMain(this), true));

        card.addView(UiKit.text(this, "模块名称", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etName = UiKit.input(this, "如：资料分析 / 言语理解 / 医师技能");
        if (existing != null) etName.setText(existing.name);
        card.addView(etName, UiKit.matchWrap(this, 4));

        card.addView(UiKit.text(this, "时长（分钟，填 0 表示正计时秒表）", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etMin = UiKit.input(this, "例如 25");
        etMin.setInputType(InputType.TYPE_CLASS_NUMBER);
        etMin.setText(existing != null ? String.valueOf(existing.minutes) : "25");
        card.addView(etMin, UiKit.matchWrap(this, 4));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String name = etName.getText().toString().trim();
            if (name.isEmpty()) {
                Toast.makeText(this, "请输入模块名称", Toast.LENGTH_SHORT).show();
                return;
            }
            int mins;
            try {
                mins = Integer.parseInt(etMin.getText().toString().trim());
            } catch (Exception e) {
                mins = -1;
            }
            if (mins < 0 || mins > 600) {
                Toast.makeText(this, "时长请输入 0 ~ 600 之间的数字", Toast.LENGTH_SHORT).show();
                return;
            }
            if (existing == null) {
                list.add(new ModuleTimerManager.ModulePreset(name, mins));
            } else {
                existing.name = name;
                existing.minutes = mins;
            }
            ModuleTimerManager.savePresets(this, list);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            refreshModulePresetList();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    public interface CustomExamCallback {
        void onStart(String name, int minutes);
    }

    /** 通用自定义考场倒计时弹窗（HomeActivity 与 HealthSettingsActivity 共用）。 */
    public static void showCustomExamDialog(final Activity act, final CustomExamCallback cb) {
        LinearLayout card = UiKit.createDialogCard(act, 300);
        card.addView(UiKit.text(act, "🔕 自定义考场倒计时", 15.5f, UiKit.textMain(act), true));

        card.addView(UiKit.text(act, "场景名称", 12.5f, UiKit.textBody(act), true), UiKit.matchWrap(act, 10));
        final EditText etName = UiKit.input(act, "如：军队文职 / 四六级 / 医师技能");
        etName.setText("自定义模考");
        card.addView(etName, UiKit.matchWrap(act, 4));

        card.addView(UiKit.text(act, "考试时长（分钟，超过 15 分钟将在剩 15m 时轻闪提醒涂卡）", 12f, UiKit.textBody(act), true), UiKit.matchWrap(act, 10));
        final EditText etMin = UiKit.input(act, "例如 120");
        etMin.setInputType(InputType.TYPE_CLASS_NUMBER);
        etMin.setText("90");
        card.addView(etMin, UiKit.matchWrap(act, 4));

        LinearLayout actions = new LinearLayout(act);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(act, "取消", UiKit.bgSubtle(act), UiKit.textBody(act), UiKit.border(act));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 34));
        cLp.rightMargin = UiKit.dp(act, 8);
        actions.addView(btnCancel, cLp);

        Button btnOk = UiKit.pillButton(act, "开始计时", UiKit.BLUE, "#FFFFFF", null);
        btnOk.setOnClickListener(v -> {
            int mins;
            try {
                mins = Integer.parseInt(etMin.getText().toString().trim());
            } catch (Exception e) {
                mins = 0;
            }
            if (mins < 1 || mins > 600) {
                Toast.makeText(act, "请输入 1 ~ 600 之间的分钟数", Toast.LENGTH_SHORT).show();
                return;
            }
            String label = etName.getText().toString().trim();
            if (label.isEmpty()) label = "自定义模考";
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            if (cb != null) cb.onStart(label, mins);
        });
        actions.addView(btnOk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 34)));
        card.addView(actions, UiKit.matchWrap(act, 14));

        Dialog dlg = UiKit.createCleanDialog(act, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void applyFocusPreset(HealthReminder.FocusPreset p) {
        etFocus.setText(String.valueOf(p.focusMin));
        etWarn.setText(String.valueOf(p.warnMin));
        etRest.setText(String.valueOf(p.restMin));
        etIdle.setText(String.valueOf(p.idleMin));
        etSnoozeMin.setText(String.valueOf(p.snoozeMin));
        etSnoozeMax.setText(String.valueOf(p.snoozeMax));
        save();
        Toast.makeText(this, "✅ 已切换为「" + p.name + "」（" + p.desc + "）", Toast.LENGTH_SHORT).show();
    }

    private void startExamPreset(String name, int minutes) {
        if (!swEnabled.isChecked()) {
            swEnabled.setChecked(true);
            save();
        }
        if (!ShortcutAccessibilityService.isRunning()) {
            Toast.makeText(this, "请先在首页开启无障碍服务，再启用模考倒计时", Toast.LENGTH_LONG).show();
            return;
        }
        HealthReminder.startDnd(minutes, name);
        refreshDndBanner();
    }

    private void refreshDndBanner() {
        if (dndActiveBanner == null || tvDndActive == null) return;
        if (HealthReminder.isLeisureMode(this)) {
            tvDndActive.setText("🎮 休闲模式进行中 · 已暂停久坐计时与提醒");
            tvDndActive.setTextColor(Color.parseColor(UiKit.blueText(this)));
            dndActiveBanner.setBackground(UiKit.rounded(this, UiKit.blueSoftBg(this), 10, UiKit.blueSoftStroke(this)));
            if (btnEndDnd != null) btnEndDnd.setText("📚 恢复学习");
            dndActiveBanner.setVisibility(View.VISIBLE);
        } else if (HealthReminder.isDndActive()) {
            long leftMin = Math.max(1L, (HealthReminder.getDndRemainingMs() + 59999L) / 60000L);
            tvDndActive.setText("🔕 " + HealthReminder.getDndLabel() + "进行中 · 剩余 " + leftMin + " 分钟");
            tvDndActive.setTextColor(Color.parseColor(UiKit.amberText(this)));
            dndActiveBanner.setBackground(UiKit.rounded(this, UiKit.amberSoftBg(this), 10, UiKit.amberSoftStroke(this)));
            if (btnEndDnd != null) btnEndDnd.setText("🔔 结束");
            dndActiveBanner.setVisibility(View.VISIBLE);
        } else {
            dndActiveBanner.setVisibility(View.GONE);
        }
    }

    private LinearLayout.LayoutParams rowBtnLp(int leftMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        p.leftMargin = leftMargin;
        return p;
    }

    private String postureText() {
        return "当前姿势：" + HealthReminder.currentPostureName(this) + "（点击切换）";
    }

    private EditText numRow(LinearLayout parent, String label, int value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, UiKit.dp(this, 7), 0, UiKit.dp(this, 7));
        TextView tv = UiKit.text(this, label, 13f, UiKit.textBody(this), false);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tvLp.rightMargin = UiKit.dp(this, 10);
        row.addView(tv, tvLp);
        EditText et = UiKit.input(this, "");
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setGravity(Gravity.CENTER);
        et.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 7), UiKit.dp(this, 8), UiKit.dp(this, 7));
        et.setText(String.valueOf(value));
        row.addView(et, new LinearLayout.LayoutParams(UiKit.dp(this, 76), ViewGroup.LayoutParams.WRAP_CONTENT));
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

    private void confirmReset() {
        UiKit.showConfirmDialog(
                this,
                "一键复位",
                "将所有时间参数与开关恢复为默认值（专注 35 / 预警 3 / 休息 5 / 离开判定 10 / 推迟 5 分钟 × 2 次 / 每日目标 300 分钟）。\n拉伸清单与「是否开启」保持不变。",
                "复位",
                true,
                () -> {
                    HealthReminder.Config def = HealthReminder.defaultConfig();
                    etDailyGoal.setText(String.valueOf(def.dailyGoalMin));
                    etFocus.setText(String.valueOf(def.focusMin));
                    etWarn.setText(String.valueOf(def.warnMin));
                    etRest.setText(String.valueOf(def.restMin));
                    etIdle.setText(String.valueOf(def.idleMin));
                    etSnoozeMin.setText(String.valueOf(def.snoozeMin));
                    etSnoozeMax.setText(String.valueOf(def.snoozeMax));
                    swDock.setChecked(def.dockLink);
                    swAlt.setChecked(def.postureAlt);
                    swEyeCare.setChecked(def.eyeCare20);
                    swRestSound.setChecked(def.restEndSound);
                    swDimRest.setChecked(def.dimOnRest);
                    save();
                    refreshStatsCard();
                    Toast.makeText(this, "✅ 已复位为默认值", Toast.LENGTH_SHORT).show();
                });
    }

    @Override
    protected void onPause() {
        super.onPause();
        save();
    }

    private void save() {
        if (etDailyGoal == null || etFocus == null || etStretch == null) return;
        HealthReminder.Config c = new HealthReminder.Config();
        c.enabled = swEnabled.isChecked();
        c.dailyGoalMin = parse(etDailyGoal, 300, 0);
        c.focusMin = parse(etFocus, 35, 1);
        c.warnMin = parse(etWarn, 3, 0);
        c.restMin = parse(etRest, 5, 1);
        c.idleMin = parse(etIdle, 10, 0);
        c.snoozeMin = parse(etSnoozeMin, 5, 1);
        c.snoozeMax = parse(etSnoozeMax, 2, 0);
        c.dockLink = swDock.isChecked();
        c.postureAlt = swAlt.isChecked();
        c.eyeCare20 = swEyeCare.isChecked();
        c.restEndSound = swRestSound.isChecked();
        c.dimOnRest = swDimRest.isChecked();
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

    // ---------------- 纯原生 7天柱状图 / 30天热力图（适配深浅色） ----------------

    private interface OnStatSelectedListener {
        void onSelected(HealthReminder.DayStat stat);
    }

    private static final class FocusStatsChartView extends View {
        private static final int[] HEAT_LIGHT = {
                Color.parseColor("#F1F5F9"),
                Color.parseColor("#DBEAFE"),
                Color.parseColor("#93C5FD"),
                Color.parseColor("#3B82F6"),
                Color.parseColor("#1D4ED8")
        };
        private static final int[] HEAT_DARK = {
                Color.parseColor("#1E293B"),
                Color.parseColor("#1E3A5F"),
                Color.parseColor("#1D4ED8"),
                Color.parseColor("#3B82F6"),
                Color.parseColor("#60A5FA")
        };

        private final OnStatSelectedListener listener;
        private final boolean dark;
        private List<HealthReminder.DayStat> data = new ArrayList<>();
        private boolean heatmapMode = false;
        private int selectedIndex = -1;
        private final List<RectF> hitRects = new ArrayList<>();

        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;

        FocusStatsChartView(Context ctx, OnStatSelectedListener listener) {
            super(ctx);
            this.listener = listener;
            this.dark = UiKit.isDark(ctx);
            this.density = ctx.getResources().getDisplayMetrics().density;

            barPaint.setStyle(Paint.Style.FILL);
            gridPaint.setColor(Color.parseColor(UiKit.border(ctx)));
            gridPaint.setStrokeWidth(Math.max(1f, density * 0.8f));

            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setColor(Color.parseColor(UiKit.textMain(ctx)));
            borderPaint.setStrokeWidth(Math.max(2f, density * 1.6f));

            labelPaint.setColor(Color.parseColor(UiKit.textSub(ctx)));
            labelPaint.setTextAlign(Paint.Align.CENTER);
            labelPaint.setTextSize(10.5f * density);

            valPaint.setColor(Color.parseColor(UiKit.textBody(ctx)));
            valPaint.setTextAlign(Paint.Align.CENTER);
            valPaint.setTextSize(10f * density);
            valPaint.setTypeface(Typeface.DEFAULT_BOLD);
        }

        void setData(List<HealthReminder.DayStat> list, boolean heatmap) {
            this.data = (list == null) ? new ArrayList<>() : list;
            this.heatmapMode = heatmap;
            this.selectedIndex = this.data.isEmpty() ? -1 : this.data.size() - 1;
            invalidate();
        }

        private float dp(float v) { return v * density; }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            hitRects.clear();
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0 || data.isEmpty()) return;
            if (heatmapMode) {
                drawHeatmap30(canvas, w, h);
            } else {
                drawBarChart7(canvas, w, h);
            }
        }

        private void drawBarChart7(Canvas canvas, int w, int h) {
            int n = data.size();
            float padL = dp(8);
            float padR = dp(8);
            float padTop = dp(22);
            float padBottom = dp(24);
            float chartW = Math.max(1f, w - padL - padR);
            float chartH = Math.max(1f, h - padTop - padBottom);
            float baseY = padTop + chartH;

            canvas.drawLine(padL, baseY, w - padR, baseY, gridPaint);
            canvas.drawLine(padL, padTop + chartH * 0.5f, w - padR, padTop + chartH * 0.5f, gridPaint);

            long maxMin = 60L;
            for (HealthReminder.DayStat st : data) {
                long m = st.focusMs / 60000L;
                if (m > maxMin) maxMin = m;
            }

            float slotW = chartW / n;
            float barW = Math.min(dp(30), slotW * 0.54f);
            float r = dp(6);

            for (int i = 0; i < n; i++) {
                HealthReminder.DayStat st = data.get(i);
                long mins = st.focusMs / 60000L;
                float cx = padL + slotW * (i + 0.5f);
                float ratio = (float) mins / maxMin;
                float barH = mins <= 0 ? dp(4) : Math.max(dp(8), chartH * ratio);
                RectF rect = new RectF(cx - barW * 0.5f, baseY - barH, cx + barW * 0.5f, baseY);

                boolean isToday = (i == n - 1);
                boolean isSel = (i == selectedIndex);
                if (mins <= 0) {
                    barPaint.setColor(Color.parseColor(dark ? "#334155" : "#E2E8F0"));
                } else if (isToday) {
                    barPaint.setColor(Color.parseColor(dark ? "#60A5FA" : "#2563EB"));
                } else {
                    barPaint.setColor(Color.parseColor(dark ? "#3B82F6" : "#60A5FA"));
                }
                canvas.drawRoundRect(rect, r, r, barPaint);
                if (isSel) {
                    borderPaint.setColor(Color.parseColor(dark ? "#F8FAFC" : "#0F172A"));
                    canvas.drawRoundRect(rect, r, r, borderPaint);
                }

                hitRects.add(new RectF(cx - slotW * 0.5f, padTop, cx + slotW * 0.5f, h));

                if (mins > 0) {
                    String txt = mins >= 60 ? String.format(java.util.Locale.US, "%.1fh", mins / 60f) : (mins + "m");
                    valPaint.setColor(Color.parseColor(isToday ? (dark ? "#93C5FD" : "#1D4ED8") : (dark ? "#CBD5E1" : "#475569")));
                    canvas.drawText(txt, cx, rect.top - dp(5), valPaint);
                }

                String dateLbl = isToday ? "今天" : (st.date.length() >= 10 ? st.date.substring(5) : st.date);
                labelPaint.setColor(Color.parseColor(isToday ? (dark ? "#93C5FD" : "#1D4ED8") : (dark ? "#94A3B8" : "#64748B")));
                labelPaint.setTypeface(isToday ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                canvas.drawText(dateLbl, cx, h - dp(6), labelPaint);
            }
            labelPaint.setTypeface(Typeface.DEFAULT);
        }

        private void drawHeatmap30(Canvas canvas, int w, int h) {
            int[] heatColors = dark ? HEAT_DARK : HEAT_LIGHT;
            int n = data.size();
            int cols = 10;
            int rows = (n + cols - 1) / cols;
            float legendH = dp(24);
            float padX = dp(4);
            float padTop = dp(4);
            float gap = dp(6);

            float availW = Math.max(1f, w - padX * 2 - gap * (cols - 1));
            float availH = Math.max(1f, h - padTop - legendH - gap * (rows - 1));
            float cellSize = Math.min(availW / cols, availH / rows);
            float gridW = cellSize * cols + gap * (cols - 1);
            float startX = (w - gridW) * 0.5f;
            float startY = padTop + Math.max(0f, (availH - cellSize * rows - gap * (rows - 1)) * 0.5f);
            float radius = Math.min(dp(6), cellSize * 0.22f);

            Paint.FontMetrics fm = valPaint.getFontMetrics();
            float textCenterOffset = -(fm.ascent + fm.descent) * 0.5f;

            for (int i = 0; i < n; i++) {
                HealthReminder.DayStat st = data.get(i);
                int row = i / cols;
                int col = i % cols;
                float left = startX + col * (cellSize + gap);
                float top = startY + row * (cellSize + gap);
                RectF rect = new RectF(left, top, left + cellSize, top + cellSize);
                hitRects.add(rect);

                long mins = st.focusMs / 60000L;
                int level = mins <= 0 ? 0 : (mins < 30 ? 1 : (mins < 60 ? 2 : (mins < 120 ? 3 : 4)));
                barPaint.setColor(heatColors[level]);
                canvas.drawRoundRect(rect, radius, radius, barPaint);

                boolean isToday = (i == n - 1);
                boolean isSel = (i == selectedIndex);
                if (isSel) {
                    borderPaint.setColor(Color.parseColor(dark ? "#F8FAFC" : "#0F172A"));
                    canvas.drawRoundRect(rect, radius, radius, borderPaint);
                } else if (isToday) {
                    borderPaint.setColor(Color.parseColor(dark ? "#60A5FA" : "#2563EB"));
                    canvas.drawRoundRect(rect, radius, radius, borderPaint);
                }

                String dayNum = st.date.length() >= 10 ? st.date.substring(8) : "";
                if (dayNum.startsWith("0")) dayNum = dayNum.substring(1);
                valPaint.setColor((level >= 3 || (dark && level >= 2)) ? Color.WHITE : Color.parseColor(dark ? "#94A3B8" : "#475569"));
                canvas.drawText(dayNum, rect.centerX(), rect.centerY() + textCenterOffset, valPaint);
            }

            float ly = h - dp(10);
            float sq = dp(10);
            float sqGap = dp(4);
            float totalLegendW = dp(24) + heatColors.length * sq + (heatColors.length - 1) * sqGap + dp(24);
            float lx = (w - totalLegendW) * 0.5f;

            labelPaint.setColor(Color.parseColor(dark ? "#94A3B8" : "#64748B"));
            labelPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("少", lx + dp(18), ly + dp(3.5f), labelPaint);
            float curX = lx + dp(24);
            for (int c : heatColors) {
                barPaint.setColor(c);
                canvas.drawRoundRect(new RectF(curX, ly - sq * 0.5f, curX + sq, ly + sq * 0.5f), dp(2), dp(2), barPaint);
                curX += sq + sqGap;
            }
            labelPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("多", curX + dp(2), ly + dp(3.5f), labelPaint);
            labelPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                float x = event.getX();
                float y = event.getY();
                for (int i = 0; i < hitRects.size() && i < data.size(); i++) {
                    if (hitRects.get(i).contains(x, y)) {
                        selectedIndex = i;
                        invalidate();
                        if (listener != null) {
                            listener.onSelected(data.get(i));
                        }
                        return true;
                    }
                }
            }
            return super.onTouchEvent(event);
        }
    }
}

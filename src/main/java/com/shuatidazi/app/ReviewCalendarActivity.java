package com.shuatidazi.app;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.appwidget.AppWidgetManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.review.EbbinghausCalendar;

import java.util.List;
import java.util.TreeMap;

/**
 * 极简「艾宾浩斯复习日历」页面。
 *
 * 原则：零打卡负担、不评价掌握度、不制造逾期焦虑。
 * - 默认按曲线反推今天应回看的日期（直连粉笔按日期筛选）；
 * - 可选给任意日期记录一句简短模块备忘（直连 Obsidian 按模块存放的笔记）；
 * - 支持切换日期、正向预览未来复习日、自定义曲线、备考起始日、桌面小部件与每日一次轻通知。
 */
public class ReviewCalendarActivity extends Activity {
    private static final int REQ_POST_NOTIFICATIONS = 4102;
    private static final String[] QUICK_MEMO_TAGS = {
            "Obsidian", "粉笔错题", "单选题", "简答题", "实务题", "行测", "申论", "医学", "英语"
    };

    private ReviewCalendarStore.Config cfg;
    private TreeMap<String, String> memos;
    private String anchorDateKey;
    private boolean forwardMode = false;
    private boolean showAllMemos = false;
    private boolean pendingEnableNotify = false;
    private boolean pendingTestNotify = false;
    private boolean syncingNotifySwitch = false;

    private LinearLayout contentContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnPin = UiKit.pillButton(this, "📌 放桌面", UiKit.blueSoftBg(this),
                UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnPin.setOnClickListener(v -> showPinWidgetDialog());
        root.addView(UiKit.topBar(this, "📅 艾宾浩斯复习", btnPin));

        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        contentContainer.setPadding(pad, pad, pad, UiKit.dp(this, 28));

        ScrollView sv = UiKit.wrapResponsiveScroll(this, contentContainer);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        MainActivity.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reloadData(false);
        renderAll();
    }

    private void reloadData(boolean resetAnchorToToday) {
        cfg = ReviewCalendarStore.loadConfig(this);
        memos = ReviewCalendarStore.loadMemos(this);
        String today = EbbinghausCalendar.todayKey(System.currentTimeMillis(), cfg.dayCutoffHour);
        if (resetAnchorToToday || !EbbinghausCalendar.isValidDateKey(anchorDateKey)) {
            anchorDateKey = today;
        }
    }

    private String logicalTodayKey() {
        return EbbinghausCalendar.todayKey(System.currentTimeMillis(), cfg.dayCutoffHour);
    }

    private void renderAll() {
        if (contentContainer == null) return;
        contentContainer.removeAllViews();

        String today = logicalTodayKey();
        boolean isToday = today.equals(anchorDateKey);

        // 1. 顶部日期导航 + 正反模式切换 + 当日可选备忘
        contentContainer.addView(buildHeaderCard(today, isToday), UiKit.matchWrap(this, 0));

        // 2. 核心复习日期列表卡片
        contentContainer.addView(buildDatesCard(isToday), UiKit.matchWrap(this, 12));

        // 3. 近期日期备忘（仅当用户写过备忘时才显示，零负担）
        if (!memos.isEmpty()) {
            contentContainer.addView(buildRecentMemosCard(), UiKit.matchWrap(this, 12));
        }

        // 4. 提醒与曲线设置卡片
        contentContainer.addView(buildSettingsCard(), UiKit.matchWrap(this, 12));
    }

    // ---------------- 1. 顶部日期导航 + 当日备忘 ----------------

    private LinearLayout buildHeaderCard(String today, boolean isToday) {
        LinearLayout card = UiKit.card(this);

        // 日期切换栏：‹  2026年12月19日 周六  ›
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);

        TextView btnPrev = navArrow("‹");
        btnPrev.setOnClickListener(v -> {
            anchorDateKey = EbbinghausCalendar.shiftDate(anchorDateKey, -1);
            renderAll();
        });
        nav.addView(btnPrev);

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        center.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 2));
        center.setOnClickListener(v -> showPickAnchorDateDialog());

        LinearLayout dateLine = new LinearLayout(this);
        dateLine.setOrientation(LinearLayout.HORIZONTAL);
        dateLine.setGravity(Gravity.CENTER);
        dateLine.addView(UiKit.text(this, EbbinghausCalendar.formatFullCn(anchorDateKey),
                16f, UiKit.textMain(this), true));

        if (isToday) {
            TextView badge = UiKit.text(this, "今天", 11f, UiKit.bluePillText(this), true);
            badge.setPadding(UiKit.dp(this, 7), UiKit.dp(this, 2), UiKit.dp(this, 7), UiKit.dp(this, 2));
            badge.setBackground(UiKit.rounded(this, UiKit.bluePillBg(this), 10, null));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.leftMargin = UiKit.dp(this, 6);
            dateLine.addView(badge, bLp);
        }
        center.addView(dateLine);

        if (isToday) {
            center.addView(UiKit.text(this, "点击日期可切换任意一天查看", 11.5f, UiKit.textMuted(this), false),
                    wrapCenter(2));
        } else {
            TextView backToday = UiKit.text(this, "↺ 回到今天（" + EbbinghausCalendar.formatMonthDayWeekCn(today) + "）",
                    12f, UiKit.blueText(this), true);
            backToday.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 3), UiKit.dp(this, 8), UiKit.dp(this, 2));
            backToday.setOnClickListener(v -> {
                anchorDateKey = today;
                renderAll();
            });
            center.addView(backToday, wrapCenter(2));
        }
        nav.addView(center, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnNext = navArrow("›");
        btnNext.setOnClickListener(v -> {
            anchorDateKey = EbbinghausCalendar.shiftDate(anchorDateKey, 1);
            renderAll();
        });
        nav.addView(btnNext);
        card.addView(nav);

        // 双模式切换条
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(UiKit.dp(this, 3), UiKit.dp(this, 3), UiKit.dp(this, 3), UiKit.dp(this, 3));
        tabs.setBackground(UiKit.rounded(this, UiKit.bgSubtle(this), 12, null));

        tabs.addView(modeTab("应复习日期（往回看）", !forwardMode, () -> {
            if (forwardMode) {
                forwardMode = false;
                renderAll();
            }
        }), new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1f));

        tabs.addView(modeTab("未来复习日（往后推）", forwardMode, () -> {
            if (!forwardMode) {
                forwardMode = true;
                renderAll();
            }
        }), new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1f));
        card.addView(tabs, UiKit.matchWrap(this, 10));

        // 当日可选备忘条（方便给 Obsidian 模块留个简短记号）
        String anchorMemo = memos.get(anchorDateKey);
        boolean hasMemo = anchorMemo != null && !anchorMemo.isEmpty();

        LinearLayout memoStrip = new LinearLayout(this);
        memoStrip.setOrientation(LinearLayout.HORIZONTAL);
        memoStrip.setGravity(Gravity.CENTER_VERTICAL);
        memoStrip.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 9), UiKit.dp(this, 10), UiKit.dp(this, 9));
        memoStrip.setBackground(UiKit.rounded(this,
                hasMemo ? UiKit.blueSoftBg(this) : UiKit.bgSurface(this),
                10,
                hasMemo ? UiKit.blueSoftStroke(this) : UiKit.border(this)));
        memoStrip.setOnClickListener(v -> showEditMemoDialog(anchorDateKey, false));

        String dayLabel = isToday ? "今日" : EbbinghausCalendar.formatMonthDayWeekCn(anchorDateKey).split(" ")[0];
        TextView tvMemo = UiKit.text(this,
                hasMemo
                        ? ("📝 " + dayLabel + "备忘：" + anchorMemo)
                        : ("📝 记录" + dayLabel + "学习模块（选填，如 Obsidian 实务题）"),
                12.5f,
                hasMemo ? UiKit.blueText(this) : UiKit.textSub(this),
                hasMemo);
        tvMemo.setMaxLines(2);
        tvMemo.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mLp.rightMargin = UiKit.dp(this, 8);
        memoStrip.addView(tvMemo, mLp);

        TextView tvAction = UiKit.text(this, hasMemo ? "编辑" : "+ 备忘", 12f, UiKit.blueText(this), true);
        memoStrip.addView(tvAction);
        card.addView(memoStrip, UiKit.matchWrap(this, 10));

        return card;
    }

    private TextView navArrow(String label) {
        TextView tv = UiKit.text(this, label, 24f, UiKit.textMain(this), true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(UiKit.rounded(this, UiKit.bgSubtle(this), 10, null));
        tv.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(this, 36), UiKit.dp(this, 36)));
        return tv;
    }

    private TextView modeTab(String label, boolean active, Runnable onClick) {
        TextView tv = UiKit.text(this, label, 12.5f,
                active ? UiKit.blueText(this) : UiKit.textSub(this), active);
        tv.setGravity(Gravity.CENTER);
        if (active) {
            tv.setBackground(UiKit.rounded(this, UiKit.bgCard(this), 9, UiKit.border(this)));
        }
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    // ---------------- 2. 核心复习日期列表卡片 ----------------

    private LinearLayout buildDatesCard(boolean isToday) {
        LinearLayout card = UiKit.card(this);

        List<EbbinghausCalendar.ReviewDateEntry> entries;
        int hiddenCount = 0;
        if (forwardMode) {
            entries = EbbinghausCalendar.computeFutureDates(anchorDateKey, cfg.intervals);
        } else {
            List<EbbinghausCalendar.ReviewDateEntry> all = EbbinghausCalendar.computeReviewDates(
                    anchorDateKey, cfg.intervals, cfg.startDateKey, true);
            entries = EbbinghausCalendar.computeReviewDates(
                    anchorDateKey, cfg.intervals, cfg.startDateKey, false);
            hiddenCount = Math.max(0, all.size() - entries.size());
        }

        // 卡片标题栏
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        String dayPrefix = isToday ? "今天" : EbbinghausCalendar.formatMonthDayWeekCn(anchorDateKey).split(" ")[0];
        String titleText = forwardMode
                ? (dayPrefix + "所学内容的未来复习日")
                : (dayPrefix + "应回看以下日期的笔记");

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.addView(UiKit.text(this, titleText, 15f, UiKit.textMain(this), true));

        String curveSub = "曲线：" + EbbinghausCalendar.formatIntervals(cfg.intervals, " · ") + " 天";
        if (!forwardMode && !cfg.startDateKey.isEmpty()) {
            curveSub += " · 起始于 " + cfg.startDateKey;
        }
        titleCol.addView(UiKit.text(this, curveSub, 11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!entries.isEmpty()) {
            Button btnCopy = UiKit.pillButton(this, "📋 复制", UiKit.bgSubtle(this),
                    UiKit.textBody(this), UiKit.border(this));
            final List<EbbinghausCalendar.ReviewDateEntry> copyTarget = entries;
            btnCopy.setOnClickListener(v -> copyDatesToClipboard(copyTarget, isToday));
            header.addView(btnCopy, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 30)));
        }
        card.addView(header);

        if (entries.isEmpty()) {
            LinearLayout emptyBox = new LinearLayout(this);
            emptyBox.setOrientation(LinearLayout.VERTICAL);
            emptyBox.setGravity(Gravity.CENTER);
            emptyBox.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 22), UiKit.dp(this, 8), UiKit.dp(this, 16));
            emptyBox.addView(UiKit.text(this, "今天是本轮复习起点，暂无历史回看日期", 14f,
                    UiKit.textMain(this), true), wrapCenter(0));
            emptyBox.addView(UiKit.text(this,
                    "早于起始日（" + cfg.startDateKey + "）的历史日期已自动隐藏，明天起将按曲线提醒回看。",
                    12f, UiKit.textSub(this), false), wrapCenter(6));
            card.addView(emptyBox, UiKit.matchWrap(this, 8));
            return card;
        }

        View topSep = UiKit.hairline(this, 0);
        LinearLayout.LayoutParams sepLp = (LinearLayout.LayoutParams) topSep.getLayoutParams();
        sepLp.topMargin = UiKit.dp(this, 10);
        card.addView(topSep);

        for (int i = 0; i < entries.size(); i++) {
            final EbbinghausCalendar.ReviewDateEntry e = entries.get(i);
            if (i > 0) card.addView(UiKit.hairline(this, 0));
            card.addView(buildDateRow(e));
        }

        if (hiddenCount > 0) {
            TextView foot = UiKit.text(this,
                    "已自动隐藏早于备考起始日（" + cfg.startDateKey + "）的 " + hiddenCount + " 个历史日期",
                    11.5f, UiKit.textMuted(this), false);
            foot.setPadding(0, UiKit.dp(this, 8), 0, 0);
            card.addView(foot);
        } else if (!forwardMode) {
            TextView foot = UiKit.text(this,
                    "提示：去粉笔错题本按对应日期筛选即可；轻点任意日期可补充或查看当日备忘",
                    11.5f, UiKit.textMuted(this), false);
            foot.setPadding(0, UiKit.dp(this, 8), 0, 0);
            card.addView(foot);
        }

        return card;
    }

    private LinearLayout buildDateRow(final EbbinghausCalendar.ReviewDateEntry entry) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dp(this, 2), UiKit.dp(this, 11), UiKit.dp(this, 2), UiKit.dp(this, 11));
        row.setOnClickListener(v -> showEditMemoDialog(entry.dateKey, true));

        // 左侧间隔胶囊：1天前 / +1天后
        String badgeText = forwardMode ? ("+" + entry.offsetDays + "天") : (entry.offsetDays + "天前");
        TextView badge = UiKit.text(this, badgeText, 12f,
                forwardMode ? UiKit.greenText(this) : UiKit.bluePillText(this), true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 4), UiKit.dp(this, 8), UiKit.dp(this, 4));
        badge.setBackground(UiKit.rounded(this,
                forwardMode ? UiKit.greenSoftBg(this) : UiKit.blueSoftBg(this),
                8,
                forwardMode ? UiKit.greenSoftStroke(this) : UiKit.blueSoftStroke(this)));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(UiKit.dp(this, 64), ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.rightMargin = UiKit.dp(this, 12);
        row.addView(badge, bLp);

        // 中间：日期 + 星期 + 完整日期键 + 可选备忘
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);

        LinearLayout line1 = new LinearLayout(this);
        line1.setOrientation(LinearLayout.HORIZONTAL);
        line1.setGravity(Gravity.CENTER_VERTICAL);
        line1.addView(UiKit.text(this, entry.monthDayCn, 16f, UiKit.textMain(this), true));

        TextView tvWeek = UiKit.text(this, entry.weekdayCn, 12.5f, UiKit.textSub(this), false);
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wLp.leftMargin = UiKit.dp(this, 6);
        line1.addView(tvWeek, wLp);

        TextView tvKey = UiKit.text(this, entry.dateKey, 11.5f, UiKit.textMuted(this), false);
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kLp.leftMargin = UiKit.dp(this, 8);
        line1.addView(tvKey, kLp);
        mid.addView(line1);

        String memo = memos.get(entry.dateKey);
        if (memo != null && !memo.isEmpty()) {
            TextView tvMemo = UiKit.text(this, "📝 " + memo, 12.5f, UiKit.blueText(this), false);
            tvMemo.setMaxLines(2);
            tvMemo.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(tvMemo, UiKit.matchWrap(this, 3));
        }

        LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        midLp.rightMargin = UiKit.dp(this, 8);
        row.addView(mid, midLp);

        // 右侧：第 N 次
        row.addView(UiKit.text(this, "第" + entry.roundIndex + "次", 11.5f, UiKit.textMuted(this), false));
        return row;
    }

    // ---------------- 3. 近期日期备忘卡片（有记录时才显示） ----------------

    private LinearLayout buildRecentMemosCard() {
        LinearLayout card = UiKit.card(this);
        List<ReviewCalendarStore.DateMemo> all = ReviewCalendarStore.recentMemos(this, 0);
        int limit = showAllMemos ? all.size() : Math.min(5, all.size());

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(this, "📝 近期日期备忘", 14.5f, UiKit.textMain(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(UiKit.text(this, "共 " + all.size() + " 条", 12f, UiKit.textSub(this), false));
        card.addView(head);

        for (int i = 0; i < limit; i++) {
            final ReviewCalendarStore.DateMemo dm = all.get(i);
            if (i > 0) card.addView(UiKit.hairline(this, 0));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, UiKit.dp(this, i == 0 ? 10 : 8), 0, UiKit.dp(this, 8));
            row.setOnClickListener(v -> showEditMemoDialog(dm.dateKey, true));

            TextView tvDate = UiKit.text(this, dm.dateKey, 12f, UiKit.textSub(this), true);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.rightMargin = UiKit.dp(this, 10);
            row.addView(tvDate, dLp);

            TextView tvText = UiKit.text(this, dm.text, 13f, UiKit.textMain(this), false);
            tvText.setMaxLines(2);
            tvText.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tvText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.addView(UiKit.text(this, "›", 16f, UiKit.textMuted(this), false));
            card.addView(row);
        }

        if (all.size() > 5) {
            TextView tvMore = UiKit.text(this, showAllMemos ? "收起" : ("展开全部 " + all.size() + " 条"),
                    12.5f, UiKit.blueText(this), true);
            tvMore.setGravity(Gravity.CENTER);
            tvMore.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 2));
            tvMore.setOnClickListener(v -> {
                showAllMemos = !showAllMemos;
                renderAll();
            });
            card.addView(tvMore, UiKit.matchWrap(this, 2));
        }

        return card;
    }

    // ---------------- 4. 提醒与曲线设置卡片 ----------------

    private LinearLayout buildSettingsCard() {
        LinearLayout card = UiKit.card(this);
        card.addView(UiKit.text(this, "提醒与曲线设置", 14.5f, UiKit.textMain(this), true));

        // 4.1 复习曲线天数
        LinearLayout curveRow = settingRow("复习曲线天数",
                EbbinghausCalendar.formatIntervals(cfg.intervals, " · ") + " 天",
                "修改", this::showIntervalsDialog);
        card.addView(curveRow, UiKit.matchWrap(this, 6));
        card.addView(UiKit.hairline(this, 0));

        // 4.2 备考起始日（选填）
        LinearLayout startRow = new LinearLayout(this);
        startRow.setOrientation(LinearLayout.HORIZONTAL);
        startRow.setGravity(Gravity.CENTER_VERTICAL);
        startRow.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));

        LinearLayout startLeft = new LinearLayout(this);
        startLeft.setOrientation(LinearLayout.VERTICAL);
        startLeft.addView(UiKit.text(this, "备考起始日（选填）", 14f, UiKit.textMain(this), true));
        startLeft.addView(UiKit.text(this,
                cfg.startDateKey.isEmpty()
                        ? "未设置 · 显示全部曲线日期"
                        : (cfg.startDateKey + " · 早于此日的空日期自动隐藏"),
                11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));
        LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slLp.rightMargin = UiKit.dp(this, 8);
        startRow.addView(startLeft, slLp);

        if (!cfg.startDateKey.isEmpty()) {
            Button btnClear = UiKit.pillButton(this, "清除", UiKit.bgSubtle(this),
                    UiKit.textBody(this), UiKit.border(this));
            btnClear.setOnClickListener(v -> {
                cfg.startDateKey = "";
                ReviewCalendarStore.saveConfig(this, cfg);
                renderAll();
                Toast.makeText(this, "已清除起始日限制", Toast.LENGTH_SHORT).show();
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 30));
            cLp.rightMargin = UiKit.dp(this, 6);
            startRow.addView(btnClear, cLp);
        }
        Button btnPickStart = UiKit.pillButton(this, cfg.startDateKey.isEmpty() ? "设置" : "修改",
                UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnPickStart.setOnClickListener(v -> showPickStartDateDialog());
        startRow.addView(btnPickStart, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 30)));
        card.addView(startRow);
        card.addView(UiKit.hairline(this, 0));

        // 4.3 凌晨 4:00 换日
        UiKit.addSwitchRow(this, card,
                "凌晨 4:00 换日",
                "熬夜刷题到凌晨 0~4 点仍按前一天算，避免刚过零点日期跳变",
                cfg.dayCutoffHour == EbbinghausCalendar.DEFAULT_DAY_CUTOFF_HOUR,
                checked -> {
                    cfg.dayCutoffHour = checked ? EbbinghausCalendar.DEFAULT_DAY_CUTOFF_HOUR : 0;
                    ReviewCalendarStore.saveConfig(this, cfg);
                    anchorDateKey = logicalTodayKey();
                    renderAll();
                });
        card.addView(UiKit.hairline(this, 0));

        // 4.4 首页仪表盘展示
        UiKit.addSwitchRow(this, card,
                "首页仪表盘显示今日复习",
                "在首页倒数日卡片下方展示一行紧凑的今日复习日期",
                cfg.showOnHome,
                checked -> {
                    cfg.showOnHome = checked;
                    ReviewCalendarStore.saveConfig(this, cfg);
                });
        card.addView(UiKit.hairline(this, 0));

        // 4.5 每日定时通知（默认关闭）
        final Switch[] swNotifyRef = new Switch[1];
        swNotifyRef[0] = UiKit.addSwitchRow(this, card,
                "每日定时通知",
                "每天固定时间发 1 条今日复习日期汇总；模考免打扰与休闲模式下自动静默",
                cfg.notifyEnabled,
                checked -> onNotifyToggleChanged(checked, swNotifyRef[0]));

        if (cfg.notifyEnabled) {
            LinearLayout timeRow = new LinearLayout(this);
            timeRow.setOrientation(LinearLayout.HORIZONTAL);
            timeRow.setGravity(Gravity.CENTER_VERTICAL);
            timeRow.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
            timeRow.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.border(this)));

            String hm = EbbinghausCalendar.formatTimeHm(cfg.notifyHour, cfg.notifyMinute);
            timeRow.addView(UiKit.text(this, "⏰ 每日提醒时间：" + hm, 13f, UiKit.textMain(this), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button btnTime = UiKit.pillButton(this, "改时间", UiKit.blueSoftBg(this),
                    UiKit.blueText(this), UiKit.blueSoftStroke(this));
            btnTime.setOnClickListener(v -> showNotifyTimePicker());
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 30));
            tLp.rightMargin = UiKit.dp(this, 6);
            timeRow.addView(btnTime, tLp);

            Button btnTest = UiKit.pillButton(this, "测试", UiKit.bgSubtle(this),
                    UiKit.textBody(this), UiKit.border(this));
            btnTest.setOnClickListener(v -> triggerTestNotification());
            timeRow.addView(btnTest, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 30)));

            card.addView(timeRow, UiKit.matchWrap(this, 4));
        }

        card.addView(UiKit.hairline(this, 0));

        // 4.6 桌面小部件入口
        LinearLayout widgetRow = settingRow("桌面小部件",
                "把今日复习日期直接放到平板/手机桌面，亮屏一眼看见",
                "添加", this::showPinWidgetDialog);
        card.addView(widgetRow);

        return card;
    }

    private LinearLayout settingRow(String title, String sub, String btnText, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(UiKit.text(this, title, 14f, UiKit.textMain(this), true));
        left.addView(UiKit.text(this, sub, 11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lLp.rightMargin = UiKit.dp(this, 8);
        row.addView(left, lLp);

        Button btn = UiKit.pillButton(this, btnText, UiKit.blueSoftBg(this),
                UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btn.setOnClickListener(v -> onClick.run());
        row.addView(btn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 30)));
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    // ---------------- 弹窗与交互 ----------------

    private void showEditMemoDialog(final String dateKey, boolean allowJump) {
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, "📝 " + EbbinghausCalendar.formatMonthDayWeekCn(dateKey) + " 备忘（选填）",
                15.5f, UiKit.textMain(this), true));
        card.addView(UiKit.text(this,
                "记一句当天在 Obsidian 等处整理的模块，后续轮到这天复习时自动带出；留空即不显示。",
                12f, UiKit.textSub(this), false), UiKit.matchWrap(this, 4));

        final EditText et = UiKit.multilineInput(this, "例如：Obsidian 实务题·行政许可", 2);
        String old = memos.get(dateKey);
        if (old != null && !old.isEmpty()) {
            et.setText(old);
            et.setSelection(old.length());
        }
        card.addView(et, UiKit.matchWrap(this, 10));

        // 快捷标签（分两行，简洁不杂乱）
        card.addView(UiKit.text(this, "快捷插入标签：", 11.5f, UiKit.textMuted(this), false),
                UiKit.matchWrap(this, 10));
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < QUICK_MEMO_TAGS.length; i++) {
            final String tag = QUICK_MEMO_TAGS[i];
            TextView chip = UiKit.text(this, tag, 11.5f, UiKit.textBody(this), false);
            chip.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 4), UiKit.dp(this, 8), UiKit.dp(this, 4));
            chip.setBackground(UiKit.rounded(this, UiKit.bgSubtle(this), 12, UiKit.border(this)));
            chip.setOnClickListener(v -> {
                String cur = et.getText().toString().trim();
                if (!cur.contains(tag)) {
                    String next = cur.isEmpty() ? tag : (cur + " " + tag);
                    et.setText(next);
                    et.setSelection(next.length());
                }
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.rightMargin = UiKit.dp(this, 6);
            if (i < 5) row1.addView(chip, cLp);
            else row2.addView(chip, cLp);
        }
        card.addView(row1, UiKit.matchWrap(this, 6));
        card.addView(row2, UiKit.matchWrap(this, 6));

        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        if (allowJump && !dateKey.equals(anchorDateKey)) {
            Button btnJump = UiKit.pillButton(this, "跳到这天", UiKit.bgSubtle(this),
                    UiKit.blueText(this), UiKit.border(this));
            btnJump.setOnClickListener(v -> {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                anchorDateKey = dateKey;
                renderAll();
            });
            LinearLayout.LayoutParams jLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
            jLp.rightMargin = UiKit.dp(this, 8);
            actions.addView(btnJump, jLp);
        }

        if (old != null && !old.isEmpty()) {
            Button btnClear = UiKit.pillButton(this, "清空", UiKit.redSoftBg(this),
                    UiKit.redText(this), UiKit.redSoftStroke(this));
            btnClear.setOnClickListener(v -> {
                ReviewCalendarStore.setMemo(this, dateKey, "");
                memos = ReviewCalendarStore.loadMemos(this);
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                renderAll();
            });
            LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
            clLp.rightMargin = UiKit.dp(this, 8);
            actions.addView(btnClear, clLp);
        }

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this),
                UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams canLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        canLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, canLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            ReviewCalendarStore.setMemo(this, dateKey, et.getText().toString());
            memos = ReviewCalendarStore.loadMemos(this);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            renderAll();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));

        card.addView(actions, UiKit.matchWrap(this, 14));
        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showIntervalsDialog() {
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, "复习曲线间隔（天）", 15.5f, UiKit.textMain(this), true));
        card.addView(UiKit.text(this, "选择推荐预设，或直接输入逗号分隔的天数（1~365 天，最多 16 个节点）。",
                12f, UiKit.textSub(this), false), UiKit.matchWrap(this, 4));

        final EditText et = UiKit.input(this, "例如：1, 2, 4, 7, 15, 30");
        et.setText(EbbinghausCalendar.formatIntervals(cfg.intervals, ", "));
        card.addView(et, UiKit.matchWrap(this, 10));

        // 预设快捷选项
        for (int i = 0; i < EbbinghausCalendar.PRESETS.length; i++) {
            final EbbinghausCalendar.CurvePreset p = EbbinghausCalendar.PRESETS[i];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
            row.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.border(this)));
            row.setOnClickListener(v -> {
                String txt = EbbinghausCalendar.formatIntervals(p.intervals, ", ");
                et.setText(txt);
                et.setSelection(txt.length());
            });

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(UiKit.text(this, p.name, 13.5f, UiKit.textMain(this), true));
            col.addView(UiKit.text(this, p.desc, 11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 1));
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(UiKit.text(this, "填入", 12f, UiKit.blueText(this), true));
            card.addView(row, UiKit.matchWrap(this, i == 0 ? 10 : 6));
        }

        final Dialog[] dlgRef = new Dialog[1];
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this),
                UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            int[] parsed = EbbinghausCalendar.parseIntervalsStrict(et.getText().toString());
            if (parsed == null) {
                Toast.makeText(this, "请输入 1~365 之间的正整数，用逗号或空格分隔（最多 16 项）", Toast.LENGTH_LONG).show();
                return;
            }
            cfg.intervals = parsed;
            ReviewCalendarStore.saveConfig(this, cfg);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            renderAll();
            Toast.makeText(this, "已更新曲线：" + EbbinghausCalendar.formatIntervals(parsed, " · ") + " 天",
                    Toast.LENGTH_SHORT).show();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));

        card.addView(actions, UiKit.matchWrap(this, 14));
        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showPickAnchorDateDialog() {
        int[] ymd = EbbinghausCalendar.parseDateKey(anchorDateKey);
        if (ymd == null) ymd = EbbinghausCalendar.parseDateKey(logicalTodayKey());
        showCalendarDialog("选择查看日期", ymd, pickedKey -> {
            anchorDateKey = pickedKey;
            renderAll();
        });
    }

    private void showPickStartDateDialog() {
        int[] ymd = EbbinghausCalendar.parseDateKey(cfg.startDateKey);
        if (ymd == null) ymd = EbbinghausCalendar.parseDateKey(logicalTodayKey());
        showCalendarDialog("选择备考起始日", ymd, pickedKey -> {
            cfg.startDateKey = pickedKey;
            ReviewCalendarStore.saveConfig(this, cfg);
            renderAll();
            Toast.makeText(this, "已设置起始日：" + pickedKey, Toast.LENGTH_SHORT).show();
        });
    }

    private interface OnDatePicked {
        void onPicked(String dateKey);
    }

    private void showCalendarDialog(String title, int[] initYmd, final OnDatePicked callback) {
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, title, 15.5f, UiKit.textMain(this), true));

        final CalendarPicker picker = new CalendarPicker(this, initYmd[0], initYmd[1], initYmd[2]);
        card.addView(picker, UiKit.matchWrap(this, 10));

        final Dialog[] dlgRef = new Dialog[1];
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this),
                UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, cLp);

        Button btnOk = UiKit.pillButton(this, "确定", UiKit.BLUE, "#FFFFFF", null);
        btnOk.setOnClickListener(v -> {
            int[] res = picker.getYmd();
            String key = EbbinghausCalendar.formatDateKey(res[0], res[1], res[2]);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            if (callback != null) callback.onPicked(key);
        });
        actions.addView(btnOk, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));

        card.addView(actions, UiKit.matchWrap(this, 12));
        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    // ---------------- 每日通知与权限 ----------------

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true;
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private void onNotifyToggleChanged(boolean checked, Switch sw) {
        if (syncingNotifySwitch) return;
        if (!checked) {
            cfg.notifyEnabled = false;
            ReviewCalendarStore.saveConfig(this, cfg);
            renderAll();
            return;
        }
        if (!hasNotificationPermission()) {
            pendingEnableNotify = true;
            pendingTestNotify = false;
            syncingNotifySwitch = true;
            sw.setChecked(false);
            syncingNotifySwitch = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIFICATIONS);
            }
            return;
        }
        cfg.notifyEnabled = true;
        ReviewCalendarStore.saveConfig(this, cfg);
        renderAll();
        Toast.makeText(this, "已开启每日 " + EbbinghausCalendar.formatTimeHm(cfg.notifyHour, cfg.notifyMinute)
                + " 提醒", Toast.LENGTH_SHORT).show();
    }

    private void showNotifyTimePicker() {
        TimePickerDialog dlg = new TimePickerDialog(this, (view, hourOfDay, minute) -> {
            cfg.notifyHour = hourOfDay;
            cfg.notifyMinute = minute;
            ReviewCalendarStore.saveConfig(this, cfg);
            renderAll();
            Toast.makeText(this, "已调整每日提醒时间为 "
                    + EbbinghausCalendar.formatTimeHm(hourOfDay, minute), Toast.LENGTH_SHORT).show();
        }, cfg.notifyHour, cfg.notifyMinute, true);
        dlg.show();
    }

    private void triggerTestNotification() {
        if (!hasNotificationPermission()) {
            pendingTestNotify = true;
            pendingEnableNotify = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIFICATIONS);
            }
            return;
        }
        boolean sent = ReviewReminderReceiver.postNotificationNow(this, true);
        Toast.makeText(this, sent ? "已发送测试通知，请在通知栏查看" : "通知被系统禁用，请在系统设置中允许通知",
                Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            boolean wantEnable = pendingEnableNotify;
            boolean wantTest = pendingTestNotify;
            pendingEnableNotify = false;
            pendingTestNotify = false;
            if (granted) {
                if (wantEnable) {
                    cfg.notifyEnabled = true;
                    ReviewCalendarStore.saveConfig(this, cfg);
                    renderAll();
                    Toast.makeText(this, "已开启每日 "
                            + EbbinghausCalendar.formatTimeHm(cfg.notifyHour, cfg.notifyMinute) + " 提醒",
                            Toast.LENGTH_SHORT).show();
                } else if (wantTest) {
                    ReviewReminderReceiver.postNotificationNow(this, true);
                    Toast.makeText(this, "已发送测试通知", Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(this, "未授予通知权限，可在系统设置中随时开启", Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------------- 桌面小部件 & 复制 ----------------

    private void showPinWidgetDialog() {
        final String[] sizes = {
                "宽卡片（4×2 · 推荐）",
                "紧凑条（4×1 · 单行）"
        };
        final String[] subs = {
                "清晰列出全部今日回看日期与备忘摘要，适合平板桌面",
                "单行横条只放今天该看哪几天，极简不占桌面空间"
        };
        final Class<?>[] providers = {
                ReviewWidgetProvider.class,
                ReviewWidgetCompactProvider.class
        };
        UiKit.showOptionListDialog(this, "添加「今日复习」桌面卡片", sizes, subs, which ->
                pinWidget(providers[which]));
    }

    private void pinWidget(Class<?> providerClass) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AppWidgetManager mgr = getSystemService(AppWidgetManager.class);
                if (mgr != null && mgr.isRequestPinAppWidgetSupported()) {
                    mgr.requestPinAppWidget(new ComponentName(this, providerClass), null, null);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(this, "请在桌面长按空白处 → 小部件 → 刷题搭子，选择「艾宾浩斯复习」添加",
                Toast.LENGTH_LONG).show();
    }

    private void copyDatesToClipboard(List<EbbinghausCalendar.ReviewDateEntry> entries, boolean isToday) {
        StringBuilder sb = new StringBuilder();
        String anchorShort = EbbinghausCalendar.formatMonthDayWeekCn(anchorDateKey);
        if (forwardMode) {
            sb.append(anchorShort).append(" 所学内容的未来复习日：\n");
        } else {
            sb.append(isToday ? "今日" : anchorShort).append("（").append(anchorDateKey).append("）艾宾浩斯复习日期：\n");
        }
        for (EbbinghausCalendar.ReviewDateEntry e : entries) {
            sb.append("- ")
                    .append(forwardMode ? ("+" + e.offsetDays + "天") : (e.offsetDays + "天前"))
                    .append(" · ").append(e.dateKey).append(" (").append(e.weekdayCn).append(")");
            String m = memos.get(e.dateKey);
            if (m != null && !m.isEmpty()) {
                sb.append(" · ").append(m);
            }
            sb.append('\n');
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("艾宾浩斯复习日期", sb.toString().trim()));
            Toast.makeText(this, "已复制复习日期到剪贴板", Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout.LayoutParams wrapCenter(int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = UiKit.dp(this, topMarginDp);
        return lp;
    }
}

package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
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

import java.util.Calendar;
import java.util.List;
import java.util.TreeMap;

/** 应用首页：备考仪表盘 + 常用工具箱（2×2）+ 权限向导/备份条 + 现代开关 + 矢量徽章菜单 + 双栏平板适配。 */
public class HomeActivity extends Activity {
    private static final int REQ_PICK_IMAGE = 4101;
    private static final long BG_SCHEDULE_THROTTLE_MS = 5L * 60_000L;
    private static final long LIVE_DASHBOARD_INTERVAL_MS = 30_000L;
    private static final long LIVE_TIMER_INTERVAL_MS = 1_000L;

    private static long lastBgScheduleCheckMs = 0L;
    private static String lastBgScheduleDayKey = "";

    private LinearLayout dashboardContainer;
    private LinearLayout permWizardContainer;
    private LinearLayout permReadyContainer;
    private SharedPreferences sp;
    private Switch swAltA;
    private Switch swPhraseDock;
    private Switch swKeepAlive;
    private Switch swHideRecents;
    private TextView tvToolHistorySub;
    private TextView tvToolVocabSub;
    private TextView tvToolTimerSub;
    private TextView tvOcrMenuSub;
    private TextView tvPromptMenuSub;
    private TextView tvPhraseMenuSub;
    private boolean syncingUi = false;
    private boolean autoReboundTried = false;
    private int a11yPollCount = 0;

    private final Runnable a11yRefreshTask = () -> {
        if (!isFinishing() && !isDestroyed()) {
            renderPermissions();
        }
    };

    private final Runnable liveDashboardTick = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed() || dashboardContainer == null) return;
            renderDashboard();
            refreshToolboxSummary();
            dashboardContainer.postDelayed(this, LIVE_DASHBOARD_INTERVAL_MS);
        }
    };

    private final Runnable liveTimerTileTick = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed() || tvToolTimerSub == null) return;
            refreshTimerTileText();
            if (ModuleTimerManager.isActive()) {
                tvToolTimerSub.postDelayed(this, LIVE_TIMER_INTERVAL_MS);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        UiKit.applySystemBars(this, UiKit.bgPage(this));
        sp = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);

        boolean twoCol = UiKit.isTabletLandscape(this);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 16);
        body.setPadding(pad, UiKit.dp(this, 18), pad, UiKit.dp(this, 24));

        // 顶部标题栏：左侧品牌标题 + 右侧单一最高频动作「区域截屏」（快捷键入口统一归位至下方配置区）
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(UiKit.text(this, "刷题搭子", 26, UiKit.textMain(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnQuickShot = UiKit.pillButton(
                this, "区域截屏", UiKit.bluePillBg(this), UiKit.bluePillText(this), UiKit.blueSoftStroke(this));
        btnQuickShot.setCompoundDrawables(
                UiKit.inlineIconDrawable(this, UiKit.ICON_CROP_SHOT, UiKit.bluePillText(this), 15), null, null, null);
        btnQuickShot.setCompoundDrawablePadding(UiKit.dp(this, 5));
        btnQuickShot.setOnClickListener(v -> ShortcutAccessibilityService.triggerAreaScreenshotFromUi(this));
        titleRow.addView(btnQuickShot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        body.addView(titleRow, UiKit.matchWrap(this, 0));

        // 未完成权限时的向导容器（完成后自动隐藏，不抢占首屏空间）
        permWizardContainer = new LinearLayout(this);
        permWizardContainer.setOrientation(LinearLayout.VERTICAL);

        // 高频执行区 1：今日备考看板（点击各区直达倒数日 / 久坐统计 / 艾宾浩斯复习日历）
        dashboardContainer = new LinearLayout(this);
        dashboardContainer.setOrientation(LinearLayout.VERTICAL);

        // 高频执行区 2：常用工具箱（3×2 快捷网格，聚合看板外的高频执行入口）
        LinearLayout toolboxCard = buildToolboxCard();

        // 权限全部就绪后的紧凑可交互备份状态条（归位于低频配置区底部）
        permReadyContainer = new LinearLayout(this);
        permReadyContainer.setOrientation(LinearLayout.VERTICAL);

        // 低频配置区 1：核心快捷开关卡片
        LinearLayout toggles = UiKit.card(this);
        toggles.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 6));
        toggles.addView(UiKit.text(this, "核心快捷开关", 14.5f, UiKit.textMain(this), true));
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
        swKeepAlive = UiKit.addSwitchRow(this, toggles, "后台常驻防杀守护",
                "静音前台通知守护 + 误划卡片后自动重连恢复，提升后台存活率",
                sp.getBoolean(MainActivity.KEY_KEEP_ALIVE_FGS, true),
                checked -> onKeepAliveChanged(checked));
        toggles.addView(UiKit.hairline(this, 0));
        swHideRecents = UiKit.addSwitchRow(this, toggles, "隐藏多任务卡片",
                "默认关闭以支持外接键盘 Alt+Tab 切屏（建议在多任务给卡片加锁防清）；开启后隐藏卡片但无法 Alt+Tab 切回",
                sp.getBoolean(MainActivity.KEY_HIDE_FROM_RECENTS, false),
                checked -> onHideRecentsChanged(checked));

        // 低频配置区 2：模型与偏好设置（已消除与左侧看板和工具箱的全部重复项）
        LinearLayout menu = UiKit.card(this);
        menu.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));

        View ocrRow = menuRow(UiKit.ICON_OCR, UiKit.blueSoftBg(this), UiKit.blueText(this),
                "文字识别与模型渠道", "API Key 测速 · 模型排序 · 快捷 AI 目标", OcrSettingsActivity.class);
        tvOcrMenuSub = (TextView) ocrRow.getTag();
        menu.addView(ocrRow);
        menu.addView(divider());

        View promptRow = menuRow(UiKit.ICON_PROMPT_TUNE, UiKit.amberSoftBg(this), UiKit.amberText(this),
                "AI 角色与提示词管理", "译/释角色 · 速问场景 · 快捷指令 · 一键恢复默认", PromptManagerActivity.class);
        tvPromptMenuSub = (TextView) promptRow.getTag();
        menu.addView(promptRow);
        menu.addView(divider());

        View phraseRow = menuRow(UiKit.ICON_CHAT_PHRASE, UiKit.violetSoftBg(this), UiKit.violetText(this),
                "常用语管理", "编辑 · 排序 · Alt+Q 键盘快捷唤出", PhraseManagerActivity.class);
        tvPhraseMenuSub = (TextView) phraseRow.getTag();
        menu.addView(phraseRow);
        menu.addView(divider());

        menu.addView(menuRow(UiKit.ICON_KEYBOARD, UiKit.bgSubtle(this), UiKit.textBody(this),
                "快捷键速查与关于", "全局快捷键 · 触屏手势说明 · 版本信息", AboutActivity.class));

        body.addView(permWizardContainer, UiKit.matchWrap(this, 12));

        if (twoCol) {
            // 平板横屏/大屏双栏：左栏「高频执行 · 今日工作台」，右栏「快捷开关 · 模型与偏好设置」
            LinearLayout columns = new LinearLayout(this);
            columns.setOrientation(LinearLayout.HORIZONTAL);

            LinearLayout leftCol = new LinearLayout(this);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.addView(sectionLabel("高频执行 · 今日工作台"), UiKit.matchWrap(this, 0));
            leftCol.addView(dashboardContainer, UiKit.matchWrap(this, 6));
            leftCol.addView(toolboxCard, UiKit.matchWrap(this, 12));

            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.addView(sectionLabel("快捷开关 · 模型与偏好设置"), UiKit.matchWrap(this, 0));
            rightCol.addView(toggles, UiKit.matchWrap(this, 6));
            rightCol.addView(menu, UiKit.matchWrap(this, 12));
            rightCol.addView(permReadyContainer, UiKit.matchWrap(this, 12));

            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f);
            lLp.rightMargin = UiKit.dp(this, 14);
            columns.addView(leftCol, lLp);
            columns.addView(rightCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f));
            body.addView(columns, UiKit.matchWrap(this, 14));
        } else {
            body.addView(sectionLabel("高频执行 · 今日工作台"), UiKit.matchWrap(this, 10));
            body.addView(dashboardContainer, UiKit.matchWrap(this, 6));
            body.addView(toolboxCard, UiKit.matchWrap(this, 12));
            body.addView(sectionLabel("快捷开关 · 模型与偏好设置"), UiKit.matchWrap(this, 16));
            body.addView(toggles, UiKit.matchWrap(this, 6));
            body.addView(menu, UiKit.matchWrap(this, 12));
            body.addView(permReadyContainer, UiKit.matchWrap(this, 12));
        }

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body, twoCol ? 980 : 680);
        setContentView(sv);
        MainActivity.showLastCrashIfAny(this);
    }

    private TextView sectionLabel(String title) {
        TextView tv = UiKit.text(this, title, 12f, UiKit.textMuted(this), true);
        tv.setPadding(UiKit.dp(this, 4), 0, UiKit.dp(this, 4), 0);
        return tv;
    }

    @Override
    protected void onResume() {
        super.onResume();
        a11yPollCount = 0;
        UiKit.syncRecentsVisibility(this);
        refreshToggleStates();
        refreshAllHomeSections();

        // 后台异步核验本地持久化文件（不阻塞首屏渲染）
        LocalDataStore.syncOnStartupAsync(this, restored -> {
            if (restored && !isFinishing() && !isDestroyed()) {
                refreshToggleStates();
                refreshAllHomeSections();
                Toast.makeText(this, "✅ 已从本地持久化文件自动恢复数据", Toast.LENGTH_LONG).show();
            }
        });

        // 节流刷新看门狗、桌面小部件与每日提醒闹钟（跨天或间隔 >= 5 分钟才重新调度）
        long now = System.currentTimeMillis();
        String todayKey = EbbinghausCalendar.todayKey(now, ReviewCalendarStore.loadConfig(this).dayCutoffHour);
        if (!todayKey.equals(lastBgScheduleDayKey) || now - lastBgScheduleCheckMs >= BG_SCHEDULE_THROTTLE_MS) {
            lastBgScheduleDayKey = todayKey;
            lastBgScheduleCheckMs = now;
            A11yWatchdog.schedule(this);
            ReviewWidgetProvider.refreshAll(this);
            ReviewReminderReceiver.reschedule(this);
        }

        PhraseDockManager.syncWithPreference(getApplicationContext());
        KeepAliveForegroundService.syncWithPreference(getApplicationContext());
        startLiveTicks();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (permWizardContainer != null) permWizardContainer.removeCallbacks(a11yRefreshTask);
        if (dashboardContainer != null) dashboardContainer.removeCallbacks(liveDashboardTick);
        if (tvToolTimerSub != null) tvToolTimerSub.removeCallbacks(liveTimerTileTick);
    }

    private void startLiveTicks() {
        if (dashboardContainer != null) {
            dashboardContainer.removeCallbacks(liveDashboardTick);
            dashboardContainer.postDelayed(liveDashboardTick, LIVE_DASHBOARD_INTERVAL_MS);
        }
        scheduleTimerTileTick();
    }

    private void scheduleTimerTileTick() {
        if (tvToolTimerSub == null) return;
        tvToolTimerSub.removeCallbacks(liveTimerTileTick);
        if (ModuleTimerManager.isActive()) {
            tvToolTimerSub.postDelayed(liveTimerTileTick, LIVE_TIMER_INTERVAL_MS);
        }
    }

    private void refreshAllHomeSections() {
        renderDashboard();
        renderPermissions();
        refreshToolboxSummary();
        refreshMenuSummaries();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            Intent send = new Intent(this, MainActivity.class);
            send.setAction(Intent.ACTION_SEND);
            send.setType("image/*");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.setClipData(ClipData.newRawUri("image", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(send);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PermissionHelper.REQ_LEGACY_STORAGE) {
            renderPermissions();
            LocalDataStore.syncOnStartupAsync(this, restored -> {
                if (restored && !isFinishing() && !isDestroyed()) {
                    refreshToggleStates();
                    refreshAllHomeSections();
                    Toast.makeText(this, "✅ 已从本地持久化文件自动恢复数据", Toast.LENGTH_LONG).show();
                } else if (!isFinishing() && !isDestroyed()) {
                    renderPermissions();
                }
            });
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

    private void onKeepAliveChanged(boolean checked) {
        if (syncingUi) return;
        sp.edit().putBoolean(MainActivity.KEY_KEEP_ALIVE_FGS, checked).apply();
        KeepAliveForegroundService.syncWithPreference(getApplicationContext());
        LocalDataStore.saveAsync(this);
    }

    private void onHideRecentsChanged(boolean checked) {
        if (syncingUi) return;
        sp.edit().putBoolean(MainActivity.KEY_HIDE_FROM_RECENTS, checked).apply();
        UiKit.syncRecentsVisibility(this);
        LocalDataStore.saveAsync(this);
        if (checked) {
            Toast.makeText(this, "已隐藏多任务卡片（外接键盘 Alt+Tab 将无法切回本应用）", Toast.LENGTH_LONG).show();
        }
    }

    private void refreshToggleStates() {
        syncingUi = true;
        if (swAltA != null) swAltA.setChecked(sp.getBoolean(MainActivity.KEY_ENABLE_ALT_A, true));
        if (swPhraseDock != null) swPhraseDock.setChecked(sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true));
        if (swKeepAlive != null) swKeepAlive.setChecked(sp.getBoolean(MainActivity.KEY_KEEP_ALIVE_FGS, true));
        if (swHideRecents != null) swHideRecents.setChecked(sp.getBoolean(MainActivity.KEY_HIDE_FROM_RECENTS, false));
        syncingUi = false;
    }

    // ---------------- 常用工具箱（3×2） ----------------

    private LinearLayout buildToolboxCard() {
        LinearLayout card = UiKit.card(this);
        card.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(UiKit.text(this, "常用工具箱", 14.5f, UiKit.textMain(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(UiKit.text(this, "即点即用", 11.5f, UiKit.textMuted(this), false));
        card.addView(header);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);

        View tGallery = buildToolTile(UiKit.ICON_GALLERY, UiKit.blueSoftBg(this), UiKit.blueText(this),
                "图库识字 / 标注", "选本地图片提字或遮框", v -> openGalleryPicker());
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        gLp.rightMargin = UiKit.dp(this, 8);
        row1.addView(tGallery, gLp);

        View tHistory = buildToolTile(UiKit.ICON_HISTORY, UiKit.violetSoftBg(this), UiKit.violetText(this),
                "最近识别回看", "误关核对浮窗可秒回看", v -> openLatestOcrHistory());
        tvToolHistorySub = (TextView) tHistory.getTag();
        row1.addView(tHistory, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row1, UiKit.matchWrap(this, 10));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);

        View tAiChat = buildToolTile(UiKit.ICON_SPARKLE, UiKit.amberSoftBg(this), UiKit.amberText(this),
                "AI 速问", "多轮问答 · 实测模型连通性", v -> startActivity(new Intent(this, AiChatActivity.class)));
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        aLp.rightMargin = UiKit.dp(this, 8);
        row2.addView(tAiChat, aLp);

        View tVocab = buildToolTile(UiKit.ICON_BOOK, UiKit.roseSoftBg(this), UiKit.roseText(this),
                "生词速记本", "英语发音 · 遮挡自测 · 导出", v -> startActivity(new Intent(this, VocabActivity.class)));
        tvToolVocabSub = (TextView) tVocab.getTag();
        row2.addView(tVocab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row2, UiKit.matchWrap(this, 8));

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);

        View tClean = buildToolTile(UiKit.ICON_CLEAN, UiKit.greenSoftBg(this), UiKit.greenText(this),
                "净化剪贴板", "去重复公式与 PDF 来源", v -> ClipboardCleanActivity.cleanCurrentClipboardNow(this, false));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp.rightMargin = UiKit.dp(this, 8);
        row3.addView(tClean, cLp);

        View tTimer = buildToolTile(UiKit.ICON_STOPWATCH, UiKit.cyanSoftBg(this), UiKit.cyanText(this),
                "行测模块掐表", "资料 · 言语 · 判断 · 秒表", v -> showModuleTimerQuickDialog());
        tvToolTimerSub = (TextView) tTimer.getTag();
        row3.addView(tTimer, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row3, UiKit.matchWrap(this, 8));

        return card;
    }

    private View buildToolTile(int iconType, String badgeBg, String badgeFg,
                               String title, String sub, View.OnClickListener l) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.HORIZONTAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        int p = UiKit.dp(this, 10);
        tile.setPadding(p, p, p, p);
        tile.setBackground(UiKit.rippleBg(this, UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.border(this)), 10));
        tile.setOnClickListener(l);

        View badge = UiKit.iconBadge(this, iconType, badgeBg, badgeFg, 32, 9);
        LinearLayout.LayoutParams bLp = (LinearLayout.LayoutParams) badge.getLayoutParams();
        bLp.rightMargin = UiKit.dp(this, 9);
        tile.addView(badge, bLp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView tvTitle = UiKit.text(this, title, 13f, UiKit.textMain(this), true);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(tvTitle);

        TextView tvSub = UiKit.text(this, sub, 11f, UiKit.textSub(this), false);
        tvSub.setSingleLine(true);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(tvSub, UiKit.matchWrap(this, 1));

        tile.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tile.setTag(tvSub);
        return tile;
    }

    private void openGalleryPicker() {
        try {
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.setType("image/*");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(pick, "选择图片进行识字或遮挡标注"), REQ_PICK_IMAGE);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开图库选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void openLatestOcrHistory() {
        if (OcrHistoryStore.count() <= 0) {
            Toast.makeText(this, "暂无最近识别记录，可先截屏或从图库选图识字", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, MainActivity.class);
        i.putExtra(MainActivity.EXTRA_REOPEN_HISTORY, true);
        startActivity(i);
    }

    private void refreshToolboxSummary() {
        if (tvToolHistorySub != null) {
            int cnt = OcrHistoryStore.count();
            OcrHistoryStore.Entry latest = OcrHistoryStore.getLatest();
            if (cnt > 0 && latest != null) {
                tvToolHistorySub.setText("暂存 " + cnt + " 条 · " + OcrHistoryStore.formatTimeAgo(latest.timestampMs));
                tvToolHistorySub.setTextColor(Color.parseColor(UiKit.violetText(this)));
            } else {
                tvToolHistorySub.setText("误关核对浮窗可秒回看");
                tvToolHistorySub.setTextColor(Color.parseColor(UiKit.textSub(this)));
            }
        }
        if (tvToolVocabSub != null) {
            int total = VocabStore.countTotal(this);
            if (total > 0) {
                int learning = VocabStore.countLearning(this);
                tvToolVocabSub.setText("待复习 " + learning + " 词 · 共 " + total + " 词");
                tvToolVocabSub.setTextColor(Color.parseColor(UiKit.roseText(this)));
            } else {
                tvToolVocabSub.setText("英语发音 · 遮挡自测 · 导出");
                tvToolVocabSub.setTextColor(Color.parseColor(UiKit.textSub(this)));
            }
        }
        refreshTimerTileText();
    }

    private void refreshTimerTileText() {
        if (tvToolTimerSub == null) return;
        if (ModuleTimerManager.isActive()) {
            tvToolTimerSub.setText(ModuleTimerManager.getDetailStatus());
            tvToolTimerSub.setTextColor(Color.parseColor(UiKit.cyanText(this)));
        } else {
            tvToolTimerSub.setText("资料 · 言语 · 判断 · 秒表");
            tvToolTimerSub.setTextColor(Color.parseColor(UiKit.textSub(this)));
        }
    }

    private void showModuleTimerQuickDialog() {
        if (ModuleTimerManager.isActive()) {
            int q = ModuleTimerManager.getQuestionCount();
            boolean paused = ModuleTimerManager.isPaused();
            String[] items = {
                    "✓ 记 1 题（已做 " + q + " 题）",
                    paused ? "▶ 继续计时" : "⏸ 暂停计时",
                    "⏹ 结束本次掐表",
                    "⚙️ 管理模块预设..."
            };
            String[] subs = {
                    "实时计算单题平均用时",
                    paused ? "从暂停处继续模块计时" : "临时离开时暂停计时",
                    "结束并弹出本轮用时汇总",
                    "自定义模块名称与倒计时分钟数"
            };
            UiKit.showOptionListDialog(this, "⏱ " + ModuleTimerManager.getDetailStatus(), items, subs, which -> {
                if (which == 0) {
                    ModuleTimerManager.recordQuestion(this);
                } else if (which == 1) {
                    ModuleTimerManager.togglePause(this);
                } else if (which == 2) {
                    ModuleTimerManager.stop(this);
                } else {
                    startActivity(new Intent(this, HealthSettingsActivity.class));
                }
                refreshToolboxSummary();
                scheduleTimerTileTick();
            });
            return;
        }

        final List<ModuleTimerManager.ModulePreset> presets = ModuleTimerManager.loadPresets(this);
        String[] items = new String[presets.size() + 1];
        String[] subs = new String[presets.size() + 1];
        for (int i = 0; i < presets.size(); i++) {
            ModuleTimerManager.ModulePreset p = presets.get(i);
            items[i] = p.minutes > 0 ? (p.name + "（" + p.minutes + " 分钟）") : (p.name + "（正向秒表）");
            subs[i] = p.minutes > 0 ? "悬浮球角标与进度条实时同步" : "自由计时，支持 +1 题计算均时";
        }
        items[presets.size()] = "⚙️ 自定义模块预设...";
        subs[presets.size()] = "前往设置页增删或调整模块时长";

        UiKit.showOptionListDialog(this, "⏱ 选择行测 / 技能模块掐表", items, subs, which -> {
            if (which == presets.size()) {
                startActivity(new Intent(this, HealthSettingsActivity.class));
            } else {
                ModuleTimerManager.ModulePreset p = presets.get(which);
                ModuleTimerManager.start(this, p.name, p.minutes);
                refreshToolboxSummary();
                scheduleTimerTileTick();
            }
        });
    }

    // ---------------- 动态菜单摘要 ----------------

    private void refreshMenuSummaries() {
        if (tvOcrMenuSub != null) {
            OcrRouter.Config cfg = OcrRouter.loadConfig(this);
            if (!cfg.hasAnyConfiguredProvider()) {
                tvOcrMenuSub.setText("⚠️ 尚未配置 API Key · 点击填写后即可截屏提字");
                tvOcrMenuSub.setTextColor(Color.parseColor(UiKit.amberText(this)));
            } else {
                boolean autoFallback = sp.getBoolean(MainActivity.KEY_AUTO_FALLBACK, true);
                List<OcrRouter.Route> cands = OcrRouter.buildCandidateRoutes(cfg, autoFallback);
                if (cands.isEmpty()) {
                    tvOcrMenuSub.setText("⚠️ 当前无可用识图模型 · 点击检查渠道配置");
                    tvOcrMenuSub.setTextColor(Color.parseColor(UiKit.amberText(this)));
                } else {
                    String primary = cands.get(0).shortLabel;
                    int backups = Math.max(0, cands.size() - 1);
                    tvOcrMenuSub.setText("主力 " + primary
                            + (backups > 0 ? " · 备用 " + backups + " 条" : "")
                            + " · API Key 与模型排序");
                    tvOcrMenuSub.setTextColor(Color.parseColor(UiKit.textSub(this)));
                }
            }
        }

        if (tvPromptMenuSub != null) {
            String roleShort = OcrRouter.getExplainRoleShort(this, OcrRouter.loadExplainRole(this));
            int sceneCount = PromptStore.loadChatScenes(this).size();
            int quickCount = PromptStore.loadQuickPrompts(this).size();
            tvPromptMenuSub.setText("当前角色：" + roleShort + " · " + sceneCount + " 个场景 · " + quickCount + " 条指令");
        }

        if (tvPhraseMenuSub != null) {
            int count = PhraseStore.load(this).size();
            tvPhraseMenuSub.setText("已存 " + count + " 条 · 悬浮球与 Alt+Q 键盘快捷唤出");
        }
    }

    // ---------------- 备考仪表盘 ----------------

    private static long currentTodayMidnightMs() {
        Calendar c = Calendar.getInstance();
        return CountdownStore.Event.midnightMillis(
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private void renderDashboard() {
        if (dashboardContainer == null) return;
        dashboardContainer.removeAllViews();

        LinearLayout card = UiKit.card(this);

        // 1. 主考试倒数日区（仅解析/加载一次列表，优化次要节点语义）
        long todayMid = currentTodayMidnightMs();
        List<CountdownStore.Event> allEvents = CountdownStore.load(this);
        CountdownStore.Event primaryExam = CountdownStore.pickPrimaryEvent(allEvents, todayMid);

        LinearLayout examWrap = new LinearLayout(this);
        examWrap.setOrientation(LinearLayout.VERTICAL);
        examWrap.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 4));
        examWrap.setBackground(UiKit.rippleBg(this, null, 10));
        examWrap.setOnClickListener(v -> startActivity(new Intent(this, CountdownActivity.class)));

        LinearLayout examRow = new LinearLayout(this);
        examRow.setOrientation(LinearLayout.HORIZONTAL);
        examRow.setGravity(Gravity.CENTER_VERTICAL);

        if (primaryExam != null) {
            int days = primaryExam.daysLeftAt(todayMid);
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

            // 备考进度条（去除与右上角大字重复的剩余天数，改为已坚持天数与起始日）
            int pct = primaryExam.progressPercentAt(todayMid);
            if (pct >= 0) {
                int studiedDays = Math.max(0, primaryExam.elapsedStudyDaysAt(todayMid));
                LinearLayout progInfo = new LinearLayout(this);
                progInfo.setOrientation(LinearLayout.HORIZONTAL);
                progInfo.addView(UiKit.text(this,
                                "备考进度 " + pct + "% · 已坚持 " + studiedDays + " 天（起于 " + primaryExam.startDateText() + "）",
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

            // 次要目标节点：早于主目标或 ≤ 30 天用琥珀色「近期节点」，否则中性「后续目标」
            CountdownStore.Event secondary = CountdownStore.pickSecondaryUpcoming(allEvents, primaryExam.id, todayMid);
            if (secondary != null) {
                boolean imminent = CountdownStore.isImminentSecondaryNode(primaryExam, secondary, todayMid);
                TextView tvSubNode = UiKit.text(this,
                        (imminent ? "📌 近期节点：" : "🗓 后续目标：")
                                + secondary.name + " · " + CountdownStore.daysLabelAt(secondary, todayMid),
                        11.5f,
                        imminent ? UiKit.amberText(this) : UiKit.textSub(this),
                        imminent);
                tvSubNode.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 4), UiKit.dp(this, 8), UiKit.dp(this, 4));
                tvSubNode.setBackground(UiKit.rounded(
                        this,
                        imminent ? UiKit.amberSoftBg(this) : UiKit.bgSubtle(this),
                        8,
                        imminent ? UiKit.amberSoftStroke(this) : UiKit.border(this)));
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
        sepLp.topMargin = UiKit.dp(this, 8);
        sepLp.bottomMargin = UiKit.dp(this, 8);
        card.addView(sep);

        // 2. 今日专注概览 + 每日目标进度条 + 休闲/模考免打扰快捷切换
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
        focusInfo.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 2));
        focusInfo.setBackground(UiKit.rippleBg(this, null, 10));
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
            LinearLayout.LayoutParams tvGLp = UiKit.matchWrap(this, 7);
            tvGLp.leftMargin = UiKit.dp(this, 4);
            card.addView(tvGoal, tvGLp);

            CountdownActivity.SlimProgressBar goalBar = new CountdownActivity.SlimProgressBar(
                    this, ratio,
                    Color.parseColor(reached ? "#16A34A" : UiKit.BLUE),
                    Color.parseColor(UiKit.bgSubtle(this)));
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 5));
            gLp.topMargin = UiKit.dp(this, 4);
            gLp.leftMargin = UiKit.dp(this, 4);
            gLp.rightMargin = UiKit.dp(this, 4);
            card.addView(goalBar, gLp);
        }

        // 3. 今日艾宾浩斯复习日期紧凑摘要（轻量纯提醒，可开关）
        ReviewCalendarStore.Config revCfg = ReviewCalendarStore.loadConfig(this);
        if (revCfg.showOnHome) {
            View revSep = UiKit.hairline(this, 0);
            LinearLayout.LayoutParams rSepLp = (LinearLayout.LayoutParams) revSep.getLayoutParams();
            rSepLp.topMargin = UiKit.dp(this, 10);
            rSepLp.bottomMargin = UiKit.dp(this, 8);
            card.addView(revSep);

            String todayRevKey = EbbinghausCalendar.todayKey(System.currentTimeMillis(), revCfg.dayCutoffHour);
            List<EbbinghausCalendar.ReviewDateEntry> revEntries = EbbinghausCalendar.computeReviewDates(
                    todayRevKey, revCfg.intervals, revCfg.startDateKey, false);
            TreeMap<String, String> revMemos = ReviewCalendarStore.loadMemos(this);

            LinearLayout revWrap = new LinearLayout(this);
            revWrap.setOrientation(LinearLayout.VERTICAL);
            revWrap.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 2));
            revWrap.setBackground(UiKit.rippleBg(this, null, 10));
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
        } else {
            View revSep = UiKit.hairline(this, 0);
            LinearLayout.LayoutParams rSepLp = (LinearLayout.LayoutParams) revSep.getLayoutParams();
            rSepLp.topMargin = UiKit.dp(this, 10);
            rSepLp.bottomMargin = UiKit.dp(this, 6);
            card.addView(revSep);

            LinearLayout revCompact = new LinearLayout(this);
            revCompact.setOrientation(LinearLayout.HORIZONTAL);
            revCompact.setGravity(Gravity.CENTER_VERTICAL);
            revCompact.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 2));
            revCompact.setBackground(UiKit.rippleBg(this, null, 10));
            revCompact.setOnClickListener(v -> startActivity(new Intent(this, ReviewCalendarActivity.class)));
            revCompact.addView(UiKit.text(this, "📅 艾宾浩斯复习日历（已折叠今日摘要）", 12.5f, UiKit.textSub(this), false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            revCompact.addView(UiKit.text(this, "设置 ›", 12f, UiKit.blueText(this), true));
            card.addView(revCompact);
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

    // ---------------- 权限向导 & 紧凑备份状态条 ----------------

    private void renderPermissions() {
        if (permWizardContainer == null || permReadyContainer == null) return;
        permWizardContainer.removeCallbacks(a11yRefreshTask);
        permWizardContainer.removeAllViews();
        permReadyContainer.removeAllViews();

        final boolean overlayOk = PermissionHelper.isOverlayGranted(this);
        final boolean a11yRunning = ShortcutAccessibilityService.isRunning();
        final boolean a11ySettingOn = PermissionHelper.isA11yEnabled(this);
        final boolean storageOk = PermissionHelper.isStorageGranted(this);
        final boolean batteryOk = A11yWatchdog.isIgnoringBatteryOptimizations(this);

        if (overlayOk && a11yRunning && storageOk && batteryOk) {
            permWizardContainer.setVisibility(View.GONE);
            permReadyContainer.setVisibility(View.VISIBLE);

            LinearLayout bar = UiKit.card(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
            bar.setBackground(UiKit.rippleBg(this, UiKit.rounded(this, UiKit.bgCard(this), 14, UiKit.border(this)), 14));
            bar.setOnClickListener(v -> showBackupQuickDialog());

            View shield = UiKit.iconBadge(this, UiKit.ICON_SHIELD_OK, UiKit.greenSoftBg(this), UiKit.greenText(this), 34, 10);
            LinearLayout.LayoutParams sLp = (LinearLayout.LayoutParams) shield.getLayoutParams();
            sLp.rightMargin = UiKit.dp(this, 10);
            bar.addView(shield, sLp);

            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.addView(UiKit.text(this, "权限已就绪 · 自动加密备份开启", 13.5f, UiKit.textMain(this), true));
            TextView tvBackupMeta = UiKit.text(
                    this,
                    "最近同步：" + LocalDataStore.getLastBackupSummary(this) + " · Documents/Shuatidazi",
                    11.5f, UiKit.textSub(this), false);
            tvBackupMeta.setSingleLine(true);
            tvBackupMeta.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(tvBackupMeta, UiKit.matchWrap(this, 1));
            bar.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            bar.addView(UiKit.text(this, "备份 ›", 12f, UiKit.blueText(this), true));
            permReadyContainer.addView(bar);
            return;
        }

        permReadyContainer.setVisibility(View.GONE);
        permWizardContainer.setVisibility(View.VISIBLE);

        LinearLayout card = UiKit.card(this);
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
                permWizardContainer.postDelayed(a11yRefreshTask, 1200);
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

        LinearLayout.LayoutParams wizLp = UiKit.matchWrap(this, 0);
        wizLp.bottomMargin = UiKit.dp(this, 12);
        permWizardContainer.addView(card, wizLp);
    }

    private void showBackupQuickDialog() {
        String[] items = {
                "立即同步到本地备份",
                "从本地持久化文件恢复",
                "导出 / 导入跨设备加密备份..."
        };
        String[] subs = {
                "写出最新数据至 " + LocalDataStore.getDisplayPath(),
                "读取本地备份覆盖恢复配置、常用语、生词与倒数日",
                "前往文字识别设置页使用口令加密导出或导入文件"
        };
        UiKit.showOptionListDialog(this, "💾 本地数据备份与恢复", items, subs, which -> {
            if (which == 0) {
                LocalDataStore.saveNowAsync(this, ok -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, ok ? "✅ 已同步到本地持久化备份" : "同步失败，请检查存储权限", Toast.LENGTH_SHORT).show();
                    renderPermissions();
                });
            } else if (which == 1) {
                UiKit.showConfirmDialog(
                        this,
                        "确认从本地备份恢复？",
                        "将读取 " + LocalDataStore.getDisplayPath() + " 覆盖当前本地配置、常用语、生词本与倒数日。",
                        "立即恢复",
                        false,
                        () -> LocalDataStore.forceRestoreFromDiskAsync(this, ok -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (ok) {
                                refreshToggleStates();
                                refreshAllHomeSections();
                                Toast.makeText(this, "✅ 已从本地备份恢复数据", Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(this, "未找到可用的本地备份文件", Toast.LENGTH_SHORT).show();
                            }
                        }));
            } else {
                startActivity(new Intent(this, OcrSettingsActivity.class));
            }
        });
    }

    private void onA11yReconnectClick() {
        if (PermissionHelper.canSelfEnable(this) && PermissionHelper.restartA11yService(this)) {
            Toast.makeText(this, "⏳ 正在重新连接无障碍服务...", Toast.LENGTH_SHORT).show();
            a11yPollCount = 0;
            permWizardContainer.postDelayed(a11yRefreshTask, 600);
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

    private View menuRow(int iconType, String badgeBg, String badgeFg,
                         String title, String sub, final Class<?> target) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        row.setBackground(UiKit.rippleBg(this, null, 10));

        View badge = UiKit.iconBadge(this, iconType, badgeBg, badgeFg, 36, 10);
        LinearLayout.LayoutParams bLp = (LinearLayout.LayoutParams) badge.getLayoutParams();
        bLp.rightMargin = UiKit.dp(this, 12);
        row.addView(badge, bLp);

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
        return UiKit.hairline(this, 60);
    }
}

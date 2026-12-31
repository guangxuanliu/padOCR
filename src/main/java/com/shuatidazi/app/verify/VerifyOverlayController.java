package com.shuatidazi.app.verify;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.AiChatActivity;
import com.shuatidazi.app.AiTargetStore;
import com.shuatidazi.app.ModelStore;
import com.shuatidazi.app.OcrHistoryStore;
import com.shuatidazi.app.OcrRouter;
import com.shuatidazi.app.OcrSettingsActivity;
import com.shuatidazi.app.PhraseManagerActivity;
import com.shuatidazi.app.PhraseStore;
import com.shuatidazi.app.PromptManagerActivity;
import com.shuatidazi.app.TtsHelper;
import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.VocabActivity;
import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.model.EncodedImage;
import com.shuatidazi.app.model.PromptTemplates;

import java.net.HttpURLConnection;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 识别结果核对浮窗协调器：
 * - 点词选取已拆至 {@link VerifyTapWordController}；
 * - 流式 AI 讲解与原生 Markdown/公式渲染已拆至 {@link VerifyExplainController}；
 * - 生词本联动与横幅已拆至 {@link VerifyVocabController}；
 * - 拖拽、最小化贴边、缩放与返回兼容已拆至 {@link VerifyWindowGestureHelper}。
 */
public final class VerifyOverlayController {
    private final Context ctx;
    private final String initialText;
    private final EncodedImage cachedImage;
    private final OcrRouter.Config cfg;
    private int screenW;
    private int screenH;
    private int statusBarH;
    private final VerifyWindowHost.FloatingController controller;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final boolean dark;

    private String currentShort;
    private String currentRouteKey;
    private int currentRole;
    private AiTargetStore.Target currentAiTarget;
    private String lastStatusCopy = "";
    private String lastSyncedText;
    private boolean textModified = false;
    private boolean suppressTextWatcher = false;
    private volatile boolean isRetrying = false;
    private volatile boolean dismissed = false;
    private boolean minimized = false;
    private final int[] savedExpandedBounds;
    private String activePopupTag = "";
    private final AtomicReference<HttpURLConnection> activeRetryConnRef = new AtomicReference<>();

    private final LinkedHashSet<String> appliedPhraseContents = new LinkedHashSet<>();
    private final Deque<String> phraseUndoStack = new ArrayDeque<>();
    private int savedCursorStart = -1;
    private int savedCursorEnd = -1;

    private VerifyTapWordController tapWordController;
    private VerifyExplainController explainController;
    private VerifyVocabController vocabController;

    // 主要 UI 引用
    private FrameLayout rootContainer;
    private LinearLayout card;
    private TextView minimizedPill;
    private LinearLayout header;
    private TextView tvModelChip;
    private Button btnMergeLines;
    private Button btnHistory;
    private Button btnRoleChip;
    private LinearLayout englishGroup;
    private Button btnTapWord;
    private Button btnAddVocab;
    private LinearLayout retryStatusBar;
    private TextView tvRetryStatus;
    private Button btnSwitchFallback;
    private Button btnCopyStatus;
    private EditText etResult;
    private View phraseBarDivider;
    private LinearLayout phraseBar;
    private Button btnAllPhrases;
    private LinearLayout phraseChipRow;
    private VerifyModelDrawer modelDrawer;
    private FrameLayout popupOverlay;
    private LinearLayout popupHeaderSlot;
    private VerifyWindowGestureHelper.MaxHeightScrollView popupScroll;
    private LinearLayout popupList;
    private LinearLayout popupFooterSlot;
    private VerifyPopupHelper.PopupSlots popupSlots;
    private TextView tvCount;
    private String lastCountStatus = "已复制";
    private int lastCountLen = 0;
    private int footerTier = -1;
    private Button btnExplain;
    private Button btnAiStudio;
    private Button btnAiChat;
    private Button btnShare;
    private Button btnCopyOnly;
    private Button btnFooterMore;
    private View resizeGrip;

    public VerifyOverlayController(
            Context ctx,
            String initialText,
            OcrRouter.Route usedRoute,
            EncodedImage cachedImage,
            OcrRouter.Config cfg,
            int screenW,
            int screenH,
            int statusBarH,
            VerifyWindowHost.FloatingController controller) {
        this.ctx = ctx;
        this.initialText = initialText == null ? "" : initialText;
        this.lastSyncedText = this.initialText;
        this.cachedImage = cachedImage;
        this.cfg = cfg;
        this.screenW = screenW;
        this.screenH = screenH;
        this.statusBarH = statusBarH;
        this.controller = controller;
        this.dark = UiKit.isDark(ctx);

        this.currentShort = usedRoute != null ? usedRoute.shortLabel : "选模型";
        this.currentRouteKey = usedRoute != null ? usedRoute.routeKey : "";
        this.currentRole = OcrRouter.loadExplainRole(ctx);
        this.currentAiTarget = AiTargetStore.load(ctx);
        this.savedExpandedBounds = new int[]{
                controller.getX(), controller.getY(), controller.getWidth(), controller.getHeight()
        };
        initSubControllers();
    }

    private void initSubControllers() {
        vocabController = new VerifyVocabController(ctx, mainHandler, new VerifyVocabController.Callbacks() {
            @Override public String getCandidateWord() {
                return com.shuatidazi.app.VocabStore.normalizeWord(
                        explainController.isShowing() ? explainController.getLastSource() : getSelectedOrAll());
            }
            @Override public boolean isExplainShowing() { return explainController.isShowing(); }
            @Override public boolean isExplaining() { return explainController.isExplaining(); }
            @Override public boolean isTapWordMode() { return tapWordController.isActive(); }
            @Override public boolean hasTapSelection() { return tapWordController.hasSelection(); }
            @Override public boolean isDismissed() { return dismissed; }
            @Override public String getLastExplainSource() { return explainController.getLastSource(); }
            @Override public String getLastExplainResult() { return explainController.getLastResult(); }
            @Override public Button getAddVocabButton() { return btnAddVocab; }
            @Override public Button getTapVocabButton() { return tapWordController.getVocabButton(); }
            @Override public void requestTapWordMode() { setTapWordMode(true); }
            @Override public void exitExplainAndTapWordMode() { explainController.exit(); setTapWordMode(true); }
            @Override public void launchVocabExplain(String word) { explainController.launch(OcrRouter.EXPLAIN_MODE_VOCAB, word); }
            @Override public void refreshTapChipStyles() { tapWordController.refreshChipStyles(); }
            @Override public void openVocabBook() { VerifyOverlayController.this.openVocabBook(); }
            @Override public void showPopup(String tag) { showPopupOverlay(tag); }
            @Override public void hidePopup() { hidePopupOverlay(); }
            @Override public void hideModelDrawer() { if (modelDrawer != null) modelDrawer.hide(); }
            @Override public VerifyPopupHelper.PopupSlots getPopupSlots() { return popupSlots; }
            @Override public void attachFocusGuard(EditText et) { attachEditableFocusGuard(et, false); }
        });

        tapWordController = new VerifyTapWordController(ctx, new VerifyTapWordController.Callbacks() {
            @Override public String getSourceText() { return etResult != null ? etResult.getText().toString() : ""; }
            @Override public void onSelectionChanged() { vocabController.refreshButtons(); }
            @Override public void onVocabClick(View anchor) { vocabController.handleClick(anchor); }
            @Override public void onVocabLongClick() {
                String cand = com.shuatidazi.app.VocabStore.normalizeWord(
                        explainController.isShowing() ? explainController.getLastSource() : getSelectedOrAll());
                vocabController.showQuickEditor(cand);
            }
        });

        explainController = new VerifyExplainController(
                ctx, cfg, mainHandler,
                overlayChromeBg(), overlayNeutralPillBg(), overlayNeutralPillStroke(), overlayDividerColor(),
                new VerifyExplainController.Callbacks() {
                    @Override public void onBeforeLaunch() { clearEditorFocus(); }
                    @Override public String getSourceTextForExplain() { return getSelectedOrAll(); }
                    @Override public String getCurrentRouteKey() { return currentRouteKey; }
                    @Override public int getCurrentRole() { return currentRole; }
                    @Override public boolean isDismissed() { return dismissed; }
                    @Override
                    public void onPanelShown() {
                        if (btnMergeLines != null) btnMergeLines.setVisibility(View.GONE);
                        if (etResult != null) etResult.setVisibility(View.GONE);
                        tapWordController.setVisible(false);
                        updatePhraseBarVisibility();
                        if (btnExplain != null) btnExplain.setText("返回原文");
                        if (btnAiChat != null) btnAiChat.setText("追问");
                        vocabController.refreshButtons();
                    }
                    @Override
                    public void onPanelHidden() {
                        if (btnMergeLines != null) btnMergeLines.setVisibility(View.VISIBLE);
                        if (tapWordController.isActive()) {
                            tapWordController.setVisible(true);
                            if (etResult != null) etResult.setVisibility(View.GONE);
                        } else {
                            if (etResult != null) etResult.setVisibility(View.VISIBLE);
                            tapWordController.setVisible(false);
                        }
                        updatePhraseBarVisibility();
                        if (btnExplain != null) btnExplain.setText("译/释");
                        if (btnAiChat != null) btnAiChat.setText("AI 对话");
                        vocabController.refreshButtons();
                    }
                    @Override
                    public void onExplainCompleted(String src, int mode, String result) {
                        vocabController.syncAfterExplain(src, mode, result);
                        vocabController.refreshButtons();
                    }
                    @Override
                    public void onMissingGeneralRoute() {
                        vocabController.showBanner(false, true, "请先配置至少一个通用模型才能使用 AI 讲解",
                                null, null, null, null, 4000L);
                    }
                    @Override
                    public void onExplainFailedWithoutOutput(String errMsg, OcrRouter.Route fallbackGeneral, int mode, String src) {
                        vocabController.showBanner(false, true, errMsg,
                                fallbackGeneral != null ? ("换 " + fallbackGeneral.shortLabel) : null,
                                fallbackGeneral != null ? () -> {
                                    currentRouteKey = fallbackGeneral.routeKey;
                                    currentShort = fallbackGeneral.shortLabel;
                                    tvModelChip.setText(currentShort + " ▾");
                                    modelDrawer.updateCurrentRoute(currentRouteKey);
                                    explainController.launch(mode, src);
                                } : null,
                                null, null, 6000L);
                    }
                    @Override
                    public void onModelHighlightsDirty() {
                        if (modelDrawer != null) modelDrawer.refreshHighlights();
                    }
                });
    }

    public View buildView() {
        rootContainer = new FrameLayout(ctx) {
            private int consumedKeyCode = 0;
            private int consumedConfirmKeyCode = 0;
            private Object backInvokedCallback = null;

            @Override
            public boolean dispatchKeyEventPreIme(KeyEvent event) {
                if (handleWindowKey(event)) return true;
                return super.dispatchKeyEventPreIme(event);
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (handleWindowKey(event)) return true;
                return super.dispatchKeyEvent(event);
            }

            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                if (ev != null && ev.getActionMasked() == MotionEvent.ACTION_UP
                        && !minimized && !dismissed && !controller.isFocusable()) {
                    post(() -> {
                        if (!minimized && !dismissed && !controller.isFocusable()) {
                            controller.setFocusable(true);
                            View focused = findFocus();
                            if (card != null && !(focused instanceof EditText)) {
                                card.requestFocus();
                            }
                        }
                    });
                }
                return super.dispatchTouchEvent(ev);
            }

            @Override
            protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                if (!minimized && card != null && controller.isFocusable()) {
                    card.requestFocus();
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    backInvokedCallback = VerifyWindowGestureHelper.Api33BackCompat.register(
                            this, VerifyOverlayController.this::handleEscape);
                }
            }

            @Override
            protected void onDetachedFromWindow() {
                if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
                    VerifyWindowGestureHelper.Api33BackCompat.unregister(this, backInvokedCallback);
                    backInvokedCallback = null;
                }
                super.onDetachedFromWindow();
            }

            @Override
            protected void onConfigurationChanged(android.content.res.Configuration newConfig) {
                super.onConfigurationChanged(newConfig);
                post(VerifyOverlayController.this::onOverlayConfigChanged);
            }

            private boolean handleWindowKey(KeyEvent event) {
                if (event == null || minimized || dismissed) return false;
                int kc = event.getKeyCode();
                int act = event.getAction();
                if (kc == KeyEvent.KEYCODE_ESCAPE || kc == KeyEvent.KEYCODE_BACK) {
                    if (act == KeyEvent.ACTION_DOWN) {
                        if (event.getRepeatCount() == 0) {
                            consumedKeyCode = kc;
                            handleEscape();
                        }
                        return true;
                    }
                    if (act == KeyEvent.ACTION_UP) {
                        if (consumedKeyCode == kc) consumedKeyCode = 0;
                        else handleEscape();
                        return true;
                    }
                    return true;
                }
                boolean noSubOverlay = (popupOverlay == null || popupOverlay.getVisibility() != View.VISIBLE)
                        && (modelDrawer == null || !modelDrawer.isVisible());
                boolean notEditing = !(findFocus() instanceof EditText);
                if (noSubOverlay && notEditing) {
                    boolean isEnterConfirm = (kc == KeyEvent.KEYCODE_ENTER || kc == KeyEvent.KEYCODE_NUMPAD_ENTER)
                            && !event.isAltPressed() && !event.isShiftPressed() && !event.isCtrlPressed();
                    boolean isCtrlC = (kc == KeyEvent.KEYCODE_C)
                            && event.isCtrlPressed() && !event.isAltPressed() && !event.isShiftPressed();
                    if (isEnterConfirm || isCtrlC) {
                        if (act == KeyEvent.ACTION_DOWN) {
                            if (event.getRepeatCount() == 0) consumedConfirmKeyCode = kc;
                            return true;
                        }
                        if (act == KeyEvent.ACTION_UP && consumedConfirmKeyCode == kc) {
                            consumedConfirmKeyCode = 0;
                            confirmCopyAndClose();
                            return true;
                        }
                    }
                }
                return false;
            }
        };

        rootContainer.setClipChildren(false);
        rootContainer.setClipToPadding(false);

        int borderPx = Math.max(2, Math.round(ctx.getResources().getDisplayMetrics().density * 1.5f));
        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setElevation(dp(10));
        card.setFocusable(true);
        card.setFocusableInTouchMode(true);
        card.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        card.setPadding(borderPx, borderPx, borderPx, borderPx);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor(overlayBodyBg()));
        cardBg.setCornerRadius(dp(14));
        cardBg.setStroke(borderPx, Color.parseColor(overlayBorderColor()));
        card.setBackground(cardBg);

        minimizedPill = buildMinimizedPill();

        buildHeader();
        buildSubToolbar();
        buildBody();
        buildFooter();
        attachWindowGestures();

        rootContainer.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                releaseWindowFocus();
            }
            return false;
        });

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        cardLp.setMargins(dp(6), dp(4), dp(6), dp(10));
        rootContainer.addView(card, cardLp);

        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillLp.setMargins(dp(4), dp(4), dp(4), dp(6));
        rootContainer.addView(minimizedPill, pillLp);

        vocabController.refreshButtons();
        return rootContainer;
    }

    private TextView buildMinimizedPill() {
        TextView pill = new TextView(ctx);
        pill.setText("📄 识别结果");
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(12.5f);
        pill.setTypeface(null, Typeface.BOLD);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(12), dp(8), dp(12), dp(8));
        pill.setElevation(dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#E61E293B"));
        bg.setCornerRadius(dp(18));
        bg.setStroke(dp(1), Color.parseColor("#60A5FA"));
        pill.setBackground(bg);
        pill.setVisibility(View.GONE);
        return pill;
    }

    private String overlayBodyBg() { return dark ? "#162032" : "#F4F7FB"; }
    private String overlayChromeBg() { return dark ? "#0F172A" : "#E8EEF6"; }
    private String overlayBorderColor() { return dark ? "#475569" : "#64748B"; }
    private String overlayDividerColor() { return dark ? "#283548" : "#CBD5E1"; }
    private String overlayNeutralPillBg() { return dark ? "#1E293B" : "#FFFFFF"; }
    private String overlayNeutralPillStroke() { return dark ? "#334155" : "#CBD5E1"; }

    private View overlayDivider() {
        View v = new View(ctx);
        v.setBackgroundColor(Color.parseColor(overlayDividerColor()));
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    private void buildHeader() {
        float r = Math.max(dp(10), dp(14) - Math.max(2, Math.round(ctx.getResources().getDisplayMetrics().density * 1.5f)));
        header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(7), dp(6), dp(7));
        GradientDrawable headerBg = new GradientDrawable();
        headerBg.setColor(Color.parseColor(dark ? "#0B1220" : "#1E293B"));
        headerBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        header.setBackground(headerBg);

        TextView tvDrag = new TextView(ctx);
        tvDrag.setText("⠿");
        tvDrag.setTextColor(Color.parseColor("#94A3B8"));
        tvDrag.setTextSize(15f);
        tvDrag.setPadding(0, 0, dp(6), 0);
        header.addView(tvDrag);

        TextView tvHeaderLabel = UiKit.text(ctx, "识别结果", 13f, "#F8FAFC", true);
        tvHeaderLabel.setSingleLine(true);
        header.addView(tvHeaderLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvModelChip = new TextView(ctx);
        tvModelChip.setText(currentShort + " ▾");
        tvModelChip.setTextColor(Color.parseColor("#93C5FD"));
        tvModelChip.setTextSize(12f);
        tvModelChip.setTypeface(null, Typeface.BOLD);
        tvModelChip.setSingleLine(true);
        tvModelChip.setMaxWidth(dp(145));
        tvModelChip.setEllipsize(TextUtils.TruncateAt.END);
        tvModelChip.setPadding(dp(9), dp(4), dp(9), dp(4));
        tvModelChip.setBackground(UiKit.rounded(ctx, dark ? "#172554" : "#293A56", 12, dark ? "#2563EB" : "#47638C"));
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.rightMargin = dp(2);
        header.addView(tvModelChip, chipLp);

        TextView btnMinimize = new TextView(ctx);
        btnMinimize.setText("—");
        btnMinimize.setTextColor(Color.parseColor("#CBD5E1"));
        btnMinimize.setTextSize(14f);
        btnMinimize.setTypeface(null, Typeface.BOLD);
        btnMinimize.setGravity(Gravity.CENTER);
        btnMinimize.setPadding(dp(10), dp(4), dp(8), dp(4));
        btnMinimize.setContentDescription("最小化");
        btnMinimize.setOnClickListener(v -> minimizeWindow());
        header.addView(btnMinimize);

        TextView btnClose = new TextView(ctx);
        btnClose.setText("✕");
        btnClose.setTextColor(Color.parseColor("#CBD5E1"));
        btnClose.setTextSize(15f);
        btnClose.setGravity(Gravity.CENTER);
        btnClose.setPadding(dp(8), dp(4), dp(8), dp(4));
        btnClose.setContentDescription("关闭");
        btnClose.setOnClickListener(v -> closeWindow());
        header.addView(btnClose);

        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void buildSubToolbar() {
        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setBackgroundColor(Color.parseColor(overlayChromeBg()));
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(5), dp(10), dp(5));

        btnMergeLines = makeSubPill("¶ 合并换行", overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        btnMergeLines.setOnClickListener(v -> {
            clearEditorFocus();
            String merged = OcrRouter.mergeLineBreaks(etResult.getText().toString());
            suppressTextWatcher = true;
            etResult.setText(merged);
            etResult.setSelection(merged.length());
            suppressTextWatcher = false;
            lastSyncedText = merged;
            textModified = false;
            updateCountLabel(merged.length(), "已复制");
            if (tapWordController.isActive()) tapWordController.rebuildChips();
            syncAppliedPhrasesWithText(merged);
            refreshPhrases();
            OcrHistoryStore.updateLatest(merged, currentShort, currentRouteKey);
            UiUtils.copyText(ctx, merged, "已合并多余换行并复制");
        });
        addWithRightMargin(bar, btnMergeLines, 6, 26);

        Button btnSpeak = makeSubPill("🔊 朗读", UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        btnSpeak.setOnClickListener(v -> {
            if (TtsHelper.isSpeaking()) {
                TtsHelper.stop();
                Toast.makeText(ctx, "已停止朗读", Toast.LENGTH_SHORT).show();
                return;
            }
            String toRead = explainController.isShowing()
                    ? (explainController.getLastSource().isEmpty() ? etResult.getText().toString().trim() : explainController.getLastSource())
                    : getSelectedOrAll();
            if (toRead.isEmpty()) {
                Toast.makeText(ctx, "没有可朗读的内容", Toast.LENGTH_SHORT).show();
                return;
            }
            TtsHelper.speak(ctx, toRead);
        });
        addWithRightMargin(bar, btnSpeak, 6, 26);

        btnHistory = makeSubPill("🕘 历史(" + OcrHistoryStore.count() + ")", overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        btnHistory.setOnClickListener(v -> toggleHistoryPopup());
        addWithRightMargin(bar, btnHistory, 6, 26);

        btnRoleChip = makeSubPill("🎭 " + OcrRouter.getExplainRoleShort(ctx, currentRole) + " ▾",
                UiKit.greenSoftBg(ctx), UiKit.greenText(ctx), UiKit.greenSoftStroke(ctx));
        btnRoleChip.setOnClickListener(v -> toggleRolePicker());
        addWithRightMargin(bar, btnRoleChip, 6, 26);

        englishGroup = new LinearLayout(ctx);
        englishGroup.setOrientation(LinearLayout.HORIZONTAL);
        englishGroup.setGravity(Gravity.CENTER_VERTICAL);

        View enSep = new View(ctx);
        enSep.setBackgroundColor(Color.parseColor(overlayDividerColor()));
        LinearLayout.LayoutParams esLp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(16));
        esLp.rightMargin = dp(6);
        englishGroup.addView(enSep, esLp);

        btnTapWord = makeSubPill("👆 点词", overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        btnTapWord.setOnClickListener(v -> setTapWordMode(!tapWordController.isActive()));
        addWithRightMargin(englishGroup, btnTapWord, 6, 26);

        Button btnVocabRoot = makeSubPill("词汇/词根", UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        btnVocabRoot.setOnClickListener(v -> explainController.launch(OcrRouter.EXPLAIN_MODE_VOCAB, null));
        addWithRightMargin(englishGroup, btnVocabRoot, 6, 26);

        Button btnLongSent = makeSubPill("长难句拆解",
                dark ? "#2E1065" : "#F5F3FF", dark ? "#C4B5FD" : "#6D28D9", dark ? "#5B21B6" : "#DDD6FE");
        btnLongSent.setOnClickListener(v -> explainController.launch(OcrRouter.EXPLAIN_MODE_SENTENCE, null));
        addWithRightMargin(englishGroup, btnLongSent, 6, 26);

        btnAddVocab = makeSubPill("+ 生词本", UiKit.amberSoftBg(ctx), UiKit.amberText(ctx), UiKit.amberSoftStroke(ctx));
        btnAddVocab.setOnClickListener(vocabController::handleClick);
        btnAddVocab.setOnLongClickListener(v -> {
            String cand = com.shuatidazi.app.VocabStore.normalizeWord(
                    explainController.isShowing() ? explainController.getLastSource() : getSelectedOrAll());
            vocabController.showQuickEditor(cand);
            return true;
        });
        englishGroup.addView(btnAddVocab, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26)));

        englishGroup.setVisibility(TtsHelper.containsEnglishWord(initialText) ? View.VISIBLE : View.GONE);
        bar.addView(englishGroup);

        scroll.addView(bar);
        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(overlayDivider());
    }

    private void buildBody() {
        FrameLayout bodyFrame = new FrameLayout(ctx);

        LinearLayout editorCol = new LinearLayout(ctx);
        editorCol.setOrientation(LinearLayout.VERTICAL);

        buildRetryStatusBar(editorCol);
        vocabController.buildBannerView(editorCol);

        etResult = new EditText(ctx);
        etResult.setText(initialText);
        etResult.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
        etResult.setTextSize(15.5f);
        etResult.setLineSpacing(dp(3), 1.2f);
        etResult.setGravity(Gravity.TOP | Gravity.START);
        etResult.setBackground(null);
        etResult.setVerticalScrollBarEnabled(true);
        etResult.setPadding(dp(14), dp(12), dp(14), dp(12));
        attachEditableFocusGuard(etResult, true);
        editorCol.addView(etResult, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        tapWordController.buildView(editorCol);
        explainController.buildView(editorCol);
        buildPhraseBar(editorCol);

        bodyFrame.addView(editorCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        modelDrawer = new VerifyModelDrawer(
                ctx, cfg, dark,
                () -> {
                    if (!isRetrying) tvModelChip.setText(currentShort + " ▾");
                },
                this::onModelPickedFromDrawer);
        modelDrawer.updateCurrentRoute(currentRouteKey);
        bodyFrame.addView(modelDrawer.getOverlayView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tvModelChip.setOnClickListener(v -> {
            if (isRetrying) return;
            clearEditorFocus();
            hidePopupOverlay();
            if (modelDrawer.isVisible()) {
                modelDrawer.hide();
            } else {
                modelDrawer.show(currentRouteKey);
                tvModelChip.setText(currentShort + " ▴");
            }
        });

        buildPopupOverlay(bodyFrame);
        card.addView(bodyFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void buildRetryStatusBar(LinearLayout parent) {
        retryStatusBar = new LinearLayout(ctx);
        retryStatusBar.setOrientation(LinearLayout.HORIZONTAL);
        retryStatusBar.setGravity(Gravity.CENTER_VERTICAL);
        retryStatusBar.setPadding(dp(12), dp(6), dp(8), dp(6));
        retryStatusBar.setVisibility(View.GONE);

        tvRetryStatus = new TextView(ctx);
        tvRetryStatus.setTextSize(12f);
        tvRetryStatus.setTextIsSelectable(true);
        retryStatusBar.addView(tvRetryStatus, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnSwitchFallback = UiKit.pillButton(ctx, "切备用", UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        btnSwitchFallback.setTextSize(11f);
        btnSwitchFallback.setPadding(dp(8), 0, dp(8), 0);
        btnSwitchFallback.setVisibility(View.GONE);
        LinearLayout.LayoutParams sfLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24));
        sfLp.leftMargin = dp(6);
        retryStatusBar.addView(btnSwitchFallback, sfLp);

        btnCopyStatus = UiKit.pillButton(ctx, "复制", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnCopyStatus.setTextSize(11f);
        btnCopyStatus.setPadding(dp(8), 0, dp(8), 0);
        btnCopyStatus.setOnClickListener(v -> {
            String toCopy = (lastStatusCopy != null && !lastStatusCopy.isEmpty())
                    ? lastStatusCopy : tvRetryStatus.getText().toString();
            UiUtils.copyText(ctx, toCopy, "已复制状态信息");
        });
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24));
        csLp.leftMargin = dp(6);
        csLp.rightMargin = dp(4);
        retryStatusBar.addView(btnCopyStatus, csLp);

        TextView btnCloseStatus = new TextView(ctx);
        btnCloseStatus.setText("✕");
        btnCloseStatus.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
        btnCloseStatus.setTextSize(13f);
        btnCloseStatus.setPadding(dp(6), dp(2), dp(4), dp(2));
        btnCloseStatus.setOnClickListener(v -> retryStatusBar.setVisibility(View.GONE));
        retryStatusBar.addView(btnCloseStatus);

        parent.addView(retryStatusBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void buildPhraseBar(LinearLayout parent) {
        phraseBarDivider = overlayDivider();
        parent.addView(phraseBarDivider);

        phraseBar = new LinearLayout(ctx);
        phraseBar.setOrientation(LinearLayout.HORIZONTAL);
        phraseBar.setGravity(Gravity.CENTER_VERTICAL);
        phraseBar.setBackgroundColor(Color.parseColor(overlayChromeBg()));
        phraseBar.setPadding(dp(10), dp(4), dp(8), dp(4));

        btnAllPhrases = UiKit.pillButton(ctx, "💬 常用语 ▾",
                overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        btnAllPhrases.setTextSize(11.5f);
        btnAllPhrases.setSingleLine(true);
        btnAllPhrases.setPadding(dp(9), 0, dp(9), 0);
        btnAllPhrases.setFocusable(false);
        btnAllPhrases.setFocusableInTouchMode(false);
        btnAllPhrases.setOnClickListener(v -> togglePhrasePopup());
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
        allLp.rightMargin = dp(6);
        phraseBar.addView(btnAllPhrases, allLp);

        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        phraseChipRow = new LinearLayout(ctx);
        phraseChipRow.setOrientation(LinearLayout.HORIZONTAL);
        phraseChipRow.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(phraseChipRow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        phraseBar.addView(scroll, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        parent.addView(phraseBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        refreshPhrases();
    }

    private void updatePhraseBarVisibility() {
        int vis = (!explainController.isShowing() && !tapWordController.isActive()) ? View.VISIBLE : View.GONE;
        if (phraseBarDivider != null) phraseBarDivider.setVisibility(vis);
        if (phraseBar != null) phraseBar.setVisibility(vis);
    }

    public void refreshPhrases() {
        if (dismissed || phraseChipRow == null || btnAllPhrases == null) return;
        List<PhraseStore.Phrase> list = PhraseStore.load(ctx);
        String curText = etResult != null ? etResult.getText().toString() : "";
        syncAppliedPhrasesWithText(curText);

        int appliedCount = appliedPhraseContents.size();
        if (appliedCount > 0) {
            applyPillStyle(btnAllPhrases, "💬 已拼" + appliedCount + " ▾",
                    UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        } else if (list.size() > VerifyPhraseHelper.MAX_INLINE_CHIPS) {
            applyPillStyle(btnAllPhrases, "💬 " + list.size() + "条 ▾",
                    overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        } else {
            applyPillStyle(btnAllPhrases, "💬 常用语 ▾",
                    overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        }

        phraseChipRow.removeAllViews();

        if (!phraseUndoStack.isEmpty()) {
            Button btnUndo = UiKit.pillButton(ctx, "↩ 撤回",
                    UiKit.amberSoftBg(ctx), UiKit.amberText(ctx), UiKit.amberSoftStroke(ctx));
            btnUndo.setTextSize(11f);
            btnUndo.setSingleLine(true);
            btnUndo.setPadding(dp(8), 0, dp(8), 0);
            btnUndo.setFocusable(false);
            btnUndo.setFocusableInTouchMode(false);
            btnUndo.setOnClickListener(v -> undoLastPhraseChange());
            addWithRightMargin(phraseChipRow, btnUndo, 5, 25);
        }

        if (list.isEmpty()) {
            Button btnAdd = UiKit.pillButton(ctx, "＋ 添加常用语",
                    UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
            btnAdd.setTextSize(11f);
            btnAdd.setSingleLine(true);
            btnAdd.setPadding(dp(9), 0, dp(9), 0);
            btnAdd.setFocusable(false);
            btnAdd.setFocusableInTouchMode(false);
            btnAdd.setOnClickListener(v -> openPhraseManager());
            phraseChipRow.addView(btnAdd, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(25)));
            return;
        }

        int inlineCount = Math.min(list.size(), VerifyPhraseHelper.MAX_INLINE_CHIPS);
        for (int i = 0; i < inlineCount; i++) {
            final PhraseStore.Phrase item = list.get(i);
            final String contentKey = item.content == null ? "" : item.content.trim();
            final boolean isActive = appliedPhraseContents.contains(contentKey);
            String shortLabel = (isActive ? "✓ " : "") + VerifyPhraseHelper.formatChipLabel(item);

            Button chip = UiKit.pillButton(ctx, shortLabel,
                    isActive ? UiKit.blueSoftBg(ctx) : overlayNeutralPillBg(),
                    isActive ? UiKit.blueText(ctx) : UiKit.textBody(ctx),
                    isActive ? UiKit.blueSoftStroke(ctx) : overlayNeutralPillStroke());
            chip.setTextSize(11f);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setMaxWidth(dp(116));
            chip.setPadding(dp(9), 0, dp(9), 0);
            chip.setFocusable(false);
            chip.setFocusableInTouchMode(false);

            String fullTitle = VerifyPhraseHelper.formatPopupTitle(item);
            String fullBody = item.content == null ? "" : item.content.trim();
            String tip = fullTitle.equals(fullBody) ? fullBody : (fullTitle + "\n" + fullBody);
            chip.setContentDescription(tip);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) chip.setTooltipText(tip);

            chip.setOnClickListener(v -> {
                try { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                captureCursorPosition();
                clearEditorFocus();
                toggleAppendPhrase(item);
            });
            chip.setOnLongClickListener(v -> {
                captureCursorPosition();
                clearEditorFocus();
                showPhraseActionPopup(item);
                return true;
            });
            addWithRightMargin(phraseChipRow, chip, 5, 25);
        }

        if (list.size() > VerifyPhraseHelper.MAX_INLINE_CHIPS) {
            Button btnMore = UiKit.pillButton(ctx, "更多(" + list.size() + ") ▸",
                    UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
            btnMore.setTextSize(11f);
            btnMore.setSingleLine(true);
            btnMore.setPadding(dp(9), 0, dp(9), 0);
            btnMore.setFocusable(false);
            btnMore.setFocusableInTouchMode(false);
            btnMore.setOnClickListener(v -> togglePhrasePopup());
            phraseChipRow.addView(btnMore, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(25)));
        }
    }

    private void captureCursorPosition() {
        if (etResult == null) {
            savedCursorStart = -1;
            savedCursorEnd = -1;
            return;
        }
        savedCursorStart = etResult.getSelectionStart();
        savedCursorEnd = etResult.getSelectionEnd();
    }

    private void syncAppliedPhrasesWithText(String text) {
        if (!appliedPhraseContents.isEmpty()) {
            appliedPhraseContents.removeIf(c -> !VerifyPhraseHelper.containsPhraseSegment(text, c));
        }
    }

    private void resetPhraseTracking() {
        appliedPhraseContents.clear();
        phraseUndoStack.clear();
        savedCursorStart = -1;
        savedCursorEnd = -1;
    }

    private void pushPhraseUndoSnapshot(String previousText) {
        phraseUndoStack.push(previousText == null ? "" : previousText);
        while (phraseUndoStack.size() > VerifyPhraseHelper.MAX_UNDO_DEPTH) {
            phraseUndoStack.removeLast();
        }
    }

    private void applyPhraseEditResult(String prevText, String newText, int cursorPos, String statusSuffix, String toastMsg) {
        if (etResult == null) return;
        pushPhraseUndoSnapshot(prevText);
        suppressTextWatcher = true;
        etResult.setText(newText);
        etResult.setSelection(Math.max(0, Math.min(newText.length(), cursorPos)));
        suppressTextWatcher = false;
        lastSyncedText = newText;
        textModified = false;
        updateCountLabel(newText.length(), statusSuffix);
        UiUtils.copyText(ctx, newText.trim(), toastMsg);
        refreshPhrases();
    }

    private void toggleAppendPhrase(PhraseStore.Phrase phrase) {
        if (phrase == null || etResult == null) return;
        String content = phrase.content == null ? "" : phrase.content.trim();
        if (content.isEmpty()) return;
        String current = etResult.getText().toString();
        String label = VerifyPhraseHelper.formatChipLabel(phrase);
        if (appliedPhraseContents.contains(content)) {
            String removed = VerifyPhraseHelper.removePhraseSegment(current, content);
            if (removed != null) {
                appliedPhraseContents.remove(content);
                applyPhraseEditResult(current, removed, removed.length(),
                        "已移除并复制", "已移除「" + label + "」并复制");
                return;
            }
            appliedPhraseContents.remove(content);
        }
        String combined = VerifyPhraseHelper.appendPhrase(current, content);
        appliedPhraseContents.add(content);
        applyPhraseEditResult(current, combined, combined.length(),
                "已拼接并复制", "已拼接「" + label + "」并复制");
    }

    private void prependPhraseAndCopy(PhraseStore.Phrase phrase) {
        if (phrase == null || etResult == null) return;
        String content = phrase.content == null ? "" : phrase.content.trim();
        if (content.isEmpty()) return;
        String current = etResult.getText().toString();
        String combined = VerifyPhraseHelper.prependPhrase(current, content);
        appliedPhraseContents.add(content);
        String label = VerifyPhraseHelper.formatChipLabel(phrase);
        applyPhraseEditResult(current, combined, content.length(),
                "已插开头并复制", "已将「" + label + "」插入开头并复制");
    }

    private void insertPhraseAtCursorAndCopy(PhraseStore.Phrase phrase) {
        if (phrase == null || etResult == null) return;
        String content = phrase.content == null ? "" : phrase.content.trim();
        if (content.isEmpty()) return;
        String current = etResult.getText().toString();
        VerifyPhraseHelper.InsertResult res = VerifyPhraseHelper.insertPhraseAt(
                current, savedCursorStart, savedCursorEnd, content);
        appliedPhraseContents.add(content);
        String label = VerifyPhraseHelper.formatChipLabel(phrase);
        applyPhraseEditResult(current, res.text, res.cursor,
                "已插入并复制", "已将「" + label + "」插入光标处并复制");
    }

    private void appendPhraseAndLaunchAi(PhraseStore.Phrase phrase) {
        if (phrase == null || etResult == null) return;
        String content = phrase.content == null ? "" : phrase.content.trim();
        if (content.isEmpty()) return;
        String current = etResult.getText().toString();
        String combined = appliedPhraseContents.contains(content)
                ? current
                : VerifyPhraseHelper.appendPhrase(current, content);
        appliedPhraseContents.add(content);
        if (!combined.equals(current)) {
            applyPhraseEditResult(current, combined, combined.length(), "已拼接并复制", null);
        } else {
            UiUtils.copyText(ctx, combined.trim(), null);
        }
        AiTargetStore.launchWithText(ctx, currentAiTarget, combined.trim(),
                "已拼接并复制，去 " + currentAiTarget.label + " 粘贴即可");
        closeWindow();
    }

    private void undoLastPhraseChange() {
        if (etResult == null || phraseUndoStack.isEmpty()) return;
        String prev = phraseUndoStack.pop();
        suppressTextWatcher = true;
        etResult.setText(prev);
        etResult.setSelection(prev.length());
        suppressTextWatcher = false;
        lastSyncedText = prev;
        textModified = false;
        updateCountLabel(prev.length(), "已撤回并复制");
        UiUtils.copyText(ctx, prev.trim(), "已撤回常用语并复制");
        refreshPhrases();
    }

    private VerifyPopupHelper.PhrasePickerCallbacks buildPhraseCallbacks() {
        return new VerifyPopupHelper.PhrasePickerCallbacks() {
            @Override public void attachFocusGuard(EditText et) { attachEditableFocusGuard(et, false); }
            @Override public void onAppend(PhraseStore.Phrase phrase) { toggleAppendPhrase(phrase); }
            @Override public void onPrepend(PhraseStore.Phrase phrase) { prependPhraseAndCopy(phrase); }
            @Override public void onInsertAtCursor(PhraseStore.Phrase phrase) { insertPhraseAtCursorAndCopy(phrase); }
            @Override public void onAppendAndLaunchAi(PhraseStore.Phrase phrase) { appendPhraseAndLaunchAi(phrase); }
            @Override public void onOpenManager() { openPhraseManager(); }
        };
    }

    private void togglePhrasePopup() {
        captureCursorPosition();
        clearEditorFocus();
        if (popupOverlay.getVisibility() == View.VISIBLE && "phrases".equals(activePopupTag)) {
            hidePopupOverlay();
            return;
        }
        modelDrawer.hide();
        List<PhraseStore.Phrase> list = PhraseStore.load(ctx);
        VerifyPopupHelper.populatePhrasePicker(
                ctx, popupSlots, list, appliedPhraseContents, currentAiTarget.label,
                this::hidePopupOverlay, buildPhraseCallbacks());
        showPopupOverlay("phrases");
    }

    private void showPhraseActionPopup(PhraseStore.Phrase phrase) {
        modelDrawer.hide();
        String contentKey = (phrase == null || phrase.content == null) ? "" : phrase.content.trim();
        boolean isActive = appliedPhraseContents.contains(contentKey);
        VerifyPopupHelper.populatePhraseActionSheet(
                ctx, popupSlots, phrase, isActive, currentAiTarget.label,
                this::hidePopupOverlay, buildPhraseCallbacks());
        showPopupOverlay("phrase_action");
    }

    private void openPhraseManager() {
        try {
            Intent i = new Intent(ctx, PhraseManagerActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable ignored) {
        }
        closeWindow();
    }

    private void buildPopupOverlay(FrameLayout bodyFrame) {
        popupOverlay = new FrameLayout(ctx);
        popupOverlay.setBackgroundColor(Color.parseColor(dark ? "#66000000" : "#1C0F172A"));
        popupOverlay.setVisibility(View.GONE);
        popupOverlay.setElevation(dp(16));
        popupOverlay.setClickable(true);
        popupOverlay.setOnClickListener(v -> hidePopupOverlay());
        popupOverlay.setOnGenericMotionListener((v, ev) -> true);

        LinearLayout popupCard = new LinearLayout(ctx) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int hMode = MeasureSpec.getMode(heightMeasureSpec);
                if (hMode == MeasureSpec.AT_MOST || hMode == MeasureSpec.EXACTLY) {
                    int maxH = MeasureSpec.getSize(heightMeasureSpec);
                    int innerW = Math.max(0, MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight());
                    int innerWSpec = MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY);
                    int avail = Math.max(0, maxH - getPaddingTop() - getPaddingBottom());
                    int fixedH = 0;
                    if (popupHeaderSlot != null && popupHeaderSlot.getVisibility() != View.GONE) {
                        popupHeaderSlot.measure(innerWSpec, MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST));
                        fixedH += popupHeaderSlot.getMeasuredHeight();
                    }
                    if (popupFooterSlot != null && popupFooterSlot.getVisibility() != View.GONE) {
                        popupFooterSlot.measure(innerWSpec, MeasureSpec.makeMeasureSpec(Math.max(0, avail - fixedH), MeasureSpec.AT_MOST));
                        fixedH += popupFooterSlot.getMeasuredHeight();
                    }
                    if (popupScroll != null) {
                        LinearLayout.LayoutParams slp = (LinearLayout.LayoutParams) popupScroll.getLayoutParams();
                        int margins = slp != null ? (slp.topMargin + slp.bottomMargin) : 0;
                        popupScroll.setMaxHeight(Math.max(0, avail - fixedH - margins));
                    }
                } else if (popupScroll != null) {
                    popupScroll.setMaxHeight(-1);
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        popupCard.setOrientation(LinearLayout.VERTICAL);
        popupCard.setBackground(UiKit.rounded(ctx, UiKit.bgCard(ctx), 12, UiKit.border(ctx)));
        popupCard.setElevation(dp(12));
        popupCard.setClickable(true);
        popupCard.setPadding(dp(10), dp(8), dp(10), dp(10));

        popupHeaderSlot = new LinearLayout(ctx);
        popupHeaderSlot.setOrientation(LinearLayout.VERTICAL);
        popupCard.addView(popupHeaderSlot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        popupScroll = new VerifyWindowGestureHelper.MaxHeightScrollView(ctx);
        popupScroll.setVerticalScrollBarEnabled(true);
        popupList = new LinearLayout(ctx);
        popupList.setOrientation(LinearLayout.VERTICAL);
        popupScroll.addView(popupList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        popupCard.addView(popupScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        popupFooterSlot = new LinearLayout(ctx);
        popupFooterSlot.setOrientation(LinearLayout.VERTICAL);
        popupCard.addView(popupFooterSlot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        popupSlots = new VerifyPopupHelper.PopupSlots(popupHeaderSlot, popupList, popupFooterSlot);

        FrameLayout.LayoutParams popLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        popLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        popLp.leftMargin = dp(10);
        popLp.rightMargin = dp(10);
        popLp.topMargin = dp(8);
        popLp.bottomMargin = dp(20);
        popupOverlay.addView(popupCard, popLp);

        bodyFrame.addView(popupOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildFooter() {
        float r = Math.max(dp(10), dp(14) - Math.max(2, Math.round(ctx.getResources().getDisplayMetrics().density * 1.5f)));
        card.addView(overlayDivider());

        LinearLayout footer = new LinearLayout(ctx) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int mode = MeasureSpec.getMode(widthMeasureSpec);
                if (mode != MeasureSpec.UNSPECIFIED) {
                    int innerAvail = Math.max(0, MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight());
                    int fullW = estimateFooterButtonsWidth(VerifyFooterHelper.TIER_FULL);
                    int compactW = estimateFooterButtonsWidth(VerifyFooterHelper.TIER_COMPACT_ICONS);
                    int nextTier = VerifyFooterHelper.selectTier(
                            innerAvail, fullW, dp(72), compactW, dp(32));
                    if (nextTier != footerTier) applyFooterTier(nextTier);
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(10), dp(7), dp(4), dp(7));
        GradientDrawable footerBg = new GradientDrawable();
        footerBg.setColor(Color.parseColor(overlayChromeBg()));
        footerBg.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        footer.setBackground(footerBg);

        lastCountLen = initialText.length();
        lastCountStatus = "已复制";
        tvCount = UiKit.text(ctx, lastCountLen + " 字 · 已复制", 11.5f,
                dark ? UiKit.textMuted(ctx) : "#475569", false);
        tvCount.setSingleLine(true);
        tvCount.setEllipsize(TextUtils.TruncateAt.END);
        footer.addView(tvCount, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        etResult.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                String txt = s == null ? "" : s.toString();
                if (!suppressTextWatcher) {
                    textModified = !txt.equals(lastSyncedText);
                    updateCountLabel(txt.length(), textModified ? "已修改" : "已复制");
                }
                englishGroup.setVisibility(TtsHelper.containsEnglishWord(txt) ? View.VISIBLE : View.GONE);
                int prevApplied = appliedPhraseContents.size();
                syncAppliedPhrasesWithText(txt);
                if (appliedPhraseContents.size() != prevApplied) refreshPhrases();
                vocabController.refreshButtons();
            }
        });

        btnExplain = UiKit.pillButton(ctx, "译/释", UiKit.greenSoftBg(ctx), UiKit.greenText(ctx), UiKit.greenSoftStroke(ctx));
        btnExplain.setTextSize(11.5f);
        btnExplain.setSingleLine(true);
        btnExplain.setMinWidth(0);
        btnExplain.setMinimumWidth(0);
        btnExplain.setPadding(dp(10), 0, dp(10), 0);
        btnExplain.setOnClickListener(v -> {
            if (explainController.isShowing()) explainController.exit();
            else explainController.launch(OcrRouter.EXPLAIN_MODE_GENERAL, null);
        });
        addWithRightMargin(footer, btnExplain, 5, 32);

        btnAiStudio = UiKit.pillButton(ctx, currentAiTarget.label + " ▾", UiKit.BLUE, "#FFFFFF", null);
        btnAiStudio.setTextSize(11.5f);
        btnAiStudio.setSingleLine(true);
        btnAiStudio.setMinWidth(0);
        btnAiStudio.setMinimumWidth(0);
        btnAiStudio.setMaxWidth(dp(136));
        btnAiStudio.setEllipsize(TextUtils.TruncateAt.END);
        btnAiStudio.setPadding(dp(11), 0, dp(11), 0);
        btnAiStudio.setOnClickListener(v -> {
            String edited = etResult.getText().toString().trim();
            UiUtils.copyText(ctx, edited, null);
            AiTargetStore.launchWithText(ctx, currentAiTarget, edited, "已复制，去 " + currentAiTarget.label + " 粘贴即可");
            closeWindow();
        });
        btnAiStudio.setOnLongClickListener(v -> {
            showAiTargetPicker();
            return true;
        });
        addWithRightMargin(footer, btnAiStudio, 5, 32);

        btnAiChat = UiKit.pillButton(ctx, "AI 对话",
                UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        btnAiChat.setTextSize(11.5f);
        btnAiChat.setSingleLine(true);
        btnAiChat.setMinWidth(0);
        btnAiChat.setMinimumWidth(0);
        btnAiChat.setPadding(dp(10), 0, dp(10), 0);
        btnAiChat.setOnClickListener(v -> openFollowUpChat());
        addWithRightMargin(footer, btnAiChat, 5, 32);

        btnShare = UiKit.pillButton(ctx, "分享", overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        btnShare.setTextSize(11.5f);
        btnShare.setSingleLine(true);
        btnShare.setMinWidth(0);
        btnShare.setMinimumWidth(0);
        btnShare.setContentDescription("系统分享");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) btnShare.setTooltipText("系统分享");
        btnShare.setOnClickListener(v -> launchSystemShare());
        addWithRightMargin(footer, btnShare, 5, 32);

        btnCopyOnly = UiKit.pillButton(ctx, "复制", overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        btnCopyOnly.setTextSize(11.5f);
        btnCopyOnly.setSingleLine(true);
        btnCopyOnly.setMinWidth(0);
        btnCopyOnly.setMinimumWidth(0);
        btnCopyOnly.setContentDescription("复制全文并关闭");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) btnCopyOnly.setTooltipText("复制全文");
        btnCopyOnly.setOnClickListener(v -> copyTextAndClose());
        addWithRightMargin(footer, btnCopyOnly, 3, 32);

        btnFooterMore = UiKit.pillButton(ctx, "⋯", overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        btnFooterMore.setTextSize(13f);
        btnFooterMore.setSingleLine(true);
        btnFooterMore.setMinWidth(0);
        btnFooterMore.setMinimumWidth(0);
        btnFooterMore.setPadding(0, 0, 0, 0);
        btnFooterMore.setContentDescription("更多操作");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) btnFooterMore.setTooltipText("更多操作");
        btnFooterMore.setVisibility(View.GONE);
        btnFooterMore.setOnClickListener(v -> showFooterMorePopup());
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(dp(30), dp(30));
        moreLp.rightMargin = dp(2);
        footer.addView(btnFooterMore, moreLp);

        resizeGrip = UiKit.createResizeGripView(ctx);
        footer.addView(resizeGrip, new LinearLayout.LayoutParams(dp(24), dp(32)));

        applyFooterTier(VerifyFooterHelper.TIER_FULL);
        card.addView(footer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private int estimateFooterButtonsWidth(int tier) {
        int explainW = estimateTextPillWidth(btnExplain, explainController.isShowing() ? "返回原文" : "译/释", 10);
        int aiStudioW = Math.min(dp(136), estimateTextPillWidth(btnAiStudio, currentAiTarget.label + " ▾", 11));
        int aiChatW = estimateTextPillWidth(btnAiChat, explainController.isShowing() ? "追问" : "AI 对话", 10);
        int gripW = dp(24);
        int margins = dp(5) * 4 + dp(3);
        if (tier == VerifyFooterHelper.TIER_FULL) {
            return explainW + aiStudioW + aiChatW
                    + estimateTextPillWidth(btnShare, "分享", 9)
                    + estimateTextPillWidth(btnCopyOnly, "复制", 9)
                    + gripW + margins + dp(5);
        }
        return explainW + aiStudioW + aiChatW + dp(30) + dp(30) + gripW + margins + dp(5);
    }

    private int estimateTextPillWidth(Button btn, String text, int padHorizontalDp) {
        if (btn == null) return dp(48);
        float textW = btn.getPaint().measureText(text == null ? "" : text);
        return (int) Math.ceil(textW) + dp(padHorizontalDp) * 2 + dp(2);
    }

    private void applyFooterTier(int tier) {
        footerTier = tier;
        boolean iconLowFreq = (tier >= VerifyFooterHelper.TIER_COMPACT_ICONS);
        boolean overflowShare = (tier == VerifyFooterHelper.TIER_OVERFLOW_SHARE);

        if (btnShare != null) {
            if (overflowShare) {
                btnShare.setVisibility(View.GONE);
            } else {
                btnShare.setVisibility(View.VISIBLE);
                LinearLayout.LayoutParams sLp = (LinearLayout.LayoutParams) btnShare.getLayoutParams();
                if (iconLowFreq) {
                    sLp.width = dp(30);
                    sLp.height = dp(30);
                    btnShare.setText("");
                    int padH = Math.max(0, (dp(30) - dp(14)) / 2);
                    btnShare.setPadding(padH, 0, padH, 0);
                    btnShare.setCompoundDrawablePadding(0);
                    btnShare.setCompoundDrawables(
                            UiKit.inlineIconDrawable(ctx, UiKit.ICON_SHARE, UiKit.textBody(ctx), 14), null, null, null);
                } else {
                    sLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                    sLp.height = dp(32);
                    btnShare.setCompoundDrawables(null, null, null, null);
                    btnShare.setPadding(dp(9), 0, dp(9), 0);
                    btnShare.setText("分享");
                }
                btnShare.setLayoutParams(sLp);
            }
        }

        if (btnCopyOnly != null) {
            LinearLayout.LayoutParams cLp = (LinearLayout.LayoutParams) btnCopyOnly.getLayoutParams();
            if (iconLowFreq) {
                cLp.width = dp(30);
                cLp.height = dp(30);
                btnCopyOnly.setText("");
                int padH = Math.max(0, (dp(30) - dp(14)) / 2);
                btnCopyOnly.setPadding(padH, 0, padH, 0);
                btnCopyOnly.setCompoundDrawablePadding(0);
                btnCopyOnly.setCompoundDrawables(
                        UiKit.inlineIconDrawable(ctx, UiKit.ICON_COPY, UiKit.textBody(ctx), 14), null, null, null);
            } else {
                cLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                cLp.height = dp(32);
                btnCopyOnly.setCompoundDrawables(null, null, null, null);
                btnCopyOnly.setPadding(dp(9), 0, dp(9), 0);
                btnCopyOnly.setText("复制");
            }
            btnCopyOnly.setLayoutParams(cLp);
        }

        if (btnFooterMore != null) btnFooterMore.setVisibility(overflowShare ? View.VISIBLE : View.GONE);
        if (tvCount != null) {
            tvCount.setVisibility(overflowShare ? View.GONE : View.VISIBLE);
            tvCount.setText(VerifyFooterHelper.formatCountText(lastCountLen, lastCountStatus, tier));
        }
    }

    private void updateCountLabel(int charCount, String statusSuffix) {
        lastCountLen = Math.max(0, charCount);
        if (statusSuffix != null && !statusSuffix.isEmpty()) lastCountStatus = statusSuffix;
        if (tvCount != null) {
            int activeTier = footerTier >= 0 ? footerTier : VerifyFooterHelper.TIER_FULL;
            tvCount.setText(VerifyFooterHelper.formatCountText(lastCountLen, lastCountStatus, activeTier));
        }
    }

    private void launchSystemShare() {
        String edited = etResult.getText().toString().trim();
        UiUtils.copyText(ctx, edited, null);
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, edited);
        Intent chooser = Intent.createChooser(share, "分享题目");
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(chooser);
        closeWindow();
    }

    private void copyTextAndClose() {
        UiUtils.copyText(ctx, etResult.getText().toString().trim(), "已复制到剪贴板");
        closeWindow();
    }

    private void showFooterMorePopup() {
        clearEditorFocus();
        if (popupOverlay.getVisibility() == View.VISIBLE && "footer_more".equals(activePopupTag)) {
            hidePopupOverlay();
            return;
        }
        modelDrawer.hide();
        VerifyPopupHelper.populateFooterMore(
                ctx, popupSlots, this::hidePopupOverlay,
                this::launchSystemShare,
                this::copyTextAndClose);
        showPopupOverlay("footer_more");
    }

    private void onModelPickedFromDrawer(ModelStore.ProviderConfig prov, OcrRouter.Route targetRoute) {
        if (!cfg.isProviderReady(prov)) {
            Toast.makeText(ctx, "请先配置「" + targetRoute.providerName + "」API Key"
                    + (ModelStore.PROVIDER_CUSTOM.equals(prov.id) ? " 与接口地址" : ""), Toast.LENGTH_SHORT).show();
            return;
        }
        if (cachedImage == null) {
            currentShort = targetRoute.shortLabel;
            currentRouteKey = targetRoute.routeKey;
            modelDrawer.updateCurrentRoute(currentRouteKey);
            modelDrawer.hide();
            Toast.makeText(ctx, "已切换讲解模型为 " + targetRoute.shortLabel + "（历史记录不含原图）", Toast.LENGTH_SHORT).show();
            return;
        }
        triggerModelRetry(targetRoute);
    }

    private void triggerModelRetry(final OcrRouter.Route targetRoute) {
        if (isRetrying || cachedImage == null) return;
        isRetrying = true;
        modelDrawer.hide();
        tvModelChip.setText("重识中 · " + targetRoute.shortLabel);
        lastStatusCopy = "";
        retryStatusBar.setBackgroundColor(Color.parseColor(UiKit.blueSoftBg(ctx)));
        tvRetryStatus.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
        tvRetryStatus.setText("正在使用 " + targetRoute.shortLabel + " 重新识别...");
        btnSwitchFallback.setVisibility(View.GONE);
        btnCopyStatus.setVisibility(View.GONE);
        retryStatusBar.setVisibility(View.VISIBLE);

        AppExecutors.runNetwork(() -> {
            try {
                String raw = OcrRouter.callRoute(cachedImage, targetRoute, cfg, activeRetryConnRef, () -> dismissed, true);
                if (OcrRouter.isExplicitNoTextResponse(raw)) throw new Exception("模型判断图片中无文字内容");
                String cleaned = OcrRouter.cleanOcrResult(raw);
                if (cleaned.isEmpty()) throw new Exception("未提取到文字");
                mainHandler.post(() -> {
                    if (dismissed) return;
                    currentShort = targetRoute.shortLabel;
                    currentRouteKey = targetRoute.routeKey;
                    modelDrawer.updateCurrentRoute(currentRouteKey);
                    suppressTextWatcher = true;
                    etResult.setText(cleaned);
                    suppressTextWatcher = false;
                    lastSyncedText = cleaned;
                    textModified = false;
                    updateCountLabel(cleaned.length(), "已复制");
                    OcrHistoryStore.updateLatest(cleaned, targetRoute.shortLabel, targetRoute.routeKey);
                    if (tapWordController.isActive()) tapWordController.rebuildChips();
                    resetPhraseTracking();
                    refreshPhrases();
                    tvModelChip.setText(currentShort + " ▾");
                    lastStatusCopy = cleaned;
                    retryStatusBar.setBackgroundColor(Color.parseColor(UiKit.greenSoftBg(ctx)));
                    tvRetryStatus.setTextColor(Color.parseColor(UiKit.greenText(ctx)));
                    tvRetryStatus.setText("已切换为 " + targetRoute.shortLabel + " 并自动复制");
                    btnSwitchFallback.setVisibility(View.GONE);
                    btnCopyStatus.setVisibility(View.GONE);
                    retryStatusBar.setVisibility(View.VISIBLE);
                    UiUtils.copyText(ctx, cleaned, null);
                    isRetrying = false;
                    mainHandler.postDelayed(() -> {
                        if (!dismissed && !isRetrying) retryStatusBar.setVisibility(View.GONE);
                    }, 2000L);
                });
            } catch (Throwable e) {
                if (dismissed) return;
                final String errMsg = (e.getMessage() != null && !e.getMessage().trim().isEmpty())
                        ? e.getMessage().trim() : e.getClass().getSimpleName();
                final OcrRouter.Route fallback = OcrRouter.findNextHealthyOcrRoute(cfg, targetRoute.routeKey);
                mainHandler.post(() -> {
                    if (dismissed) return;
                    tvModelChip.setText(currentShort + " ▾");
                    modelDrawer.refreshHighlights();
                    String fullErr = targetRoute.shortLabel + " 重识失败: " + errMsg;
                    lastStatusCopy = fullErr;
                    retryStatusBar.setBackgroundColor(Color.parseColor(UiKit.redSoftBg(ctx)));
                    tvRetryStatus.setTextColor(Color.parseColor(UiKit.redText(ctx)));
                    tvRetryStatus.setText(fullErr);
                    if (fallback != null) {
                        btnSwitchFallback.setText("换 " + fallback.shortLabel);
                        btnSwitchFallback.setVisibility(View.VISIBLE);
                        btnSwitchFallback.setOnClickListener(v -> triggerModelRetry(fallback));
                    } else {
                        btnSwitchFallback.setVisibility(View.GONE);
                    }
                    btnCopyStatus.setVisibility(View.VISIBLE);
                    retryStatusBar.setVisibility(View.VISIBLE);
                    isRetrying = false;
                });
            }
        });
    }

    private void setTapWordMode(boolean enable) {
        clearEditorFocus();
        if (explainController.isShowing()) explainController.exit();
        tapWordController.setActive(enable);
        if (enable) {
            etResult.setVisibility(View.GONE);
            btnTapWord.setBackground(UiKit.rounded(ctx, UiKit.BLUE, 18, null));
            btnTapWord.setTextColor(Color.WHITE);
            btnTapWord.setText("✎ 编辑");
        } else {
            etResult.setVisibility(View.VISIBLE);
            btnTapWord.setBackground(UiKit.rounded(ctx, overlayNeutralPillBg(), 18, overlayNeutralPillStroke()));
            btnTapWord.setTextColor(Color.parseColor(UiKit.textBody(ctx)));
            btnTapWord.setText("👆 点词");
        }
        updatePhraseBarVisibility();
        vocabController.refreshButtons();
    }

    private String getSelectedOrAll() {
        String tapSel = tapWordController.getSelectedTokensText();
        if (!tapSel.isEmpty()) return tapSel;
        int ss = Math.min(etResult.getSelectionStart(), etResult.getSelectionEnd());
        int se = Math.max(etResult.getSelectionStart(), etResult.getSelectionEnd());
        String full = etResult.getText().toString();
        if (ss >= 0 && se > ss && se <= full.length()) {
            String sel = full.substring(ss, se).trim();
            if (!sel.isEmpty()) return sel;
        }
        return full.trim();
    }

    private void applyPillStyle(Button b, String label, String bg, String fg, String stroke) {
        b.setText(label);
        b.setBackground(UiKit.rounded(ctx, bg, 18, stroke));
        b.setTextColor(Color.parseColor(fg));
    }

    private void toggleHistoryPopup() {
        clearEditorFocus();
        if (popupOverlay.getVisibility() == View.VISIBLE && "history".equals(activePopupTag)) {
            hidePopupOverlay();
            return;
        }
        modelDrawer.hide();
        VerifyPopupHelper.populateHistory(
                ctx, popupSlots, this::hidePopupOverlay,
                text -> {
                    if (explainController.isShowing()) explainController.exit();
                    suppressTextWatcher = true;
                    etResult.setText(text);
                    etResult.setSelection(text.length());
                    suppressTextWatcher = false;
                    lastSyncedText = text;
                    textModified = false;
                    updateCountLabel(text.length(), "已复制");
                    UiUtils.copyText(ctx, text, null);
                    if (tapWordController.isActive()) tapWordController.rebuildChips();
                    resetPhraseTracking();
                    refreshPhrases();
                },
                () -> btnHistory.setText("🕘 历史(0)"));
        showPopupOverlay("history");
    }

    private void toggleRolePicker() {
        clearEditorFocus();
        if (popupOverlay.getVisibility() == View.VISIBLE && "role".equals(activePopupTag)) {
            hidePopupOverlay();
            return;
        }
        modelDrawer.hide();
        VerifyPopupHelper.populateRolePicker(
                ctx, popupSlots, currentRole, this::hidePopupOverlay,
                rIdx -> {
                    currentRole = rIdx;
                    OcrRouter.saveExplainRole(ctx, rIdx);
                    btnRoleChip.setText("🎭 " + OcrRouter.getExplainRoleShort(ctx, rIdx) + " ▾");
                    if (explainController.isShowing()) {
                        explainController.launch(OcrRouter.EXPLAIN_MODE_GENERAL, null);
                    } else {
                        Toast.makeText(ctx, "已切换为「" + OcrRouter.getExplainRoleName(ctx, rIdx) + "」", Toast.LENGTH_SHORT).show();
                    }
                },
                () -> {
                    try {
                        Intent i = new Intent(ctx, PromptManagerActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        i.putExtra(PromptManagerActivity.EXTRA_INITIAL_TAB,
                                PromptManagerActivity.TAB_EXPLAIN_ROLES);
                        ctx.startActivity(i);
                    } catch (Throwable ignored) {
                    }
                    closeWindow();
                });
        showPopupOverlay("role");
    }

    private void showAiTargetPicker() {
        clearEditorFocus();
        modelDrawer.hide();
        VerifyPopupHelper.populateAiTargetPicker(ctx, popupSlots, currentAiTarget, this::hidePopupOverlay, t -> {
            currentAiTarget = t;
            AiTargetStore.save(ctx, t);
            btnAiStudio.setText(t.label + " ▾");
            String edited = etResult.getText().toString().trim();
            UiUtils.copyText(ctx, edited, null);
            AiTargetStore.launchWithText(ctx, t, edited, "已切换默认 AI 为 " + t.label + " 并复制");
            closeWindow();
        }, () -> {
            try {
                Intent i = new Intent(ctx, OcrSettingsActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                i.putExtra(OcrSettingsActivity.EXTRA_OPEN_AI_TARGET_PICKER, true);
                ctx.startActivity(i);
            } catch (Throwable ignored) {
            }
            closeWindow();
        });
        showPopupOverlay("ai_target");
    }

    private void showPopupOverlay(String tag) {
        activePopupTag = tag;
        if (popupScroll != null) popupScroll.scrollTo(0, 0);
        popupOverlay.setVisibility(View.VISIBLE);
        popupOverlay.bringToFront();
        popupOverlay.requestLayout();
    }

    private void openFollowUpChat() {
        syncEditedTextIfNeeded(false);
        String src;
        String exp;
        int scene;
        String sceneId;
        if (explainController.isShowing()) {
            src = !explainController.getLastSource().trim().isEmpty()
                    ? explainController.getLastSource().trim()
                    : (etResult != null ? etResult.getText().toString().trim() : "");
            exp = explainController.getLastResult().trim();
            if (exp.startsWith("⏳")) exp = "";
            if (currentRole == OcrRouter.EXPLAIN_ROLE_MEDICAL) {
                scene = PromptTemplates.CHAT_SCENE_MEDICAL;
                sceneId = "medical";
            } else if (currentRole == OcrRouter.EXPLAIN_ROLE_CIVIL) {
                scene = PromptTemplates.CHAT_SCENE_CIVIL;
                sceneId = "civil";
            } else {
                scene = PromptTemplates.CHAT_SCENE_FREE;
                sceneId = "free";
            }
        } else {
            src = getSelectedOrAll();
            exp = "";
            scene = PromptTemplates.CHAT_SCENE_FREE;
            sceneId = "free";
        }
        try {
            Intent i = new Intent(ctx, AiChatActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.putExtra(AiChatActivity.EXTRA_INITIAL_SOURCE, src);
            i.putExtra(AiChatActivity.EXTRA_INITIAL_EXPLAIN, exp);
            i.putExtra(AiChatActivity.EXTRA_INITIAL_SCENE, scene);
            i.putExtra(AiChatActivity.EXTRA_INITIAL_SCENE_ID, sceneId);
            if (currentRouteKey != null && !currentRouteKey.isEmpty()) {
                i.putExtra(AiChatActivity.EXTRA_INITIAL_ROUTE, currentRouteKey);
            }
            ctx.startActivity(i);
        } catch (Throwable ignored) {
        }
        closeWindow();
    }

    private void openVocabBook() {
        try {
            Intent i = new Intent(ctx, VocabActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable ignored) {
        }
        closeWindow();
    }

    private void hidePopupOverlay() {
        popupOverlay.setVisibility(View.GONE);
        activePopupTag = "";
        clearEditorFocus();
    }

    public boolean isMinimized() {
        return minimized;
    }

    public boolean handleEscape() {
        if (dismissed || minimized) return false;
        if (popupOverlay != null && popupOverlay.getVisibility() == View.VISIBLE) {
            hidePopupOverlay();
        } else if (modelDrawer != null && modelDrawer.isVisible()) {
            modelDrawer.hide();
        } else {
            closeWindow();
        }
        return true;
    }

    private void clearEditorFocus() {
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && rootContainer.getWindowToken() != null) {
                imm.hideSoftInputFromWindow(rootContainer.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {
        }
        if (etResult != null) etResult.clearFocus();
        View focused = rootContainer != null ? rootContainer.findFocus() : null;
        if (focused instanceof EditText) focused.clearFocus();
        if (!minimized && !dismissed && card != null && controller.isFocusable()) card.requestFocus();
    }

    private void releaseWindowFocus() {
        syncEditedTextIfNeeded(true);
        clearEditorFocus();
        controller.setFocusable(false);
    }

    private void syncEditedTextIfNeeded(boolean showToast) {
        if (!textModified || etResult == null) return;
        String raw = etResult.getText().toString();
        String trimmed = raw.trim();
        lastSyncedText = raw;
        textModified = false;
        if (!trimmed.isEmpty()) {
            OcrHistoryStore.updateLatest(trimmed, currentShort, currentRouteKey);
            com.shuatidazi.app.PhraseDockManager.refreshHistoryShortcut();
            UiUtils.copyText(ctx, trimmed, showToast ? "已同步修改到剪贴板" : null);
        }
        updateCountLabel(raw.length(), "已复制");
    }

    private void confirmCopyAndClose() {
        if (dismissed) return;
        if (explainController.isShowing()) {
            String txt = explainController.getCopyablePlainExplain();
            if (!txt.isEmpty()) UiUtils.copyText(ctx, txt, "已复制解析内容");
            closeWindow();
            return;
        }
        String toCopy = getSelectedOrAll();
        if (textModified && etResult != null) {
            String raw = etResult.getText().toString();
            String trimmed = raw.trim();
            lastSyncedText = raw;
            textModified = false;
            if (!trimmed.isEmpty()) {
                OcrHistoryStore.updateLatest(trimmed, currentShort, currentRouteKey);
                com.shuatidazi.app.PhraseDockManager.refreshHistoryShortcut();
            }
        }
        UiUtils.copyText(ctx, toCopy, "已复制到剪贴板");
        closeWindow();
    }

    private void onOverlayConfigChanged() {
        if (dismissed || rootContainer == null) return;
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        if (dm.widthPixels <= 0 || dm.heightPixels <= 0) return;
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        statusBarH = UiUtils.getStatusBarHeight(ctx);

        int peek = dp(44);
        int sw = UiUtils.clamp(savedExpandedBounds[2], dp(260), screenW - dp(12));
        int sh = UiUtils.clamp(savedExpandedBounds[3], dp(220), screenH - statusBarH - dp(16));
        savedExpandedBounds[0] = UiUtils.clamp(savedExpandedBounds[0], -sw + peek, screenW - peek);
        savedExpandedBounds[1] = UiUtils.clamp(savedExpandedBounds[1], statusBarH, screenH - dp(42));
        savedExpandedBounds[2] = sw;
        savedExpandedBounds[3] = sh;

        if (minimized) {
            int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            minimizedPill.measure(spec, spec);
            int pillW = Math.max(minimizedPill.getMeasuredWidth(), dp(96));
            int pillH = Math.max(minimizedPill.getMeasuredHeight(), dp(36));
            boolean snapRight = controller.getX() > screenW / 3;
            int targetX = snapRight ? Math.max(0, screenW - pillW - dp(4)) : dp(4);
            int targetY = UiUtils.clamp(controller.getY(), statusBarH + dp(4),
                    Math.max(statusBarH + dp(4), screenH - pillH - dp(16)));
            controller.update(targetX, targetY, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        } else {
            int nw = UiUtils.clamp(controller.getWidth(), dp(260), screenW - dp(12));
            int nh = UiUtils.clamp(controller.getHeight(), dp(220), screenH - statusBarH - dp(16));
            int nx = UiUtils.clamp(controller.getX(), -nw + peek, screenW - peek);
            int ny = UiUtils.clamp(controller.getY(), statusBarH, screenH - dp(42));
            controller.update(nx, ny, nw, nh);
        }
    }

    public void onForceRemoved() {
        if (dismissed) return;
        dismissed = true;
        explainController.cancelAndRelease();
        vocabController.invalidateBannerSeq();
        syncEditedTextIfNeeded(false);
        mainHandler.removeCallbacksAndMessages(null);
        TtsHelper.stop();
        AppExecutors.disconnectQuietly(activeRetryConnRef.getAndSet(null));
    }

    private void attachEditableFocusGuard(EditText et, final boolean refreshVocabOnUp) {
        et.setOnTouchListener((v, event) -> {
            int act = event.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                if (!controller.isFocusable()) controller.setFocusable(true);
            } else if (act == MotionEvent.ACTION_UP) {
                if (!controller.isFocusable()) controller.setFocusable(true);
                v.post(() -> {
                    v.requestFocus();
                    try {
                        InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
                    } catch (Throwable ignored) {
                    }
                });
                if (refreshVocabOnUp) mainHandler.postDelayed(vocabController::refreshButtons, 120L);
            }
            return false;
        });
    }

    private void minimizeWindow() {
        if (dismissed || minimized) return;
        syncEditedTextIfNeeded(true);
        minimized = true;
        savedExpandedBounds[0] = controller.getX();
        savedExpandedBounds[1] = controller.getY();
        savedExpandedBounds[2] = controller.getWidth();
        savedExpandedBounds[3] = controller.getHeight();

        releaseWindowFocus();
        modelDrawer.hide();
        hidePopupOverlay();
        card.setVisibility(View.GONE);
        minimizedPill.setVisibility(View.VISIBLE);

        int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        minimizedPill.measure(spec, spec);
        int pillW = Math.max(minimizedPill.getMeasuredWidth(), dp(96));
        int pillH = Math.max(minimizedPill.getMeasuredHeight(), dp(36));
        boolean snapRight = (savedExpandedBounds[0] + savedExpandedBounds[2] / 2) > (screenW / 2);
        int targetX = snapRight ? Math.max(0, screenW - pillW - dp(4)) : dp(4);
        int targetY = UiUtils.clamp(savedExpandedBounds[1], statusBarH + dp(4),
                Math.max(statusBarH + dp(4), screenH - pillH - dp(16)));
        controller.update(targetX, targetY, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void expandWindow() {
        if (dismissed || !minimized) return;
        minimized = false;
        minimizedPill.setVisibility(View.GONE);
        card.setVisibility(View.VISIBLE);

        int w = savedExpandedBounds[2] > 0 ? savedExpandedBounds[2] : dp(340);
        int h = savedExpandedBounds[3] > 0 ? savedExpandedBounds[3] : dp(320);
        int peek = dp(44);
        int rx = UiUtils.clamp(savedExpandedBounds[0], -w + peek, screenW - peek);
        int ry = UiUtils.clamp(savedExpandedBounds[1], statusBarH, screenH - dp(42));
        controller.update(rx, ry, w, h);
        controller.setFocusable(true);
        if (card != null) card.requestFocus();
    }

    private void closeWindow() {
        if (dismissed) return;
        syncEditedTextIfNeeded(true);
        dismissed = true;
        explainController.cancelAndRelease();
        vocabController.invalidateBannerSeq();
        releaseWindowFocus();
        mainHandler.removeCallbacksAndMessages(null);
        TtsHelper.stop();
        AppExecutors.disconnectQuietly(activeRetryConnRef.getAndSet(null));
        controller.dismiss();
    }

    private void attachWindowGestures() {
        VerifyWindowGestureHelper.attach(
                ctx, controller, minimizedPill, header, tvCount, resizeGrip,
                new VerifyWindowGestureHelper.Callbacks() {
                    @Override public boolean isMinimized() { return minimized; }
                    @Override public boolean isDismissed() { return dismissed; }
                    @Override public int getScreenW() { return screenW; }
                    @Override public int getScreenH() { return screenH; }
                    @Override public int getStatusBarH() { return statusBarH; }
                    @Override public void onClearEditorFocus() { clearEditorFocus(); }
                    @Override public void onMinimize() { minimizeWindow(); }
                    @Override public void onExpand() { expandWindow(); }
                });
    }

    private Button makeSubPill(String label, String bg, String fg, String stroke) {
        Button btn = UiKit.pillButton(ctx, label, bg, fg, stroke);
        btn.setTextSize(11.5f);
        return btn;
    }

    private void addWithRightMargin(LinearLayout parent, View child, int rightMarginDp, int heightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(heightDp));
        lp.rightMargin = dp(rightMarginDp);
        parent.addView(child, lp);
    }

    private int dp(int v) {
        return UiUtils.dp(ctx, v);
    }
}

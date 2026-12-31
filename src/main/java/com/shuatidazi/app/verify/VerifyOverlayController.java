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
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
import com.shuatidazi.app.VocabStore;
import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.model.EncodedImage;
import com.shuatidazi.app.model.PromptTemplates;

import java.net.HttpURLConnection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 识别结果核对浮窗控制器（从 MainActivity 2000 行巨型方法拆出）：
 * 涵盖编辑核对、合并换行、原生朗读、英文分词点选、SSE 流式讲解、生词本联动、
 * 右侧模型切换（含熔断冷却展示与繁忙一键切备用）、最小化贴边与自由拖放缩放。
 */
public final class VerifyOverlayController {
    private static final Pattern TOKEN_PATTERN =
            Pattern.compile("[A-Za-z]+(?:['’\\-][A-Za-z]+)*|[\\u4E00-\\u9FFF]+|\\d+(?:\\.\\d+)?");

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

    // 清晰的对象状态字段（取代原 18 个单元素数组闭包）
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
    private final AtomicReference<HttpURLConnection> activeExplainConnRef = new AtomicReference<>();
    private boolean explainShowing = false;
    private volatile boolean explaining = false;
    private boolean tapWordMode = false;
    private String lastExplainSource = "";
    private String lastExplainResult = "";
    private int explainSeq = 0;
    private int vocabBannerSeq = 0;
    private String pendingVocabAutoSyncWord = "";
    private String lastJustSavedWord = "";
    private long lastJustSavedAt = 0L;

    private final LinkedHashSet<Integer> selectedTokenIndices = new LinkedHashSet<>();
    private final List<String> tapTokens = new ArrayList<>();
    private final List<TextView> tapChipViews = new ArrayList<>();
    private final LinkedHashSet<String> appliedPhraseContents = new LinkedHashSet<>();
    private final Deque<String> phraseUndoStack = new ArrayDeque<>();
    private int savedCursorStart = -1;
    private int savedCursorEnd = -1;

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
    private LinearLayout vocabBanner;
    private TextView tvVocabBanner;
    private Button btnVocabBannerAct1;
    private Button btnVocabBannerAct2;
    private EditText etResult;
    private ScrollView tapWordScroll;
    private TextView tvTapSelected;
    private Button btnTapVocab;
    private WordFlowLayout wordFlow;
    private LinearLayout explainPanel;
    private ScrollView explainScroll;
    private TextView tvExplainMode;
    private TextView tvExplain;
    private int lastExplainMode = OcrRouter.EXPLAIN_MODE_GENERAL;
    private View phraseBarDivider;
    private LinearLayout phraseBar;
    private Button btnAllPhrases;
    private LinearLayout phraseChipRow;
    private VerifyModelDrawer modelDrawer;
    private FrameLayout popupOverlay;
    private LinearLayout popupHeaderSlot;
    private MaxHeightScrollView popupScroll;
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
                    backInvokedCallback = Api33BackCompat.register(this, VerifyOverlayController.this::handleEscape);
                }
            }

            @Override
            protected void onDetachedFromWindow() {
                if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
                    Api33BackCompat.unregister(this, backInvokedCallback);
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
                        if (consumedKeyCode == kc) {
                            consumedKeyCode = 0;
                        } else {
                            handleEscape();
                        }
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
                            if (event.getRepeatCount() == 0) {
                                consumedConfirmKeyCode = kc;
                            }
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

        refreshVocabButtons();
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

    private String overlayBodyBg() {
        return dark ? "#162032" : "#F4F7FB";
    }

    private String overlayChromeBg() {
        return dark ? "#0F172A" : "#E8EEF6";
    }

    private String overlayBorderColor() {
        return dark ? "#475569" : "#64748B";
    }

    private String overlayDividerColor() {
        return dark ? "#283548" : "#CBD5E1";
    }

    private String overlayNeutralPillBg() {
        return dark ? "#1E293B" : "#FFFFFF";
    }

    private String overlayNeutralPillStroke() {
        return dark ? "#334155" : "#CBD5E1";
    }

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
            if (tapWordMode) rebuildTapWordChips();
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
            String toRead = explainShowing
                    ? (lastExplainSource.isEmpty() ? etResult.getText().toString().trim() : lastExplainSource)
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
        btnTapWord.setOnClickListener(v -> setTapWordMode(!tapWordMode));
        addWithRightMargin(englishGroup, btnTapWord, 6, 26);

        Button btnVocabRoot = makeSubPill("词汇/词根", UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        btnVocabRoot.setOnClickListener(v -> launchStreamingExplain(OcrRouter.EXPLAIN_MODE_VOCAB, null));
        addWithRightMargin(englishGroup, btnVocabRoot, 6, 26);

        Button btnLongSent = makeSubPill("长难句拆解",
                dark ? "#2E1065" : "#F5F3FF", dark ? "#C4B5FD" : "#6D28D9", dark ? "#5B21B6" : "#DDD6FE");
        btnLongSent.setOnClickListener(v -> launchStreamingExplain(OcrRouter.EXPLAIN_MODE_SENTENCE, null));
        addWithRightMargin(englishGroup, btnLongSent, 6, 26);

        btnAddVocab = makeSubPill("+ 生词本", UiKit.amberSoftBg(ctx), UiKit.amberText(ctx), UiKit.amberSoftStroke(ctx));
        btnAddVocab.setOnClickListener(this::handleVocabClick);
        btnAddVocab.setOnLongClickListener(v -> {
            showVocabQuickEditor(getVocabCandidateWord());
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
        buildVocabBanner(editorCol);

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

        buildTapWordArea(editorCol);
        buildExplainPanel(editorCol);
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

    private void buildVocabBanner(LinearLayout parent) {
        vocabBanner = new LinearLayout(ctx);
        vocabBanner.setOrientation(LinearLayout.HORIZONTAL);
        vocabBanner.setGravity(Gravity.CENTER_VERTICAL);
        vocabBanner.setPadding(dp(10), dp(6), dp(6), dp(6));
        vocabBanner.setVisibility(View.GONE);

        tvVocabBanner = new TextView(ctx);
        tvVocabBanner.setTextSize(12f);
        tvVocabBanner.setMaxLines(2);
        tvVocabBanner.setEllipsize(TextUtils.TruncateAt.END);
        vocabBanner.addView(tvVocabBanner, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnVocabBannerAct1 = UiKit.pillButton(ctx, "", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnVocabBannerAct1.setTextSize(11f);
        btnVocabBannerAct1.setPadding(dp(8), 0, dp(8), 0);
        btnVocabBannerAct1.setVisibility(View.GONE);
        LinearLayout.LayoutParams vb1Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24));
        vb1Lp.leftMargin = dp(6);
        vocabBanner.addView(btnVocabBannerAct1, vb1Lp);

        btnVocabBannerAct2 = UiKit.pillButton(ctx, "", UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnVocabBannerAct2.setTextSize(11f);
        btnVocabBannerAct2.setPadding(dp(8), 0, dp(8), 0);
        btnVocabBannerAct2.setVisibility(View.GONE);
        LinearLayout.LayoutParams vb2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24));
        vb2Lp.leftMargin = dp(4);
        vocabBanner.addView(btnVocabBannerAct2, vb2Lp);

        TextView btnCloseBanner = new TextView(ctx);
        btnCloseBanner.setText("✕");
        btnCloseBanner.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
        btnCloseBanner.setTextSize(12.5f);
        btnCloseBanner.setPadding(dp(6), dp(2), dp(4), dp(2));
        btnCloseBanner.setOnClickListener(v -> vocabBanner.setVisibility(View.GONE));
        vocabBanner.addView(btnCloseBanner);

        parent.addView(vocabBanner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void buildTapWordArea(LinearLayout parent) {
        tapWordScroll = new ScrollView(ctx);
        tapWordScroll.setVisibility(View.GONE);
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(12), dp(8), dp(12), dp(10));

        LinearLayout hintRow = new LinearLayout(ctx);
        hintRow.setOrientation(LinearLayout.HORIZONTAL);
        hintRow.setGravity(Gravity.CENTER_VERTICAL);
        tvTapSelected = UiKit.text(ctx, "轻点英文词块选取（支持连点多个词）", 11.5f, UiKit.textSub(ctx), false);
        tvTapSelected.setSingleLine(true);
        tvTapSelected.setEllipsize(TextUtils.TruncateAt.END);
        hintRow.addView(tvTapSelected, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnTapVocab = UiKit.pillButton(ctx, "+ 生词本", UiKit.amberSoftBg(ctx), UiKit.amberText(ctx), UiKit.amberSoftStroke(ctx));
        btnTapVocab.setTextSize(11f);
        btnTapVocab.setPadding(dp(9), 0, dp(9), 0);
        btnTapVocab.setVisibility(View.GONE);
        btnTapVocab.setOnClickListener(this::handleVocabClick);
        btnTapVocab.setOnLongClickListener(v -> {
            showVocabQuickEditor(getVocabCandidateWord());
            return true;
        });
        LinearLayout.LayoutParams tvbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24));
        tvbLp.leftMargin = dp(6);
        tvbLp.rightMargin = dp(2);
        hintRow.addView(btnTapVocab, tvbLp);

        TextView btnClearTap = UiKit.text(ctx, "清空", 11.5f, UiKit.blueText(ctx), true);
        btnClearTap.setPadding(dp(8), dp(2), dp(4), dp(2));
        btnClearTap.setOnClickListener(v -> rebuildTapWordChips());
        hintRow.addView(btnClearTap);
        wrap.addView(hintRow, UiKit.matchWrap(ctx, 0));

        wordFlow = new WordFlowLayout(ctx, dp(6), dp(6));
        wrap.addView(wordFlow, UiKit.matchWrap(ctx, 8));
        tapWordScroll.addView(wrap);
        parent.addView(tapWordScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void buildExplainPanel(LinearLayout parent) {
        explainPanel = new LinearLayout(ctx);
        explainPanel.setOrientation(LinearLayout.VERTICAL);
        explainPanel.setVisibility(View.GONE);

        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(6), dp(10), dp(6));
        topBar.setBackgroundColor(Color.parseColor(overlayChromeBg()));

        tvExplainMode = UiKit.text(ctx, "AI 讲解", 12f, UiKit.greenText(ctx), true);
        tvExplainMode.setSingleLine(true);
        tvExplainMode.setEllipsize(TextUtils.TruncateAt.END);
        topBar.addView(tvExplainMode, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnRetryExplain = UiKit.pillButton(ctx, "↻ 重讲",
                UiKit.greenSoftBg(ctx), UiKit.greenText(ctx), UiKit.greenSoftStroke(ctx));
        btnRetryExplain.setTextSize(11f);
        btnRetryExplain.setPadding(dp(9), 0, dp(9), 0);
        btnRetryExplain.setOnClickListener(v -> launchStreamingExplain(
                lastExplainMode,
                lastExplainSource.trim().isEmpty() ? null : lastExplainSource));
        addWithRightMargin(topBar, btnRetryExplain, 6, 25);

        Button btnCopyExplain = UiKit.pillButton(ctx, "复制解析", overlayNeutralPillBg(), UiKit.textBody(ctx), overlayNeutralPillStroke());
        btnCopyExplain.setTextSize(11f);
        btnCopyExplain.setPadding(dp(9), 0, dp(9), 0);
        btnCopyExplain.setOnClickListener(v -> {
            String txt = tvExplain.getText().toString().trim();
            if (!txt.isEmpty()) UiUtils.copyText(ctx, txt, "已复制解析内容");
        });
        topBar.addView(btnCopyExplain, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(25)));
        explainPanel.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        explainPanel.addView(overlayDivider());

        explainScroll = new ScrollView(ctx);
        tvExplain = new TextView(ctx);
        tvExplain.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
        tvExplain.setTextSize(14.5f);
        tvExplain.setLineSpacing(dp(3), 1.18f);
        tvExplain.setTextIsSelectable(true);
        tvExplain.setPadding(dp(14), dp(10), dp(14), dp(14));
        explainScroll.addView(tvExplain);
        explainPanel.addView(explainScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        parent.addView(explainPanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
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
        int vis = (!explainShowing && !tapWordMode) ? View.VISIBLE : View.GONE;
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
            btnAllPhrases.setText("💬 已拼" + appliedCount + " ▾");
            applyPillStyle(btnAllPhrases, "💬 已拼" + appliedCount + " ▾",
                    UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        } else if (list.size() > VerifyPhraseHelper.MAX_INLINE_CHIPS) {
            String label = "💬 " + list.size() + "条 ▾";
            applyPillStyle(btnAllPhrases, label,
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                chip.setTooltipText(tip);
            }

            chip.setOnClickListener(v -> {
                try {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                } catch (Throwable ignored) {
                }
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
        if (appliedPhraseContents.isEmpty()) return;
        appliedPhraseContents.removeIf(c -> !VerifyPhraseHelper.containsPhraseSegment(text, c));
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
        int safeCursor = Math.max(0, Math.min(newText.length(), cursorPos));
        etResult.setSelection(safeCursor);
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

        popupScroll = new MaxHeightScrollView(ctx);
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
                    if (nextTier != footerTier) {
                        applyFooterTier(nextTier);
                    }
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
                if (appliedPhraseContents.size() != prevApplied) {
                    refreshPhrases();
                }
                refreshVocabButtons();
            }
        });

        btnExplain = UiKit.pillButton(ctx, "译/释", UiKit.greenSoftBg(ctx), UiKit.greenText(ctx), UiKit.greenSoftStroke(ctx));
        btnExplain.setTextSize(11.5f);
        btnExplain.setSingleLine(true);
        btnExplain.setMinWidth(0);
        btnExplain.setMinimumWidth(0);
        btnExplain.setPadding(dp(10), 0, dp(10), 0);
        btnExplain.setOnClickListener(v -> {
            if (explainShowing) {
                exitExplainView();
            } else {
                launchStreamingExplain(OcrRouter.EXPLAIN_MODE_GENERAL, null);
            }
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
        int explainW = estimateTextPillWidth(btnExplain, explainShowing ? "返回原文" : "译/释", 10);
        String aiLabel = currentAiTarget.label + " ▾";
        int aiStudioW = Math.min(dp(136), estimateTextPillWidth(btnAiStudio, aiLabel, 11));
        int aiChatW = estimateTextPillWidth(btnAiChat, explainShowing ? "追问" : "AI 对话", 10);
        int gripW = dp(24);
        int margins = dp(5) * 4 + dp(3);
        if (tier == VerifyFooterHelper.TIER_FULL) {
            int shareW = estimateTextPillWidth(btnShare, "分享", 9);
            int copyW = estimateTextPillWidth(btnCopyOnly, "复制", 9);
            return explainW + aiStudioW + aiChatW + shareW + copyW + gripW + margins + dp(5);
        }
        return explainW + aiStudioW + aiChatW + dp(30) + dp(30) + gripW + margins + dp(5);
    }

    private int estimateTextPillWidth(Button btn, String text, int padHorizontalDp) {
        if (btn == null) return dp(48);
        String safe = text == null ? "" : text;
        float textW = btn.getPaint().measureText(safe);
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
                    int iconPx = dp(14);
                    int padH = Math.max(0, (dp(30) - iconPx) / 2);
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
                int iconPx = dp(14);
                int padH = Math.max(0, (dp(30) - iconPx) / 2);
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

        if (btnFooterMore != null) {
            btnFooterMore.setVisibility(overflowShare ? View.VISIBLE : View.GONE);
        }

        if (tvCount != null) {
            tvCount.setVisibility(overflowShare ? View.GONE : View.VISIBLE);
            tvCount.setText(VerifyFooterHelper.formatCountText(lastCountLen, lastCountStatus, tier));
        }
    }

    private void updateCountLabel(int charCount, String statusSuffix) {
        lastCountLen = Math.max(0, charCount);
        if (statusSuffix != null && !statusSuffix.isEmpty()) {
            lastCountStatus = statusSuffix;
        }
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
                if (OcrRouter.isExplicitNoTextResponse(raw)) {
                    throw new Exception("模型判断图片中无文字内容");
                }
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
                    if (tapWordMode) rebuildTapWordChips();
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
                        if (!dismissed && !isRetrying) {
                            retryStatusBar.setVisibility(View.GONE);
                        }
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

    private void launchStreamingExplain(final int mode, String explicitSrc) {
        clearEditorFocus();
        final int mySeq = ++explainSeq;
        if (explaining) {
            AppExecutors.disconnectQuietly(activeExplainConnRef.getAndSet(null));
        }
        final String src = (explicitSrc != null && !explicitSrc.trim().isEmpty())
                ? explicitSrc.trim() : getSelectedOrAll();
        if (src.isEmpty()) return;

        OcrRouter.Route route = OcrRouter.findRouteByKey(currentRouteKey, cfg);
        if (route == null || route.dedicatedOcr) {
            route = OcrRouter.findHealthyGeneralRoute(cfg, null);
        }
        if (route == null) {
            showVocabBanner(false, true, "请先配置至少一个通用模型才能使用 AI 讲解", null, null, null, null, 4000L);
            return;
        }
        final OcrRouter.Route chosenRoute = route;
        final int role = currentRole;
        lastExplainMode = mode;
        String modeTitle = mode == OcrRouter.EXPLAIN_MODE_VOCAB ? "📖 词汇与词根精讲"
                : (mode == OcrRouter.EXPLAIN_MODE_SENTENCE ? "🧩 长难句结构拆解"
                : ("✨ " + OcrRouter.getExplainRoleName(ctx, role)));
        tvExplainMode.setText(modeTitle + " · " + chosenRoute.shortLabel);
        lastExplainSource = src;
        lastExplainResult = "";

        explaining = true;
        explainShowing = true;
        if (btnMergeLines != null) btnMergeLines.setVisibility(View.GONE);
        etResult.setVisibility(View.GONE);
        tapWordScroll.setVisibility(View.GONE);
        explainPanel.setVisibility(View.VISIBLE);
        updatePhraseBarVisibility();
        tvExplain.setText("⏳ 正在流式生成...");
        if (explainScroll != null) explainScroll.scrollTo(0, 0);
        btnExplain.setText("返回原文");
        if (btnAiChat != null) btnAiChat.setText("追问");
        refreshVocabButtons();

        AppExecutors.runNetwork(() -> {
            String finalOut = "";
            boolean ok = true;
            try {
                finalOut = OcrRouter.explainTextStream(
                        src, mode, role, chosenRoute, cfg, activeExplainConnRef,
                        () -> dismissed || mySeq != explainSeq,
                        accumulated -> mainHandler.post(() -> {
                            if (dismissed || mySeq != explainSeq) return;
                            boolean follow = isScrollNearBottom(explainScroll, dp(72));
                            lastExplainResult = accumulated;
                            tvExplain.setText(accumulated);
                            if (follow && explainScroll != null) {
                                explainScroll.post(() -> {
                                    if (!dismissed && explainScroll != null && explainScroll.getChildCount() > 0) {
                                        int targetY = Math.max(0, explainScroll.getChildAt(0).getHeight()
                                                - explainScroll.getHeight() + explainScroll.getPaddingBottom());
                                        explainScroll.scrollTo(0, targetY);
                                    }
                                });
                            }
                        }));
            } catch (Exception e) {
                ok = false;
                finalOut = "解析失败：" + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            }
            final String result = finalOut;
            final boolean success = ok;
            final OcrRouter.Route fallbackGeneral = !success
                    ? OcrRouter.findHealthyGeneralRoute(cfg, chosenRoute.routeKey) : null;
            mainHandler.post(() -> {
                if (mySeq != explainSeq) return;
                explaining = false;
                if (dismissed || !explainShowing) return;
                if (!success) {
                    modelDrawer.refreshHighlights();
                    if (lastExplainResult.isEmpty()) {
                        exitExplainView();
                        showVocabBanner(false, true, result,
                                fallbackGeneral != null ? ("换 " + fallbackGeneral.shortLabel) : null,
                                fallbackGeneral != null ? () -> {
                                    currentRouteKey = fallbackGeneral.routeKey;
                                    currentShort = fallbackGeneral.shortLabel;
                                    tvModelChip.setText(currentShort + " ▾");
                                    modelDrawer.updateCurrentRoute(currentRouteKey);
                                    launchStreamingExplain(mode, src);
                                } : null,
                                null, null, 6000L);
                    } else {
                        tvExplain.setText(lastExplainResult + "\n\n[" + result + "]");
                    }
                    return;
                }
                lastExplainResult = result;
                tvExplain.setText(result.isEmpty() ? "（模型未返回内容）" : result);
                syncVocabAfterExplain(src, mode, result);
                refreshVocabButtons();
            });
        });
    }

    private void syncVocabAfterExplain(String src, int mode, String result) {
        final String normSrc = VocabStore.normalizeWord(src);
        if (normSrc.isEmpty() || normSrc.length() > 80 || result.trim().isEmpty()) return;
        VocabStore.Entry saved = VocabStore.findByWord(ctx, normSrc);
        boolean wantAutoSync = normSrc.equalsIgnoreCase(pendingVocabAutoSyncWord)
                || (mode == OcrRouter.EXPLAIN_MODE_VOCAB && saved != null && saved.meaning.isEmpty());
        if (wantAutoSync) {
            String[] meta = VocabStore.parseWordMetaFromExplain(normSrc, result);
            if (!meta[0].isEmpty() || !meta[1].isEmpty()) {
                VocabStore.upsert(ctx, normSrc, meta[0], meta[1]);
                pendingVocabAutoSyncWord = "";
                refreshTapChipStyles();
                showVocabBanner(true, false,
                        "✨ 已自动补全生词「" + normSrc + "」的音标与释义",
                        "编辑", () -> showVocabQuickEditor(normSrc),
                        "查看词本", this::openVocabBook, 5000L);
            }
        }
    }

    private void exitExplainView() {
        explainSeq++;
        if (explaining) {
            AppExecutors.disconnectQuietly(activeExplainConnRef.getAndSet(null));
            explaining = false;
        }
        explainShowing = false;
        explainPanel.setVisibility(View.GONE);
        if (btnMergeLines != null) btnMergeLines.setVisibility(View.VISIBLE);
        if (tapWordMode) {
            tapWordScroll.setVisibility(View.VISIBLE);
            etResult.setVisibility(View.GONE);
        } else {
            etResult.setVisibility(View.VISIBLE);
            tapWordScroll.setVisibility(View.GONE);
        }
        updatePhraseBarVisibility();
        btnExplain.setText("译/释");
        if (btnAiChat != null) btnAiChat.setText("AI 对话");
        refreshVocabButtons();
    }

    private void setTapWordMode(boolean enable) {
        clearEditorFocus();
        if (explainShowing) exitExplainView();
        tapWordMode = enable;
        if (tapWordMode) {
            rebuildTapWordChips();
            etResult.setVisibility(View.GONE);
            tapWordScroll.setVisibility(View.VISIBLE);
            btnTapWord.setBackground(UiKit.rounded(ctx, UiKit.BLUE, 18, null));
            btnTapWord.setTextColor(Color.WHITE);
            btnTapWord.setText("✎ 编辑");
        } else {
            tapWordScroll.setVisibility(View.GONE);
            etResult.setVisibility(View.VISIBLE);
            btnTapWord.setBackground(UiKit.rounded(ctx, overlayNeutralPillBg(), 18, overlayNeutralPillStroke()));
            btnTapWord.setTextColor(Color.parseColor(UiKit.textBody(ctx)));
            btnTapWord.setText("👆 点词");
        }
        updatePhraseBarVisibility();
        refreshVocabButtons();
    }

    private void rebuildTapWordChips() {
        wordFlow.removeAllViews();
        tapTokens.clear();
        tapChipViews.clear();
        selectedTokenIndices.clear();
        Matcher m = TOKEN_PATTERN.matcher(etResult.getText().toString());
        while (m.find()) {
            final int tokenIdx = tapTokens.size();
            final String tok = m.group();
            tapTokens.add(tok);
            TextView chip = new TextView(ctx);
            chip.setText(tok);
            chip.setTextSize(14f);
            chip.setPadding(dp(8), dp(5), dp(8), dp(5));
            chip.setOnClickListener(v -> {
                if (selectedTokenIndices.contains(tokenIdx)) selectedTokenIndices.remove(tokenIdx);
                else selectedTokenIndices.add(tokenIdx);
                refreshTapChipStyles();
                updateTapSelectedSummary();
            });
            tapChipViews.add(chip);
            wordFlow.addView(chip);
            if (tapTokens.size() >= 220) break;
        }
        refreshTapChipStyles();
        updateTapSelectedSummary();
    }

    private void refreshTapChipStyles() {
        if (tapChipViews.isEmpty()) return;
        Set<String> savedLower = new HashSet<>();
        for (VocabStore.Entry ve : VocabStore.load(ctx)) {
            savedLower.add(ve.word.toLowerCase(Locale.ROOT));
        }
        for (int i = 0; i < tapChipViews.size() && i < tapTokens.size(); i++) {
            TextView chip = tapChipViews.get(i);
            if (selectedTokenIndices.contains(i)) {
                chip.setBackground(UiKit.rounded(ctx, UiKit.BLUE, 8, null));
                chip.setTextColor(Color.WHITE);
            } else if (savedLower.contains(VocabStore.normalizeWord(tapTokens.get(i)).toLowerCase(Locale.ROOT))) {
                chip.setBackground(UiKit.rounded(ctx, UiKit.greenSoftBg(ctx), 8, UiKit.greenSoftStroke(ctx)));
                chip.setTextColor(Color.parseColor(UiKit.greenText(ctx)));
            } else {
                chip.setBackground(UiKit.rounded(ctx, UiKit.bgSurface(ctx), 8, UiKit.border(ctx)));
                chip.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
            }
        }
    }

    private void updateTapSelectedSummary() {
        if (selectedTokenIndices.isEmpty()) {
            tvTapSelected.setText("轻点英文词块选取（绿底为已收藏）");
            tvTapSelected.setTextColor(Color.parseColor(UiKit.textSub(ctx)));
        } else {
            tvTapSelected.setText("已选：" + getSelectedOrAll());
            tvTapSelected.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
        }
        refreshVocabButtons();
    }

    private String getSelectedOrAll() {
        if (tapWordMode && !selectedTokenIndices.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (Integer idx : selectedTokenIndices) {
                if (idx >= 0 && idx < tapTokens.size()) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(tapTokens.get(idx));
                }
            }
            String res = sb.toString().trim();
            if (!res.isEmpty()) return res;
        }
        int ss = Math.min(etResult.getSelectionStart(), etResult.getSelectionEnd());
        int se = Math.max(etResult.getSelectionStart(), etResult.getSelectionEnd());
        String full = etResult.getText().toString();
        if (ss >= 0 && se > ss && se <= full.length()) {
            String sel = full.substring(ss, se).trim();
            if (!sel.isEmpty()) return sel;
        }
        return full.trim();
    }

    private String getVocabCandidateWord() {
        return VocabStore.normalizeWord(explainShowing ? lastExplainSource : getSelectedOrAll());
    }

    private void refreshVocabButtons() {
        String cand = getVocabCandidateWord();
        VocabStore.Entry existing = (!cand.isEmpty() && cand.length() <= 80) ? VocabStore.findByWord(ctx, cand) : null;
        boolean hasRicherExplain = false;
        if (existing != null && cand.equalsIgnoreCase(VocabStore.normalizeWord(lastExplainSource))
                && !lastExplainResult.trim().isEmpty()) {
            String[] meta = VocabStore.parseWordMetaFromExplain(cand, lastExplainResult);
            hasRicherExplain = (!meta[0].isEmpty() && existing.phonetic.isEmpty())
                    || (!meta[1].isEmpty() && existing.meaning.isEmpty());
        }

        String mainLabel, tapLabel, bg, fg, stroke;
        if (existing != null && hasRicherExplain) {
            mainLabel = "↻ 补全释义";
            tapLabel = "↻ 补释义";
            bg = UiKit.blueSoftBg(ctx);
            fg = UiKit.blueText(ctx);
            stroke = UiKit.blueSoftStroke(ctx);
        } else if (existing != null) {
            mainLabel = "✓ 已在生词本";
            tapLabel = "✓ 已收藏";
            bg = UiKit.greenSoftBg(ctx);
            fg = UiKit.greenText(ctx);
            stroke = UiKit.greenSoftStroke(ctx);
        } else {
            mainLabel = "+ 生词本";
            tapLabel = "+ 收藏";
            bg = UiKit.amberSoftBg(ctx);
            fg = UiKit.amberText(ctx);
            stroke = UiKit.amberSoftStroke(ctx);
        }

        applyPillStyle(btnAddVocab, mainLabel, bg, fg, stroke);
        applyPillStyle(btnTapVocab, tapLabel, bg, fg, stroke);
        btnTapVocab.setVisibility(selectedTokenIndices.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void applyPillStyle(Button b, String label, String bg, String fg, String stroke) {
        b.setText(label);
        b.setBackground(UiKit.rounded(ctx, bg, 18, stroke));
        b.setTextColor(Color.parseColor(fg));
    }

    private void handleVocabClick(View anchor) {
        if (anchor != null) {
            try {
                anchor.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            } catch (Throwable ignored) {
            }
            anchor.animate().cancel();
            anchor.animate().scaleX(1.08f).scaleY(1.08f).setDuration(85L)
                    .withEndAction(() -> anchor.animate().scaleX(1f).scaleY(1f).setDuration(110L).start())
                    .start();
        }
        final String word = getVocabCandidateWord();
        if (word.isEmpty()) {
            showVocabBanner(false, true, "请先点选或选中要收藏的单词/短语",
                    "👆 点词", () -> setTapWordMode(true),
                    "手动添加", () -> showVocabQuickEditor(""), 4500L);
            return;
        }
        if (word.length() > 80) {
            if (!explainShowing && !tapWordMode) {
                setTapWordMode(true);
                showVocabBanner(false, true, "全文较长，已切至点词模式：轻点词块后再收藏",
                        "手动添加", () -> showVocabQuickEditor(""), null, null, 6000L);
            } else {
                showVocabBanner(false, true, "选中内容超过 80 字，请选具体单词或短语",
                        explainShowing ? "👆 去点词" : null,
                        explainShowing ? () -> { exitExplainView(); setTapWordMode(true); } : null,
                        "手动添加", () -> showVocabQuickEditor(""), 5000L);
            }
            return;
        }

        VocabStore.Entry existing = VocabStore.findByWord(ctx, word);
        boolean isSameExplain = word.equalsIgnoreCase(VocabStore.normalizeWord(lastExplainSource));
        String[] meta = VocabStore.parseWordMetaFromExplain(word, isSameExplain ? lastExplainResult : "");
        boolean hasRicherMeta = existing != null && (
                (!meta[0].isEmpty() && existing.phonetic.isEmpty())
                        || (!meta[1].isEmpty() && (existing.meaning.isEmpty() || !meta[1].equals(existing.meaning))));

        if (existing != null && !hasRicherMeta) {
            if (explaining && isSameExplain) {
                pendingVocabAutoSyncWord = word;
                showVocabBanner(false, false, "「" + word + "」已在生词本，讲解完成后自动同步释义",
                        "查看词本", this::openVocabBook, null, null, 4500L);
                return;
            }
            if (word.equalsIgnoreCase(lastJustSavedWord) && System.currentTimeMillis() - lastJustSavedAt < 600L) {
                return;
            }
            showVocabQuickEditor(word);
            return;
        }

        boolean isNew = VocabStore.upsert(ctx, word, meta[0], meta[1]);
        lastJustSavedWord = word;
        lastJustSavedAt = System.currentTimeMillis();
        if (explaining && isSameExplain) pendingVocabAutoSyncWord = word;
        refreshVocabButtons();
        refreshTapChipStyles();

        int totalCount = VocabStore.countTotal(ctx);
        if (isNew) {
            if (!meta[1].isEmpty()) {
                String msg = "✓ 已加入生词本「" + word + "」" + (meta[0].isEmpty() ? "" : " " + meta[0]) + "（共 " + totalCount + " 词）";
                showVocabBanner(true, false, msg, "编辑", () -> showVocabQuickEditor(word), "查看词本", this::openVocabBook, 5000L);
            } else if (explaining && isSameExplain) {
                showVocabBanner(true, false, "✓ 已加入生词本「" + word + "」，讲解完自动补释义",
                        "编辑", () -> showVocabQuickEditor(word), "查看词本", this::openVocabBook, 5000L);
            } else {
                showVocabBanner(true, false, "✓ 已加入生词本「" + word + "」（暂无释义）",
                        "✨ AI补释义", () -> {
                            pendingVocabAutoSyncWord = word;
                            launchStreamingExplain(OcrRouter.EXPLAIN_MODE_VOCAB, word);
                        }, "查看词本", this::openVocabBook, 5500L);
            }
        } else {
            showVocabBanner(true, false, "✓ 已同步音标与释义至「" + word + "」",
                    "编辑", () -> showVocabQuickEditor(word), "查看词本", this::openVocabBook, 4800L);
        }
    }

    private void showVocabBanner(
            boolean success, boolean warn, String msg,
            String act1Label, Runnable act1,
            String act2Label, Runnable act2,
            long autoHideMs) {
        final int seq = ++vocabBannerSeq;
        String bg = success ? UiKit.greenSoftBg(ctx) : (warn ? UiKit.amberSoftBg(ctx) : UiKit.blueSoftBg(ctx));
        String fg = success ? UiKit.greenText(ctx) : (warn ? UiKit.amberText(ctx) : UiKit.blueText(ctx));
        vocabBanner.setBackgroundColor(Color.parseColor(bg));
        tvVocabBanner.setTextColor(Color.parseColor(fg));
        tvVocabBanner.setText(msg);

        bindBannerAction(btnVocabBannerAct1, act1Label, act1);
        bindBannerAction(btnVocabBannerAct2, act2Label, act2);

        vocabBanner.setVisibility(View.VISIBLE);
        vocabBanner.setAlpha(0f);
        vocabBanner.animate().alpha(1f).setDuration(140L).start();

        if (autoHideMs > 0L) {
            mainHandler.postDelayed(() -> {
                if (!dismissed && vocabBannerSeq == seq) vocabBanner.setVisibility(View.GONE);
            }, autoHideMs);
        }
    }

    private void bindBannerAction(Button btn, String label, Runnable action) {
        if (label != null && !label.isEmpty() && action != null) {
            btn.setText(label);
            btn.setVisibility(View.VISIBLE);
            btn.setOnClickListener(v -> {
                vocabBanner.setVisibility(View.GONE);
                action.run();
            });
        } else {
            btn.setVisibility(View.GONE);
            btn.setOnClickListener(null);
        }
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
                    if (explainShowing) exitExplainView();
                    suppressTextWatcher = true;
                    etResult.setText(text);
                    etResult.setSelection(text.length());
                    suppressTextWatcher = false;
                    lastSyncedText = text;
                    textModified = false;
                    updateCountLabel(text.length(), "已复制");
                    UiUtils.copyText(ctx, text, null);
                    if (tapWordMode) rebuildTapWordChips();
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
                    String chipLabel = "🎭 " + OcrRouter.getExplainRoleShort(ctx, rIdx) + " ▾";
                    btnRoleChip.setText(chipLabel);
                    if (explainShowing) {
                        launchStreamingExplain(OcrRouter.EXPLAIN_MODE_GENERAL, null);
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

    private void showVocabQuickEditor(String prefillRaw) {
        modelDrawer.hide();
        VerifyPopupHelper.populateVocabQuickEditor(
                ctx, popupSlots, prefillRaw, lastExplainSource, lastExplainResult,
                this::hidePopupOverlay,
                new VerifyPopupHelper.VocabEditorCallbacks() {
                    @Override public void attachFocusGuard(EditText et) { attachEditableFocusGuard(et, false); }
                    @Override public void openVocabBook() { VerifyOverlayController.this.openVocabBook(); }
                    @Override
                    public void onRemoved(VocabStore.Entry removed) {
                        refreshVocabButtons();
                        refreshTapChipStyles();
                        showVocabBanner(false, true, "已从生词本移出「" + removed.word + "」",
                                "撤销", () -> {
                                    VocabStore.upsert(ctx, removed.word, removed.phonetic, removed.meaning);
                                    refreshVocabButtons();
                                    refreshTapChipStyles();
                                    showVocabBanner(true, false, "✓ 已恢复「" + removed.word + "」",
                                            "查看词本", VerifyOverlayController.this::openVocabBook, null, null, 3500L);
                                }, null, null, 4500L);
                    }
                    @Override
                    public void onSaved(boolean wasExisting, String word, String meaning) {
                        refreshVocabButtons();
                        refreshTapChipStyles();
                        showVocabBanner(true, false,
                                (wasExisting ? "✓ 已更新生词「" : "✓ 已加入生词本「") + word + "」",
                                meaning.isEmpty() ? "✨ AI补释义" : "编辑",
                                meaning.isEmpty() ? () -> {
                                    pendingVocabAutoSyncWord = word;
                                    launchStreamingExplain(OcrRouter.EXPLAIN_MODE_VOCAB, word);
                                } : () -> showVocabQuickEditor(word),
                                "查看词本", VerifyOverlayController.this::openVocabBook, 4800L);
                    }
                });
        showPopupOverlay("vocab");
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
        if (explainShowing) {
            src = !lastExplainSource.trim().isEmpty()
                    ? lastExplainSource.trim()
                    : (etResult != null ? etResult.getText().toString().trim() : "");
            exp = !lastExplainResult.trim().isEmpty()
                    ? lastExplainResult.trim()
                    : (tvExplain != null ? tvExplain.getText().toString().trim() : "");
            if (exp.startsWith("⏳")) exp = "";
            if (currentRole == OcrRouter.EXPLAIN_ROLE_MEDICAL) {
                scene = PromptTemplates.CHAT_SCENE_MEDICAL;
                sceneId = "medical";
            } else if (currentRole == OcrRouter.EXPLAIN_ROLE_CIVIL) {
                scene = PromptTemplates.CHAT_SCENE_CIVIL;
                sceneId = "civil";
            } else {
                // 修复语言角色追问被错误映射为翻译场景导致中文追问被译成英文的问题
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

    /** Esc / 返回：先收起子层（弹层/模型抽屉），再关闭整个识别窗口。已关闭或已最小化则返回 false。 */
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

    /** 仅收起软键盘并清除输入框焦点，保持浮窗本身继续接收 Esc 按键。 */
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
        if (!minimized && !dismissed && card != null && controller.isFocusable()) {
            card.requestFocus();
        }
    }

    /** 释放整个浮窗的窗口焦点（点窗外、最小化、关闭时调用），把键盘焦点交还下层应用。 */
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
        if (explainShowing && tvExplain != null) {
            String txt = tvExplain.getText().toString().trim();
            if (!txt.isEmpty() && !txt.startsWith("⏳")) {
                UiUtils.copyText(ctx, txt, "已复制解析内容");
            }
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

    private static boolean isScrollNearBottom(ScrollView sv, int thresholdPx) {
        if (sv == null || sv.getChildCount() == 0) return true;
        int diff = sv.getChildAt(0).getBottom() - (sv.getHeight() + sv.getScrollY());
        return diff <= thresholdPx;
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
        int sx = UiUtils.clamp(savedExpandedBounds[0], -sw + peek, screenW - peek);
        int sy = UiUtils.clamp(savedExpandedBounds[1], statusBarH, screenH - dp(42));
        savedExpandedBounds[0] = sx;
        savedExpandedBounds[1] = sy;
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
        explainSeq++;
        vocabBannerSeq++;
        syncEditedTextIfNeeded(false);
        mainHandler.removeCallbacksAndMessages(null);
        TtsHelper.stop();
        AppExecutors.disconnectQuietly(activeRetryConnRef.getAndSet(null));
        AppExecutors.disconnectQuietly(activeExplainConnRef.getAndSet(null));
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
                if (refreshVocabOnUp) mainHandler.postDelayed(this::refreshVocabButtons, 120L);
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
        explainSeq++;
        vocabBannerSeq++;
        releaseWindowFocus();
        mainHandler.removeCallbacksAndMessages(null);
        TtsHelper.stop();
        AppExecutors.disconnectQuietly(activeRetryConnRef.getAndSet(null));
        AppExecutors.disconnectQuietly(activeExplainConnRef.getAndSet(null));
        controller.dismiss();
    }

    private void attachWindowGestures() {
        final int minTouchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();

        minimizedPill.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (!minimized || dismissed) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = controller.getX();
                        startY = controller.getY();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (!dragging && (Math.abs(dx) > minTouchSlop || Math.abs(dy) > minTouchSlop)) dragging = true;
                        if (dragging) {
                            int pw = Math.max(v.getWidth(), dp(96));
                            int ph = Math.max(v.getHeight(), dp(36));
                            int nx = UiUtils.clamp(startX + Math.round(dx), 0, Math.max(0, screenW - pw));
                            int ny = UiUtils.clamp(startY + Math.round(dy), statusBarH, Math.max(statusBarH, screenH - ph));
                            controller.update(nx, ny, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!dragging) {
                            expandWindow();
                        } else {
                            int pw = Math.max(v.getWidth(), dp(96));
                            boolean right = (controller.getX() + pw / 2) > (screenW / 2);
                            int snapX = right ? Math.max(0, screenW - pw - dp(4)) : dp(4);
                            controller.update(snapX, controller.getY(), ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });

        final GestureDetector headerDoubleTap = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                minimizeWindow();
                return true;
            }
        });

        View.OnTouchListener windowDragListener = new View.OnTouchListener() {
            private float startRawX, startRawY;
            private int startX, startY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (v == header) headerDoubleTap.onTouchEvent(event);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        clearEditorFocus();
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startX = controller.getX();
                        startY = controller.getY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = Math.round(event.getRawX() - startRawX);
                        int dy = Math.round(event.getRawY() - startRawY);
                        if (!dragged && (Math.abs(dx) > minTouchSlop || Math.abs(dy) > minTouchSlop)) dragged = true;
                        if (dragged) {
                            int peek = dp(44);
                            controller.update(
                                    UiUtils.clamp(startX + dx, -controller.getWidth() + peek, screenW - peek),
                                    UiUtils.clamp(startY + dy, statusBarH, screenH - dp(42)),
                                    controller.getWidth(),
                                    controller.getHeight());
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (dragged) controller.saveBounds();
                        return true;
                    default:
                        return false;
                }
            }
        };
        header.setOnTouchListener(windowDragListener);
        tvCount.setOnTouchListener(windowDragListener);

        resizeGrip.setOnTouchListener(new View.OnTouchListener() {
            private float startRawX, startRawY;
            private int startW, startH;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        clearEditorFocus();
                        startRawX = event.getRawX();
                        startRawY = event.getRawY();
                        startW = controller.getWidth();
                        startH = controller.getHeight();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int nw = UiUtils.clamp(startW + Math.round(event.getRawX() - startRawX), dp(260), screenW - dp(12));
                        int nh = UiUtils.clamp(startH + Math.round(event.getRawY() - startRawY), dp(220), screenH - statusBarH - dp(16));
                        controller.update(controller.getX(), controller.getY(), nw, nh);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        controller.saveBounds();
                        return true;
                    default:
                        return false;
                }
            }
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

    /** 支持动态上限高度的滚动容器，确保弹出卡片顶部标题/关闭键与底部返回栏始终固定可见。 */
    private static final class MaxHeightScrollView extends ScrollView {
        private int maxHeight = -1;

        MaxHeightScrollView(Context context) {
            super(context);
        }

        void setMaxHeight(int maxHeight) {
            this.maxHeight = maxHeight;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            if (maxHeight >= 0) {
                int mode = MeasureSpec.getMode(heightMeasureSpec);
                int size = MeasureSpec.getSize(heightMeasureSpec);
                if (mode == MeasureSpec.UNSPECIFIED || size > maxHeight) {
                    heightMeasureSpec = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST);
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    /** Android 13+ (API 33+) 预测返回/系统返回回调，防止 focusable 浮窗上的返回/Esc 被系统吞掉或透传。 */
    @android.annotation.TargetApi(33)
    private static final class Api33BackCompat {
        static Object register(View view, final Runnable onBack) {
            try {
                android.window.OnBackInvokedDispatcher dispatcher = view.findOnBackInvokedDispatcher();
                if (dispatcher == null) return null;
                android.window.OnBackInvokedCallback cb = onBack::run;
                dispatcher.registerOnBackInvokedCallback(
                        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
                return cb;
            } catch (Throwable ignored) {
                return null;
            }
        }

        static void unregister(View view, Object token) {
            try {
                android.window.OnBackInvokedDispatcher dispatcher = view.findOnBackInvokedDispatcher();
                if (dispatcher != null && token instanceof android.window.OnBackInvokedCallback) {
                    dispatcher.unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) token);
                }
            } catch (Throwable ignored) {
            }
        }
    }
}

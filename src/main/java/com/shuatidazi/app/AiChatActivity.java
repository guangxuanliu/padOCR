package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.BitmapDecodeUtils;
import com.shuatidazi.app.core.CrashReporter;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.model.EncodedImage;
import com.shuatidazi.app.model.ModelHealthTracker;
import com.shuatidazi.app.model.OcrClient;
import com.shuatidazi.app.model.PromptTemplates;
import com.shuatidazi.app.ui.MarkdownMathParser;
import com.shuatidazi.app.ui.MarkdownMathRenderer;

import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 极简「AI 速问」对话台：
 * - 共享已配置的渠道 API Key，支持多模态与纯文本模型自动分流、随时热切；
 * - 支持自由问答、翻译、润色、考公点拨、医考速查五个轻量场景，以及快答/深思切换；
 * - 支持附带图片提问（自动检查当前模型是否支持识图）与核对浮窗「继续追问」无缝接入；
 * - 报错直显真实 HTTP 状态码与原因，顺带可随时实测任意模型是否真下线或只是高峰繁忙。
 */
public class AiChatActivity extends Activity {
    public static final String EXTRA_INITIAL_SOURCE = "chat_initial_source";
    public static final String EXTRA_INITIAL_EXPLAIN = "chat_initial_explain";
    public static final String EXTRA_INITIAL_SCENE = "chat_initial_scene";
    public static final String EXTRA_INITIAL_SCENE_ID = "chat_initial_scene_id";
    public static final String EXTRA_INITIAL_ROUTE = "chat_initial_route";

    private static final int REQ_PICK_IMAGE = 6201;
    private static final int MAX_CHAT_IMAGE_SIDE = 1600;

    private OcrRouter.Config cfg;
    private OcrRouter.Route currentRoute;
    private List<PromptStore.ChatSceneItem> scenes = new ArrayList<>();
    private List<PromptStore.QuickPromptItem> quickPrompts = new ArrayList<>();
    private String currentSceneId = "free";
    private int currentScene = PromptTemplates.CHAT_SCENE_FREE;
    private boolean fastMode = true;

    private ChatHistoryStore.Session currentSession;
    private final Map<Integer, EncodedImage> sessionImages = new HashMap<>();
    private EncodedImage pendingImage;
    private Bitmap pendingPreviewBmp;

    private volatile boolean generating = false;
    private int requestSeq = 0;
    private final AtomicReference<HttpURLConnection> activeConnRef = new AtomicReference<>();

    private Button btnModelChip;
    private Button btnFastMode;
    private LinearLayout sceneRow;
    private ScrollView msgScroll;
    private LinearLayout msgContainer;
    private LinearLayout composerInner;
    private LinearLayout attachBar;
    private ImageView ivAttachThumb;
    private TextView tvAttachInfo;
    private Button btnAttachSwitchModel;
    private EditText etInput;
    private Button btnSend;

    // 流式输出中的气泡引用
    private TextView streamingTextView;
    private long lastRichRenderMs = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReporter.install(this);

        cfg = OcrRouter.loadConfig(this);
        reloadPromptConfigs();
        initRoute(getIntent() != null ? getIntent().getStringExtra(EXTRA_INITIAL_ROUTE) : null);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnHistory = UiKit.pillButton(this, "历史", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnHistory.setTextSize(12f);
        btnHistory.setOnClickListener(v -> showHistoryDialog());

        Button btnNew = UiKit.pillButton(this, "+ 新对话", UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnNew.setTextSize(12f);
        btnNew.setOnClickListener(v -> startNewSession(true));

        root.addView(UiKit.topBar(this, "AI 速问", btnHistory, btnNew));

        // 顶部紧凑控制条：模型胶囊 + 快答/深思 + 场景标签
        LinearLayout ctrlWrap = new LinearLayout(this);
        ctrlWrap.setOrientation(LinearLayout.VERTICAL);
        ctrlWrap.setBackgroundColor(Color.parseColor(UiKit.bgCard(this)));

        HorizontalScrollView topStrip = new HorizontalScrollView(this);
        topStrip.setHorizontalScrollBarEnabled(false);
        LinearLayout stripRow = new LinearLayout(this);
        stripRow.setOrientation(LinearLayout.HORIZONTAL);
        stripRow.setGravity(Gravity.CENTER_VERTICAL);
        stripRow.setPadding(dp(12), dp(7), dp(12), dp(7));

        btnModelChip = UiKit.pillButton(this, "选择模型 ▾", UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnModelChip.setTextSize(11.5f);
        btnModelChip.setSingleLine(true);
        btnModelChip.setMaxWidth(dp(210));
        btnModelChip.setEllipsize(TextUtils.TruncateAt.END);
        btnModelChip.setOnClickListener(v -> showModelPickerDialog(pendingImage != null));
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29));
        mLp.rightMargin = dp(6);
        stripRow.addView(btnModelChip, mLp);

        btnFastMode = UiKit.pillButton(this, "⚡ 快答", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnFastMode.setTextSize(11.5f);
        btnFastMode.setOnClickListener(v -> {
            fastMode = !fastMode;
            refreshTopControls();
            Toast.makeText(this, fastMode ? "已切换为快答模式（降低思考耗时）" : "已切换为深思模式（允许模型充分推理）",
                    Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29));
        fLp.rightMargin = dp(8);
        stripRow.addView(btnFastMode, fLp);

        View vSep = new View(this);
        vSep.setBackgroundColor(Color.parseColor(UiKit.border(this)));
        LinearLayout.LayoutParams vsLp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(16));
        vsLp.rightMargin = dp(8);
        stripRow.addView(vSep, vsLp);

        sceneRow = new LinearLayout(this);
        sceneRow.setOrientation(LinearLayout.HORIZONTAL);
        sceneRow.setGravity(Gravity.CENTER_VERTICAL);
        stripRow.addView(sceneRow);

        topStrip.addView(stripRow);
        ctrlWrap.addView(topStrip);
        ctrlWrap.addView(UiKit.hairline(this, 0));
        root.addView(ctrlWrap);

        // 对话消息流（平板宽屏自动居中限宽 760dp）
        msgScroll = new ScrollView(this);
        msgScroll.setFillViewport(true);
        msgScroll.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        msgContainer = new LinearLayout(this);
        msgContainer.setOrientation(LinearLayout.VERTICAL);
        msgContainer.setPadding(dp(12), dp(12), dp(12), dp(16));

        FrameLayout msgHolder = new FrameLayout(this);
        msgHolder.addView(msgContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        msgScroll.addView(msgHolder, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(msgScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部输入区
        LinearLayout composerOuter = new LinearLayout(this);
        composerOuter.setOrientation(LinearLayout.VERTICAL);
        composerOuter.setBackgroundColor(Color.parseColor(UiKit.bgCard(this)));
        composerOuter.setElevation(dp(4));
        composerOuter.addView(UiKit.hairline(this, 0));

        composerInner = new LinearLayout(this);
        composerInner.setOrientation(LinearLayout.VERTICAL);
        composerInner.setPadding(dp(12), dp(8), dp(12), dp(10));

        // 附带图片预览条
        attachBar = new LinearLayout(this);
        attachBar.setOrientation(LinearLayout.HORIZONTAL);
        attachBar.setGravity(Gravity.CENTER_VERTICAL);
        attachBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        attachBar.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.border(this)));
        attachBar.setVisibility(View.GONE);

        ivAttachThumb = new ImageView(this);
        ivAttachThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        imgLp.rightMargin = dp(8);
        attachBar.addView(ivAttachThumb, imgLp);

        tvAttachInfo = UiKit.text(this, "已附带图片", 11.5f, UiKit.textBody(this), false);
        attachBar.addView(tvAttachInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnAttachSwitchModel = UiKit.pillButton(this, "切多模态", UiKit.amberSoftBg(this), UiKit.amberText(this), UiKit.amberSoftStroke(this));
        btnAttachSwitchModel.setTextSize(11f);
        btnAttachSwitchModel.setVisibility(View.GONE);
        btnAttachSwitchModel.setOnClickListener(v -> showModelPickerDialog(true));
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
        swLp.rightMargin = dp(6);
        attachBar.addView(btnAttachSwitchModel, swLp);

        TextView btnRemoveImg = UiKit.text(this, "✕", 14f, UiKit.textSub(this), true);
        btnRemoveImg.setPadding(dp(8), dp(4), dp(6), dp(4));
        btnRemoveImg.setOnClickListener(v -> clearPendingImage());
        attachBar.addView(btnRemoveImg);

        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.bottomMargin = dp(8);
        composerInner.addView(attachBar, abLp);

        // 输入行：选图 + 输入框 + 发送/停止
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.BOTTOM);

        Button btnPickImg = UiKit.pillButton(this, "🖼", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnPickImg.setTextSize(15f);
        btnPickImg.setPadding(dp(10), 0, dp(10), 0);
        btnPickImg.setOnClickListener(v -> launchImagePicker());
        LinearLayout.LayoutParams piLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        piLp.rightMargin = dp(6);
        inputRow.addView(btnPickImg, piLp);

        Button btnQuickPrompt = UiKit.pillButton(this, "⚡", UiKit.amberSoftBg(this), UiKit.amberText(this), UiKit.amberSoftStroke(this));
        btnQuickPrompt.setTextSize(14f);
        btnQuickPrompt.setPadding(dp(9), 0, dp(9), 0);
        btnQuickPrompt.setContentDescription("快捷指令");
        btnQuickPrompt.setOnClickListener(v -> showQuickPromptPickerDialog());
        LinearLayout.LayoutParams qpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        qpLp.rightMargin = dp(8);
        inputRow.addView(btnQuickPrompt, qpLp);

        etInput = UiKit.multilineInput(this, "输入问题，或发「你好」实测当前模型...", 1);
        etInput.setMaxLines(5);
        etInput.setMinHeight(dp(38));
        etInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        etInput.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN
                    && event.isCtrlPressed()) {
                handleSendOrStop();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inLp.rightMargin = dp(8);
        inputRow.addView(etInput, inLp);

        btnSend = UiKit.pillButton(this, "发送", UiKit.BLUE, "#FFFFFF", null);
        btnSend.setTextSize(13f);
        btnSend.setOnClickListener(v -> handleSendOrStop());
        inputRow.addView(btnSend, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));

        composerInner.addView(inputRow);

        FrameLayout composerHolder = new FrameLayout(this);
        composerHolder.addView(composerInner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        composerOuter.addView(composerHolder);
        root.addView(composerOuter);

        applyResponsiveWidth();
        setContentView(root);

        startNewSession(false);
        applyInitialFollowUpIntent(getIntent());
        refreshTopControls();
        renderMessages();
        CrashReporter.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        cfg = OcrRouter.loadConfig(this);
        reloadPromptConfigs();
        if (currentRoute != null) {
            OcrRouter.Route refreshed = OcrRouter.findRouteByKey(currentRoute.routeKey, cfg);
            if (refreshed != null && cfg.isProviderReady(cfg.getProvider(refreshed.providerId)) && refreshed.supportsChat()) {
                currentRoute = refreshed;
            } else {
                initRoute(null);
            }
        } else {
            initRoute(null);
        }
        refreshTopControls();
        if (currentSession != null && currentSession.messages.isEmpty()) {
            renderMessages();
        }
    }

    private void reloadPromptConfigs() {
        scenes = PromptStore.loadChatScenes(this);
        quickPrompts = PromptStore.loadQuickPrompts(this);
        PromptStore.ChatSceneItem active = PromptStore.findSceneById(scenes, currentSceneId);
        if (active != null) {
            currentSceneId = active.id;
            currentScene = PromptStore.legacyIndexForSceneId(active.id);
        }
    }

    private void openPromptManager(int tab) {
        Intent i = new Intent(this, PromptManagerActivity.class);
        i.putExtra(PromptManagerActivity.EXTRA_INITIAL_TAB, tab);
        startActivity(i);
    }

    private void applyResponsiveWidth() {
        int targetW = UiKit.screenWidthDp(this) > 760 ? dp(760) : ViewGroup.LayoutParams.MATCH_PARENT;
        if (msgContainer != null && msgContainer.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) msgContainer.getLayoutParams();
            lp.width = targetW;
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            msgContainer.setLayoutParams(lp);
        }
        if (composerInner != null && composerInner.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) composerInner.getLayoutParams();
            lp.width = targetW;
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            composerInner.setLayoutParams(lp);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyResponsiveWidth();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancelActiveRequest();
        clearPendingImage();
    }

    private void initRoute(String preferredFromIntent) {
        String pref = (preferredFromIntent != null && !preferredFromIntent.trim().isEmpty())
                ? preferredFromIntent.trim()
                : OcrRouter.loadChatRoute(this);
        List<OcrRouter.Route> cands = OcrRouter.buildChatCandidateRoutes(cfg, pref, false);
        currentRoute = cands.isEmpty() ? null : cands.get(0);
    }

    private void applyInitialFollowUpIntent(Intent intent) {
        if (intent == null) return;
        String sceneIdExtra = intent.getStringExtra(EXTRA_INITIAL_SCENE_ID);
        if (sceneIdExtra != null && !sceneIdExtra.trim().isEmpty()) {
            PromptStore.ChatSceneItem matched = PromptStore.findSceneById(scenes, sceneIdExtra.trim());
            if (matched != null) {
                currentSceneId = matched.id;
                currentScene = PromptStore.legacyIndexForSceneId(matched.id);
                currentSession.scene = currentScene;
            }
        } else {
            int scene = intent.getIntExtra(EXTRA_INITIAL_SCENE, -1);
            if (scene >= 0 && scene < PromptTemplates.CHAT_SCENE_NAMES.length) {
                String mappedId = PromptStore.sceneIdForLegacyIndex(scene);
                PromptStore.ChatSceneItem matched = PromptStore.findSceneById(scenes, mappedId);
                currentSceneId = matched != null ? matched.id : mappedId;
                currentScene = scene;
                currentSession.scene = scene;
            }
        }
        String src = intent.getStringExtra(EXTRA_INITIAL_SOURCE);
        String exp = intent.getStringExtra(EXTRA_INITIAL_EXPLAIN);
        if (src != null && !src.trim().isEmpty()) {
            currentSession.messages.add(new ChatHistoryStore.ChatMsg("user", src.trim()));
            boolean hasExplain = (exp != null && !exp.trim().isEmpty());
            if (hasExplain) {
                String tag = currentRoute != null ? (currentRoute.providerName + " · " + currentRoute.shortLabel) : "AI 讲解";
                currentSession.messages.add(new ChatHistoryStore.ChatMsg("assistant", exp.trim(), tag, false, false, 0L, ""));
                etInput.setHint("继续追问这道题，比如：为什么不选 B？再举个易混例子...");
            } else {
                etInput.setHint("可直接点「发送」求解，或补充具体问题后再发...");
            }
            currentSession.title = ChatHistoryStore.deriveTitle(src);
            currentSession.updatedAt = System.currentTimeMillis();
            ChatHistoryStore.upsertSession(this, currentSession);
        }
    }

    private void startNewSession(boolean renderNow) {
        cancelActiveRequest();
        clearPendingImage();
        sessionImages.clear();
        currentSession = new ChatHistoryStore.Session(
                System.currentTimeMillis(),
                "新对话",
                currentScene,
                currentRoute != null ? currentRoute.routeKey : "",
                System.currentTimeMillis());
        if (renderNow) {
            refreshTopControls();
            renderMessages();
        }
    }

    private void cancelActiveRequest() {
        requestSeq++;
        generating = false;
        AppExecutors.disconnectQuietly(activeConnRef.getAndSet(null));
        refreshSendButton();
    }

    private void refreshTopControls() {
        if (currentRoute != null) {
            String badge = ModelHealthTracker.getStatusBadge(currentRoute.routeKey, currentRoute.providerId);
            String cap = ModelStore.CAP_TEXT.equals(currentRoute.capability) ? " · 文" : "";
            String label = currentRoute.providerName + " · " + currentRoute.shortLabel + cap
                    + (badge.isEmpty() ? "" : (" [" + badge + "]")) + " ▾";
            btnModelChip.setText(label);
            boolean warn = !badge.isEmpty();
            btnModelChip.setBackground(UiKit.rounded(this,
                    warn ? UiKit.amberSoftBg(this) : UiKit.blueSoftBg(this), 18,
                    warn ? UiKit.amberSoftStroke(this) : UiKit.blueSoftStroke(this)));
            btnModelChip.setTextColor(Color.parseColor(warn ? UiKit.amberText(this) : UiKit.blueText(this)));
        } else {
            btnModelChip.setText("未配置模型 · 去设置 ▾");
            btnModelChip.setBackground(UiKit.rounded(this, UiKit.redSoftBg(this), 18, UiKit.redSoftStroke(this)));
            btnModelChip.setTextColor(Color.parseColor(UiKit.redText(this)));
        }

        btnFastMode.setText(fastMode ? "⚡ 快答" : "🧠 深思");
        btnFastMode.setBackground(UiKit.rounded(this,
                fastMode ? UiKit.bgSubtle(this) : UiKit.greenSoftBg(this), 18,
                fastMode ? UiKit.border(this) : UiKit.greenSoftStroke(this)));
        btnFastMode.setTextColor(Color.parseColor(fastMode ? UiKit.textBody(this) : UiKit.greenText(this)));

        renderSceneChips();
        refreshAttachBarState();
        refreshInputHint();
        refreshSendButton();
    }

    private void renderSceneChips() {
        sceneRow.removeAllViews();
        for (int i = 0; i < scenes.size(); i++) {
            final PromptStore.ChatSceneItem sc = scenes.get(i);
            boolean sel = sc.id.equals(currentSceneId);
            Button b = UiKit.pillButton(
                    this,
                    sc.name,
                    sel ? UiKit.BLUE : UiKit.bgSurface(this),
                    sel ? "#FFFFFF" : UiKit.textSub(this),
                    sel ? null : UiKit.border(this));
            b.setTextSize(11f);
            b.setPadding(dp(10), 0, dp(10), 0);
            b.setOnClickListener(v -> {
                if (sc.id.equals(currentSceneId)) return;
                currentSceneId = sc.id;
                currentScene = PromptStore.legacyIndexForSceneId(sc.id);
                if (currentSession != null) currentSession.scene = currentScene;
                renderSceneChips();
                refreshInputHint();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(27));
            lp.rightMargin = dp(5);
            sceneRow.addView(b, lp);
        }

        Button btnEditPrompts = UiKit.pillButton(
                this, "⚙ 提示词", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnEditPrompts.setTextSize(11f);
        btnEditPrompts.setPadding(dp(9), 0, dp(9), 0);
        btnEditPrompts.setOnClickListener(v -> openPromptManager(PromptManagerActivity.TAB_CHAT_SCENES));
        sceneRow.addView(btnEditPrompts, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(27)));
    }

    private void refreshInputHint() {
        if (hasUnansweredUserMessage()) {
            etInput.setHint("可直接点「发送」求解，或补充具体问题后再发...");
            return;
        }
        PromptStore.ChatSceneItem sc = PromptStore.findSceneById(scenes, currentSceneId);
        if (sc != null && sc.hint != null && !sc.hint.trim().isEmpty()) {
            etInput.setHint(sc.hint.trim());
        } else {
            etInput.setHint("输入问题，或发「你好」实测当前模型...");
        }
    }

    private boolean hasUnansweredUserMessage() {
        if (currentSession == null || currentSession.messages.isEmpty()) return false;
        ChatHistoryStore.ChatMsg last = currentSession.messages.get(currentSession.messages.size() - 1);
        return "user".equals(last.role);
    }

    private void refreshSendButton() {
        if (generating) {
            btnSend.setText("停止");
            btnSend.setBackground(UiKit.rounded(this, UiKit.redSoftBg(this), 18, UiKit.redSoftStroke(this)));
            btnSend.setTextColor(Color.parseColor(UiKit.redText(this)));
        } else {
            btnSend.setText("发送");
            btnSend.setBackground(UiKit.rounded(this, UiKit.BLUE, 18, null));
            btnSend.setTextColor(Color.WHITE);
        }
    }

    private void refreshAttachBarState() {
        if (pendingImage == null) {
            attachBar.setVisibility(View.GONE);
            return;
        }
        attachBar.setVisibility(View.VISIBLE);
        boolean needVisionSwitch = (currentRoute != null && !currentRoute.supportsVision());
        if (needVisionSwitch) {
            tvAttachInfo.setText("已附带图片 · 当前为纯文本模型，请切多模态");
            tvAttachInfo.setTextColor(Color.parseColor(UiKit.amberText(this)));
            btnAttachSwitchModel.setVisibility(View.VISIBLE);
        } else {
            tvAttachInfo.setText("已附带图片（" + Math.max(1, pendingImage.bytes.length / 1024) + " KB）");
            tvAttachInfo.setTextColor(Color.parseColor(UiKit.textBody(this)));
            btnAttachSwitchModel.setVisibility(View.GONE);
        }
    }

    private void clearPendingImage() {
        pendingImage = null;
        if (pendingPreviewBmp != null && !pendingPreviewBmp.isRecycled()) {
            pendingPreviewBmp.recycle();
        }
        pendingPreviewBmp = null;
        if (ivAttachThumb != null) ivAttachThumb.setImageDrawable(null);
        if (attachBar != null) attachBar.setVisibility(View.GONE);
    }

    private void launchImagePicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_PICK_IMAGE);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            AppExecutors.runIo(() -> {
                EncodedImage enc = null;
                Bitmap thumb = null;
                try {
                    Bitmap scaled = BitmapDecodeUtils.decodeSampledFromUri(
                            this, uri, MAX_CHAT_IMAGE_SIDE, MAX_CHAT_IMAGE_SIDE,
                            (long) MAX_CHAT_IMAGE_SIDE * MAX_CHAT_IMAGE_SIDE);
                    if (scaled != null) {
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        scaled.compress(Bitmap.CompressFormat.JPEG, 86, baos);
                        enc = new EncodedImage("image/jpeg", baos.toByteArray());
                        thumb = Bitmap.createScaledBitmap(scaled, 96, 96, true);
                        if (scaled != thumb) scaled.recycle();
                    }
                } catch (Throwable ignored) {
                }
                final EncodedImage finalEnc = enc;
                final Bitmap finalThumb = thumb;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        if (finalThumb != null && !finalThumb.isRecycled()) finalThumb.recycle();
                        return;
                    }
                    if (finalEnc == null) {
                        Toast.makeText(this, "读取图片失败", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    clearPendingImage();
                    pendingImage = finalEnc;
                    pendingPreviewBmp = finalThumb;
                    if (finalThumb != null) ivAttachThumb.setImageBitmap(finalThumb);
                    refreshAttachBarState();
                });
            });
        }
    }

    private void stopGenerationByUser() {
        cancelActiveRequest();
        if (currentSession != null && !currentSession.messages.isEmpty()) {
            ChatHistoryStore.ChatMsg last = currentSession.messages.get(currentSession.messages.size() - 1);
            if ("assistant".equals(last.role)) {
                String t = last.text == null ? "" : last.text.trim();
                if (t.isEmpty() || t.startsWith("⏳") || t.startsWith("🧠")) {
                    last.text = "（已停止生成）";
                    last.isError = true;
                } else if (!t.endsWith("[已停止]")) {
                    last.text = t + " [已停止]";
                }
            }
            currentSession.updatedAt = System.currentTimeMillis();
            ChatHistoryStore.upsertSession(this, currentSession);
        }
        refreshTopControls();
        renderMessages();
        Toast.makeText(this, "已停止生成", Toast.LENGTH_SHORT).show();
    }

    private void handleSendOrStop() {
        if (generating) {
            stopGenerationByUser();
            return;
        }
        String text = etInput.getText().toString().trim();
        boolean canSendUnanswered = hasUnansweredUserMessage();
        if (text.isEmpty() && pendingImage == null && !canSendUnanswered) {
            return;
        }
        if (currentRoute == null) {
            Toast.makeText(this, "请先在「文字识别设置」配置至少一个渠道 API Key", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, OcrSettingsActivity.class));
            return;
        }
        if (pendingImage != null && !currentRoute.supportsVision()) {
            // 若当前选中纯文本模型但用户附带了图片，优先自动提示或提供切多模态
            List<OcrRouter.Route> visionCands = OcrRouter.buildChatCandidateRoutes(cfg, null, true);
            if (!visionCands.isEmpty()) {
                OcrRouter.Route vRoute = visionCands.get(0);
                currentRoute = vRoute;
                OcrRouter.saveChatRoute(this, vRoute.routeKey);
                refreshTopControls();
                Toast.makeText(this, "已自动切换为多模态模型：" + vRoute.shortLabel, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "当前没有可用的多模态模型，请先配置支持识图的模型或移除图片", Toast.LENGTH_LONG).show();
                return;
            }
        }

        if (text.isEmpty() && pendingImage == null && canSendUnanswered) {
            currentSession.updatedAt = System.currentTimeMillis();
            currentSession.routeKey = currentRoute.routeKey;
            currentSession.scene = currentScene;
            sendConversationToModel(currentRoute);
            return;
        }

        EncodedImage attached = pendingImage;
        boolean hasImg = attached != null;
        String displayUserText = text.isEmpty() ? "请帮我看看这张图" : text;

        etInput.setText("");
        clearPendingImage();

        int userIdx = currentSession.messages.size();
        currentSession.messages.add(new ChatHistoryStore.ChatMsg("user", displayUserText, "", false, hasImg, 0L, ""));
        if (hasImg) {
            sessionImages.put(userIdx, attached);
        }
        if (currentSession.messages.size() == 1) {
            currentSession.title = ChatHistoryStore.deriveTitle(displayUserText);
        }
        currentSession.updatedAt = System.currentTimeMillis();
        currentSession.routeKey = currentRoute.routeKey;
        currentSession.scene = currentScene;

        sendConversationToModel(currentRoute);
    }

    private void sendConversationToModel(final OcrRouter.Route route) {
        if (route == null) return;
        cancelActiveRequest();

        // 若最后一条是失败气泡，重试前先移除旧报错
        if (!currentSession.messages.isEmpty()) {
            ChatHistoryStore.ChatMsg last = currentSession.messages.get(currentSession.messages.size() - 1);
            if ("assistant".equals(last.role) && last.isError) {
                currentSession.messages.remove(currentSession.messages.size() - 1);
            }
        }

        final String modelTag = route.providerName + " · " + route.shortLabel;
        final ChatHistoryStore.ChatMsg assistantMsg = new ChatHistoryStore.ChatMsg(
                "assistant", "⏳ 思考中...", modelTag, false, false, 0L, "");
        currentSession.messages.add(assistantMsg);

        // 构造请求消息历史（不含刚才占位气泡与历史报错气泡）
        final List<OcrClient.ChatTurn> turns = new ArrayList<>();
        int count = currentSession.messages.size() - 1;
        int startIdx = Math.max(0, count - 16); // 最近 8 轮上下文，省 token 又连贯
        for (int i = startIdx; i < count; i++) {
            ChatHistoryStore.ChatMsg m = currentSession.messages.get(i);
            if (m.isError) continue;
            turns.add(new OcrClient.ChatTurn(m.role, m.text, sessionImages.get(i)));
        }

        PromptStore.ChatSceneItem activeScene = PromptStore.findSceneById(scenes, currentSceneId);
        final String sysPrompt = activeScene != null ? activeScene.systemPrompt : "";
        final boolean useFast = fastMode;
        final int mySeq = ++requestSeq;
        generating = true;
        lastRichRenderMs = 0L;
        refreshSendButton();
        renderMessages();
        scrollToBottom();

        final long startMs = System.currentTimeMillis();
        AppExecutors.runNetwork(() -> {
            String finalOut = "";
            boolean ok = true;
            String rawErr = "";
            try {
                finalOut = OcrRouter.chatStream(
                        turns, sysPrompt, useFast, route, cfg, activeConnRef,
                        () -> isFinishing() || isDestroyed() || mySeq != requestSeq,
                        accumulated -> runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed() || mySeq != requestSeq) return;
                            boolean follow = isNearBottom();
                            assistantMsg.text = accumulated;
                            if (streamingTextView != null) {
                                long nowMs = System.currentTimeMillis();
                                if (nowMs - lastRichRenderMs >= 150L || accumulated.length() < 120) {
                                    lastRichRenderMs = nowMs;
                                    streamingTextView.setText(
                                            MarkdownMathRenderer.render(this, accumulated),
                                            TextView.BufferType.SPANNABLE);
                                }
                                if (follow) scrollToBottom();
                            }
                        }));
            } catch (OcrRouter.ApiException ae) {
                ok = false;
                finalOut = ae.getMessage() != null ? ae.getMessage() : "接口报错";
                if (ae.httpCode > 0 && !finalOut.contains(String.valueOf(ae.httpCode))) {
                    finalOut += " (HTTP " + ae.httpCode + ")";
                }
                rawErr = ae.rawBody == null ? "" : ae.rawBody.trim().replaceAll("\\s+", " ");
                if (rawErr.length() > 260) rawErr = rawErr.substring(0, 260) + "…";
            } catch (Exception e) {
                ok = false;
                finalOut = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                rawErr = finalOut;
            }

            final boolean success = ok;
            final String reply = finalOut;
            final String finalRaw = rawErr;
            final long costMs = System.currentTimeMillis() - startMs;

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || mySeq != requestSeq) return;
                boolean follow = isNearBottom();
                generating = false;
                assistantMsg.latencyMs = costMs;
                if (success) {
                    assistantMsg.isError = false;
                    assistantMsg.rawError = "";
                    assistantMsg.text = reply.isEmpty() ? "（模型未返回文本内容）" : reply;
                } else {
                    assistantMsg.isError = true;
                    assistantMsg.text = reply;
                    assistantMsg.rawError = finalRaw;
                }
                currentSession.updatedAt = System.currentTimeMillis();
                ChatHistoryStore.upsertSession(this, currentSession);
                refreshTopControls();
                renderMessages();
                if (follow) scrollToBottom();
            });
        });
    }

    private void renderMessages() {
        msgContainer.removeAllViews();
        streamingTextView = null;

        if (currentSession == null || currentSession.messages.isEmpty()) {
            renderEmptyWelcome();
            return;
        }

        for (int i = 0; i < currentSession.messages.size(); i++) {
            final ChatHistoryStore.ChatMsg msg = currentSession.messages.get(i);
            final boolean isLast = (i == currentSession.messages.size() - 1);
            if ("user".equals(msg.role)) {
                addUserBubble(msg);
            } else {
                addAssistantBubble(msg, isLast);
            }
        }

        // 从 OCR 原文直达且尚未发送求解时，提供一键提问胶囊条
        if (!generating && hasUnansweredUserMessage()) {
            renderUnansweredQuickActions();
        }
    }

    private void renderUnansweredQuickActions() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(2), 0, dp(4));

        Button btnSolve = UiKit.pillButton(
                this, "🚀 直接发送求解", UiKit.BLUE, "#FFFFFF", null);
        btnSolve.setTextSize(11.5f);
        btnSolve.setOnClickListener(v -> {
            etInput.setText("");
            handleSendOrStop();
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        sLp.rightMargin = dp(6);
        row.addView(btnSolve, sLp);

        Button btnAnalyze = UiKit.pillButton(
                this, "📖 逐项解析考点", UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnAnalyze.setTextSize(11.5f);
        btnAnalyze.setOnClickListener(v -> {
            etInput.setText("请逐项解析这道题的考点、正确思路与易错干扰项。");
            handleSendOrStop();
        });
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        aLp.rightMargin = dp(6);
        row.addView(btnAnalyze, aLp);

        Button btnTranslate = UiKit.pillButton(
                this, "🔤 翻译全文", UiKit.bgSurface(this), UiKit.textBody(this), UiKit.border(this));
        btnTranslate.setTextSize(11.5f);
        btnTranslate.setOnClickListener(v -> {
            PromptStore.ChatSceneItem tr = PromptStore.findSceneById(scenes, "translate");
            if (tr != null) {
                currentSceneId = tr.id;
                currentScene = PromptStore.legacyIndexForSceneId(tr.id);
                refreshTopControls();
            }
            etInput.setText("请将上述内容准确翻译为自然流畅的简体中文，并附关键术语说明。");
            handleSendOrStop();
        });
        row.addView(btnTranslate, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));

        hsv.addView(row);
        msgContainer.addView(hsv, UiKit.matchWrap(this, 6));
    }

    private void applyQuickPrompt(PromptStore.QuickPromptItem item) {
        if (item == null) return;
        if (item.sceneId != null && !item.sceneId.trim().isEmpty()) {
            PromptStore.ChatSceneItem sc = PromptStore.findSceneById(scenes, item.sceneId);
            if (sc != null) {
                currentSceneId = sc.id;
                currentScene = PromptStore.legacyIndexForSceneId(sc.id);
                if (currentSession != null) currentSession.scene = currentScene;
            }
        }
        refreshTopControls();
        if (item.autoSend) {
            etInput.setText(item.content);
            handleSendOrStop();
        } else {
            String existing = etInput.getText() == null ? "" : etInput.getText().toString();
            String next = existing.trim().isEmpty() ? item.content : (item.content + existing);
            etInput.setText(next);
            etInput.setSelection(etInput.getText().length());
            etInput.requestFocus();
        }
    }

    private void showQuickPromptPickerDialog() {
        quickPrompts = PromptStore.loadQuickPrompts(this);
        String[] names = new String[quickPrompts.size() + 1];
        String[] subs = new String[quickPrompts.size() + 1];
        for (int i = 0; i < quickPrompts.size(); i++) {
            PromptStore.QuickPromptItem qp = quickPrompts.get(i);
            names[i] = qp.title + (qp.autoSend ? "（直发）" : "");
            subs[i] = !qp.desc.isEmpty() ? qp.desc : qp.content.replaceAll("\\s+", " ").trim();
        }
        names[quickPrompts.size()] = "⚙ 管理快捷指令与提示词...";
        subs[quickPrompts.size()] = "新增、编辑、排序或恢复默认指令";
        UiKit.showOptionListDialog(this, "⚡ 插入快捷指令", names, subs, which -> {
            if (which == quickPrompts.size()) {
                openPromptManager(PromptManagerActivity.TAB_QUICK_PROMPTS);
            } else {
                applyQuickPrompt(quickPrompts.get(which));
            }
        });
    }

    private void renderEmptyWelcome() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        wrap.setPadding(dp(12), dp(28), dp(12), dp(20));

        wrap.addView(UiKit.text(this, "💬 AI 速问", 20f, UiKit.textMain(this), true));
        TextView tvSub = UiKit.text(this,
                "复用已配置的 API Key，适合日常快问、翻译润色、考公医考追问，也可随时发句「你好」实测各模型连通性",
                12.5f, UiKit.textSub(this), false);
        tvSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(6);
        sLp.bottomMargin = dp(18);
        wrap.addView(tvSub, sLp);

        for (final PromptStore.QuickPromptItem item : quickPrompts) {
            LinearLayout card = UiKit.card(this);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackground(UiKit.rippleBg(this,
                    UiKit.rounded(this, UiKit.bgCard(this), 14, UiKit.border(this)), 14));
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(UiKit.text(this, item.title, 13.5f, UiKit.textMain(this), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            head.addView(UiKit.text(this, item.autoSend ? "直发" : "填入", 10.5f,
                    item.autoSend ? UiKit.greenText(this) : UiKit.textMuted(this), true));
            card.addView(head);
            String desc = !item.desc.isEmpty() ? item.desc : item.content.replaceAll("\\s+", " ").trim();
            card.addView(UiKit.text(this, desc, 11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));
            card.setOnClickListener(v -> applyQuickPrompt(item));
            wrap.addView(card, UiKit.matchWrap(this, 8));
        }

        Button btnManagePrompts = UiKit.pillButton(
                this, "⚙ 编辑快捷指令与提示词 ›", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnManagePrompts.setTextSize(12f);
        btnManagePrompts.setOnClickListener(v -> openPromptManager(PromptManagerActivity.TAB_QUICK_PROMPTS));
        LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        mpLp.topMargin = dp(12);
        wrap.addView(btnManagePrompts, mpLp);

        msgContainer.addView(wrap);
    }

    private void addUserBubble(ChatHistoryStore.ChatMsg msg) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);

        LinearLayout bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setBackground(UiKit.rounded(this, UiKit.BLUE, 14, null));
        bubble.setPadding(dp(12), dp(9), dp(12), dp(9));

        if (msg.hasImage) {
            TextView imgTag = UiKit.text(this, "🖼 已附带图片", 10.5f, "#DBEAFE", true);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.bottomMargin = dp(3);
            bubble.addView(imgTag, tLp);
        }

        TextView tv = UiKit.text(this, msg.text, 14f, "#FFFFFF", false);
        tv.setLineSpacing(dp(2), 1.16f);
        tv.setTextIsSelectable(true);
        int userMaxW = Math.min(dp(520), Math.max(dp(280), (int) (getResources().getDisplayMetrics().widthPixels * 0.68f)));
        tv.setMaxWidth(userMaxW);
        bubble.addView(tv);

        row.addView(bubble, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        msgContainer.addView(row, UiKit.matchWrap(this, 8));
    }

    private void addAssistantBubble(final ChatHistoryStore.ChatMsg msg, boolean isLast) {
        LinearLayout bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.VERTICAL);
        if (msg.isError) {
            bubble.setBackground(UiKit.rounded(this, UiKit.redSoftBg(this), 14, UiKit.redSoftStroke(this)));
        } else {
            bubble.setBackground(UiKit.rounded(this, UiKit.bgCard(this), 14, UiKit.border(this)));
        }
        bubble.setPadding(dp(13), dp(10), dp(13), dp(10));

        // 顶部元信息：模型名 + 耗时
        StringBuilder meta = new StringBuilder(msg.modelTag.isEmpty() ? "AI" : msg.modelTag);
        if (msg.latencyMs > 0L) {
            meta.append(" · ").append(formatLatency(msg.latencyMs));
        }
        if (msg.isError) {
            meta.append(" · 调用失败");
        }
        TextView tvMeta = UiKit.text(this, meta.toString(), 11f,
                msg.isError ? UiKit.redText(this) : UiKit.textSub(this), true);
        bubble.addView(tvMeta);

        TextView tvBody = UiKit.text(this, "", 14f,
                msg.isError ? UiKit.redText(this) : UiKit.textMain(this), false);
        if (msg.isError) {
            tvBody.setText(msg.text);
        } else {
            tvBody.setText(MarkdownMathRenderer.render(this, msg.text), TextView.BufferType.SPANNABLE);
        }
        tvBody.setLineSpacing(dp(3), 1.18f);
        tvBody.setTextIsSelectable(true);
        bubble.addView(tvBody, UiKit.matchWrap(this, 5));

        if (isLast && generating) {
            streamingTextView = tvBody;
        }

        if (msg.isError && !msg.rawError.isEmpty() && !msg.text.contains(msg.rawError)) {
            TextView tvRaw = UiKit.text(this, "原始返回：" + msg.rawError, 11f, UiKit.textSub(this), false);
            tvRaw.setPadding(dp(8), dp(6), dp(8), dp(6));
            tvRaw.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 8, UiKit.border(this)));
            tvRaw.setTextIsSelectable(true);
            bubble.addView(tvRaw, UiKit.matchWrap(this, 6));
        }

        // 底部轻操作栏
        if (!(isLast && generating)) {
            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            actRow.setGravity(Gravity.CENTER_VERTICAL);

            Button btnCopy = UiKit.pillButton(this, "复制", UiKit.bgSubtle(this), UiKit.textSub(this), UiKit.border(this));
            btnCopy.setTextSize(11f);
            btnCopy.setPadding(dp(10), 0, dp(10), 0);
            btnCopy.setOnClickListener(v -> UiUtils.copyText(
                    this,
                    msg.isError ? msg.text : MarkdownMathParser.toPlainText(msg.text),
                    "已复制回复（长按可复制原始 Markdown）"));
            btnCopy.setOnLongClickListener(v -> {
                UiUtils.copyText(this, msg.text, "已复制原始 Markdown");
                return true;
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
            cLp.rightMargin = dp(6);
            actRow.addView(btnCopy, cLp);

            if (isLast) {
                Button btnRetry = UiKit.pillButton(this, "重试", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
                btnRetry.setTextSize(11f);
                btnRetry.setPadding(dp(10), 0, dp(10), 0);
                btnRetry.setOnClickListener(v -> {
                    if (currentRoute != null) sendConversationToModel(currentRoute);
                });
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
                rLp.rightMargin = dp(6);
                actRow.addView(btnRetry, rLp);

                Button btnSwitch = UiKit.pillButton(this, "换模型重答",
                        UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
                btnSwitch.setTextSize(11f);
                btnSwitch.setPadding(dp(10), 0, dp(10), 0);
                btnSwitch.setOnClickListener(v -> showModelPickerAndRetry());
                actRow.addView(btnSwitch, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26)));
            }

            bubble.addView(actRow, UiKit.matchWrap(this, 8));
        }

        msgContainer.addView(bubble, UiKit.matchWrap(this, 8));
    }

    private void showModelPickerAndRetry() {
        boolean needVision = !sessionImages.isEmpty();
        showModelPickerDialogInternal(needVision, picked -> {
            currentRoute = picked;
            OcrRouter.saveChatRoute(this, picked.routeKey);
            refreshTopControls();
            sendConversationToModel(picked);
        });
    }

    private void showModelPickerDialog(boolean requireVision) {
        showModelPickerDialogInternal(requireVision, picked -> {
            currentRoute = picked;
            OcrRouter.saveChatRoute(this, picked.routeKey);
            refreshTopControls();
            Toast.makeText(this, "已切换为：" + picked.providerName + " · " + picked.shortLabel, Toast.LENGTH_SHORT).show();
        });
    }

    private interface OnRouteSelected {
        void onSelected(OcrRouter.Route route);
    }

    private void showModelPickerDialogInternal(boolean requireVision, final OnRouteSelected listener) {
        cfg = OcrRouter.loadConfig(this);
        LinearLayout card = UiKit.createDialogCard(this, 326);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(this, requireVision ? "选择多模态对话模型" : "选择对话模型", 15.5f, UiKit.textMain(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Dialog[] dlgRef = new Dialog[1];
        Button btnManage = UiKit.pillButton(this, "管理模型", UiKit.bgSubtle(this), UiKit.textSub(this), UiKit.border(this));
        btnManage.setTextSize(11f);
        btnManage.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            startActivity(new Intent(this, ModelManagerActivity.class));
        });
        head.addView(btnManage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));
        card.addView(head);

        card.addView(UiKit.text(this,
                "已自动隐藏专用 OCR 模型；纯文本与多模态模型均可在此对话与实测",
                11.5f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

        int readyCount = 0;
        for (ModelStore.ProviderConfig prov : cfg.providers) {
            if (!cfg.isProviderReady(prov)) continue;
            List<OcrRouter.Route> pRoutes = new ArrayList<>();
            for (OcrRouter.Route r : OcrRouter.getRoutesForProvider(cfg, prov.id)) {
                if (!r.supportsChat()) continue;
                if (requireVision && !r.supportsVision()) continue;
                pRoutes.add(r);
            }
            if (pRoutes.isEmpty()) continue;

            LinearLayout gHead = new LinearLayout(this);
            gHead.setOrientation(LinearLayout.HORIZONTAL);
            gHead.setGravity(Gravity.CENTER_VERTICAL);
            gHead.setPadding(dp(4), dp(8), dp(4), dp(4));

            View dot = new View(this);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(Color.parseColor(prov.colorHex != null && !prov.colorHex.isEmpty()
                    ? prov.colorHex : ModelStore.getProviderColorHex(prov.id)));
            dot.setBackground(dotBg);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(8), dp(8));
            dLp.rightMargin = dp(6);
            gHead.addView(dot, dLp);
            gHead.addView(UiKit.text(this, prov.name, 12f, UiKit.textSub(this), true));
            list.addView(gHead);

            for (final OcrRouter.Route r : pRoutes) {
                readyCount++;
                boolean selected = currentRoute != null && currentRoute.routeKey.equalsIgnoreCase(r.routeKey);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(UiKit.rounded(this,
                        selected ? UiKit.blueSoftBg(this) : UiKit.bgSurface(this), 10,
                        selected ? UiKit.blueSoftStroke(this) : UiKit.border(this)));

                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(UiKit.text(this, r.shortLabel, 13.5f,
                        selected ? UiKit.blueText(this) : UiKit.textMain(this), true));
                StringBuilder sub = new StringBuilder(r.modelId).append(" · ").append(r.capabilityLabel());
                ModelHealthTracker.RouteHealth h = ModelHealthTracker.getRouteHealth(r.routeKey);
                if (h != null && h.lastLatencyMs > 0L && h.lastErrorBrief.isEmpty()) {
                    sub.append(" · ").append(h.lastLatencyMs).append("ms");
                }
                TextView tvSub = UiKit.text(this, sub.toString(), 11f, UiKit.textSub(this), false);
                tvSub.setSingleLine(true);
                tvSub.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(tvSub, UiKit.matchWrap(this, 1));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                String hb = ModelHealthTracker.getStatusBadge(r.routeKey, r.providerId);
                if (!hb.isEmpty()) {
                    boolean severe = ModelHealthTracker.isSevereBadge(r.routeKey);
                    TextView tvH = UiKit.text(this, hb, 10f,
                            severe ? UiKit.redText(this) : UiKit.amberText(this), true);
                    tvH.setPadding(dp(5), dp(1), dp(5), dp(1));
                    tvH.setBackground(UiKit.rounded(this,
                            severe ? UiKit.redSoftBg(this) : UiKit.amberSoftBg(this), 6, null));
                    LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    hLp.leftMargin = dp(6);
                    row.addView(tvH, hLp);
                }

                if (selected) {
                    TextView tvCk = UiKit.text(this, "✓", 14f, UiKit.blueText(this), true);
                    LinearLayout.LayoutParams ckLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    ckLp.leftMargin = dp(6);
                    row.addView(tvCk, ckLp);
                }

                row.setOnClickListener(v -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    if (listener != null) listener.onSelected(r);
                });
                list.addView(row, UiKit.matchWrap(this, 4));
            }
        }

        if (readyCount == 0) {
            TextView empty = UiKit.text(this,
                    "暂无可用模型，请先在「文字识别设置」填写至少一个渠道的 API Key",
                    13f, UiKit.textSub(this), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(28), dp(12), dp(28));
            list.addView(empty);
        }

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(330));
        svLp.topMargin = dp(6);
        card.addView(sv, svLp);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        Button btnClose = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnClose.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        footer.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        card.addView(footer, UiKit.matchWrap(this, 10));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showHistoryDialog() {
        final List<ChatHistoryStore.Session> sessions = ChatHistoryStore.loadSessions(this);
        LinearLayout card = UiKit.createDialogCard(this, 320);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(this, "🕒 最近对话（" + sessions.size() + "）", 15.5f, UiKit.textMain(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Dialog[] dlgRef = new Dialog[1];
        if (!sessions.isEmpty()) {
            Button btnClear = UiKit.pillButton(this, "清空", UiKit.redSoftBg(this), UiKit.redText(this), UiKit.redSoftStroke(this));
            btnClear.setTextSize(11.5f);
            btnClear.setOnClickListener(v -> {
                ChatHistoryStore.clearAll(this);
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                Toast.makeText(this, "已清空历史对话", Toast.LENGTH_SHORT).show();
            });
            head.addView(btnClear, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));
        }
        card.addView(head);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

        if (sessions.isEmpty()) {
            TextView empty = UiKit.text(this, "暂无历史对话记录", 13f, UiKit.textSub(this), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(28), 0, dp(28));
            list.addView(empty);
        } else {
            SimpleDateFormat sdf = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
            for (final ChatHistoryStore.Session s : sessions) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(9), dp(8), dp(9));
                row.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 10, UiKit.border(this)));

                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                TextView tvT = UiKit.text(this, s.title, 13.5f, UiKit.textMain(this), true);
                tvT.setSingleLine(true);
                tvT.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(tvT);

                String sceneName = (s.scene >= 0 && s.scene < PromptTemplates.CHAT_SCENE_NAMES.length)
                        ? PromptTemplates.CHAT_SCENE_NAMES[s.scene] : "自由问答";
                String timeStr = s.updatedAt > 0L ? sdf.format(new Date(s.updatedAt)) : "";
                col.addView(UiKit.text(this, sceneName + " · " + s.messages.size() + " 条 · " + timeStr,
                        11f, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView btnDel = UiKit.text(this, "✕", 13f, UiKit.textMuted(this), true);
                btnDel.setPadding(dp(8), dp(4), dp(6), dp(4));
                btnDel.setOnClickListener(v -> {
                    ChatHistoryStore.deleteSession(this, s.id);
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    showHistoryDialog();
                });
                row.addView(btnDel);

                row.setOnClickListener(v -> {
                    cancelActiveRequest();
                    clearPendingImage();
                    sessionImages.clear();
                    currentSession = s;
                    if (s.scene >= 0 && s.scene < PromptTemplates.CHAT_SCENE_NAMES.length) {
                        currentScene = s.scene;
                        currentSceneId = PromptStore.sceneIdForLegacyIndex(s.scene);
                    }
                    if (s.routeKey != null && !s.routeKey.isEmpty()) {
                        OcrRouter.Route r = OcrRouter.findRouteByKey(s.routeKey, cfg);
                        if (r != null && r.supportsChat() && cfg.isProviderReady(cfg.getProvider(r.providerId))) {
                            currentRoute = r;
                        }
                    }
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    refreshTopControls();
                    renderMessages();
                    scrollToBottom();
                });
                list.addView(row, UiKit.matchWrap(this, 6));
            }
        }

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(310));
        svLp.topMargin = dp(8);
        card.addView(sv, svLp);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        Button btnClose = UiKit.pillButton(this, "关闭", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnClose.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        footer.addView(btnClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        card.addView(footer, UiKit.matchWrap(this, 10));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void scrollToBottom() {
        msgScroll.post(() -> {
            if (msgScroll != null && msgScroll.getChildCount() > 0) {
                int targetY = Math.max(0, msgScroll.getChildAt(0).getHeight()
                        - msgScroll.getHeight() + msgScroll.getPaddingBottom());
                msgScroll.scrollTo(0, targetY);
            }
        });
    }

    private boolean isNearBottom() {
        if (msgScroll == null || msgScroll.getChildCount() == 0) return true;
        int diff = msgScroll.getChildAt(0).getBottom() - (msgScroll.getHeight() + msgScroll.getScrollY());
        return diff <= dp(84);
    }

    private static String formatLatency(long ms) {
        if (ms < 1000L) return ms + "ms";
        return String.format(Locale.ROOT, "%.1fs", ms / 1000.0);
    }

    private int dp(int v) {
        return UiUtils.dp(this, v);
    }
}

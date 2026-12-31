package com.shuatidazi.app.verify;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shuatidazi.app.OcrRouter;
import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.ui.MarkdownMathParser;
import com.shuatidazi.app.ui.MarkdownMathRenderer;

import java.net.HttpURLConnection;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 核对浮窗「AI 流式讲解」子控制器：
 * 集成纯原生 {@link MarkdownMathRenderer} 富文本与上下分式渲染，流式输出期间 150ms 节流刷新；
 * 点击复制纯净文本，长按复制原始 Markdown/LaTeX 源码。
 */
public final class VerifyExplainController {
    public interface Callbacks {
        void onBeforeLaunch();
        String getSourceTextForExplain();
        String getCurrentRouteKey();
        int getCurrentRole();
        boolean isDismissed();
        void onPanelShown();
        void onPanelHidden();
        void onExplainCompleted(String src, int mode, String result);
        void onMissingGeneralRoute();
        void onExplainFailedWithoutOutput(String errMsg, OcrRouter.Route fallbackGeneral, int mode, String src);
        void onModelHighlightsDirty();
    }

    private final Context ctx;
    private final OcrRouter.Config cfg;
    private final Handler mainHandler;
    private final String overlayChromeBg;
    private final String neutralPillBg;
    private final String neutralPillStroke;
    private final String dividerColor;
    private final Callbacks callbacks;

    private LinearLayout explainPanel;
    private ScrollView explainScroll;
    private TextView tvExplainMode;
    private TextView tvExplain;

    private final AtomicReference<HttpURLConnection> activeConnRef = new AtomicReference<>();
    private boolean explainShowing = false;
    private volatile boolean explaining = false;
    private int explainSeq = 0;
    private int lastExplainMode = OcrRouter.EXPLAIN_MODE_GENERAL;
    private String lastExplainSource = "";
    private String lastExplainResult = "";
    private long lastRichRenderMs = 0L;

    public VerifyExplainController(
            Context ctx,
            OcrRouter.Config cfg,
            Handler mainHandler,
            String overlayChromeBg,
            String neutralPillBg,
            String neutralPillStroke,
            String dividerColor,
            Callbacks callbacks) {
        this.ctx = ctx;
        this.cfg = cfg;
        this.mainHandler = mainHandler;
        this.overlayChromeBg = overlayChromeBg;
        this.neutralPillBg = neutralPillBg;
        this.neutralPillStroke = neutralPillStroke;
        this.dividerColor = dividerColor;
        this.callbacks = callbacks;
    }

    public View buildView(LinearLayout parent) {
        explainPanel = new LinearLayout(ctx);
        explainPanel.setOrientation(LinearLayout.VERTICAL);
        explainPanel.setVisibility(View.GONE);

        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(6), dp(10), dp(6));
        topBar.setBackgroundColor(Color.parseColor(overlayChromeBg));

        tvExplainMode = UiKit.text(ctx, "AI 讲解", 12f, UiKit.greenText(ctx), true);
        tvExplainMode.setSingleLine(true);
        tvExplainMode.setEllipsize(TextUtils.TruncateAt.END);
        topBar.addView(tvExplainMode, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnRetryExplain = UiKit.pillButton(ctx, "↻ 重讲",
                UiKit.greenSoftBg(ctx), UiKit.greenText(ctx), UiKit.greenSoftStroke(ctx));
        btnRetryExplain.setTextSize(11f);
        btnRetryExplain.setPadding(dp(9), 0, dp(9), 0);
        btnRetryExplain.setOnClickListener(v -> launch(
                lastExplainMode,
                lastExplainSource.trim().isEmpty() ? null : lastExplainSource));
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(25));
        retryLp.rightMargin = dp(6);
        topBar.addView(btnRetryExplain, retryLp);

        Button btnCopyExplain = UiKit.pillButton(ctx, "复制解析", neutralPillBg, UiKit.textBody(ctx), neutralPillStroke);
        btnCopyExplain.setTextSize(11f);
        btnCopyExplain.setPadding(dp(9), 0, dp(9), 0);
        btnCopyExplain.setOnClickListener(v -> {
            String txt = getCopyablePlainExplain();
            if (!txt.isEmpty()) {
                UiUtils.copyText(ctx, txt, "已复制解析内容（长按可复制原始 Markdown）");
            }
        });
        btnCopyExplain.setOnLongClickListener(v -> {
            String raw = lastExplainResult != null ? lastExplainResult.trim() : "";
            if (!raw.isEmpty()) {
                UiUtils.copyText(ctx, raw, "已复制原始 Markdown（含公式源码）");
                return true;
            }
            return false;
        });
        topBar.addView(btnCopyExplain, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(25)));
        explainPanel.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View div = new View(ctx);
        div.setBackgroundColor(Color.parseColor(dividerColor));
        explainPanel.addView(div, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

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
        return explainPanel;
    }

    public boolean isShowing() {
        return explainShowing;
    }

    public boolean isExplaining() {
        return explaining;
    }

    public String getLastSource() {
        return lastExplainSource;
    }

    public String getLastResult() {
        return lastExplainResult;
    }

    public String getCopyablePlainExplain() {
        String raw = lastExplainResult != null ? lastExplainResult.trim() : "";
        if (!raw.isEmpty() && !raw.startsWith("⏳") && !raw.startsWith("🧠")) {
            return MarkdownMathParser.toPlainText(raw);
        }
        String shown = tvExplain != null ? tvExplain.getText().toString().trim() : "";
        if (shown.startsWith("⏳") || shown.startsWith("🧠")) return "";
        return shown;
    }

    public void launch(final int mode, String explicitSrc) {
        callbacks.onBeforeLaunch();
        final int mySeq = ++explainSeq;
        if (explaining) {
            AppExecutors.disconnectQuietly(activeConnRef.getAndSet(null));
        }
        final String src = (explicitSrc != null && !explicitSrc.trim().isEmpty())
                ? explicitSrc.trim() : callbacks.getSourceTextForExplain();
        if (src.isEmpty()) return;

        OcrRouter.Route route = OcrRouter.findRouteByKey(callbacks.getCurrentRouteKey(), cfg);
        if (route == null || route.dedicatedOcr) {
            route = OcrRouter.findHealthyGeneralRoute(cfg, null);
        }
        if (route == null) {
            callbacks.onMissingGeneralRoute();
            return;
        }
        final OcrRouter.Route chosenRoute = route;
        final int role = callbacks.getCurrentRole();
        lastExplainMode = mode;
        String modeTitle = mode == OcrRouter.EXPLAIN_MODE_VOCAB ? "📖 词汇与词根精讲"
                : (mode == OcrRouter.EXPLAIN_MODE_SENTENCE ? "🧩 长难句结构拆解"
                : ("✨ " + OcrRouter.getExplainRoleName(ctx, role)));
        tvExplainMode.setText(modeTitle + " · " + chosenRoute.shortLabel);
        lastExplainSource = src;
        lastExplainResult = "";
        lastRichRenderMs = 0L;

        explaining = true;
        explainShowing = true;
        explainPanel.setVisibility(View.VISIBLE);
        tvExplain.setText("⏳ 正在流式生成...");
        if (explainScroll != null) explainScroll.scrollTo(0, 0);
        callbacks.onPanelShown();

        AppExecutors.runNetwork(() -> {
            String finalOut = "";
            boolean ok = true;
            try {
                finalOut = OcrRouter.explainTextStream(
                        src, mode, role, chosenRoute, cfg, activeConnRef,
                        () -> callbacks.isDismissed() || mySeq != explainSeq,
                        accumulated -> mainHandler.post(() -> {
                            if (callbacks.isDismissed() || mySeq != explainSeq) return;
                            boolean follow = isScrollNearBottom(explainScroll, dp(72));
                            lastExplainResult = accumulated;
                            long nowMs = System.currentTimeMillis();
                            if (nowMs - lastRichRenderMs >= 150L || accumulated.length() < 120) {
                                lastRichRenderMs = nowMs;
                                tvExplain.setText(
                                        MarkdownMathRenderer.render(ctx, accumulated),
                                        TextView.BufferType.SPANNABLE);
                            }
                            if (follow && explainScroll != null) {
                                explainScroll.post(() -> {
                                    if (!callbacks.isDismissed() && explainScroll != null && explainScroll.getChildCount() > 0) {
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
                if (callbacks.isDismissed() || !explainShowing) return;
                if (!success) {
                    callbacks.onModelHighlightsDirty();
                    if (lastExplainResult.isEmpty()) {
                        exit();
                        callbacks.onExplainFailedWithoutOutput(result, fallbackGeneral, mode, src);
                    } else {
                        tvExplain.setText(
                                MarkdownMathRenderer.render(ctx, lastExplainResult + "\n\n[" + result + "]"),
                                TextView.BufferType.SPANNABLE);
                    }
                    return;
                }
                lastExplainResult = result;
                if (result.isEmpty()) {
                    tvExplain.setText("（模型未返回内容）");
                } else {
                    tvExplain.setText(
                            MarkdownMathRenderer.render(ctx, result),
                            TextView.BufferType.SPANNABLE);
                }
                callbacks.onExplainCompleted(src, mode, result);
            });
        });
    }

    public void exit() {
        explainSeq++;
        if (explaining) {
            AppExecutors.disconnectQuietly(activeConnRef.getAndSet(null));
            explaining = false;
        }
        explainShowing = false;
        if (explainPanel != null) explainPanel.setVisibility(View.GONE);
        callbacks.onPanelHidden();
    }

    public void cancelAndRelease() {
        explainSeq++;
        explaining = false;
        AppExecutors.disconnectQuietly(activeConnRef.getAndSet(null));
    }

    private static boolean isScrollNearBottom(ScrollView sv, int thresholdPx) {
        if (sv == null || sv.getChildCount() == 0) return true;
        int diff = sv.getChildAt(0).getBottom() - (sv.getHeight() + sv.getScrollY());
        return diff <= thresholdPx;
    }

    private int dp(int v) {
        return UiUtils.dp(ctx, v);
    }
}

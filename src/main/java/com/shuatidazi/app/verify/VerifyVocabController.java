package com.shuatidazi.app.verify;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.shuatidazi.app.OcrRouter;
import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.VocabStore;
import com.shuatidazi.app.core.UiUtils;

/**
 * 核对浮窗「生词本联动与提示横幅」子控制器。
 */
public final class VerifyVocabController {
    public interface Callbacks {
        String getCandidateWord();
        boolean isExplainShowing();
        boolean isExplaining();
        boolean isTapWordMode();
        boolean hasTapSelection();
        boolean isDismissed();
        String getLastExplainSource();
        String getLastExplainResult();
        Button getAddVocabButton();
        Button getTapVocabButton();
        void requestTapWordMode();
        void exitExplainAndTapWordMode();
        void launchVocabExplain(String word);
        void refreshTapChipStyles();
        void openVocabBook();
        void showPopup(String tag);
        void hidePopup();
        void hideModelDrawer();
        VerifyPopupHelper.PopupSlots getPopupSlots();
        void attachFocusGuard(EditText et);
    }

    private final Context ctx;
    private final Handler mainHandler;
    private final Callbacks callbacks;

    private LinearLayout vocabBanner;
    private TextView tvVocabBanner;
    private Button btnVocabBannerAct1;
    private Button btnVocabBannerAct2;
    private int vocabBannerSeq = 0;
    private String pendingVocabAutoSyncWord = "";
    private String lastJustSavedWord = "";
    private long lastJustSavedAt = 0L;

    public VerifyVocabController(Context ctx, Handler mainHandler, Callbacks callbacks) {
        this.ctx = ctx;
        this.mainHandler = mainHandler;
        this.callbacks = callbacks;
    }

    public View buildBannerView(LinearLayout parent) {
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
        return vocabBanner;
    }

    public void invalidateBannerSeq() {
        vocabBannerSeq++;
    }

    public void refreshButtons() {
        Button btnAddVocab = callbacks.getAddVocabButton();
        Button btnTapVocab = callbacks.getTapVocabButton();
        if (btnAddVocab == null && btnTapVocab == null) return;

        String cand = callbacks.getCandidateWord();
        VocabStore.Entry existing = (!cand.isEmpty() && cand.length() <= 80) ? VocabStore.findByWord(ctx, cand) : null;
        String lastExpSrc = callbacks.getLastExplainSource();
        String lastExpRes = callbacks.getLastExplainResult();
        boolean hasRicherExplain = false;
        if (existing != null && cand.equalsIgnoreCase(VocabStore.normalizeWord(lastExpSrc))
                && !lastExpRes.trim().isEmpty()) {
            String[] meta = VocabStore.parseWordMetaFromExplain(cand, lastExpRes);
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

        if (btnAddVocab != null) applyPillStyle(btnAddVocab, mainLabel, bg, fg, stroke);
        if (btnTapVocab != null) {
            applyPillStyle(btnTapVocab, tapLabel, bg, fg, stroke);
            btnTapVocab.setVisibility(callbacks.hasTapSelection() ? View.VISIBLE : View.GONE);
        }
    }

    public void handleClick(View anchor) {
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
        final String word = callbacks.getCandidateWord();
        if (word.isEmpty()) {
            showBanner(false, true, "请先点选或选中要收藏的单词/短语",
                    "👆 点词", callbacks::requestTapWordMode,
                    "手动添加", () -> showQuickEditor(""), 4500L);
            return;
        }
        if (word.length() > 80) {
            if (!callbacks.isExplainShowing() && !callbacks.isTapWordMode()) {
                callbacks.requestTapWordMode();
                showBanner(false, true, "全文较长，已切至点词模式：轻点词块后再收藏",
                        "手动添加", () -> showQuickEditor(""), null, null, 6000L);
            } else {
                showBanner(false, true, "选中内容超过 80 字，请选具体单词或短语",
                        callbacks.isExplainShowing() ? "👆 去点词" : null,
                        callbacks.isExplainShowing() ? callbacks::exitExplainAndTapWordMode : null,
                        "手动添加", () -> showQuickEditor(""), 5000L);
            }
            return;
        }

        VocabStore.Entry existing = VocabStore.findByWord(ctx, word);
        String lastExpSrc = callbacks.getLastExplainSource();
        String lastExpRes = callbacks.getLastExplainResult();
        boolean isSameExplain = word.equalsIgnoreCase(VocabStore.normalizeWord(lastExpSrc));
        String[] meta = VocabStore.parseWordMetaFromExplain(word, isSameExplain ? lastExpRes : "");
        boolean hasRicherMeta = existing != null && (
                (!meta[0].isEmpty() && existing.phonetic.isEmpty())
                        || (!meta[1].isEmpty() && (existing.meaning.isEmpty() || !meta[1].equals(existing.meaning))));

        if (existing != null && !hasRicherMeta) {
            if (callbacks.isExplaining() && isSameExplain) {
                pendingVocabAutoSyncWord = word;
                showBanner(false, false, "「" + word + "」已在生词本，讲解完成后自动同步释义",
                        "查看词本", callbacks::openVocabBook, null, null, 4500L);
                return;
            }
            if (word.equalsIgnoreCase(lastJustSavedWord) && System.currentTimeMillis() - lastJustSavedAt < 600L) {
                return;
            }
            showQuickEditor(word);
            return;
        }

        boolean isNew = VocabStore.upsert(ctx, word, meta[0], meta[1]);
        lastJustSavedWord = word;
        lastJustSavedAt = System.currentTimeMillis();
        if (callbacks.isExplaining() && isSameExplain) pendingVocabAutoSyncWord = word;
        refreshButtons();
        callbacks.refreshTapChipStyles();

        int totalCount = VocabStore.countTotal(ctx);
        if (isNew) {
            if (!meta[1].isEmpty()) {
                String msg = "✓ 已加入生词本「" + word + "」" + (meta[0].isEmpty() ? "" : " " + meta[0]) + "（共 " + totalCount + " 词）";
                showBanner(true, false, msg, "编辑", () -> showQuickEditor(word), "查看词本", callbacks::openVocabBook, 5000L);
            } else if (callbacks.isExplaining() && isSameExplain) {
                showBanner(true, false, "✓ 已加入生词本「" + word + "」，讲解完自动补释义",
                        "编辑", () -> showQuickEditor(word), "查看词本", callbacks::openVocabBook, 5000L);
            } else {
                showBanner(true, false, "✓ 已加入生词本「" + word + "」（暂无释义）",
                        "✨ AI补释义", () -> {
                            pendingVocabAutoSyncWord = word;
                            callbacks.launchVocabExplain(word);
                        }, "查看词本", callbacks::openVocabBook, 5500L);
            }
        } else {
            showBanner(true, false, "✓ 已同步音标与释义至「" + word + "」",
                    "编辑", () -> showQuickEditor(word), "查看词本", callbacks::openVocabBook, 4800L);
        }
    }

    public void syncAfterExplain(String src, int mode, String result) {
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
                callbacks.refreshTapChipStyles();
                showBanner(true, false,
                        "✨ 已自动补全生词「" + normSrc + "」的音标与释义",
                        "编辑", () -> showQuickEditor(normSrc),
                        "查看词本", callbacks::openVocabBook, 5000L);
            }
        }
    }

    public void showQuickEditor(String prefillRaw) {
        callbacks.hideModelDrawer();
        VerifyPopupHelper.populateVocabQuickEditor(
                ctx, callbacks.getPopupSlots(), prefillRaw,
                callbacks.getLastExplainSource(), callbacks.getLastExplainResult(),
                callbacks::hidePopup,
                new VerifyPopupHelper.VocabEditorCallbacks() {
                    @Override public void attachFocusGuard(EditText et) { callbacks.attachFocusGuard(et); }
                    @Override public void openVocabBook() { callbacks.openVocabBook(); }
                    @Override
                    public void onRemoved(VocabStore.Entry removed) {
                        refreshButtons();
                        callbacks.refreshTapChipStyles();
                        showBanner(false, true, "已从生词本移出「" + removed.word + "」",
                                "撤销", () -> {
                                    VocabStore.upsert(ctx, removed.word, removed.phonetic, removed.meaning);
                                    refreshButtons();
                                    callbacks.refreshTapChipStyles();
                                    showBanner(true, false, "✓ 已恢复「" + removed.word + "」",
                                            "查看词本", callbacks::openVocabBook, null, null, 3500L);
                                }, null, null, 4500L);
                    }
                    @Override
                    public void onSaved(boolean wasExisting, String word, String meaning) {
                        refreshButtons();
                        callbacks.refreshTapChipStyles();
                        showBanner(true, false,
                                (wasExisting ? "✓ 已更新生词「" : "✓ 已加入生词本「") + word + "」",
                                meaning.isEmpty() ? "✨ AI补释义" : "编辑",
                                meaning.isEmpty() ? () -> {
                                    pendingVocabAutoSyncWord = word;
                                    callbacks.launchVocabExplain(word);
                                } : () -> showQuickEditor(word),
                                "查看词本", callbacks::openVocabBook, 4800L);
                    }
                });
        callbacks.showPopup("vocab");
    }

    public void showBanner(
            boolean success, boolean warn, String msg,
            String act1Label, Runnable act1,
            String act2Label, Runnable act2,
            long autoHideMs) {
        if (vocabBanner == null) return;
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
                if (!callbacks.isDismissed() && vocabBannerSeq == seq) vocabBanner.setVisibility(View.GONE);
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

    private void applyPillStyle(Button b, String label, String bg, String fg, String stroke) {
        b.setText(label);
        b.setBackground(UiKit.rounded(ctx, bg, 18, stroke));
        b.setTextColor(Color.parseColor(fg));
    }

    private int dp(int v) {
        return UiUtils.dp(ctx, v);
    }
}

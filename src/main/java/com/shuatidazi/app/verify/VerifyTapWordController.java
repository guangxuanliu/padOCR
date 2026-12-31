package com.shuatidazi.app.verify;

import android.content.Context;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.VocabStore;
import com.shuatidazi.app.core.UiUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 核对浮窗「点词选取」子控制器：
 * 管理英文/中文/数字分词切分、词块流式布局、多选高亮与已收藏生词状态同步。
 */
public final class VerifyTapWordController {
    public static final int MAX_TOKENS = 220;
    private static final Pattern TOKEN_PATTERN =
            Pattern.compile("[A-Za-z]+(?:['’\\-][A-Za-z]+)*|[\\u4E00-\\u9FFF]+|\\d+(?:\\.\\d+)?");

    public interface Callbacks {
        String getSourceText();
        void onSelectionChanged();
        void onVocabClick(View anchor);
        void onVocabLongClick();
    }

    private final Context ctx;
    private final Callbacks callbacks;

    private ScrollView tapWordScroll;
    private TextView tvTapSelected;
    private Button btnTapVocab;
    private WordFlowLayout wordFlow;

    private boolean tapWordMode = false;
    private final LinkedHashSet<Integer> selectedTokenIndices = new LinkedHashSet<>();
    private final List<String> tapTokens = new ArrayList<>();
    private final List<TextView> tapChipViews = new ArrayList<>();

    public VerifyTapWordController(Context ctx, Callbacks callbacks) {
        this.ctx = ctx;
        this.callbacks = callbacks;
    }

    /** 纯 Java 分词方法，供 UI 与本地 JVM 单元测试共用。 */
    public static List<String> tokenize(String text, int limit) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty() || limit <= 0) return out;
        Matcher m = TOKEN_PATTERN.matcher(text);
        while (m.find()) {
            out.add(m.group());
            if (out.size() >= limit) break;
        }
        return out;
    }

    public View buildView(LinearLayout parent) {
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
        btnTapVocab.setOnClickListener(callbacks::onVocabClick);
        btnTapVocab.setOnLongClickListener(v -> {
            callbacks.onVocabLongClick();
            return true;
        });
        LinearLayout.LayoutParams tvbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24));
        tvbLp.leftMargin = dp(6);
        tvbLp.rightMargin = dp(2);
        hintRow.addView(btnTapVocab, tvbLp);

        TextView btnClearTap = UiKit.text(ctx, "清空", 11.5f, UiKit.blueText(ctx), true);
        btnClearTap.setPadding(dp(8), dp(2), dp(4), dp(2));
        btnClearTap.setOnClickListener(v -> rebuildChips());
        hintRow.addView(btnClearTap);
        wrap.addView(hintRow, UiKit.matchWrap(ctx, 0));

        wordFlow = new WordFlowLayout(ctx, dp(6), dp(6));
        wrap.addView(wordFlow, UiKit.matchWrap(ctx, 8));
        tapWordScroll.addView(wrap);
        parent.addView(tapWordScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return tapWordScroll;
    }

    public boolean isActive() {
        return tapWordMode;
    }

    public boolean hasSelection() {
        return !selectedTokenIndices.isEmpty();
    }

    public Button getVocabButton() {
        return btnTapVocab;
    }

    public void setVisible(boolean visible) {
        if (tapWordScroll != null) {
            tapWordScroll.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    public void setActive(boolean enable) {
        tapWordMode = enable;
        if (enable) {
            rebuildChips();
            setVisible(true);
        } else {
            setVisible(false);
        }
    }

    public void rebuildChips() {
        if (wordFlow == null) return;
        wordFlow.removeAllViews();
        tapTokens.clear();
        tapChipViews.clear();
        selectedTokenIndices.clear();

        List<String> tokens = tokenize(callbacks.getSourceText(), MAX_TOKENS);
        for (int i = 0; i < tokens.size(); i++) {
            final int tokenIdx = i;
            final String tok = tokens.get(i);
            tapTokens.add(tok);
            TextView chip = new TextView(ctx);
            chip.setText(tok);
            chip.setTextSize(14f);
            chip.setPadding(dp(8), dp(5), dp(8), dp(5));
            chip.setOnClickListener(v -> {
                if (selectedTokenIndices.contains(tokenIdx)) selectedTokenIndices.remove(tokenIdx);
                else selectedTokenIndices.add(tokenIdx);
                refreshChipStyles();
                updateSummary();
            });
            tapChipViews.add(chip);
            wordFlow.addView(chip);
        }
        refreshChipStyles();
        updateSummary();
    }

    public void refreshChipStyles() {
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

    public String getSelectedTokensText() {
        if (!tapWordMode || selectedTokenIndices.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Integer idx : selectedTokenIndices) {
            if (idx >= 0 && idx < tapTokens.size()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(tapTokens.get(idx));
            }
        }
        return sb.toString().trim();
    }

    private void updateSummary() {
        if (tvTapSelected != null) {
            if (selectedTokenIndices.isEmpty()) {
                tvTapSelected.setText("轻点英文词块选取（绿底为已收藏）");
                tvTapSelected.setTextColor(Color.parseColor(UiKit.textSub(ctx)));
            } else {
                tvTapSelected.setText("已选：" + getSelectedTokensText());
                tvTapSelected.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
            }
        }
        callbacks.onSelectionChanged();
    }

    private int dp(int v) {
        return UiUtils.dp(ctx, v);
    }
}

package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.core.AppExecutors;

import java.io.File;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 极简生词速记本：
 * - 左侧英文 + 原生 TTS 朗读（点击词块也能朗读、长按复制），右侧中文释义默认灰条遮挡，点击显隐自测；
 * - 支持「待复习 / 已归档」切换、关键词检索、一键 AI 补全音标释义、手动增改删与底部撤销提示条；
 * - 支持一键导出标准 CSV / Markdown（可导入欧路词典、墨墨背单词、Anki 或笔记软件）。
 */
public class VocabActivity extends Activity {
    private List<VocabStore.Entry> entries = new ArrayList<>();
    private final List<VocabStore.Entry> filteredEntries = new ArrayList<>();
    private final Set<Long> revealedIds = new HashSet<>();
    private final Set<Long> hiddenIds = new HashSet<>();
    private final Set<Long> enrichingIds = new HashSet<>();
    private boolean showArchived = false;
    private boolean revealAll = false;
    private String searchQuery = "";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicReference<HttpURLConnection> activeConnRef = new AtomicReference<>();
    private volatile boolean destroyed = false;

    private Button btnTabLearning, btnTabArchived, btnRevealToggle;
    private LinearLayout headerInner;
    private FrameLayout listContentHolder;
    private ListView listView;
    private TextView tvEmpty;
    private VocabAdapter adapter;
    private TextView tvCountSummary;

    private LinearLayout feedbackBar;
    private TextView tvFeedbackMsg;
    private Button btnFeedbackAction;
    private int feedbackSeq = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnExport = UiKit.pillButton(this, "导出", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnExport.setOnClickListener(v -> showExportDialog());

        Button btnAdd = UiKit.pillButton(this, "+ 添加", UiKit.BLUE, "#FFFFFF", null);
        btnAdd.setOnClickListener(v -> showEditDialog(null));

        root.addView(UiKit.topBar(this, "📖 生词速记本", btnExport, btnAdd));

        // 顶部固定筛选与搜索栏（宽屏居中限宽 680dp）
        FrameLayout headerOuter = new FrameLayout(this);
        headerInner = new LinearLayout(this);
        headerInner.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        headerInner.setPadding(pad, pad, pad, UiKit.dp(this, 6));

        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);

        btnTabLearning = UiKit.pillButton(this, "待复习", UiKit.BLUE, "#FFFFFF", null);
        btnTabLearning.setOnClickListener(v -> {
            showArchived = false;
            render();
        });
        LinearLayout.LayoutParams t1Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32));
        t1Lp.rightMargin = UiKit.dp(this, 6);
        ctrlRow.addView(btnTabLearning, t1Lp);

        btnTabArchived = UiKit.pillButton(this, "已归档", UiKit.bgSubtle(this), UiKit.textSub(this), UiKit.border(this));
        btnTabArchived.setOnClickListener(v -> {
            showArchived = true;
            render();
        });
        ctrlRow.addView(btnTabArchived, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));

        ctrlRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        btnRevealToggle = UiKit.pillButton(this, "👁 全部显示", UiKit.bgCard(this), UiKit.textBody(this), UiKit.border(this));
        btnRevealToggle.setOnClickListener(v -> {
            revealAll = !revealAll;
            revealedIds.clear();
            hiddenIds.clear();
            render();
        });
        ctrlRow.addView(btnRevealToggle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        headerInner.addView(ctrlRow, UiKit.matchWrap(this, 0));

        // 搜索框（带一键清空按钮）
        FrameLayout searchWrap = new FrameLayout(this);
        final EditText etSearch = UiKit.input(this, "搜索英文单词、音标或中文释义...");
        etSearch.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 36), UiKit.dp(this, 10));
        searchWrap.addView(etSearch, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView btnClearSearch = UiKit.text(this, "✕", 14f, UiKit.textMuted(this), true);
        btnClearSearch.setGravity(Gravity.CENTER);
        btnClearSearch.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 6), UiKit.dp(this, 12), UiKit.dp(this, 6));
        btnClearSearch.setVisibility(View.GONE);
        btnClearSearch.setOnClickListener(v -> etSearch.setText(""));
        FrameLayout.LayoutParams csLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        csLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        searchWrap.addView(btnClearSearch, csLp);

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = (s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT));
                btnClearSearch.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                render();
            }
        });
        headerInner.addView(searchWrap, UiKit.matchWrap(this, 10));

        tvCountSummary = UiKit.text(this, "", 12f, UiKit.textSub(this), false);
        headerInner.addView(tvCountSummary, UiKit.matchWrap(this, 8));

        headerOuter.addView(headerInner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        root.addView(headerOuter, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 虚拟化 ListView 列表区（ViewHolder 复用，百千词流畅滚动）
        FrameLayout listOuter = new FrameLayout(this);
        listContentHolder = new FrameLayout(this);

        listView = new ListView(this);
        listView.setDivider(new ColorDrawable(Color.TRANSPARENT));
        listView.setDividerHeight(UiKit.dp(this, 8));
        listView.setSelector(new ColorDrawable(Color.TRANSPARENT));
        listView.setCacheColorHint(Color.TRANSPARENT);
        listView.setClipToPadding(false);
        listView.setPadding(pad, UiKit.dp(this, 4), pad, UiKit.dp(this, 28));
        adapter = new VocabAdapter();
        listView.setAdapter(adapter);
        listContentHolder.addView(listView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tvEmpty = UiKit.text(this, "", 13.5f, UiKit.textSub(this), false);
        tvEmpty.setGravity(Gravity.CENTER);
        tvEmpty.setLineSpacing(UiKit.dp(this, 4), 1.1f);
        tvEmpty.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 44), UiKit.dp(this, 16), UiKit.dp(this, 44));
        tvEmpty.setVisibility(View.GONE);
        listContentHolder.addView(tvEmpty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        listOuter.addView(listContentHolder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));
        root.addView(listOuter, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部轻量化内嵌反馈与撤销条
        feedbackBar = new LinearLayout(this);
        feedbackBar.setOrientation(LinearLayout.HORIZONTAL);
        feedbackBar.setGravity(Gravity.CENTER_VERTICAL);
        feedbackBar.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        feedbackBar.setElevation(UiKit.dp(this, 6));
        feedbackBar.setVisibility(View.GONE);

        tvFeedbackMsg = new TextView(this);
        tvFeedbackMsg.setTextSize(13f);
        tvFeedbackMsg.setMaxLines(2);
        tvFeedbackMsg.setEllipsize(TextUtils.TruncateAt.END);
        feedbackBar.addView(tvFeedbackMsg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnFeedbackAction = UiKit.pillButton(this, "撤销", UiKit.bgCard(this), UiKit.blueText(this), UiKit.border(this));
        btnFeedbackAction.setTextSize(12f);
        btnFeedbackAction.setVisibility(View.GONE);
        LinearLayout.LayoutParams faLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28));
        faLp.leftMargin = UiKit.dp(this, 8);
        feedbackBar.addView(btnFeedbackAction, faLp);

        root.addView(feedbackBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        applyResponsiveWidth();
        setContentView(root);
        MainActivity.showLastCrashIfAny(this);
    }

    private void applyResponsiveWidth() {
        int targetW = UiKit.screenWidthDp(this) > 680 ? UiKit.dp(this, 680) : ViewGroup.LayoutParams.MATCH_PARENT;
        if (headerInner != null && headerInner.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) headerInner.getLayoutParams();
            lp.width = targetW;
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            headerInner.setLayoutParams(lp);
        }
        if (listContentHolder != null && listContentHolder.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) listContentHolder.getLayoutParams();
            lp.width = targetW;
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            listContentHolder.setLayoutParams(lp);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyResponsiveWidth();
    }

    @Override
    protected void onResume() {
        super.onResume();
        entries = VocabStore.load(this);
        render();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        TtsHelper.stop();
        AppExecutors.disconnectQuietly(activeConnRef.getAndSet(null));
        super.onDestroy();
    }

    private boolean isItemRevealed(long id) {
        return revealAll ? !hiddenIds.contains(id) : revealedIds.contains(id);
    }

    private void showFeedback(boolean positive, String message, String actionLabel, Runnable action) {
        final int seq = ++feedbackSeq;
        String bg = positive ? UiKit.greenSoftBg(this) : UiKit.blueSoftBg(this);
        String fg = positive ? UiKit.greenText(this) : UiKit.blueText(this);
        feedbackBar.setBackgroundColor(Color.parseColor(bg));
        tvFeedbackMsg.setTextColor(Color.parseColor(fg));
        tvFeedbackMsg.setText(message);
        if (actionLabel != null && !actionLabel.isEmpty() && action != null) {
            btnFeedbackAction.setText(actionLabel);
            btnFeedbackAction.setVisibility(View.VISIBLE);
            btnFeedbackAction.setOnClickListener(v -> {
                feedbackBar.setVisibility(View.GONE);
                action.run();
            });
        } else {
            btnFeedbackAction.setVisibility(View.GONE);
            btnFeedbackAction.setOnClickListener(null);
        }
        feedbackBar.setVisibility(View.VISIBLE);
        feedbackBar.setAlpha(0f);
        feedbackBar.animate().alpha(1f).setDuration(140L).start();
        mainHandler.postDelayed(() -> {
            if (!destroyed && feedbackSeq == seq) {
                feedbackBar.setVisibility(View.GONE);
            }
        }, 4200L);
    }

    private void render() {
        int learningCount = 0;
        int archivedCount = 0;
        for (VocabStore.Entry e : entries) {
            if (e.mastered) archivedCount++;
            else learningCount++;
        }

        btnTabLearning.setText("待复习 (" + learningCount + ")");
        btnTabArchived.setText("已归档 (" + archivedCount + ")");
        btnTabLearning.setBackground(UiKit.rounded(this,
                !showArchived ? UiKit.BLUE : UiKit.bgSubtle(this), 18, !showArchived ? null : UiKit.border(this)));
        btnTabLearning.setTextColor(Color.parseColor(!showArchived ? "#FFFFFF" : UiKit.textSub(this)));
        btnTabArchived.setBackground(UiKit.rounded(this,
                showArchived ? UiKit.BLUE : UiKit.bgSubtle(this), 18, showArchived ? null : UiKit.border(this)));
        btnTabArchived.setTextColor(Color.parseColor(showArchived ? "#FFFFFF" : UiKit.textSub(this)));
        btnRevealToggle.setText(revealAll ? "🙈 全部遮挡" : "👁 全部显示");

        filteredEntries.clear();
        for (VocabStore.Entry e : entries) {
            if (e.mastered != showArchived) continue;
            if (!searchQuery.isEmpty()) {
                boolean hit = e.word.toLowerCase(Locale.ROOT).contains(searchQuery)
                        || e.phonetic.toLowerCase(Locale.ROOT).contains(searchQuery)
                        || e.meaning.toLowerCase(Locale.ROOT).contains(searchQuery);
                if (!hit) continue;
            }
            filteredEntries.add(e);
        }

        tvCountSummary.setText(showArchived
                ? "已归档 " + filteredEntries.size() + " 条 · 点词朗读 · 长按词复制 · 点释义显隐"
                : "待复习 " + filteredEntries.size() + " 条 · 点词朗读 · 点右侧灰条核对释义");

        if (filteredEntries.isEmpty()) {
            String emptyMsg;
            if (!searchQuery.isEmpty()) {
                emptyMsg = "未找到匹配「" + searchQuery + "」的生词";
            } else if (showArchived) {
                emptyMsg = "暂无已归档词汇";
            } else {
                emptyMsg = "暂无生词\n可在识别核对浮窗中点词或查词后点击「+ 生词本」，或点右上角「+ 添加」";
            }
            tvEmpty.setText(emptyMsg);
            tvEmpty.setVisibility(View.VISIBLE);
            listView.setVisibility(View.GONE);
        } else {
            tvEmpty.setVisibility(View.GONE);
            listView.setVisibility(View.VISIBLE);
        }
        adapter.notifyDataSetChanged();
    }

    private static final class CardHolder {
        TextView btnSpeak;
        LinearLayout wordCol;
        TextView tvWord;
        TextView tvPhonetic;
        TextView tvMeaning;
        TextView tvDate;
        Button btnAiFill;
        Button btnMaster;
        Button btnEdit;
        Button btnDel;
    }

    private final class VocabAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return filteredEntries.size();
        }

        @Override
        public VocabStore.Entry getItem(int position) {
            return filteredEntries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return filteredEntries.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final VocabStore.Entry item = getItem(position);
            final CardHolder h;
            if (convertView == null) {
                h = new CardHolder();
                LinearLayout card = UiKit.card(VocabActivity.this);
                card.setPadding(UiKit.dp(VocabActivity.this, 12), UiKit.dp(VocabActivity.this, 10),
                        UiKit.dp(VocabActivity.this, 12), UiKit.dp(VocabActivity.this, 10));

                LinearLayout top = new LinearLayout(VocabActivity.this);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);

                h.btnSpeak = UiKit.text(VocabActivity.this, "🔊", 16f, UiKit.blueText(VocabActivity.this), false);
                h.btnSpeak.setGravity(Gravity.CENTER);
                h.btnSpeak.setBackground(UiKit.rounded(VocabActivity.this,
                        UiKit.blueSoftBg(VocabActivity.this), 10, UiKit.blueSoftStroke(VocabActivity.this)));
                LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                        UiKit.dp(VocabActivity.this, 36), UiKit.dp(VocabActivity.this, 36));
                spLp.rightMargin = UiKit.dp(VocabActivity.this, 10);
                top.addView(h.btnSpeak, spLp);

                h.wordCol = new LinearLayout(VocabActivity.this);
                h.wordCol.setOrientation(LinearLayout.VERTICAL);
                h.tvWord = UiKit.text(VocabActivity.this, "", 16f, UiKit.textMain(VocabActivity.this), true);
                h.wordCol.addView(h.tvWord);
                h.tvPhonetic = UiKit.text(VocabActivity.this, "", 12f, UiKit.textSub(VocabActivity.this), false);
                h.wordCol.addView(h.tvPhonetic, UiKit.matchWrap(VocabActivity.this, 1));
                LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f);
                wLp.rightMargin = UiKit.dp(VocabActivity.this, 10);
                top.addView(h.wordCol, wLp);

                h.tvMeaning = new TextView(VocabActivity.this);
                h.tvMeaning.setPadding(UiKit.dp(VocabActivity.this, 10), UiKit.dp(VocabActivity.this, 8),
                        UiKit.dp(VocabActivity.this, 10), UiKit.dp(VocabActivity.this, 8));
                h.tvMeaning.setTextSize(13f);
                h.tvMeaning.setLineSpacing(UiKit.dp(VocabActivity.this, 2), 1.15f);
                top.addView(h.tvMeaning, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f));
                card.addView(top);

                LinearLayout actions = new LinearLayout(VocabActivity.this);
                actions.setOrientation(LinearLayout.HORIZONTAL);
                actions.setGravity(Gravity.CENTER_VERTICAL);

                h.tvDate = UiKit.text(VocabActivity.this, "", 11f, UiKit.textMuted(VocabActivity.this), false);
                actions.addView(h.tvDate, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                h.btnAiFill = UiKit.pillButton(VocabActivity.this, "✨ AI补全",
                        UiKit.blueSoftBg(VocabActivity.this), UiKit.blueText(VocabActivity.this), UiKit.blueSoftStroke(VocabActivity.this));
                h.btnAiFill.setTextSize(11.5f);
                LinearLayout.LayoutParams aiLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(VocabActivity.this, 28));
                aiLp.rightMargin = UiKit.dp(VocabActivity.this, 6);
                actions.addView(h.btnAiFill, aiLp);

                h.btnMaster = UiKit.pillButton(VocabActivity.this, "",
                        UiKit.greenSoftBg(VocabActivity.this), UiKit.greenText(VocabActivity.this), UiKit.greenSoftStroke(VocabActivity.this));
                h.btnMaster.setTextSize(11.5f);
                LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(VocabActivity.this, 28));
                mLp.rightMargin = UiKit.dp(VocabActivity.this, 6);
                actions.addView(h.btnMaster, mLp);

                h.btnEdit = UiKit.pillButton(VocabActivity.this, "编辑",
                        UiKit.bgSubtle(VocabActivity.this), UiKit.textBody(VocabActivity.this), UiKit.border(VocabActivity.this));
                h.btnEdit.setTextSize(11.5f);
                LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(VocabActivity.this, 28));
                eLp.rightMargin = UiKit.dp(VocabActivity.this, 6);
                actions.addView(h.btnEdit, eLp);

                h.btnDel = UiKit.pillButton(VocabActivity.this, "删",
                        UiKit.redSoftBg(VocabActivity.this), UiKit.redText(VocabActivity.this), UiKit.redSoftStroke(VocabActivity.this));
                h.btnDel.setTextSize(11.5f);
                actions.addView(h.btnDel, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(VocabActivity.this, 28)));

                card.addView(actions, UiKit.matchWrap(VocabActivity.this, 8));
                card.setTag(h);
                convertView = card;
            } else {
                h = (CardHolder) convertView.getTag();
            }

            h.btnSpeak.setOnClickListener(v -> {
                try { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                TtsHelper.speak(VocabActivity.this, item.word);
            });

            h.tvWord.setText(item.word);
            if (!item.phonetic.isEmpty()) {
                h.tvPhonetic.setText(item.phonetic);
                h.tvPhonetic.setVisibility(View.VISIBLE);
            } else {
                h.tvPhonetic.setVisibility(View.GONE);
            }
            h.wordCol.setOnClickListener(v -> TtsHelper.speak(VocabActivity.this, item.word));
            h.wordCol.setOnLongClickListener(v -> {
                MainActivity.copyText(VocabActivity.this, item.word, null);
                showFeedback(false, "📋 已复制「" + item.word + "」", null, null);
                return true;
            });

            applyMeaningRevealState(h.tvMeaning, item, isItemRevealed(item.id));
            h.tvMeaning.setOnClickListener(v -> {
                boolean nextRevealed;
                if (revealAll) {
                    if (hiddenIds.contains(item.id)) {
                        hiddenIds.remove(item.id);
                        nextRevealed = true;
                    } else {
                        hiddenIds.add(item.id);
                        nextRevealed = false;
                    }
                } else {
                    if (revealedIds.contains(item.id)) {
                        revealedIds.remove(item.id);
                        nextRevealed = false;
                    } else {
                        revealedIds.add(item.id);
                        nextRevealed = true;
                    }
                }
                applyMeaningRevealState(h.tvMeaning, item, nextRevealed);
            });

            h.tvDate.setText(VocabStore.formatShortDate(item.createdAt));

            if (item.meaning.isEmpty()) {
                boolean busy = enrichingIds.contains(item.id);
                h.btnAiFill.setVisibility(View.VISIBLE);
                h.btnAiFill.setText(busy ? "补全中..." : "✨ AI补全");
                h.btnAiFill.setEnabled(!busy);
                h.btnAiFill.setOnClickListener(v -> enrichEntryWithAi(item));
            } else {
                h.btnAiFill.setVisibility(View.GONE);
                h.btnAiFill.setOnClickListener(null);
            }

            h.btnMaster.setText(item.mastered ? "↺ 移回待复习" : "✓ 已记熟");
            h.btnMaster.setBackground(UiKit.rounded(VocabActivity.this,
                    item.mastered ? UiKit.bgSubtle(VocabActivity.this) : UiKit.greenSoftBg(VocabActivity.this),
                    18,
                    item.mastered ? UiKit.border(VocabActivity.this) : UiKit.greenSoftStroke(VocabActivity.this)));
            h.btnMaster.setTextColor(Color.parseColor(
                    item.mastered ? UiKit.textBody(VocabActivity.this) : UiKit.greenText(VocabActivity.this)));
            h.btnMaster.setOnClickListener(v -> {
                final boolean prevState = item.mastered;
                item.mastered = !item.mastered;
                VocabStore.save(VocabActivity.this, entries);
                render();
                showFeedback(true,
                        item.mastered ? "✓ 「" + item.word + "」已归档至已记熟" : "↺ 「" + item.word + "」已移回待复习",
                        "撤销", () -> {
                            item.mastered = prevState;
                            VocabStore.save(VocabActivity.this, entries);
                            render();
                        });
            });

            h.btnEdit.setOnClickListener(v -> showEditDialog(item));

            h.btnDel.setOnClickListener(v -> UiKit.showConfirmDialog(
                    VocabActivity.this, "删除生词", "确定删除「" + item.word + "」吗？", "删除", true, () -> {
                        final int oldIdx = entries.indexOf(item);
                        entries.remove(item);
                        VocabStore.save(VocabActivity.this, entries);
                        render();
                        showFeedback(false, "已删除「" + item.word + "」", "撤销", () -> {
                            int insertAt = (oldIdx >= 0 && oldIdx <= entries.size()) ? oldIdx : 0;
                            entries.add(insertAt, item);
                            VocabStore.save(VocabActivity.this, entries);
                            render();
                        });
                    }));

            return convertView;
        }
    }

    private void applyMeaningRevealState(TextView tv, VocabStore.Entry item, boolean revealed) {
        if (revealed) {
            String txt = item.meaning.isEmpty() ? "（暂无释义，点下方「✨ AI补全」或「编辑」）" : item.meaning;
            tv.setText(txt);
            tv.setTextColor(Color.parseColor(item.meaning.isEmpty() ? UiKit.textMuted(this) : UiKit.textMain(this)));
            tv.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            tv.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 8, UiKit.border(this)));
        } else {
            tv.setText(item.meaning.isEmpty() ? "暂无释义" : "点击查看释义");
            tv.setTextColor(Color.parseColor(item.meaning.isEmpty() ? UiKit.textMuted(this) : UiKit.textSub(this)));
            tv.setGravity(Gravity.CENTER);
            tv.setBackground(UiKit.rounded(this, UiKit.bgSubtle(this), 8, UiKit.border(this)));
        }
    }

    private OcrRouter.Route pickVocabExplainRoute(OcrRouter.Config cfg) {
        return OcrRouter.findHealthyGeneralRoute(cfg, null);
    }

    /** 调用已配置的通用大模型为缺少释义的生词一键补全音标与中文词根记忆。 */
    private void enrichEntryWithAi(final VocabStore.Entry item) {
        if (item == null || enrichingIds.contains(item.id)) return;
        final OcrRouter.Config cfg = OcrRouter.loadConfig(this);
        final OcrRouter.Route route = pickVocabExplainRoute(cfg);
        if (route == null) {
            showFeedback(false, "请先在「文字识别设置」中配置至少一个通用模型 API Key", null, null);
            return;
        }
        enrichingIds.add(item.id);
        render();

        AppExecutors.runNetwork(() -> {
            String err = null;
            String[] meta = null;
            try {
                String out = OcrRouter.explainTextStream(
                        item.word,
                        OcrRouter.EXPLAIN_MODE_VOCAB,
                        OcrRouter.EXPLAIN_ROLE_LANGUAGE,
                        route,
                        cfg,
                        activeConnRef,
                        () -> destroyed,
                        null);
                meta = VocabStore.parseWordMetaFromExplain(item.word, out);
                if (meta[0].isEmpty() && meta[1].isEmpty()) {
                    err = "模型未返回有效释义";
                }
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            final String finalErr = err;
            final String[] finalMeta = meta;
            mainHandler.post(() -> {
                enrichingIds.remove(item.id);
                if (destroyed) return;
                if (finalErr != null || finalMeta == null) {
                    render();
                    showFeedback(false, "AI 补全失败：" + (finalErr == null ? "未知错误" : finalErr), null, null);
                    return;
                }
                if (!finalMeta[0].isEmpty()) item.phonetic = finalMeta[0];
                if (!finalMeta[1].isEmpty()) item.meaning = finalMeta[1];
                VocabStore.save(this, entries);
                if (revealAll) hiddenIds.remove(item.id);
                else revealedIds.add(item.id);
                render();
                showFeedback(true, "✨ 已补全「" + item.word + "」的音标与释义", null, null);
            });
        });
    }

    private void showEditDialog(final VocabStore.Entry existing) {
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, existing == null ? "添加生词" : "编辑生词", 15.5f, UiKit.textMain(this), true));

        LinearLayout wordLabelRow = new LinearLayout(this);
        wordLabelRow.setOrientation(LinearLayout.HORIZONTAL);
        wordLabelRow.setGravity(Gravity.CENTER_VERTICAL);
        wordLabelRow.addView(UiKit.text(this, "英文单词 / 短语", 12.5f, UiKit.textBody(this), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnAutoFill = UiKit.pillButton(this, "✨ AI 填充释义",
                UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnAutoFill.setTextSize(11f);
        wordLabelRow.addView(btnAutoFill, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 26)));
        card.addView(wordLabelRow, UiKit.matchWrap(this, 10));

        final EditText etWord = UiKit.input(this, "例如：hypertension / take into account");
        if (existing != null) etWord.setText(existing.word);
        card.addView(etWord, UiKit.matchWrap(this, 4));

        card.addView(UiKit.text(this, "音标（可选）", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etPh = UiKit.input(this, "例如：/ˌhaɪpərˈtenʃn/");
        if (existing != null) etPh.setText(existing.phonetic);
        card.addView(etPh, UiKit.matchWrap(this, 4));

        card.addView(UiKit.text(this, "中文释义 / 词根记忆", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etMeaning = UiKit.multilineInput(this, "例如：n. 高血压（hyper- 过高 + tension 张力）", 3);
        if (existing != null) etMeaning.setText(existing.meaning);
        card.addView(etMeaning, UiKit.matchWrap(this, 4));

        btnAutoFill.setOnClickListener(v -> {
            final String w = VocabStore.normalizeWord(etWord.getText().toString());
            if (w.isEmpty()) {
                Toast.makeText(this, "请先输入英文单词或短语", Toast.LENGTH_SHORT).show();
                return;
            }
            final OcrRouter.Config cfg = OcrRouter.loadConfig(this);
            final OcrRouter.Route route = pickVocabExplainRoute(cfg);
            if (route == null) {
                Toast.makeText(this, "请先在文字识别设置中配置通用模型 API Key", Toast.LENGTH_SHORT).show();
                return;
            }
            btnAutoFill.setEnabled(false);
            btnAutoFill.setText("生成中...");
            AppExecutors.runNetwork(() -> {
                String err = null;
                String[] meta = null;
                try {
                    String out = OcrRouter.explainTextStream(
                            w,
                            OcrRouter.EXPLAIN_MODE_VOCAB,
                            OcrRouter.EXPLAIN_ROLE_LANGUAGE,
                            route,
                            cfg,
                            activeConnRef,
                            () -> destroyed,
                            null);
                    meta = VocabStore.parseWordMetaFromExplain(w, out);
                } catch (Exception e) {
                    err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                }
                final String finalErr = err;
                final String[] finalMeta = meta;
                mainHandler.post(() -> {
                    btnAutoFill.setEnabled(true);
                    btnAutoFill.setText("✨ AI 填充释义");
                    if (destroyed) return;
                    if (finalErr != null || finalMeta == null) {
                        Toast.makeText(this, "AI 填充失败：" + (finalErr == null ? "未知错误" : finalErr), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!finalMeta[0].isEmpty()) etPh.setText(finalMeta[0]);
                    if (!finalMeta[1].isEmpty()) etMeaning.setText(finalMeta[1]);
                });
            });
        });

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
            String w = VocabStore.normalizeWord(etWord.getText().toString());
            if (TextUtils.isEmpty(w)) {
                Toast.makeText(this, "请输入单词或短语", Toast.LENGTH_SHORT).show();
                return;
            }
            String ph = etPh.getText().toString().trim();
            String m = etMeaning.getText().toString().trim();
            boolean isNew;
            if (existing == null) {
                isNew = VocabStore.upsert(this, w, ph, m);
                entries = VocabStore.load(this);
                showArchived = false;
            } else {
                VocabStore.updateById(this, existing.id, w, ph, m);
                entries = VocabStore.load(this);
                isNew = false;
            }
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            render();
            showFeedback(true,
                    (existing == null ? (isNew ? "✓ 已添加生词「" : "✓ 已合并更新「") : "✓ 已保存修改「") + w + "」",
                    null, null);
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

    private void showExportDialog() {
        if (entries.isEmpty()) {
            showFeedback(false, "生词本为空，暂无可导出内容", null, null);
            return;
        }
        String[] options = {
                "导出为 CSV（欧路词典 / 墨墨 / Anki）",
                "导出为 Markdown 笔记表格",
                "复制全部单词为 CSV 到剪贴板",
                "分享 Markdown 文本"
        };
        String[] subs = {
                "保存至 Documents/Shuatidazi/vocab_日期.csv 并支持分享",
                "保存至 Documents/Shuatidazi/vocab_日期.md",
                "直接粘贴至任意表格或词典导入框",
                "通过系统分享发送到笔记软件"
        };
        UiKit.showOptionListDialog(this, "📤 导出生词本（共 " + entries.size() + " 条）", options, subs, idx -> {
            String date = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
            if (idx == 0) {
                exportToFile("vocab_" + date + ".csv", VocabStore.toCsv(entries));
            } else if (idx == 1) {
                exportToFile("vocab_" + date + ".md", VocabStore.toMarkdown(entries));
            } else if (idx == 2) {
                MainActivity.copyText(this, VocabStore.toCsv(entries), null);
                showFeedback(true, "✅ 已复制 CSV 内容（" + entries.size() + " 条）", null, null);
            } else if (idx == 3) {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT, VocabStore.toMarkdown(entries));
                startActivity(Intent.createChooser(share, "分享生词速记本"));
            }
        });
    }

    private void exportToFile(String fileName, String content) {
        if (!PermissionHelper.isStorageGranted(this)) {
            MainActivity.copyText(this, content, null);
            showFeedback(false, "未授予存储权限，已直接复制到剪贴板", null, null);
            return;
        }
        try {
            File docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
            File dir = new File(docs, "Shuatidazi");
            if (!dir.exists()) dir.mkdirs();
            File target = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(target)) {
                // UTF-8 BOM for CSV Excel/Eudic compatibility
                if (fileName.endsWith(".csv")) {
                    fos.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
                }
                fos.write(content.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            MainActivity.copyText(this, content, null);
            showFeedback(true, "✅ 已导出至 Documents/Shuatidazi/" + fileName + "（同时已复制）", null, null);
        } catch (Throwable t) {
            MainActivity.copyText(this, content, null);
            showFeedback(false, "导出失败，已复制到剪贴板：" + t.getMessage(), null, null);
        }
    }
}

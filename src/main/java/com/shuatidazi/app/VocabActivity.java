package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 极简「生词速记本」界面：
 * 左侧英文 + 原生发音朗读按钮，右侧中文释义默认灰条/磨砂遮挡（点击显隐自测，左滑或点击记熟归档），
 * 支持一键导出 CSV / 纯词表 TXT / Markdown 供欧路词典、墨墨背单词、Anki 导入。
 */
public class VocabActivity extends Activity {
    private List<VocabStore.VocabItem> allItems = new ArrayList<>();
    private final Set<Long> revealedIds = new HashSet<>();
    private boolean showArchived = false;
    private boolean globalOccluded = true;

    private Button btnTabActive, btnTabArchived, btnToggleMask;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnExport = UiKit.pillButton(this, "📤 导出", UiKit.bgPill(this), UiKit.textMain(this), UiKit.border(this));
        btnExport.setOnClickListener(v -> showExportDialog());

        Button btnAdd = UiKit.pillButton(this, "+ 记词", UiKit.blue(this), "#FFFFFF", null);
        btnAdd.setOnClickListener(v -> showEditVocabDialog(null));

        root.addView(UiKit.topBar(this, "📖 生词速记本", btnExport, btnAdd));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, UiKit.dp(this, 12), pad, UiKit.dp(this, 24));

        // 顶部筛选 + 遮挡自测开关栏
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);

        btnTabActive = UiKit.pillButton(this, "待背 (0)", UiKit.blue(this), "#FFFFFF", null);
        btnTabActive.setOnClickListener(v -> {
            showArchived = false;
            render();
        });
        LinearLayout.LayoutParams t1Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        t1Lp.rightMargin = dp(8);
        filterRow.addView(btnTabActive, t1Lp);

        btnTabArchived = UiKit.secondaryPill(this, "已熟 (0)");
        btnTabArchived.setOnClickListener(v -> {
            showArchived = true;
            render();
        });
        filterRow.addView(btnTabArchived, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));

        filterRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        btnToggleMask = UiKit.pillButton(this, "🙈 遮挡自测", UiKit.blueBg(this), UiKit.blueText(this), UiKit.blueStroke(this));
        btnToggleMask.setOnClickListener(v -> {
            globalOccluded = !globalOccluded;
            revealedIds.clear();
            render();
        });
        filterRow.addView(btnToggleMask, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));

        body.addView(filterRow);

        TextView tvHint = UiKit.text(this,
                "🔊 点喇叭发音 · 点右侧遮挡条显隐释义自测 · 左滑词卡快速归档记熟（识别页查词可一键加入）",
                11.5f, UiKit.textSub(this), false);
        body.addView(tvHint, UiKit.matchWrap(this, 8));

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer, UiKit.matchWrap(this, 10));

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body, 720);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        MainActivity.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reloadAndRender();
    }

    @Override
    protected void onPause() {
        super.onPause();
        TtsHelper.stop();
    }

    private void reloadAndRender() {
        allItems = new ArrayList<>(VocabStore.load(this));
        render();
    }

    private void render() {
        int activeCnt = 0;
        int archCnt = 0;
        List<VocabStore.VocabItem> visible = new ArrayList<>();
        for (VocabStore.VocabItem it : allItems) {
            if (it.archived) archCnt++;
            else activeCnt++;
            if (it.archived == showArchived) {
                visible.add(it);
            }
        }

        btnTabActive.setText("待背 (" + activeCnt + ")");
        btnTabActive.setBackground(UiKit.rounded(this,
                !showArchived ? UiKit.blue(this) : UiKit.bgPill(this), 18,
                !showArchived ? null : UiKit.border(this)));
        btnTabActive.setTextColor(Color.parseColor(!showArchived ? "#FFFFFF" : UiKit.textMain(this)));

        btnTabArchived.setText("已熟 (" + archCnt + ")");
        btnTabArchived.setBackground(UiKit.rounded(this,
                showArchived ? UiKit.blue(this) : UiKit.bgPill(this), 18,
                showArchived ? null : UiKit.border(this)));
        btnTabArchived.setTextColor(Color.parseColor(showArchived ? "#FFFFFF" : UiKit.textMain(this)));

        btnToggleMask.setText(globalOccluded ? "🙈 遮挡自测中" : "👁 全部显露");
        btnToggleMask.setBackground(UiKit.rounded(this,
                globalOccluded ? UiKit.blueBg(this) : UiKit.bgPill(this), 18,
                globalOccluded ? UiKit.blueStroke(this) : UiKit.border(this)));
        btnToggleMask.setTextColor(Color.parseColor(globalOccluded ? UiKit.blueText(this) : UiKit.textSub(this)));

        listContainer.removeAllViews();
        if (visible.isEmpty()) {
            String msg = showArchived
                    ? "还没有归档的熟词，在待背列表左滑或点「✓」即可归档"
                    : "生词本还是空的\n在识别英文题目点「词汇/词根」后点「+生词本」，或点右上角「+ 记词」添加";
            TextView empty = UiKit.text(this, msg, 13.5f, UiKit.textSub(this), false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(3), 1.15f);
            empty.setPadding(dp(16), dp(48), dp(16), dp(48));
            listContainer.addView(empty);
            return;
        }

        for (final VocabStore.VocabItem item : visible) {
            listContainer.addView(buildVocabCard(item));
        }
    }

    private View buildVocabCard(final VocabStore.VocabItem item) {
        final LinearLayout card = UiKit.card(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(11), dp(10), dp(11));

        // 左侧：朗读按钮 + 英文单词 + 音标（点击发音，长按或点铅笔编辑）
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        LinearLayout wordRow = new LinearLayout(this);
        wordRow.setOrientation(LinearLayout.HORIZONTAL);
        wordRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView btnSpeak = UiKit.text(this, "🔊", 14f, UiKit.blueText(this), false);
        btnSpeak.setGravity(Gravity.CENTER);
        btnSpeak.setBackground(UiKit.rounded(this, UiKit.blueBg(this), 8, null));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        spLp.rightMargin = dp(8);
        btnSpeak.setOnClickListener(v -> TtsHelper.speak(this, item.word));
        wordRow.addView(btnSpeak, spLp);

        TextView tvWord = UiKit.text(this, item.word, 16f, UiKit.textMain(this), true);
        tvWord.setOnClickListener(v -> TtsHelper.speak(this, item.word));
        wordRow.addView(tvWord, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        left.addView(wordRow);

        if (item.phonetic != null && !item.phonetic.isEmpty()) {
            TextView tvPh = UiKit.text(this, item.phonetic, 12f, UiKit.textSub(this), false);
            tvPh.setTypeface(Typeface.MONOSPACE);
            tvPh.setPadding(dp(36), dp(2), 0, 0);
            left.addView(tvPh);
        }

        left.setOnLongClickListener(v -> {
            showEditVocabDialog(item);
            return true;
        });

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.92f);
        leftLp.rightMargin = dp(10);
        card.addView(left, leftLp);

        // 右侧：释义区（默认毛玻璃/灰条遮挡，点击切换显隐自测）
        final FrameLayout meaningFrame = new FrameLayout(this);
        final boolean isOccluded = globalOccluded && !revealedIds.contains(item.id);

        final TextView tvMeaning = UiKit.text(this, item.meaning, 13f, UiKit.textMain(this), false);
        tvMeaning.setLineSpacing(dp(2), 1.15f);
        tvMeaning.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvMeaning.setBackground(UiKit.rounded(this, UiKit.bgSubtle(this), 10, UiKit.border(this)));
        tvMeaning.setVisibility(isOccluded ? View.INVISIBLE : View.VISIBLE);
        meaningFrame.addView(tvMeaning, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView maskOverlay = new TextView(this);
        maskOverlay.setText("▒▒ 点击显隐自测 ▒▒");
        maskOverlay.setTextSize(12f);
        maskOverlay.setTypeface(null, Typeface.BOLD);
        maskOverlay.setGravity(Gravity.CENTER);
        maskOverlay.setTextColor(Color.parseColor(UiKit.textSub(this)));
        GradientDrawable maskBg = new GradientDrawable();
        maskBg.setColor(Color.parseColor(UiKit.isDark(this) ? "#334155" : "#E2E8F0"));
        maskBg.setCornerRadius(dp(10));
        maskOverlay.setBackground(maskBg);
        maskOverlay.setMinimumHeight(dp(40));
        maskOverlay.setVisibility(isOccluded ? View.VISIBLE : View.GONE);
        meaningFrame.addView(maskOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        meaningFrame.setOnClickListener(v -> {
            if (!globalOccluded) {
                showEditVocabDialog(item);
                return;
            }
            if (revealedIds.contains(item.id)) {
                revealedIds.remove(item.id);
                tvMeaning.setVisibility(View.INVISIBLE);
                maskOverlay.setVisibility(View.VISIBLE);
            } else {
                revealedIds.add(item.id);
                tvMeaning.setVisibility(View.VISIBLE);
                maskOverlay.setVisibility(View.GONE);
            }
        });
        meaningFrame.setOnLongClickListener(v -> {
            showEditVocabDialog(item);
            return true;
        });

        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f);
        rightLp.rightMargin = dp(6);
        card.addView(meaningFrame, rightLp);

        // 右侧快捷动作列：归档/恢复 + 编辑/删除
        LinearLayout actCol = new LinearLayout(this);
        actCol.setOrientation(LinearLayout.VERTICAL);
        actCol.setGravity(Gravity.CENTER);

        TextView btnArch = UiKit.text(this, item.archived ? "↩" : "✓", 14f,
                item.archived ? UiKit.blueText(this) : UiKit.green(this), true);
        btnArch.setGravity(Gravity.CENTER);
        btnArch.setBackground(UiKit.rounded(this,
                item.archived ? UiKit.blueBg(this) : UiKit.greenBg(this), 8, null));
        btnArch.setOnClickListener(v -> toggleArchiveItem(item));
        actCol.addView(btnArch, new LinearLayout.LayoutParams(dp(28), dp(28)));

        TextView btnMore = UiKit.text(this, item.archived ? "🗑" : "✎", 12.5f,
                item.archived ? UiKit.redText(this) : UiKit.textSub(this), false);
        btnMore.setGravity(Gravity.CENTER);
        btnMore.setPadding(0, dp(4), 0, 0);
        btnMore.setOnClickListener(v -> {
            if (item.archived) {
                allItems.remove(item);
                VocabStore.save(this, allItems);
                render();
            } else {
                showEditVocabDialog(item);
            }
        });
        actCol.addView(btnMore, new LinearLayout.LayoutParams(dp(28), dp(26)));

        card.addView(actCol);

        // 支持左滑快速归档手势
        attachLeftSwipeArchive(card, item);

        LinearLayout.LayoutParams cardLp = UiKit.matchWrap(this, 0);
        cardLp.bottomMargin = dp(8);
        card.setLayoutParams(cardLp);
        return card;
    }

    private void attachLeftSwipeArchive(final View card, final VocabStore.VocabItem item) {
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        final int triggerDx = dp(72);
        card.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private boolean swiping;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        swiping = false;
                        return false;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downX;
                        float dy = e.getRawY() - downY;
                        if (!swiping && dx < -touchSlop && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                            swiping = true;
                            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        if (swiping) {
                            v.setTranslationX(Math.min(0f, dx));
                            v.setAlpha(Math.max(0.35f, 1f - Math.abs(dx) / (triggerDx * 2.2f)));
                            return true;
                        }
                        return false;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (swiping) {
                            float dx = e.getRawX() - downX;
                            if (e.getActionMasked() == MotionEvent.ACTION_UP && dx <= -triggerDx) {
                                toggleArchiveItem(item);
                            } else {
                                v.animate().translationX(0f).alpha(1f).setDuration(150).start();
                            }
                            swiping = false;
                            return true;
                        }
                        return false;
                    default:
                        return false;
                }
            }
        });
    }

    private void toggleArchiveItem(VocabStore.VocabItem item) {
        item.archived = !item.archived;
        VocabStore.save(this, allItems);
        Toast.makeText(this, item.archived ? "✅ 已记熟并归档：" + item.word : "↩ 已移回待背列表", Toast.LENGTH_SHORT).show();
        render();
    }

    private void showEditVocabDialog(final VocabStore.VocabItem existing) {
        LinearLayout card = UiKit.dialogCard(this, 320);
        card.addView(UiKit.text(this, existing == null ? "添加生词" : "编辑生词", 15.5f, UiKit.textMain(this), true));

        card.addView(UiKit.text(this, "英文单词 / 短语", 12.5f, UiKit.textSub(this), true), UiKit.matchWrap(this, 12));
        final EditText etWord = UiKit.input(this, "如 cardiovascular");
        if (existing != null) etWord.setText(existing.word);
        card.addView(etWord, UiKit.matchWrap(this, 4));

        card.addView(UiKit.text(this, "音标（可选）", 12.5f, UiKit.textSub(this), true), UiKit.matchWrap(this, 10));
        final EditText etPh = UiKit.input(this, "如 /ˌkɑːrdiəʊˈvæskjələr/");
        if (existing != null) etPh.setText(existing.phonetic);
        card.addView(etPh, UiKit.matchWrap(this, 4));

        card.addView(UiKit.text(this, "核心释义 & 词根助记", 12.5f, UiKit.textSub(this), true), UiKit.matchWrap(this, 10));
        final EditText etMean = UiKit.multilineInput(this, "如 adj. 心血管的（cardio心 + vascular血管）", 3);
        if (existing != null) etMean.setText(existing.meaning);
        card.addView(etMean, UiKit.matchWrap(this, 4));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        final Dialog[] dlgRef = new Dialog[1];

        if (existing != null) {
            Button btnDel = UiKit.pillButton(this, "删除", UiKit.redBg(this), UiKit.redText(this), UiKit.redStroke(this));
            btnDel.setOnClickListener(v -> {
                allItems.remove(existing);
                VocabStore.save(this, allItems);
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                render();
            });
            actions.addView(btnDel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        }

        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        Button btnCancel = UiKit.secondaryPill(this, "取消");
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        cLp.rightMargin = dp(8);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.blue(this), "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String w = etWord.getText().toString().trim();
            String p = etPh.getText().toString().trim();
            String m = etMean.getText().toString().trim();
            if (w.isEmpty()) {
                Toast.makeText(this, "英文单词不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            if (m.isEmpty()) m = "（待补充释义）";
            if (existing == null) {
                VocabStore.addOrUpdate(this, w, p, m);
                allItems = new ArrayList<>(VocabStore.load(this));
            } else {
                existing.word = w;
                existing.phonetic = p;
                existing.meaning = m;
                VocabStore.save(this, allItems);
            }
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            render();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        card.addView(actions, UiKit.matchWrap(this, 16));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.28f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showExportDialog() {
        if (allItems.isEmpty()) {
            Toast.makeText(this, "生词本暂无词汇可导出", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout card = UiKit.dialogCard(this, 310);
        card.addView(UiKit.text(this, "导出生词速记本", 15.5f, UiKit.textMain(this), true));
        card.addView(UiKit.text(this, "选择导出格式，自动写入本地目录并可一键分享到背单词软件", 12f, UiKit.textSub(this), false),
                UiKit.matchWrap(this, 3));

        final Dialog[] dlgRef = new Dialog[1];
        String[] labels = {
                "📄 标准 CSV 表格（欧路词典 / Anki / Excel）",
                "📝 纯单词列表 TXT（墨墨背单词 / 不背单词）",
                "📑 Markdown 背诵讲义（Obsidian / 笔记软件）"
        };
        for (int i = 0; i < labels.length; i++) {
            final int fmt = i;
            Button b = UiKit.pillButton(this, labels[i], UiKit.bgSubtle(this), UiKit.textMain(this), UiKit.border(this));
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setOnClickListener(v -> {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                performExport(fmt);
            });
            LinearLayout.LayoutParams lp = UiKit.matchWrap(this, i == 0 ? 12 : 8);
            lp.height = dp(40);
            card.addView(b, lp);
        }

        Button btnClose = UiKit.secondaryPill(this, "取消");
        btnClose.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        clp.gravity = Gravity.END;
        clp.topMargin = dp(12);
        card.addView(btnClose, clp);

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.28f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void performExport(int format) {
        VocabStore.ExportResult res = VocabStore.export(this, format);
        MainActivity.copyText(this, res.content, null);
        String msg = (res.savedFile != null && PermissionHelper.isStorageGranted(this))
                ? ("✅ 已导出到 " + res.displayPath + " 并复制到剪贴板")
                : "✅ 已复制到剪贴板，可分享保存到任意应用";
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();

        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, res.content);
        startActivity(Intent.createChooser(share, "分享导出的生词列表"));
    }

    private int dp(int v) {
        return UiKit.dp(this, v);
    }
}

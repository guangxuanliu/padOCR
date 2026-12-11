package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 极简生词速记本：
 * - 左侧英文 + 原生 TTS 朗读，右侧中文释义默认灰条遮挡，点击显隐自测；
 * - 支持「待复习 / 已归档」切换、关键词检索、手动增改删；
 * - 支持一键导出标准 CSV / Markdown（可导入欧路词典、墨墨背单词、Anki 或笔记软件）。
 */
public class VocabActivity extends Activity {
    private List<VocabStore.Entry> entries = new ArrayList<>();
    private final Set<Long> revealedIds = new HashSet<>();
    private boolean showArchived = false;
    private boolean revealAll = false;
    private String searchQuery = "";

    private Button btnTabLearning, btnTabArchived, btnRevealToggle;
    private LinearLayout listContainer;
    private TextView tvCountSummary;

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

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, UiKit.dp(this, 24));

        // 顶部筛选与自测控制条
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
            if (!revealAll) revealedIds.clear();
            render();
        });
        ctrlRow.addView(btnRevealToggle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        body.addView(ctrlRow, UiKit.matchWrap(this, 0));

        // 搜索框
        EditText etSearch = UiKit.input(this, "搜索英文单词或中文释义...");
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = (s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT));
                render();
            }
        });
        body.addView(etSearch, UiKit.matchWrap(this, 10));

        tvCountSummary = UiKit.text(this, "", 12f, UiKit.textSub(this), false);
        body.addView(tvCountSummary, UiKit.matchWrap(this, 8));

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer, UiKit.matchWrap(this, 8));

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        MainActivity.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        entries = VocabStore.load(this);
        render();
    }

    @Override
    protected void onDestroy() {
        TtsHelper.stop();
        super.onDestroy();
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

        List<VocabStore.Entry> filtered = new ArrayList<>();
        for (VocabStore.Entry e : entries) {
            if (e.mastered != showArchived) continue;
            if (!searchQuery.isEmpty()) {
                boolean hit = e.word.toLowerCase(Locale.ROOT).contains(searchQuery)
                        || e.meaning.toLowerCase(Locale.ROOT).contains(searchQuery);
                if (!hit) continue;
            }
            filtered.add(e);
        }

        tvCountSummary.setText(showArchived
                ? "已归档 " + filtered.size() + " 条 · 点击释义区可显隐自测"
                : "待复习 " + filtered.size() + " 条 · 点击右侧灰条核对中文释义，点 🔊 发音");

        listContainer.removeAllViews();
        if (filtered.isEmpty()) {
            TextView empty = UiKit.text(this,
                    showArchived
                            ? "暂无已归档词汇"
                            : "暂无生词\n可在识别核对浮窗中查词后点击「+ 生词本」，或点右上角「+ 添加」",
                    13.5f, UiKit.textSub(this), false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(UiKit.dp(this, 4), 1.1f);
            empty.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 44), UiKit.dp(this, 16), UiKit.dp(this, 44));
            listContainer.addView(empty);
            return;
        }

        for (final VocabStore.Entry item : filtered) {
            LinearLayout card = UiKit.card(this);
            card.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));

            // 上行：左侧单词 + 音标 + 朗读，右侧遮挡/显隐释义区
            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            TextView btnSpeak = UiKit.text(this, "🔊", 16f, UiKit.blueText(this), false);
            btnSpeak.setGravity(Gravity.CENTER);
            btnSpeak.setBackground(UiKit.rounded(this, UiKit.blueSoftBg(this), 10, UiKit.blueSoftStroke(this)));
            btnSpeak.setOnClickListener(v -> TtsHelper.speak(this, item.word));
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(UiKit.dp(this, 36), UiKit.dp(this, 36));
            spLp.rightMargin = UiKit.dp(this, 10);
            top.addView(btnSpeak, spLp);

            LinearLayout wordCol = new LinearLayout(this);
            wordCol.setOrientation(LinearLayout.VERTICAL);
            wordCol.addView(UiKit.text(this, item.word, 16f, UiKit.textMain(this), true));
            if (!item.phonetic.isEmpty()) {
                wordCol.addView(UiKit.text(this, item.phonetic, 12f, UiKit.textSub(this), false),
                        UiKit.matchWrap(this, 1));
            }
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f);
            wLp.rightMargin = UiKit.dp(this, 10);
            top.addView(wordCol, wLp);

            // 右侧中文释义（默认遮挡自测，点击显隐）
            final boolean isRevealed = revealAll || revealedIds.contains(item.id);
            final TextView tvMeaning = new TextView(this);
            tvMeaning.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
            tvMeaning.setTextSize(13f);
            tvMeaning.setLineSpacing(UiKit.dp(this, 2), 1.12f);
            applyMeaningRevealState(tvMeaning, item, isRevealed);
            tvMeaning.setOnClickListener(v -> {
                boolean nowRevealed;
                if (revealedIds.contains(item.id)) {
                    revealedIds.remove(item.id);
                    nowRevealed = false;
                } else {
                    revealedIds.add(item.id);
                    nowRevealed = true;
                }
                applyMeaningRevealState(tvMeaning, item, nowRevealed);
            });
            top.addView(tvMeaning, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f));
            card.addView(top);

            // 下行操作栏：已记熟/放回待复习 · 编辑 · 删除
            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

            Button btnMaster = UiKit.pillButton(
                    this,
                    item.mastered ? "↺ 移回待复习" : "✓ 已记熟",
                    item.mastered ? UiKit.bgSubtle(this) : UiKit.greenSoftBg(this),
                    item.mastered ? UiKit.textBody(this) : UiKit.greenText(this),
                    item.mastered ? UiKit.border(this) : UiKit.greenSoftStroke(this));
            btnMaster.setTextSize(11.5f);
            btnMaster.setOnClickListener(v -> {
                item.mastered = !item.mastered;
                VocabStore.save(this, entries);
                render();
            });
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28));
            mLp.rightMargin = UiKit.dp(this, 6);
            actions.addView(btnMaster, mLp);

            Button btnEdit = UiKit.pillButton(this, "编辑", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
            btnEdit.setTextSize(11.5f);
            btnEdit.setOnClickListener(v -> showEditDialog(item));
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28));
            eLp.rightMargin = UiKit.dp(this, 6);
            actions.addView(btnEdit, eLp);

            Button btnDel = UiKit.pillButton(this, "删", UiKit.redSoftBg(this), UiKit.redText(this), UiKit.redSoftStroke(this));
            btnDel.setTextSize(11.5f);
            btnDel.setOnClickListener(v -> UiKit.showConfirmDialog(
                    this, "删除生词", "确定删除「" + item.word + "」吗？", "删除", true, () -> {
                        entries.remove(item);
                        VocabStore.save(this, entries);
                        render();
                    }));
            actions.addView(btnDel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 28)));

            card.addView(actions, UiKit.matchWrap(this, 8));

            LinearLayout.LayoutParams lp = UiKit.matchWrap(this, 0);
            lp.bottomMargin = UiKit.dp(this, 8);
            listContainer.addView(card, lp);
        }
    }

    private void applyMeaningRevealState(TextView tv, VocabStore.Entry item, boolean revealed) {
        if (revealed) {
            String txt = item.meaning.isEmpty() ? "（暂无释义，点下方编辑补充）" : item.meaning;
            tv.setText(txt);
            tv.setTextColor(Color.parseColor(item.meaning.isEmpty() ? UiKit.textMuted(this) : UiKit.textMain(this)));
            tv.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            tv.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 8, UiKit.border(this)));
        } else {
            tv.setText("点击查看释义");
            tv.setTextColor(Color.parseColor(UiKit.textSub(this)));
            tv.setGravity(Gravity.CENTER);
            tv.setBackground(UiKit.rounded(this, UiKit.bgSubtle(this), 8, UiKit.border(this)));
        }
    }

    private void showEditDialog(final VocabStore.Entry existing) {
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, existing == null ? "添加生词" : "编辑生词", 15.5f, UiKit.textMain(this), true));

        card.addView(UiKit.text(this, "英文单词 / 短语", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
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
            String w = etWord.getText().toString().trim();
            if (TextUtils.isEmpty(w)) {
                Toast.makeText(this, "请输入单词或短语", Toast.LENGTH_SHORT).show();
                return;
            }
            String ph = etPh.getText().toString().trim();
            String m = etMeaning.getText().toString().trim();
            if (existing == null) {
                VocabStore.upsert(this, w, ph, m);
                entries = VocabStore.load(this);
            } else {
                existing.word = w;
                existing.phonetic = ph;
                existing.meaning = m;
                VocabStore.save(this, entries);
            }
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            render();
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
            Toast.makeText(this, "生词本为空，暂无可导出内容", Toast.LENGTH_SHORT).show();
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
                MainActivity.copyText(this, VocabStore.toCsv(entries), "✅ 已复制 CSV 内容（" + entries.size() + " 条）");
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
            MainActivity.copyText(this, content, "未授予本地存储权限，已直接复制到剪贴板");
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
            Toast.makeText(this, "✅ 已导出至 Documents/Shuatidazi/" + fileName + "（同时已复制）", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            MainActivity.copyText(this, content, "导出文件失败，已复制到剪贴板：" + t.getMessage());
        }
    }
}

package com.shuatidazi.app.verify;

import android.content.Context;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.AiTargetStore;
import com.shuatidazi.app.OcrHistoryStore;
import com.shuatidazi.app.OcrRouter;
import com.shuatidazi.app.PhraseDockManager;
import com.shuatidazi.app.PhraseStore;
import com.shuatidazi.app.TtsHelper;
import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.VocabStore;
import com.shuatidazi.app.core.UiUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 核对浮窗通用弹出浮层内容渲染器（最近识别历史 / AI 角色选择 / 快捷跳转 AI / 生词快编 / 常用语拼接）。
 */
final class VerifyPopupHelper {
    static final class PopupSlots {
        final LinearLayout header;
        final LinearLayout body;
        final LinearLayout footer;

        PopupSlots(LinearLayout header, LinearLayout body, LinearLayout footer) {
            this.header = header;
            this.body = body;
            this.footer = footer;
        }

        void clear() {
            header.removeAllViews();
            body.removeAllViews();
            footer.removeAllViews();
            footer.setVisibility(View.VISIBLE);
        }
    }

    private VerifyPopupHelper() {}

    static void populateHistory(
            Context ctx,
            PopupSlots slots,
            Runnable onHide,
            Consumer<String> onSelectText,
            Runnable onCleared) {

        slots.clear();
        List<OcrHistoryStore.Entry> list = OcrHistoryStore.getAll();

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(ctx, "🕘 最近识别历史（最多 10 条）", 13f, UiKit.textMain(ctx), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!list.isEmpty()) {
            TextView btnClr = UiKit.text(ctx, "清空", 12f, UiKit.redText(ctx), true);
            btnClr.setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4));
            btnClr.setOnClickListener(cv -> {
                OcrHistoryStore.clear();
                PhraseDockManager.refreshHistoryShortcut();
                if (onCleared != null) onCleared.run();
                onHide.run();
            });
            head.addView(btnClr);
        }
        head.addView(makeCloseX(ctx, onHide));
        slots.header.addView(head, UiKit.matchWrap(ctx, 0));

        if (list.isEmpty()) {
            TextView empty = UiKit.text(ctx, "暂无识别历史", 12.5f, UiKit.textSub(ctx), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, UiUtils.dp(ctx, 18), 0, UiUtils.dp(ctx, 14));
            slots.body.addView(empty);
        } else {
            for (int i = 0; i < list.size(); i++) {
                final OcrHistoryStore.Entry item = list.get(i);
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 7), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 7));
                row.setBackground(UiKit.rounded(ctx, UiKit.bgSurface(ctx), 9, UiKit.border(ctx)));

                LinearLayout meta = new LinearLayout(ctx);
                meta.setOrientation(LinearLayout.HORIZONTAL);
                meta.addView(UiKit.text(ctx, item.modelShortLabel, 11f, UiKit.blueText(ctx), true),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                meta.addView(UiKit.text(ctx, OcrHistoryStore.formatTimeAgo(item.timestampMs) + " · " + item.text.length() + "字",
                        10.5f, UiKit.textMuted(ctx), false));
                row.addView(meta);

                TextView preview = UiKit.text(ctx, item.text.replace("\n", " "), 12.5f, UiKit.textMain(ctx), false);
                preview.setMaxLines(2);
                preview.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(preview, UiKit.matchWrap(ctx, 3));

                row.setOnClickListener(rv -> {
                    onSelectText.accept(item.text);
                    UiUtils.copyText(ctx, item.text, "已加载历史记录并复制");
                    onHide.run();
                });
                slots.body.addView(row, UiKit.matchWrap(ctx, i == 0 ? 6 : 6));
            }
        }
        slots.footer.addView(makeBackFooter(ctx, onHide), UiKit.matchWrap(ctx, 8));
    }

    static void populateRolePicker(
            Context ctx,
            PopupSlots slots,
            int currentRole,
            Runnable onHide,
            java.util.function.IntConsumer onRoleSelected,
            Runnable onOpenPromptManager) {

        slots.clear();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(ctx, "🎭 选择「译/释」AI 角色", 13.5f, UiKit.textMain(ctx), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (onOpenPromptManager != null) {
            TextView tvManage = UiKit.text(ctx, "管理提示词 ›", 12f, UiKit.blueText(ctx), true);
            tvManage.setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 4));
            tvManage.setOnClickListener(v -> {
                onHide.run();
                onOpenPromptManager.run();
            });
            head.addView(tvManage);
        }
        head.addView(makeCloseX(ctx, onHide));
        slots.header.addView(head, UiKit.matchWrap(ctx, 0));

        List<com.shuatidazi.app.PromptStore.ExplainRoleItem> roles =
                com.shuatidazi.app.PromptStore.loadExplainRoles(ctx);
        for (int i = 0; i < roles.size(); i++) {
            final int rIdx = i;
            com.shuatidazi.app.PromptStore.ExplainRoleItem roleItem = roles.get(i);
            boolean sel = (rIdx == currentRole);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 8));
            row.setBackground(UiKit.rounded(ctx,
                    sel ? UiKit.greenSoftBg(ctx) : UiKit.bgSurface(ctx),
                    9,
                    sel ? UiKit.greenSoftStroke(ctx) : UiKit.border(ctx)));

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(UiKit.text(ctx, roleItem.name, 13.5f,
                    sel ? UiKit.greenText(ctx) : UiKit.textMain(ctx), true));
            if (!roleItem.desc.isEmpty()) {
                col.addView(UiKit.text(ctx, roleItem.desc, 11f, UiKit.textSub(ctx), false),
                        UiKit.matchWrap(ctx, 1));
            }
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (sel) row.addView(UiKit.text(ctx, "✓", 14f, UiKit.greenText(ctx), true));

            row.setOnClickListener(rv -> {
                onHide.run();
                onRoleSelected.accept(rIdx);
            });
            slots.body.addView(row, UiKit.matchWrap(ctx, 6));
        }
        slots.footer.addView(makeBackFooter(ctx, onHide), UiKit.matchWrap(ctx, 8));
    }

    static void populateFooterMore(
            Context ctx,
            PopupSlots slots,
            Runnable onHide,
            Runnable onShare,
            Runnable onCopyFull) {
        slots.clear();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(ctx, "更多操作", 13.5f, UiKit.textMain(ctx), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(makeCloseX(ctx, onHide));
        slots.header.addView(head, UiKit.matchWrap(ctx, 0));

        addSheetActionRow(ctx, slots.body, "↗ 系统分享文本",
                UiKit.bgSurface(ctx), UiKit.textMain(ctx), UiKit.border(ctx),
                () -> {
                    onHide.run();
                    if (onShare != null) onShare.run();
                });

        addSheetActionRow(ctx, slots.body, "⧉ 复制全文并关闭",
                UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx),
                () -> {
                    onHide.run();
                    if (onCopyFull != null) onCopyFull.run();
                });

        slots.footer.addView(makeBackFooter(ctx, onHide), UiKit.matchWrap(ctx, 8));
    }

    static void populateAiTargetPicker(
            Context ctx,
            PopupSlots slots,
            AiTargetStore.Target cur,
            Runnable onHide,
            Consumer<AiTargetStore.Target> onTargetPicked,
            Runnable onOpenMore) {

        slots.clear();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(ctx, "🚀 切换快捷跳转 AI", 13f, UiKit.textMain(ctx), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (onOpenMore != null) {
            TextView tvMore = UiKit.text(ctx, "更多应用/网址 ›", 12f, UiKit.blueText(ctx), true);
            tvMore.setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 4));
            tvMore.setOnClickListener(v -> {
                onHide.run();
                onOpenMore.run();
            });
            head.addView(tvMore);
        }
        head.addView(makeCloseX(ctx, onHide));
        slots.header.addView(head, UiKit.matchWrap(ctx, 0));

        List<AiTargetStore.Target> list = AiTargetStore.getSelectableTargets(ctx);

        for (int i = 0; i < list.size(); i++) {
            final AiTargetStore.Target t = list.get(i);
            boolean sel = AiTargetStore.sameTarget(t, cur);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 8));
            row.setBackground(UiKit.rounded(ctx,
                    sel ? UiKit.blueSoftBg(ctx) : UiKit.bgSurface(ctx),
                    9,
                    sel ? UiKit.blueSoftStroke(ctx) : UiKit.border(ctx)));

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(UiKit.text(ctx, t.label, 13.5f, sel ? UiKit.blueText(ctx) : UiKit.textMain(ctx), true));
            col.addView(UiKit.text(ctx, AiTargetStore.describe(t), 11f, UiKit.textSub(ctx), false), UiKit.matchWrap(ctx, 1));
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (sel) row.addView(UiKit.text(ctx, "当前", 11f, UiKit.blueText(ctx), true));

            row.setOnClickListener(rv -> {
                onHide.run();
                onTargetPicked.accept(t);
            });
            slots.body.addView(row, UiKit.matchWrap(ctx, 6));
        }
        slots.footer.addView(makeBackFooter(ctx, onHide), UiKit.matchWrap(ctx, 8));
    }

    interface VocabEditorCallbacks {
        void attachFocusGuard(EditText et);
        void openVocabBook();
        void onRemoved(VocabStore.Entry removed);
        void onSaved(boolean wasExisting, String word, String meaning);
    }

    static void populateVocabQuickEditor(
            Context ctx,
            PopupSlots slots,
            String prefillRaw,
            String lastExplainSource,
            String lastExplainResult,
            Runnable onHide,
            VocabEditorCallbacks cb) {

        slots.clear();

        String norm = VocabStore.normalizeWord(prefillRaw);
        if (norm.length() > 80) norm = "";
        final VocabStore.Entry existing = norm.isEmpty() ? null : VocabStore.findByWord(ctx, norm);
        String explainForWord = (!norm.isEmpty() && norm.equalsIgnoreCase(VocabStore.normalizeWord(lastExplainSource)))
                ? lastExplainResult : "";
        String[] parsedMeta = VocabStore.parseWordMetaFromExplain(norm, explainForWord);

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(ctx,
                existing != null ? "📖 已在生词本中（可直接编辑）" : "📖 添加到生词本",
                13.5f, UiKit.textMain(ctx), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView tvOpenBook = UiKit.text(ctx, "打开词本 ›", 12f, UiKit.blueText(ctx), true);
        tvOpenBook.setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 4));
        tvOpenBook.setOnClickListener(v -> {
            onHide.run();
            cb.openVocabBook();
        });
        head.addView(tvOpenBook);
        head.addView(makeCloseX(ctx, onHide));
        slots.header.addView(head, UiKit.matchWrap(ctx, 0));

        slots.body.addView(UiKit.text(ctx, "单词 / 短语", 11.5f, UiKit.textSub(ctx), true), UiKit.matchWrap(ctx, 6));
        final EditText etW = UiKit.input(ctx, "输入英文单词或短语");
        etW.setText(existing != null ? existing.word : norm);
        cb.attachFocusGuard(etW);
        slots.body.addView(etW, UiKit.matchWrap(ctx, 4));

        slots.body.addView(UiKit.text(ctx, "音标（可选）", 11.5f, UiKit.textSub(ctx), true), UiKit.matchWrap(ctx, 8));
        final EditText etPh = UiKit.input(ctx, "例如：/ˌhaɪpərˈtenʃn/");
        etPh.setText((existing != null && !existing.phonetic.isEmpty()) ? existing.phonetic : parsedMeta[0]);
        cb.attachFocusGuard(etPh);
        slots.body.addView(etPh, UiKit.matchWrap(ctx, 4));

        slots.body.addView(UiKit.text(ctx, "释义 / 词根记忆（可选）", 11.5f, UiKit.textSub(ctx), true), UiKit.matchWrap(ctx, 8));
        final EditText etM = UiKit.multilineInput(ctx, "可留空，稍后一键 AI 补全", 3);
        etM.setText((existing != null && !existing.meaning.isEmpty()) ? existing.meaning : parsedMeta[1]);
        cb.attachFocusGuard(etM);
        slots.body.addView(etM, UiKit.matchWrap(ctx, 4));

        LinearLayout actRow = new LinearLayout(ctx);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        actRow.setGravity(Gravity.CENTER_VERTICAL);

        Button btnSpeakPop = UiKit.pillButton(ctx, "🔊", UiKit.blueSoftBg(ctx), UiKit.blueText(ctx), UiKit.blueSoftStroke(ctx));
        btnSpeakPop.setTextSize(12f);
        btnSpeakPop.setFocusable(false);
        btnSpeakPop.setOnClickListener(v -> {
            String w = VocabStore.normalizeWord(etW.getText().toString());
            if (!w.isEmpty()) TtsHelper.speak(ctx, w);
        });
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiUtils.dp(ctx, 30));
        spLp.rightMargin = UiUtils.dp(ctx, 6);
        actRow.addView(btnSpeakPop, spLp);

        if (existing != null) {
            Button btnRemovePop = UiKit.pillButton(ctx, "移出", UiKit.redSoftBg(ctx), UiKit.redText(ctx), UiKit.redSoftStroke(ctx));
            btnRemovePop.setTextSize(11.5f);
            btnRemovePop.setFocusable(false);
            btnRemovePop.setOnClickListener(v -> {
                VocabStore.removeByWord(ctx, existing.word);
                onHide.run();
                cb.onRemoved(existing);
            });
            LinearLayout.LayoutParams rmLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiUtils.dp(ctx, 30));
            rmLp.rightMargin = UiUtils.dp(ctx, 6);
            actRow.addView(btnRemovePop, rmLp);
        }

        actRow.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1f));

        Button btnCancelPop = UiKit.pillButton(ctx, "取消", UiKit.bgSubtle(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnCancelPop.setTextSize(11.5f);
        btnCancelPop.setFocusable(false);
        btnCancelPop.setOnClickListener(v -> onHide.run());
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiUtils.dp(ctx, 30));
        ccLp.rightMargin = UiUtils.dp(ctx, 6);
        actRow.addView(btnCancelPop, ccLp);

        Button btnSavePop = UiKit.pillButton(ctx, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSavePop.setTextSize(11.5f);
        btnSavePop.setFocusable(false);
        btnSavePop.setOnClickListener(v -> {
            final String w = VocabStore.normalizeWord(etW.getText().toString());
            if (w.isEmpty()) {
                etW.setHint("请先输入单词或短语");
                Toast.makeText(ctx, "请输入单词或短语", Toast.LENGTH_SHORT).show();
                return;
            }
            String ph = etPh.getText().toString().trim();
            String mTxt = etM.getText().toString().trim();
            if (existing != null) {
                VocabStore.updateById(ctx, existing.id, w, ph, mTxt);
            } else {
                VocabStore.upsert(ctx, w, ph, mTxt);
            }
            onHide.run();
            cb.onSaved(existing != null, w, mTxt);
        });
        actRow.addView(btnSavePop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiUtils.dp(ctx, 30)));
        slots.footer.addView(actRow, UiKit.matchWrap(ctx, 10));
    }

    interface PhrasePickerCallbacks {
        void attachFocusGuard(EditText et);
        void onAppend(PhraseStore.Phrase phrase);
        void onPrepend(PhraseStore.Phrase phrase);
        void onInsertAtCursor(PhraseStore.Phrase phrase);
        void onAppendAndLaunchAi(PhraseStore.Phrase phrase);
        void onOpenManager();
    }

    static void populatePhrasePicker(
            Context ctx,
            PopupSlots slots,
            final List<PhraseStore.Phrase> allPhrases,
            final Set<String> activeContents,
            final String aiTargetLabel,
            final Runnable onHide,
            final PhrasePickerCallbacks cb) {

        slots.clear();
        final List<PhraseStore.Phrase> safeAll = (allPhrases == null) ? new ArrayList<>() : allPhrases;

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(ctx, "💬 拼接常用语（" + safeAll.size() + "）", 13.5f, UiKit.textMain(ctx), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView tvManage = UiKit.text(ctx, "管理 ›", 12f, UiKit.blueText(ctx), true);
        tvManage.setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 4));
        tvManage.setOnClickListener(v -> {
            onHide.run();
            cb.onOpenManager();
        });
        head.addView(tvManage);
        head.addView(makeCloseX(ctx, onHide));
        slots.header.addView(head, UiKit.matchWrap(ctx, 0));

        final Runnable[] renderRef = new Runnable[1];
        final EditText[] searchRef = new EditText[1];
        if (safeAll.size() >= VerifyPhraseHelper.SEARCH_THRESHOLD) {
            EditText etSearch = UiKit.input(ctx, "搜索标题或内容...");
            etSearch.setTextSize(12.5f);
            etSearch.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 7), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 7));
            cb.attachFocusGuard(etSearch);
            searchRef[0] = etSearch;
            slots.header.addView(etSearch, UiKit.matchWrap(ctx, 6));
            etSearch.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    if (renderRef[0] != null) renderRef[0].run();
                }
            });
        }

        String rawAi = (aiTargetLabel == null || aiTargetLabel.trim().isEmpty()) ? "AI" : aiTargetLabel.trim();
        String shortAi = rawAi.length() > 9 ? rawAi.substring(0, 8) + "…" : rawAi;
        final String aiChip = "→ " + shortAi;

        renderRef[0] = () -> {
            slots.body.removeAllViews();
            if (safeAll.isEmpty()) {
                LinearLayout emptyWrap = new LinearLayout(ctx);
                emptyWrap.setOrientation(LinearLayout.VERTICAL);
                emptyWrap.setGravity(Gravity.CENTER_HORIZONTAL);
                emptyWrap.setPadding(0, UiUtils.dp(ctx, 16), 0, UiUtils.dp(ctx, 12));
                TextView emptyTv = UiKit.text(ctx, "暂无常用语，添加后可一键拼接并复制", 12.5f, UiKit.textSub(ctx), false);
                emptyTv.setGravity(Gravity.CENTER);
                emptyWrap.addView(emptyTv);
                Button btnAdd = UiKit.pillButton(ctx, "＋ 去添加常用语", UiKit.BLUE, "#FFFFFF", null);
                btnAdd.setTextSize(12f);
                btnAdd.setFocusable(false);
                btnAdd.setOnClickListener(v -> {
                    onHide.run();
                    cb.onOpenManager();
                });
                LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiUtils.dp(ctx, 32));
                addLp.topMargin = UiUtils.dp(ctx, 10);
                emptyWrap.addView(btnAdd, addLp);
                slots.body.addView(emptyWrap);
                return;
            }

            String query = (searchRef[0] != null && searchRef[0].getText() != null)
                    ? searchRef[0].getText().toString() : "";
            List<PhraseStore.Phrase> filtered = VerifyPhraseHelper.filterPhrases(safeAll, query);
            if (filtered.isEmpty()) {
                TextView emptyTv = UiKit.text(ctx, "未找到匹配的常用语", 12.5f, UiKit.textSub(ctx), false);
                emptyTv.setGravity(Gravity.CENTER);
                emptyTv.setPadding(0, UiUtils.dp(ctx, 18), 0, UiUtils.dp(ctx, 14));
                slots.body.addView(emptyTv);
                return;
            }

            for (int i = 0; i < filtered.size(); i++) {
                final PhraseStore.Phrase item = filtered.get(i);
                final String contentKey = item.content == null ? "" : item.content.trim();
                final boolean isActive = activeContents != null && activeContents.contains(contentKey);

                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 8));
                row.setBackground(UiKit.rounded(ctx,
                        isActive ? UiKit.blueSoftBg(ctx) : UiKit.bgSurface(ctx),
                        9,
                        isActive ? UiKit.blueSoftStroke(ctx) : UiKit.border(ctx)));

                String titleText = (isActive ? "✓ " : "") + VerifyPhraseHelper.formatPopupTitle(item);
                TextView tvTitle = UiKit.text(ctx, titleText, 13f,
                        isActive ? UiKit.blueText(ctx) : UiKit.textMain(ctx), true);
                tvTitle.setSingleLine(true);
                tvTitle.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(tvTitle);

                String preview = VerifyPhraseHelper.formatContentPreview(item);
                if (!preview.isEmpty()) {
                    TextView tvPreview = UiKit.text(ctx, preview, 11.5f, UiKit.textSub(ctx), false);
                    tvPreview.setMaxLines(2);
                    tvPreview.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(tvPreview, UiKit.matchWrap(ctx, 2));
                }

                LinearLayout actRow = new LinearLayout(ctx);
                actRow.setOrientation(LinearLayout.HORIZONTAL);
                actRow.setGravity(Gravity.CENTER_VERTICAL);

                Button btnAppend = makeCompactPhraseBtn(ctx,
                        isActive ? "移除" : "拼末尾",
                        isActive ? UiKit.amberSoftBg(ctx) : UiKit.blueSoftBg(ctx),
                        isActive ? UiKit.amberText(ctx) : UiKit.blueText(ctx),
                        isActive ? UiKit.amberSoftStroke(ctx) : UiKit.blueSoftStroke(ctx));
                btnAppend.setOnClickListener(v -> {
                    onHide.run();
                    cb.onAppend(item);
                });
                addPhraseActBtn(ctx, actRow, btnAppend, 5);

                Button btnPrepend = makeCompactPhraseBtn(ctx, "插开头",
                        UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
                btnPrepend.setOnClickListener(v -> {
                    onHide.run();
                    cb.onPrepend(item);
                });
                addPhraseActBtn(ctx, actRow, btnPrepend, 5);

                Button btnCursor = makeCompactPhraseBtn(ctx, "插光标",
                        UiKit.bgCard(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
                btnCursor.setOnClickListener(v -> {
                    onHide.run();
                    cb.onInsertAtCursor(item);
                });
                addPhraseActBtn(ctx, actRow, btnCursor, 5);

                Button btnAi = makeCompactPhraseBtn(ctx, aiChip, UiKit.BLUE, "#FFFFFF", null);
                btnAi.setMaxWidth(UiUtils.dp(ctx, 110));
                btnAi.setSingleLine(true);
                btnAi.setEllipsize(TextUtils.TruncateAt.END);
                btnAi.setOnClickListener(v -> {
                    onHide.run();
                    cb.onAppendAndLaunchAi(item);
                });
                actRow.addView(btnAi, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, UiUtils.dp(ctx, 25)));

                row.addView(actRow, UiKit.matchWrap(ctx, 6));
                row.setOnClickListener(v -> {
                    onHide.run();
                    cb.onAppend(item);
                });
                slots.body.addView(row, UiKit.matchWrap(ctx, 6));
            }
        };

        renderRef[0].run();
        slots.footer.addView(makeBackFooter(ctx, onHide), UiKit.matchWrap(ctx, 8));
    }

    static void populatePhraseActionSheet(
            Context ctx,
            PopupSlots slots,
            final PhraseStore.Phrase phrase,
            final boolean isActive,
            final String aiTargetLabel,
            final Runnable onHide,
            final PhrasePickerCallbacks cb) {

        slots.clear();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvTitle = UiKit.text(ctx, "💬 " + VerifyPhraseHelper.formatPopupTitle(phrase),
                13.5f, UiKit.textMain(ctx), true);
        tvTitle.setMaxLines(2);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(makeCloseX(ctx, onHide));
        slots.header.addView(head, UiKit.matchWrap(ctx, 0));

        LinearLayout previewBox = new LinearLayout(ctx);
        previewBox.setOrientation(LinearLayout.VERTICAL);
        previewBox.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 8));
        previewBox.setBackground(UiKit.rounded(ctx, UiKit.bgSurface(ctx), 9, UiKit.border(ctx)));
        TextView tvFull = UiKit.text(ctx,
                (phrase == null || phrase.content == null) ? "" : phrase.content.trim(),
                12.5f, UiKit.textBody(ctx), false);
        tvFull.setTextIsSelectable(true);
        previewBox.addView(tvFull);
        slots.body.addView(previewBox, UiKit.matchWrap(ctx, 6));

        addSheetActionRow(ctx, slots.body,
                isActive ? "↩ 移除已拼接内容并复制" : "➕ 拼接到末尾并复制",
                isActive ? UiKit.amberSoftBg(ctx) : UiKit.blueSoftBg(ctx),
                isActive ? UiKit.amberText(ctx) : UiKit.blueText(ctx),
                isActive ? UiKit.amberSoftStroke(ctx) : UiKit.blueSoftStroke(ctx),
                () -> {
                    onHide.run();
                    cb.onAppend(phrase);
                });

        addSheetActionRow(ctx, slots.body,
                "⬆ 插入到开头并复制",
                UiKit.bgSurface(ctx), UiKit.textMain(ctx), UiKit.border(ctx),
                () -> {
                    onHide.run();
                    cb.onPrepend(phrase);
                });

        addSheetActionRow(ctx, slots.body,
                "▏ 插入到光标处并复制",
                UiKit.bgSurface(ctx), UiKit.textMain(ctx), UiKit.border(ctx),
                () -> {
                    onHide.run();
                    cb.onInsertAtCursor(phrase);
                });

        String targetName = (aiTargetLabel == null || aiTargetLabel.trim().isEmpty()) ? "AI" : aiTargetLabel.trim();
        addSheetActionRow(ctx, slots.body,
                "🚀 拼接并直达 " + targetName,
                UiKit.BLUE, "#FFFFFF", null,
                () -> {
                    onHide.run();
                    cb.onAppendAndLaunchAi(phrase);
                });

        slots.footer.addView(makeBackFooter(ctx, onHide), UiKit.matchWrap(ctx, 8));
    }

    private static Button makeCompactPhraseBtn(Context ctx, String label, String bg, String fg, String stroke) {
        Button b = UiKit.pillButton(ctx, label, bg, fg, stroke);
        b.setTextSize(11f);
        b.setPadding(UiUtils.dp(ctx, 8), 0, UiUtils.dp(ctx, 8), 0);
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        return b;
    }

    private static void addPhraseActBtn(Context ctx, LinearLayout row, View btn, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiUtils.dp(ctx, 25));
        lp.rightMargin = UiUtils.dp(ctx, rightMarginDp);
        row.addView(btn, lp);
    }

    private static void addSheetActionRow(
            Context ctx, LinearLayout parent, String label,
            String bg, String fg, String stroke, Runnable action) {
        Button b = UiKit.pillButton(ctx, label, bg, fg, stroke);
        b.setTextSize(12.5f);
        b.setGravity(Gravity.CENTER);
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        b.setBackground(UiKit.rounded(ctx, bg, 9, stroke));
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiUtils.dp(ctx, 34));
        lp.topMargin = UiUtils.dp(ctx, 6);
        parent.addView(b, lp);
    }

    private static TextView makeCloseX(Context ctx, Runnable onHide) {
        TextView tv = UiKit.text(ctx, "✕", 15f, UiKit.textSub(ctx), true);
        tv.setGravity(Gravity.CENTER);
        tv.setMinWidth(UiUtils.dp(ctx, 34));
        tv.setMinHeight(UiUtils.dp(ctx, 32));
        tv.setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4));
        tv.setClickable(true);
        tv.setFocusable(false);
        tv.setFocusableInTouchMode(false);
        tv.setContentDescription("关闭");
        tv.setOnClickListener(v -> onHide.run());
        return tv;
    }

    private static LinearLayout makeBackFooter(Context ctx, Runnable onHide) {
        LinearLayout foot = new LinearLayout(ctx);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        Button btnBack = UiKit.pillButton(ctx, "返回", UiKit.bgSubtle(ctx), UiKit.textBody(ctx), UiKit.border(ctx));
        btnBack.setTextSize(12f);
        btnBack.setMinWidth(UiUtils.dp(ctx, 64));
        btnBack.setFocusable(false);
        btnBack.setFocusableInTouchMode(false);
        btnBack.setOnClickListener(v -> onHide.run());
        foot.addView(btnBack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiUtils.dp(ctx, 30)));
        return foot;
    }
}

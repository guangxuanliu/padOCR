package com.shuatidazi.app.verify;

import android.content.Context;
import android.text.TextUtils;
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
import com.shuatidazi.app.TtsHelper;
import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.VocabStore;
import com.shuatidazi.app.core.UiUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 核对浮窗通用弹出浮层内容渲染器（最近识别历史 / AI 角色选择 / 快捷跳转 AI / 生词快编）。
 */
final class VerifyPopupHelper {
    private static final String[] ROLE_DESCS = {
            "中英文翻译 · 生词音标例句 · 成语近义词",
            "提炼病例题眼 · 首选诊断机制 · 易混鉴别与口诀",
            "言语语境切入 · 成语侧重搭配 · 逻辑设错陷阱"
    };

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
            java.util.function.IntConsumer onRoleSelected) {

        slots.clear();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(UiKit.text(ctx, "🎭 选择「译/释」AI 角色", 13.5f, UiKit.textMain(ctx), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(makeCloseX(ctx, onHide));
        slots.header.addView(head, UiKit.matchWrap(ctx, 0));

        for (int i = 0; i < OcrRouter.EXPLAIN_ROLE_NAMES.length; i++) {
            final int rIdx = i;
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
            col.addView(UiKit.text(ctx, OcrRouter.EXPLAIN_ROLE_NAMES[i], 13.5f,
                    sel ? UiKit.greenText(ctx) : UiKit.textMain(ctx), true));
            col.addView(UiKit.text(ctx, ROLE_DESCS[i], 11f, UiKit.textSub(ctx), false), UiKit.matchWrap(ctx, 1));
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

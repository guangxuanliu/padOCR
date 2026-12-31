package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.core.CrashReporter;

import java.util.List;

/**
 * AI 角色与提示词统一管理页：
 * - Tab 0：「译/释」3 个 AI 角色（支持编辑名称、简称、简介与提示词正文，支持单项与分类恢复默认）
 * - Tab 1：「AI 速问」场景角色（支持新增、编辑、删除、排序与恢复默认）
 * - Tab 2：「AI 速问」快捷指令（支持新增、编辑、删除、排序、关联场景与直发/填入切换）
 */
public class PromptManagerActivity extends Activity {
    public static final String EXTRA_INITIAL_TAB = "prompt_manager_initial_tab";
    public static final int TAB_EXPLAIN_ROLES = 0;
    public static final int TAB_CHAT_SCENES = 1;
    public static final int TAB_QUICK_PROMPTS = 2;

    private static final String[] TAB_LABELS = {"「译/释」角色", "速问场景", "快捷指令"};

    private int currentTab = TAB_EXPLAIN_ROLES;
    private LinearLayout tabBar;
    private TextView tvTabHint;
    private LinearLayout listContainer;
    private Button btnAddItem;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReporter.install(this);
        UiKit.applySystemBars(this, UiKit.bgCard(this));

        if (getIntent() != null) {
            int initTab = getIntent().getIntExtra(EXTRA_INITIAL_TAB, TAB_EXPLAIN_ROLES);
            if (initTab >= TAB_EXPLAIN_ROLES && initTab <= TAB_QUICK_PROMPTS) {
                currentTab = initTab;
            }
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnReset = UiKit.pillButton(
                this, "恢复默认", UiKit.amberSoftBg(this), UiKit.amberText(this), UiKit.amberSoftStroke(this));
        btnReset.setTextSize(12f);
        btnReset.setOnClickListener(v -> showResetDialog());
        root.addView(UiKit.topBar(this, "AI 角色与提示词", btnReset));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, UiKit.dp(this, 24));

        // 三段式分类切换条
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
        tabBar.setBackground(UiKit.rounded(this, UiKit.bgCard(this), 14, UiKit.border(this)));
        body.addView(tabBar, UiKit.matchWrap(this, 0));

        tvTabHint = UiKit.text(this, "", 12f, UiKit.textSub(this), false);
        body.addView(tvTabHint, UiKit.matchWrap(this, 10));

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer, UiKit.matchWrap(this, 8));

        btnAddItem = UiKit.pillButton(this, "+ 新增", UiKit.BLUE, "#FFFFFF", null);
        btnAddItem.setTextSize(13.5f);
        btnAddItem.setOnClickListener(v -> {
            if (currentTab == TAB_CHAT_SCENES) {
                showEditChatSceneDialog(null, -1);
            } else if (currentTab == TAB_QUICK_PROMPTS) {
                showEditQuickPromptDialog(null, -1);
            }
        });
        LinearLayout.LayoutParams addLp = UiKit.matchWrap(this, 12);
        addLp.height = UiKit.dp(this, 40);
        body.addView(btnAddItem, addLp);

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        renderAll();
    }

    private void renderAll() {
        renderTabs();
        listContainer.removeAllViews();
        if (currentTab == TAB_EXPLAIN_ROLES) {
            tvTabHint.setText("点击编辑「译/释」浮窗的 3 个 AI 角色。提示词支持 {{text}} 占位符（不写则自动拼在末尾），修改后自动纳入加密备份。");
            btnAddItem.setVisibility(View.GONE);
            renderExplainRoles();
        } else if (currentTab == TAB_CHAT_SCENES) {
            tvTabHint.setText("管理「AI 速问」顶部的场景角色与系统提示词，支持增删、排序（至少保留 1 个场景），自动纳入加密备份。");
            btnAddItem.setVisibility(View.VISIBLE);
            btnAddItem.setText("+ 新增速问场景角色");
            renderChatScenes();
        } else {
            tvTabHint.setText("管理「AI 速问」欢迎页与输入栏 ⚡ 按钮中的预设快捷指令，支持增删、排序及设为直发或填入补充。");
            btnAddItem.setVisibility(View.VISIBLE);
            btnAddItem.setText("+ 新增快捷指令");
            renderQuickPrompts();
        }
    }

    private void renderTabs() {
        tabBar.removeAllViews();
        for (int i = 0; i < TAB_LABELS.length; i++) {
            final int idx = i;
            boolean sel = (currentTab == idx);
            Button tab = UiKit.pillButton(
                    this,
                    TAB_LABELS[i],
                    sel ? UiKit.BLUE : UiKit.bgCard(this),
                    sel ? "#FFFFFF" : UiKit.textBody(this),
                    null);
            tab.setTextSize(12.5f);
            tab.setSingleLine(true);
            tab.setOnClickListener(v -> {
                if (currentTab == idx) return;
                currentTab = idx;
                renderAll();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1f);
            if (i < TAB_LABELS.length - 1) lp.rightMargin = UiKit.dp(this, 4);
            tabBar.addView(tab, lp);
        }
    }

    private void renderExplainRoles() {
        final List<PromptStore.ExplainRoleItem> roles = PromptStore.loadExplainRoles(this);
        for (int i = 0; i < roles.size(); i++) {
            final PromptStore.ExplainRoleItem item = roles.get(i);
            final PromptStore.ExplainRoleItem def = PromptStore.defaultExplainRole(i);
            boolean modified = !item.name.equals(def.name)
                    || !item.shortLabel.equals(def.shortLabel)
                    || !item.desc.equals(def.desc)
                    || !item.prompt.equals(def.prompt);

            LinearLayout card = UiKit.card(this);
            card.setBackground(UiKit.rippleBg(this,
                    UiKit.rounded(this, UiKit.bgCard(this), 14, UiKit.border(this)), 14));
            card.setOnClickListener(v -> showEditExplainRoleDialog(item));

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(UiKit.text(this, item.name, 15f, UiKit.textMain(this), true));

            TextView badgeShort = UiKit.text(this, "简称：" + item.shortLabel, 10.5f,
                    UiKit.greenText(this), true);
            badgeShort.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 1), UiKit.dp(this, 6), UiKit.dp(this, 1));
            badgeShort.setBackground(UiKit.rounded(this, UiKit.greenSoftBg(this), 6, null));
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sLp.leftMargin = UiKit.dp(this, 8);
            head.addView(badgeShort, sLp);

            if (modified) {
                TextView badgeMod = UiKit.text(this, "已自定义", 10.5f, UiKit.blueText(this), true);
                badgeMod.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 1), UiKit.dp(this, 6), UiKit.dp(this, 1));
                badgeMod.setBackground(UiKit.rounded(this, UiKit.blueSoftBg(this), 6, null));
                LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mLp.leftMargin = UiKit.dp(this, 6);
                head.addView(badgeMod, mLp);
            }

            head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            head.addView(UiKit.text(this, "编辑 ›", 12.5f, UiKit.blueText(this), true));
            card.addView(head);

            if (!item.desc.isEmpty()) {
                card.addView(UiKit.text(this, item.desc, 12f, UiKit.textSub(this), false), UiKit.matchWrap(this, 4));
            }

            TextView preview = UiKit.text(this, previewLine(item.prompt), 12f, UiKit.textBody(this), false);
            preview.setMaxLines(3);
            preview.setEllipsize(TextUtils.TruncateAt.END);
            preview.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
            preview.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 9, UiKit.border(this)));
            card.addView(preview, UiKit.matchWrap(this, 8));

            listContainer.addView(card, UiKit.matchWrap(this, i == 0 ? 0 : 10));
        }
    }

    private void renderChatScenes() {
        final List<PromptStore.ChatSceneItem> scenes = PromptStore.loadChatScenes(this);
        for (int i = 0; i < scenes.size(); i++) {
            final int index = i;
            final PromptStore.ChatSceneItem item = scenes.get(i);

            LinearLayout card = UiKit.card(this);
            card.setBackground(UiKit.rippleBg(this,
                    UiKit.rounded(this, UiKit.bgCard(this), 14, UiKit.border(this)), 14));
            card.setOnClickListener(v -> showEditChatSceneDialog(scenes, index));

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(UiKit.text(this, item.name, 15f, UiKit.textMain(this), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            addOrderButtons(head, index, scenes.size(),
                    () -> moveScene(scenes, index, index - 1),
                    () -> moveScene(scenes, index, index + 1));

            if (scenes.size() > 1) {
                TextView btnDel = UiKit.text(this, "删除", 11.5f, UiKit.redText(this), true);
                btnDel.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
                btnDel.setOnClickListener(v -> UiKit.showConfirmDialog(
                        this,
                        "删除场景「" + item.name + "」？",
                        "删除后可随时点击右上角「恢复默认」还原预设场景。",
                        "删除",
                        true,
                        () -> {
                            scenes.remove(index);
                            PromptStore.saveChatScenes(this, scenes);
                            renderAll();
                        }));
                head.addView(btnDel);
            }
            card.addView(head);

            if (!item.hint.isEmpty()) {
                card.addView(UiKit.text(this, "输入提示：" + item.hint, 11.5f, UiKit.textSub(this), false),
                        UiKit.matchWrap(this, 3));
            }

            String sysPreview = item.systemPrompt.trim().isEmpty()
                    ? "（无附加系统提示词，按自由对话模式调用）"
                    : previewLine(item.systemPrompt);
            TextView tvSys = UiKit.text(this, sysPreview, 12f,
                    item.systemPrompt.trim().isEmpty() ? UiKit.textMuted(this) : UiKit.textBody(this), false);
            tvSys.setMaxLines(3);
            tvSys.setEllipsize(TextUtils.TruncateAt.END);
            tvSys.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
            tvSys.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 9, UiKit.border(this)));
            card.addView(tvSys, UiKit.matchWrap(this, 7));

            listContainer.addView(card, UiKit.matchWrap(this, i == 0 ? 0 : 10));
        }
    }

    private void renderQuickPrompts() {
        final List<PromptStore.QuickPromptItem> items = PromptStore.loadQuickPrompts(this);
        final List<PromptStore.ChatSceneItem> scenes = PromptStore.loadChatScenes(this);

        if (items.isEmpty()) {
            LinearLayout empty = UiKit.card(this);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.addView(UiKit.text(this, "暂无快捷指令，点击下方按钮添加或右上角「恢复默认」",
                    13f, UiKit.textSub(this), false));
            listContainer.addView(empty, UiKit.matchWrap(this, 0));
            return;
        }

        for (int i = 0; i < items.size(); i++) {
            final int index = i;
            final PromptStore.QuickPromptItem item = items.get(i);
            PromptStore.ChatSceneItem scene = PromptStore.findSceneById(scenes, item.sceneId);
            String sceneName = scene != null ? scene.name : "自由问答";

            LinearLayout card = UiKit.card(this);
            card.setBackground(UiKit.rippleBg(this,
                    UiKit.rounded(this, UiKit.bgCard(this), 14, UiKit.border(this)), 14));
            card.setOnClickListener(v -> showEditQuickPromptDialog(items, index));

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(UiKit.text(this, item.title, 14.5f, UiKit.textMain(this), true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            addOrderButtons(head, index, items.size(),
                    () -> moveQuickPrompt(items, index, index - 1),
                    () -> moveQuickPrompt(items, index, index + 1));

            TextView btnDel = UiKit.text(this, "删除", 11.5f, UiKit.redText(this), true);
            btnDel.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
            btnDel.setOnClickListener(v -> UiKit.showConfirmDialog(
                    this,
                    "删除快捷指令「" + item.title + "」？",
                    "删除后可随时点击右上角「恢复默认」还原。",
                    "删除",
                    true,
                    () -> {
                        items.remove(index);
                        PromptStore.saveQuickPrompts(this, items);
                        renderAll();
                    }));
            head.addView(btnDel);
            card.addView(head);

            LinearLayout metaRow = new LinearLayout(this);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView bScene = UiKit.text(this, "场景：" + sceneName, 10.5f, UiKit.blueText(this), true);
            bScene.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 1), UiKit.dp(this, 6), UiKit.dp(this, 1));
            bScene.setBackground(UiKit.rounded(this, UiKit.blueSoftBg(this), 6, null));
            LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bsLp.rightMargin = UiKit.dp(this, 6);
            metaRow.addView(bScene, bsLp);

            TextView bMode = UiKit.text(this, item.autoSend ? "点击直发" : "填入补充", 10.5f,
                    item.autoSend ? UiKit.greenText(this) : UiKit.amberText(this), true);
            bMode.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 1), UiKit.dp(this, 6), UiKit.dp(this, 1));
            bMode.setBackground(UiKit.rounded(this,
                    item.autoSend ? UiKit.greenSoftBg(this) : UiKit.amberSoftBg(this), 6, null));
            metaRow.addView(bMode);
            card.addView(metaRow, UiKit.matchWrap(this, 5));

            if (!item.desc.isEmpty()) {
                card.addView(UiKit.text(this, item.desc, 11.5f, UiKit.textSub(this), false),
                        UiKit.matchWrap(this, 4));
            }

            TextView tvContent = UiKit.text(this, previewLine(item.content), 12f, UiKit.textBody(this), false);
            tvContent.setMaxLines(2);
            tvContent.setEllipsize(TextUtils.TruncateAt.END);
            tvContent.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 7), UiKit.dp(this, 10), UiKit.dp(this, 7));
            tvContent.setBackground(UiKit.rounded(this, UiKit.bgSurface(this), 9, UiKit.border(this)));
            card.addView(tvContent, UiKit.matchWrap(this, 6));

            listContainer.addView(card, UiKit.matchWrap(this, i == 0 ? 0 : 10));
        }
    }

    private void addOrderButtons(LinearLayout parent, int index, int size, Runnable onUp, Runnable onDown) {
        TextView btnUp = UiKit.text(this, "▲", 11.5f, index == 0 ? UiKit.border(this) : UiKit.textSub(this), false);
        btnUp.setPadding(UiKit.dp(this, 7), UiKit.dp(this, 4), UiKit.dp(this, 7), UiKit.dp(this, 4));
        if (index > 0) btnUp.setOnClickListener(v -> onUp.run());
        parent.addView(btnUp);

        TextView btnDown = UiKit.text(this, "▼", 11.5f, index == size - 1 ? UiKit.border(this) : UiKit.textSub(this), false);
        btnDown.setPadding(UiKit.dp(this, 7), UiKit.dp(this, 4), UiKit.dp(this, 7), UiKit.dp(this, 4));
        if (index < size - 1) btnDown.setOnClickListener(v -> onDown.run());
        parent.addView(btnDown);
    }

    private void moveScene(List<PromptStore.ChatSceneItem> list, int from, int to) {
        if (from < 0 || to < 0 || from >= list.size() || to >= list.size()) return;
        PromptStore.ChatSceneItem moved = list.remove(from);
        list.add(to, moved);
        PromptStore.saveChatScenes(this, list);
        renderAll();
    }

    private void moveQuickPrompt(List<PromptStore.QuickPromptItem> list, int from, int to) {
        if (from < 0 || to < 0 || from >= list.size() || to >= list.size()) return;
        PromptStore.QuickPromptItem moved = list.remove(from);
        list.add(to, moved);
        PromptStore.saveQuickPrompts(this, list);
        renderAll();
    }

    private void showEditExplainRoleDialog(final PromptStore.ExplainRoleItem role) {
        final PromptStore.ExplainRoleItem def = PromptStore.defaultExplainRole(role.index);
        LinearLayout card = UiKit.createDialogCard(this, 340);
        card.addView(UiKit.text(this, "编辑「译/释」角色 · " + role.name, 15.5f, UiKit.textMain(this), true));

        ScrollView sv = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);

        form.addView(UiKit.text(this, "角色名称", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 8));
        final EditText etName = UiKit.input(this, def.name);
        etName.setText(role.name);
        form.addView(etName, UiKit.matchWrap(this, 4));

        form.addView(UiKit.text(this, "简称（显示在工具栏按钮上）", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 8));
        final EditText etShort = UiKit.input(this, def.shortLabel);
        etShort.setText(role.shortLabel);
        form.addView(etShort, UiKit.matchWrap(this, 4));

        form.addView(UiKit.text(this, "角色简介", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 8));
        final EditText etDesc = UiKit.input(this, "简要说明适用场景");
        etDesc.setText(role.desc);
        form.addView(etDesc, UiKit.matchWrap(this, 4));

        form.addView(UiKit.text(this, "提示词正文（支持 {{text}} 插入原文）", 12f, UiKit.textBody(this), true),
                UiKit.matchWrap(this, 8));
        final EditText etPrompt = UiKit.multilineInput(this, "输入系统讲解指令，若未写 {{text}} 则自动在末尾附接原文", 7);
        etPrompt.setText(role.prompt);
        form.addView(etPrompt, UiKit.matchWrap(this, 4));

        sv.addView(form);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(UiKit.dp(this, 390), Math.round(getResources().getDisplayMetrics().heightPixels * 0.56f)));
        svLp.topMargin = UiKit.dp(this, 4);
        card.addView(sv, svLp);

        final Dialog[] dlgRef = new Dialog[1];
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        Button btnResetOne = UiKit.pillButton(this, "恢复此角色默认",
                UiKit.amberSoftBg(this), UiKit.amberText(this), UiKit.amberSoftStroke(this));
        btnResetOne.setTextSize(11.5f);
        btnResetOne.setOnClickListener(v -> {
            etName.setText(def.name);
            etShort.setText(def.shortLabel);
            etDesc.setText(def.desc);
            etPrompt.setText(def.prompt);
            Toast.makeText(this, "已填入默认内容，点保存生效", Toast.LENGTH_SHORT).show();
        });
        actions.addView(btnResetOne, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32));
        cLp.rightMargin = UiKit.dp(this, 6);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String n = etName.getText().toString().trim();
            String s = etShort.getText().toString().trim();
            String d = etDesc.getText().toString().trim();
            String p = etPrompt.getText().toString();
            if (n.isEmpty()) n = def.name;
            if (s.isEmpty()) s = def.shortLabel;
            if (p.trim().isEmpty()) p = def.prompt;
            List<PromptStore.ExplainRoleItem> all = PromptStore.loadExplainRoles(this);
            all.set(role.index, new PromptStore.ExplainRoleItem(role.index, n, s, d, p));
            PromptStore.saveExplainRoles(this, all);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            renderAll();
            Toast.makeText(this, "已保存角色「" + n + "」", Toast.LENGTH_SHORT).show();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        card.addView(actions, UiKit.matchWrap(this, 12));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showEditChatSceneDialog(List<PromptStore.ChatSceneItem> existingList, final int editIndex) {
        final List<PromptStore.ChatSceneItem> list = existingList != null
                ? existingList : PromptStore.loadChatScenes(this);
        final boolean isNew = (editIndex < 0 || editIndex >= list.size());
        final PromptStore.ChatSceneItem cur = isNew
                ? new PromptStore.ChatSceneItem("custom_" + System.currentTimeMillis(), "", "", "")
                : list.get(editIndex);
        final PromptStore.ChatSceneItem def = isNew ? null : PromptStore.findDefaultChatSceneById(cur.id);

        LinearLayout card = UiKit.createDialogCard(this, 340);
        card.addView(UiKit.text(this, isNew ? "新增速问场景角色" : "编辑场景 · " + cur.name,
                15.5f, UiKit.textMain(this), true));

        ScrollView sv = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);

        form.addView(UiKit.text(this, "场景名称", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 8));
        final EditText etName = UiKit.input(this, "如：错题复盘 / 政治背诵");
        etName.setText(cur.name);
        form.addView(etName, UiKit.matchWrap(this, 4));

        form.addView(UiKit.text(this, "输入框占位提示（可选）", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 8));
        final EditText etHint = UiKit.input(this, "如：粘贴错题题干与你的思路...");
        etHint.setText(cur.hint);
        form.addView(etHint, UiKit.matchWrap(this, 4));

        form.addView(UiKit.text(this, "系统提示词 System Prompt（可留空）", 12f, UiKit.textBody(this), true),
                UiKit.matchWrap(this, 8));
        final EditText etSys = UiKit.multilineInput(this, "定义 AI 在该场景下的身份、回答格式与要求", 6);
        etSys.setText(cur.systemPrompt);
        form.addView(etSys, UiKit.matchWrap(this, 4));

        sv.addView(form);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(UiKit.dp(this, 360), Math.round(getResources().getDisplayMetrics().heightPixels * 0.54f)));
        svLp.topMargin = UiKit.dp(this, 4);
        card.addView(sv, svLp);

        final Dialog[] dlgRef = new Dialog[1];
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        if (def != null) {
            Button btnResetOne = UiKit.pillButton(this, "恢复默认",
                    UiKit.amberSoftBg(this), UiKit.amberText(this), UiKit.amberSoftStroke(this));
            btnResetOne.setTextSize(11.5f);
            btnResetOne.setOnClickListener(v -> {
                etName.setText(def.name);
                etHint.setText(def.hint);
                etSys.setText(def.systemPrompt);
                Toast.makeText(this, "已填入默认内容，点保存生效", Toast.LENGTH_SHORT).show();
            });
            actions.addView(btnResetOne, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        }
        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32));
        cLp.rightMargin = UiKit.dp(this, 6);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String n = etName.getText().toString().trim();
            if (n.isEmpty()) {
                Toast.makeText(this, "请填写场景名称", Toast.LENGTH_SHORT).show();
                return;
            }
            PromptStore.ChatSceneItem next = new PromptStore.ChatSceneItem(
                    cur.id, n, etHint.getText().toString().trim(), etSys.getText().toString());
            if (isNew) {
                list.add(next);
            } else {
                list.set(editIndex, next);
            }
            PromptStore.saveChatScenes(this, list);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            renderAll();
            Toast.makeText(this, "已保存场景「" + n + "」", Toast.LENGTH_SHORT).show();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        card.addView(actions, UiKit.matchWrap(this, 12));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showEditQuickPromptDialog(List<PromptStore.QuickPromptItem> existingList, final int editIndex) {
        final List<PromptStore.QuickPromptItem> list = existingList != null
                ? existingList : PromptStore.loadQuickPrompts(this);
        final List<PromptStore.ChatSceneItem> scenes = PromptStore.loadChatScenes(this);
        final boolean isNew = (editIndex < 0 || editIndex >= list.size());
        final PromptStore.QuickPromptItem cur = isNew
                ? new PromptStore.QuickPromptItem("", "", "", scenes.isEmpty() ? "free" : scenes.get(0).id, false)
                : list.get(editIndex);
        final String[] selectedSceneId = {cur.sceneId};

        LinearLayout card = UiKit.createDialogCard(this, 340);
        card.addView(UiKit.text(this, isNew ? "新增快捷指令" : "编辑快捷指令 · " + cur.title,
                15.5f, UiKit.textMain(this), true));

        ScrollView sv = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);

        form.addView(UiKit.text(this, "指令标题", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 8));
        final EditText etTitle = UiKit.input(this, "如：⚡ 测活 / 🧩 选项排除");
        etTitle.setText(cur.title);
        form.addView(etTitle, UiKit.matchWrap(this, 4));

        form.addView(UiKit.text(this, "简短说明（可选）", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 8));
        final EditText etDesc = UiKit.input(this, "显示在欢迎卡片副标题");
        etDesc.setText(cur.desc);
        form.addView(etDesc, UiKit.matchWrap(this, 4));

        form.addView(UiKit.text(this, "指令内容", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 8));
        final EditText etContent = UiKit.multilineInput(this, "填入对话框或直接发送的文本", 4);
        etContent.setText(cur.content);
        form.addView(etContent, UiKit.matchWrap(this, 4));

        form.addView(UiKit.text(this, "关联场景角色", 12f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        PromptStore.ChatSceneItem initScene = PromptStore.findSceneById(scenes, selectedSceneId[0]);
        final Button btnPickScene = UiKit.pillButton(
                this,
                (initScene != null ? initScene.name : "自由问答") + " ▾",
                UiKit.blueSoftBg(this), UiKit.blueText(this), UiKit.blueSoftStroke(this));
        btnPickScene.setTextSize(12.5f);
        btnPickScene.setOnClickListener(v -> {
            String[] names = new String[scenes.size()];
            for (int i = 0; i < scenes.size(); i++) names[i] = scenes.get(i).name;
            UiKit.showOptionListDialog(this, "选择关联场景角色", names, null, which -> {
                selectedSceneId[0] = scenes.get(which).id;
                btnPickScene.setText(scenes.get(which).name + " ▾");
            });
        });
        form.addView(btnPickScene, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));

        final Switch swAutoSend = UiKit.addSwitchRow(
                this, form, "点击直接发送", "关闭时仅填入输入框，方便继续粘贴题目补充", cur.autoSend, null);

        sv.addView(form);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(UiKit.dp(this, 400), Math.round(getResources().getDisplayMetrics().heightPixels * 0.56f)));
        svLp.topMargin = UiKit.dp(this, 4);
        card.addView(sv, svLp);

        final Dialog[] dlgRef = new Dialog[1];
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32));
        cLp.rightMargin = UiKit.dp(this, 6);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String t = etTitle.getText().toString().trim();
            String c = etContent.getText().toString();
            if (t.isEmpty() && c.trim().isEmpty()) {
                Toast.makeText(this, "请至少填写标题或指令内容", Toast.LENGTH_SHORT).show();
                return;
            }
            if (t.isEmpty()) {
                String ct = c.trim();
                t = ct.length() > 10 ? ct.substring(0, 10) : ct;
            }
            PromptStore.QuickPromptItem next = new PromptStore.QuickPromptItem(
                    t, etDesc.getText().toString().trim(), c, selectedSceneId[0], swAutoSend.isChecked());
            if (isNew) {
                list.add(next);
            } else {
                list.set(editIndex, next);
            }
            PromptStore.saveQuickPrompts(this, list);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            renderAll();
            Toast.makeText(this, "已保存快捷指令「" + t + "」", Toast.LENGTH_SHORT).show();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        card.addView(actions, UiKit.matchWrap(this, 12));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showResetDialog() {
        String curName = TAB_LABELS[currentTab];
        String[] items = {"仅恢复「" + curName + "」为默认", "恢复全部默认提示词"};
        String[] subs = {"不影响其他两个分类的自定义修改", "同时还原 3 个「译/释」角色、速问场景与快捷指令"};
        UiKit.showOptionListDialog(this, "一键恢复默认提示词", items, subs, which -> {
            if (which == 0) {
                if (currentTab == TAB_EXPLAIN_ROLES) {
                    PromptStore.resetExplainRoles(this);
                } else if (currentTab == TAB_CHAT_SCENES) {
                    PromptStore.resetChatScenes(this);
                } else {
                    PromptStore.resetQuickPrompts(this);
                }
                Toast.makeText(this, "✅ 已恢复「" + curName + "」为默认", Toast.LENGTH_SHORT).show();
            } else {
                PromptStore.resetAll(this);
                Toast.makeText(this, "✅ 已恢复全部默认提示词", Toast.LENGTH_SHORT).show();
            }
            renderAll();
        });
    }

    private static String previewLine(String s) {
        if (s == null) return "";
        return s.replaceAll("\\s+", " ").trim();
    }
}

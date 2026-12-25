package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 关于页：软件名称、版本、快捷键与手势速查表（支持深色护眼与平板大屏自适应）。 */
public class AboutActivity extends Activity {
    private static final String[][][] SHORTCUT_GROUPS = {
            {
                    {"🌐 全局快捷键（任意 App 内）"},
                    {"Alt + A", "区域截屏（静默框选）"},
                    {"Alt + Q", "唤出 / 收起常用语面板"},
                    {"Ctrl+Shift+V", "净化剪贴板并纯文本粘贴（去富文本/重复公式/PDF来源）"},
                    {"Alt + C", "原地净化剪贴板为纯文本（不自动粘贴）"},
                    {"右键选词", "菜单选「复制纯文本」直接去格式复制"},
                    {"1 ~ 9", "常用语唤出后，直接插入对应序号"},
                    {"Esc", "常用语唤出后，收起面板"}
            },
            {
                    {"✂️ 区域截屏框选页"},
                    {"Enter", "提取文字（OCR）"},
                    {"R", "进入图片处理（遮框/荧光/印章/标注）"},
                    {"L", "开启滚动长截图"},
                    {"P", "贴图置顶到屏幕"},
                    {"A / Shift+A", "发送到快捷 AI / 切换 AI 目标"},
                    {"H", "调用系统分享到任意 App"},
                    {"C / S", "保存相册并复制图片到剪贴板"},
                    {"Esc", "取消截屏"}
            },
            {
                    {"📜 滚动长截图模式"},
                    {"Enter", "结束并提取文字（OCR）"},
                    {"R", "结束并进入图片处理"},
                    {"P", "结束并贴图置顶"},
                    {"A / Shift+A", "结束并发送到快捷 AI / 切换 AI 目标"},
                    {"H", "结束并调用系统分享到任意 App"},
                    {"C / S", "结束并保存复制"},
                    {"Z / Ctrl+Z", "撤回上一帧拼接"},
                    {"Esc", "取消长截图"}
            },
            {
                    {"✎ 图片处理与标注页"},
                    {"Ctrl + Z", "撤销上一步操作"},
                    {"Shift + 拖动", "荧光笔模式磁吸水平/垂直直线"},
                    {"Enter / Esc", "裁剪模式确认裁剪 / 退出裁剪"},
                    {"滚轮 / 右键", "缩放或上下浏览长图 / 右键拖动平移"}
            },
            {
                    {"👆 触屏 · 悬浮球 · 贴图手势"},
                    {"悬浮球单击", "展开常用语与快捷面板"},
                    {"悬浮球双击/长按", "直接触发区域截屏"},
                    {"状态栏磁贴", "下拉点「区域截屏」一步框选"},
                    {"贴图操作", "拖拽移动 · 双指/滚轮缩放 · 双击关闭 · ⊟ 折叠 · 🔓 穿透"}
            }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));
        root.addView(UiKit.topBar(this, "ℹ️ 关于与快捷键"));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, UiKit.dp(this, 24));

        LinearLayout info = UiKit.card(this);
        info.addView(UiKit.text(this, "刷题搭子", 24, UiKit.textMain(this), true));
        info.addView(UiKit.text(this, "版本 v" + versionName(), 13, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));
        info.addView(UiKit.text(this,
                "截图提字 · 贴图穿透 · 荧光与五选印章 · 英语点词朗读 · 常用语 · 久坐护脊 · 倒数日",
                13.5f, UiKit.textMain(this), false), UiKit.matchWrap(this, 10));
        body.addView(info, UiKit.matchWrap(this, 0));

        // 完整快捷键与手势速查卡片
        LinearLayout shortcutsCard = UiKit.card(this);
        shortcutsCard.addView(UiKit.text(this, "⌨️ 快捷键与手势速查", 15.5f, UiKit.textMain(this), true));
        shortcutsCard.addView(buildShortcutsList(this), UiKit.matchWrap(this, 6));
        body.addView(shortcutsCard, UiKit.matchWrap(this, 12));

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    /** 供首页快捷弹出的「⌨️ 快捷键与手势速查」弹窗。 */
    public static void showShortcutsDialog(final Activity act) {
        LinearLayout card = UiKit.createDialogCard(act, 340);
        card.addView(UiKit.text(act, "⌨️ 快捷键与手势速查", 16f, UiKit.textMain(act), true));
        card.addView(UiKit.text(act, "连接外接键盘或纯触屏使用均可一键直达", 12f, UiKit.textSub(act), false),
                UiKit.matchWrap(act, 2));

        ScrollView sv = new ScrollView(act);
        sv.addView(buildShortcutsList(act));
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(UiKit.dp(act, 440), Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.62f)));
        svLp.topMargin = UiKit.dp(act, 8);
        card.addView(sv, svLp);

        LinearLayout footer = new LinearLayout(act);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];
        Button btnOk = UiKit.pillButton(act, "知道了", UiKit.BLUE, "#FFFFFF", null);
        btnOk.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        footer.addView(btnOk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(act, 34)));
        card.addView(footer, UiKit.matchWrap(act, 12));

        Dialog dlg = UiKit.createCleanDialog(act, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    public static LinearLayout buildShortcutsList(Context ctx) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);

        for (int g = 0; g < SHORTCUT_GROUPS.length; g++) {
            String[][] group = SHORTCUT_GROUPS[g];
            if (g > 0) {
                LinearLayout.LayoutParams sepLp = UiKit.matchWrap(ctx, 8);
                sepLp.bottomMargin = UiKit.dp(ctx, 4);
                box.addView(UiKit.hairline(ctx, 0), sepLp);
            }
            box.addView(UiKit.text(ctx, group[0][0], 13f, UiKit.blueText(ctx), true),
                    UiKit.matchWrap(ctx, g == 0 ? 4 : 6));

            for (int i = 1; i < group.length; i++) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, UiKit.dp(ctx, 5), 0, UiKit.dp(ctx, 5));

                TextView keyCap = new TextView(ctx);
                keyCap.setText(group[i][0]);
                keyCap.setTextSize(11.5f);
                keyCap.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                keyCap.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
                keyCap.setGravity(Gravity.CENTER);
                keyCap.setPadding(UiKit.dp(ctx, 8), UiKit.dp(ctx, 3), UiKit.dp(ctx, 8), UiKit.dp(ctx, 3));
                keyCap.setBackground(UiKit.rounded(ctx, UiKit.bgSurface(ctx), 7, UiKit.inputBorder(ctx)));
                LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                kLp.rightMargin = UiKit.dp(ctx, 10);
                row.addView(keyCap, kLp);

                TextView desc = UiKit.text(ctx, group[i][1], 12.5f, UiKit.textBody(ctx), false);
                row.addView(desc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                box.addView(row);
            }
        }
        return box;
    }

    private String versionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Exception ignored) {
        }
        return "2.2";
    }
}

package com.shuatidazi.app;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** 关于页：软件名称、版本、功能简介与使用方法。 */
public class AboutActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));
        root.addView(UiKit.topBar(this, "ℹ️ 关于"));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, UiKit.dp(this, 24));

        LinearLayout info = UiKit.card(this);
        info.addView(UiKit.text(this, "刷题搭子", 24, UiKit.textMain(this), true));
        info.addView(UiKit.text(this, "版本 v" + versionName(), 13, UiKit.textSub(this), false), UiKit.matchWrap(this, 2));
        info.addView(UiKit.text(this,
                "截图提字 · 贴图穿透 · A-E印章与荧光笔 · 常用语 · 久坐与考场计时 · 英语点词生词本 · 倒数日",
                13.5f, UiKit.textMain(this), false), UiKit.matchWrap(this, 10));
        body.addView(info, UiKit.matchWrap(this, 0));

        LinearLayout usage = UiKit.card(this);
        usage.addView(UiKit.text(this, "快捷指南", 15, UiKit.textMain(this), true));
        usage.addView(UiKit.text(this,
                "• 区域截屏：外接键盘按 Alt + A、双击/长按桌面悬浮球，或下拉系统控制中心点击「区域截屏」快捷磁贴。\n"
                        + "• 常用语速插：单击悬浮球展开列表，或外接键盘按 Alt + Q 唤出后按数字键 1~9 直接上屏。\n"
                        + "• 贴图置顶：支持双击折叠贴边成小浮标、🔒 锁定触摸穿透对照做题，以及一键转 OCR 或图片标注。\n"
                        + "• 核对浮窗：支持原图对照、合并 PDF 硬换行、流式解析与原生朗读。\n"
                        + "• 英语学习：识别含英文题目时可点词选词、词根/长难句解析，并将词汇加入遮挡自测生词本。\n"
                        + "• 久坐与倒数日：设置每日专注目标，星标主目标考试并查看备考进度；模考剩 15 分钟轻提示涂卡。",
                13, UiKit.textSub(this), false), UiKit.matchWrap(this, 8));
        body.addView(usage, UiKit.matchWrap(this, 12));

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body, 680);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private String versionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Exception ignored) {
        }
        return "2.3";
    }
}

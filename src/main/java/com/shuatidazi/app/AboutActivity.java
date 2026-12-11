package com.shuatidazi.app;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** 关于页：软件名称、版本、功能简介与使用方法（支持深色护眼与平板大屏自适应）。 */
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
                "截图提字 · 贴图穿透 · 荧光与五选印章 · 英语点词朗读 · 常用语 · 久坐护脊 · 倒数日",
                13.5f, UiKit.textMain(this), false), UiKit.matchWrap(this, 10));
        body.addView(info, UiKit.matchWrap(this, 0));

        LinearLayout usage = UiKit.card(this);
        usage.addView(UiKit.text(this, "高效用法", 15, UiKit.textMain(this), true));
        usage.addView(UiKit.text(this,
                "• 区域截屏：外接键盘按 Alt+A、双击/长按桌面悬浮球，或下拉状态栏点击「区域截屏」快捷磁贴。\n"
                        + "• 常用语速插：悬浮球闲置 3 秒自动贴边半隐；键盘按 Alt+Q 唤出后按数字 1~9 直接插入光标。\n"
                        + "• 英语精学：核对浮窗含英文时自动出现点词、词汇/词根、长难句拆解、原生发音与生词速记本。\n"
                        + "• 贴图对照：贴图右上角支持折叠贴边、穿透锁定、一键转 OCR（T）与转标注（✎）。",
                13, UiKit.textSub(this), false), UiKit.matchWrap(this, 8));
        body.addView(usage, UiKit.matchWrap(this, 12));

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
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

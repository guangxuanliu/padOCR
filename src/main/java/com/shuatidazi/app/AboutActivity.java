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
        root.setBackgroundColor(Color.parseColor(UiKit.BG_PAGE));
        root.addView(UiKit.topBar(this, "ℹ️ 关于"));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, pad);
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout info = UiKit.card(this);
        info.addView(UiKit.text(this, "ShuatiBuddy", 24, UiKit.TEXT_MAIN, true));
        info.addView(UiKit.text(this, "版本 v" + versionName(), 13, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 2));
        info.addView(UiKit.text(this,
                "截图提字 · 选项遮挡 · 常用语 · 久坐提醒 · 倒数日", 13.5f, UiKit.TEXT_MAIN, false),
                UiKit.matchWrap(this, 10));
        body.addView(info, UiKit.matchWrap(this, 0));

        LinearLayout usage = UiKit.card(this);
        usage.addView(UiKit.text(this, "使用方法", 15, UiKit.TEXT_MAIN, true));
        usage.addView(UiKit.text(this,
                "在刷题 App 截图后，从系统截图预览点「分享」选择「ShuatiBuddy」；或在外接键盘上按 Alt + A 直接框选题目区域。",
                13, UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 6));
        body.addView(usage, UiKit.matchWrap(this, 12));

        setContentView(root);
    }

    private String versionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Exception ignored) {
        }
        return "2.0";
    }
}

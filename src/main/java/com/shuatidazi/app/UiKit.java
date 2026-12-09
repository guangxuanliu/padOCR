package com.shuatidazi.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** 各页面共用的 UI 小工具与文件读写工具（纯代码布局，无 XML 依赖）。 */
public final class UiKit {
    private UiKit() {}

    public static final String BG_PAGE = "#F1F5F9";
    public static final String TEXT_MAIN = "#0F172A";
    public static final String TEXT_SUB = "#64748B";
    public static final String BLUE = "#2563EB";
    public static final String GREEN = "#15803D";

    public static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable rounded(Context ctx, String fill, int radiusDp, String stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(fill));
        bg.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != null) bg.setStroke(dp(ctx, 1), Color.parseColor(stroke));
        return bg;
    }

    public static Button button(Context ctx, String text, String bgColor, String textColor) {
        Button btn = new Button(ctx);
        btn.setText(text);
        btn.setTextColor(Color.parseColor(textColor));
        btn.setTextSize(14);
        btn.setAllCaps(false);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setPadding(dp(ctx, 5), 0, dp(ctx, 5), 0);
        btn.setMinHeight(0);
        btn.setMinimumHeight(0);
        btn.setBackground(rounded(ctx, bgColor, 8, null));
        return btn;
    }

    /** 小号按钮（顶部栏等场景）。 */
    public static Button smallButton(Context ctx, String text, String bgColor, String textColor) {
        Button b = button(ctx, text, bgColor, textColor);
        b.setTextSize(12.5f);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(ctx, 10), 0, dp(ctx, 10), 0);
        return b;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams matchWrap(Context ctx, int topMarginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(ctx, topMarginDp);
        return p;
    }

    /** 白底圆角卡片容器（纵向）。 */
    public static LinearLayout card(Context ctx) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(ctx, "#FFFFFF", 14, "#E2E8F0"));
        int p = dp(ctx, 14);
        c.setPadding(p, p, p, p);
        return c;
    }

    public static TextView text(Context ctx, String s, float sp, String color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(Color.parseColor(color));
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    /** 标准顶栏：返回键 + 标题 + 可选右侧控件。 */
    public static LinearLayout topBar(final Activity act, String title, View... rightViews) {
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.WHITE);
        bar.setElevation(dp(act, 4));
        bar.setPadding(dp(act, 6), dp(act, 10), dp(act, 12), dp(act, 10));

        TextView back = text(act, "‹", 28, TEXT_MAIN, true);
        back.setPadding(dp(act, 12), 0, dp(act, 12), dp(act, 3));
        back.setOnClickListener(v -> act.finish());
        bar.addView(back);

        TextView tv = text(act, title, 17, TEXT_MAIN, true);
        bar.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (rightViews != null) {
            for (View v : rightViews) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 34));
                p.leftMargin = dp(act, 6);
                bar.addView(v, p);
            }
        }
        return bar;
    }

    // ---------------- 文件读写（SAF） ----------------

    public static void pickExportFile(Activity act, String fileName, String mime, int requestCode) {
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType(mime);
            intent.putExtra(Intent.EXTRA_TITLE, fileName);
            act.startActivityForResult(intent, requestCode);
        } catch (Exception e) {
            Toast.makeText(act, "❌ 无法打开文件选择器: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    public static void pickImportFile(Activity act, int requestCode) {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "*/*"});
            act.startActivityForResult(intent, requestCode);
        } catch (Exception e) {
            Toast.makeText(act, "❌ 无法打开文件选择器: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    public static String readText(Context ctx, Uri uri) throws Exception {
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new Exception("无法读取文件");
            BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append("\n");
            }
            return sb.toString();
        }
    }

    public static void writeText(Context ctx, Uri uri, String content) throws Exception {
        try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
            if (os == null) throw new Exception("无法写入文件");
            os.write(content.getBytes(StandardCharsets.UTF_8));
            os.flush();
        }
    }

    // ---------------- 统一导入导出弹窗 ----------------

    public interface TextCallback {
        void onText(String text);
    }

    /** 统一导出菜单：本地 JSON 文件 / 复制 JSON 到剪贴板。 */
    public static void showExportMenu(final Activity act, String title, final String fileName,
                                      final String jsonContent, final String copyToast, final int reqCode) {
        String[] options = {"💾 导出为本地 JSON 文件", "📋 复制 JSON 到剪贴板"};
        new AlertDialog.Builder(act)
                .setTitle(title)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        pickExportFile(act, fileName, "application/json", reqCode);
                    } else {
                        MainActivity.copyText(act, jsonContent, copyToast);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 统一导入菜单：本地 JSON 文件 / 剪贴板粘贴导入。 */
    public static void showImportMenu(final Activity act, String title, final int reqCode,
                                      final String pasteHint, final boolean jsonOnlyPrefill,
                                      final TextCallback onText) {
        String[] options = {"📂 从本地 JSON 文件导入", "📋 从剪贴板 / 文本粘贴导入"};
        new AlertDialog.Builder(act)
                .setTitle(title)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        pickImportFile(act, reqCode);
                    } else {
                        showPasteImportDialog(act, pasteHint, jsonOnlyPrefill, onText);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static void showPasteImportDialog(final Activity act, String hint,
                                              boolean jsonOnlyPrefill, final TextCallback onText) {
        final EditText et = new EditText(act);
        et.setMinLines(6);
        et.setMaxLines(12);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setHint(hint);

        try {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                    String clipText = clip.getItemAt(0).getText().toString().trim();
                    if (!clipText.isEmpty() && (!jsonOnlyPrefill || clipText.startsWith("{") || clipText.startsWith("["))) {
                        et.setText(clipText);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(act, 16);
        box.setPadding(pad, pad, pad, pad);
        box.addView(et, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(act)
                .setTitle("粘贴内容导入")
                .setView(box)
                .setPositiveButton("解析导入", (d, w) -> onText.onText(et.getText().toString()))
                .setNegativeButton("取消", null)
                .show();
    }

    /** 统一导入确认弹窗：右侧「覆盖替换」，左侧「追加合并」，统一交互与位置。 */
    public static void showImportConfirm(Activity act, String title, String summary,
                                         String overwriteDesc, String mergeDesc,
                                         final Runnable onOverwrite, final Runnable onMerge) {
        String msg = (summary == null || summary.isEmpty() ? "" : summary + "\n\n")
                + "• 覆盖替换：" + overwriteDesc + "\n"
                + "• 追加合并：" + mergeDesc;
        new AlertDialog.Builder(act)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton("覆盖替换", (d, w) -> onOverwrite.run())
                .setNeutralButton("追加合并", (d, w) -> onMerge.run())
                .setNegativeButton("取消", null)
                .show();
    }
}

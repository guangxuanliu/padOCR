package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

/** 各页面共用的 UI 小工具（纯代码布局，无 XML 依赖）。 */
public final class UiKit {
    private UiKit() {}

    public static final String BG_PAGE = "#F4F6F9";
    public static final String TEXT_MAIN = "#0F172A";
    public static final String TEXT_SUB = "#64748B";
    public static final String BLUE = "#2563EB";
    public static final String GREEN = "#15803D";
    public static final String BORDER = "#E2E8F0";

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
        btn.setPadding(dp(ctx, 10), 0, dp(ctx, 10), 0);
        btn.setMinHeight(0);
        btn.setMinimumHeight(0);
        btn.setStateListAnimator(null);
        btn.setBackground(rounded(ctx, bgColor, 10, null));
        return btn;
    }

    /** 轻量化描边胶囊按钮。 */
    public static Button pillButton(Context ctx, String text, String bgColor, String textColor, String strokeColor) {
        Button b = button(ctx, text, bgColor, textColor);
        b.setTextSize(12.5f);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0);
        b.setBackground(rounded(ctx, bgColor, 18, strokeColor));
        return b;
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

    /** 简洁圆角输入框。 */
    public static EditText input(Context ctx, String hint) {
        EditText et = new EditText(ctx);
        et.setSingleLine(true);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#94A3B8"));
        et.setTextColor(Color.parseColor(TEXT_MAIN));
        et.setTextSize(14f);
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setBackground(rounded(ctx, "#F8FAFC", 10, "#CBD5E1"));
        return et;
    }

    /** 现代轻量化开关控件。 */
    public static Switch toggle(Context ctx, boolean checked) {
        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{}
            };
            sw.setThumbTintList(new ColorStateList(states, new int[]{
                    Color.parseColor(BLUE), Color.parseColor("#FFFFFF")
            }));
            sw.setTrackTintList(new ColorStateList(states, new int[]{
                    Color.parseColor("#93C5FD"), Color.parseColor("#CBD5E1")
            }));
        }
        return sw;
    }

    /** 细分隔线。 */
    public static View hairline(Context ctx, int leftMarginDp) {
        View v = new View(ctx);
        v.setBackgroundColor(Color.parseColor("#F1F5F9"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1)));
        if (leftMarginDp > 0) lp.leftMargin = dp(ctx, leftMarginDp);
        v.setLayoutParams(lp);
        return v;
    }

    /** 轻量圆角透明底自定义弹窗容器（彻底摆脱黑底旧式 AlertDialog）。 */
    public static Dialog createCleanDialog(Context ctx, View contentView, boolean cancelable, float dimAmount) {
        Dialog dlg = new Dialog(ctx, android.R.style.Theme_DeviceDefault_Light_Dialog);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(contentView);
        dlg.setCancelable(cancelable);
        dlg.setCanceledOnTouchOutside(cancelable);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setDimAmount(dimAmount);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            win.setAttributes(lp);
        }
        return dlg;
    }

    /** 仿 PixPin 轻量悬浮加载胶囊（浅色磨砂感，带微弱阴影与可选取消按钮）。 */
    public static final class LoadingHud {
        public final Dialog dialog;
        private final TextView tvMsg;

        private LoadingHud(Dialog dialog, TextView tvMsg) {
            this.dialog = dialog;
            this.tvMsg = tvMsg;
        }

        public void setMessage(String msg) {
            if (tvMsg != null) tvMsg.setText(msg);
        }

        public boolean isShowing() {
            return dialog != null && dialog.isShowing();
        }

        public void dismiss() {
            if (dialog != null && dialog.isShowing()) {
                try {
                    dialog.dismiss();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public static LoadingHud showLoadingHud(Context ctx, String message, Runnable onCancel) {
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, onCancel != null ? 10 : 18), dp(ctx, 12));
        pill.setElevation(dp(ctx, 10));
        pill.setBackground(rounded(ctx, "#FAFFFFFF", 24, "#E2E8F0"));

        ProgressBar pb = new ProgressBar(ctx, null, android.R.attr.progressBarStyleSmall);
        pb.setIndeterminate(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            pb.setIndeterminateTintList(ColorStateList.valueOf(Color.parseColor(BLUE)));
        }
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18));
        pbLp.rightMargin = dp(ctx, 10);
        pill.addView(pb, pbLp);

        TextView tv = text(ctx, message, 13.5f, TEXT_MAIN, false);
        tv.setSingleLine(true);
        tv.setMaxWidth(dp(ctx, 240));
        pill.addView(tv);

        final Dialog dlg = createCleanDialog(ctx, pill, false, 0.14f);
        if (onCancel != null) {
            View sep = new View(ctx);
            sep.setBackgroundColor(Color.parseColor("#E2E8F0"));
            LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(Math.max(1, dp(ctx, 1)), dp(ctx, 16));
            sepLp.leftMargin = dp(ctx, 12);
            sepLp.rightMargin = dp(ctx, 4);
            pill.addView(sep, sepLp);

            TextView btnCancel = text(ctx, "✕", 14, "#64748B", false);
            btnCancel.setGravity(Gravity.CENTER);
            btnCancel.setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
            btnCancel.setOnClickListener(v -> {
                try {
                    dlg.dismiss();
                } catch (Exception ignored) {
                }
                onCancel.run();
            });
            pill.addView(btnCancel);
        }
        dlg.show();
        return new LoadingHud(dlg, tv);
    }

    /** 精致右下角缩放双斜线手柄（替代粗糙字符 ◢）。 */
    public static View createResizeGripView(Context ctx) {
        return new View(ctx) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                p.setColor(Color.parseColor("#94A3B8"));
                p.setStrokeWidth(Math.max(2f, dp(ctx, 1) * 1.4f));
                p.setStrokeCap(Paint.Cap.ROUND);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                int w = getWidth();
                int h = getHeight();
                int pad = dp(ctx, 6);
                int x2 = w - pad;
                int y2 = h - pad;
                int s1 = dp(ctx, 9);
                int s2 = dp(ctx, 4);
                canvas.drawLine(x2 - s1, y2, x2, y2 - s1, p);
                canvas.drawLine(x2 - s2, y2, x2, y2 - s2, p);
            }
        };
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
        bar.setElevation(dp(act, 2));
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
}

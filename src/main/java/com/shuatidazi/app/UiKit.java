package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** 各页面共用的 UI 小工具（纯代码布局，无 XML 依赖，支持全局深色护眼模式与平板横屏限宽适配）。 */
public final class UiKit {
    private UiKit() {}

    // 传统浅色常量（保留兼容）
    public static final String BG_PAGE = "#F4F6F9";
    public static final String TEXT_MAIN = "#0F172A";
    public static final String TEXT_SUB = "#64748B";
    public static final String BLUE = "#2563EB";
    public static final String GREEN = "#15803D";
    public static final String BORDER = "#E2E8F0";

    // 深色护眼模式偏好：0=跟随系统夜间模式（默认），1=浅色，2=深色护眼
    public static final String KEY_THEME_MODE = "ui_theme_mode";
    public static final int THEME_AUTO = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;

    public interface BoolCallback {
        void onChanged(boolean checked);
    }

    public static int getThemeMode(Context ctx) {
        if (ctx == null) return THEME_AUTO;
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        return sp.getInt(KEY_THEME_MODE, THEME_AUTO);
    }

    public static void setThemeMode(Context ctx, int mode) {
        if (ctx == null) return;
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_THEME_MODE, mode)
                .apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static String getThemeModeLabel(int mode) {
        if (mode == THEME_LIGHT) return "☀️ 浅色";
        if (mode == THEME_DARK) return "🌙 夜间";
        return "🌓 自动";
    }

    public static boolean isDark(Context ctx) {
        if (ctx == null) return false;
        int mode = getThemeMode(ctx);
        if (mode == THEME_DARK) return true;
        if (mode == THEME_LIGHT) return false;
        int nightMask = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return nightMask == Configuration.UI_MODE_NIGHT_YES;
    }

    // ---- 动态语义化配色 ----
    public static String bgPage(Context ctx) { return isDark(ctx) ? "#0B1120" : "#F4F6F9"; }
    public static String bgCard(Context ctx) { return isDark(ctx) ? "#1E293B" : "#FFFFFF"; }
    public static String bgSubtle(Context ctx) { return isDark(ctx) ? "#131C2E" : "#F8FAFC"; }
    public static String bgInput(Context ctx) { return isDark(ctx) ? "#0F172A" : "#F8FAFC"; }
    public static String bgPill(Context ctx) { return isDark(ctx) ? "#334155" : "#F1F5F9"; }
    public static String textMain(Context ctx) { return isDark(ctx) ? "#F1F5F9" : "#0F172A"; }
    public static String textSub(Context ctx) { return isDark(ctx) ? "#94A3B8" : "#64748B"; }
    public static String textMuted(Context ctx) { return isDark(ctx) ? "#64748B" : "#94A3B8"; }
    public static String border(Context ctx) { return isDark(ctx) ? "#334155" : "#E2E8F0"; }
    public static String inputBorder(Context ctx) { return isDark(ctx) ? "#475569" : "#CBD5E1"; }
    public static String hairlineColor(Context ctx) { return isDark(ctx) ? "#293548" : "#F1F5F9"; }

    public static String blue(Context ctx) { return isDark(ctx) ? "#3B82F6" : "#2563EB"; }
    public static String blueBg(Context ctx) { return isDark(ctx) ? "#172554" : "#EFF6FF"; }
    public static String bluePillBg(Context ctx) { return isDark(ctx) ? "#1E3A8A" : "#DBEAFE"; }
    public static String blueText(Context ctx) { return isDark(ctx) ? "#93C5FD" : "#1D4ED8"; }
    public static String blueStroke(Context ctx) { return isDark(ctx) ? "#1D4ED8" : "#BFDBFE"; }

    public static String green(Context ctx) { return isDark(ctx) ? "#4ADE80" : "#15803D"; }
    public static String greenBg(Context ctx) { return isDark(ctx) ? "#14532D" : "#DCFCE7"; }
    public static String greenStroke(Context ctx) { return isDark(ctx) ? "#166534" : "#BBF7D0"; }

    public static String redBg(Context ctx) { return isDark(ctx) ? "#450A0A" : "#FEF2F2"; }
    public static String redText(Context ctx) { return isDark(ctx) ? "#FCA5A5" : "#DC2626"; }
    public static String redStroke(Context ctx) { return isDark(ctx) ? "#7F1D1D" : "#FECACA"; }

    public static String amberBg(Context ctx) { return isDark(ctx) ? "#451A03" : "#FEF3C7"; }
    public static String amberText(Context ctx) { return isDark(ctx) ? "#FCD34D" : "#B45309"; }
    public static String amberStroke(Context ctx) { return isDark(ctx) ? "#78350F" : "#FDE68A"; }

    /** 统一设置 Activity 状态栏与导航栏背景及亮暗图标。 */
    public static void applyStatusBar(Activity act, boolean matchCardTopBar) {
        if (act == null || act.getWindow() == null) return;
        try {
            boolean dark = isDark(act);
            Window win = act.getWindow();
            int barColor = Color.parseColor(matchCardTopBar ? bgCard(act) : bgPage(act));
            win.setStatusBarColor(barColor);
            win.setNavigationBarColor(Color.parseColor(bgPage(act)));
            win.setBackgroundDrawable(new ColorDrawable(Color.parseColor(bgPage(act))));
            View decor = win.getDecorView();
            int vis = decor.getSystemUiVisibility();
            if (!dark) {
                vis |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vis |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            } else {
                vis &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vis &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            decor.setSystemUiVisibility(vis);
        } catch (Throwable ignored) {
        }
    }

    /** 当前窗口是否为平板宽屏（>= 700dp，适合首页双栏等宽布局）。 */
    public static boolean isWideTablet(Context ctx) {
        if (ctx == null) return false;
        float widthDp = ctx.getResources().getDisplayMetrics().widthPixels
                / Math.max(1f, ctx.getResources().getDisplayMetrics().density);
        return widthDp >= 700f;
    }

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

    /** 自适应深浅色的次级胶囊按钮。 */
    public static Button secondaryPill(Context ctx, String text) {
        return pillButton(ctx, text, bgPill(ctx), textMain(ctx), border(ctx));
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

    /** 简洁圆角单行输入框（自动适配夜间模式）。 */
    public static EditText input(Context ctx, String hint) {
        EditText et = new EditText(ctx);
        et.setSingleLine(true);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor(textMuted(ctx)));
        et.setTextColor(Color.parseColor(textMain(ctx)));
        et.setTextSize(14f);
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setBackground(rounded(ctx, bgInput(ctx), 10, inputBorder(ctx)));
        return et;
    }

    /** 简洁圆角多行输入框（自动适配夜间模式）。 */
    public static EditText multilineInput(Context ctx, String hint, int minLines) {
        EditText et = new EditText(ctx);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setSingleLine(false);
        et.setMinLines(Math.max(2, minLines));
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor(textMuted(ctx)));
        et.setTextColor(Color.parseColor(textMain(ctx)));
        et.setTextSize(14f);
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setBackground(rounded(ctx, bgInput(ctx), 10, inputBorder(ctx)));
        return et;
    }

    /** 现代轻量化开关控件。 */
    public static Switch toggle(Context ctx, boolean checked) {
        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        boolean dark = isDark(ctx);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{}
            };
            sw.setThumbTintList(new ColorStateList(states, new int[]{
                    Color.parseColor(blue(ctx)),
                    Color.parseColor(dark ? "#CBD5E1" : "#FFFFFF")
            }));
            sw.setTrackTintList(new ColorStateList(states, new int[]{
                    Color.parseColor(dark ? "#1E40AF" : "#93C5FD"),
                    Color.parseColor(dark ? "#475569" : "#CBD5E1")
            }));
        }
        return sw;
    }

    /** 统一风格的标题+副标题+右侧现代开关行，返回内部的 Switch 实例。 */
    public static Switch addSwitchRow(LinearLayout parent, Context ctx, String title, String sub,
                                      boolean init, final BoolCallback cb) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(ctx, 10), 0, dp(ctx, 10));

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(text(ctx, title, 14.5f, textMain(ctx), true));
        if (sub != null && !sub.isEmpty()) {
            left.addView(text(ctx, sub, 11.5f, textSub(ctx), false), matchWrap(ctx, 2));
        }
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lLp.rightMargin = dp(ctx, 10);
        row.addView(left, lLp);

        final Switch sw = toggle(ctx, init);
        sw.setOnCheckedChangeListener((b, isChecked) -> {
            if (cb != null) cb.onChanged(isChecked);
        });
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        row.addView(sw);
        parent.addView(row);
        return sw;
    }

    /** 细分隔线。 */
    public static View hairline(Context ctx, int leftMarginDp) {
        View v = new View(ctx);
        v.setBackgroundColor(Color.parseColor(hairlineColor(ctx)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1)));
        if (leftMarginDp > 0) lp.leftMargin = dp(ctx, leftMarginDp);
        v.setLayoutParams(lp);
        return v;
    }

    /** 轻量圆角透明底自定义弹窗容器（彻底摆脱旧式系统 AlertDialog）。 */
    public static Dialog createCleanDialog(Context ctx, View contentView, boolean cancelable, float dimAmount) {
        int theme = isDark(ctx)
                ? android.R.style.Theme_DeviceDefault_Dialog
                : android.R.style.Theme_DeviceDefault_Light_Dialog;
        Dialog dlg = new Dialog(ctx, theme);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(contentView);
        dlg.setCancelable(cancelable);
        dlg.setCanceledOnTouchOutside(cancelable);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setDimAmount(isDark(ctx) ? Math.max(dimAmount, 0.48f) : dimAmount);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            win.setAttributes(lp);
        }
        return dlg;
    }

    /** 创建标准圆角弹窗卡片容器（限最大宽度，平板上不会过宽或过窄）。 */
    public static LinearLayout dialogCard(Context ctx, int minWidthDp) {
        MaxWidthLinearLayout card = new MaxWidthLinearLayout(ctx, dp(ctx, 440));
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(ctx, bgCard(ctx), 16, border(ctx)));
        card.setElevation(dp(ctx, 12));
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        card.setMinimumWidth(Math.min(dp(ctx, minWidthDp), screenW - dp(ctx, 32)));
        card.setPadding(dp(ctx, 18), dp(ctx, 16), dp(ctx, 18), dp(ctx, 14));
        return card;
    }

    /** 统一风格的轻量确认弹窗（替代各页面残留的 AlertDialog）。 */
    public static void showConfirmDialog(Context ctx, String title, String message,
                                         String okText, boolean danger, final Runnable onConfirm) {
        LinearLayout card = dialogCard(ctx, 300);
        card.addView(text(ctx, title, 15.5f, textMain(ctx), true));
        if (message != null && !message.isEmpty()) {
            TextView tvMsg = text(ctx, message, 13.5f, textSub(ctx), false);
            tvMsg.setLineSpacing(dp(ctx, 2), 1.15f);
            card.addView(tvMsg, matchWrap(ctx, 8));
        }

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        final Dialog[] ref = new Dialog[1];
        Button btnCancel = secondaryPill(ctx, "取消");
        btnCancel.setOnClickListener(v -> {
            if (ref[0] != null) ref[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 34));
        cLp.rightMargin = dp(ctx, 8);
        actions.addView(btnCancel, cLp);

        Button btnOk = pillButton(ctx, okText, danger ? "#DC2626" : blue(ctx), "#FFFFFF", null);
        btnOk.setOnClickListener(v -> {
            if (ref[0] != null) ref[0].dismiss();
            if (onConfirm != null) onConfirm.run();
        });
        actions.addView(btnOk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 34)));

        card.addView(actions, matchWrap(ctx, 16));
        Dialog dlg = createCleanDialog(ctx, card, true, 0.28f);
        ref[0] = dlg;
        dlg.show();
    }

    /** 平板大屏友好的居中限宽滚动容器（宽度超过 maxWidthDp 时自动居中留白）。 */
    public static ScrollView wrapResponsiveScroll(Context ctx, View content, int maxWidthDp) {
        ScrollView sv = new ScrollView(ctx);
        sv.setFillViewport(true);
        sv.setBackgroundColor(Color.parseColor(bgPage(ctx)));

        FrameLayout outer = new FrameLayout(ctx);
        MaxWidthFrame holder = new MaxWidthFrame(ctx, dp(ctx, maxWidthDp));
        holder.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams hLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        outer.addView(holder, hLp);

        sv.addView(outer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private static final class MaxWidthFrame extends FrameLayout {
        private final int maxW;

        MaxWidthFrame(Context ctx, int maxW) {
            super(ctx);
            this.maxW = maxW;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int mode = MeasureSpec.getMode(widthMeasureSpec);
            int size = MeasureSpec.getSize(widthMeasureSpec);
            if (maxW > 0 && (mode == MeasureSpec.EXACTLY || mode == MeasureSpec.AT_MOST) && size > maxW) {
                widthMeasureSpec = MeasureSpec.makeMeasureSpec(maxW, mode);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    private static final class MaxWidthLinearLayout extends LinearLayout {
        private final int maxW;

        MaxWidthLinearLayout(Context ctx, int maxW) {
            super(ctx);
            this.maxW = maxW;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int mode = MeasureSpec.getMode(widthMeasureSpec);
            int size = MeasureSpec.getSize(widthMeasureSpec);
            if (maxW > 0 && (mode == MeasureSpec.EXACTLY || mode == MeasureSpec.AT_MOST) && size > maxW) {
                widthMeasureSpec = MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    /** 极简圆角水平细进度条（用于每日专注目标、倒数日备考周期进度）。 */
    public static final class SlimProgressBar extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float progress = 0f;

        public SlimProgressBar(Context ctx, String trackHex, String fillHex, float progress) {
            super(ctx);
            trackPaint.setStyle(Paint.Style.FILL);
            fillPaint.setStyle(Paint.Style.FILL);
            setColorsAndProgress(trackHex, fillHex, progress);
        }

        public void setColorsAndProgress(String trackHex, String fillHex, float p) {
            trackPaint.setColor(Color.parseColor(trackHex));
            fillPaint.setColor(Color.parseColor(fillHex));
            this.progress = Math.max(0f, Math.min(1f, p));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h * 0.5f;
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, r, r, trackPaint);
            if (progress > 0f) {
                float fw = Math.max(h, w * progress);
                rect.set(0, 0, Math.min(w, fw), h);
                canvas.drawRoundRect(rect, r, r, fillPaint);
            }
        }
    }

    /** 仿 PixPin 轻量悬浮加载胶囊（带微弱阴影与可选取消按钮，自适应深浅色）。 */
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
        boolean dark = isDark(ctx);
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, onCancel != null ? 10 : 18), dp(ctx, 12));
        pill.setElevation(dp(ctx, 10));
        pill.setBackground(rounded(ctx, dark ? "#F21E293B" : "#FAFFFFFF", 24, border(ctx)));

        ProgressBar pb = new ProgressBar(ctx, null, android.R.attr.progressBarStyleSmall);
        pb.setIndeterminate(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            pb.setIndeterminateTintList(ColorStateList.valueOf(Color.parseColor(blue(ctx))));
        }
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18));
        pbLp.rightMargin = dp(ctx, 10);
        pill.addView(pb, pbLp);

        TextView tv = text(ctx, message, 13.5f, textMain(ctx), false);
        tv.setSingleLine(true);
        tv.setMaxWidth(dp(ctx, 240));
        pill.addView(tv);

        final Dialog dlg = createCleanDialog(ctx, pill, false, 0.14f);
        if (onCancel != null) {
            View sep = new View(ctx);
            sep.setBackgroundColor(Color.parseColor(border(ctx)));
            LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(Math.max(1, dp(ctx, 1)), dp(ctx, 16));
            sepLp.leftMargin = dp(ctx, 12);
            sepLp.rightMargin = dp(ctx, 4);
            pill.addView(sep, sepLp);

            TextView btnCancel = text(ctx, "✕", 14, textSub(ctx), false);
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

    /** 精致右下角缩放双斜线手柄。 */
    public static View createResizeGripView(Context ctx) {
        return new View(ctx) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                p.setColor(Color.parseColor(isDark(ctx) ? "#64748B" : "#94A3B8"));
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

    /** 圆角卡片容器（纵向，自动适配夜间模式）。 */
    public static LinearLayout card(Context ctx) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(ctx, bgCard(ctx), 14, border(ctx)));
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

    /** 标准顶栏：返回键 + 标题 + 可选右侧控件（同时自动适配状态栏深浅色）。 */
    public static LinearLayout topBar(final Activity act, String title, View... rightViews) {
        applyStatusBar(act, true);
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor(bgCard(act)));
        bar.setElevation(dp(act, 2));
        bar.setPadding(dp(act, 6), dp(act, 10), dp(act, 12), dp(act, 10));

        TextView back = text(act, "‹", 28, textMain(act), true);
        back.setPadding(dp(act, 12), 0, dp(act, 12), dp(act, 3));
        back.setOnClickListener(v -> act.finish());
        bar.addView(back);

        TextView tv = text(act, title, 17, textMain(act), true);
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

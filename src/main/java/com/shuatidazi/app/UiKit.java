package com.shuatidazi.app;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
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

/** 各页面共用的 UI 小工具（纯代码布局，支持深色护眼模式与平板大屏自适应）。 */
public final class UiKit {
    private UiKit() {}

    public static final String BG_PAGE = "#F4F6F9";
    public static final String TEXT_MAIN = "#0F172A";
    public static final String TEXT_SUB = "#64748B";
    public static final String BLUE = "#2563EB";
    public static final String GREEN = "#15803D";
    public static final String BORDER = "#E2E8F0";

    // ---------------- 深色护眼模式动态色板 ----------------

    public static boolean isDark(Context ctx) {
        if (ctx == null) return false;
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    public static Context themedOverlayContext(Context ctx) {
        Context app = ctx.getApplicationContext();
        int theme = isDark(app)
                ? android.R.style.Theme_DeviceDefault
                : android.R.style.Theme_DeviceDefault_Light;
        return new ContextThemeWrapper(app, theme);
    }

    public static String bgPage(Context ctx) { return isDark(ctx) ? "#0B1120" : "#F4F6F9"; }
    public static String bgCard(Context ctx) { return isDark(ctx) ? "#162032" : "#FFFFFF"; }
    public static String bgSurface(Context ctx) { return isDark(ctx) ? "#0F172A" : "#F8FAFC"; }
    public static String bgSubtle(Context ctx) { return isDark(ctx) ? "#1E293B" : "#F1F5F9"; }
    public static String bgHeader(Context ctx) { return isDark(ctx) ? "#111A2B" : "#FAFBFC"; }
    public static String textMain(Context ctx) { return isDark(ctx) ? "#F1F5F9" : "#0F172A"; }
    public static String textBody(Context ctx) { return isDark(ctx) ? "#CBD5E1" : "#334155"; }
    public static String textSub(Context ctx) { return isDark(ctx) ? "#94A3B8" : "#64748B"; }
    public static String textMuted(Context ctx) { return isDark(ctx) ? "#64748B" : "#94A3B8"; }
    public static String border(Context ctx) { return isDark(ctx) ? "#283548" : "#E2E8F0"; }
    public static String inputBorder(Context ctx) { return isDark(ctx) ? "#334155" : "#CBD5E1"; }
    public static String hairlineColor(Context ctx) { return isDark(ctx) ? "#1E293B" : "#F1F5F9"; }
    public static String blueText(Context ctx) { return isDark(ctx) ? "#60A5FA" : "#2563EB"; }
    public static String blueSoftBg(Context ctx) { return isDark(ctx) ? "#172554" : "#EFF6FF"; }
    public static String blueSoftStroke(Context ctx) { return isDark(ctx) ? "#1E40AF" : "#BFDBFE"; }
    public static String bluePillBg(Context ctx) { return isDark(ctx) ? "#1E3A8A" : "#DBEAFE"; }
    public static String bluePillText(Context ctx) { return isDark(ctx) ? "#BFDBFE" : "#1D4ED8"; }
    public static String greenText(Context ctx) { return isDark(ctx) ? "#4ADE80" : "#15803D"; }
    public static String greenSoftBg(Context ctx) { return isDark(ctx) ? "#052E16" : "#DCFCE7"; }
    public static String greenSoftStroke(Context ctx) { return isDark(ctx) ? "#166534" : "#BBF7D0"; }
    public static String amberText(Context ctx) { return isDark(ctx) ? "#FCD34D" : "#B45309"; }
    public static String amberSoftBg(Context ctx) { return isDark(ctx) ? "#33220B" : "#FFFBEB"; }
    public static String amberSoftStroke(Context ctx) { return isDark(ctx) ? "#78350F" : "#FDE68A"; }
    public static String redText(Context ctx) { return isDark(ctx) ? "#FCA5A5" : "#B91C1C"; }
    public static String redSoftBg(Context ctx) { return isDark(ctx) ? "#3B1219" : "#FEF2F2"; }
    public static String redSoftStroke(Context ctx) { return isDark(ctx) ? "#7F1D1D" : "#FECACA"; }
    public static String violetText(Context ctx) { return isDark(ctx) ? "#C4B5FD" : "#7C3AED"; }
    public static String violetSoftBg(Context ctx) { return isDark(ctx) ? "#2E1065" : "#F5F3FF"; }
    public static String cyanText(Context ctx) { return isDark(ctx) ? "#67E8F9" : "#0891B2"; }
    public static String cyanSoftBg(Context ctx) { return isDark(ctx) ? "#083344" : "#ECFEFF"; }
    public static String roseText(Context ctx) { return isDark(ctx) ? "#FDA4AF" : "#E11D48"; }
    public static String roseSoftBg(Context ctx) { return isDark(ctx) ? "#4C0519" : "#FFF1F2"; }

    /** 按用户偏好同步当前任务是否在系统多任务列表（最近任务）中隐藏，减少清理后台时误杀无障碍与悬浮球。 */
    public static void syncRecentsVisibility(Activity act) {
        if (act == null) return;
        try {
            boolean hide = act.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                    .getBoolean(MainActivity.KEY_HIDE_FROM_RECENTS, false);
            ActivityManager am = (ActivityManager) act.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return;
            int myTaskId = act.getTaskId();
            java.util.List<ActivityManager.AppTask> tasks = am.getAppTasks();
            if (tasks == null) return;
            for (ActivityManager.AppTask task : tasks) {
                if (task == null) continue;
                ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                if (info == null) continue;
                @SuppressWarnings("deprecation")
                int tid = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ? info.taskId : info.id;
                if (tid == myTaskId) {
                    task.setExcludeFromRecents(hide);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 统一状态栏/导航栏底色与文字明暗（同时同步后台多任务卡片显示策略）。 */
    public static void applySystemBars(Activity act) {
        applySystemBars(act, bgCard(act));
    }

    /** 统一状态栏（可自定义底色，如首页与 bgPage 融为一体）与导航栏明暗。 */
    public static void applySystemBars(Activity act, String statusBarHex) {
        if (act == null || act.getWindow() == null) return;
        syncRecentsVisibility(act);
        Window win = act.getWindow();
        boolean dark = isDark(act);
        try {
            win.setStatusBarColor(Color.parseColor(statusBarHex));
            win.setNavigationBarColor(Color.parseColor(bgPage(act)));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                View decor = win.getDecorView();
                int flags = decor.getSystemUiVisibility();
                if (dark) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                } else {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (dark) {
                        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    } else {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                }
                decor.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 屏幕尺寸与平板大屏自适应 ----------------

    public static int screenWidthDp(Context ctx) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return Math.round(dm.widthPixels / Math.max(0.5f, dm.density));
    }

    public static boolean isWideScreen(Context ctx) {
        return screenWidthDp(ctx) > 600;
    }

    public static boolean isTabletLandscape(Context ctx) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int wDp = screenWidthDp(ctx);
        return (dm.widthPixels > dm.heightPixels && wDp >= 720) || wDp >= 840;
    }

    /** 将页面内容包在 ScrollView 中，并在宽屏/分屏/小窗变化时动态限宽居中（避免 configChanges 场景定宽裁切）。 */
    public static ScrollView wrapResponsiveScroll(final Context ctx, View body, final int maxWidthDp) {
        ScrollView sv = new ScrollView(ctx);
        sv.setBackgroundColor(Color.parseColor(bgPage(ctx)));
        sv.setFillViewport(true);
        FrameLayout holder = new FrameLayout(ctx) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxPx = dp(getContext(), maxWidthDp);
                int avail = MeasureSpec.getSize(widthMeasureSpec);
                int mode = MeasureSpec.getMode(widthMeasureSpec);
                if (getChildCount() > 0) {
                    View child = getChildAt(0);
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) child.getLayoutParams();
                    int targetW = (mode != MeasureSpec.UNSPECIFIED && avail > maxPx)
                            ? maxPx
                            : ViewGroup.LayoutParams.MATCH_PARENT;
                    if (lp.width != targetW) {
                        lp.width = targetW;
                    }
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.gravity = Gravity.CENTER_HORIZONTAL;
        holder.addView(body, flp);
        sv.addView(holder, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    public static ScrollView wrapResponsiveScroll(Context ctx, View body) {
        return wrapResponsiveScroll(ctx, body, 680);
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

    /** 统一触摸/电容笔按压水波纹反馈（minSdk 24，原生 RippleDrawable）。 */
    public static Drawable rippleBg(Context ctx, Drawable content, int radiusDp) {
        return rippleBg(ctx, content, radiusDp, false);
    }

    public static Drawable rippleBg(Context ctx, Drawable content, int radiusDp, boolean lightRipple) {
        int rippleColor = Color.parseColor(lightRipple
                ? "#33FFFFFF"
                : (isDark(ctx) ? "#2994A3B8" : "#160F172A"));
        Drawable mask = rounded(ctx, "#FFFFFF", radiusDp, null);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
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
        boolean lightRipple = "#FFFFFF".equalsIgnoreCase(textColor);
        btn.setBackground(rippleBg(ctx, rounded(ctx, bgColor, 10, null), 10, lightRipple));
        return btn;
    }

    /** 轻量化描边胶囊按钮。 */
    public static Button pillButton(Context ctx, String text, String bgColor, String textColor, String strokeColor) {
        Button b = button(ctx, text, bgColor, textColor);
        b.setTextSize(12.5f);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0);
        boolean lightRipple = "#FFFFFF".equalsIgnoreCase(textColor);
        b.setBackground(rippleBg(ctx, rounded(ctx, bgColor, 18, strokeColor), 18, lightRipple));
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

    /** 简洁圆角单行输入框（自动适配深浅色）。 */
    public static EditText input(Context ctx, String hint) {
        EditText et = new EditText(ctx);
        et.setSingleLine(true);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor(textMuted(ctx)));
        et.setTextColor(Color.parseColor(textMain(ctx)));
        et.setTextSize(14f);
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setBackground(rounded(ctx, bgSurface(ctx), 10, inputBorder(ctx)));
        return et;
    }

    /** 简洁圆角多行输入框（自动适配深浅色）。 */
    public static EditText multilineInput(Context ctx, String hint, int minLines) {
        EditText et = new EditText(ctx);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setSingleLine(false);
        et.setMinLines(minLines);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor(textMuted(ctx)));
        et.setTextColor(Color.parseColor(textMain(ctx)));
        et.setTextSize(14f);
        et.setLineSpacing(dp(ctx, 2), 1.15f);
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setBackground(rounded(ctx, bgSurface(ctx), 10, inputBorder(ctx)));
        return et;
    }

    /** 现代轻量化开关控件。 */
    public static Switch toggle(Context ctx, boolean checked) {
        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            boolean dark = isDark(ctx);
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{}
            };
            sw.setThumbTintList(new ColorStateList(states, new int[]{
                    Color.parseColor(dark ? "#60A5FA" : BLUE),
                    Color.parseColor(dark ? "#CBD5E1" : "#FFFFFF")
            }));
            sw.setTrackTintList(new ColorStateList(states, new int[]{
                    Color.parseColor(dark ? "#1E40AF" : "#93C5FD"),
                    Color.parseColor(dark ? "#334155" : "#CBD5E1")
            }));
        }
        return sw;
    }

    public interface SwitchChangeListener {
        void onChanged(boolean checked);
    }

    /** 统一风格的左右开关设置行（左侧标题+副标题，右侧 UiKit.toggle）。 */
    public static Switch addSwitchRow(Context ctx, LinearLayout parent, String title, String sub,
                                      boolean checked, final SwitchChangeListener listener) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(ctx, 10), 0, dp(ctx, 10));

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(text(ctx, title, 14f, textMain(ctx), true));
        if (sub != null && !sub.isEmpty()) {
            left.addView(text(ctx, sub, 11.5f, textSub(ctx), false), matchWrap(ctx, 2));
        }
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lLp.rightMargin = dp(ctx, 10);
        row.addView(left, lLp);

        final Switch sw = toggle(ctx, checked);
        sw.setOnCheckedChangeListener((b, isChecked) -> {
            if (listener != null) listener.onChanged(isChecked);
        });
        row.addView(sw);
        row.setBackground(rippleBg(ctx, null, 8));
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        parent.addView(row);
        return sw;
    }

    /** 细分隔线。 */
    public static View hairline(Context ctx, int leftMarginDp) {
        View v = new View(ctx);
        v.setBackgroundColor(Color.parseColor(hairlineColor(ctx)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1)));
        if (leftMarginDp > 0) lp.leftMargin = dp(ctx, leftMarginDp);
        v.setLayoutParams(lp);
        return v;
    }

    /** 标准弹窗卡片容器（自动适配深浅色圆角与阴影）。 */
    public static LinearLayout createDialogCard(Context ctx, int minWidthDp) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(ctx, bgCard(ctx), 16, border(ctx)));
        card.setElevation(dp(ctx, 12));
        int maxW = Math.max(dp(ctx, 280), ctx.getResources().getDisplayMetrics().widthPixels - dp(ctx, 36));
        card.setMinimumWidth(Math.min(dp(ctx, minWidthDp), maxW));
        card.setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14));
        return card;
    }

    /** 轻量圆角透明底自定义弹窗容器（彻底摆脱黑底旧式 AlertDialog）。 */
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
            win.setDimAmount(dimAmount);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            win.setAttributes(lp);
        }
        return dlg;
    }

    /** 统一风格的确认弹窗。 */
    public static Dialog showConfirmDialog(Context ctx, String title, String message,
                                           String positiveText, boolean danger, final Runnable onConfirm) {
        LinearLayout card = createDialogCard(ctx, 300);
        card.addView(text(ctx, title, 15.5f, textMain(ctx), true));
        if (message != null && !message.isEmpty()) {
            card.addView(text(ctx, message, 13f, textSub(ctx), false), matchWrap(ctx, 8));
        }

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        final Dialog[] dlgRef = new Dialog[1];
        Button btnCancel = pillButton(ctx, "取消", bgSubtle(ctx), textBody(ctx), border(ctx));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 34));
        cLp.rightMargin = dp(ctx, 8);
        actions.addView(btnCancel, cLp);

        Button btnOk = pillButton(ctx, positiveText, danger ? "#DC2626" : BLUE, "#FFFFFF", null);
        btnOk.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            if (onConfirm != null) onConfirm.run();
        });
        actions.addView(btnOk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 34)));

        card.addView(actions, matchWrap(ctx, 16));
        Dialog dlg = createCleanDialog(ctx, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
        return dlg;
    }

    public interface OnOptionPicked {
        void onPicked(int index);
    }

    /** 统一风格的列表选择弹窗。 */
    public static Dialog showOptionListDialog(Context ctx, String title, String[] items,
                                              String[] subs, final OnOptionPicked onPicked) {
        LinearLayout card = createDialogCard(ctx, 300);
        card.addView(text(ctx, title, 15.5f, textMain(ctx), true));

        final Dialog[] dlgRef = new Dialog[1];
        ScrollView sv = new ScrollView(ctx);
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);

        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
            row.setBackground(rippleBg(ctx, rounded(ctx, bgSurface(ctx), 10, border(ctx)), 10));
            row.setOnClickListener(v -> {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                if (onPicked != null) onPicked.onPicked(idx);
            });

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(text(ctx, items[i], 14f, textMain(ctx), true));
            if (subs != null && i < subs.length && subs[i] != null && !subs[i].isEmpty()) {
                col.addView(text(ctx, subs[i], 11.5f, textSub(ctx), false), matchWrap(ctx, 2));
            }
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(text(ctx, "›", 18f, textMuted(ctx), false));

            list.addView(row, matchWrap(ctx, i == 0 ? 10 : 6));
        }

        card.addView(sv, matchWrap(ctx, 2));

        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        Button btnCancel = pillButton(ctx, "取消", bgSubtle(ctx), textBody(ctx), border(ctx));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        footer.addView(btnCancel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 34)));
        card.addView(footer, matchWrap(ctx, 12));

        Dialog dlg = createCleanDialog(ctx, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
        return dlg;
    }

    /** 仿 PixPin 轻量悬浮加载胶囊（浅/深色磨砂感，带微弱阴影与可选取消按钮）。 */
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

    private static Dialog activeCancelableHud;
    private static Runnable activeCancelableHudAction;

    /** 供无障碍服务全局拦截 Esc：若有可取消的“识别中”提示则取消并返回 true。 */
    public static boolean cancelActiveLoadingHud() {
        Dialog d = activeCancelableHud;
        Runnable r = activeCancelableHudAction;
        if (d == null || r == null || !d.isShowing()) {
            activeCancelableHud = null;
            activeCancelableHudAction = null;
            return false;
        }
        activeCancelableHud = null;
        activeCancelableHudAction = null;
        try {
            d.dismiss();
        } catch (Exception ignored) {
        }
        r.run();
        return true;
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
            pb.setIndeterminateTintList(ColorStateList.valueOf(Color.parseColor(blueText(ctx))));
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

            activeCancelableHud = dlg;
            activeCancelableHudAction = onCancel;
            dlg.setOnDismissListener(d -> {
                if (activeCancelableHud == d) {
                    activeCancelableHud = null;
                    activeCancelableHudAction = null;
                }
            });
            // Esc / 返回键与 ✕ 等效：取消识别
            dlg.setOnKeyListener((d, keyCode, event) -> {
                if (keyCode == android.view.KeyEvent.KEYCODE_ESCAPE
                        || keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                    if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                        try {
                            d.dismiss();
                        } catch (Exception ignored) {
                        }
                        onCancel.run();
                    }
                    return true;
                }
                return false;
            });
        }
        dlg.show();
        return new LoadingHud(dlg, tv);
    }

    /** 精致右下角缩放双斜线手柄（替代粗糙字符 ◢）。 */
    public static View createResizeGripView(Context ctx) {
        return new View(ctx) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                p.setColor(Color.parseColor(textMuted(ctx)));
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

    /** 圆角卡片容器（纵向，自动适配深浅色）。 */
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

    /** 标准顶栏：返回键 + 标题 + 可选右侧控件（自动适配深浅色）。 */
    public static LinearLayout topBar(final Activity act, String title, View... rightViews) {
        applySystemBars(act);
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

    /** 在弹窗卡片中追加「查看免费模型列表 ↗」链接；该渠道无可靠链接时不显示。 */
    public static void addFreeModelsLink(final Context ctx, LinearLayout card, String baseUrl) {
        final String url = com.shuatidazi.app.model.ModelPricing.freeListUrl(baseUrl);
        if (url == null) return;
        TextView link = text(ctx, "查看该渠道免费模型列表 ↗", 12f, BLUE, false);
        link.setPadding(0, dp(ctx, 4), 0, dp(ctx, 4));
        link.setOnClickListener(v -> {
            try {
                android.content.Intent it = new android.content.Intent(
                        android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url));
                it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
            } catch (Exception e) {
                android.widget.Toast.makeText(ctx, "无法打开浏览器，链接：" + url,
                        android.widget.Toast.LENGTH_LONG).show();
            }
        });
        card.addView(link, matchWrap(ctx, 2));
    }

    // ---------------- 纯原生矢量图标徽章（零依赖、跨 ROM 视觉统一） ----------------

    public static final int ICON_OCR = 1;
    public static final int ICON_SPARKLE = 2;
    public static final int ICON_CHAT_PHRASE = 3;
    public static final int ICON_BOOK = 4;
    public static final int ICON_HEALTH_CLOCK = 5;
    public static final int ICON_TARGET_CAL = 6;
    public static final int ICON_CURVE_CAL = 7;
    public static final int ICON_INFO = 8;
    public static final int ICON_GALLERY = 9;
    public static final int ICON_HISTORY = 10;
    public static final int ICON_CLEAN = 11;
    public static final int ICON_STOPWATCH = 12;
    public static final int ICON_KEYBOARD = 13;
    public static final int ICON_CROP_SHOT = 14;
    public static final int ICON_SHIELD_OK = 15;
    public static final int ICON_PROMPT_TUNE = 16;
    public static final int ICON_SHARE = 17;
    public static final int ICON_COPY = 18;

    /** 带圆角柔和底色的矢量图标徽章（固定宽高 sizeDp × sizeDp）。 */
    public static View iconBadge(final Context ctx, final int iconType, String bgHex,
                                 final String fgHex, int sizeDp, int radiusDp) {
        final int sizePx = dp(ctx, sizeDp);
        final float strokePx = Math.max(1.8f, dp(ctx, 1) * 1.75f);
        View v = new View(ctx) {
            private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                int fg = Color.parseColor(fgHex);
                stroke.setColor(fg);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(strokePx);
                stroke.setStrokeCap(Paint.Cap.ROUND);
                stroke.setStrokeJoin(Paint.Join.ROUND);
                fill.setColor(fg);
                fill.setStyle(Paint.Style.FILL);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float cx = getWidth() * 0.5f;
                float cy = getHeight() * 0.5f;
                float r = Math.min(getWidth(), getHeight()) * 0.27f;
                drawVectorIcon(canvas, cx, cy, r, iconType, stroke, fill);
            }
        };
        v.setBackground(rounded(ctx, bgHex, radiusDp, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sizePx, sizePx);
        v.setLayoutParams(lp);
        return v;
    }

    /** 胶囊按钮/文字内联轻量矢量图标（已预设 bounds）。 */
    public static Drawable inlineIconDrawable(final Context ctx, final int iconType,
                                              final String fgHex, final int sizeDp) {
        final int px = dp(ctx, sizeDp);
        final float strokePx = Math.max(1.4f, dp(ctx, 1) * 1.45f);
        Drawable d = new Drawable() {
            private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                int fg = Color.parseColor(fgHex);
                stroke.setColor(fg);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(strokePx);
                stroke.setStrokeCap(Paint.Cap.ROUND);
                stroke.setStrokeJoin(Paint.Join.ROUND);
                fill.setColor(fg);
                fill.setStyle(Paint.Style.FILL);
            }

            @Override
            public void draw(Canvas canvas) {
                android.graphics.Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float r = Math.min(b.width(), b.height()) * 0.38f;
                drawVectorIcon(canvas, cx, cy, r, iconType, stroke, fill);
            }

            @Override
            public void setAlpha(int alpha) {
                stroke.setAlpha(alpha);
                fill.setAlpha(alpha);
            }

            @Override
            public void setColorFilter(ColorFilter colorFilter) {
                stroke.setColorFilter(colorFilter);
                fill.setColorFilter(colorFilter);
            }

            @Override
            @SuppressWarnings("deprecation")
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }

            @Override
            public int getIntrinsicWidth() {
                return px;
            }

            @Override
            public int getIntrinsicHeight() {
                return px;
            }
        };
        d.setBounds(0, 0, px, px);
        return d;
    }

    private static void drawVectorIcon(Canvas c, float cx, float cy, float r,
                                       int iconType, Paint s, Paint f) {
        float sw = s.getStrokeWidth();
        switch (iconType) {
            case ICON_OCR: {
                float k = r * 0.45f;
                // 四个取景角框
                Path p = new Path();
                p.moveTo(cx - r, cy - r + k); p.lineTo(cx - r, cy - r); p.lineTo(cx - r + k, cy - r);
                p.moveTo(cx + r - k, cy - r); p.lineTo(cx + r, cy - r); p.lineTo(cx + r, cy - r + k);
                p.moveTo(cx - r, cy + r - k); p.lineTo(cx - r, cy + r); p.lineTo(cx - r + k, cy + r);
                p.moveTo(cx + r - k, cy + r); p.lineTo(cx + r, cy + r); p.lineTo(cx + r, cy + r - k);
                // 中央 T
                p.moveTo(cx - r * 0.42f, cy - r * 0.36f); p.lineTo(cx + r * 0.42f, cy - r * 0.36f);
                p.moveTo(cx, cy - r * 0.36f); p.lineTo(cx, cy + r * 0.42f);
                c.drawPath(p, s);
                break;
            }
            case ICON_SPARKLE: {
                float sx = cx - r * 0.1f;
                float sy = cy + r * 0.08f;
                float R = r * 0.86f;
                float m = r * 0.23f;
                Path star = new Path();
                star.moveTo(sx, sy - R);
                star.quadTo(sx, sy, sx + R, sy);
                star.quadTo(sx, sy, sx, sy + R);
                star.quadTo(sx, sy, sx - R, sy);
                star.quadTo(sx, sy, sx, sy - R);
                star.close();
                c.drawPath(star, s);
                float ax = cx + r * 0.65f;
                float ay = cy - r * 0.62f;
                float ar = r * 0.32f;
                Path mini = new Path();
                mini.moveTo(ax, ay - ar);
                mini.quadTo(ax, ay, ax + ar, ay);
                mini.quadTo(ax, ay, ax, ay + ar);
                mini.quadTo(ax, ay, ax - ar, ay);
                mini.quadTo(ax, ay, ax, ay - ar);
                mini.close();
                c.drawPath(mini, f);
                break;
            }
            case ICON_CHAT_PHRASE: {
                RectF bubble = new RectF(cx - r * 0.96f, cy - r * 0.78f, cx + r * 0.96f, cy + r * 0.56f);
                c.drawRoundRect(bubble, r * 0.35f, r * 0.35f, s);
                Path tail = new Path();
                tail.moveTo(cx - r * 0.45f, cy + r * 0.56f);
                tail.lineTo(cx - r * 0.68f, cy + r * 0.94f);
                tail.lineTo(cx - r * 0.08f, cy + r * 0.56f);
                c.drawPath(tail, s);
                c.drawLine(cx - r * 0.46f, cy - r * 0.25f, cx + r * 0.46f, cy - r * 0.25f, s);
                c.drawLine(cx - r * 0.46f, cy + r * 0.12f, cx + r * 0.20f, cy + r * 0.12f, s);
                break;
            }
            case ICON_BOOK: {
                RectF cover = new RectF(cx - r * 0.76f, cy - r * 0.90f, cx + r * 0.78f, cy + r * 0.90f);
                c.drawRoundRect(cover, r * 0.22f, r * 0.22f, s);
                c.drawLine(cx - r * 0.38f, cy - r * 0.90f, cx - r * 0.38f, cy + r * 0.90f, s);
                c.drawLine(cx - r * 0.05f, cy - r * 0.32f, cx + r * 0.42f, cy - r * 0.32f, s);
                c.drawLine(cx - r * 0.05f, cy + r * 0.06f, cx + r * 0.34f, cy + r * 0.06f, s);
                break;
            }
            case ICON_HEALTH_CLOCK: {
                c.drawCircle(cx, cy, r * 0.90f, s);
                Path hands = new Path();
                hands.moveTo(cx, cy - r * 0.48f);
                hands.lineTo(cx, cy);
                hands.lineTo(cx + r * 0.36f, cy + r * 0.22f);
                c.drawPath(hands, s);
                break;
            }
            case ICON_TARGET_CAL: {
                c.drawCircle(cx, cy, r * 0.92f, s);
                c.drawCircle(cx, cy, r * 0.50f, s);
                c.drawCircle(cx, cy, Math.max(sw * 0.6f, r * 0.16f), f);
                break;
            }
            case ICON_CURVE_CAL: {
                RectF box = new RectF(cx - r * 0.88f, cy - r * 0.68f, cx + r * 0.88f, cy + r * 0.92f);
                c.drawRoundRect(box, r * 0.24f, r * 0.24f, s);
                c.drawLine(cx - r * 0.42f, cy - r * 0.96f, cx - r * 0.42f, cy - r * 0.50f, s);
                c.drawLine(cx + r * 0.42f, cy - r * 0.96f, cx + r * 0.42f, cy - r * 0.50f, s);
                Path curve = new Path();
                curve.moveTo(cx - r * 0.48f, cy + r * 0.50f);
                curve.lineTo(cx - r * 0.12f, cy + r * 0.14f);
                curve.lineTo(cx + r * 0.14f, cy + r * 0.32f);
                curve.lineTo(cx + r * 0.48f, cy - r * 0.16f);
                c.drawPath(curve, s);
                break;
            }
            case ICON_INFO: {
                c.drawCircle(cx, cy, r * 0.90f, s);
                c.drawCircle(cx, cy - r * 0.38f, Math.max(sw * 0.55f, r * 0.11f), f);
                c.drawLine(cx, cy - r * 0.04f, cx, cy + r * 0.44f, s);
                break;
            }
            case ICON_GALLERY: {
                RectF frame = new RectF(cx - r * 0.92f, cy - r * 0.74f, cx + r * 0.92f, cy + r * 0.74f);
                c.drawRoundRect(frame, r * 0.24f, r * 0.24f, s);
                c.drawCircle(cx - r * 0.34f, cy - r * 0.22f, Math.max(sw * 0.5f, r * 0.16f), f);
                Path mtn = new Path();
                mtn.moveTo(cx - r * 0.66f, cy + r * 0.52f);
                mtn.lineTo(cx - r * 0.10f, cy + r * 0.05f);
                mtn.lineTo(cx + r * 0.20f, cy + r * 0.30f);
                mtn.lineTo(cx + r * 0.52f, cy - r * 0.08f);
                mtn.lineTo(cx + r * 0.72f, cy + r * 0.44f);
                c.drawPath(mtn, s);
                break;
            }
            case ICON_HISTORY: {
                RectF arcBox = new RectF(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f);
                c.drawArc(arcBox, -145f, 295f, false, s);
                Path arrow = new Path();
                arrow.moveTo(cx - r * 0.88f, cy - r * 0.62f);
                arrow.lineTo(cx - r * 0.70f, cy - r * 0.20f);
                arrow.lineTo(cx - r * 0.32f, cy - r * 0.34f);
                c.drawPath(arrow, s);
                Path hands = new Path();
                hands.moveTo(cx, cy - r * 0.38f);
                hands.lineTo(cx, cy);
                hands.lineTo(cx + r * 0.32f, cy + r * 0.18f);
                c.drawPath(hands, s);
                break;
            }
            case ICON_CLEAN: {
                RectF board = new RectF(cx - r * 0.74f, cy - r * 0.66f, cx + r * 0.74f, cy + r * 0.92f);
                c.drawRoundRect(board, r * 0.22f, r * 0.22f, s);
                RectF clip = new RectF(cx - r * 0.32f, cy - r * 0.92f, cx + r * 0.32f, cy - r * 0.48f);
                c.drawRoundRect(clip, r * 0.14f, r * 0.14f, s);
                Path check = new Path();
                check.moveTo(cx - r * 0.34f, cy + r * 0.18f);
                check.lineTo(cx - r * 0.06f, cy + r * 0.44f);
                check.lineTo(cx + r * 0.38f, cy - r * 0.08f);
                c.drawPath(check, s);
                break;
            }
            case ICON_STOPWATCH: {
                c.drawCircle(cx, cy + r * 0.10f, r * 0.78f, s);
                c.drawLine(cx - r * 0.28f, cy - r * 0.92f, cx + r * 0.28f, cy - r * 0.92f, s);
                c.drawLine(cx, cy - r * 0.92f, cx, cy - r * 0.68f, s);
                c.drawLine(cx + r * 0.56f, cy - r * 0.54f, cx + r * 0.74f, cy - r * 0.70f, s);
                c.drawLine(cx, cy + r * 0.10f, cx + r * 0.32f, cy - r * 0.22f, s);
                break;
            }
            case ICON_KEYBOARD: {
                RectF kb = new RectF(cx - r * 0.98f, cy - r * 0.64f, cx + r * 0.98f, cy + r * 0.64f);
                c.drawRoundRect(kb, r * 0.24f, r * 0.24f, s);
                float dotR = Math.max(1.2f, r * 0.11f);
                float[] xs = {cx - r * 0.52f, cx, cx + r * 0.52f};
                for (float x : xs) {
                    c.drawCircle(x, cy - r * 0.20f, dotR, f);
                }
                c.drawLine(cx - r * 0.48f, cy + r * 0.24f, cx + r * 0.48f, cy + r * 0.24f, s);
                break;
            }
            case ICON_CROP_SHOT: {
                Path crop = new Path();
                crop.moveTo(cx - r * 0.55f, cy - r * 0.92f);
                crop.lineTo(cx - r * 0.55f, cy + r * 0.52f);
                crop.lineTo(cx + r * 0.92f, cy + r * 0.52f);
                crop.moveTo(cx - r * 0.92f, cy - r * 0.52f);
                crop.lineTo(cx + r * 0.55f, cy - r * 0.52f);
                crop.lineTo(cx + r * 0.55f, cy + r * 0.92f);
                c.drawPath(crop, s);
                break;
            }
            case ICON_SHIELD_OK: {
                Path shield = new Path();
                shield.moveTo(cx, cy - r * 0.92f);
                shield.lineTo(cx + r * 0.78f, cy - r * 0.56f);
                shield.lineTo(cx + r * 0.72f, cy + r * 0.08f);
                shield.quadTo(cx + r * 0.58f, cy + r * 0.62f, cx, cy + r * 0.94f);
                shield.quadTo(cx - r * 0.58f, cy + r * 0.62f, cx - r * 0.72f, cy + r * 0.08f);
                shield.lineTo(cx - r * 0.78f, cy - r * 0.56f);
                shield.close();
                c.drawPath(shield, s);
                Path check = new Path();
                check.moveTo(cx - r * 0.34f, cy + r * 0.04f);
                check.lineTo(cx - r * 0.06f, cy + r * 0.30f);
                check.lineTo(cx + r * 0.36f, cy - r * 0.22f);
                c.drawPath(check, s);
                break;
            }
            case ICON_PROMPT_TUNE: {
                float y1 = cy - r * 0.56f;
                float y2 = cy;
                float y3 = cy + r * 0.56f;
                float xL = cx - r * 0.92f;
                float xR = cx + r * 0.92f;
                float kr = Math.max(sw * 0.72f, r * 0.22f);
                float k1 = cx - r * 0.28f;
                float k2 = cx + r * 0.34f;
                float k3 = cx - r * 0.14f;
                c.drawLine(xL, y1, k1 - kr, y1, s);
                c.drawLine(k1 + kr, y1, xR, y1, s);
                c.drawCircle(k1, y1, kr, s);
                c.drawLine(xL, y2, k2 - kr, y2, s);
                c.drawLine(k2 + kr, y2, xR, y2, s);
                c.drawCircle(k2, y2, kr, s);
                c.drawLine(xL, y3, k3 - kr, y3, s);
                c.drawLine(k3 + kr, y3, xR, y3, s);
                c.drawCircle(k3, y3, kr, s);
                break;
            }
            case ICON_SHARE: {
                float nr = Math.max(sw * 0.65f, r * 0.22f);
                float lx = cx - r * 0.62f;
                float rx = cx + r * 0.60f;
                float ty = cy - r * 0.58f;
                float by = cy + r * 0.58f;
                c.drawLine(lx, cy, rx, ty, s);
                c.drawLine(lx, cy, rx, by, s);
                c.drawCircle(lx, cy, nr, f);
                c.drawCircle(rx, ty, nr, f);
                c.drawCircle(rx, by, nr, f);
                break;
            }
            case ICON_COPY: {
                RectF front = new RectF(cx - r * 0.42f, cy - r * 0.42f, cx + r * 0.88f, cy + r * 0.88f);
                c.drawRoundRect(front, r * 0.20f, r * 0.20f, s);
                Path back = new Path();
                back.moveTo(cx - r * 0.42f, cy + r * 0.42f);
                back.lineTo(cx - r * 0.86f, cy + r * 0.42f);
                back.lineTo(cx - r * 0.86f, cy - r * 0.86f);
                back.lineTo(cx + r * 0.42f, cy - r * 0.86f);
                back.lineTo(cx + r * 0.42f, cy - r * 0.42f);
                c.drawPath(back, s);
                break;
            }
            default:
                c.drawCircle(cx, cy, r * 0.6f, s);
                break;
        }
    }
}

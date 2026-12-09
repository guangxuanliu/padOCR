package com.fenbi.zhipuocr;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public class PhraseDockManager {
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static DockRootLayout activeDockView;
    private static WindowManager activeDockWm;
    private static WindowManager.LayoutParams activeDockLp;
    private static Context dockAppCtx;

    private static View collapsedView;
    private static View expandedView;
    private static LinearLayout phrasesContainer;
    private static boolean isExpanded = false;
    private static int collapsedX = 0;
    private static int collapsedY = 0;

    // ---- 健康提醒联动 ----
    private static LinearLayout pillView;
    private static GradientDrawable pillBg;
    private static TextView badgeView;
    private static LinearLayout healthRow;
    private static TextView healthStatusTv;
    private static android.animation.ObjectAnimator breathAnim;
    private static String lastBadge = null;
    private static int lastLevel = 0;
    private static String lastStatus = null;

    private static final Runnable hoverExpandRunnable = () -> {
        if (dockAppCtx != null && activeDockView != null && !isExpanded) {
            expand(dockAppCtx);
        }
    };

    private static final Runnable collapseRunnable = () -> {
        if (dockAppCtx != null && activeDockView != null && isExpanded) {
            collapse(dockAppCtx);
        }
    };

    public static void syncWithPreference(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        boolean enabled = sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true);
        if (enabled && Settings.canDrawOverlays(app)) {
            show(app);
        } else {
            hide();
        }
    }

    public static void refreshIfVisible(Context ctx) {
        if (ctx == null || activeDockView == null) return;
        mainHandler.post(() -> {
            if (dockAppCtx != null && phrasesContainer != null) {
                renderPhraseItems(dockAppCtx);
            }
        });
    }

    public static synchronized void show(Context ctx) {
        if (ctx == null) return;
        MainActivity.installCrashHandler(ctx);
        final Context app = new ContextThemeWrapper(
                ctx.getApplicationContext(), android.R.style.Theme_DeviceDefault_Light);
        if (!Settings.canDrawOverlays(app)) return;

        if (activeDockView != null) {
            dockAppCtx = app;
            renderPhraseItems(app);
            return;
        }

        dockAppCtx = app;
        final WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;

        DisplayMetrics dm = app.getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;
        int statusBarH = MainActivity.getStatusBarHeight(app);
        boolean isLand = screenW > screenH;
        String prefix = isLand ? "dock_l_" : "dock_p_";

        SharedPreferences sp = app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        int defX = Math.max(0, screenW - MainActivity.dp(app, 96));
        int defY = Math.round(screenH * 0.42f);
        collapsedX = MainActivity.clamp(sp.getInt(prefix + "x", defX), 0, Math.max(0, screenW - MainActivity.dp(app, 84)));
        collapsedY = MainActivity.clamp(sp.getInt(prefix + "y", defY), statusBarH, Math.max(statusBarH, screenH - MainActivity.dp(app, 52)));

        int overlayType = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = collapsedX;
        lp.y = collapsedY;

        DockRootLayout root = new DockRootLayout(app);
        root.setOrientation(LinearLayout.VERTICAL);

        collapsedView = buildCollapsedPill(app);
        expandedView = buildExpandedPanel(app);
        expandedView.setVisibility(View.GONE);
        isExpanded = false;

        root.addView(collapsedView);
        root.addView(expandedView);

        root.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_OUTSIDE && isExpanded) {
                collapse(app);
            }
            return false;
        });

        try {
            wm.addView(root, lp);
            activeDockView = root;
            activeDockWm = wm;
            activeDockLp = lp;
            renderPhraseItems(app);
            applyHealth();
            HealthReminder.pushDockNow();
        } catch (Exception ignored) {
            activeDockView = null;
            activeDockWm = null;
            activeDockLp = null;
        }
    }

    public static void hide() {
        synchronized (PhraseDockManager.class) {
            mainHandler.removeCallbacks(hoverExpandRunnable);
            mainHandler.removeCallbacks(collapseRunnable);
            if (activeDockView != null && activeDockWm != null) {
                try {
                    activeDockWm.removeView(activeDockView);
                } catch (Exception ignored) {
                }
            }
            activeDockView = null;
            activeDockWm = null;
            activeDockLp = null;
            collapsedView = null;
            expandedView = null;
            phrasesContainer = null;
            stopBreath();
            pillView = null;
            pillBg = null;
            badgeView = null;
            healthRow = null;
            healthStatusTv = null;
            isExpanded = false;
        }
    }

    /** level: 0 正常 1 预警(橙) 2 到点(红) 3 暂停(灰) 4 休息中(绿)；badge==null 隐藏角标。 */
    public static void updateHealth(final String badge, final int level, final String status) {
        lastBadge = badge;
        lastLevel = level;
        lastStatus = status;
        mainHandler.post(PhraseDockManager::applyHealth);
    }

    private static void stopBreath() {
        if (breathAnim != null) {
            breathAnim.cancel();
            breathAnim = null;
        }
        if (pillView != null) pillView.setAlpha(1f);
    }

    private static void applyHealth() {
        if (pillView == null || badgeView == null || pillBg == null || dockAppCtx == null) return;
        Context ctx = dockAppCtx;
        if (lastBadge == null) {
            badgeView.setVisibility(View.GONE);
            stopBreath();
            pillBg.setColor(Color.parseColor("#E61E293B"));
            pillBg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor("#60A5FA"));
        } else {
            badgeView.setText(lastBadge);
            badgeView.setVisibility(View.VISIBLE);
            String bg = "#E61E293B";
            String stroke = "#60A5FA";
            boolean breath = false;
            switch (lastLevel) {
                case 1: bg = "#E6EA580C"; stroke = "#FDBA74"; breath = true; break;
                case 2: bg = "#E6DC2626"; stroke = "#FCA5A5"; breath = true; break;
                case 3: bg = "#E6475569"; stroke = "#94A3B8"; break;
                case 4: bg = "#E6047857"; stroke = "#6EE7B7"; break;
                default: break;
            }
            pillBg.setColor(Color.parseColor(bg));
            pillBg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor(stroke));
            if (breath) {
                if (breathAnim == null) {
                    breathAnim = android.animation.ObjectAnimator.ofFloat(pillView, "alpha", 1f, 0.55f);
                    breathAnim.setDuration(900);
                    breathAnim.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
                    breathAnim.setRepeatMode(android.animation.ObjectAnimator.REVERSE);
                    breathAnim.start();
                }
            } else {
                stopBreath();
            }
        }
        if (healthRow != null) {
            healthRow.setVisibility(lastStatus == null ? View.GONE : View.VISIBLE);
            if (lastStatus != null && healthStatusTv != null) healthStatusTv.setText("⏱ " + lastStatus);
        }
    }

    public static boolean setTemporarilyHidden(final boolean hidden) {
        final View view = activeDockView;
        if (view == null) return false;
        final boolean wasVisible = (view.getVisibility() == View.VISIBLE);
        Runnable task = () -> {
            if (activeDockView != null) {
                activeDockView.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
        return hidden && wasVisible;
    }

    private static View buildCollapsedPill(final Context ctx) {
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setElevation(MainActivity.dp(ctx, 8));
        pill.setPadding(MainActivity.dp(ctx, 11), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 12), MainActivity.dp(ctx, 8));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#E61E293B"));
        bg.setCornerRadius(MainActivity.dp(ctx, 20));
        bg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor("#60A5FA"));
        pill.setBackground(bg);

        TextView tv = new TextView(ctx);
        tv.setText("💬 常用语");
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(12.5f);
        tv.setTypeface(null, Typeface.BOLD);
        pill.addView(tv);

        badgeView = new TextView(ctx);
        badgeView.setTextColor(Color.parseColor("#FDE68A"));
        badgeView.setTextSize(10.5f);
        badgeView.setTypeface(null, Typeface.BOLD);
        badgeView.setPadding(MainActivity.dp(ctx, 6), 0, 0, 0);
        badgeView.setVisibility(View.GONE);
        pill.addView(badgeView);
        pillView = pill;
        pillBg = bg;

        final int touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        pill.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (activeDockLp == null || activeDockWm == null || activeDockView == null) return false;
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        mainHandler.removeCallbacks(hoverExpandRunnable);
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = activeDockLp.x;
                        startY = activeDockLp.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) {
                            moved = true;
                        }
                        if (moved) {
                            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                            int maxX = Math.max(0, dm.widthPixels - Math.max(v.getWidth(), MainActivity.dp(ctx, 84)));
                            int maxY = Math.max(MainActivity.getStatusBarHeight(ctx), dm.heightPixels - Math.max(v.getHeight(), MainActivity.dp(ctx, 44)));
                            activeDockLp.x = MainActivity.clamp(startX + Math.round(dx), 0, maxX);
                            activeDockLp.y = MainActivity.clamp(startY + Math.round(dy), MainActivity.getStatusBarHeight(ctx), maxY);
                            collapsedX = activeDockLp.x;
                            collapsedY = activeDockLp.y;
                            try {
                                activeDockWm.updateViewLayout(activeDockView, activeDockLp);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (moved) {
                            saveCollapsedPos(ctx, collapsedX, collapsedY);
                        } else if (e.getAction() == MotionEvent.ACTION_UP) {
                            expand(ctx);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        return pill;
    }

    private static View buildExpandedPanel(final Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setElevation(MainActivity.dp(ctx, 12));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#FFFFFF"));
        cardBg.setCornerRadius(MainActivity.dp(ctx, 12));
        cardBg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor("#CBD5E1"));
        card.setBackground(cardBg);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 7), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 7));

        GradientDrawable headerBg = new GradientDrawable();
        headerBg.setColor(Color.parseColor("#EFF6FF"));
        float r = MainActivity.dp(ctx, 12);
        headerBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        header.setBackground(headerBg);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText("💬 常用语（点击插入）");
        tvTitle.setTextColor(Color.parseColor("#1E293B"));
        tvTitle.setTextSize(12.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnManage = MainActivity.createActionButton(ctx, "管理", "#DBEAFE", "#1D4ED8");
        btnManage.setTextSize(11.5f);
        btnManage.setMinWidth(0);
        btnManage.setMinimumWidth(0);
        btnManage.setPadding(MainActivity.dp(ctx, 8), 0, MainActivity.dp(ctx, 8), 0);
        btnManage.setOnClickListener(v -> {
            collapse(ctx);
            try {
                Intent i = new Intent(ctx.getApplicationContext(), PhraseManagerActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.getApplicationContext().startActivity(i);
            } catch (Throwable t) {
                Toast.makeText(ctx, "❌ 打开管理页失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
        LinearLayout.LayoutParams mgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, MainActivity.dp(ctx, 26));
        mgLp.rightMargin = MainActivity.dp(ctx, 6);
        header.addView(btnManage, mgLp);

        TextView btnCollapse = new TextView(ctx);
        btnCollapse.setText("✕");
        btnCollapse.setTextColor(Color.parseColor("#64748B"));
        btnCollapse.setTextSize(15);
        btnCollapse.setPadding(MainActivity.dp(ctx, 6), 0, MainActivity.dp(ctx, 4), 0);
        btnCollapse.setOnClickListener(v -> collapse(ctx));
        header.addView(btnCollapse);

        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        MaxHeightScrollView scroll = new MaxHeightScrollView(ctx, MainActivity.dp(ctx, 280));
        scroll.setVerticalScrollBarEnabled(true);
        phrasesContainer = new LinearLayout(ctx);
        phrasesContainer.setOrientation(LinearLayout.VERTICAL);
        phrasesContainer.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 6), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 8));
        scroll.addView(phrasesContainer);

        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        healthRow = new LinearLayout(ctx);
        healthRow.setOrientation(LinearLayout.VERTICAL);
        healthRow.setPadding(MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 6), MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 8));
        healthRow.setBackgroundColor(Color.parseColor("#FFF7ED"));
        healthStatusTv = new TextView(ctx);
        healthStatusTv.setTextColor(Color.parseColor("#9A3412"));
        healthStatusTv.setTextSize(12);
        healthRow.addView(healthStatusTv);
        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"立即休息", "重置计时", "切换坐/站"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Button b = MainActivity.createActionButton(ctx, names[i], "#FED7AA", "#9A3412");
            b.setTextSize(11.5f);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            if (i == 2) b.setTag("posture");
            b.setOnClickListener(v -> {
                collapse(ctx);
                if (idx == 0) HealthReminder.manualRest();
                else if (idx == 1) HealthReminder.resetTimer();
                else HealthReminder.togglePosture(ctx);
            });
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, MainActivity.dp(ctx, 30), 1f);
            if (i > 0) bl.leftMargin = MainActivity.dp(ctx, 5);
            btns.addView(b, bl);
        }
        LinearLayout.LayoutParams btnsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnsLp.topMargin = MainActivity.dp(ctx, 5);
        healthRow.addView(btns, btnsLp);
        healthRow.setVisibility(View.GONE);
        card.addView(healthRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private static void renderPhraseItems(final Context ctx) {
        if (phrasesContainer == null) return;
        phrasesContainer.removeAllViews();
        List<PhraseStore.Phrase> list = PhraseStore.load(ctx);
        if (list.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("暂无常用语，点击右上角「管理」添加");
            empty.setTextColor(Color.parseColor("#64748B"));
            empty.setTextSize(12.5f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 18), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 18));
            phrasesContainer.addView(empty);
            return;
        }

        for (int i = 0; i < list.size(); i++) {
            final PhraseStore.Phrase item = list.get(i);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 8), MainActivity.dp(ctx, 10), MainActivity.dp(ctx, 8));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#F8FAFC"));
            bg.setCornerRadius(MainActivity.dp(ctx, 8));
            bg.setStroke(MainActivity.dp(ctx, 1), Color.parseColor("#E2E8F0"));
            row.setBackground(bg);

            if (!item.title.trim().isEmpty()) {
                TextView tvTitle = new TextView(ctx);
                tvTitle.setText(item.title.trim());
                tvTitle.setTextColor(Color.parseColor("#0F172A"));
                tvTitle.setTextSize(13);
                tvTitle.setTypeface(null, Typeface.BOLD);
                tvTitle.setSingleLine(true);
                tvTitle.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(tvTitle);
            }

            TextView tvBody = new TextView(ctx);
            tvBody.setText(item.content);
            tvBody.setTextColor(Color.parseColor(item.title.trim().isEmpty() ? "#0F172A" : "#475569"));
            tvBody.setTextSize(12.5f);
            tvBody.setMaxLines(2);
            tvBody.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tvBody);

            row.setOnClickListener(v -> {
                collapse(ctx);
                try {
                    ShortcutAccessibilityService.insertTextAtCursor(ctx, item.content);
                } catch (Throwable t) {
                    Toast.makeText(ctx, "已复制常用语", Toast.LENGTH_SHORT).show();
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < list.size() - 1) lp.bottomMargin = MainActivity.dp(ctx, 6);
            phrasesContainer.addView(row, lp);
        }
    }

    private static void expand(Context ctx) {
        if (activeDockView == null || activeDockWm == null || activeDockLp == null
                || collapsedView == null || expandedView == null || isExpanded) return;
        try {
            mainHandler.removeCallbacks(hoverExpandRunnable);
            mainHandler.removeCallbacks(collapseRunnable);

            collapsedX = activeDockLp.x;
            collapsedY = activeDockLp.y;

            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int screenW = dm.widthPixels;
            int screenH = dm.heightPixels;
            int statusBarH = MainActivity.getStatusBarHeight(ctx);

            int panelW = MainActivity.clamp(MainActivity.dp(ctx, 270), MainActivity.dp(ctx, 220), screenW - MainActivity.dp(ctx, 24));
            ViewGroup.LayoutParams evLp = expandedView.getLayoutParams();
            if (evLp != null) {
                evLp.width = panelW;
                expandedView.setLayoutParams(evLp);
            }

            renderPhraseItems(ctx);

            int colW = (collapsedView.getWidth() > 0)
                    ? collapsedView.getWidth()
                    : MainActivity.dp(ctx, 88);
            int targetX = (collapsedX + colW / 2 > screenW / 2)
                    ? (collapsedX + colW - panelW)
                    : collapsedX;
            targetX = MainActivity.clamp(targetX, MainActivity.dp(ctx, 8), Math.max(MainActivity.dp(ctx, 8), screenW - panelW - MainActivity.dp(ctx, 8)));
            int targetY = MainActivity.clamp(collapsedY, statusBarH + MainActivity.dp(ctx, 4), Math.max(statusBarH + MainActivity.dp(ctx, 4), screenH - MainActivity.dp(ctx, 330)));

            collapsedView.setVisibility(View.GONE);
            expandedView.setVisibility(View.VISIBLE);
            isExpanded = true;

            activeDockLp.x = targetX;
            activeDockLp.y = targetY;
            activeDockWm.updateViewLayout(activeDockView, activeDockLp);
        } catch (Throwable t) {
            Toast.makeText(ctx, "❌ 展开常用语失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static void collapse(Context ctx) {
        if (activeDockView == null || activeDockWm == null || activeDockLp == null
                || collapsedView == null || expandedView == null || !isExpanded) return;
        mainHandler.removeCallbacks(hoverExpandRunnable);
        mainHandler.removeCallbacks(collapseRunnable);

        expandedView.setVisibility(View.GONE);
        collapsedView.setVisibility(View.VISIBLE);
        isExpanded = false;

        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;
        int statusBarH = MainActivity.getStatusBarHeight(ctx);

        activeDockLp.x = MainActivity.clamp(collapsedX, 0, Math.max(0, screenW - MainActivity.dp(ctx, 84)));
        activeDockLp.y = MainActivity.clamp(collapsedY, statusBarH, Math.max(statusBarH, screenH - MainActivity.dp(ctx, 52)));
        try {
            activeDockWm.updateViewLayout(activeDockView, activeDockLp);
        } catch (Exception ignored) {
        }
    }

    private static void saveCollapsedPos(Context ctx, int x, int y) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        String prefix = (dm.widthPixels > dm.heightPixels) ? "dock_l_" : "dock_p_";
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(prefix + "x", x)
                .putInt(prefix + "y", y)
                .apply();
    }

    private static class DockRootLayout extends LinearLayout {
        DockRootLayout(Context context) {
            super(context);
        }

        @Override
        public boolean dispatchHoverEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_HOVER_ENTER:
                    mainHandler.removeCallbacks(collapseRunnable);
                    if (!isExpanded) {
                        mainHandler.removeCallbacks(hoverExpandRunnable);
                        mainHandler.postDelayed(hoverExpandRunnable, 120);
                    }
                    break;
                case MotionEvent.ACTION_HOVER_MOVE:
                    mainHandler.removeCallbacks(collapseRunnable);
                    break;
                case MotionEvent.ACTION_HOVER_EXIT:
                    mainHandler.removeCallbacks(hoverExpandRunnable);
                    if (isExpanded) {
                        mainHandler.removeCallbacks(collapseRunnable);
                        mainHandler.postDelayed(collapseRunnable, 360);
                    }
                    break;
            }
            return super.dispatchHoverEvent(event);
        }
    }

    private static class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context context, int maxHeightPx) {
            super(context);
            this.maxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int clampedSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, clampedSpec);
        }
    }
}

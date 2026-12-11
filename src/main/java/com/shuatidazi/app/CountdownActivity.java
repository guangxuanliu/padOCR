package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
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

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** 倒数日管理：支持星标主目标置顶、备考周期进度条、增删改与桌面小部件。 */
public class CountdownActivity extends Activity {
    private List<CountdownStore.Event> events;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.bgPage(this)));

        Button btnAdd = UiKit.pillButton(this, "+ 添加", UiKit.BLUE, "#FFFFFF", null);
        btnAdd.setOnClickListener(v -> showEditDialog(null));
        root.addView(UiKit.topBar(this, "⏳ 倒数日", btnAdd));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, UiKit.dp(this, 24));

        TextView hint = UiKit.text(this,
                "⭐ 点亮星标可置顶「主目标考试」常驻首页大字；设置备考起始日可查看备考周期进度；每个倒数日均支持添加到桌面。",
                12.5f, UiKit.textSub(this), false);
        body.addView(hint, UiKit.matchWrap(this, 0));

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer, UiKit.matchWrap(this, 12));

        ScrollView sv = UiKit.wrapResponsiveScroll(this, body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        MainActivity.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        events = new ArrayList<>(CountdownStore.load(this));
        render();
    }

    private void requestPinWidget(final CountdownStore.Event e) {
        final String[] sizes = {
                "宽卡片（4×2 · 推荐）",
                "方卡片（2×2 · 标准）",
                "小卡片（2×1 · 紧凑）"
        };
        final String[] subs = {
                "适合平板桌面，大字清晰醒目",
                "标准方形卡片，信息均衡",
                "单行紧凑卡片，不占桌面空间"
        };
        final Class<?>[] providers = {
                CountdownWidgetWideProvider.class,
                CountdownWidgetProvider.class,
                CountdownWidgetSmallProvider.class
        };
        UiKit.showOptionListDialog(this, "选择桌面卡片大小", sizes, subs, which ->
                pinWidgetWithProvider(e, providers[which]));
    }

    private void pinWidgetWithProvider(CountdownStore.Event e, Class<?> providerClass) {
        CountdownWidgetProvider.setPending(this, e.id);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AppWidgetManager mgr = getSystemService(AppWidgetManager.class);
                if (mgr != null && mgr.isRequestPinAppWidgetSupported()) {
                    mgr.requestPinAppWidget(new ComponentName(this, providerClass), null, null);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(this, "请在桌面长按空白处 → 小部件 → 刷题搭子，选择合适尺寸添加", Toast.LENGTH_LONG).show();
    }

    private void render() {
        listContainer.removeAllViews();
        if (events.isEmpty()) {
            TextView empty = UiKit.text(this, "还没有倒数日，点击右上角「+ 添加」创建考试日期", 14, UiKit.textSub(this), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, UiKit.dp(this, 40), 0, UiKit.dp(this, 40));
            listContainer.addView(empty);
            return;
        }
        for (final CountdownStore.Event e : events) {
            int d = e.daysLeft();
            boolean past = d < 0;

            LinearLayout card = UiKit.card(this);
            card.setOrientation(LinearLayout.VERTICAL);
            if (e.starred && !past) {
                card.setBackground(UiKit.rounded(this, UiKit.bgCard(this), 14, UiKit.blueSoftStroke(this)));
            }

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            // 星标按钮：置顶主目标考试
            TextView star = UiKit.text(this, e.starred ? "⭐" : "☆", 20f,
                    e.starred ? "#F59E0B" : UiKit.textMuted(this), false);
            star.setPadding(0, UiKit.dp(this, 4), UiKit.dp(this, 10), UiKit.dp(this, 4));
            star.setOnClickListener(v -> {
                CountdownStore.toggleStarred(this, events, e.id);
                render();
                Toast.makeText(this, e.starred ? "⭐ 已设为首页主目标考试" : "已取消主目标星标", Toast.LENGTH_SHORT).show();
            });
            top.addView(star);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);

            LinearLayout nameRow = new LinearLayout(this);
            nameRow.setOrientation(LinearLayout.HORIZONTAL);
            nameRow.setGravity(Gravity.CENTER_VERTICAL);
            nameRow.addView(UiKit.text(this, e.name, 16, past ? UiKit.textMuted(this) : UiKit.textMain(this), true));
            if (e.starred && !past) {
                TextView tag = UiKit.text(this, "主目标", 10f, UiKit.amberText(this), true);
                tag.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 1), UiKit.dp(this, 6), UiKit.dp(this, 1));
                tag.setBackground(UiKit.rounded(this, UiKit.amberSoftBg(this), 8, null));
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tLp.leftMargin = UiKit.dp(this, 6);
                nameRow.addView(tag, tLp);
            }
            left.addView(nameRow);
            left.addView(UiKit.text(this, e.dateWithWeekday() + " · " + CountdownStore.daysLabel(e),
                    12.5f, past ? UiKit.textMuted(this) : UiKit.textSub(this), false), UiKit.matchWrap(this, 3));
            top.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView big = UiKit.text(this, d == 0 ? "今天" : String.valueOf(Math.abs(d)), 26,
                    past ? UiKit.textMuted(this) : UiKit.blueText(this), true);
            big.setPadding(UiKit.dp(this, 8), 0, UiKit.dp(this, 8), 0);
            top.addView(big);

            TextView del = UiKit.text(this, "🗑", 17, UiKit.textSub(this), false);
            del.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 6), UiKit.dp(this, 4), UiKit.dp(this, 6));
            del.setOnClickListener(v -> confirmDelete(e));
            top.addView(del);
            card.addView(top);

            // 备考周期进度条（若设置了起始日）
            int pct = e.progressPercent();
            if (pct >= 0) {
                LinearLayout progBox = new LinearLayout(this);
                progBox.setOrientation(LinearLayout.VERTICAL);

                LinearLayout progInfo = new LinearLayout(this);
                progInfo.setOrientation(LinearLayout.HORIZONTAL);
                progInfo.addView(UiKit.text(this, "备考进度 " + pct + "% · " + CountdownStore.daysLabel(e),
                        11.5f, UiKit.textSub(this), false),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                progInfo.addView(UiKit.text(this, "始于 " + e.startDateText(), 11f, UiKit.textMuted(this), false));
                progBox.addView(progInfo);

                SlimProgressBar bar = new SlimProgressBar(this, pct / 100f,
                        Color.parseColor(past ? UiKit.textMuted(this) : UiKit.BLUE),
                        Color.parseColor(UiKit.bgSubtle(this)));
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 5));
                bLp.topMargin = UiKit.dp(this, 5);
                progBox.addView(bar, bLp);

                card.addView(progBox, UiKit.matchWrap(this, 10));
            }

            LinearLayout bottomRow = new LinearLayout(this);
            bottomRow.setOrientation(LinearLayout.HORIZONTAL);
            bottomRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView pin = UiKit.text(this, "🖥 添加到桌面", 12.5f, UiKit.bluePillText(this), true);
            pin.setGravity(Gravity.CENTER);
            pin.setBackground(UiKit.rounded(this, UiKit.bluePillBg(this), 8, null));
            pin.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 6), UiKit.dp(this, 12), UiKit.dp(this, 6));
            pin.setOnClickListener(v -> requestPinWidget(e));
            bottomRow.addView(pin);

            card.addView(bottomRow, UiKit.matchWrap(this, 10));
            card.setOnClickListener(v -> showEditDialog(e));

            LinearLayout.LayoutParams p = UiKit.matchWrap(this, 0);
            p.bottomMargin = UiKit.dp(this, 10);
            listContainer.addView(card, p);
        }
    }

    private void confirmDelete(final CountdownStore.Event e) {
        UiKit.showConfirmDialog(
                this,
                "删除倒数日",
                "确定删除「" + e.name + "」吗？",
                "删除",
                true,
                () -> {
                    events.remove(e);
                    CountdownStore.save(this, events);
                    render();
                });
    }

    private void showEditDialog(final CountdownStore.Event existing) {
        LinearLayout card = UiKit.createDialogCard(this, 320);
        card.addView(UiKit.text(this, existing == null ? "添加倒数日" : "修改倒数日", 15.5f, UiKit.textMain(this), true));

        ScrollView dialogScroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        dialogScroll.addView(box);

        box.addView(UiKit.text(this, "名称（如：国考笔试 / 执业医师）", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 10));
        final EditText etName = UiKit.input(this, "考试名称");
        if (existing != null) etName.setText(existing.name);
        box.addView(etName, UiKit.matchWrap(this, 5));

        final Calendar picked = Calendar.getInstance();
        if (existing != null) {
            picked.clear();
            picked.set(existing.year, existing.month - 1, existing.day);
        }
        box.addView(UiKit.text(this, "目标考试日期", 12.5f, UiKit.textBody(this), true), UiKit.matchWrap(this, 12));
        final CalendarPicker cal = new CalendarPicker(this, picked.get(Calendar.YEAR),
                picked.get(Calendar.MONTH) + 1, picked.get(Calendar.DAY_OF_MONTH));
        box.addView(cal, UiKit.matchWrap(this, 6));

        // 备考起始日设置（默认新建时自动记录今天，可自由开启/修改）
        Calendar today = Calendar.getInstance();
        final boolean[] trackProgress = {existing == null || existing.hasStartDate()};
        final int[] startYmd = existing != null && existing.hasStartDate()
                ? new int[]{existing.startYear, existing.startMonth, existing.startDay}
                : new int[]{today.get(Calendar.YEAR), today.get(Calendar.MONTH) + 1, today.get(Calendar.DAY_OF_MONTH)};

        final TextView tvStartDate = UiKit.text(this,
                "备考起始日：" + formatYmd(startYmd) + "（点击修改）", 12.5f, UiKit.blueText(this), true);
        tvStartDate.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
        tvStartDate.setBackground(UiKit.rounded(this, UiKit.blueSoftBg(this), 8, UiKit.blueSoftStroke(this)));
        tvStartDate.setVisibility(trackProgress[0] ? View.VISIBLE : View.GONE);
        tvStartDate.setOnClickListener(v -> showStartDatePicker(startYmd, () ->
                tvStartDate.setText("备考起始日：" + formatYmd(startYmd) + "（点击修改）")));

        Switch swProg = UiKit.addSwitchRow(this, box, "显示备考周期进度条", "从起始日到考试日的进度百分比",
                trackProgress[0], checked -> {
                    trackProgress[0] = checked;
                    tvStartDate.setVisibility(checked ? View.VISIBLE : View.GONE);
                });
        swProg.setChecked(trackProgress[0]);
        box.addView(tvStartDate, UiKit.matchWrap(this, 4));

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        svLp.weight = 1f;
        card.addView(dialogScroll, svLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, cLp);

        Button btnSave = UiKit.pillButton(this, "保存", UiKit.BLUE, "#FFFFFF", null);
        btnSave.setOnClickListener(v -> {
            String name = etName.getText().toString().trim();
            if (name.isEmpty()) {
                Toast.makeText(this, "名称不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            int[] ymd = cal.getYmd();
            int sy = trackProgress[0] ? startYmd[0] : 0;
            int sm = trackProgress[0] ? startYmd[1] : 0;
            int sd = trackProgress[0] ? startYmd[2] : 0;
            if (existing == null) {
                events.add(new CountdownStore.Event(System.currentTimeMillis(), name, ymd[0], ymd[1], ymd[2],
                        false, sy, sm, sd));
            } else {
                existing.name = name;
                existing.year = ymd[0];
                existing.month = ymd[1];
                existing.day = ymd[2];
                existing.startYear = sy;
                existing.startMonth = sm;
                existing.startDay = sd;
            }
            CountdownStore.sort(events);
            CountdownStore.save(this, events);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            render();
        });
        actions.addView(btnSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34)));
        card.addView(actions, UiKit.matchWrap(this, 12));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        dlgRef[0] = dlg;
        dlg.show();
    }

    private void showStartDatePicker(final int[] ymdRef, final Runnable onDone) {
        LinearLayout card = UiKit.createDialogCard(this, 310);
        card.addView(UiKit.text(this, "选择备考起始日", 15f, UiKit.textMain(this), true));
        final CalendarPicker picker = new CalendarPicker(this, ymdRef[0], ymdRef[1], ymdRef[2]);
        card.addView(picker, UiKit.matchWrap(this, 8));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        final Dialog[] dlgRef = new Dialog[1];

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32));
        cLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(btnCancel, cLp);

        Button btnOk = UiKit.pillButton(this, "确定", UiKit.BLUE, "#FFFFFF", null);
        btnOk.setOnClickListener(v -> {
            int[] res = picker.getYmd();
            ymdRef[0] = res[0];
            ymdRef[1] = res[1];
            ymdRef[2] = res[2];
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            if (onDone != null) onDone.run();
        });
        actions.addView(btnOk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32)));
        card.addView(actions, UiKit.matchWrap(this, 10));

        Dialog dlg = UiKit.createCleanDialog(this, card, true, 0.30f);
        dlgRef[0] = dlg;
        dlg.show();
    }

    private static String formatYmd(int[] ymd) {
        return String.format(java.util.Locale.US, "%04d-%02d-%02d", ymd[0], ymd[1], ymd[2]);
    }

    /** 极简圆角细进度条（倒数日周期与每日专注目标共用）。 */
    public static final class SlimProgressBar extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float progress;

        public SlimProgressBar(Context ctx, float progress, int fillColor, int trackColor) {
            super(ctx);
            this.progress = Math.max(0f, Math.min(1f, progress));
            trackPaint.setColor(trackColor);
            fillPaint.setColor(fillColor);
        }

        public void setProgress(float progress, int fillColor) {
            this.progress = Math.max(0f, Math.min(1f, progress));
            fillPaint.setColor(fillColor);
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
}

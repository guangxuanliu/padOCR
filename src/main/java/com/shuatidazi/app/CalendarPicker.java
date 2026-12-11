package com.shuatidazi.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;

/** 月历式日期选择器：默认今天，今天用橙色圆环标注，选中日为蓝色实心圆（自适应深浅色模式）。 */
public class CalendarPicker extends LinearLayout {
    private static final String TODAY_COLOR = "#F97316";

    private final int todayY, todayM, todayD; // month: 1-12
    private int selY, selM, selD;
    private int viewY, viewM;

    private final TextView title;
    private final TextView summary;
    private final LinearLayout grid;

    public CalendarPicker(Context ctx, int y, int m, int d) {
        super(ctx);
        Calendar now = Calendar.getInstance();
        todayY = now.get(Calendar.YEAR);
        todayM = now.get(Calendar.MONTH) + 1;
        todayD = now.get(Calendar.DAY_OF_MONTH);
        selY = y; selM = m; selD = d;
        viewY = y; viewM = m;
        setOrientation(VERTICAL);

        summary = UiKit.text(ctx, "", 14.5f, UiKit.blue(ctx), true);
        summary.setGravity(Gravity.CENTER);
        addView(summary, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 月份导航
        LinearLayout nav = new LinearLayout(ctx);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.addView(navButton("«", -12));
        nav.addView(navButton("‹", -1));
        title = UiKit.text(ctx, "", 15.5f, UiKit.textMain(ctx), true);
        title.setGravity(Gravity.CENTER);
        nav.addView(title, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nav.addView(navButton("›", 1));
        nav.addView(navButton("»", 12));
        LayoutParams nlp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 42));
        nlp.topMargin = UiKit.dp(ctx, 4);
        addView(nav, nlp);

        // 星期头
        LinearLayout head = new LinearLayout(ctx);
        String[] names = {"日", "一", "二", "三", "四", "五", "六"};
        for (int i = 0; i < 7; i++) {
            String wkColor = (i == 0 || i == 6) ? (UiKit.isDark(ctx) ? "#F87171" : "#EF4444") : UiKit.textSub(ctx);
            TextView t = UiKit.text(ctx, names[i], 12, wkColor, false);
            t.setGravity(Gravity.CENTER);
            head.addView(t, new LayoutParams(0, UiKit.dp(ctx, 28), 1f));
        }
        addView(head, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        grid = new LinearLayout(ctx);
        grid.setOrientation(VERTICAL);
        addView(grid, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView back = UiKit.text(ctx, "回到今天", 13, TODAY_COLOR, true);
        back.setGravity(Gravity.CENTER);
        back.setPadding(0, UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 4));
        back.setOnClickListener(v -> {
            selY = todayY; selM = todayM; selD = todayD;
            viewY = todayY; viewM = todayM;
            render();
        });
        addView(back, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        render();
    }

    public int[] getYmd() {
        return new int[]{selY, selM, selD};
    }

    private TextView navButton(String s, final int deltaMonths) {
        TextView t = UiKit.text(getContext(), s, 21, UiKit.textMain(getContext()), true);
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LayoutParams(UiKit.dp(getContext(), 40), ViewGroup.LayoutParams.MATCH_PARENT));
        t.setOnClickListener(v -> {
            int total = viewY * 12 + (viewM - 1) + deltaMonths;
            viewY = total / 12;
            viewM = total % 12 + 1;
            render();
        });
        return t;
    }

    private void render() {
        Context ctx = getContext();
        title.setText(viewY + " 年 " + viewM + " 月");
        Calendar sel = Calendar.getInstance();
        sel.clear();
        sel.set(selY, selM - 1, selD);
        String[] w = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
        summary.setText(selY + "年" + selM + "月" + selD + "日  " + w[sel.get(Calendar.DAY_OF_WEEK) - 1]
                + (isToday(selY, selM, selD) ? "（今天）" : ""));

        grid.removeAllViews();
        Calendar first = Calendar.getInstance();
        first.clear();
        first.set(viewY, viewM - 1, 1);
        int offset = first.get(Calendar.DAY_OF_WEEK) - 1;
        int days = first.getActualMaximum(Calendar.DAY_OF_MONTH);

        int cell = 0;
        for (int row = 0; row < 6; row++) {
            LinearLayout r = new LinearLayout(ctx);
            for (int col = 0; col < 7; col++, cell++) {
                int day = cell - offset + 1;
                FrameLikeCell tv = new FrameLikeCell(ctx);
                if (day >= 1 && day <= days) bindDay(tv, day);
                r.addView(tv, new LayoutParams(0, UiKit.dp(ctx, 38), 1f));
            }
            grid.addView(r);
            if (cell - offset >= days) break;
        }
    }

    private boolean isToday(int y, int m, int d) {
        return y == todayY && m == todayM && d == todayD;
    }

    private void bindDay(TextView tv, final int day) {
        Context ctx = getContext();
        boolean selected = viewY == selY && viewM == selM && day == selD;
        boolean today = isToday(viewY, viewM, day);
        tv.setText(String.valueOf(day));
        tv.setTextSize(14f);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        if (selected) {
            bg.setColor(Color.parseColor(today ? TODAY_COLOR : UiKit.blue(ctx)));
            tv.setTextColor(Color.WHITE);
        } else if (today) {
            bg.setColor(Color.parseColor(UiKit.isDark(ctx) ? "#431407" : "#FFEDD5"));
            bg.setStroke(UiKit.dp(ctx, 1), Color.parseColor(TODAY_COLOR));
            tv.setTextColor(Color.parseColor(TODAY_COLOR));
        } else {
            tv.setTextColor(Color.parseColor(UiKit.textMain(ctx)));
        }
        if (selected || today) {
            tv.setBackground(new InsetOval(bg, UiKit.dp(ctx, 3)));
            tv.getPaint().setFakeBoldText(true);
        }
        tv.setOnClickListener((View v) -> {
            selY = viewY;
            selM = viewM;
            selD = day;
            render();
        });
    }

    /** 居中文字的单元格。 */
    private static class FrameLikeCell extends TextView {
        FrameLikeCell(Context c) {
            super(c);
            setGravity(Gravity.CENTER);
        }
    }

    /** 给圆形背景留出边距，避免相邻圆贴在一起。 */
    private static class InsetOval extends android.graphics.drawable.InsetDrawable {
        InsetOval(android.graphics.drawable.Drawable d, int inset) {
            super(d, inset);
        }
    }
}

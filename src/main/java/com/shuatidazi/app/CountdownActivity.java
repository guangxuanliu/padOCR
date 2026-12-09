package com.shuatidazi.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** 倒数日管理：新增 / 修改 / 删除多个考试日期，并可添加桌面小部件。 */
public class CountdownActivity extends Activity {
    private List<CountdownStore.Event> events;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.BG_PAGE));

        Button btnAdd = UiKit.smallButton(this, "+ 添加", UiKit.BLUE, "#FFFFFF");
        btnAdd.setOnClickListener(v -> showEditDialog(null));
        root.addView(UiKit.topBar(this, "⏳ 倒数日", btnAdd));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, pad);
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 桌面小部件入口
        LinearLayout widgetCard = UiKit.card(this);
        widgetCard.addView(UiKit.text(this, "🖥 桌面小部件", 15, UiKit.TEXT_MAIN, true));
        widgetCard.addView(UiKit.text(this,
                "在桌面显示最近一个考试的剩余天数，每天零点自动更新。", 12.5f, UiKit.TEXT_SUB, false),
                UiKit.matchWrap(this, 4));
        Button btnWidget = UiKit.button(this, "添加到桌面", "#DBEAFE", "#1D4ED8");
        btnWidget.setOnClickListener(v -> requestPinWidget());
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 40));
        wlp.topMargin = UiKit.dp(this, 10);
        widgetCard.addView(btnWidget, wlp);
        body.addView(widgetCard, UiKit.matchWrap(this, 0));

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer, UiKit.matchWrap(this, 12));

        setContentView(root);
        MainActivity.showLastCrashIfAny(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        events = new ArrayList<>(CountdownStore.load(this));
        render();
    }

    private void requestPinWidget() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AppWidgetManager mgr = getSystemService(AppWidgetManager.class);
                if (mgr != null && mgr.isRequestPinAppWidgetSupported()) {
                    mgr.requestPinAppWidget(new ComponentName(this, CountdownWidgetProvider.class), null, null);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(this, "请在桌面长按空白处 → 小部件 → 刷题搭子，添加倒数日", Toast.LENGTH_LONG).show();
    }

    private void render() {
        listContainer.removeAllViews();
        if (events.isEmpty()) {
            TextView empty = UiKit.text(this, "还没有倒数日，点击右上角「+ 添加」创建考试日期", 14, UiKit.TEXT_SUB, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, UiKit.dp(this, 40), 0, UiKit.dp(this, 40));
            listContainer.addView(empty);
            return;
        }
        for (final CountdownStore.Event e : events) {
            int d = e.daysLeft();
            boolean past = d < 0;

            LinearLayout card = UiKit.card(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.addView(UiKit.text(this, e.name, 16, past ? "#94A3B8" : UiKit.TEXT_MAIN, true));
            left.addView(UiKit.text(this, e.dateText() + " · " + CountdownStore.daysLabel(e),
                    12.5f, past ? "#94A3B8" : UiKit.TEXT_SUB, false), UiKit.matchWrap(this, 3));
            card.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView big = UiKit.text(this, d == 0 ? "今天" : String.valueOf(Math.abs(d)), 26,
                    past ? "#94A3B8" : UiKit.BLUE, true);
            big.setPadding(UiKit.dp(this, 8), 0, UiKit.dp(this, 10), 0);
            card.addView(big);

            TextView del = UiKit.text(this, "🗑", 18, UiKit.TEXT_SUB, false);
            del.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 6), UiKit.dp(this, 4), UiKit.dp(this, 6));
            del.setOnClickListener(v -> confirmDelete(e));
            card.addView(del);

            card.setOnClickListener(v -> showEditDialog(e));

            LinearLayout.LayoutParams p = UiKit.matchWrap(this, 0);
            p.bottomMargin = UiKit.dp(this, 10);
            listContainer.addView(card, p);
        }
    }

    private void confirmDelete(final CountdownStore.Event e) {
        new AlertDialog.Builder(this)
                .setTitle("删除倒数日")
                .setMessage("确定删除「" + e.name + "」吗？")
                .setPositiveButton("删除", (d, w) -> {
                    events.remove(e);
                    CountdownStore.save(this, events);
                    render();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showEditDialog(final CountdownStore.Event existing) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 16);
        box.setPadding(pad, pad, pad, pad);

        box.addView(UiKit.text(this, "名称（如：国考笔试）", 13, UiKit.TEXT_SUB, false));
        final EditText etName = new EditText(this);
        etName.setSingleLine(true);
        etName.setHint("考试名称");
        if (existing != null) etName.setText(existing.name);
        box.addView(etName);

        final Calendar picked = Calendar.getInstance();
        if (existing != null) {
            picked.set(existing.year, existing.month - 1, existing.day);
        } else {
            picked.add(Calendar.DAY_OF_MONTH, 30);
        }
        final int[] ymd = {picked.get(Calendar.YEAR), picked.get(Calendar.MONTH) + 1, picked.get(Calendar.DAY_OF_MONTH)};

        final Button btnDate = UiKit.button(this, dateLabel(ymd), "#E2E8F0", "#1E293B");
        btnDate.setOnClickListener(v -> new DatePickerDialog(this, (view, y, m, d) -> {
            ymd[0] = y;
            ymd[1] = m + 1;
            ymd[2] = d;
            btnDate.setText(dateLabel(ymd));
        }, ymd[0], ymd[1] - 1, ymd[2]).show());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 42));
        bp.topMargin = UiKit.dp(this, 12);
        box.addView(btnDate, bp);

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "添加倒数日" : "修改倒数日")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String name = etName.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "名称不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (existing == null) {
                        events.add(new CountdownStore.Event(System.currentTimeMillis(), name, ymd[0], ymd[1], ymd[2]));
                    } else {
                        existing.name = name;
                        existing.year = ymd[0];
                        existing.month = ymd[1];
                        existing.day = ymd[2];
                    }
                    CountdownStore.sort(events);
                    CountdownStore.save(this, events);
                    render();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static String dateLabel(int[] ymd) {
        return "📅 考试日期：" + ymd[0] + "-" + ymd[1] + "-" + ymd[2] + "（点击修改）";
    }
}

package com.shuatidazi.app.verify;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shuatidazi.app.ModelStore;
import com.shuatidazi.app.OcrRouter;
import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.model.ModelHealthTracker;

import java.util.ArrayList;
import java.util.List;

/**
 * 核对浮窗右侧按厂家分组模型列表浮层（展示模型健康熔断冷却状态）。
 */
final class VerifyModelDrawer {
    interface OnModelPickedListener {
        void onModelPicked(ModelStore.ProviderConfig provider, OcrRouter.Route route);
    }

    private final Context ctx;
    private final OcrRouter.Config cfg;
    private final FrameLayout overlay;
    private final LinearLayout menuList;
    private final List<LinearLayout> allModelRows = new ArrayList<>();
    private final List<TextView> allModelChecks = new ArrayList<>();
    private final List<TextView> allModelNames = new ArrayList<>();
    private final List<TextView> allHealthBadges = new ArrayList<>();
    private final List<OcrRouter.Route> allModelRoutes = new ArrayList<>();
    private final List<Boolean> allModelHasKey = new ArrayList<>();

    private String currentRouteKey = "";
    private final Runnable onDismissed;
    private final OnModelPickedListener onModelPicked;

    VerifyModelDrawer(
            Context ctx,
            OcrRouter.Config cfg,
            boolean dark,
            Runnable onDismissed,
            OnModelPickedListener onModelPicked) {
        this.ctx = ctx;
        this.cfg = cfg;
        this.onDismissed = onDismissed;
        this.onModelPicked = onModelPicked;

        overlay = new FrameLayout(ctx);
        overlay.setBackgroundColor(Color.parseColor(dark ? "#55000000" : "#140F172A"));
        overlay.setVisibility(View.GONE);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> hide());
        overlay.setOnGenericMotionListener((v, ev) -> true);

        LinearLayout menuCard = new LinearLayout(ctx);
        menuCard.setOrientation(LinearLayout.VERTICAL);
        menuCard.setBackground(UiKit.rounded(ctx, UiKit.bgCard(ctx), 12, UiKit.border(ctx)));
        menuCard.setElevation(UiUtils.dp(ctx, 10));
        menuCard.setClickable(true);

        LinearLayout menuTopBar = new LinearLayout(ctx);
        menuTopBar.setOrientation(LinearLayout.HORIZONTAL);
        menuTopBar.setGravity(Gravity.CENTER_VERTICAL);
        menuTopBar.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 4));
        menuTopBar.addView(UiKit.text(ctx, "切换识别模型", 12f, UiKit.textSub(ctx), true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView btnClose = UiKit.text(ctx, "✕", 13.5f, UiKit.textMuted(ctx), true);
        btnClose.setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 2), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 2));
        btnClose.setOnClickListener(v -> hide());
        menuTopBar.addView(btnClose);
        menuCard.addView(menuTopBar);
        menuCard.addView(UiKit.hairline(ctx, 0));

        ScrollView menuScroll = new ScrollView(ctx);
        menuScroll.setVerticalScrollBarEnabled(true);
        menuList = new LinearLayout(ctx);
        menuList.setOrientation(LinearLayout.VERTICAL);
        menuList.setPadding(UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 6));
        menuScroll.addView(menuList);
        menuCard.addView(menuScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(
                UiUtils.dp(ctx, 232), ViewGroup.LayoutParams.WRAP_CONTENT);
        menuLp.gravity = Gravity.TOP | Gravity.END;
        menuLp.topMargin = UiUtils.dp(ctx, 6);
        menuLp.rightMargin = UiUtils.dp(ctx, 8);
        menuLp.bottomMargin = UiUtils.dp(ctx, 16);
        overlay.addView(menuCard, menuLp);

        populateRows();
    }

    View getOverlayView() {
        return overlay;
    }

    boolean isVisible() {
        return overlay.getVisibility() == View.VISIBLE;
    }

    void show(String activeRouteKey) {
        this.currentRouteKey = activeRouteKey == null ? "" : activeRouteKey;
        refreshHighlights();
        overlay.setVisibility(View.VISIBLE);
    }

    void hide() {
        overlay.setVisibility(View.GONE);
        if (onDismissed != null) onDismissed.run();
    }

    void updateCurrentRoute(String routeKey) {
        this.currentRouteKey = routeKey == null ? "" : routeKey;
        refreshHighlights();
    }

    private void populateRows() {
        boolean addedAnyGroup = false;
        for (int pass = 0; pass < 2; pass++) {
            boolean wantReady = (pass == 0);
            for (final ModelStore.ProviderConfig prov : cfg.providers) {
                final boolean hasKey = cfg.isProviderReady(prov);
                if (hasKey != wantReady) continue;
                List<OcrRouter.Route> pRoutes = OcrRouter.getRoutesForProvider(cfg, prov.id);
                if (pRoutes.isEmpty()) continue;

                if (addedAnyGroup) {
                    View sep = UiKit.hairline(ctx, 6);
                    LinearLayout.LayoutParams sepLp = (LinearLayout.LayoutParams) sep.getLayoutParams();
                    sepLp.topMargin = UiUtils.dp(ctx, 4);
                    sepLp.bottomMargin = UiUtils.dp(ctx, 4);
                    menuList.addView(sep);
                }
                addedAnyGroup = true;

                LinearLayout groupHeader = new LinearLayout(ctx);
                groupHeader.setOrientation(LinearLayout.HORIZONTAL);
                groupHeader.setGravity(Gravity.CENTER_VERTICAL);
                groupHeader.setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 3));

                View dot = new View(ctx);
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                String dotColor = prov.colorHex != null && !prov.colorHex.isEmpty()
                        ? prov.colorHex : ModelStore.getProviderColorHex(prov.id);
                dotBg.setColor(Color.parseColor(hasKey ? dotColor : UiKit.border(ctx)));
                dot.setBackground(dotBg);
                LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(UiUtils.dp(ctx, 7), UiUtils.dp(ctx, 7));
                dotLp.rightMargin = UiUtils.dp(ctx, 6);
                groupHeader.addView(dot, dotLp);

                groupHeader.addView(UiKit.text(ctx, prov.name, 11f, hasKey ? UiKit.textSub(ctx) : UiKit.textMuted(ctx), true),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (!hasKey) {
                    groupHeader.addView(UiKit.text(ctx, "未配置", 10f, UiKit.textMuted(ctx), false));
                }
                menuList.addView(groupHeader);

                for (final OcrRouter.Route targetRoute : pRoutes) {
                    final LinearLayout itemRow = new LinearLayout(ctx);
                    itemRow.setOrientation(LinearLayout.HORIZONTAL);
                    itemRow.setGravity(Gravity.CENTER_VERTICAL);
                    itemRow.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 7), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 7));

                    final TextView tvName = UiKit.text(ctx, targetRoute.shortLabel, 12.5f,
                            hasKey ? UiKit.textMain(ctx) : UiKit.textMuted(ctx), false);
                    tvName.setSingleLine(true);
                    tvName.setEllipsize(TextUtils.TruncateAt.END);
                    itemRow.addView(tvName, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    final TextView tvHealth = UiKit.text(ctx, "", 9.5f, UiKit.amberText(ctx), true);
                    tvHealth.setPadding(UiUtils.dp(ctx, 5), UiUtils.dp(ctx, 1), UiUtils.dp(ctx, 5), UiUtils.dp(ctx, 1));
                    tvHealth.setVisibility(View.GONE);
                    LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    hLp.leftMargin = UiUtils.dp(ctx, 4);
                    itemRow.addView(tvHealth, hLp);

                    if (!targetRoute.supportsVision()) {
                        TextView txtTag = UiKit.text(ctx, "文本", 9.5f, UiKit.textSub(ctx), true);
                        txtTag.setPadding(UiUtils.dp(ctx, 5), UiUtils.dp(ctx, 1), UiUtils.dp(ctx, 5), UiUtils.dp(ctx, 1));
                        txtTag.setBackground(UiKit.rounded(ctx, UiKit.bgSubtle(ctx), 6, null));
                        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        tLp.leftMargin = UiUtils.dp(ctx, 4);
                        itemRow.addView(txtTag, tLp);
                    }

                    if (targetRoute.paid) {
                        TextView paidTag = UiKit.text(ctx, "付费", 9.5f, UiKit.amberText(ctx), true);
                        paidTag.setPadding(UiUtils.dp(ctx, 5), UiUtils.dp(ctx, 1), UiUtils.dp(ctx, 5), UiUtils.dp(ctx, 1));
                        paidTag.setBackground(UiKit.rounded(ctx, UiKit.amberSoftBg(ctx), 6, null));
                        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        pLp.leftMargin = UiUtils.dp(ctx, 4);
                        itemRow.addView(paidTag, pLp);
                    }

                    final TextView tvCheck = UiKit.text(ctx, "✓", 13f, UiKit.blueText(ctx), true);
                    tvCheck.setPadding(UiUtils.dp(ctx, 6), 0, 0, 0);
                    itemRow.addView(tvCheck);

                    allModelRows.add(itemRow);
                    allModelNames.add(tvName);
                    allModelChecks.add(tvCheck);
                    allHealthBadges.add(tvHealth);
                    allModelRoutes.add(targetRoute);
                    allModelHasKey.add(hasKey);

                    itemRow.setOnHoverListener((v, event) -> {
                        boolean isCurrent = targetRoute.routeKey.equalsIgnoreCase(currentRouteKey);
                        if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !isCurrent) {
                            itemRow.setBackground(UiKit.rounded(ctx, UiKit.bgSubtle(ctx), 8, null));
                        } else if (event.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT && !isCurrent) {
                            itemRow.setBackground(null);
                        }
                        return false;
                    });

                    itemRow.setOnClickListener(v -> {
                        if (onModelPicked != null) onModelPicked.onModelPicked(prov, targetRoute);
                    });

                    menuList.addView(itemRow, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            }
        }
    }

    void refreshHighlights() {
        for (int i = 0; i < allModelRows.size(); i++) {
            LinearLayout rowView = allModelRows.get(i);
            TextView tvName = allModelNames.get(i);
            TextView tvCheck = allModelChecks.get(i);
            TextView tvHealth = allHealthBadges.get(i);
            OcrRouter.Route rInfo = allModelRoutes.get(i);
            boolean ready = allModelHasKey.get(i);
            boolean isCurrent = rInfo.routeKey.equalsIgnoreCase(currentRouteKey);

            if (isCurrent) {
                rowView.setBackground(UiKit.rounded(ctx, UiKit.blueSoftBg(ctx), 8, UiKit.blueSoftStroke(ctx)));
                tvName.setTextColor(Color.parseColor(UiKit.blueText(ctx)));
                tvName.setTypeface(null, Typeface.BOLD);
                tvCheck.setVisibility(View.VISIBLE);
            } else {
                rowView.setBackground(null);
                tvName.setTextColor(Color.parseColor(ready ? UiKit.textMain(ctx) : UiKit.textMuted(ctx)));
                tvName.setTypeface(null, Typeface.NORMAL);
                tvCheck.setVisibility(View.INVISIBLE);
            }

            String badge = ready ? ModelHealthTracker.getStatusBadge(rInfo.routeKey, rInfo.providerId) : "";
            if (!badge.isEmpty()) {
                boolean severe = ModelHealthTracker.isSevereBadge(rInfo.routeKey);
                tvHealth.setText(badge);
                tvHealth.setTextColor(Color.parseColor(severe ? UiKit.redText(ctx) : UiKit.amberText(ctx)));
                tvHealth.setBackground(UiKit.rounded(ctx, severe ? UiKit.redSoftBg(ctx) : UiKit.amberSoftBg(ctx), 6, null));
                tvHealth.setVisibility(View.VISIBLE);
            } else {
                tvHealth.setVisibility(View.GONE);
            }
        }
    }
}

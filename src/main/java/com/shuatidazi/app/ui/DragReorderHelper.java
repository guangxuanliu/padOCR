package com.shuatidazi.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.shuatidazi.app.UiKit;

/**
 * 公共纵向拖拽排序工具（复用于模型列表、常用语列表、渠道优先级列表）。
 */
public final class DragReorderHelper {
    private DragReorderHelper() {}

    public interface ReorderCallback {
        void onReordered(int fromIdx, int toIdx);
    }

    public interface RowStyleCallback {
        void applyStyle(View row, boolean dragging);
    }

    public static TextView createDragHandle(Context ctx) {
        TextView dragHandle = new TextView(ctx);
        dragHandle.setText("⠿");
        dragHandle.setTextColor(Color.parseColor(UiKit.textMuted(ctx)));
        dragHandle.setTextSize(18f);
        dragHandle.setGravity(Gravity.CENTER);
        dragHandle.setMinHeight(UiKit.dp(ctx, 40));
        int p = UiKit.dp(ctx, 6);
        dragHandle.setPadding(p, p, p, p);
        return dragHandle;
    }

    public static void applyDefaultCardRowStyle(Context ctx, View row, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(active ? UiKit.blueSoftBg(ctx) : UiKit.bgCard(ctx)));
        bg.setCornerRadius(UiKit.dp(ctx, 12));
        bg.setStroke(UiKit.dp(ctx, 1), Color.parseColor(active ? "#3B82F6" : UiKit.border(ctx)));
        row.setBackground(bg);
    }

    public static void attach(
            final Context ctx,
            final ScrollView scrollView,
            final LinearLayout listContainer,
            View dragHandle,
            final View row,
            final int rowGapPx,
            final int itemCount,
            final RowStyleCallback styleCallback,
            final ReorderCallback callback) {

        final int padPx = UiKit.dp(ctx, 4);
        final int elevPx = UiKit.dp(ctx, 8);
        dragHandle.setOnTouchListener(new View.OnTouchListener() {
            private float startRawY;
            private int startIdx = -1;
            private int targetIdx = -1;
            private float[] centers;
            private float minDy, maxDy;
            private float dragUnitH;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                try {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN: {
                            startIdx = listContainer.indexOfChild(row);
                            int count = listContainer.getChildCount();
                            if (startIdx < 0 || startIdx >= itemCount || count <= 1) {
                                startIdx = -1;
                                return false;
                            }
                            targetIdx = startIdx;
                            startRawY = event.getRawY();
                            centers = new float[count];
                            for (int k = 0; k < count; k++) {
                                View ch = listContainer.getChildAt(k);
                                centers[k] = (ch.getTop() + ch.getBottom()) * 0.5f;
                            }
                            View first = listContainer.getChildAt(0);
                            View last = listContainer.getChildAt(count - 1);
                            dragUnitH = row.getHeight() + rowGapPx;
                            minDy = first.getTop() - row.getTop() - padPx;
                            maxDy = last.getBottom() - row.getBottom() + padPx;

                            if (scrollView != null) scrollView.requestDisallowInterceptTouchEvent(true);
                            if (styleCallback != null) {
                                styleCallback.applyStyle(row, true);
                            } else {
                                applyDefaultCardRowStyle(ctx, row, true);
                            }
                            row.setTranslationZ(elevPx);
                            row.setElevation(elevPx);
                            return true;
                        }
                        case MotionEvent.ACTION_MOVE: {
                            if (startIdx < 0 || centers == null) return false;
                            if (scrollView != null) scrollView.requestDisallowInterceptTouchEvent(true);
                            float dy = event.getRawY() - startRawY;
                            if (dy < minDy) dy = minDy;
                            if (dy > maxDy) dy = maxDy;
                            row.setTranslationY(dy);

                            float draggedCenter = centers[startIdx] + dy;
                            int newTarget = startIdx;
                            if (dy > 0) {
                                for (int k = startIdx + 1; k < centers.length; k++) {
                                    if (draggedCenter > centers[k]) newTarget = k;
                                }
                            } else if (dy < 0) {
                                for (int k = startIdx - 1; k >= 0; k--) {
                                    if (draggedCenter < centers[k]) newTarget = k;
                                }
                            }

                            if (newTarget != targetIdx) {
                                targetIdx = newTarget;
                                for (int k = 0; k < listContainer.getChildCount(); k++) {
                                    if (k == startIdx) continue;
                                    View ch = listContainer.getChildAt(k);
                                    float shift = 0f;
                                    if (targetIdx > startIdx && k > startIdx && k <= targetIdx) {
                                        shift = -dragUnitH;
                                    } else if (targetIdx < startIdx && k >= targetIdx && k < startIdx) {
                                        shift = dragUnitH;
                                    }
                                    ch.animate().translationY(shift).setDuration(110).start();
                                }
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL: {
                            if (scrollView != null) scrollView.requestDisallowInterceptTouchEvent(false);
                            if (startIdx >= 0) {
                                for (int k = 0; k < listContainer.getChildCount(); k++) {
                                    View ch = listContainer.getChildAt(k);
                                    ch.animate().cancel();
                                    ch.setTranslationY(0f);
                                }
                                row.setTranslationZ(0f);
                                row.setElevation(0f);
                                if (styleCallback != null) {
                                    styleCallback.applyStyle(row, false);
                                } else {
                                    applyDefaultCardRowStyle(ctx, row, false);
                                }
                                if (targetIdx >= 0 && targetIdx != startIdx && targetIdx < itemCount && callback != null) {
                                    callback.onReordered(startIdx, targetIdx);
                                }
                            }
                            startIdx = -1;
                            targetIdx = -1;
                            centers = null;
                            return true;
                        }
                        default:
                            return false;
                    }
                } catch (Throwable t) {
                    startIdx = -1;
                    targetIdx = -1;
                    centers = null;
                    return false;
                }
            }
        });
    }
}

package com.shuatidazi.app.verify;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * 零依赖轻量流式布局：用于英文「分词点选」词块自动换行排布。
 */
public final class WordFlowLayout extends ViewGroup {
    private final int hGap;
    private final int vGap;

    public WordFlowLayout(Context context, int hGapPx, int vGapPx) {
        super(context);
        this.hGap = hGapPx;
        this.vGap = vGapPx;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int maxW = MeasureSpec.getSize(widthMeasureSpec);
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        if (widthMode == MeasureSpec.UNSPECIFIED || maxW <= 0) {
            maxW = getResources().getDisplayMetrics().widthPixels;
        }
        int availW = Math.max(1, maxW - getPaddingLeft() - getPaddingRight());
        int x = 0;
        int y = 0;
        int rowH = 0;
        int childCount = getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            child.measure(
                    MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int cw = child.getMeasuredWidth();
            int ch = child.getMeasuredHeight();
            if (x > 0 && x + cw > availW) {
                x = 0;
                y += rowH + vGap;
                rowH = 0;
            }
            x += cw + hGap;
            if (ch > rowH) rowH = ch;
        }
        int totalH = y + rowH + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(resolveSize(maxW, widthMeasureSpec), resolveSize(totalH, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int availW = Math.max(1, (r - l) - getPaddingLeft() - getPaddingRight());
        int x = getPaddingLeft();
        int y = getPaddingTop();
        int rowH = 0;
        int childCount = getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int cw = child.getMeasuredWidth();
            int ch = child.getMeasuredHeight();
            if (x > getPaddingLeft() && (x - getPaddingLeft()) + cw > availW) {
                x = getPaddingLeft();
                y += rowH + vGap;
                rowH = 0;
            }
            child.layout(x, y, x + cw, y + ch);
            x += cw + hGap;
            if (ch > rowH) rowH = ch;
        }
    }
}

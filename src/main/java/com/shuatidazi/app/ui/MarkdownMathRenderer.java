package com.shuatidazi.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineBackgroundSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.TypefaceSpan;

import com.shuatidazi.app.UiKit;
import com.shuatidazi.app.core.UiUtils;

/**
 * 纯原生 Android Spannable 渲染器（零 WebView、零第三方库）：
 * 将 {@link MarkdownMathParser} 的解析结果挂载为适配深浅色护眼主题的富文本与原生上下分式 Span。
 */
public final class MarkdownMathRenderer {
    private MarkdownMathRenderer() {}

    public static SpannableStringBuilder render(Context ctx, String rawMarkdown) {
        MarkdownMathParser.ParsedDoc doc = MarkdownMathParser.parse(rawMarkdown);
        SpannableStringBuilder ssb = new SpannableStringBuilder(doc.displayText);
        if (doc.displayText.isEmpty() || doc.spans.isEmpty()) {
            return ssb;
        }

        boolean dark = UiKit.isDark(ctx);
        int headingColor = Color.parseColor(UiKit.textMain(ctx));
        int accentColor = Color.parseColor(UiKit.blueText(ctx));
        int mathColor = Color.parseColor(dark ? "#93C5FD" : "#1E40AF");
        int codeFg = Color.parseColor(dark ? "#E2E8F0" : "#0F172A");
        int codeBg = Color.parseColor(dark ? "#0F172A" : "#EEF2F7");
        int quoteBar = Color.parseColor(dark ? "#60A5FA" : "#3B82F6");
        int quoteFg = Color.parseColor(UiKit.textBody(ctx));
        int hrColor = Color.parseColor(UiKit.border(ctx));
        int padUnit = UiUtils.dp(ctx, 1);

        int len = ssb.length();
        for (MarkdownMathParser.SpanSpec sp : doc.spans) {
            int s = Math.max(0, Math.min(len, sp.start));
            int e = Math.max(0, Math.min(len, sp.end));
            if (e <= s) continue;

            switch (sp.kind) {
                case HEADING_1:
                    ssb.setSpan(new StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new RelativeSizeSpan(1.20f), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(headingColor), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case HEADING_2:
                    ssb.setSpan(new StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new RelativeSizeSpan(1.12f), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(headingColor), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case HEADING_3:
                    ssb.setSpan(new StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new RelativeSizeSpan(1.06f), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(headingColor), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case BOLD:
                    ssb.setSpan(new StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case ITALIC:
                    ssb.setSpan(new StyleSpan(Typeface.ITALIC), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case STRIKETHROUGH:
                    ssb.setSpan(new StrikethroughSpan(), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case INLINE_CODE:
                    ssb.setSpan(new TypefaceSpan("monospace"), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new RelativeSizeSpan(0.92f), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new BackgroundColorSpan(codeBg), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(codeFg), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case CODE_BLOCK:
                    ssb.setSpan(new TypefaceSpan("monospace"), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new RelativeSizeSpan(0.90f), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(codeFg), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new CodeBlockBgSpan(codeBg, Math.max(8, padUnit * 8)), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case BLOCKQUOTE:
                    ssb.setSpan(new QuoteStripeSpan(quoteBar, Math.max(2, padUnit * 3), Math.max(8, padUnit * 10)),
                            s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(quoteFg), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case BULLET_MARKER:
                case ORDERED_MARKER:
                    ssb.setSpan(new ForegroundColorSpan(accentColor), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case LIST_INDENT: {
                    int base = Math.max(6, padUnit * 8);
                    int step = Math.max(10, padUnit * 14);
                    int first = sp.indentLevel * step;
                    int rest = first + base;
                    ssb.setSpan(new LeadingMarginSpan.Standard(first, rest), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                }
                case HORIZONTAL_RULE:
                    ssb.setSpan(new ForegroundColorSpan(hrColor), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case MATH_INLINE:
                case MATH_BLOCK:
                    ssb.setSpan(new ForegroundColorSpan(mathColor), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case SUPERSCRIPT:
                    ssb.setSpan(new SuperscriptSpan(), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new RelativeSizeSpan(0.76f), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case SUBSCRIPT:
                    ssb.setSpan(new SubscriptSpan(), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new RelativeSizeSpan(0.76f), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case STACKED_FRACTION:
                    if (sp.numerator != null && sp.denominator != null) {
                        ssb.setSpan(new StackedFractionSpan(sp.numerator, sp.denominator, mathColor),
                                s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    break;
            }
        }
        return ssb;
    }

    /** 原生上下分式 ReplacementSpan：绘制分子/横线/分母，并在 fm != null 时扩展行高避免上下行重叠。 */
    public static final class StackedFractionSpan extends ReplacementSpan {
        private static final float SCRIPT_SCALE = 0.78f;
        private final String numerator;
        private final String denominator;
        private final int color;

        public StackedFractionSpan(String numerator, String denominator, int color) {
            this.numerator = numerator;
            this.denominator = denominator;
            this.color = color;
        }

        private float setupFractionPaint(Paint basePaint) {
            float origSize = basePaint.getTextSize();
            basePaint.setTextSize(origSize * SCRIPT_SCALE);
            return origSize;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            float origSize = setupFractionPaint(paint);
            float padH = Math.max(4f, origSize * 0.22f);
            float numW = paint.measureText(numerator);
            float denW = paint.measureText(denominator);
            int width = (int) Math.ceil(Math.max(numW, denW) + padH * 2f);

            Paint.FontMetricsInt subFm = paint.getFontMetricsInt();
            float gap = Math.max(2f, origSize * 0.14f);
            float axisY = -origSize * 0.28f;
            float numHeight = Math.max(1f, subFm.descent - subFm.ascent);
            float denHeight = Math.max(1f, subFm.descent - subFm.ascent);
            int neededAscent = (int) Math.floor(axisY - gap - numHeight);
            int neededDescent = (int) Math.ceil(axisY + gap + denHeight);

            paint.setTextSize(origSize);
            if (fm != null) {
                fm.ascent = Math.min(fm.ascent, neededAscent);
                fm.top = Math.min(fm.top, neededAscent - 2);
                fm.descent = Math.max(fm.descent, neededDescent);
                fm.bottom = Math.max(fm.bottom, neededDescent + 2);
            }
            return width;
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end,
                         float x, int top, int y, int bottom, Paint paint) {
            int origColor = paint.getColor();
            float origStroke = paint.getStrokeWidth();
            float origSize = setupFractionPaint(paint);
            Paint.FontMetricsInt subFm = paint.getFontMetricsInt();

            float padH = Math.max(4f, origSize * 0.22f);
            float numW = paint.measureText(numerator);
            float denW = paint.measureText(denominator);
            float totalW = Math.max(numW, denW) + padH * 2f;
            float axisY = y - origSize * 0.28f;
            float gap = Math.max(2f, origSize * 0.14f);

            paint.setColor(color);
            paint.setStrokeWidth(Math.max(1.5f, origSize * 0.06f));

            float numBaseline = axisY - gap - subFm.descent;
            float denBaseline = axisY + gap - subFm.ascent;
            canvas.drawText(numerator, x + (totalW - numW) * 0.5f, numBaseline, paint);
            canvas.drawLine(x + padH * 0.35f, axisY, x + totalW - padH * 0.35f, axisY, paint);
            canvas.drawText(denominator, x + (totalW - denW) * 0.5f, denBaseline, paint);

            paint.setTextSize(origSize);
            paint.setColor(origColor);
            paint.setStrokeWidth(origStroke);
        }
    }

    /** 代码块整行背景与左缩进 Span。 */
    private static final class CodeBlockBgSpan implements LineBackgroundSpan, LeadingMarginSpan {
        private final int bgColor;
        private final int padPx;

        CodeBlockBgSpan(int bgColor, int padPx) {
            this.bgColor = bgColor;
            this.padPx = padPx;
        }

        @Override
        public int getLeadingMargin(boolean first) {
            return padPx;
        }

        @Override
        public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top, int baseline,
                                      int bottom, CharSequence text, int start, int end, boolean first, Layout layout) {
        }

        @Override
        public void drawBackground(Canvas canvas, Paint paint, int left, int right, int top, int baseline,
                                   int bottom, CharSequence text, int start, int end, int lineNumber) {
            int origColor = paint.getColor();
            paint.setColor(bgColor);
            canvas.drawRect(new RectF(left, top, right, bottom), paint);
            paint.setColor(origColor);
        }
    }

    /** 引用块左侧竖条 Span。 */
    private static final class QuoteStripeSpan implements LeadingMarginSpan {
        private final int stripeColor;
        private final int stripeWidthPx;
        private final int gapPx;

        QuoteStripeSpan(int stripeColor, int stripeWidthPx, int gapPx) {
            this.stripeColor = stripeColor;
            this.stripeWidthPx = stripeWidthPx;
            this.gapPx = gapPx;
        }

        @Override
        public int getLeadingMargin(boolean first) {
            return stripeWidthPx + gapPx;
        }

        @Override
        public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top, int baseline,
                                      int bottom, CharSequence text, int start, int end, boolean first, Layout layout) {
            int origColor = p.getColor();
            Paint.Style origStyle = p.getStyle();
            p.setColor(stripeColor);
            p.setStyle(Paint.Style.FILL);
            float l = dir >= 0 ? x : x - stripeWidthPx;
            float r = l + stripeWidthPx;
            c.drawRect(l, top, r, bottom, p);
            p.setColor(origColor);
            p.setStyle(origStyle);
        }
    }
}

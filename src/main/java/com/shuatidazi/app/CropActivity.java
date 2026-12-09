package com.shuatidazi.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;

public class CropActivity extends Activity {
    private static Bitmap pendingBitmap;

    private Bitmap fullScreenBmp;
    private CropOverlayView cropView;
    private LinearLayout actionBar;
    private TextView tvTopTip;

    public static synchronized void setPendingBitmap(Bitmap bmp) {
        if (pendingBitmap != null && !pendingBitmap.isRecycled() && pendingBitmap != bmp) {
            pendingBitmap.recycle();
        }
        pendingBitmap = bmp;
    }

    private static synchronized Bitmap takePendingBitmap() {
        Bitmap bmp = pendingBitmap;
        pendingBitmap = null;
        return bmp;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);

        fullScreenBmp = takePendingBitmap();
        if (fullScreenBmp == null || fullScreenBmp.isRecycled()) {
            Toast.makeText(this, "未获取到截屏画面", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        cropView = new CropOverlayView(this, fullScreenBmp, hasValidSelection -> {
            actionBar.setVisibility(hasValidSelection ? View.VISIBLE : View.GONE);
            tvTopTip.setText(hasValidSelection
                    ? "选区就绪：拖动微调 · Enter 提取 · R 处理 · 滚轮/L 长截图 · Esc 取消"
                    : "🖱️ 鼠标或手指拖拽框选题目区域 · 按 Esc 退出");
        });
        root.addView(cropView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 顶部半透明提示条
        tvTopTip = new TextView(this);
        tvTopTip.setText("🖱️ 鼠标或手指拖拽框选题目区域 · 按 Esc 退出");
        tvTopTip.setTextColor(Color.WHITE);
        tvTopTip.setTextSize(13.5f);
        tvTopTip.setTypeface(null, Typeface.BOLD);
        tvTopTip.setPadding(dp(16), dp(8), dp(16), dp(8));
        GradientDrawable tipBg = new GradientDrawable();
        tipBg.setColor(Color.parseColor("#CC0F172A"));
        tipBg.setCornerRadius(dp(20));
        tvTopTip.setBackground(tipBg);
        FrameLayout.LayoutParams tipLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tipLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        tipLp.topMargin = dp(20);
        root.addView(tvTopTip, tipLp);

        // 底部浮动操作条（选区完成后显示）
        actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.HORIZONTAL);
        actionBar.setGravity(Gravity.CENTER_VERTICAL);
        actionBar.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(Color.parseColor("#E61E293B"));
        barBg.setCornerRadius(dp(14));
        barBg.setStroke(dp(1), Color.parseColor("#475569"));
        actionBar.setBackground(barBg);
        actionBar.setVisibility(View.GONE);

        Button btnOcr = MainActivity.createActionButton(this, "📝 文字提取 (Enter)", "#2563EB", "#FFFFFF");
        btnOcr.setTextSize(14);
        btnOcr.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        b1.rightMargin = dp(10);
        btnOcr.setOnClickListener(v -> confirmCrop(true));
        actionBar.addView(btnOcr, b1);

        Button btnRedact = MainActivity.createActionButton(this, "🎨 图片处理 (R)", "#0F766E", "#FFFFFF");
        btnRedact.setTextSize(14);
        btnRedact.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        b2.rightMargin = dp(10);
        btnRedact.setOnClickListener(v -> confirmCrop(false));
        actionBar.addView(btnRedact, b2);

        Button btnLongShot = MainActivity.createActionButton(this, "📜 长截图 (L)", "#7C3AED", "#FFFFFF");
        btnLongShot.setTextSize(14);
        btnLongShot.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout.LayoutParams bLong = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        bLong.rightMargin = dp(10);
        btnLongShot.setOnClickListener(v -> startLongScreenshot());
        actionBar.addView(btnLongShot, bLong);

        Button btnCancel = MainActivity.createActionButton(this, "取消 (Esc)", "#475569", "#F8FAFC");
        btnCancel.setTextSize(13.5f);
        btnCancel.setPadding(dp(14), 0, dp(14), 0);
        btnCancel.setOnClickListener(v -> {
            finishAndRemoveTask();
            overridePendingTransition(0, 0);
        });
        actionBar.addView(btnCancel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        barLp.bottomMargin = dp(28);
        root.addView(actionBar, barLp);

        setContentView(root);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
            finishAndRemoveTask();
            overridePendingTransition(0, 0);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (cropView != null && cropView.hasValidSelection()) {
                confirmCrop(true);
                return true;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_R) {
            if (cropView != null && cropView.hasValidSelection()) {
                confirmCrop(false);
                return true;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_L) {
            if (cropView != null && cropView.hasValidSelection()) {
                startLongScreenshot();
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (event != null
                && event.getAction() == MotionEvent.ACTION_SCROLL
                && cropView != null
                && cropView.hasValidSelection()) {
            float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (Math.abs(vScroll) > 0f) {
                startLongScreenshot();
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    private void startLongScreenshot() {
        if (cropView == null || !cropView.hasValidSelection() || fullScreenBmp == null || fullScreenBmp.isRecycled()) {
            Toast.makeText(this, "请先框选区域", Toast.LENGTH_SHORT).show();
            return;
        }
        Rect pixelRect = cropView.getSelectionPixelRect();
        Bitmap initialCrop = cropView.cropSelectedBitmap();
        if (pixelRect == null || initialCrop == null) {
            Toast.makeText(this, "选区过小，请重新框选", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean started = LongScreenshotManager.start(
                this, initialCrop, pixelRect, fullScreenBmp.getWidth(), fullScreenBmp.getHeight());
        if (started) {
            finishAndRemoveTask();
            overridePendingTransition(0, 0);
        }
    }

    private void confirmCrop(boolean directOcr) {
        Bitmap cropped = cropView.cropSelectedBitmap();
        if (cropped == null) {
            Toast.makeText(this, "请先框选题目区域", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            File outFile = new File(getCacheDir(), "area_crop_" + System.currentTimeMillis() + ".png");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                cropped.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            cropped.recycle();

            if (directOcr) {
                Intent intent = new Intent(this, MainActivity.class);
                intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, outFile.getAbsolutePath());
                intent.putExtra(MainActivity.EXTRA_DIRECT_OCR, true);
                startActivity(intent);
            } else {
                Intent intent = new Intent(this, RedactActivity.class);
                intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, outFile.getAbsolutePath());
                startActivity(intent);
            }
            finish();
            overridePendingTransition(0, 0);
        } catch (Exception e) {
            Toast.makeText(this, "❌ 裁剪保存失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        if (fullScreenBmp != null && !fullScreenBmp.isRecycled()) {
            fullScreenBmp.recycle();
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return MainActivity.dp(this, v);
    }

    private interface SelectionListener {
        void onChanged(boolean hasValid);
    }

    private static class CropOverlayView extends View {
        private static final int MODE_NONE = 0;
        private static final int MODE_NEW = 1;
        private static final int MODE_MOVE = 2;
        private static final int MODE_RESIZE = 3;

        private static final int EDGE_L = 1;
        private static final int EDGE_T = 2;
        private static final int EDGE_R = 4;
        private static final int EDGE_B = 8;

        private final Bitmap bmp;
        private final SelectionListener listener;
        private final RectF bmpRect = new RectF();
        private final RectF selRect = new RectF();
        private final RectF downRect = new RectF();
        private boolean hasSel = false;
        private float startX, startY;
        private int dragMode = MODE_NONE;
        private int resizeMask = 0;

        private final Paint dimPaint = new Paint();
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handleFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handleStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CropOverlayView(Context ctx, Bitmap bmp, SelectionListener listener) {
            super(ctx);
            this.bmp = bmp;
            this.listener = listener;

            dimPaint.setColor(Color.parseColor("#88000000"));
            dimPaint.setStyle(Paint.Style.FILL);

            borderPaint.setColor(Color.parseColor("#3B82F6"));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(MainActivity.dp(ctx, 2));

            handleFillPaint.setColor(Color.WHITE);
            handleFillPaint.setStyle(Paint.Style.FILL);

            handleStrokePaint.setColor(Color.parseColor("#2563EB"));
            handleStrokePaint.setStyle(Paint.Style.STROKE);
            handleStrokePaint.setStrokeWidth(MainActivity.dp(ctx, 2));

            badgeBgPaint.setColor(Color.parseColor("#CC0F172A"));
            badgeTextPaint.setColor(Color.WHITE);
            badgeTextPaint.setTextSize(MainActivity.dp(ctx, 12));
        }

        boolean hasValidSelection() {
            return hasSel && selRect.width() >= 20f && selRect.height() >= 20f;
        }

        private void computeBmpRect(int vw, int vh) {
            if (vw <= 0 || vh <= 0 || bmp.isRecycled()) return;
            float bw = bmp.getWidth();
            float bh = bmp.getHeight();
            float scale = Math.min(vw / bw, vh / bh);
            float drawW = bw * scale;
            float drawH = bh * scale;
            float left = (vw - drawW) * 0.5f;
            float top = (vh - drawH) * 0.5f;
            bmpRect.set(left, top, left + drawW, top + drawH);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            computeBmpRect(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (bmp.isRecycled()) return;
            if (bmpRect.isEmpty()) computeBmpRect(getWidth(), getHeight());

            canvas.drawBitmap(bmp, null, bmpRect, null);

            if (!hasSel) {
                canvas.drawRect(bmpRect, dimPaint);
                return;
            }

            // 四周压暗，选区高亮
            canvas.drawRect(0, 0, getWidth(), selRect.top, dimPaint);
            canvas.drawRect(0, selRect.bottom, getWidth(), getHeight(), dimPaint);
            canvas.drawRect(0, selRect.top, selRect.left, selRect.bottom, dimPaint);
            canvas.drawRect(selRect.right, selRect.top, getWidth(), selRect.bottom, dimPaint);

            canvas.drawRect(selRect, borderPaint);

            if (hasValidSelection()) {
                float r = MainActivity.dp(getContext(), 5);
                float midX = selRect.centerX();
                float midY = selRect.centerY();
                float[] hx = {selRect.left, midX, selRect.right, selRect.right, selRect.right, midX, selRect.left, selRect.left};
                float[] hy = {selRect.top, selRect.top, selRect.top, midY, selRect.bottom, selRect.bottom, selRect.bottom, midY};
                for (int i = 0; i < hx.length; i++) {
                    canvas.drawCircle(hx[i], hy[i], r, handleFillPaint);
                    canvas.drawCircle(hx[i], hy[i], r, handleStrokePaint);
                }
            }

            int pxW = Math.round(selRect.width() * bmp.getWidth() / Math.max(1f, bmpRect.width()));
            int pxH = Math.round(selRect.height() * bmp.getHeight() / Math.max(1f, bmpRect.height()));
            String dimText = pxW + " × " + pxH;
            float tw = badgeTextPaint.measureText(dimText);
            float pad = MainActivity.dp(getContext(), 6);
            float boxH = MainActivity.dp(getContext(), 22);
            float bx = Math.max(8f, Math.min(selRect.left, getWidth() - tw - pad * 2 - 8f));
            float by = (selRect.top > boxH + 12f) ? (selRect.top - boxH - 6f) : (selRect.top + 8f);
            canvas.drawRoundRect(bx, by, bx + tw + pad * 2, by + boxH, 8f, 8f, badgeBgPaint);
            canvas.drawText(dimText, bx + pad, by + boxH - MainActivity.dp(getContext(), 6), badgeTextPaint);
        }

        private int hitTestEdges(float x, float y) {
            if (!hasValidSelection()) return 0;
            float hit = MainActivity.dp(getContext(), 20);
            boolean inY = (y >= selRect.top - hit && y <= selRect.bottom + hit);
            boolean inX = (x >= selRect.left - hit && x <= selRect.right + hit);

            int mask = 0;
            if (inY) {
                float dl = Math.abs(x - selRect.left);
                float dr = Math.abs(x - selRect.right);
                if (dl <= hit && dl <= dr) mask |= EDGE_L;
                else if (dr <= hit) mask |= EDGE_R;
            }
            if (inX) {
                float dt = Math.abs(y - selRect.top);
                float db = Math.abs(y - selRect.bottom);
                if (dt <= hit && dt <= db) mask |= EDGE_T;
                else if (db <= hit) mask |= EDGE_B;
            }
            return mask;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (bmpRect.isEmpty()) computeBmpRect(getWidth(), getHeight());
            float x = Math.max(bmpRect.left, Math.min(bmpRect.right, event.getX()));
            float y = Math.max(bmpRect.top, Math.min(bmpRect.bottom, event.getY()));

            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX = x;
                    startY = y;
                    if (hasValidSelection()) {
                        resizeMask = hitTestEdges(x, y);
                        if (resizeMask != 0) {
                            dragMode = MODE_RESIZE;
                            downRect.set(selRect);
                            invalidate();
                            return true;
                        }
                        if (selRect.contains(x, y)) {
                            dragMode = MODE_MOVE;
                            downRect.set(selRect);
                            invalidate();
                            return true;
                        }
                    }
                    dragMode = MODE_NEW;
                    resizeMask = 0;
                    selRect.set(x, y, x, y);
                    hasSel = true;
                    if (listener != null) listener.onChanged(false);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragMode == MODE_MOVE) {
                        float dx = x - startX;
                        float dy = y - startY;
                        float w = downRect.width();
                        float h = downRect.height();
                        float nl = Math.max(bmpRect.left, Math.min(bmpRect.right - w, downRect.left + dx));
                        float nt = Math.max(bmpRect.top, Math.min(bmpRect.bottom - h, downRect.top + dy));
                        selRect.set(nl, nt, nl + w, nt + h);
                    } else if (dragMode == MODE_RESIZE) {
                        float dx = x - startX;
                        float dy = y - startY;
                        float minSize = 24f;
                        float l = downRect.left;
                        float t = downRect.top;
                        float r = downRect.right;
                        float b = downRect.bottom;
                        if ((resizeMask & EDGE_L) != 0) {
                            l = Math.max(bmpRect.left, Math.min(r - minSize, l + dx));
                        }
                        if ((resizeMask & EDGE_R) != 0) {
                            r = Math.min(bmpRect.right, Math.max(l + minSize, r + dx));
                        }
                        if ((resizeMask & EDGE_T) != 0) {
                            t = Math.max(bmpRect.top, Math.min(b - minSize, t + dy));
                        }
                        if ((resizeMask & EDGE_B) != 0) {
                            b = Math.min(bmpRect.bottom, Math.max(t + minSize, b + dy));
                        }
                        selRect.set(l, t, r, b);
                    } else if (dragMode == MODE_NEW) {
                        selRect.set(
                                Math.min(startX, x),
                                Math.min(startY, y),
                                Math.max(startX, x),
                                Math.max(startY, y));
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragMode = MODE_NONE;
                    resizeMask = 0;
                    if (!hasValidSelection()) {
                        hasSel = false;
                    }
                    if (listener != null) listener.onChanged(hasValidSelection());
                    invalidate();
                    return true;
                default:
                    return false;
            }
        }

        Rect getSelectionPixelRect() {
            if (!hasValidSelection() || bmpRect.width() <= 0 || bmpRect.height() <= 0) return null;
            float scaleX = (float) bmp.getWidth() / bmpRect.width();
            float scaleY = (float) bmp.getHeight() / bmpRect.height();

            int left = Math.max(0, Math.round((selRect.left - bmpRect.left) * scaleX));
            int top = Math.max(0, Math.round((selRect.top - bmpRect.top) * scaleY));
            int right = Math.min(bmp.getWidth(), Math.round((selRect.right - bmpRect.left) * scaleX));
            int bottom = Math.min(bmp.getHeight(), Math.round((selRect.bottom - bmpRect.top) * scaleY));

            if (right - left < 10 || bottom - top < 10) return null;
            return new Rect(left, top, right, bottom);
        }

        Bitmap cropSelectedBitmap() {
            Rect r = getSelectionPixelRect();
            if (r == null) return null;
            return Bitmap.createBitmap(bmp, r.left, r.top, r.width(), r.height());
        }
    }
}

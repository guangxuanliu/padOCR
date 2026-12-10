package com.shuatidazi.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;

public class CropActivity extends Activity {
    private static Bitmap pendingBitmap;

    private Bitmap fullScreenBmp;
    private FrameLayout rootLayout;
    private CropOverlayView cropView;
    private LinearLayout actionBar;
    private TextView tvTopTip;
    private volatile boolean isSaving = false;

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

        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.BLACK);

        cropView = new CropOverlayView(this, fullScreenBmp, (hasValidSelection, isDragging, selRect) -> {
            if (hasValidSelection && !isDragging) {
                actionBar.setVisibility(View.VISIBLE);
                positionActionBar(selRect);
            } else {
                actionBar.setVisibility(View.GONE);
            }
            tvTopTip.setText(hasValidSelection
                    ? "选区就绪：拖动微调 · ✓ 保存复制 · Enter 提取 · R 处理 · L/滚轮 长截图 · Esc 取消"
                    : "🖱️ 鼠标或手指拖拽框选题目区域 · 按 Esc 退出");
        });
        rootLayout.addView(cropView, new FrameLayout.LayoutParams(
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
        rootLayout.addView(tvTopTip, tipLp);

        // 仿 PixPin 紧凑图标浮动操作条（选区完成后贴合选区显示）
        actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.HORIZONTAL);
        actionBar.setGravity(Gravity.CENTER_VERTICAL);
        actionBar.setPadding(dp(6), dp(5), dp(6), dp(5));
        actionBar.setElevation(dp(8));
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(Color.parseColor("#F01E293B"));
        barBg.setCornerRadius(dp(12));
        barBg.setStroke(dp(1), Color.parseColor("#475569"));
        actionBar.setBackground(barBg);
        actionBar.setVisibility(View.GONE);

        IconActionButton btnOcr = createToolbarIcon(
                IconActionButton.ICON_OCR, Color.parseColor("#60A5FA"), "文字提取 (Enter)");
        btnOcr.setOnClickListener(v -> confirmCrop(true));
        addToolbarIcon(btnOcr, 2);

        IconActionButton btnRedact = createToolbarIcon(
                IconActionButton.ICON_EDIT, Color.parseColor("#E2E8F0"), "图片处理 (R)");
        btnRedact.setOnClickListener(v -> confirmCrop(false));
        addToolbarIcon(btnRedact, 2);

        IconActionButton btnLongShot = createToolbarIcon(
                IconActionButton.ICON_LONG_SHOT, Color.parseColor("#C084FC"), "长截图 (L)");
        btnLongShot.setOnClickListener(v -> startLongScreenshot());
        addToolbarIcon(btnLongShot, 4);

        // 分隔线（工具区 | 取消/完成区）
        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#475569"));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(dp(1), dp(22));
        divLp.leftMargin = dp(3);
        divLp.rightMargin = dp(5);
        actionBar.addView(divider, divLp);

        IconActionButton btnCancel = createToolbarIcon(
                IconActionButton.ICON_CANCEL, Color.parseColor("#F87171"), "取消 (Esc)");
        btnCancel.setOnClickListener(v -> {
            finishAndRemoveTask();
            overridePendingTransition(0, 0);
        });
        addToolbarIcon(btnCancel, 2);

        IconActionButton btnSaveCopy = createToolbarIcon(
                IconActionButton.ICON_CONFIRM, Color.parseColor("#4ADE80"), "保存并复制 (Ctrl+C)");
        btnSaveCopy.setOnClickListener(v -> saveAndCopyCrop());
        addToolbarIcon(btnSaveCopy, 0);

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.gravity = Gravity.TOP | Gravity.START;
        rootLayout.addView(actionBar, barLp);

        setContentView(rootLayout);
    }

    private IconActionButton createToolbarIcon(int iconType, int iconColor, String tooltip) {
        IconActionButton btn = new IconActionButton(this, iconType, iconColor);
        btn.setContentDescription(tooltip);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            btn.setTooltipText(tooltip);
        }
        return btn;
    }

    private void addToolbarIcon(View btn, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(38));
        if (rightMarginDp > 0) lp.rightMargin = dp(rightMarginDp);
        actionBar.addView(btn, lp);
    }

    private void positionActionBar(RectF selRect) {
        if (actionBar == null || rootLayout == null || selRect == null) return;
        int rootW = rootLayout.getWidth();
        int rootH = rootLayout.getHeight();
        if (rootW <= 0 || rootH <= 0) return;

        actionBar.measure(
                View.MeasureSpec.makeMeasureSpec(rootW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(rootH, View.MeasureSpec.AT_MOST));
        int barW = actionBar.getMeasuredWidth();
        int barH = actionBar.getMeasuredHeight();
        int gap = dp(10);
        int edgeMargin = dp(12);

        // 仿 PixPin：默认右对齐贴在选区下方，下方空间不足时贴在上方，否则贴在选区内右下角
        float targetX = selRect.right - barW;
        targetX = Math.max(edgeMargin, Math.min(rootW - barW - edgeMargin, targetX));

        float targetY;
        if (selRect.bottom + gap + barH <= rootH - edgeMargin) {
            targetY = selRect.bottom + gap;
        } else if (selRect.top - gap - barH >= edgeMargin) {
            targetY = selRect.top - gap - barH;
        } else {
            targetY = Math.max(edgeMargin, Math.min(rootH - barH - edgeMargin, selRect.bottom - gap - barH));
        }

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) actionBar.getLayoutParams();
        lp.leftMargin = Math.round(targetX);
        lp.topMargin = Math.round(targetY);
        actionBar.setLayoutParams(lp);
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
        if (keyCode == KeyEvent.KEYCODE_C || keyCode == KeyEvent.KEYCODE_S) {
            if (cropView != null && cropView.hasValidSelection()) {
                saveAndCopyCrop();
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    private void saveAndCopyCrop() {
        if (isSaving) return;
        Bitmap cropped = cropView != null ? cropView.cropSelectedBitmap() : null;
        if (cropped == null) {
            Toast.makeText(this, "请先框选题目区域", Toast.LENGTH_SHORT).show();
            return;
        }
        isSaving = true;
        final Context appCtx = getApplicationContext();
        new Thread(() -> {
            Uri savedUri = null;
            Exception error = null;
            try {
                savedUri = RedactActivity.saveBitmapToGallery(appCtx, cropped);
            } catch (Exception e) {
                error = e;
            } finally {
                if (!cropped.isRecycled()) {
                    cropped.recycle();
                }
            }
            final Uri resultUri = savedUri;
            final Exception finalErr = error;
            runOnUiThread(() -> {
                isSaving = false;
                if (finalErr != null || resultUri == null) {
                    String msg = finalErr != null ? finalErr.getMessage() : "保存图片失败";
                    Toast.makeText(appCtx, "❌ 保存失败: " + msg, Toast.LENGTH_LONG).show();
                    return;
                }
                RedactActivity.copyImageUriToClipboard(appCtx, resultUri);
                Toast.makeText(appCtx, "✅ 已保存到相册并复制图片到剪贴板", Toast.LENGTH_SHORT).show();
                if (!isFinishing() && !isDestroyed()) {
                    finishAndRemoveTask();
                    overridePendingTransition(0, 0);
                }
            });
        }).start();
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
        void onChanged(boolean hasValid, boolean isDragging, RectF selRect);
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
                            if (listener != null) listener.onChanged(true, true, selRect);
                            invalidate();
                            return true;
                        }
                        if (selRect.contains(x, y)) {
                            dragMode = MODE_MOVE;
                            downRect.set(selRect);
                            if (listener != null) listener.onChanged(true, true, selRect);
                            invalidate();
                            return true;
                        }
                    }
                    dragMode = MODE_NEW;
                    resizeMask = 0;
                    selRect.set(x, y, x, y);
                    hasSel = true;
                    if (listener != null) listener.onChanged(false, true, selRect);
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
                    if (listener != null) listener.onChanged(hasValidSelection(), false, selRect);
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

    /** 仿 PixPin 紧凑矢量图标按钮（支持鼠标悬停与按压高亮）。 */
    private static class IconActionButton extends View {
        static final int ICON_OCR = 0;
        static final int ICON_EDIT = 1;
        static final int ICON_LONG_SHOT = 2;
        static final int ICON_CANCEL = 3;
        static final int ICON_CONFIRM = 4;

        private final int iconType;
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path iconPath = new Path();
        private final RectF bgRect = new RectF();
        private final float cornerRadius;
        private final float strokeNormal;
        private final float strokeBold;
        private boolean hovered = false;

        IconActionButton(Context ctx, int iconType, int iconColor) {
            super(ctx);
            this.iconType = iconType;
            this.cornerRadius = MainActivity.dp(ctx, 8);
            float density = ctx.getResources().getDisplayMetrics().density;
            this.strokeNormal = Math.max(2f, 1.9f * density);
            this.strokeBold = Math.max(2.5f, 2.4f * density);

            iconPaint.setColor(iconColor);
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);

            bgPaint.setStyle(Paint.Style.FILL);
            setClickable(true);
            setFocusable(true);
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        @Override
        public boolean onHoverEvent(MotionEvent event) {
            if (event != null) {
                int act = event.getActionMasked();
                if (act == MotionEvent.ACTION_HOVER_ENTER) {
                    hovered = true;
                    invalidate();
                } else if (act == MotionEvent.ACTION_HOVER_EXIT) {
                    hovered = false;
                    invalidate();
                }
            }
            return super.onHoverEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (isPressed()) {
                bgPaint.setColor(Color.parseColor("#475569"));
                bgRect.set(1f, 1f, w - 1f, h - 1f);
                canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint);
            } else if (hovered) {
                bgPaint.setColor(Color.parseColor("#334155"));
                bgRect.set(1f, 1f, w - 1f, h - 1f);
                canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint);
            }

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float s = Math.min(w, h) * 0.27f;

            iconPath.reset();
            switch (iconType) {
                case ICON_OCR: {
                    iconPaint.setStrokeWidth(strokeNormal);
                    float leg = s * 0.44f;
                    // 四角扫描框
                    iconPath.moveTo(cx - s, cy - s + leg);
                    iconPath.lineTo(cx - s, cy - s);
                    iconPath.lineTo(cx - s + leg, cy - s);

                    iconPath.moveTo(cx + s - leg, cy - s);
                    iconPath.lineTo(cx + s, cy - s);
                    iconPath.lineTo(cx + s, cy - s + leg);

                    iconPath.moveTo(cx - s, cy + s - leg);
                    iconPath.lineTo(cx - s, cy + s);
                    iconPath.lineTo(cx - s + leg, cy + s);

                    iconPath.moveTo(cx + s - leg, cy + s);
                    iconPath.lineTo(cx + s, cy + s);
                    iconPath.lineTo(cx + s, cy + s - leg);

                    // 中间文字标识 T
                    iconPath.moveTo(cx - s * 0.42f, cy - s * 0.36f);
                    iconPath.lineTo(cx + s * 0.42f, cy - s * 0.36f);
                    iconPath.moveTo(cx, cy - s * 0.36f);
                    iconPath.lineTo(cx, cy + s * 0.46f);
                    canvas.drawPath(iconPath, iconPaint);
                    break;
                }
                case ICON_EDIT: {
                    iconPaint.setStrokeWidth(strokeNormal);
                    // 简洁画笔/编辑图标（斜向铅笔 + 底部基线）
                    iconPath.moveTo(cx - s * 0.78f, cy + s * 0.78f);
                    iconPath.lineTo(cx - s * 0.62f, cy + s * 0.20f);
                    iconPath.lineTo(cx + s * 0.34f, cy - s * 0.76f);
                    iconPath.lineTo(cx + s * 0.78f, cy - s * 0.32f);
                    iconPath.lineTo(cx - s * 0.18f, cy + s * 0.64f);
                    iconPath.close();
                    canvas.drawPath(iconPath, iconPaint);

                    // 笔身横纹与右下角基线
                    canvas.drawLine(cx + s * 0.12f, cy - s * 0.54f, cx + s * 0.56f, cy - s * 0.10f, iconPaint);
                    canvas.drawLine(cx + s * 0.12f, cy + s * 0.80f, cx + s * 0.82f, cy + s * 0.80f, iconPaint);
                    break;
                }
                case ICON_LONG_SHOT: {
                    iconPaint.setStrokeWidth(strokeNormal);
                    // 上方截屏框 + 下方滚动双箭头
                    RectF frame = new RectF(cx - s * 0.70f, cy - s * 0.88f, cx + s * 0.70f, cy + s * 0.10f);
                    canvas.drawRoundRect(frame, s * 0.22f, s * 0.22f, iconPaint);

                    iconPath.moveTo(cx - s * 0.42f, cy + s * 0.34f);
                    iconPath.lineTo(cx, cy + s * 0.68f);
                    iconPath.lineTo(cx + s * 0.42f, cy + s * 0.34f);

                    iconPath.moveTo(cx - s * 0.42f, cy + s * 0.72f);
                    iconPath.lineTo(cx, cy + s * 1.04f);
                    iconPath.lineTo(cx + s * 0.42f, cy + s * 0.72f);
                    canvas.drawPath(iconPath, iconPaint);
                    break;
                }
                case ICON_CANCEL: {
                    iconPaint.setStrokeWidth(strokeBold);
                    float r = s * 0.70f;
                    canvas.drawLine(cx - r, cy - r, cx + r, cy + r, iconPaint);
                    canvas.drawLine(cx + r, cy - r, cx - r, cy + r, iconPaint);
                    break;
                }
                case ICON_CONFIRM: {
                    iconPaint.setStrokeWidth(strokeBold);
                    iconPath.moveTo(cx - s * 0.80f, cy + s * 0.04f);
                    iconPath.lineTo(cx - s * 0.20f, cy + s * 0.64f);
                    iconPath.lineTo(cx + s * 0.86f, cy - s * 0.56f);
                    canvas.drawPath(iconPath, iconPaint);
                    break;
                }
                default:
                    break;
            }
        }
    }
}

package com.shuatidazi.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.redact.RedactExporter;
import com.shuatidazi.app.redact.SaveNameDialog;

import java.io.File;
import java.io.FileOutputStream;

public class CropActivity extends Activity {
    private static Bitmap pendingBitmap;

    private Bitmap fullScreenBmp;
    private FrameLayout rootLayout;
    private CropOverlayView cropView;
    private HorizontalScrollView actionBarScroll;
    private LinearLayout actionBar;
    private CaptureActionButton btnAiTarget;
    private TextView tvTopTip;
    private volatile boolean isSaving = false;
    private float lastPointerRawX = -1f;
    private float lastPointerRawY = -1f;
    private boolean lastPointerHoverCapable = false;
    private boolean launchingLongShot = false;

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
                actionBarScroll.setVisibility(View.VISIBLE);
                positionActionBar(selRect);
            } else {
                actionBarScroll.setVisibility(View.GONE);
            }
            tvTopTip.setText(hasValidSelection
                    ? "选区就绪：拖动微调 · A 发AI(长按切换) · H 分享 · ✓ 保存复制 · N 命名保存 · P 贴图 · Enter 提取 · R 处理 · L 长截图 · Esc 取消"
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

        // 仿 PixPin 紧凑图标浮动操作条（选区完成后贴合选区显示，窄屏可横滑不裁剪）
        actionBarScroll = new HorizontalScrollView(this);
        actionBarScroll.setHorizontalScrollBarEnabled(false);
        actionBarScroll.setElevation(dp(8));
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(Color.parseColor("#F01E293B"));
        barBg.setCornerRadius(dp(12));
        barBg.setStroke(dp(1), Color.parseColor("#475569"));
        actionBarScroll.setBackground(barBg);
        actionBarScroll.setVisibility(View.GONE);

        actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.HORIZONTAL);
        actionBar.setGravity(Gravity.CENTER_VERTICAL);
        actionBar.setPadding(dp(6), dp(5), dp(6), dp(5));

        CaptureActionButton btnOcr = createToolbarIcon(
                CaptureActionButton.ICON_OCR, Color.parseColor("#60A5FA"), "文字提取 (Enter)");
        btnOcr.setOnClickListener(v -> confirmCrop(true));
        addToolbarIcon(btnOcr, 2);

        CaptureActionButton btnRedact = createToolbarIcon(
                CaptureActionButton.ICON_EDIT, Color.parseColor("#E2E8F0"), "图片处理 (R)");
        btnRedact.setOnClickListener(v -> confirmCrop(false));
        addToolbarIcon(btnRedact, 2);

        CaptureActionButton btnLongShot = createToolbarIcon(
                CaptureActionButton.ICON_LONG_SHOT, Color.parseColor("#C084FC"), "长截图 (L)");
        btnLongShot.setOnClickListener(v -> startLongScreenshot());
        addToolbarIcon(btnLongShot, 2);

        CaptureActionButton btnPin = createToolbarIcon(
                CaptureActionButton.ICON_PIN, Color.parseColor("#38BDF8"), "贴图置顶 (P)");
        btnPin.setOnClickListener(v -> pinCurrentCrop());
        addToolbarIcon(btnPin, 4);

        // 分隔线（工具区 | 分享区）
        addToolbarDivider();

        AiTargetStore.Target curAi = AiTargetStore.load(this);
        btnAiTarget = new CaptureActionButton(
                this,
                CaptureActionButton.ICON_AI,
                Color.parseColor("#38BDF8"),
                "发送到 " + curAi.label + " (A · 长按切换大模型)",
                AiTargetStore.formatChipLabel(curAi));
        btnAiTarget.setOnClickListener(v -> shareCropToAi(AiTargetStore.load(this)));
        btnAiTarget.setOnLongClickListener(v -> {
            AiTargetDialogs.showPickerDialog(
                    this,
                    "🚀 发送截图到 AI（并设为默认）",
                    chosen -> {
                        refreshAiTargetBtn();
                        shareCropToAi(chosen);
                    },
                    null);
            return true;
        });
        LinearLayout.LayoutParams aiBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        aiBtnLp.rightMargin = dp(2);
        actionBar.addView(btnAiTarget, aiBtnLp);

        CaptureActionButton btnShare = createToolbarIcon(
                CaptureActionButton.ICON_SHARE, Color.parseColor("#A5B4FC"), "系统分享 (H)");
        btnShare.setOnClickListener(v -> shareCropToSystem());
        addToolbarIcon(btnShare, 4);

        // 分隔线（分享区 | 取消/完成区）
        addToolbarDivider();

        CaptureActionButton btnCancel = createToolbarIcon(
                CaptureActionButton.ICON_CANCEL, Color.parseColor("#F87171"), "取消 (Esc)");
        btnCancel.setOnClickListener(v -> {
            finishAndRemoveTask();
            overridePendingTransition(0, 0);
        });
        addToolbarIcon(btnCancel, 2);

        CaptureActionButton btnSaveAs = createToolbarIcon(
                CaptureActionButton.ICON_SAVE_AS, Color.parseColor("#FBBF24"), "命名保存 (N / Shift+S)");
        btnSaveAs.setOnClickListener(v -> promptSaveAsCrop());
        addToolbarIcon(btnSaveAs, 2);

        CaptureActionButton btnSaveCopy = createToolbarIcon(
                CaptureActionButton.ICON_CONFIRM, Color.parseColor("#4ADE80"), "保存并复制 (Ctrl+C)");
        btnSaveCopy.setOnClickListener(v -> saveAndCopyCrop());
        addToolbarIcon(btnSaveCopy, 0);

        actionBarScroll.addView(actionBar, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.gravity = Gravity.TOP | Gravity.START;
        rootLayout.addView(actionBarScroll, barLp);

        setContentView(rootLayout);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAiTargetBtn();
    }

    private void refreshAiTargetBtn() {
        if (btnAiTarget == null) return;
        AiTargetStore.Target cur = AiTargetStore.load(this);
        btnAiTarget.setLabelText(
                AiTargetStore.formatChipLabel(cur),
                "发送到 " + cur.label + " (A · 长按切换大模型)");
    }

    private CaptureActionButton createToolbarIcon(int iconType, int iconColor, String tooltip) {
        return new CaptureActionButton(this, iconType, iconColor, tooltip);
    }

    private void addToolbarIcon(View btn, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(38));
        if (rightMarginDp > 0) lp.rightMargin = dp(rightMarginDp);
        actionBar.addView(btn, lp);
    }

    private void addToolbarDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#475569"));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(dp(1), dp(22));
        divLp.leftMargin = dp(3);
        divLp.rightMargin = dp(5);
        actionBar.addView(divider, divLp);
    }

    private void positionActionBar(RectF selRect) {
        if (actionBarScroll == null || rootLayout == null || selRect == null) return;
        int rootW = rootLayout.getWidth();
        int rootH = rootLayout.getHeight();
        if (rootW <= 0 || rootH <= 0) return;

        int edgeMargin = dp(12);
        int maxBarW = Math.max(1, rootW - edgeMargin * 2);
        actionBarScroll.measure(
                View.MeasureSpec.makeMeasureSpec(maxBarW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(rootH, View.MeasureSpec.AT_MOST));
        int barW = Math.min(maxBarW, actionBarScroll.getMeasuredWidth());
        int barH = actionBarScroll.getMeasuredHeight();
        int gap = dp(10);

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

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) actionBarScroll.getLayoutParams();
        lp.leftMargin = Math.round(targetX);
        lp.topMargin = Math.round(targetY);
        actionBarScroll.setLayoutParams(lp);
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
        if (keyCode == KeyEvent.KEYCODE_P) {
            if (cropView != null && cropView.hasValidSelection()) {
                pinCurrentCrop();
                return true;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_A && event != null && !event.isAltPressed() && !event.isCtrlPressed()) {
            if (cropView != null && cropView.hasValidSelection()) {
                if (event.isShiftPressed()) {
                    AiTargetDialogs.showPickerDialog(
                            this,
                            "🚀 发送截图到 AI（并设为默认）",
                            chosen -> {
                                refreshAiTargetBtn();
                                shareCropToAi(chosen);
                            },
                            null);
                } else {
                    shareCropToAi(AiTargetStore.load(this));
                }
                return true;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_H && event != null
                && !event.isAltPressed() && !event.isCtrlPressed() && !event.isShiftPressed()) {
            if (cropView != null && cropView.hasValidSelection()) {
                shareCropToSystem();
                return true;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_N && event != null && !event.isAltPressed() && !event.isCtrlPressed()) {
            if (cropView != null && cropView.hasValidSelection()) {
                promptSaveAsCrop();
                return true;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_S && event != null && event.isShiftPressed() && !event.isAltPressed()) {
            if (cropView != null && cropView.hasValidSelection()) {
                promptSaveAsCrop();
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

    private void shareCropToAi(final AiTargetStore.Target target) {
        exportCropAndFinish(null, true, false, false, target != null ? target : AiTargetStore.load(this));
    }

    private void shareCropToSystem() {
        exportCropAndFinish(null, true, false, true, null);
    }

    private void pinCurrentCrop() {
        Bitmap cropped = cropView != null ? cropView.cropSelectedBitmap() : null;
        if (cropped == null) {
            Toast.makeText(this, "请先框选题目区域", Toast.LENGTH_SHORT).show();
            return;
        }
        PinOverlayManager.pinBitmap(getApplicationContext(), cropped);
        finishAndRemoveTask();
        overridePendingTransition(0, 0);
    }

    private void promptSaveAsCrop() {
        if (isSaving) return;
        Rect pixelRect = cropView != null ? cropView.getSelectionPixelRect() : null;
        if (pixelRect == null) {
            Toast.makeText(this, "请先框选题目区域", Toast.LENGTH_SHORT).show();
            return;
        }
        String sizeHint = pixelRect.width() + " × " + pixelRect.height();
        SaveNameDialog.show(this, sizeHint, (customName, appendTimestamp, stampHeader) ->
                exportCropAndFinish(customName, appendTimestamp, stampHeader, false, null));
    }

    private void saveAndCopyCrop() {
        exportCropAndFinish(null, true, false, false, null);
    }

    private void exportCropAndFinish(final String customName, final boolean appendTimestamp,
                                     final boolean stampHeader, final boolean shareToSystem,
                                     final AiTargetStore.Target aiTarget) {
        if (isSaving) return;
        Bitmap cropped = cropView != null ? cropView.cropSelectedBitmap() : null;
        if (cropped == null) {
            Toast.makeText(this, "请先框选题目区域", Toast.LENGTH_SHORT).show();
            return;
        }
        isSaving = true;
        final Context appCtx = getApplicationContext();
        AppExecutors.runIo(() -> {
            RedactExporter.SaveResult saved = null;
            Exception error = null;
            try {
                saved = RedactExporter.saveBitmapToGalleryWithOptions(
                        appCtx, cropped, customName, appendTimestamp, stampHeader);
            } catch (Exception e) {
                error = e;
            } finally {
                if (!cropped.isRecycled()) {
                    cropped.recycle();
                }
            }
            final RedactExporter.SaveResult result = saved;
            final Exception finalErr = error;
            runOnUiThread(() -> {
                isSaving = false;
                if (finalErr != null || result == null || result.uri == null) {
                    String msg = finalErr != null ? finalErr.getMessage() : "保存图片失败";
                    Toast.makeText(appCtx, "❌ 保存失败: " + msg, Toast.LENGTH_LONG).show();
                    return;
                }
                if (shareToSystem) {
                    RedactExporter.launchSystemImageShare(CropActivity.this, result.uri);
                } else if (aiTarget != null) {
                    RedactExporter.launchAiImageShare(CropActivity.this, result.uri, aiTarget);
                } else {
                    RedactActivity.copyImageUriToClipboard(appCtx, result.uri);
                    String tip = (customName != null && !customName.trim().isEmpty())
                            ? "✅ 已保存并复制：" + result.displayName
                            : "✅ 已保存到相册并复制图片到剪贴板";
                    Toast.makeText(appCtx, tip, Toast.LENGTH_SHORT).show();
                }
                if (!isFinishing() && !isDestroyed()) {
                    finishAndRemoveTask();
                    overridePendingTransition(0, 0);
                }
            });
        });
    }

    private void recordPointer(MotionEvent ev) {
        if (ev == null || ev.getPointerCount() <= 0) return;
        int toolType = ev.getToolType(0);
        int src = ev.getSource();
        boolean isMouseOrStylus = (toolType == MotionEvent.TOOL_TYPE_MOUSE)
                || (toolType == MotionEvent.TOOL_TYPE_STYLUS)
                || ((src & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE)
                || ((src & InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD);
        if (isMouseOrStylus) {
            lastPointerRawX = ev.getRawX();
            lastPointerRawY = ev.getRawY();
            lastPointerHoverCapable = true;
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        recordPointer(ev);
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        recordPointer(ev);
        return super.dispatchGenericMotionEvent(ev);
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
        if (launchingLongShot) return;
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
        launchingLongShot = true;
        boolean started = LongScreenshotManager.start(
                this, initialCrop, pixelRect, fullScreenBmp.getWidth(), fullScreenBmp.getHeight(),
                lastPointerHoverCapable, lastPointerRawX, lastPointerRawY,
                () -> {
                    if (!isFinishing() && !isDestroyed()) {
                        finishAndRemoveTask();
                        overridePendingTransition(0, 0);
                    }
                });
        if (!started) {
            launchingLongShot = false;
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
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, outFile.getAbsolutePath());
                intent.putExtra(MainActivity.EXTRA_DIRECT_OCR, true);
                startActivity(intent);
            } else {
                Intent intent = new Intent(this, RedactActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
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
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (cropView != null) {
            cropView.post(() -> {
                if (cropView != null && cropView.hasValidSelection()
                        && actionBarScroll != null && actionBarScroll.getVisibility() == View.VISIBLE) {
                    positionActionBar(cropView.getSelectionViewRect());
                }
            });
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

        RectF getSelectionViewRect() {
            return new RectF(selRect);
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
            RectF prevBmpRect = new RectF(bmpRect);
            computeBmpRect(w, h);
            if (hasSel && !prevBmpRect.isEmpty() && !bmpRect.isEmpty()) {
                float nl = (selRect.left - prevBmpRect.left) / prevBmpRect.width();
                float nt = (selRect.top - prevBmpRect.top) / prevBmpRect.height();
                float nr = (selRect.right - prevBmpRect.left) / prevBmpRect.width();
                float nb = (selRect.bottom - prevBmpRect.top) / prevBmpRect.height();
                selRect.set(
                        bmpRect.left + nl * bmpRect.width(),
                        bmpRect.top + nt * bmpRect.height(),
                        bmpRect.left + nr * bmpRect.width(),
                        bmpRect.top + nb * bmpRect.height());
            }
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
}

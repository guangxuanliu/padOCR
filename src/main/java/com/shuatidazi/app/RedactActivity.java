package com.shuatidazi.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class RedactActivity extends Activity {
    private static final int TOOL_NONE = -1;
    private static final int TOOL_RECT = 0;
    private static final int TOOL_BRUSH = 1;
    private static final int TOOL_TEXT = 2;
    private static final int TOOL_STAMP = 3;

    // 涂鸦颜色（默认白色）
    private static final int[] BRUSH_COLORS = {
            Color.WHITE,
            Color.parseColor("#111827"),
            Color.parseColor("#EF4444"),
            Color.parseColor("#2563EB"),
            Color.parseColor("#16A34A"),
            Color.parseColor("#FACC15")
    };
    private static final String[] BRUSH_SIZE_LABELS = {"细", "中", "粗", "特粗"};

    // 文字颜色（默认红色，醒目易读）
    private static final int[] TEXT_COLORS = {
            Color.parseColor("#EF4444"),
            Color.parseColor("#111827"),
            Color.parseColor("#2563EB"),
            Color.parseColor("#16A34A"),
            Color.parseColor("#F59E0B"),
            Color.WHITE
    };
    private static final String[] TEXT_SIZE_LABELS = {"小", "中", "大", "特大"};

    private RedactCanvasView canvasView;
    private Button btnRect, btnBrush, btnText, btnStamp;
    private View brushSubBar, textSubBar, stampSubBar;
    private final Button[] brushSizeBtns = new Button[BRUSH_SIZE_LABELS.length];
    private final View[] brushColorBtns = new View[BRUSH_COLORS.length];
    private final Button[] textSizeBtns = new Button[TEXT_SIZE_LABELS.length];
    private final View[] textColorBtns = new View[TEXT_COLORS.length];
    private final Button[] stampLetterBtns = new Button[4];
    private final Button[] stampSizeBtns = new Button[3];
    private Button btnPanMode, btnZoomReset;
    private TextView tvHint;
    private AlertDialog exportDialog;
    private volatile boolean isExporting = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);

        String localPath = getIntent().getStringExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH);
        Uri imageUri = getIntent().getData();
        if (imageUri == null) {
            imageUri = getIntent().getParcelableExtra(Intent.EXTRA_STREAM);
        }
        if ((localPath == null || localPath.isEmpty()) && imageUri == null) {
            Toast.makeText(this, "未获取到图片", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        Bitmap bmp = loadBitmapSafely(imageUri, localPath);
        MainActivity.deleteTempCropFileIfOwned(this, localPath);
        if (bmp == null) {
            Toast.makeText(this, "无法读取截屏图片", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        buildUi(bmp);
    }

    @Override
    protected void onDestroy() {
        if (exportDialog != null && exportDialog.isShowing()) {
            try {
                exportDialog.dismiss();
            } catch (Exception ignored) {
            }
        }
        exportDialog = null;
        if (canvasView != null) {
            canvasView.release();
        }
        super.onDestroy();
    }

    private Bitmap loadBitmapSafely(Uri uri, String localPath) {
        try {
            Bitmap raw;
            if (localPath != null && !localPath.isEmpty()) {
                raw = BitmapFactory.decodeFile(localPath);
            } else {
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    raw = BitmapFactory.decodeStream(is);
                }
            }
            if (raw == null) return null;
            int w = raw.getWidth();
            int h = raw.getHeight();
            int maxW = 2400;
            int maxH = 16000;
            long maxPixels = 24_000_000L;
            float ratio = 1f;
            if (w > maxW) ratio = Math.min(ratio, (float) maxW / w);
            if (h > maxH) ratio = Math.min(ratio, (float) maxH / h);
            long pixels = (long) w * h;
            if (pixels > maxPixels) {
                ratio = Math.min(ratio, (float) Math.sqrt((double) maxPixels / pixels));
            }
            if (ratio < 0.999f) {
                Bitmap scaled = Bitmap.createScaledBitmap(
                        raw, Math.max(1, Math.round(w * ratio)), Math.max(1, Math.round(h * ratio)), true);
                if (scaled != raw) raw.recycle();
                return scaled;
            }
            return raw;
        } catch (Exception e) {
            return null;
        }
    }

    private void buildUi(Bitmap bmp) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F172A"));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#1E293B"));
        topBar.setPadding(dp(6), dp(8), dp(6), dp(8));

        btnRect = makeTopBtn("⬜遮框", "#334155", "#E2E8F0");
        btnBrush = makeTopBtn("🖌️涂鸦", "#334155", "#E2E8F0");
        btnText = makeTopBtn("📝文字", "#334155", "#E2E8F0");
        btnStamp = makeTopBtn("🔤印章", "#334155", "#E2E8F0");
        Button btnUndo = makeTopBtn("↩撤销", "#334155", "#E2E8F0");
        Button btnReset = makeTopBtn("重置", "#334155", "#E2E8F0");

        addWeighted(topBar, btnRect, 1f, 4);
        addWeighted(topBar, btnBrush, 1f, 4);
        addWeighted(topBar, btnText, 1f, 4);
        addWeighted(topBar, btnStamp, 1f, 4);
        addWeighted(topBar, btnUndo, 0.9f, 4);
        addWeighted(topBar, btnReset, 0.72f, 0);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1. 涂鸦子工具栏（粗细 + 颜色）
        brushSubBar = buildBrushSubBar();
        brushSubBar.setVisibility(View.GONE);
        root.addView(brushSubBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. 文字子工具栏（大小 + 颜色）
        textSubBar = buildTextSubBar();
        textSubBar.setVisibility(View.GONE);
        root.addView(textSubBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 3. 印章子工具栏（字母 + 大小）
        stampSubBar = buildStampSubBar();
        stampSubBar.setVisibility(View.GONE);
        root.addView(stampSubBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvHint = new TextView(this);
        tvHint.setText("当前：预览/移动模式（可拖拽平移、滚轮或双指缩放；点击上方工具开始编辑，再点取消）");
        tvHint.setTextColor(Color.parseColor("#CBD5E1"));
        tvHint.setTextSize(12);
        tvHint.setGravity(Gravity.CENTER);
        tvHint.setPadding(dp(10), dp(5), dp(10), dp(5));
        root.addView(tvHint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout canvasWrap = new FrameLayout(this);
        canvasView = new RedactCanvasView(this, bmp,
                () -> runOnUiThread(this::refreshStampSubBar),
                new TextInteractionListener() {
                    @Override
                    public void onRequestNewText(float bmpX, float bmpY) {
                        showTextInputDialog(null, bmpX, bmpY);
                    }

                    @Override
                    public void onRequestEditText(MaskAction existing) {
                        showTextInputDialog(existing, existing.textX, existing.textY);
                    }

                    @Override
                    public void onSelectedTextChanged(MaskAction selected) {
                        if (selected != null) {
                            refreshTextSubBarFor(selected.textSizeLevel, selected.fillColor);
                        } else {
                            refreshTextSubBar();
                        }
                    }
                },
                zoomPercent -> runOnUiThread(() -> {
                    if (btnZoomReset != null) {
                        btnZoomReset.setText(zoomPercent + "%");
                    }
                }));
        canvasWrap.addView(canvasView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 右下角悬浮缩放 / 平移预览条（便于放大预览长截图细节）
        LinearLayout zoomBar = new LinearLayout(this);
        zoomBar.setOrientation(LinearLayout.HORIZONTAL);
        zoomBar.setGravity(Gravity.CENTER_VERTICAL);
        zoomBar.setPadding(dp(6), dp(5), dp(6), dp(5));
        GradientDrawable zoomBg = new GradientDrawable();
        zoomBg.setColor(Color.parseColor("#CC0F172A"));
        zoomBg.setCornerRadius(dp(12));
        zoomBg.setStroke(dp(1), Color.parseColor("#475569"));
        zoomBar.setBackground(zoomBg);

        btnPanMode = makeTopBtn("✋移动", "#2563EB", "#FFFFFF");
        btnPanMode.setPadding(dp(8), 0, dp(8), 0);
        btnPanMode.setOnClickListener(v -> selectTool(TOOL_NONE));
        LinearLayout.LayoutParams zLp1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        zLp1.rightMargin = dp(5);
        zoomBar.addView(btnPanMode, zLp1);

        Button btnZoomOut = makeTopBtn("−", "#334155", "#FFFFFF");
        btnZoomOut.setTextSize(15f);
        btnZoomOut.setOnClickListener(v -> canvasView.zoomByCenter(0.75f));
        LinearLayout.LayoutParams zLp2 = new LinearLayout.LayoutParams(dp(32), dp(30));
        zLp2.rightMargin = dp(4);
        zoomBar.addView(btnZoomOut, zLp2);

        btnZoomReset = makeTopBtn("100%", "#1E293B", "#E2E8F0");
        btnZoomReset.setPadding(dp(8), 0, dp(8), 0);
        btnZoomReset.setOnClickListener(v -> canvasView.toggleFitWidthOrReset());
        LinearLayout.LayoutParams zLp3 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        zLp3.rightMargin = dp(4);
        zoomBar.addView(btnZoomReset, zLp3);

        Button btnZoomIn = makeTopBtn("+", "#334155", "#FFFFFF");
        btnZoomIn.setTextSize(15f);
        btnZoomIn.setOnClickListener(v -> canvasView.zoomByCenter(1.35f));
        zoomBar.addView(btnZoomIn, new LinearLayout.LayoutParams(dp(32), dp(30)));

        FrameLayout.LayoutParams zBarLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        zBarLp.gravity = Gravity.BOTTOM | Gravity.END;
        zBarLp.rightMargin = dp(10);
        zBarLp.bottomMargin = dp(10);
        canvasWrap.addView(zoomBar, zBarLp);

        root.addView(canvasWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setBackgroundColor(Color.parseColor("#1E293B"));
        bottomBar.setPadding(dp(10), dp(8), dp(10), dp(10));

        Button btnSaveCopy = MainActivity.createActionButton(this, "💾 保存+复制图", "#334155", "#FFFFFF");
        btnSaveCopy.setTextSize(13);
        btnSaveCopy.setSingleLine(true);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(44), 1.1f);
        b1.rightMargin = dp(8);
        bottomBar.addView(btnSaveCopy, b1);

        Button btnAiStudio = MainActivity.createActionButton(this, "🌐 复制并去AI Studio", "#0F766E", "#FFFFFF");
        btnAiStudio.setTextSize(13);
        btnAiStudio.setSingleLine(true);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(44), 1.3f);
        b2.rightMargin = dp(8);
        bottomBar.addView(btnAiStudio, b2);

        Button btnShare = MainActivity.createActionButton(this, "🚀 分享App", "#2563EB", "#FFFFFF");
        btnShare.setTextSize(13);
        btnShare.setSingleLine(true);
        LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(0, dp(44), 0.92f);
        bottomBar.addView(btnShare, b3);

        root.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);

        refreshBrushSubBar();
        refreshTextSubBar();
        refreshStampSubBar();
        selectTool(TOOL_NONE);

        btnRect.setOnClickListener(v -> toggleTool(TOOL_RECT));
        btnBrush.setOnClickListener(v -> toggleTool(TOOL_BRUSH));
        btnText.setOnClickListener(v -> toggleTool(TOOL_TEXT));
        btnStamp.setOnClickListener(v -> toggleTool(TOOL_STAMP));

        btnUndo.setOnClickListener(v -> canvasView.undo());
        btnReset.setOnClickListener(v -> {
            canvasView.resetAll();
            refreshStampSubBar();
            refreshTextSubBar();
        });

        btnSaveCopy.setOnClickListener(v -> exportImage(false, false));
        btnAiStudio.setOnClickListener(v -> exportImage(false, true));
        btnShare.setOnClickListener(v -> exportImage(true, false));
    }

    private View buildBrushSubBar() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setBackgroundColor(Color.parseColor("#172554"));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(6));

        TextView tvW = new TextView(this);
        tvW.setText("粗细: ");
        tvW.setTextColor(Color.parseColor("#BFDBFE"));
        tvW.setTextSize(12);
        row.addView(tvW);

        for (int i = 0; i < BRUSH_SIZE_LABELS.length; i++) {
            final int level = i;
            Button b = makeTopBtn(BRUSH_SIZE_LABELS[i], "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(28));
            lp.rightMargin = dp(4);
            b.setOnClickListener(v -> {
                canvasView.setBrushSizeLevel(level);
                refreshBrushSubBar();
            });
            brushSizeBtns[i] = b;
            row.addView(b, lp);
        }

        TextView tvC = new TextView(this);
        tvC.setText("  颜色: ");
        tvC.setTextColor(Color.parseColor("#BFDBFE"));
        tvC.setTextSize(12);
        row.addView(tvC);

        for (int i = 0; i < BRUSH_COLORS.length; i++) {
            final int color = BRUSH_COLORS[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(26), dp(26));
            lp.rightMargin = dp(7);
            swatch.setOnClickListener(v -> {
                canvasView.setBrushColor(color);
                refreshBrushSubBar();
            });
            brushColorBtns[i] = swatch;
            row.addView(swatch, lp);
        }

        hsv.addView(row);
        return hsv;
    }

    private View buildTextSubBar() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setBackgroundColor(Color.parseColor("#172554"));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(6));

        TextView tvS = new TextView(this);
        tvS.setText("字号: ");
        tvS.setTextColor(Color.parseColor("#BFDBFE"));
        tvS.setTextSize(12);
        row.addView(tvS);

        for (int i = 0; i < TEXT_SIZE_LABELS.length; i++) {
            final int level = i;
            Button b = makeTopBtn(TEXT_SIZE_LABELS[i], "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(28));
            lp.rightMargin = dp(4);
            b.setOnClickListener(v -> {
                canvasView.setTextSizeLevel(level);
                refreshTextSubBar();
            });
            textSizeBtns[i] = b;
            row.addView(b, lp);
        }

        TextView tvC = new TextView(this);
        tvC.setText("  颜色: ");
        tvC.setTextColor(Color.parseColor("#BFDBFE"));
        tvC.setTextSize(12);
        row.addView(tvC);

        for (int i = 0; i < TEXT_COLORS.length; i++) {
            final int color = TEXT_COLORS[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(26), dp(26));
            lp.rightMargin = dp(7);
            swatch.setOnClickListener(v -> {
                canvasView.setTextColor(color);
                refreshTextSubBar();
            });
            textColorBtns[i] = swatch;
            row.addView(swatch, lp);
        }

        hsv.addView(row);
        return hsv;
    }

    private View buildStampSubBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#172554"));
        bar.setPadding(dp(10), dp(6), dp(10), dp(6));

        TextView tvStampLabel = new TextView(this);
        tvStampLabel.setText("盖章(自动递进): ");
        tvStampLabel.setTextColor(Color.parseColor("#BFDBFE"));
        tvStampLabel.setTextSize(12);
        bar.addView(tvStampLabel);

        final String[] letters = {"A", "B", "C", "D"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Button lb = makeTopBtn(letters[i], i == 0 ? "#2563EB" : "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(30));
            lp.rightMargin = dp(5);
            lb.setOnClickListener(v -> {
                canvasView.setStampIndex(idx);
                refreshStampSubBar();
            });
            stampLetterBtns[i] = lb;
            bar.addView(lb, lp);
        }

        TextView tvSizeLabel = new TextView(this);
        tvSizeLabel.setText("  大小:");
        tvSizeLabel.setTextColor(Color.parseColor("#BFDBFE"));
        tvSizeLabel.setTextSize(12);
        bar.addView(tvSizeLabel);

        final String[] sizes = {"小", "中", "大"};
        for (int i = 0; i < 3; i++) {
            final int sIdx = i;
            Button sb = makeTopBtn(sizes[i], i == 1 ? "#0EA5E9" : "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(30));
            lp.leftMargin = dp(4);
            sb.setOnClickListener(v -> {
                canvasView.setStampSizeLevel(sIdx);
                refreshStampSubBar();
            });
            stampSizeBtns[i] = sb;
            bar.addView(sb, lp);
        }
        return bar;
    }

    private void showTextInputDialog(final MaskAction editingAction, final float bmpX, final float bmpY) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(2);
        input.setMaxLines(6);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setHint("输入要添加到图片上的文字...");
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (editingAction != null && editingAction.textContent != null) {
            input.setText(editingAction.textContent);
            input.setSelection(editingAction.textContent.length());
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(editingAction == null ? "添加文字" : "编辑文字")
                .setView(input)
                .setPositiveButton("确定", (d, which) -> {
                    String content = input.getText().toString().trim();
                    if (editingAction == null) {
                        if (!content.isEmpty()) {
                            canvasView.addTextAction(bmpX, bmpY, content);
                        }
                    } else {
                        if (content.isEmpty()) {
                            canvasView.removeAction(editingAction);
                        } else {
                            canvasView.updateTextAction(editingAction, content);
                        }
                    }
                })
                .setNegativeButton("取消", null);

        if (editingAction != null) {
            builder.setNeutralButton("删除", (d, which) -> canvasView.removeAction(editingAction));
        }

        AlertDialog dialog = builder.create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dialog.show();
        input.requestFocus();
    }

    private void toggleTool(int tool) {
        if (canvasView.getTool() == tool) {
            selectTool(TOOL_NONE);
        } else {
            selectTool(tool);
        }
    }

    private void selectTool(int tool) {
        canvasView.setTool(tool);
        canvasView.setPanMode(tool == TOOL_NONE);
        setBtnStyle(btnRect, tool == TOOL_RECT ? "#3B82F6" : "#334155", tool == TOOL_RECT ? "#FFFFFF" : "#E2E8F0");
        setBtnStyle(btnBrush, tool == TOOL_BRUSH ? "#3B82F6" : "#334155", tool == TOOL_BRUSH ? "#FFFFFF" : "#E2E8F0");
        setBtnStyle(btnText, tool == TOOL_TEXT ? "#3B82F6" : "#334155", tool == TOOL_TEXT ? "#FFFFFF" : "#E2E8F0");
        setBtnStyle(btnStamp, tool == TOOL_STAMP ? "#3B82F6" : "#334155", tool == TOOL_STAMP ? "#FFFFFF" : "#E2E8F0");
        refreshPanModeBtn();

        brushSubBar.setVisibility(tool == TOOL_BRUSH ? View.VISIBLE : View.GONE);
        textSubBar.setVisibility(tool == TOOL_TEXT ? View.VISIBLE : View.GONE);
        stampSubBar.setVisibility(tool == TOOL_STAMP ? View.VISIBLE : View.GONE);

        if (tool == TOOL_NONE) {
            tvHint.setText("当前：预览/移动模式（可拖拽平移、滚轮或双指缩放；点击上方工具开始编辑，再点取消）");
        } else if (tool == TOOL_RECT) {
            tvHint.setText("当前：自适应遮框（再次点击「⬜遮框」切回移动缩放）");
        } else if (tool == TOOL_BRUSH) {
            refreshBrushSubBar();
            tvHint.setText("当前：涂鸦画笔（默认白色最粗，再次点击「🖌️涂鸦」切回移动缩放）");
        } else if (tool == TOOL_TEXT) {
            refreshTextSubBar();
            tvHint.setText("当前：文本框（点击输入文字，拖动移动位置；再次点击「📝文字」切回移动缩放）");
        } else {
            refreshStampSubBar();
            tvHint.setText("当前：中性印章（点一下盖上 A/B/C/D 圆章，再次点击「🔤印章」切回移动缩放）");
        }
    }

    private void refreshPanModeBtn() {
        if (btnPanMode == null || canvasView == null) return;
        boolean pan = canvasView.isPanMode();
        setBtnStyle(btnPanMode, pan ? "#2563EB" : "#334155", pan ? "#FFFFFF" : "#E2E8F0");
    }

    private void refreshBrushSubBar() {
        if (canvasView == null) return;
        int curSize = canvasView.getBrushSizeLevel();
        for (int i = 0; i < brushSizeBtns.length; i++) {
            setBtnStyle(brushSizeBtns[i], i == curSize ? "#0EA5E9" : "#334155", "#FFFFFF");
        }
        int curColor = canvasView.getBrushColor();
        for (int i = 0; i < brushColorBtns.length; i++) {
            setSwatchStyle(brushColorBtns[i], BRUSH_COLORS[i], BRUSH_COLORS[i] == curColor);
        }
    }

    private void refreshTextSubBar() {
        if (canvasView == null) return;
        refreshTextSubBarFor(canvasView.getTextSizeLevel(), canvasView.getTextColor());
    }

    private void refreshTextSubBarFor(int sizeLevel, int color) {
        for (int i = 0; i < textSizeBtns.length; i++) {
            setBtnStyle(textSizeBtns[i], i == sizeLevel ? "#0EA5E9" : "#334155", "#FFFFFF");
        }
        for (int i = 0; i < textColorBtns.length; i++) {
            setSwatchStyle(textColorBtns[i], TEXT_COLORS[i], TEXT_COLORS[i] == color);
        }
    }

    private void refreshStampSubBar() {
        if (canvasView == null) return;
        int curIdx = canvasView.getStampIndex();
        for (int i = 0; i < 4; i++) {
            setBtnStyle(stampLetterBtns[i], i == curIdx ? "#2563EB" : "#334155", "#FFFFFF");
        }
        int curSize = canvasView.getStampSizeLevel();
        for (int i = 0; i < 3; i++) {
            setBtnStyle(stampSizeBtns[i], i == curSize ? "#0EA5E9" : "#334155", "#FFFFFF");
        }
    }

    private void setSwatchStyle(View swatch, int fillColor, boolean selected) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fillColor);
        if (selected) {
            d.setStroke(dp(3), Color.parseColor("#38BDF8"));
        } else {
            d.setStroke(dp(1), Color.parseColor("#64748B"));
        }
        swatch.setBackground(d);
    }

    private Button makeTopBtn(String text, String bgHex, String textHex) {
        Button b = MainActivity.createActionButton(this, text, bgHex, textHex);
        b.setTextSize(12f);
        b.setSingleLine(true);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(2), 0, dp(2), 0);
        return b;
    }

    private void setBtnStyle(Button btn, String bgHex, String textHex) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(8));
        btn.setBackground(bg);
        btn.setTextColor(Color.parseColor(textHex));
    }

    private void addWeighted(LinearLayout parent, View child, float weight, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), weight);
        if (rightMarginDp > 0) lp.rightMargin = dp(rightMarginDp);
        parent.addView(child, lp);
    }

    private void exportImage(final boolean shareToApps, final boolean openAiStudio) {
        if (isExporting) return;
        isExporting = true;

        exportDialog = new AlertDialog.Builder(this)
                .setMessage("⏳ 正在处理并保存图片...")
                .setCancelable(false)
                .create();
        exportDialog.show();

        new Thread(() -> {
            Bitmap finalBmp = null;
            Uri savedUri = null;
            Exception error = null;
            try {
                finalBmp = canvasView.renderFinalBitmapSafe();
                if (finalBmp == null) {
                    throw new Exception("画布已释放");
                }
                savedUri = saveBitmapToGallery(finalBmp);
            } catch (Exception e) {
                error = e;
            } finally {
                if (finalBmp != null && !finalBmp.isRecycled()) {
                    finalBmp.recycle();
                }
            }

            final Uri resultUri = savedUri;
            final Exception finalErr = error;
            runOnUiThread(() -> {
                isExporting = false;
                if (exportDialog != null && exportDialog.isShowing()) {
                    try {
                        exportDialog.dismiss();
                    } catch (Exception ignored) {
                    }
                }
                if (isFinishing() || isDestroyed()) return;

                if (finalErr != null) {
                    Toast.makeText(RedactActivity.this, "❌ 导出失败: " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
                    return;
                }
                if (resultUri == null) {
                    Toast.makeText(RedactActivity.this, "❌ 保存图片失败", Toast.LENGTH_LONG).show();
                    return;
                }

                if (shareToApps) {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("image/png");
                    share.putExtra(Intent.EXTRA_STREAM, resultUri);
                    share.setClipData(ClipData.newUri(getContentResolver(), "ShuatiBuddy", resultUri));
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Toast.makeText(RedactActivity.this, "✅ 已保存图片", Toast.LENGTH_SHORT).show();
                    startActivity(Intent.createChooser(share, "分享处理后图片到 Gemini / DeepSeek"));
                    finish();
                } else {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newUri(getContentResolver(), "ShuatiBuddy", resultUri));
                    }
                    if (openAiStudio) {
                        Toast.makeText(RedactActivity.this, "✅ 图片已复制，去 AI Studio 粘贴即可！", Toast.LENGTH_LONG).show();
                        Intent webIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(MainActivity.AI_STUDIO_URL));
                        startActivity(webIntent);
                    } else {
                        Toast.makeText(RedactActivity.this, "✅ 已保存到相册并复制图片到剪贴板", Toast.LENGTH_LONG).show();
                    }
                    finish();
                }
            });
        }).start();
    }

    private Uri saveBitmapToGallery(Bitmap bitmap) throws Exception {
        ContentResolver resolver = getContentResolver();
        String fileName = "ShuatiBuddy_" + System.currentTimeMillis() + ".png";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ShuatiBuddy");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }

        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return null;

        try (OutputStream os = resolver.openOutputStream(uri)) {
            if (os == null) throw new Exception("无法打开输出流");
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, os);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
        }
        return uri;
    }

    private int dp(int v) {
        return MainActivity.dp(this, v);
    }

    private interface TextInteractionListener {
        void onRequestNewText(float bmpX, float bmpY);
        void onRequestEditText(MaskAction existing);
        void onSelectedTextChanged(MaskAction selected);
    }

    private interface ZoomChangeListener {
        void onZoomChanged(int zoomPercent);
    }

    private static class MaskAction {
        static final int TYPE_RECT = 0;
        static final int TYPE_BRUSH = 1;
        static final int TYPE_STAMP = 2;
        static final int TYPE_TEXT = 3;

        final int type;
        final RectF rect;
        final Path path;
        final float strokeWidth;
        final float cx, cy, radius;
        final String label;

        int fillColor;
        float textX, textY;
        float textSizePx;
        int textSizeLevel;
        String textContent;

        MaskAction(RectF rect, int fillColor) {
            this.type = TYPE_RECT;
            this.rect = rect;
            this.path = null;
            this.strokeWidth = 0f;
            this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
            this.fillColor = fillColor;
        }

        MaskAction(Path path, float strokeWidth, int fillColor) {
            this.type = TYPE_BRUSH;
            this.rect = null;
            this.path = path;
            this.strokeWidth = strokeWidth;
            this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
            this.fillColor = fillColor;
        }

        MaskAction(float cx, float cy, float radius, String label, int fillColor) {
            this.type = TYPE_STAMP;
            this.rect = null;
            this.path = null;
            this.strokeWidth = 0f;
            this.cx = cx; this.cy = cy; this.radius = radius; this.label = label;
            this.fillColor = fillColor;
        }

        static MaskAction createText(float x, float y, String text, float textSizePx, int sizeLevel, int color) {
            MaskAction a = new MaskAction(TYPE_TEXT);
            a.textX = x;
            a.textY = y;
            a.textContent = text;
            a.textSizePx = textSizePx;
            a.textSizeLevel = sizeLevel;
            a.fillColor = color;
            return a;
        }

        private MaskAction(int type) {
            this.type = type;
            this.rect = null;
            this.path = null;
            this.strokeWidth = 0f;
            this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
        }
    }

    private static class RedactCanvasView extends View {
        private static final String[] LETTERS = {"A", "B", "C", "D"};

        private final Object bmpLock = new Object();
        private volatile boolean released = false;
        private int activeReaders = 0;

        private Bitmap originalBmp;
        private final Runnable onStampAdvanced;
        private final TextInteractionListener textListener;
        private final ZoomChangeListener zoomListener;

        private int currentTool = TOOL_NONE;
        private boolean panMode = true;
        private int stampIndex = 0;
        private int stampSizeLevel = 1;

        // 缩放与平移状态
        private float baseScale = 1f;
        private float zoomFactor = 1f;
        private float panX = 0f;
        private float panY = 0f;
        private final ScaleGestureDetector scaleDetector;
        private boolean multiTouchPanning = false;
        private boolean singlePanning = false;
        private float lastPanX = 0f;
        private float lastPanY = 0f;

        // 涂鸦默认：白色 + 最粗（index 3）
        private int brushColor = Color.WHITE;
        private int brushSizeLevel = 3;

        // 文字默认：红色 + 中号（index 1）
        private int textColor = TEXT_COLORS[0];
        private int textSizeLevel = 1;
        private MaskAction selectedTextAction = null;
        private MaskAction draggingTextAction = null;
        private boolean textTouchMoved = false;
        private boolean textWasAlreadySelected = false;
        private float textDragOffsetX = 0f;
        private float textDragOffsetY = 0f;

        private final List<MaskAction> masks = new ArrayList<>();
        private final RectF imageRect = new RectF();
        private float scale = 1f;

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint brushPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint previewFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint previewBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stampBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stampTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint userTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textSelBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private float downBmpX, downBmpY;
        private float downViewX, downViewY;
        private RectF activeRect;
        private Path activePath;
        private int activeBrushColor = Color.WHITE;
        private float activeBrushWidth = 36f;

        RedactCanvasView(Context context, Bitmap bitmap, Runnable onStampAdvanced,
                         TextInteractionListener textListener, ZoomChangeListener zoomListener) {
            super(context);
            this.originalBmp = bitmap;
            this.onStampAdvanced = onStampAdvanced;
            this.textListener = textListener;
            this.zoomListener = zoomListener;

            this.scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector detector) {
                    applyZoomAt(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                    return true;
                }
            });

            fillPaint.setColor(Color.WHITE);
            fillPaint.setStyle(Paint.Style.FILL);

            brushPaint.setColor(Color.WHITE);
            brushPaint.setStyle(Paint.Style.STROKE);
            brushPaint.setStrokeCap(Paint.Cap.ROUND);
            brushPaint.setStrokeJoin(Paint.Join.ROUND);

            previewFillPaint.setColor(Color.parseColor("#B3FFFFFF"));
            previewFillPaint.setStyle(Paint.Style.FILL);

            previewBorderPaint.setColor(Color.parseColor("#2563EB"));
            previewBorderPaint.setStyle(Paint.Style.STROKE);
            previewBorderPaint.setStrokeWidth(4f);
            previewBorderPaint.setPathEffect(new DashPathEffect(new float[]{12f, 8f}, 0f));

            stampBorderPaint.setStyle(Paint.Style.STROKE);

            stampTextPaint.setTextAlign(Paint.Align.CENTER);
            stampTextPaint.setTypeface(Typeface.DEFAULT_BOLD);

            userTextPaint.setTextAlign(Paint.Align.LEFT);
            userTextPaint.setTypeface(Typeface.DEFAULT_BOLD);

            textSelBorderPaint.setColor(Color.parseColor("#38BDF8"));
            textSelBorderPaint.setStyle(Paint.Style.STROKE);
            textSelBorderPaint.setPathEffect(new DashPathEffect(new float[]{10f, 6f}, 0f));
        }

        int getTool() { return currentTool; }

        void setTool(int tool) {
            this.currentTool = tool;
            if (tool != TOOL_TEXT && selectedTextAction != null) {
                selectedTextAction = null;
                invalidate();
            }
        }

        boolean isPanMode() { return panMode; }
        void setPanMode(boolean panMode) { this.panMode = panMode; }

        private float getMaxZoom() {
            if (originalBmp == null || originalBmp.isRecycled()) return 8f;
            float aspect = (float) originalBmp.getHeight() / Math.max(1f, originalBmp.getWidth());
            return Math.max(8f, Math.min(18f, aspect * 2.5f));
        }

        void zoomByCenter(float factor) {
            applyZoomAt(factor, getWidth() * 0.5f, getHeight() * 0.5f);
        }

        void toggleFitWidthOrReset() {
            if (originalBmp == null || originalBmp.isRecycled() || getWidth() <= 0 || getHeight() <= 0) return;
            if (zoomFactor > 1.05f) {
                zoomFactor = 1f;
                panX = 0f;
                panY = 0f;
                computeImageRect(getWidth(), getHeight());
                notifyZoom();
                invalidate();
            } else {
                int pad = MainActivity.dp(getContext(), 8);
                float availW = Math.max(1f, getWidth() - pad * 2);
                float fitWidthScale = availW / originalBmp.getWidth();
                float targetZoom = (baseScale > 0f) ? (fitWidthScale / baseScale) : 2f;
                if (targetZoom < 1.25f) targetZoom = 2f;
                zoomFactor = Math.max(1f, Math.min(getMaxZoom(), targetZoom));
                // 适宽放大时自动定位到图片顶部，方便从头预览长截图
                float drawH = originalBmp.getHeight() * baseScale * zoomFactor;
                panX = 0f;
                panY = Math.max(0f, (drawH - (getHeight() - pad * 2)) * 0.5f);
                computeImageRect(getWidth(), getHeight());
                notifyZoom();
                invalidate();
            }
        }

        private void applyZoomAt(float factor, float focusX, float focusY) {
            if (originalBmp == null || originalBmp.isRecycled() || getWidth() <= 0 || getHeight() <= 0) return;
            if (imageRect.isEmpty()) computeImageRect(getWidth(), getHeight());
            float oldScale = scale;
            float newZoom = Math.max(1f, Math.min(getMaxZoom(), zoomFactor * factor));
            if (Math.abs(newZoom - zoomFactor) < 0.001f) return;

            // 保持缩放焦点对应的图片坐标不动
            float bmpFocusX = (focusX - imageRect.left) / Math.max(0.0001f, oldScale);
            float bmpFocusY = (focusY - imageRect.top) / Math.max(0.0001f, oldScale);

            zoomFactor = newZoom;
            float newScale = baseScale * zoomFactor;
            float drawW = originalBmp.getWidth() * newScale;
            float drawH = originalBmp.getHeight() * newScale;
            float newLeft = focusX - bmpFocusX * newScale;
            float newTop = focusY - bmpFocusY * newScale;

            float centeredLeft = (getWidth() - drawW) * 0.5f;
            float centeredTop = (getHeight() - drawH) * 0.5f;
            panX = newLeft - centeredLeft;
            panY = newTop - centeredTop;

            computeImageRect(getWidth(), getHeight());
            notifyZoom();
            invalidate();
        }

        private void notifyZoom() {
            if (zoomListener != null) {
                zoomListener.onZoomChanged(Math.round(zoomFactor * 100f));
            }
        }

        int getBrushSizeLevel() { return brushSizeLevel; }
        void setBrushSizeLevel(int level) { this.brushSizeLevel = Math.max(0, Math.min(3, level)); }

        int getBrushColor() { return brushColor; }
        void setBrushColor(int color) { this.brushColor = color; }

        int getTextSizeLevel() { return textSizeLevel; }
        void setTextSizeLevel(int level) {
            this.textSizeLevel = Math.max(0, Math.min(3, level));
            if (selectedTextAction != null) {
                selectedTextAction.textSizeLevel = this.textSizeLevel;
                selectedTextAction.textSizePx = computeTextSizePx(this.textSizeLevel);
                invalidate();
            }
        }

        int getTextColor() { return textColor; }
        void setTextColor(int color) {
            this.textColor = color;
            if (selectedTextAction != null) {
                selectedTextAction.fillColor = color;
                invalidate();
            }
        }

        int getStampIndex() { return stampIndex; }
        void setStampIndex(int idx) { this.stampIndex = idx % 4; }

        int getStampSizeLevel() { return stampSizeLevel; }
        void setStampSizeLevel(int level) { this.stampSizeLevel = level; }

        void addTextAction(float bmpX, float bmpY, String content) {
            if (originalBmp == null || originalBmp.isRecycled()) return;
            float sizePx = computeTextSizePx(textSizeLevel);
            MaskAction action = MaskAction.createText(bmpX, bmpY, content, sizePx, textSizeLevel, textColor);
            // 确保初始文本框不超出右边界过多
            RectF bounds = computeTextBounds(action);
            if (bounds.right > originalBmp.getWidth() - 8f) {
                action.textX = Math.max(8f, originalBmp.getWidth() - bounds.width() - 8f);
            }
            if (bounds.bottom > originalBmp.getHeight() - 8f) {
                action.textY = Math.max(8f, originalBmp.getHeight() - bounds.height() - 8f);
            }
            masks.add(action);
            selectedTextAction = action;
            if (textListener != null) textListener.onSelectedTextChanged(selectedTextAction);
            invalidate();
        }

        void updateTextAction(MaskAction action, String newContent) {
            if (action == null) return;
            action.textContent = newContent;
            invalidate();
        }

        void removeAction(MaskAction action) {
            if (action == null) return;
            masks.remove(action);
            if (selectedTextAction == action) {
                selectedTextAction = null;
                if (textListener != null) textListener.onSelectedTextChanged(null);
            }
            invalidate();
        }

        void undo() {
            if (!masks.isEmpty()) {
                MaskAction removed = masks.remove(masks.size() - 1);
                if (removed.type == MaskAction.TYPE_STAMP) {
                    stampIndex = (stampIndex + 3) % 4;
                    if (onStampAdvanced != null) onStampAdvanced.run();
                }
                if (removed == selectedTextAction) {
                    selectedTextAction = null;
                    if (textListener != null) textListener.onSelectedTextChanged(null);
                }
                invalidate();
            }
        }

        void resetAll() {
            masks.clear();
            stampIndex = 0;
            selectedTextAction = null;
            invalidate();
        }

        void release() {
            synchronized (bmpLock) {
                released = true;
                if (activeReaders == 0) {
                    recycleBitmapsLocked();
                }
            }
        }

        private void recycleBitmapsLocked() {
            masks.clear();
            if (originalBmp != null && !originalBmp.isRecycled()) {
                originalBmp.recycle();
            }
            originalBmp = null;
        }

        private float computeBrushWidthBmp() {
            if (originalBmp == null || originalBmp.isRecycled()) return 32f;
            float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float[] factors = {0.008f, 0.016f, 0.028f, 0.046f};
            float[] mins = {6f, 12f, 22f, 36f};
            int idx = Math.max(0, Math.min(factors.length - 1, brushSizeLevel));
            return Math.max(mins[idx], baseDim * factors[idx]);
        }

        private float computeTextSizePx(int level) {
            if (originalBmp == null || originalBmp.isRecycled()) return 36f;
            float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float[] factors = {0.028f, 0.042f, 0.060f, 0.084f};
            float[] mins = {22f, 32f, 46f, 64f};
            int idx = Math.max(0, Math.min(factors.length - 1, level));
            return Math.max(mins[idx], baseDim * factors[idx]);
        }

        private float computeStampRadius() {
            float minDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float factor = (stampSizeLevel == 0) ? 0.028f : (stampSizeLevel == 2 ? 0.056f : 0.041f);
            return Math.max(18f, minDim * factor);
        }

        private RectF computeTextBounds(MaskAction m) {
            userTextPaint.setTextSize(m.textSizePx);
            String[] lines = (m.textContent == null ? "" : m.textContent).split("\n", -1);
            Paint.FontMetrics fm = userTextPaint.getFontMetrics();
            float lineH = (fm.descent - fm.ascent) * 1.18f;
            float maxW = 0f;
            for (String line : lines) {
                maxW = Math.max(maxW, userTextPaint.measureText(line));
            }
            float pad = Math.max(8f, m.textSizePx * 0.22f);
            float totalH = Math.max(lineH, lines.length * lineH);
            return new RectF(
                    m.textX - pad,
                    m.textY - pad,
                    m.textX + Math.max(m.textSizePx, maxW) + pad,
                    m.textY + totalH + pad * 0.5f);
        }

        private MaskAction hitTestText(float bmpX, float bmpY) {
            float extra = 14f / Math.max(0.2f, scale);
            for (int i = masks.size() - 1; i >= 0; i--) {
                MaskAction m = masks.get(i);
                if (m.type != MaskAction.TYPE_TEXT) continue;
                RectF r = computeTextBounds(m);
                r.inset(-extra, -extra);
                if (r.contains(bmpX, bmpY)) {
                    return m;
                }
            }
            return null;
        }

        private static int pickMedianLuminanceColor(int[] samples, int count, int fallback) {
            if (count <= 0) return fallback;
            long[] packed = new long[count];
            for (int i = 0; i < count; i++) {
                int c = samples[i];
                int r = (c >> 16) & 0xFF;
                int g = (c >> 8) & 0xFF;
                int b = c & 0xFF;
                int lum = (r * 299 + g * 587 + b * 114);
                packed[i] = (((long) lum) << 32) | (c & 0xFFFFFFFFL);
            }
            Arrays.sort(packed);
            return (int) (packed[count / 2] & 0xFFFFFFFFL);
        }

        private int sampleAdaptiveRectBg(RectF rect) {
            Bitmap src = originalBmp;
            if (src == null || src.isRecycled()) return Color.WHITE;
            int w = src.getWidth();
            int h = src.getHeight();
            int[] samples = new int[32];
            int count = 0;
            int off = 4;

            for (int i = 0; i < 8; i++) {
                float t = (i + 0.5f) / 8f;
                int sx = Math.round(rect.left + rect.width() * t);
                int sy = Math.round(rect.top + rect.height() * t);
                if (sx >= 0 && sx < w) {
                    int ty = Math.max(0, Math.min(h - 1, Math.round(rect.top) - off));
                    int by = Math.max(0, Math.min(h - 1, Math.round(rect.bottom) + off));
                    samples[count++] = src.getPixel(sx, ty);
                    samples[count++] = src.getPixel(sx, by);
                }
                if (sy >= 0 && sy < h) {
                    int lx = Math.max(0, Math.min(w - 1, Math.round(rect.left) - off));
                    int rx = Math.max(0, Math.min(w - 1, Math.round(rect.right) + off));
                    samples[count++] = src.getPixel(lx, sy);
                    samples[count++] = src.getPixel(rx, sy);
                }
            }
            return pickMedianLuminanceColor(samples, count, Color.WHITE);
        }

        private int sampleAdaptiveRingBg(float cx, float cy, float ringRadius) {
            Bitmap src = originalBmp;
            if (src == null || src.isRecycled()) return Color.WHITE;
            int w = src.getWidth();
            int h = src.getHeight();
            int[] samples = new int[16];
            int count = 0;
            for (int i = 0; i < 16; i++) {
                double ang = (Math.PI * 2.0 * i) / 16.0;
                int px = Math.max(0, Math.min(w - 1, Math.round(cx + (float) Math.cos(ang) * ringRadius)));
                int py = Math.max(0, Math.min(h - 1, Math.round(cy + (float) Math.sin(ang) * ringRadius)));
                samples[count++] = src.getPixel(px, py);
            }
            return pickMedianLuminanceColor(samples, count, Color.WHITE);
        }

        private void drawMaskAction(Canvas c, MaskAction m, boolean drawSelectionBox) {
            if (m.type == MaskAction.TYPE_RECT) {
                fillPaint.setColor(m.fillColor);
                c.drawRect(m.rect, fillPaint);
            } else if (m.type == MaskAction.TYPE_BRUSH) {
                brushPaint.setColor(m.fillColor);
                brushPaint.setStrokeWidth(m.strokeWidth);
                c.drawPath(m.path, brushPaint);
            } else if (m.type == MaskAction.TYPE_TEXT) {
                userTextPaint.setColor(m.fillColor);
                userTextPaint.setTextSize(m.textSizePx);
                String[] lines = (m.textContent == null ? "" : m.textContent).split("\n", -1);
                Paint.FontMetrics fm = userTextPaint.getFontMetrics();
                float lineH = (fm.descent - fm.ascent) * 1.18f;
                float baseline = m.textY - fm.ascent;
                for (String line : lines) {
                    c.drawText(line, m.textX, baseline, userTextPaint);
                    baseline += lineH;
                }
                if (drawSelectionBox && m == selectedTextAction) {
                    RectF bounds = computeTextBounds(m);
                    textSelBorderPaint.setStrokeWidth(Math.max(2f, 2.5f / Math.max(0.2f, scale)));
                    c.drawRoundRect(bounds, 6f, 6f, textSelBorderPaint);
                }
            } else if (m.type == MaskAction.TYPE_STAMP) {
                fillPaint.setColor(m.fillColor);
                c.drawCircle(m.cx, m.cy, m.radius, fillPaint);
                int r = Color.red(m.fillColor);
                int g = Color.green(m.fillColor);
                int b = Color.blue(m.fillColor);
                boolean isDark = (r * 0.299 + g * 0.587 + b * 0.114) < 128.0;
                stampBorderPaint.setColor(Color.parseColor(isDark ? "#94A3B8" : "#475569"));
                stampBorderPaint.setStrokeWidth(Math.max(2f, m.radius * 0.1f));
                c.drawCircle(m.cx, m.cy, m.radius, stampBorderPaint);
                stampTextPaint.setColor(Color.parseColor(isDark ? "#F8FAFC" : "#111827"));
                stampTextPaint.setTextSize(m.radius * 1.25f);
                Paint.FontMetrics fm = stampTextPaint.getFontMetrics();
                float textY = m.cy - (fm.ascent + fm.descent) / 2f;
                c.drawText(m.label, m.cx, textY, stampTextPaint);
            }
        }

        Bitmap renderFinalBitmapSafe() {
            final List<MaskAction> snapshotMasks;
            synchronized (bmpLock) {
                if (released || originalBmp == null || originalBmp.isRecycled()) return null;
                activeReaders++;
                snapshotMasks = new ArrayList<>(masks);
            }
            try {
                Bitmap base = originalBmp;
                if (base == null || base.isRecycled()) return null;
                Bitmap out = base.copy(Bitmap.Config.ARGB_8888, true);
                Canvas c = new Canvas(out);
                for (MaskAction m : snapshotMasks) {
                    drawMaskAction(c, m, false);
                }
                return out;
            } finally {
                synchronized (bmpLock) {
                    activeReaders--;
                    if (released && activeReaders == 0) {
                        recycleBitmapsLocked();
                    }
                }
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            computeImageRect(w, h);
        }

        private void computeImageRect(int vw, int vh) {
            if (vw <= 0 || vh <= 0 || originalBmp == null || originalBmp.isRecycled()) return;
            int pad = MainActivity.dp(getContext(), 8);
            float availW = Math.max(1f, vw - pad * 2);
            float availH = Math.max(1f, vh - pad * 2);
            float bw = originalBmp.getWidth();
            float bh = originalBmp.getHeight();
            baseScale = Math.min(availW / bw, availH / bh);
            scale = baseScale * zoomFactor;
            float drawW = bw * scale;
            float drawH = bh * scale;

            float maxPanX = Math.max(0f, (drawW - availW) * 0.5f);
            float maxPanY = Math.max(0f, (drawH - availH) * 0.5f);
            panX = Math.max(-maxPanX, Math.min(maxPanX, panX));
            panY = Math.max(-maxPanY, Math.min(maxPanY, panY));

            float left = (vw - drawW) / 2f + panX;
            float top = (vh - drawH) / 2f + panY;
            imageRect.set(left, top, left + drawW, top + drawH);
        }

        private float toBmpX(float vx) {
            if (originalBmp == null || originalBmp.isRecycled()) return 0f;
            float x = (vx - imageRect.left) / scale;
            return Math.max(0f, Math.min(originalBmp.getWidth(), x));
        }

        private float toBmpY(float vy) {
            if (originalBmp == null || originalBmp.isRecycled()) return 0f;
            float y = (vy - imageRect.top) / scale;
            return Math.max(0f, Math.min(originalBmp.getHeight(), y));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (released || originalBmp == null || originalBmp.isRecycled()) return;
            if (imageRect.isEmpty()) computeImageRect(getWidth(), getHeight());
            canvas.drawBitmap(originalBmp, null, imageRect, null);

            canvas.save();
            canvas.translate(imageRect.left, imageRect.top);
            canvas.scale(scale, scale);

            for (MaskAction m : masks) {
                drawMaskAction(canvas, m, true);
            }

            if (activeRect != null) {
                previewFillPaint.setColor(Color.parseColor("#B3FFFFFF"));
                previewBorderPaint.setColor(Color.parseColor("#2563EB"));
                canvas.drawRect(activeRect, previewFillPaint);
                previewBorderPaint.setStrokeWidth(Math.max(2f, 3f / scale));
                canvas.drawRect(activeRect, previewBorderPaint);
            }
            if (activePath != null) {
                brushPaint.setColor(activeBrushColor);
                brushPaint.setStrokeWidth(activeBrushWidth);
                canvas.drawPath(activePath, brushPaint);
            }

            canvas.restore();
        }

        @Override
        public boolean onGenericMotionEvent(MotionEvent event) {
            if (released || originalBmp == null || originalBmp.isRecycled()) return false;
            if (event.getAction() == MotionEvent.ACTION_SCROLL) {
                float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (Math.abs(vScroll) > 0f) {
                    boolean ctrlPressed = (event.getMetaState() & KeyEvent.META_CTRL_ON) != 0;
                    if (ctrlPressed || (zoomFactor <= 1.01f && vScroll > 0f)) {
                        float factor = vScroll > 0f ? 1.22f : 0.82f;
                        applyZoomAt(factor, event.getX(), event.getY());
                    } else if (zoomFactor > 1.01f) {
                        // 放大状态下直接滑动鼠标滚轮即可上下浏览长截图
                        panY += vScroll * MainActivity.dp(getContext(), 90);
                        computeImageRect(getWidth(), getHeight());
                        invalidate();
                    }
                    return true;
                }
            }
            return super.onGenericMotionEvent(event);
        }

        private void cancelInProgressDraw() {
            activeRect = null;
            activePath = null;
            draggingTextAction = null;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (released || originalBmp == null || originalBmp.isRecycled()) return false;

            // 双指捏合缩放 + 双指平移
            scaleDetector.onTouchEvent(event);
            int actionMasked = event.getActionMasked();
            if (event.getPointerCount() >= 2) {
                cancelInProgressDraw();
                float fx = 0f, fy = 0f;
                int cnt = event.getPointerCount();
                for (int i = 0; i < cnt; i++) {
                    fx += event.getX(i);
                    fy += event.getY(i);
                }
                fx /= cnt;
                fy /= cnt;
                if (!multiTouchPanning || actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                    multiTouchPanning = true;
                    lastPanX = fx;
                    lastPanY = fy;
                } else if (actionMasked == MotionEvent.ACTION_MOVE) {
                    panX += (fx - lastPanX);
                    panY += (fy - lastPanY);
                    lastPanX = fx;
                    lastPanY = fy;
                    computeImageRect(getWidth(), getHeight());
                    invalidate();
                }
                return true;
            }
            if (multiTouchPanning) {
                if (actionMasked == MotionEvent.ACTION_UP || actionMasked == MotionEvent.ACTION_CANCEL) {
                    multiTouchPanning = false;
                }
                return true;
            }

            // 鼠标右键 / 中键拖动，或开启“✋移动”模式时，单指/左键拖动平移图片
            int btnState = event.getButtonState();
            boolean isMousePanBtn = (btnState & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_TERTIARY)) != 0;
            if (panMode || singlePanning || isMousePanBtn) {
                switch (actionMasked) {
                    case MotionEvent.ACTION_DOWN:
                        singlePanning = true;
                        lastPanX = event.getX();
                        lastPanY = event.getY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (singlePanning) {
                            panX += (event.getX() - lastPanX);
                            panY += (event.getY() - lastPanY);
                            lastPanX = event.getX();
                            lastPanY = event.getY();
                            computeImageRect(getWidth(), getHeight());
                            invalidate();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        singlePanning = false;
                        return true;
                    default:
                        return true;
                }
            }

            float bx = toBmpX(event.getX());
            float by = toBmpY(event.getY());

            if (currentTool == TOOL_STAMP) {
                if (event.getAction() == MotionEvent.ACTION_UP) {
                    float radius = computeStampRadius();
                    int bgColor = sampleAdaptiveRingBg(bx, by, radius + 6f);
                    masks.add(new MaskAction(bx, by, radius, LETTERS[stampIndex], bgColor));
                    stampIndex = (stampIndex + 1) % 4;
                    if (onStampAdvanced != null) onStampAdvanced.run();
                    invalidate();
                }
                return true;
            }

            if (currentTool == TOOL_TEXT) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downViewX = event.getX();
                        downViewY = event.getY();
                        textTouchMoved = false;
                        MaskAction hit = hitTestText(bx, by);
                        if (hit != null) {
                            textWasAlreadySelected = (hit == selectedTextAction);
                            selectedTextAction = hit;
                            textSizeLevel = hit.textSizeLevel;
                            textColor = hit.fillColor;
                            draggingTextAction = hit;
                            textDragOffsetX = bx - hit.textX;
                            textDragOffsetY = by - hit.textY;
                            if (textListener != null) textListener.onSelectedTextChanged(selectedTextAction);
                        } else {
                            draggingTextAction = null;
                            textWasAlreadySelected = false;
                        }
                        invalidate();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (draggingTextAction != null) {
                            float dxv = event.getX() - downViewX;
                            float dyv = event.getY() - downViewY;
                            if (Math.hypot(dxv, dyv) > MainActivity.dp(getContext(), 6)) {
                                textTouchMoved = true;
                            }
                            if (textTouchMoved) {
                                draggingTextAction.textX = Math.max(0f, Math.min(originalBmp.getWidth() - 20f, bx - textDragOffsetX));
                                draggingTextAction.textY = Math.max(0f, Math.min(originalBmp.getHeight() - 20f, by - textDragOffsetY));
                                invalidate();
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (draggingTextAction != null) {
                            if (!textTouchMoved && textWasAlreadySelected && textListener != null) {
                                textListener.onRequestEditText(draggingTextAction);
                            }
                            draggingTextAction = null;
                        } else {
                            if (textListener != null) {
                                textListener.onRequestNewText(bx, by);
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        draggingTextAction = null;
                        return true;
                    default:
                        return false;
                }
            }

            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    downBmpX = bx;
                    downBmpY = by;
                    if (currentTool == TOOL_RECT) {
                        activeRect = new RectF(bx, by, bx, by);
                    } else if (currentTool == TOOL_BRUSH) {
                        activeBrushColor = brushColor;
                        activeBrushWidth = computeBrushWidthBmp();
                        activePath = new Path();
                        activePath.moveTo(bx, by);
                        activePath.lineTo(bx + 0.1f, by + 0.1f);
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (currentTool == TOOL_RECT && activeRect != null) {
                        activeRect.set(
                                Math.min(downBmpX, bx),
                                Math.min(downBmpY, by),
                                Math.max(downBmpX, bx),
                                Math.max(downBmpY, by));
                    } else if (currentTool == TOOL_BRUSH && activePath != null) {
                        activePath.lineTo(bx, by);
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (currentTool == TOOL_RECT && activeRect != null) {
                        if (activeRect.width() * scale >= 6f && activeRect.height() * scale >= 6f) {
                            RectF rectCopy = new RectF(activeRect);
                            int bgColor = sampleAdaptiveRectBg(rectCopy);
                            masks.add(new MaskAction(rectCopy, bgColor));
                        }
                        activeRect = null;
                    } else if (currentTool == TOOL_BRUSH && activePath != null) {
                        masks.add(new MaskAction(activePath, activeBrushWidth, activeBrushColor));
                        activePath = null;
                    }
                    invalidate();
                    return true;
                default:
                    return false;
            }
        }
    }
}

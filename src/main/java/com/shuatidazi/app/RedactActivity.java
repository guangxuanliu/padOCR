package com.shuatidazi.app;

import android.app.Activity;
import android.app.Dialog;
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
    private static final int TOOL_CROP = 4;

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
    private DockToolButton btnCrop, btnRect, btnBrush, btnText, btnStamp;
    private View cropSubBar, brushSubBar, textSubBar, stampSubBar;
    private TextView tvCropInfo;
    private final Button[] brushSizeBtns = new Button[BRUSH_SIZE_LABELS.length];
    private final View[] brushColorBtns = new View[BRUSH_COLORS.length];
    private final Button[] textSizeBtns = new Button[TEXT_SIZE_LABELS.length];
    private final View[] textColorBtns = new View[TEXT_COLORS.length];
    private final Button[] stampLetterBtns = new Button[4];
    private final Button[] stampSizeBtns = new Button[3];
    private Button btnPanMode, btnZoomReset;
    private TextView tvHint;
    private UiKit.LoadingHud exportHud;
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
        if (exportHud != null) {
            exportHud.dismiss();
            exportHud = null;
        }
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
        // 仿 PixPin 全画布沉浸式布局：画布铺满屏幕，顶部极简状态/缩放，底部悬浮紧凑工具坞
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#141820"));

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
                }),
                (cropW, cropH) -> runOnUiThread(() -> {
                    if (tvCropInfo != null) {
                        tvCropInfo.setText(cropW + " × " + cropH);
                    }
                }));
        root.addView(canvasView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 顶部悬浮轻量层：左上返回 + 中间极简状态胶囊 + 右上缩放控制
        FrameLayout topOverlay = new FrameLayout(this);
        int statusTop = Math.max(dp(12), MainActivity.getStatusBarHeight(this) + dp(4));
        topOverlay.setPadding(dp(12), statusTop, dp(12), 0);

        TextView btnBack = new TextView(this);
        btnBack.setText("‹");
        btnBack.setTextColor(Color.parseColor("#E2E8F0"));
        btnBack.setTextSize(22f);
        btnBack.setTypeface(null, Typeface.BOLD);
        btnBack.setGravity(Gravity.CENTER);
        btnBack.setPadding(0, 0, dp(2), dp(2));
        btnBack.setBackground(makeGlassPill(18));
        btnBack.setElevation(dp(6));
        btnBack.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(dp(36), dp(36));
        backLp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        topOverlay.addView(btnBack, backLp);

        tvHint = new TextView(this);
        tvHint.setText("预览移动 · 滚轮/双指缩放");
        tvHint.setTextColor(Color.parseColor("#CBD5E1"));
        tvHint.setTextSize(11.5f);
        tvHint.setSingleLine(true);
        tvHint.setPadding(dp(12), dp(6), dp(12), dp(6));
        tvHint.setBackground(makeGlassPill(16));
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.gravity = Gravity.CENTER;
        topOverlay.addView(tvHint, hintLp);

        LinearLayout zoomBar = new LinearLayout(this);
        zoomBar.setOrientation(LinearLayout.HORIZONTAL);
        zoomBar.setGravity(Gravity.CENTER_VERTICAL);
        zoomBar.setPadding(dp(4), dp(3), dp(4), dp(3));
        zoomBar.setBackground(makeGlassPill(18));
        zoomBar.setElevation(dp(6));

        btnPanMode = makeMiniPillBtn("移动", "#2563EB", "#FFFFFF");
        btnPanMode.setOnClickListener(v -> selectTool(TOOL_NONE));
        LinearLayout.LayoutParams zLp1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        zLp1.rightMargin = dp(2);
        zoomBar.addView(btnPanMode, zLp1);

        Button btnZoomOut = makeMiniPillBtn("−", "#00000000", "#CBD5E1");
        btnZoomOut.setTextSize(14f);
        btnZoomOut.setOnClickListener(v -> canvasView.zoomByCenter(0.75f));
        zoomBar.addView(btnZoomOut, new LinearLayout.LayoutParams(dp(26), dp(28)));

        btnZoomReset = makeMiniPillBtn("100%", "#00000000", "#F8FAFC");
        btnZoomReset.setTextSize(11.5f);
        btnZoomReset.setOnClickListener(v -> canvasView.toggleFitWidthOrReset());
        zoomBar.addView(btnZoomReset, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));

        Button btnZoomIn = makeMiniPillBtn("+", "#00000000", "#CBD5E1");
        btnZoomIn.setTextSize(14f);
        btnZoomIn.setOnClickListener(v -> canvasView.zoomByCenter(1.35f));
        zoomBar.addView(btnZoomIn, new LinearLayout.LayoutParams(dp(26), dp(28)));

        FrameLayout.LayoutParams zoomLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        zoomLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        topOverlay.addView(zoomBar, zoomLp);

        FrameLayout.LayoutParams topOvLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topOvLp.gravity = Gravity.TOP;
        root.addView(topOverlay, topOvLp);

        // 底部悬浮工具坞容器（上方：上下文子属性条；下方：PixPin 风格主工具条）
        LinearLayout bottomDockStack = new LinearLayout(this);
        bottomDockStack.setOrientation(LinearLayout.VERTICAL);
        bottomDockStack.setGravity(Gravity.CENTER_HORIZONTAL);
        bottomDockStack.setPadding(dp(10), 0, dp(10), dp(14));

        cropSubBar = buildCropSubBar();
        cropSubBar.setVisibility(View.GONE);
        bottomDockStack.addView(cropSubBar, makeSubBarLp());

        brushSubBar = buildBrushSubBar();
        brushSubBar.setVisibility(View.GONE);
        bottomDockStack.addView(brushSubBar, makeSubBarLp());

        textSubBar = buildTextSubBar();
        textSubBar.setVisibility(View.GONE);
        bottomDockStack.addView(textSubBar, makeSubBarLp());

        stampSubBar = buildStampSubBar();
        stampSubBar.setVisibility(View.GONE);
        bottomDockStack.addView(stampSubBar, makeSubBarLp());

        // 主悬浮工具条（横滑适配窄屏，居中紧凑）
        HorizontalScrollView dockScroll = new HorizontalScrollView(this);
        dockScroll.setHorizontalScrollBarEnabled(false);
        dockScroll.setBackground(makeGlassPill(14));
        dockScroll.setElevation(dp(10));

        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(dp(6), dp(5), dp(6), dp(5));

        btnCrop = new DockToolButton(this, DockToolButton.ICON_CROP, "裁剪", Color.parseColor("#E2E8F0"));
        btnRect = new DockToolButton(this, DockToolButton.ICON_RECT, "遮框", Color.parseColor("#E2E8F0"));
        btnBrush = new DockToolButton(this, DockToolButton.ICON_BRUSH, "涂鸦", Color.parseColor("#E2E8F0"));
        btnText = new DockToolButton(this, DockToolButton.ICON_TEXT, "文字", Color.parseColor("#E2E8F0"));
        btnStamp = new DockToolButton(this, DockToolButton.ICON_STAMP, "印章", Color.parseColor("#E2E8F0"));

        addDockItem(dock, btnCrop, 2);
        addDockItem(dock, btnRect, 2);
        addDockItem(dock, btnBrush, 2);
        addDockItem(dock, btnText, 2);
        addDockItem(dock, btnStamp, 2);

        addDockDivider(dock);

        DockToolButton btnUndo = new DockToolButton(this, DockToolButton.ICON_UNDO, "撤销", Color.parseColor("#CBD5E1"));
        DockToolButton btnReset = new DockToolButton(this, DockToolButton.ICON_RESET, "重置", Color.parseColor("#CBD5E1"));
        addDockItem(dock, btnUndo, 2);
        addDockItem(dock, btnReset, 2);

        addDockDivider(dock);

        DockToolButton btnAiStudio = new DockToolButton(this, DockToolButton.ICON_AI, "AI", Color.parseColor("#38BDF8"));
        DockToolButton btnShare = new DockToolButton(this, DockToolButton.ICON_SHARE, "分享", Color.parseColor("#A5B4FC"));
        DockToolButton btnSaveCopy = new DockToolButton(this, DockToolButton.ICON_CONFIRM, "保存", Color.parseColor("#4ADE80"));
        addDockItem(dock, btnAiStudio, 2);
        addDockItem(dock, btnShare, 2);
        addDockItem(dock, btnSaveCopy, 0);

        dockScroll.addView(dock);
        bottomDockStack.addView(dockScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams stackLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stackLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        root.addView(bottomDockStack, stackLp);

        setContentView(root);

        refreshBrushSubBar();
        refreshTextSubBar();
        refreshStampSubBar();
        selectTool(TOOL_NONE);

        btnCrop.setOnClickListener(v -> toggleTool(TOOL_CROP));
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

    private GradientDrawable makeGlassPill(int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor("#EB1E293B"));
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), Color.parseColor("#334155"));
        return d;
    }

    private LinearLayout.LayoutParams makeSubBarLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        return lp;
    }

    private void addDockItem(LinearLayout dock, View item, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
        if (rightMarginDp > 0) lp.rightMargin = dp(rightMarginDp);
        dock.addView(item, lp);
    }

    private void addDockDivider(LinearLayout dock) {
        View div = new View(this);
        div.setBackgroundColor(Color.parseColor("#334155"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(1), dp(24));
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(6);
        dock.addView(div, lp);
    }

    private Button makeMiniPillBtn(String text, String bgHex, String textHex) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.parseColor(textHex));
        b.setTextSize(11.5f);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setTypeface(null, Typeface.BOLD);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding(dp(8), 0, dp(8), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        return b;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (canvasView != null && canvasView.getTool() == TOOL_CROP) {
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                confirmCurrentCrop();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
                selectTool(TOOL_NONE);
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    private View buildCropSubBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(makeGlassPill(12));
        bar.setElevation(dp(8));
        bar.setPadding(dp(12), dp(6), dp(8), dp(6));

        tvCropInfo = new TextView(this);
        tvCropInfo.setText("拖动边框裁剪");
        tvCropInfo.setTextColor(Color.parseColor("#CBD5E1"));
        tvCropInfo.setTextSize(12);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp.rightMargin = dp(10);
        bar.addView(tvCropInfo, infoLp);

        Button btnResetCrop = makeMiniPillBtn("重置", "#334155", "#E2E8F0");
        btnResetCrop.setOnClickListener(v -> canvasView.resetCropRect());
        LinearLayout.LayoutParams lpReset = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        lpReset.rightMargin = dp(6);
        bar.addView(btnResetCrop, lpReset);

        Button btnCancelCrop = makeMiniPillBtn("取消", "#334155", "#CBD5E1");
        btnCancelCrop.setOnClickListener(v -> selectTool(TOOL_NONE));
        LinearLayout.LayoutParams lpCancel = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        lpCancel.rightMargin = dp(6);
        bar.addView(btnCancelCrop, lpCancel);

        Button btnApplyCrop = makeMiniPillBtn("✓ 确认", "#16A34A", "#FFFFFF");
        btnApplyCrop.setOnClickListener(v -> confirmCurrentCrop());
        bar.addView(btnApplyCrop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));

        return bar;
    }

    private void confirmCurrentCrop() {
        if (canvasView == null) return;
        int res = canvasView.applyCrop();
        if (res > 0) {
            Toast.makeText(this, "已完成裁剪（可撤销还原）", Toast.LENGTH_SHORT).show();
            selectTool(TOOL_NONE);
        } else if (res == 0) {
            selectTool(TOOL_NONE);
        } else {
            Toast.makeText(this, "裁剪区域过小，请重新调整", Toast.LENGTH_SHORT).show();
        }
    }

    private View buildBrushSubBar() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setBackground(makeGlassPill(12));
        hsv.setElevation(dp(8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(6));

        for (int i = 0; i < BRUSH_SIZE_LABELS.length; i++) {
            final int level = i;
            Button b = makeMiniPillBtn(BRUSH_SIZE_LABELS[i], "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
            lp.rightMargin = dp(4);
            b.setOnClickListener(v -> {
                canvasView.setBrushSizeLevel(level);
                refreshBrushSubBar();
            });
            brushSizeBtns[i] = b;
            row.addView(b, lp);
        }

        addDockDivider(row);

        for (int i = 0; i < BRUSH_COLORS.length; i++) {
            final int color = BRUSH_COLORS[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
            lp.rightMargin = (i == BRUSH_COLORS.length - 1) ? 0 : dp(7);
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
        hsv.setBackground(makeGlassPill(12));
        hsv.setElevation(dp(8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(6));

        for (int i = 0; i < TEXT_SIZE_LABELS.length; i++) {
            final int level = i;
            Button b = makeMiniPillBtn(TEXT_SIZE_LABELS[i], "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
            lp.rightMargin = dp(4);
            b.setOnClickListener(v -> {
                canvasView.setTextSizeLevel(level);
                refreshTextSubBar();
            });
            textSizeBtns[i] = b;
            row.addView(b, lp);
        }

        addDockDivider(row);

        for (int i = 0; i < TEXT_COLORS.length; i++) {
            final int color = TEXT_COLORS[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
            lp.rightMargin = (i == TEXT_COLORS.length - 1) ? 0 : dp(7);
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
        bar.setBackground(makeGlassPill(12));
        bar.setElevation(dp(8));
        bar.setPadding(dp(10), dp(6), dp(10), dp(6));

        final String[] letters = {"A", "B", "C", "D"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Button lb = makeMiniPillBtn(letters[i], i == 0 ? "#2563EB" : "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(26));
            lp.rightMargin = dp(4);
            lb.setOnClickListener(v -> {
                canvasView.setStampIndex(idx);
                refreshStampSubBar();
            });
            stampLetterBtns[i] = lb;
            bar.addView(lb, lp);
        }

        addDockDivider(bar);

        final String[] sizes = {"小", "中", "大"};
        for (int i = 0; i < 3; i++) {
            final int sIdx = i;
            Button sb = makeMiniPillBtn(sizes[i], i == 1 ? "#0EA5E9" : "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
            lp.rightMargin = (i == 2) ? 0 : dp(4);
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
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiKit.rounded(this, "#FFFFFF", 16, "#E2E8F0"));
        card.setElevation(dp(12));
        card.setMinimumWidth(dp(300));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        card.addView(UiKit.text(this, editingAction == null ? "添加文字" : "编辑文字", 15f, UiKit.TEXT_MAIN, true));

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(2);
        input.setMaxLines(5);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setHint("输入文字内容...");
        input.setHintTextColor(Color.parseColor("#94A3B8"));
        input.setTextColor(Color.parseColor(UiKit.TEXT_MAIN));
        input.setTextSize(14.5f);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(UiKit.rounded(this, "#F8FAFC", 10, "#CBD5E1"));
        if (editingAction != null && editingAction.textContent != null) {
            input.setText(editingAction.textContent);
            input.setSelection(editingAction.textContent.length());
        }
        card.addView(input, UiKit.matchWrap(this, 10));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        final Dialog[] dlgRef = new Dialog[1];

        if (editingAction != null) {
            Button btnDel = UiKit.pillButton(this, "删除", "#FEF2F2", "#DC2626", "#FECACA");
            btnDel.setOnClickListener(v -> {
                canvasView.removeAction(editingAction);
                if (dlgRef[0] != null) dlgRef[0].dismiss();
            });
            actions.addView(btnDel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        }

        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        Button btnCancel = UiKit.pillButton(this, "取消", "#F1F5F9", "#475569", "#E2E8F0");
        btnCancel.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        cLp.rightMargin = dp(8);
        actions.addView(btnCancel, cLp);

        Button btnOk = UiKit.pillButton(this, "确定", UiKit.BLUE, "#FFFFFF", null);
        btnOk.setOnClickListener(v -> {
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
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        actions.addView(btnOk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        card.addView(actions, UiKit.matchWrap(this, 14));

        Dialog dialog = UiKit.createCleanDialog(this, card, true, 0.25f);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dlgRef[0] = dialog;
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
        btnCrop.setSelectedState(tool == TOOL_CROP);
        btnRect.setSelectedState(tool == TOOL_RECT);
        btnBrush.setSelectedState(tool == TOOL_BRUSH);
        btnText.setSelectedState(tool == TOOL_TEXT);
        btnStamp.setSelectedState(tool == TOOL_STAMP);
        refreshPanModeBtn();

        cropSubBar.setVisibility(tool == TOOL_CROP ? View.VISIBLE : View.GONE);
        brushSubBar.setVisibility(tool == TOOL_BRUSH ? View.VISIBLE : View.GONE);
        textSubBar.setVisibility(tool == TOOL_TEXT ? View.VISIBLE : View.GONE);
        stampSubBar.setVisibility(tool == TOOL_STAMP ? View.VISIBLE : View.GONE);

        if (tool == TOOL_NONE) {
            tvHint.setText("预览移动 · 滚轮/双指缩放");
        } else if (tool == TOOL_CROP) {
            tvHint.setText("裁剪 · 拖动边框，Enter 确认");
        } else if (tool == TOOL_RECT) {
            tvHint.setText("遮框 · 拖拽覆盖区域");
        } else if (tool == TOOL_BRUSH) {
            refreshBrushSubBar();
            tvHint.setText("涂鸦 · 自由涂抹覆盖");
        } else if (tool == TOOL_TEXT) {
            refreshTextSubBar();
            tvHint.setText("文字 · 点击添加，拖动移位");
        } else {
            refreshStampSubBar();
            tvHint.setText("印章 · 点击依次盖 A/B/C/D");
        }
    }

    private void refreshPanModeBtn() {
        if (btnPanMode == null || canvasView == null) return;
        boolean pan = canvasView.isPanMode();
        setBtnStyle(btnPanMode, pan ? "#2563EB" : "#00000000", pan ? "#FFFFFF" : "#94A3B8");
    }

    private void refreshBrushSubBar() {
        if (canvasView == null) return;
        int curSize = canvasView.getBrushSizeLevel();
        for (int i = 0; i < brushSizeBtns.length; i++) {
            setBtnStyle(brushSizeBtns[i], i == curSize ? "#2563EB" : "#334155", "#FFFFFF");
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
            setBtnStyle(textSizeBtns[i], i == sizeLevel ? "#2563EB" : "#334155", "#FFFFFF");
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
            d.setStroke(dp(2), Color.parseColor("#38BDF8"));
        } else {
            d.setStroke(dp(1), Color.parseColor("#64748B"));
        }
        swatch.setBackground(d);
    }

    private void setBtnStyle(Button btn, String bgHex, String textHex) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(12));
        btn.setBackground(bg);
        btn.setTextColor(Color.parseColor(textHex));
    }

    /** 仿 PixPin 悬浮工具坞矢量图标按钮（矢量图标 + 极简小标签 + 选中/悬停态）。 */
    private static final class DockToolButton extends View {
        static final int ICON_CROP = 0;
        static final int ICON_RECT = 1;
        static final int ICON_BRUSH = 2;
        static final int ICON_TEXT = 3;
        static final int ICON_STAMP = 4;
        static final int ICON_UNDO = 5;
        static final int ICON_RESET = 6;
        static final int ICON_AI = 7;
        static final int ICON_SHARE = 8;
        static final int ICON_CONFIRM = 9;

        private final int iconType;
        private final String label;
        private final int baseColor;
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF bgRect = new RectF();
        private final float radius;
        private final float strokeW;
        private boolean active = false;
        private boolean hovered = false;

        DockToolButton(Context ctx, int iconType, String label, int baseColor) {
            super(ctx);
            this.iconType = iconType;
            this.label = label;
            this.baseColor = baseColor;
            this.radius = MainActivity.dp(ctx, 10);
            float d = ctx.getResources().getDisplayMetrics().density;
            this.strokeW = Math.max(1.8f, 1.65f * d);

            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
            iconPaint.setStrokeWidth(strokeW);

            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(9.5f * d);
            textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));

            bgPaint.setStyle(Paint.Style.FILL);
            setClickable(true);
            setFocusable(true);
            setContentDescription(label);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setTooltipText(label);
            }
        }

        void setSelectedState(boolean selected) {
            if (this.active != selected) {
                this.active = selected;
                invalidate();
            }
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

            if (active) {
                bgPaint.setColor(Color.parseColor("#2563EB"));
                bgRect.set(1f, 1f, w - 1f, h - 1f);
                canvas.drawRoundRect(bgRect, radius, radius, bgPaint);
            } else if (isPressed()) {
                bgPaint.setColor(Color.parseColor("#475569"));
                bgRect.set(1f, 1f, w - 1f, h - 1f);
                canvas.drawRoundRect(bgRect, radius, radius, bgPaint);
            } else if (hovered) {
                bgPaint.setColor(Color.parseColor("#334155"));
                bgRect.set(1f, 1f, w - 1f, h - 1f);
                canvas.drawRoundRect(bgRect, radius, radius, bgPaint);
            }

            int fg = active ? Color.WHITE : baseColor;
            iconPaint.setColor(fg);
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeWidth(strokeW);

            float cx = w * 0.5f;
            float cy = h * 0.37f;
            float s = Math.min(w, h) * 0.19f;
            path.reset();

            switch (iconType) {
                case ICON_CROP: {
                    path.moveTo(cx - s * 0.6f, cy - s * 1.05f);
                    path.lineTo(cx - s * 0.6f, cy + s * 0.6f);
                    path.lineTo(cx + s * 1.05f, cy + s * 0.6f);
                    path.moveTo(cx - s * 1.05f, cy - s * 0.6f);
                    path.lineTo(cx + s * 0.6f, cy - s * 0.6f);
                    path.lineTo(cx + s * 0.6f, cy + s * 1.05f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                case ICON_RECT: {
                    RectF r = new RectF(cx - s, cy - s * 0.78f, cx + s, cy + s * 0.78f);
                    canvas.drawRoundRect(r, s * 0.25f, s * 0.25f, iconPaint);
                    iconPaint.setStyle(Paint.Style.FILL);
                    iconPaint.setAlpha(90);
                    canvas.drawRoundRect(r, s * 0.25f, s * 0.25f, iconPaint);
                    iconPaint.setAlpha(255);
                    break;
                }
                case ICON_BRUSH: {
                    path.moveTo(cx - s * 0.85f, cy + s * 0.85f);
                    path.lineTo(cx - s * 0.65f, cy + s * 0.25f);
                    path.lineTo(cx + s * 0.35f, cy - s * 0.75f);
                    path.lineTo(cx + s * 0.80f, cy - s * 0.30f);
                    path.lineTo(cx - s * 0.20f, cy + s * 0.70f);
                    path.close();
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                case ICON_TEXT: {
                    path.moveTo(cx - s * 0.75f, cy - s * 0.72f);
                    path.lineTo(cx + s * 0.75f, cy - s * 0.72f);
                    path.moveTo(cx, cy - s * 0.72f);
                    path.lineTo(cx, cy + s * 0.85f);
                    path.moveTo(cx - s * 0.36f, cy + s * 0.85f);
                    path.lineTo(cx + s * 0.36f, cy + s * 0.85f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                case ICON_STAMP: {
                    canvas.drawCircle(cx, cy, s * 0.92f, iconPaint);
                    path.moveTo(cx - s * 0.42f, cy + s * 0.44f);
                    path.lineTo(cx, cy - s * 0.48f);
                    path.lineTo(cx + s * 0.42f, cy + s * 0.44f);
                    path.moveTo(cx - s * 0.26f, cy + s * 0.14f);
                    path.lineTo(cx + s * 0.26f, cy + s * 0.14f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                case ICON_UNDO: {
                    path.moveTo(cx - s * 0.30f, cy - s * 0.78f);
                    path.lineTo(cx - s * 0.88f, cy - s * 0.24f);
                    path.lineTo(cx - s * 0.30f, cy + s * 0.30f);
                    canvas.drawPath(path, iconPaint);
                    Path arc = new Path();
                    arc.moveTo(cx - s * 0.80f, cy - s * 0.24f);
                    arc.lineTo(cx + s * 0.20f, cy - s * 0.24f);
                    RectF oval = new RectF(cx - s * 0.30f, cy - s * 0.24f, cx + s * 0.82f, cy + s * 0.80f);
                    arc.arcTo(oval, -90f, 180f, false);
                    arc.lineTo(cx - s * 0.16f, cy + s * 0.80f);
                    canvas.drawPath(arc, iconPaint);
                    break;
                }
                case ICON_RESET: {
                    RectF oval = new RectF(cx - s * 0.82f, cy - s * 0.82f, cx + s * 0.82f, cy + s * 0.82f);
                    canvas.drawArc(oval, -50f, 285f, false, iconPaint);
                    path.moveTo(cx + s * 0.18f, cy - s * 0.98f);
                    path.lineTo(cx + s * 0.62f, cy - s * 0.56f);
                    path.lineTo(cx + s * 0.12f, cy - s * 0.40f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                case ICON_AI: {
                    // 四角星闪光图标
                    path.moveTo(cx, cy - s * 0.95f);
                    path.quadTo(cx, cy, cx + s * 0.95f, cy);
                    path.quadTo(cx, cy, cx, cy + s * 0.95f);
                    path.quadTo(cx, cy, cx - s * 0.95f, cy);
                    path.quadTo(cx, cy, cx, cy - s * 0.95f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                case ICON_SHARE: {
                    path.moveTo(cx, cy + s * 0.20f);
                    path.lineTo(cx, cy - s * 0.85f);
                    path.moveTo(cx - s * 0.48f, cy - s * 0.38f);
                    path.lineTo(cx, cy - s * 0.85f);
                    path.lineTo(cx + s * 0.48f, cy - s * 0.38f);
                    path.moveTo(cx - s * 0.80f, cy + s * 0.10f);
                    path.lineTo(cx - s * 0.80f, cy + s * 0.78f);
                    path.lineTo(cx + s * 0.80f, cy + s * 0.78f);
                    path.lineTo(cx + s * 0.80f, cy + s * 0.10f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                case ICON_CONFIRM: {
                    iconPaint.setStrokeWidth(strokeW * 1.25f);
                    path.moveTo(cx - s * 0.85f, cy + s * 0.05f);
                    path.lineTo(cx - s * 0.20f, cy + s * 0.72f);
                    path.lineTo(cx + s * 0.92f, cy - s * 0.60f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                default:
                    break;
            }

            textPaint.setColor(active ? Color.WHITE : Color.parseColor("#94A3B8"));
            if (iconType == ICON_CONFIRM || iconType == ICON_AI || iconType == ICON_SHARE) {
                textPaint.setColor(active ? Color.WHITE : baseColor);
            }
            canvas.drawText(label, cx, h * 0.84f, textPaint);
        }
    }

    private void exportImage(final boolean shareToApps, final boolean openAiStudio) {
        if (isExporting) return;
        if (canvasView != null && canvasView.getTool() == TOOL_CROP) {
            canvasView.applyCrop();
            selectTool(TOOL_NONE);
        }
        isExporting = true;

        exportHud = UiKit.showLoadingHud(this, "正在保存图片...", null);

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
                if (exportHud != null) {
                    exportHud.dismiss();
                    exportHud = null;
                }
                if (isFinishing() || isDestroyed()) return;

                if (finalErr != null) {
                    Toast.makeText(RedactActivity.this, "导出失败: " + finalErr.getMessage(), Toast.LENGTH_LONG).show();
                    return;
                }
                if (resultUri == null) {
                    Toast.makeText(RedactActivity.this, "保存图片失败", Toast.LENGTH_LONG).show();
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
                    copyImageUriToClipboard(RedactActivity.this, resultUri);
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

    public static void copyImageUriToClipboard(Context context, Uri uri) {
        if (context == null || uri == null) return;
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newUri(context.getContentResolver(), "ShuatiBuddy", uri));
        }
    }

    private Uri saveBitmapToGallery(Bitmap bitmap) throws Exception {
        return saveBitmapToGallery(this, bitmap);
    }

    public static Uri saveBitmapToGallery(Context context, Bitmap bitmap) throws Exception {
        ContentResolver resolver = context.getContentResolver();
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

    private interface CropChangeListener {
        void onCropSizeChanged(int widthPx, int heightPx);
    }

    private static class MaskAction {
        static final int TYPE_RECT = 0;
        static final int TYPE_BRUSH = 1;
        static final int TYPE_STAMP = 2;
        static final int TYPE_TEXT = 3;
        static final int TYPE_CROP = 4;

        final int type;
        final RectF rect;
        final Path path;
        final float strokeWidth;
        float cx, cy;
        final float radius;
        final String label;

        int fillColor;
        float textX, textY;
        float textSizePx;
        int textSizeLevel;
        String textContent;

        Bitmap prevBmp;
        float cropOffsetX, cropOffsetY;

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

        static MaskAction createCrop(Bitmap prevBmp, float offsetX, float offsetY) {
            MaskAction a = new MaskAction(TYPE_CROP);
            a.prevBmp = prevBmp;
            a.cropOffsetX = offsetX;
            a.cropOffsetY = offsetY;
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
        private static final int CROP_MODE_NONE = 0;
        private static final int CROP_MODE_RESIZE = 1;
        private static final int CROP_MODE_MOVE = 2;
        private static final int CROP_EDGE_L = 1;
        private static final int CROP_EDGE_T = 2;
        private static final int CROP_EDGE_R = 4;
        private static final int CROP_EDGE_B = 8;

        private final Object bmpLock = new Object();
        private volatile boolean released = false;
        private int activeReaders = 0;

        private Bitmap originalBmp;
        private final Runnable onStampAdvanced;
        private final TextInteractionListener textListener;
        private final ZoomChangeListener zoomListener;
        private final CropChangeListener cropListener;

        private int currentTool = TOOL_NONE;
        private boolean panMode = true;
        private int stampIndex = 0;
        private int stampSizeLevel = 1;

        // 裁剪状态（使用原图像素坐标系，缩放平移后依然精确）
        private final RectF cropRectBmp = new RectF();
        private final RectF cropDownRectBmp = new RectF();
        private final RectF cropViewRect = new RectF();
        private int cropDragMode = CROP_MODE_NONE;
        private int cropResizeMask = 0;
        private float cropDownViewX = 0f;
        private float cropDownViewY = 0f;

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
        private final Paint cropDimPaint = new Paint();
        private final Paint cropBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cropGridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cropHandlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cropBadgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cropBadgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private float downBmpX, downBmpY;
        private float downViewX, downViewY;
        private RectF activeRect;
        private Path activePath;
        private int activeBrushColor = Color.WHITE;
        private float activeBrushWidth = 36f;

        RedactCanvasView(Context context, Bitmap bitmap, Runnable onStampAdvanced,
                         TextInteractionListener textListener, ZoomChangeListener zoomListener,
                         CropChangeListener cropListener) {
            super(context);
            this.originalBmp = bitmap;
            this.onStampAdvanced = onStampAdvanced;
            this.textListener = textListener;
            this.zoomListener = zoomListener;
            this.cropListener = cropListener;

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

            cropDimPaint.setColor(Color.parseColor("#99000000"));
            cropDimPaint.setStyle(Paint.Style.FILL);

            cropBorderPaint.setColor(Color.parseColor("#38BDF8"));
            cropBorderPaint.setStyle(Paint.Style.STROKE);
            cropBorderPaint.setStrokeWidth(MainActivity.dp(context, 2));

            cropGridPaint.setColor(Color.parseColor("#55FFFFFF"));
            cropGridPaint.setStyle(Paint.Style.STROKE);
            cropGridPaint.setStrokeWidth(Math.max(1f, MainActivity.dp(context, 1)));

            cropHandlePaint.setColor(Color.WHITE);
            cropHandlePaint.setStyle(Paint.Style.STROKE);
            cropHandlePaint.setStrokeCap(Paint.Cap.ROUND);
            cropHandlePaint.setStrokeJoin(Paint.Join.ROUND);
            cropHandlePaint.setStrokeWidth(Math.max(4f, MainActivity.dp(context, 4)));

            cropBadgeBgPaint.setColor(Color.parseColor("#CC0F172A"));
            cropBadgeTextPaint.setColor(Color.WHITE);
            cropBadgeTextPaint.setTextSize(MainActivity.dp(context, 12));
        }

        int getTool() { return currentTool; }

        void setTool(int tool) {
            boolean cropModeChanged = (this.currentTool == TOOL_CROP) != (tool == TOOL_CROP);
            this.currentTool = tool;
            if (tool != TOOL_TEXT && selectedTextAction != null) {
                selectedTextAction = null;
            }
            if (tool == TOOL_CROP) {
                zoomFactor = 1f;
                panX = 0f;
                panY = 0f;
                resetCropRect();
                computeImageRect(getWidth(), getHeight());
                notifyZoom();
            } else if (cropModeChanged) {
                cropDragMode = CROP_MODE_NONE;
                cropResizeMask = 0;
                computeImageRect(getWidth(), getHeight());
            }
            invalidate();
        }

        void resetCropRect() {
            if (originalBmp == null || originalBmp.isRecycled()) return;
            cropRectBmp.set(0f, 0f, originalBmp.getWidth(), originalBmp.getHeight());
            cropDragMode = CROP_MODE_NONE;
            cropResizeMask = 0;
            notifyCropSize();
            invalidate();
        }

        private void notifyCropSize() {
            if (cropListener != null && !cropRectBmp.isEmpty()) {
                cropListener.onCropSizeChanged(
                        Math.max(1, Math.round(cropRectBmp.width())),
                        Math.max(1, Math.round(cropRectBmp.height())));
            }
        }

        /**
         * 应用当前裁剪框。
         * @return 1 成功裁剪；0 裁剪框与原图一致无需裁剪；-1 裁剪区域过小
         */
        int applyCrop() {
            if (released || originalBmp == null || originalBmp.isRecycled() || cropRectBmp.isEmpty()) return -1;
            int bw = originalBmp.getWidth();
            int bh = originalBmp.getHeight();
            int left = Math.max(0, Math.min(bw - 1, Math.round(cropRectBmp.left)));
            int top = Math.max(0, Math.min(bh - 1, Math.round(cropRectBmp.top)));
            int right = Math.max(left + 1, Math.min(bw, Math.round(cropRectBmp.right)));
            int bottom = Math.max(top + 1, Math.min(bh, Math.round(cropRectBmp.bottom)));
            int cw = right - left;
            int ch = bottom - top;
            if (cw < 10 || ch < 10) return -1;
            if (left == 0 && top == 0 && right == bw && bottom == bh) return 0;

            synchronized (bmpLock) {
                if (released || originalBmp == null || originalBmp.isRecycled()) return -1;
                Bitmap oldBmp = originalBmp;
                Bitmap cropped = Bitmap.createBitmap(oldBmp, left, top, cw, ch);
                offsetMasks(-left, -top);
                masks.add(MaskAction.createCrop(oldBmp, left, top));
                originalBmp = cropped;
            }
            selectedTextAction = null;
            zoomFactor = 1f;
            panX = 0f;
            panY = 0f;
            cropRectBmp.set(0f, 0f, cw, ch);
            computeImageRect(getWidth(), getHeight());
            notifyZoom();
            notifyCropSize();
            invalidate();
            return 1;
        }

        private void offsetMasks(float dx, float dy) {
            for (MaskAction m : masks) {
                if (m.type == MaskAction.TYPE_RECT && m.rect != null) {
                    m.rect.offset(dx, dy);
                } else if (m.type == MaskAction.TYPE_BRUSH && m.path != null) {
                    m.path.offset(dx, dy);
                } else if (m.type == MaskAction.TYPE_STAMP) {
                    m.cx += dx;
                    m.cy += dy;
                } else if (m.type == MaskAction.TYPE_TEXT) {
                    m.textX += dx;
                    m.textY += dy;
                }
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
                if (removed.type == MaskAction.TYPE_CROP) {
                    Bitmap toRecycle = null;
                    synchronized (bmpLock) {
                        if (removed.prevBmp != null && !removed.prevBmp.isRecycled()) {
                            toRecycle = originalBmp;
                            originalBmp = removed.prevBmp;
                            removed.prevBmp = null;
                            offsetMasks(removed.cropOffsetX, removed.cropOffsetY);
                        }
                        if (toRecycle != null && toRecycle != originalBmp && !toRecycle.isRecycled() && activeReaders == 0) {
                            toRecycle.recycle();
                        }
                    }
                    zoomFactor = 1f;
                    panX = 0f;
                    panY = 0f;
                    computeImageRect(getWidth(), getHeight());
                    notifyZoom();
                    if (currentTool == TOOL_CROP) {
                        resetCropRect();
                    }
                } else if (removed.type == MaskAction.TYPE_STAMP) {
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
            synchronized (bmpLock) {
                Bitmap earliest = null;
                for (MaskAction m : masks) {
                    if (m.type == MaskAction.TYPE_CROP && m.prevBmp != null && !m.prevBmp.isRecycled()) {
                        if (earliest == null) {
                            earliest = m.prevBmp;
                        } else if (activeReaders == 0) {
                            m.prevBmp.recycle();
                        }
                        m.prevBmp = null;
                    }
                }
                if (earliest != null) {
                    if (originalBmp != null && originalBmp != earliest && !originalBmp.isRecycled() && activeReaders == 0) {
                        originalBmp.recycle();
                    }
                    originalBmp = earliest;
                }
                masks.clear();
            }
            stampIndex = 0;
            selectedTextAction = null;
            zoomFactor = 1f;
            panX = 0f;
            panY = 0f;
            computeImageRect(getWidth(), getHeight());
            notifyZoom();
            if (currentTool == TOOL_CROP) {
                resetCropRect();
            }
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
            for (MaskAction m : masks) {
                if (m.type == MaskAction.TYPE_CROP && m.prevBmp != null && !m.prevBmp.isRecycled()) {
                    m.prevBmp.recycle();
                    m.prevBmp = null;
                }
            }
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
            int pad = MainActivity.dp(getContext(), currentTool == TOOL_CROP ? 22 : 8);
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
            canvas.clipRect(imageRect);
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

            if (currentTool == TOOL_CROP && !cropRectBmp.isEmpty()) {
                drawCropOverlay(canvas);
            }
        }

        private void updateCropViewRect() {
            cropViewRect.set(
                    imageRect.left + cropRectBmp.left * scale,
                    imageRect.top + cropRectBmp.top * scale,
                    imageRect.left + cropRectBmp.right * scale,
                    imageRect.top + cropRectBmp.bottom * scale);
        }

        private void drawCropOverlay(Canvas canvas) {
            updateCropViewRect();
            float l = cropViewRect.left;
            float t = cropViewRect.top;
            float r = cropViewRect.right;
            float b = cropViewRect.bottom;

            // 裁剪框外的图片区域压暗
            canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, t, cropDimPaint);
            canvas.drawRect(imageRect.left, b, imageRect.right, imageRect.bottom, cropDimPaint);
            canvas.drawRect(imageRect.left, t, l, b, cropDimPaint);
            canvas.drawRect(r, t, imageRect.right, b, cropDimPaint);

            // 三分参考线
            float cw = r - l;
            float ch = b - t;
            if (cw > MainActivity.dp(getContext(), 36) && ch > MainActivity.dp(getContext(), 36)) {
                canvas.drawLine(l + cw / 3f, t, l + cw / 3f, b, cropGridPaint);
                canvas.drawLine(l + cw * 2f / 3f, t, l + cw * 2f / 3f, b, cropGridPaint);
                canvas.drawLine(l, t + ch / 3f, r, t + ch / 3f, cropGridPaint);
                canvas.drawLine(l, t + ch * 2f / 3f, r, t + ch * 2f / 3f, cropGridPaint);
            }

            // 裁剪框主边框
            canvas.drawRect(cropViewRect, cropBorderPaint);

            // 四角 L 形手柄 + 四边中点条形手柄（支持拖拽四边与四角）
            float cornerLen = Math.min(MainActivity.dp(getContext(), 16), Math.min(cw, ch) * 0.35f);
            float edgeHalf = Math.min(MainActivity.dp(getContext(), 12), Math.min(cw, ch) * 0.22f);

            // 左上角
            canvas.drawLine(l, t, l + cornerLen, t, cropHandlePaint);
            canvas.drawLine(l, t, l, t + cornerLen, cropHandlePaint);
            // 右上角
            canvas.drawLine(r, t, r - cornerLen, t, cropHandlePaint);
            canvas.drawLine(r, t, r, t + cornerLen, cropHandlePaint);
            // 左下角
            canvas.drawLine(l, b, l + cornerLen, b, cropHandlePaint);
            canvas.drawLine(l, b, l, b - cornerLen, cropHandlePaint);
            // 右下角
            canvas.drawLine(r, b, r - cornerLen, b, cropHandlePaint);
            canvas.drawLine(r, b, r, b - cornerLen, cropHandlePaint);

            // 四边中点手柄
            float midX = (l + r) * 0.5f;
            float midY = (t + b) * 0.5f;
            if (cw > cornerLen * 2.6f) {
                canvas.drawLine(midX - edgeHalf, t, midX + edgeHalf, t, cropHandlePaint);
                canvas.drawLine(midX - edgeHalf, b, midX + edgeHalf, b, cropHandlePaint);
            }
            if (ch > cornerLen * 2.6f) {
                canvas.drawLine(l, midY - edgeHalf, l, midY + edgeHalf, cropHandlePaint);
                canvas.drawLine(r, midY - edgeHalf, r, midY + edgeHalf, cropHandlePaint);
            }

            // 尺寸徽章
            int pxW = Math.max(1, Math.round(cropRectBmp.width()));
            int pxH = Math.max(1, Math.round(cropRectBmp.height()));
            String dimText = pxW + " × " + pxH;
            float tw = cropBadgeTextPaint.measureText(dimText);
            float pad = MainActivity.dp(getContext(), 6);
            float boxH = MainActivity.dp(getContext(), 22);
            float bx = Math.max(8f, Math.min(l, getWidth() - tw - pad * 2 - 8f));
            float by = (t > boxH + 10f) ? (t - boxH - 6f) : (t + 8f);
            canvas.drawRoundRect(bx, by, bx + tw + pad * 2, by + boxH, 8f, 8f, cropBadgeBgPaint);
            canvas.drawText(dimText, bx + pad, by + boxH - MainActivity.dp(getContext(), 6), cropBadgeTextPaint);
        }

        private int hitTestCropEdges(float vx, float vy) {
            updateCropViewRect();
            float hit = MainActivity.dp(getContext(), 24);
            boolean inY = (vy >= cropViewRect.top - hit && vy <= cropViewRect.bottom + hit);
            boolean inX = (vx >= cropViewRect.left - hit && vx <= cropViewRect.right + hit);

            int mask = 0;
            if (inY) {
                float dl = Math.abs(vx - cropViewRect.left);
                float dr = Math.abs(vx - cropViewRect.right);
                if (dl <= hit && dl <= dr) mask |= CROP_EDGE_L;
                else if (dr <= hit) mask |= CROP_EDGE_R;
            }
            if (inX) {
                float dt = Math.abs(vy - cropViewRect.top);
                float db = Math.abs(vy - cropViewRect.bottom);
                if (dt <= hit && dt <= db) mask |= CROP_EDGE_T;
                else if (db <= hit) mask |= CROP_EDGE_B;
            }
            return mask;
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
            cropDragMode = CROP_MODE_NONE;
            cropResizeMask = 0;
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

            if (currentTool == TOOL_CROP) {
                float vx = event.getX();
                float vy = event.getY();
                switch (actionMasked) {
                    case MotionEvent.ACTION_DOWN:
                        cropDownViewX = vx;
                        cropDownViewY = vy;
                        cropResizeMask = hitTestCropEdges(vx, vy);
                        if (cropResizeMask != 0) {
                            cropDragMode = CROP_MODE_RESIZE;
                            cropDownRectBmp.set(cropRectBmp);
                            invalidate();
                            return true;
                        }
                        if (cropViewRect.contains(vx, vy)) {
                            cropDragMode = CROP_MODE_MOVE;
                            cropDownRectBmp.set(cropRectBmp);
                            invalidate();
                            return true;
                        }
                        cropDragMode = CROP_MODE_NONE;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (cropDragMode != CROP_MODE_NONE && scale > 0f) {
                            float dxBmp = (vx - cropDownViewX) / scale;
                            float dyBmp = (vy - cropDownViewY) / scale;
                            float bw = originalBmp.getWidth();
                            float bh = originalBmp.getHeight();
                            if (cropDragMode == CROP_MODE_MOVE) {
                                float w = cropDownRectBmp.width();
                                float h = cropDownRectBmp.height();
                                float nl = Math.max(0f, Math.min(bw - w, cropDownRectBmp.left + dxBmp));
                                float nt = Math.max(0f, Math.min(bh - h, cropDownRectBmp.top + dyBmp));
                                cropRectBmp.set(nl, nt, nl + w, nt + h);
                            } else if (cropDragMode == CROP_MODE_RESIZE) {
                                float minSize = Math.min(Math.min(bw, bh), Math.max(20f, 24f / Math.max(0.1f, scale)));
                                float l = cropDownRectBmp.left;
                                float t = cropDownRectBmp.top;
                                float r = cropDownRectBmp.right;
                                float b = cropDownRectBmp.bottom;
                                if ((cropResizeMask & CROP_EDGE_L) != 0) {
                                    l = Math.max(0f, Math.min(r - minSize, l + dxBmp));
                                }
                                if ((cropResizeMask & CROP_EDGE_R) != 0) {
                                    r = Math.min(bw, Math.max(l + minSize, r + dxBmp));
                                }
                                if ((cropResizeMask & CROP_EDGE_T) != 0) {
                                    t = Math.max(0f, Math.min(b - minSize, t + dyBmp));
                                }
                                if ((cropResizeMask & CROP_EDGE_B) != 0) {
                                    b = Math.min(bh, Math.max(t + minSize, b + dyBmp));
                                }
                                cropRectBmp.set(l, t, r, b);
                            }
                            notifyCropSize();
                            invalidate();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        cropDragMode = CROP_MODE_NONE;
                        cropResizeMask = 0;
                        invalidate();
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

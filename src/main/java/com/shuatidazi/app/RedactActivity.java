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
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class RedactActivity extends Activity {
    private static final int TOOL_NONE = -1;
    private static final int TOOL_RECT = 0;
    private static final int TOOL_BRUSH = 1;
    private static final int TOOL_TEXT = 2;
    private static final int TOOL_STAMP = 3;
    private static final int TOOL_CROP = 4;
    private static final int TOOL_ARROW = 5;
    private static final int TOOL_STEP = 6;
    private static final int TOOL_MOSAIC = 7;
    private static final int TOOL_HIGHLIGHT = 8;

    private static final String PREF_STAMP_COUNT = "redact_stamp_option_count";
    public static final String EXTRA_RESUME_EDIT = "resume_redact_edit";

    private static volatile boolean sessionAlive = false;
    private static volatile boolean sessionInBackground = false;

    public static boolean isBackgroundSessionActive() {
        return sessionAlive && sessionInBackground;
    }

    // 荧光高亮笔颜色（绘制时自动施加 ~37% 半透明，不遮挡原文文字）
    private static final int[] HIGHLIGHT_COLORS = {
            Color.parseColor("#FACC15"), // 荧光黄
            Color.parseColor("#4ADE80"), // 荧光绿
            Color.parseColor("#F472B6"), // 荧光粉
            Color.parseColor("#38BDF8"), // 荧光蓝
            Color.parseColor("#FB923C")  // 荧光橙
    };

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
    private static final String[] ARROW_SIZE_LABELS = {"细", "中", "粗", "特粗"};
    private static final int[] STEP_COLORS = {
            Color.parseColor("#EF4444"),
            Color.parseColor("#2563EB"),
            Color.parseColor("#16A34A"),
            Color.parseColor("#F59E0B"),
            Color.parseColor("#111827")
    };
    private static final String[] STEP_SIZE_LABELS = {"小", "中", "大"};
    private static final String[] MOSAIC_SIZE_LABELS = {"细", "中", "粗"};

    private RedactCanvasView canvasView;
    private DockToolButton btnCrop, btnRect, btnBrush, btnHighlight, btnArrow, btnStep, btnMosaic, btnText, btnStamp;
    private View cropSubBar, brushSubBar, highlightSubBar, arrowSubBar, stepSubBar, mosaicSubBar, textSubBar, stampSubBar;
    private TextView tvCropInfo, tvStepNext;
    private SeekBar brushSeek, highlightSeek, arrowSeek, mosaicSeek, textSeek;
    private final Button[] brushSizeBtns = new Button[BRUSH_SIZE_LABELS.length];
    private final View[] brushColorBtns = new View[BRUSH_COLORS.length];
    private final View[] highlightColorBtns = new View[HIGHLIGHT_COLORS.length];
    private Button btnHighlightStraight;
    private final Button[] arrowSizeBtns = new Button[ARROW_SIZE_LABELS.length];
    private final View[] arrowColorBtns = new View[TEXT_COLORS.length];
    private final Button[] stepSizeBtns = new Button[STEP_SIZE_LABELS.length];
    private final View[] stepColorBtns = new View[STEP_COLORS.length];
    private final Button[] mosaicModeBtns = new Button[2];
    private final Button[] mosaicSizeBtns = new Button[MOSAIC_SIZE_LABELS.length];
    private final Button[] textSizeBtns = new Button[TEXT_SIZE_LABELS.length];
    private final View[] textColorBtns = new View[TEXT_COLORS.length];
    private final Button[] stampLetterBtns = new Button[5];
    private Button btnStampCountMode;
    private final Button[] stampSizeBtns = new Button[3];
    private Button btnPanMode, btnZoomReset;
    private TextView tvHint;
    private UiKit.LoadingHud exportHud;
    private volatile boolean isExporting = false;
    private String ownedTempPath;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        if (!loadFromIntent(getIntent(), true)) {
            finish();
            return;
        }
        sessionAlive = true;
        sessionInBackground = false;
        PhraseDockManager.refreshEditShortcut();
    }

    private boolean loadFromIntent(Intent intent, boolean isInitial) {
        if (intent == null) return false;
        if (!isInitial && intent.getBooleanExtra(EXTRA_RESUME_EDIT, false)) {
            return true;
        }
        String localPath = intent.getStringExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH);
        Uri imageUri = intent.getData();
        if (imageUri == null) {
            imageUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        }
        if ((localPath == null || localPath.isEmpty()) && imageUri == null) {
            if (isInitial) Toast.makeText(this, "未获取到图片", Toast.LENGTH_SHORT).show();
            return false;
        }

        Bitmap bmp = loadBitmapSafely(imageUri, localPath);
        if (bmp == null) {
            if (isInitial) Toast.makeText(this, "无法读取截屏图片", Toast.LENGTH_SHORT).show();
            return false;
        }

        if (!isInitial) {
            if (ownedTempPath != null && !ownedTempPath.equals(localPath)) {
                MainActivity.deleteTempCropFileIfOwned(this, ownedTempPath);
            }
            if (canvasView != null) {
                canvasView.release();
            }
        }
        ownedTempPath = localPath;
        buildUi(bmp);
        return true;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) return;
        if (intent.getBooleanExtra(EXTRA_RESUME_EDIT, false)) {
            return;
        }
        setIntent(intent);
        loadFromIntent(intent, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        sessionInBackground = false;
        PhraseDockManager.refreshEditShortcut();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!isFinishing()) {
            sessionInBackground = true;
            PhraseDockManager.refreshEditShortcut();
        }
    }

    @Override
    public void onBackPressed() {
        confirmExitIfEdited();
    }

    private void confirmExitIfEdited() {
        if (canvasView != null && canvasView.hasEdits()) {
            UiKit.showConfirmDialog(
                    this,
                    "退出图片处理？",
                    "当前图片有未保存的标注，退出后编辑进度将被清空。",
                    "放弃并退出",
                    true,
                    this::finish);
        } else {
            finish();
        }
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
        if (isFinishing()) {
            sessionAlive = false;
            sessionInBackground = false;
            MainActivity.deleteTempCropFileIfOwned(this, ownedTempPath);
            ownedTempPath = null;
            PhraseDockManager.refreshEditShortcut();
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
                () -> runOnUiThread(this::refreshStepSubBar),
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
        btnBack.setOnClickListener(v -> confirmExitIfEdited());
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

        highlightSubBar = buildHighlightSubBar();
        highlightSubBar.setVisibility(View.GONE);
        bottomDockStack.addView(highlightSubBar, makeSubBarLp());

        arrowSubBar = buildArrowSubBar();
        arrowSubBar.setVisibility(View.GONE);
        bottomDockStack.addView(arrowSubBar, makeSubBarLp());

        stepSubBar = buildStepSubBar();
        stepSubBar.setVisibility(View.GONE);
        bottomDockStack.addView(stepSubBar, makeSubBarLp());

        mosaicSubBar = buildMosaicSubBar();
        mosaicSubBar.setVisibility(View.GONE);
        bottomDockStack.addView(mosaicSubBar, makeSubBarLp());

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
        btnHighlight = new DockToolButton(this, DockToolButton.ICON_HIGHLIGHT, "荧光", Color.parseColor("#FDE047"));
        btnArrow = new DockToolButton(this, DockToolButton.ICON_ARROW, "箭头", Color.parseColor("#E2E8F0"));
        btnStep = new DockToolButton(this, DockToolButton.ICON_STEP, "序号", Color.parseColor("#E2E8F0"));
        btnMosaic = new DockToolButton(this, DockToolButton.ICON_MOSAIC, "马赛克", Color.parseColor("#E2E8F0"));
        btnText = new DockToolButton(this, DockToolButton.ICON_TEXT, "文字", Color.parseColor("#E2E8F0"));
        btnStamp = new DockToolButton(this, DockToolButton.ICON_STAMP, "印章", Color.parseColor("#E2E8F0"));

        addDockItem(dock, btnCrop, 2);
        addDockItem(dock, btnRect, 2);
        addDockItem(dock, btnBrush, 2);
        addDockItem(dock, btnHighlight, 2);
        addDockItem(dock, btnArrow, 2);
        addDockItem(dock, btnStep, 2);
        addDockItem(dock, btnMosaic, 2);
        addDockItem(dock, btnText, 2);
        addDockItem(dock, btnStamp, 2);

        addDockDivider(dock);

        DockToolButton btnUndo = new DockToolButton(this, DockToolButton.ICON_UNDO, "撤销", Color.parseColor("#CBD5E1"));
        DockToolButton btnReset = new DockToolButton(this, DockToolButton.ICON_RESET, "重置", Color.parseColor("#CBD5E1"));
        addDockItem(dock, btnUndo, 2);
        addDockItem(dock, btnReset, 2);

        addDockDivider(dock);

        DockToolButton btnOcr = new DockToolButton(this, DockToolButton.ICON_OCR, "识字", Color.parseColor("#60A5FA"));
        DockToolButton btnAiStudio = new DockToolButton(this, DockToolButton.ICON_AI, "AI", Color.parseColor("#38BDF8"));
        DockToolButton btnPin = new DockToolButton(this, DockToolButton.ICON_PIN, "贴图", Color.parseColor("#38BDF8"));
        DockToolButton btnShare = new DockToolButton(this, DockToolButton.ICON_SHARE, "分享", Color.parseColor("#A5B4FC"));
        DockToolButton btnSaveCopy = new DockToolButton(this, DockToolButton.ICON_CONFIRM, "保存", Color.parseColor("#4ADE80"));
        addDockItem(dock, btnOcr, 2);
        addDockItem(dock, btnAiStudio, 2);
        addDockItem(dock, btnPin, 2);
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

        int savedStampCount = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).getInt(PREF_STAMP_COUNT, 4);
        canvasView.setStampOptionCount(savedStampCount == 5 ? 5 : 4);

        refreshBrushSubBar();
        refreshHighlightSubBar();
        refreshArrowSubBar();
        refreshStepSubBar();
        refreshMosaicSubBar();
        refreshTextSubBar();
        refreshStampSubBar();
        selectTool(TOOL_NONE);

        btnCrop.setOnClickListener(v -> toggleTool(TOOL_CROP));
        btnRect.setOnClickListener(v -> toggleTool(TOOL_RECT));
        btnBrush.setOnClickListener(v -> toggleTool(TOOL_BRUSH));
        btnHighlight.setOnClickListener(v -> toggleTool(TOOL_HIGHLIGHT));
        btnArrow.setOnClickListener(v -> toggleTool(TOOL_ARROW));
        btnStep.setOnClickListener(v -> toggleTool(TOOL_STEP));
        btnMosaic.setOnClickListener(v -> toggleTool(TOOL_MOSAIC));
        btnText.setOnClickListener(v -> toggleTool(TOOL_TEXT));
        btnStamp.setOnClickListener(v -> toggleTool(TOOL_STAMP));

        btnUndo.setOnClickListener(v -> canvasView.undo());
        btnReset.setOnClickListener(v -> {
            canvasView.resetAll();
            refreshStampSubBar();
            refreshStepSubBar();
            refreshTextSubBar();
        });

        btnOcr.setOnClickListener(v -> sendCurrentImageToOcr());
        btnSaveCopy.setOnClickListener(v -> exportImage(false, false));
        btnAiStudio.setOnClickListener(v -> exportImage(false, true));
        btnShare.setOnClickListener(v -> exportImage(true, false));
        btnPin.setOnClickListener(v -> pinCurrentImage());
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

    /** 连续粗细滑条：0..100，禁止外层 HorizontalScrollView 抢占横向滑动事件，支持平滑拖拽。 */
    private SeekBar makeSizeSeek(int initial, final java.util.function.IntConsumer onChange) {
        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress(initial);
        sb.setOnTouchListener((v, ev) -> {
            if (v.getParent() != null) {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                }
            }
            return false;
        });
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) {
                    onChange.accept(p);
                    if (tvHint != null) {
                        tvHint.setText("当前大小：" + p + "%");
                    }
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {
                if (s.getParent() != null) {
                    s.getParent().requestDisallowInterceptTouchEvent(true);
                }
            }
            @Override public void onStopTrackingTouch(SeekBar s) {
                if (s.getParent() != null) {
                    s.getParent().requestDisallowInterceptTouchEvent(false);
                }
            }
        });
        return sb;
    }

    private void addSizeSeek(LinearLayout row, SeekBar sb) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(140), dp(32));
        lp.rightMargin = dp(2);
        row.addView(sb, lp);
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
        if ((keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) && canvasView != null) {
            canvasView.setShiftHeld(true);
        }
        if (keyCode == KeyEvent.KEYCODE_Z && event != null && event.isCtrlPressed()
                && !event.isAltPressed() && canvasView != null) {
            canvasView.undo();
            return true;
        }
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

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if ((keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) && canvasView != null) {
            canvasView.setShiftHeld(false);
        }
        return super.onKeyUp(keyCode, event);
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

        brushSeek = makeSizeSeek(100, p -> canvasView.setBrushSizeLevel(p));
        addSizeSeek(row, brushSeek);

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

    private View buildHighlightSubBar() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setBackground(makeGlassPill(12));
        hsv.setElevation(dp(8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(6));

        btnHighlightStraight = makeMiniPillBtn("直线", "#334155", "#E2E8F0");
        btnHighlightStraight.setOnClickListener(v -> {
            canvasView.setHighlightStraight(!canvasView.isHighlightStraight());
            refreshHighlightSubBar();
            if (canvasView.getTool() == TOOL_HIGHLIGHT) {
                tvHint.setText(canvasView.isHighlightStraight()
                        ? "荧光笔 · 直线划重点模式"
                        : "荧光笔 · 半透明划重点（按住 Shift 可画直线）");
            }
        });
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
        stLp.rightMargin = dp(6);
        row.addView(btnHighlightStraight, stLp);

        highlightSeek = makeSizeSeek(55, p -> canvasView.setHighlightSizeLevel(p));
        addSizeSeek(row, highlightSeek);

        addDockDivider(row);

        for (int i = 0; i < HIGHLIGHT_COLORS.length; i++) {
            final int color = HIGHLIGHT_COLORS[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
            lp.rightMargin = (i == HIGHLIGHT_COLORS.length - 1) ? 0 : dp(7);
            swatch.setOnClickListener(v -> {
                canvasView.setHighlightColor(color);
                refreshHighlightSubBar();
            });
            highlightColorBtns[i] = swatch;
            row.addView(swatch, lp);
        }

        hsv.addView(row);
        return hsv;
    }

    private View buildArrowSubBar() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setBackground(makeGlassPill(12));
        hsv.setElevation(dp(8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(6));

        arrowSeek = makeSizeSeek(33, p -> canvasView.setArrowSizeLevel(p));
        addSizeSeek(row, arrowSeek);

        addDockDivider(row);

        for (int i = 0; i < TEXT_COLORS.length; i++) {
            final int color = TEXT_COLORS[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
            lp.rightMargin = (i == TEXT_COLORS.length - 1) ? 0 : dp(7);
            swatch.setOnClickListener(v -> {
                canvasView.setArrowColor(color);
                refreshArrowSubBar();
            });
            arrowColorBtns[i] = swatch;
            row.addView(swatch, lp);
        }

        hsv.addView(row);
        return hsv;
    }

    private View buildStepSubBar() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setBackground(makeGlassPill(12));
        hsv.setElevation(dp(8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(6));

        Button btnDec = makeMiniPillBtn("−", "#334155", "#E2E8F0");
        btnDec.setOnClickListener(v -> {
            canvasView.setStepNumber(canvasView.getStepNumber() - 1);
            refreshStepSubBar();
        });
        row.addView(btnDec, new LinearLayout.LayoutParams(dp(26), dp(26)));

        tvStepNext = new TextView(this);
        tvStepNext.setText("①");
        tvStepNext.setTextColor(Color.WHITE);
        tvStepNext.setTextSize(13f);
        tvStepNext.setTypeface(null, Typeface.BOLD);
        tvStepNext.setGravity(Gravity.CENTER);
        tvStepNext.setPadding(dp(8), 0, dp(8), 0);
        row.addView(tvStepNext, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26)));

        Button btnInc = makeMiniPillBtn("+", "#334155", "#E2E8F0");
        btnInc.setOnClickListener(v -> {
            canvasView.setStepNumber(canvasView.getStepNumber() + 1);
            refreshStepSubBar();
        });
        LinearLayout.LayoutParams incLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        incLp.rightMargin = dp(4);
        row.addView(btnInc, incLp);

        Button btnStepReset = makeMiniPillBtn("归1", "#334155", "#CBD5E1");
        btnStepReset.setOnClickListener(v -> {
            canvasView.setStepNumber(1);
            refreshStepSubBar();
        });
        row.addView(btnStepReset, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26)));

        addDockDivider(row);

        for (int i = 0; i < STEP_SIZE_LABELS.length; i++) {
            final int sIdx = i;
            Button sb = makeMiniPillBtn(STEP_SIZE_LABELS[i], i == 1 ? "#0EA5E9" : "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
            lp.rightMargin = dp(4);
            sb.setOnClickListener(v -> {
                canvasView.setStepSizeLevel(sIdx);
                refreshStepSubBar();
            });
            stepSizeBtns[i] = sb;
            row.addView(sb, lp);
        }

        addDockDivider(row);

        for (int i = 0; i < STEP_COLORS.length; i++) {
            final int color = STEP_COLORS[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
            lp.rightMargin = (i == STEP_COLORS.length - 1) ? 0 : dp(7);
            swatch.setOnClickListener(v -> {
                canvasView.setStepColor(color);
                refreshStepSubBar();
            });
            stepColorBtns[i] = swatch;
            row.addView(swatch, lp);
        }

        hsv.addView(row);
        return hsv;
    }

    private View buildMosaicSubBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(makeGlassPill(12));
        bar.setElevation(dp(8));
        bar.setPadding(dp(10), dp(6), dp(10), dp(6));

        final String[] modes = {"框选", "涂抹"};
        for (int i = 0; i < modes.length; i++) {
            final int mode = i;
            Button mb = makeMiniPillBtn(modes[i], i == 0 ? "#2563EB" : "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
            lp.rightMargin = (i == modes.length - 1) ? 0 : dp(4);
            mb.setOnClickListener(v -> {
                canvasView.setMosaicMode(mode);
                refreshMosaicSubBar();
                if (canvasView.getTool() == TOOL_MOSAIC) {
                    tvHint.setText(mode == 0 ? "马赛克 · 拖拽框选区域打码" : "马赛克 · 自由涂抹打码");
                }
            });
            mosaicModeBtns[i] = mb;
            bar.addView(mb, lp);
        }

        addDockDivider(bar);

        mosaicSeek = makeSizeSeek(50, p -> canvasView.setMosaicSizeLevel(p));
        addSizeSeek(bar, mosaicSeek);
        return bar;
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

        textSeek = makeSizeSeek(33, p -> canvasView.setTextSizeLevel(p));
        addSizeSeek(row, textSeek);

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
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setBackground(makeGlassPill(12));
        hsv.setElevation(dp(8));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(6), dp(10), dp(6));

        final String[] letters = {"A", "B", "C", "D", "E"};
        for (int i = 0; i < letters.length; i++) {
            final int idx = i;
            Button lb = makeMiniPillBtn(letters[i], i == 0 ? "#2563EB" : "#334155", "#FFFFFF");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(26));
            lp.rightMargin = dp(4);
            lb.setOnClickListener(v -> {
                if (idx == 4 && canvasView.getStampOptionCount() < 5) {
                    canvasView.setStampOptionCount(5);
                    getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).edit().putInt(PREF_STAMP_COUNT, 5).apply();
                }
                canvasView.setStampIndex(idx);
                refreshStampSubBar();
            });
            stampLetterBtns[i] = lb;
            bar.addView(lb, lp);
        }

        btnStampCountMode = makeMiniPillBtn("4项", "#475569", "#E2E8F0");
        btnStampCountMode.setOnClickListener(v -> {
            int next = (canvasView.getStampOptionCount() == 5) ? 4 : 5;
            canvasView.setStampOptionCount(next);
            getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).edit().putInt(PREF_STAMP_COUNT, next).apply();
            refreshStampSubBar();
            if (canvasView.getTool() == TOOL_STAMP) {
                tvHint.setText(next == 5 ? "印章 · 点击依次盖 A/B/C/D/E（医考五选一）" : "印章 · 点击依次盖 A/B/C/D");
            }
        });
        LinearLayout.LayoutParams mcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
        mcLp.leftMargin = dp(2);
        bar.addView(btnStampCountMode, mcLp);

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
        hsv.addView(bar);
        return hsv;
    }

    private void showTextInputDialog(final MaskAction editingAction, final float bmpX, final float bmpY) {
        LinearLayout card = UiKit.createDialogCard(this, 300);

        card.addView(UiKit.text(this, editingAction == null ? "添加文字" : "编辑文字", 15f, UiKit.textMain(this), true));

        final EditText input = UiKit.multilineInput(this, "输入文字内容...", 2);
        input.setMaxLines(5);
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
            Button btnDel = UiKit.pillButton(this, "删除", UiKit.redSoftBg(this), UiKit.redText(this), UiKit.redSoftStroke(this));
            btnDel.setOnClickListener(v -> {
                canvasView.removeAction(editingAction);
                if (dlgRef[0] != null) dlgRef[0].dismiss();
            });
            actions.addView(btnDel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        }

        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        Button btnCancel = UiKit.pillButton(this, "取消", UiKit.bgSubtle(this), UiKit.textBody(this), UiKit.border(this));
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
        btnHighlight.setSelectedState(tool == TOOL_HIGHLIGHT);
        btnArrow.setSelectedState(tool == TOOL_ARROW);
        btnStep.setSelectedState(tool == TOOL_STEP);
        btnMosaic.setSelectedState(tool == TOOL_MOSAIC);
        btnText.setSelectedState(tool == TOOL_TEXT);
        btnStamp.setSelectedState(tool == TOOL_STAMP);
        refreshPanModeBtn();

        cropSubBar.setVisibility(tool == TOOL_CROP ? View.VISIBLE : View.GONE);
        brushSubBar.setVisibility(tool == TOOL_BRUSH ? View.VISIBLE : View.GONE);
        highlightSubBar.setVisibility(tool == TOOL_HIGHLIGHT ? View.VISIBLE : View.GONE);
        arrowSubBar.setVisibility(tool == TOOL_ARROW ? View.VISIBLE : View.GONE);
        stepSubBar.setVisibility(tool == TOOL_STEP ? View.VISIBLE : View.GONE);
        mosaicSubBar.setVisibility(tool == TOOL_MOSAIC ? View.VISIBLE : View.GONE);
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
        } else if (tool == TOOL_HIGHLIGHT) {
            refreshHighlightSubBar();
            tvHint.setText(canvasView.isHighlightStraight()
                    ? "荧光笔 · 直线划重点模式"
                    : "荧光笔 · 半透明划重点（按住 Shift 可画直线）");
        } else if (tool == TOOL_ARROW) {
            refreshArrowSubBar();
            tvHint.setText("箭头 · 拖拽绘制指向箭头");
        } else if (tool == TOOL_STEP) {
            refreshStepSubBar();
            tvHint.setText("序号 · 点击依次标注 ① ② ③");
        } else if (tool == TOOL_MOSAIC) {
            refreshMosaicSubBar();
            tvHint.setText(canvasView.getMosaicMode() == 0
                    ? "马赛克 · 拖拽框选区域打码"
                    : "马赛克 · 自由涂抹打码");
        } else if (tool == TOOL_TEXT) {
            refreshTextSubBar();
            tvHint.setText("文字 · 点击添加，拖动移位");
        } else {
            refreshStampSubBar();
            tvHint.setText(canvasView.getStampOptionCount() == 5
                    ? "印章 · 点击依次盖 A/B/C/D/E（医考五选一）"
                    : "印章 · 点击依次盖 A/B/C/D");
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
        if (brushSeek != null) brushSeek.setProgress(curSize);
        int curColor = canvasView.getBrushColor();
        for (int i = 0; i < brushColorBtns.length; i++) {
            setSwatchStyle(brushColorBtns[i], BRUSH_COLORS[i], BRUSH_COLORS[i] == curColor);
        }
    }

    private void refreshHighlightSubBar() {
        if (canvasView == null) return;
        if (btnHighlightStraight != null) {
            boolean st = canvasView.isHighlightStraight();
            setBtnStyle(btnHighlightStraight, st ? "#2563EB" : "#334155", "#FFFFFF");
        }
        if (highlightSeek != null) highlightSeek.setProgress(canvasView.getHighlightSizeLevel());
        int curColor = canvasView.getHighlightColor();
        for (int i = 0; i < highlightColorBtns.length; i++) {
            setSwatchStyle(highlightColorBtns[i], HIGHLIGHT_COLORS[i], HIGHLIGHT_COLORS[i] == curColor);
        }
    }

    private void refreshArrowSubBar() {
        if (canvasView == null) return;
        int curSize = canvasView.getArrowSizeLevel();
        if (arrowSeek != null) arrowSeek.setProgress(curSize);
        int curColor = canvasView.getArrowColor();
        for (int i = 0; i < arrowColorBtns.length; i++) {
            setSwatchStyle(arrowColorBtns[i], TEXT_COLORS[i], TEXT_COLORS[i] == curColor);
        }
    }

    private void refreshStepSubBar() {
        if (canvasView == null) return;
        if (tvStepNext != null) {
            tvStepNext.setText("#" + canvasView.getStepNumber());
        }
        int curSize = canvasView.getStepSizeLevel();
        for (int i = 0; i < stepSizeBtns.length; i++) {
            setBtnStyle(stepSizeBtns[i], i == curSize ? "#0EA5E9" : "#334155", "#FFFFFF");
        }
        int curColor = canvasView.getStepColor();
        for (int i = 0; i < stepColorBtns.length; i++) {
            setSwatchStyle(stepColorBtns[i], STEP_COLORS[i], STEP_COLORS[i] == curColor);
        }
    }

    private void refreshMosaicSubBar() {
        if (canvasView == null) return;
        int curMode = canvasView.getMosaicMode();
        for (int i = 0; i < mosaicModeBtns.length; i++) {
            setBtnStyle(mosaicModeBtns[i], i == curMode ? "#2563EB" : "#334155", "#FFFFFF");
        }
        int curSize = canvasView.getMosaicSizeLevel();
        if (mosaicSeek != null) mosaicSeek.setProgress(curSize);
    }

    private void refreshTextSubBar() {
        if (canvasView == null) return;
        refreshTextSubBarFor(canvasView.getTextSizeLevel(), canvasView.getTextColor());
    }

    private void refreshTextSubBarFor(int sizeLevel, int color) {
        if (textSeek != null) textSeek.setProgress(sizeLevel);
        for (int i = 0; i < textColorBtns.length; i++) {
            setSwatchStyle(textColorBtns[i], TEXT_COLORS[i], TEXT_COLORS[i] == color);
        }
    }

    private void refreshStampSubBar() {
        if (canvasView == null) return;
        int curIdx = canvasView.getStampIndex();
        int count = canvasView.getStampOptionCount();
        for (int i = 0; i < stampLetterBtns.length; i++) {
            boolean dim = (i == 4 && count < 5);
            setBtnStyle(stampLetterBtns[i],
                    i == curIdx ? "#2563EB" : (dim ? "#1E293B" : "#334155"),
                    dim ? "#64748B" : "#FFFFFF");
        }
        if (btnStampCountMode != null) {
            btnStampCountMode.setText(count == 5 ? "5项" : "4项");
            setBtnStyle(btnStampCountMode, count == 5 ? "#0D9488" : "#475569", "#FFFFFF");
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
        static final int ICON_ARROW = 10;
        static final int ICON_STEP = 11;
        static final int ICON_MOSAIC = 12;
        static final int ICON_PIN = 13;
        static final int ICON_HIGHLIGHT = 14;
        static final int ICON_OCR = 15;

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
                case ICON_PIN: {
                    // 图钉：圆头 + 斜针
                    canvas.drawCircle(cx + s * 0.28f, cy - s * 0.45f, s * 0.38f, iconPaint);
                    path.moveTo(cx + s * 0.05f, cy - s * 0.18f);
                    path.lineTo(cx - s * 0.80f, cy + s * 0.80f);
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
                case ICON_ARROW: {
                    path.moveTo(cx - s * 0.82f, cy + s * 0.82f);
                    path.lineTo(cx + s * 0.82f, cy - s * 0.82f);
                    path.moveTo(cx + s * 0.14f, cy - s * 0.82f);
                    path.lineTo(cx + s * 0.82f, cy - s * 0.82f);
                    path.lineTo(cx + s * 0.82f, cy - s * 0.14f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                case ICON_STEP: {
                    canvas.drawCircle(cx, cy, s * 0.92f, iconPaint);
                    path.moveTo(cx - s * 0.22f, cy - s * 0.25f);
                    path.lineTo(cx + s * 0.04f, cy - s * 0.48f);
                    path.lineTo(cx + s * 0.04f, cy + s * 0.46f);
                    path.moveTo(cx - s * 0.24f, cy + s * 0.46f);
                    path.lineTo(cx + s * 0.30f, cy + s * 0.46f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                case ICON_MOSAIC: {
                    float cell = s * 0.62f;
                    float x0 = cx - cell * 1.5f;
                    float y0 = cy - cell * 1.5f;
                    iconPaint.setStyle(Paint.Style.FILL);
                    for (int rr = 0; rr < 3; rr++) {
                        for (int cc = 0; cc < 3; cc++) {
                            if ((rr + cc) % 2 == 0) {
                                iconPaint.setAlpha(230);
                            } else {
                                iconPaint.setAlpha(75);
                            }
                            canvas.drawRect(
                                    x0 + cc * cell + 0.5f,
                                    y0 + rr * cell + 0.5f,
                                    x0 + (cc + 1) * cell - 0.5f,
                                    y0 + (rr + 1) * cell - 0.5f,
                                    iconPaint);
                        }
                    }
                    iconPaint.setAlpha(255);
                    iconPaint.setStyle(Paint.Style.STROKE);
                    canvas.drawRect(x0, y0, x0 + cell * 3f, y0 + cell * 3f, iconPaint);
                    break;
                }
                case ICON_HIGHLIGHT: {
                    // 荧光马克笔斜笔头 + 底部高亮横条
                    path.moveTo(cx - s * 0.65f, cy + s * 0.45f);
                    path.lineTo(cx + s * 0.25f, cy - s * 0.78f);
                    path.lineTo(cx + s * 0.85f, cy - s * 0.30f);
                    path.lineTo(cx - s * 0.05f, cy + s * 0.90f);
                    path.close();
                    canvas.drawPath(path, iconPaint);
                    iconPaint.setStyle(Paint.Style.FILL);
                    iconPaint.setAlpha(130);
                    canvas.drawRoundRect(cx - s * 0.95f, cy + s * 0.62f, cx + s * 0.95f, cy + s * 1.02f, s * 0.18f, s * 0.18f, iconPaint);
                    iconPaint.setAlpha(255);
                    break;
                }
                case ICON_OCR: {
                    // 取景框 + 居中 T
                    float r0 = s * 0.92f;
                    float leg = s * 0.42f;
                    path.moveTo(cx - r0, cy - r0 + leg);
                    path.lineTo(cx - r0, cy - r0);
                    path.lineTo(cx - r0 + leg, cy - r0);
                    path.moveTo(cx + r0 - leg, cy - r0);
                    path.lineTo(cx + r0, cy - r0);
                    path.lineTo(cx + r0, cy - r0 + leg);
                    path.moveTo(cx - r0, cy + r0 - leg);
                    path.lineTo(cx - r0, cy + r0);
                    path.lineTo(cx - r0 + leg, cy + r0);
                    path.moveTo(cx + r0 - leg, cy + r0);
                    path.lineTo(cx + r0, cy + r0);
                    path.lineTo(cx + r0, cy + r0 - leg);
                    path.moveTo(cx - s * 0.44f, cy - s * 0.38f);
                    path.lineTo(cx + s * 0.44f, cy - s * 0.38f);
                    path.moveTo(cx, cy - s * 0.38f);
                    path.lineTo(cx, cy + s * 0.46f);
                    canvas.drawPath(path, iconPaint);
                    break;
                }
                default:
                    break;
            }

            textPaint.setColor(active ? Color.WHITE : Color.parseColor("#94A3B8"));
            if (iconType == ICON_CONFIRM || iconType == ICON_AI || iconType == ICON_SHARE
                    || iconType == ICON_PIN || iconType == ICON_OCR) {
                textPaint.setColor(active ? Color.WHITE : baseColor);
            }
            canvas.drawText(label, cx, h * 0.84f, textPaint);
        }
    }

    /** 将当前处理后的图片直接送入文字识别（OCR），打通裁剪/遮挡 -> 提字闭环 */
    private void sendCurrentImageToOcr() {
        if (isExporting) return;
        if (canvasView != null && canvasView.getTool() == TOOL_CROP) {
            canvasView.applyCrop();
            selectTool(TOOL_NONE);
        }
        isExporting = true;
        exportHud = UiKit.showLoadingHud(this, "准备识别...", null);

        new Thread(() -> {
            Bitmap finalBmp = null;
            File outFile = null;
            Exception error = null;
            try {
                finalBmp = canvasView != null ? canvasView.renderFinalBitmapSafe() : null;
                if (finalBmp == null) throw new Exception("画布已释放");
                outFile = new File(getCacheDir(), "area_crop_redact_" + System.currentTimeMillis() + ".png");
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    if (!finalBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                        throw new Exception("写入临时图片失败");
                    }
                    fos.flush();
                }
            } catch (Exception e) {
                error = e;
                if (outFile != null && outFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    outFile.delete();
                }
                outFile = null;
            } finally {
                if (finalBmp != null && !finalBmp.isRecycled()) {
                    finalBmp.recycle();
                }
            }
            final File readyFile = outFile;
            final Exception finalErr = error;
            runOnUiThread(() -> {
                isExporting = false;
                if (exportHud != null) {
                    exportHud.dismiss();
                    exportHud = null;
                }
                if (isFinishing() || isDestroyed()) return;
                if (finalErr != null || readyFile == null) {
                    Toast.makeText(this, "转 OCR 失败: " + (finalErr != null ? finalErr.getMessage() : "未知错误"), Toast.LENGTH_LONG).show();
                    return;
                }
                Intent intent = new Intent(this, MainActivity.class);
                intent.putExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH, readyFile.getAbsolutePath());
                intent.putExtra(MainActivity.EXTRA_DIRECT_OCR, true);
                startActivity(intent);
                finish();
            });
        }).start();
    }

    /** 将当前处理结果直接贴图置顶，并结束编辑页 */
    private void pinCurrentImage() {
        if (isExporting) return;
        if (canvasView != null && canvasView.getTool() == TOOL_CROP) {
            canvasView.applyCrop();
            selectTool(TOOL_NONE);
        }
        Bitmap bmp = canvasView != null ? canvasView.renderFinalBitmapSafe() : null;
        if (bmp == null) {
            Toast.makeText(this, "画布已释放", Toast.LENGTH_SHORT).show();
            return;
        }
        PinOverlayManager.pinBitmap(getApplicationContext(), bmp);
        finish();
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
                        AiTargetStore.Target aiTarget = AiTargetStore.load(RedactActivity.this);
                        AiTargetStore.launch(RedactActivity.this, aiTarget,
                                "✅ 图片已复制，去 " + aiTarget.label + " 粘贴即可！");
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
        static final int TYPE_ARROW = 5;
        static final int TYPE_STEP = 6;
        static final int TYPE_MOSAIC = 7;
        static final int TYPE_HIGHLIGHT = 8;

        final int type;
        final RectF rect;
        final Path path;
        float strokeWidth;
        float cx, cy;
        float radius;
        final String label;

        int fillColor;
        float textX, textY;
        float textSizePx;
        int textSizeLevel;
        String textContent;

        // 箭头坐标
        float x1, y1, x2, y2;

        // 序号值
        int stepNum;

        // 马赛克像素块数据（无 Bitmap 泄漏风险，支持缩放/裁剪/撤销）
        float mosaicBlockSize;
        float mosaicOffsetX, mosaicOffsetY;
        float[] mosaicCellXY;
        int[] mosaicCellColors;
        int mosaicCellCount;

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

        static MaskAction createArrow(float x1, float y1, float x2, float y2, float strokeWidth, int color) {
            MaskAction a = new MaskAction(TYPE_ARROW);
            a.x1 = x1;
            a.y1 = y1;
            a.x2 = x2;
            a.y2 = y2;
            a.strokeWidth = strokeWidth;
            a.fillColor = color;
            return a;
        }

        static MaskAction createStep(float cx, float cy, float radius, int stepNum, int color) {
            MaskAction a = new MaskAction(TYPE_STEP);
            a.cx = cx;
            a.cy = cy;
            a.radius = radius;
            a.stepNum = stepNum;
            a.fillColor = color;
            return a;
        }

        static MaskAction createMosaic(float blockSize, float[] cellXY, int[] cellColors, int cellCount) {
            MaskAction a = new MaskAction(TYPE_MOSAIC);
            a.mosaicBlockSize = blockSize;
            a.mosaicCellXY = cellXY;
            a.mosaicCellColors = cellColors;
            a.mosaicCellCount = cellCount;
            return a;
        }

        static MaskAction createHighlight(Path path, float strokeWidth, int colorWithAlpha) {
            return new MaskAction(TYPE_HIGHLIGHT, path, strokeWidth, colorWithAlpha);
        }

        private MaskAction(int type, Path path, float strokeWidth, int fillColor) {
            this.type = type;
            this.rect = null;
            this.path = path;
            this.strokeWidth = strokeWidth;
            this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
            this.fillColor = fillColor;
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
        private static final String[] LETTERS = {"A", "B", "C", "D", "E"};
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
        private final Runnable onStepChanged;
        private final TextInteractionListener textListener;
        private final ZoomChangeListener zoomListener;
        private final CropChangeListener cropListener;

        private int currentTool = TOOL_NONE;
        private boolean panMode = true;
        private int stampIndex = 0;
        private int stampOptionCount = 4;
        private int stampSizeLevel = 1;

        // 荧光高亮笔默认：荧光黄 + 半透明 + 中宽
        private int highlightColor = HIGHLIGHT_COLORS[0];
        private int highlightSizeLevel = 55;
        private boolean highlightStraight = false;
        private boolean shiftHeld = false;

        // 箭头默认：红色 + 中粗（index 1）
        private int arrowColor = TEXT_COLORS[0];
        private int arrowSizeLevel = 33;

        // 序号默认：从 1 开始，红色 + 中号
        private int stepNumber = 1;
        private int stepSizeLevel = 1;
        private int stepColor = STEP_COLORS[0];

        // 马赛克默认：框选模式(0=框选, 1=涂抹) + 中粒度(1)
        private int mosaicMode = 0;
        private int mosaicSizeLevel = 50;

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
        private int brushSizeLevel = 100;

        // 文字默认：红色 + 中号（index 1）
        private int textColor = TEXT_COLORS[0];
        private int textSizeLevel = 33;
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
        private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
        private final Paint arrowStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arrowFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mosaicPaint = new Paint();
        private final Path arrowHeadPath = new Path();

        private float downBmpX, downBmpY;
        private float downViewX, downViewY;
        private RectF activeRect;
        private Path activePath;
        private int activeBrushColor = Color.WHITE;
        private float activeBrushWidth = 36f;
        private Path activeHighlightPath;
        private int activeHighlightColor = Color.argb(95, 250, 204, 21);
        private float activeHighlightWidth = 40f;
        private boolean activeHighlightIsStraight = false;
        private float activeHighlightEndX, activeHighlightEndY;

        // 箭头拖拽实时预览
        private boolean drawingArrow = false;
        private float activeArrowX2, activeArrowY2;

        // 马赛克实时预览（框选 / 涂抹）
        private RectF activeMosaicRect;
        private float activeMosaicBlockSize = 20f;
        private float lastMosaicBx, lastMosaicBy;
        private float[] activeMosaicXY;
        private int[] activeMosaicColors;
        private int activeMosaicCount = 0;
        private final Set<Long> activeMosaicVisited = new HashSet<>();

        RedactCanvasView(Context context, Bitmap bitmap, Runnable onStampAdvanced,
                         Runnable onStepChanged,
                         TextInteractionListener textListener, ZoomChangeListener zoomListener,
                         CropChangeListener cropListener) {
            super(context);
            this.originalBmp = bitmap;
            this.onStampAdvanced = onStampAdvanced;
            this.onStepChanged = onStepChanged;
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

            highlightPaint.setStyle(Paint.Style.STROKE);
            highlightPaint.setStrokeCap(Paint.Cap.SQUARE);
            highlightPaint.setStrokeJoin(Paint.Join.ROUND);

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

            arrowStrokePaint.setStyle(Paint.Style.STROKE);
            arrowStrokePaint.setStrokeCap(Paint.Cap.ROUND);
            arrowStrokePaint.setStrokeJoin(Paint.Join.ROUND);

            arrowFillPaint.setStyle(Paint.Style.FILL);

            mosaicPaint.setStyle(Paint.Style.FILL);
            mosaicPaint.setAntiAlias(false);
        }

        int getTool() { return currentTool; }

        boolean hasEdits() { return !masks.isEmpty(); }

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
                } else if ((m.type == MaskAction.TYPE_BRUSH || m.type == MaskAction.TYPE_HIGHLIGHT) && m.path != null) {
                    m.path.offset(dx, dy);
                } else if (m.type == MaskAction.TYPE_STAMP) {
                    m.cx += dx;
                    m.cy += dy;
                } else if (m.type == MaskAction.TYPE_TEXT) {
                    m.textX += dx;
                    m.textY += dy;
                } else if (m.type == MaskAction.TYPE_ARROW) {
                    m.x1 += dx;
                    m.y1 += dy;
                    m.x2 += dx;
                    m.y2 += dy;
                } else if (m.type == MaskAction.TYPE_STEP) {
                    m.cx += dx;
                    m.cy += dy;
                } else if (m.type == MaskAction.TYPE_MOSAIC) {
                    m.mosaicOffsetX += dx;
                    m.mosaicOffsetY += dy;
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
        void setBrushSizeLevel(int level) { this.brushSizeLevel = Math.max(0, Math.min(100, level)); }

        int getBrushColor() { return brushColor; }
        void setBrushColor(int color) { this.brushColor = color; }

        int getHighlightSizeLevel() { return highlightSizeLevel; }
        void setHighlightSizeLevel(int level) { this.highlightSizeLevel = Math.max(0, Math.min(100, level)); }
        int getHighlightColor() { return highlightColor; }
        void setHighlightColor(int color) { this.highlightColor = color; }
        boolean isHighlightStraight() { return highlightStraight; }
        void setHighlightStraight(boolean straight) { this.highlightStraight = straight; }
        void setShiftHeld(boolean held) { this.shiftHeld = held; }

        int getTextSizeLevel() { return textSizeLevel; }
        void setTextSizeLevel(int level) {
            this.textSizeLevel = Math.max(0, Math.min(100, level));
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
        void setStampIndex(int idx) {
            int max = Math.max(4, Math.min(LETTERS.length, stampOptionCount));
            this.stampIndex = ((idx % max) + max) % max;
        }
        int getStampOptionCount() { return stampOptionCount; }
        void setStampOptionCount(int count) {
            this.stampOptionCount = (count == 5) ? 5 : 4;
            if (this.stampIndex >= this.stampOptionCount) {
                this.stampIndex = 0;
            }
        }

        int getStampSizeLevel() { return stampSizeLevel; }
        void setStampSizeLevel(int level) { this.stampSizeLevel = level; }

        int getArrowSizeLevel() { return arrowSizeLevel; }
        void setArrowSizeLevel(int level) { this.arrowSizeLevel = Math.max(0, Math.min(100, level)); }
        int getArrowColor() { return arrowColor; }
        void setArrowColor(int color) { this.arrowColor = color; }

        int getStepNumber() { return stepNumber; }
        void setStepNumber(int n) { this.stepNumber = Math.max(1, Math.min(99, n)); }
        int getStepSizeLevel() { return stepSizeLevel; }
        void setStepSizeLevel(int level) { this.stepSizeLevel = Math.max(0, Math.min(2, level)); }
        int getStepColor() { return stepColor; }
        void setStepColor(int color) { this.stepColor = color; }

        int getMosaicMode() { return mosaicMode; }
        void setMosaicMode(int mode) { this.mosaicMode = (mode == 1) ? 1 : 0; }
        int getMosaicSizeLevel() { return mosaicSizeLevel; }
        void setMosaicSizeLevel(int level) { this.mosaicSizeLevel = Math.max(0, Math.min(100, level)); }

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
                    stampIndex = (stampIndex + stampOptionCount - 1) % stampOptionCount;
                    if (onStampAdvanced != null) onStampAdvanced.run();
                } else if (removed.type == MaskAction.TYPE_STEP) {
                    stepNumber = Math.max(1, removed.stepNum);
                    if (onStepChanged != null) onStepChanged.run();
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
            stepNumber = 1;
            if (onStepChanged != null) onStepChanged.run();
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

        private float lerp(float a, float b, float t) { return a + (b - a) * t; }

        private float computeBrushWidthBmp() {
            if (originalBmp == null || originalBmp.isRecycled()) return 32f;
            float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float t = brushSizeLevel / 100f;
            return Math.max(lerp(4f, 36f, t), baseDim * lerp(0.005f, 0.046f, t));
        }

        private float computeHighlightWidthBmp() {
            if (originalBmp == null || originalBmp.isRecycled()) return 38f;
            float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float t = highlightSizeLevel / 100f;
            return Math.max(lerp(12f, 54f, t), baseDim * lerp(0.014f, 0.064f, t));
        }

        private static int toHighlighterColor(int rgbColor) {
            return Color.argb(85, Color.red(rgbColor), Color.green(rgbColor), Color.blue(rgbColor));
        }

        private float computeTextSizePx(int level) {
            if (originalBmp == null || originalBmp.isRecycled()) return 36f;
            float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float t = Math.max(0, Math.min(100, level)) / 100f;
            // 0..33 对应原"小→中"，33..100 延伸到"特大"以上
            return Math.max(lerp(18f, 64f, t), baseDim * lerp(0.022f, 0.084f, t));
        }

        private float computeStampRadius() {
            float minDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float factor = (stampSizeLevel == 0) ? 0.028f : (stampSizeLevel == 2 ? 0.056f : 0.041f);
            return Math.max(18f, minDim * factor);
        }

        private float computeArrowStrokeBmp() {
            if (originalBmp == null || originalBmp.isRecycled()) return 8f;
            float baseDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float t = arrowSizeLevel / 100f;
            return Math.max(lerp(3f, 18f, t), baseDim * lerp(0.003f, 0.020f, t));
        }

        private float computeStepRadius() {
            if (originalBmp == null || originalBmp.isRecycled()) return 26f;
            float minDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float factor = (stepSizeLevel == 0) ? 0.024f : (stepSizeLevel == 2 ? 0.048f : 0.035f);
            return Math.max(16f, minDim * factor);
        }

        private float computeMosaicBlockSize() {
            if (originalBmp == null || originalBmp.isRecycled()) return 20f;
            float minDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float t = mosaicSizeLevel / 100f;
            return Math.max(lerp(8f, 30f, t), minDim * lerp(0.010f, 0.034f, t));
        }

        private MaskAction buildRectMosaicAction(RectF rect) {
            Bitmap src = originalBmp;
            if (src == null || src.isRecycled()) return null;
            int bw = src.getWidth();
            int bh = src.getHeight();
            float baseBlock = computeMosaicBlockSize();
            float area = Math.max(1f, rect.width() * rect.height());
            float block = Math.max(baseBlock, (float) Math.sqrt(area / 3600f));
            int c0 = Math.max(0, (int) Math.floor(rect.left / block));
            int r0 = Math.max(0, (int) Math.floor(rect.top / block));
            int c1 = Math.min((int) Math.ceil(bw / block) - 1, (int) Math.floor(rect.right / block));
            int r1 = Math.min((int) Math.ceil(bh / block) - 1, (int) Math.floor(rect.bottom / block));
            if (c1 < c0 || r1 < r0) return null;
            int total = (c1 - c0 + 1) * (r1 - r0 + 1);
            float[] xy = new float[total * 2];
            int[] colors = new int[total];
            int count = 0;
            for (int row = r0; row <= r1; row++) {
                float y = row * block;
                int sy = Math.max(0, Math.min(bh - 1, Math.round(y + block * 0.5f)));
                for (int col = c0; col <= c1; col++) {
                    float x = col * block;
                    int sx = Math.max(0, Math.min(bw - 1, Math.round(x + block * 0.5f)));
                    xy[count * 2] = x;
                    xy[count * 2 + 1] = y;
                    colors[count] = src.getPixel(sx, sy);
                    count++;
                }
            }
            if (count == 0) return null;
            return MaskAction.createMosaic(block, xy, colors, count);
        }

        private void appendMosaicBrushAt(float bx, float by) {
            Bitmap src = originalBmp;
            if (src == null || src.isRecycled() || activeMosaicBlockSize <= 0f) return;
            if (activeMosaicCount >= 5000) return;
            int bw = src.getWidth();
            int bh = src.getHeight();
            float block = activeMosaicBlockSize;
            float brushRadius = block * 1.15f;
            int c0 = Math.max(0, (int) Math.floor((bx - brushRadius) / block));
            int c1 = Math.min((int) Math.ceil(bw / block) - 1, (int) Math.floor((bx + brushRadius) / block));
            int r0 = Math.max(0, (int) Math.floor((by - brushRadius) / block));
            int r1 = Math.min((int) Math.ceil(bh / block) - 1, (int) Math.floor((by + brushRadius) / block));
            float rSq = (brushRadius + block * 0.4f) * (brushRadius + block * 0.4f);
            for (int row = r0; row <= r1; row++) {
                float cy = (row + 0.5f) * block;
                float dy = cy - by;
                for (int col = c0; col <= c1; col++) {
                    if (activeMosaicCount >= 5000) return;
                    float cx = (col + 0.5f) * block;
                    float dx = cx - bx;
                    if (dx * dx + dy * dy > rSq) continue;
                    long key = (((long) row) << 32) | (col & 0xFFFFFFFFL);
                    if (!activeMosaicVisited.add(key)) continue;
                    if (activeMosaicXY == null || activeMosaicCount * 2 + 2 > activeMosaicXY.length) {
                        int newCap = (activeMosaicColors == null) ? 256 : Math.min(5000, activeMosaicColors.length * 2);
                        activeMosaicXY = (activeMosaicXY == null) ? new float[newCap * 2] : Arrays.copyOf(activeMosaicXY, newCap * 2);
                        activeMosaicColors = (activeMosaicColors == null) ? new int[newCap] : Arrays.copyOf(activeMosaicColors, newCap);
                    }
                    int sx = Math.max(0, Math.min(bw - 1, Math.round(cx)));
                    int sy = Math.max(0, Math.min(bh - 1, Math.round(cy)));
                    activeMosaicXY[activeMosaicCount * 2] = col * block;
                    activeMosaicXY[activeMosaicCount * 2 + 1] = row * block;
                    activeMosaicColors[activeMosaicCount] = src.getPixel(sx, sy);
                    activeMosaicCount++;
                }
            }
        }

        private void appendMosaicBrushSegment(float x0, float y0, float x1, float y1) {
            float dx = x1 - x0;
            float dy = y1 - y0;
            float dist = (float) Math.hypot(dx, dy);
            float step = Math.max(4f, activeMosaicBlockSize * 0.5f);
            int steps = Math.max(1, (int) Math.ceil(dist / step));
            for (int i = 1; i <= steps; i++) {
                float t = (float) i / steps;
                appendMosaicBrushAt(x0 + dx * t, y0 + dy * t);
            }
        }

        private void drawArrow(Canvas c, float x1, float y1, float x2, float y2, float strokeW, int color) {
            float dx = x2 - x1;
            float dy = y2 - y1;
            float len = (float) Math.hypot(dx, dy);
            if (len < 1f) return;
            float ux = dx / len;
            float uy = dy / len;
            float headLen = Math.min(len * 0.55f, Math.max(strokeW * 3.8f, 22f));
            float headHalfW = headLen * 0.44f;
            float shaftEndX = x2 - ux * headLen * 0.72f;
            float shaftEndY = y2 - uy * headLen * 0.72f;

            // 渐粗箭头：尾端细、靠近箭头处粗，整体用一个填充多边形绘制
            float baseX = x2 - ux * headLen;
            float baseY = y2 - uy * headLen;
            float perpX = -uy;
            float perpY = ux;
            float tailHalf = Math.max(0.6f, strokeW * 0.12f);
            float neckHalf = strokeW * 0.55f;
            float headHalf = Math.max(headHalfW, neckHalf * 1.6f);
            float sx = shaftEndX, sy = shaftEndY;

            arrowHeadPath.reset();
            arrowHeadPath.moveTo(x1 + perpX * tailHalf, y1 + perpY * tailHalf);
            arrowHeadPath.lineTo(sx + perpX * neckHalf, sy + perpY * neckHalf);
            arrowHeadPath.lineTo(baseX + perpX * headHalf, baseY + perpY * headHalf);
            arrowHeadPath.lineTo(x2, y2);
            arrowHeadPath.lineTo(baseX - perpX * headHalf, baseY - perpY * headHalf);
            arrowHeadPath.lineTo(sx - perpX * neckHalf, sy - perpY * neckHalf);
            arrowHeadPath.lineTo(x1 - perpX * tailHalf, y1 - perpY * tailHalf);
            arrowHeadPath.close();

            arrowFillPaint.setColor(color);
            c.drawPath(arrowHeadPath, arrowFillPaint);
        }

        private void drawMosaicCells(Canvas c, float blockSize, float offsetX, float offsetY,
                                     float[] xy, int[] colors, int count) {
            if (xy == null || colors == null || count <= 0) return;
            float pad = 0.5f;
            for (int i = 0; i < count; i++) {
                float x = xy[i * 2] + offsetX;
                float y = xy[i * 2 + 1] + offsetY;
                mosaicPaint.setColor(colors[i]);
                c.drawRect(x, y, x + blockSize + pad, y + blockSize + pad, mosaicPaint);
            }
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
            } else if (m.type == MaskAction.TYPE_HIGHLIGHT) {
                highlightPaint.setColor(m.fillColor);
                highlightPaint.setStrokeWidth(m.strokeWidth);
                c.drawPath(m.path, highlightPaint);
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
            } else if (m.type == MaskAction.TYPE_ARROW) {
                drawArrow(c, m.x1, m.y1, m.x2, m.y2, m.strokeWidth, m.fillColor);
            } else if (m.type == MaskAction.TYPE_STEP) {
                fillPaint.setColor(m.fillColor);
                c.drawCircle(m.cx, m.cy, m.radius, fillPaint);
                stampBorderPaint.setColor(Color.WHITE);
                stampBorderPaint.setStrokeWidth(Math.max(2f, m.radius * 0.12f));
                c.drawCircle(m.cx, m.cy, m.radius, stampBorderPaint);
                String numStr = String.valueOf(m.stepNum);
                stampTextPaint.setColor(Color.WHITE);
                stampTextPaint.setTextSize(m.radius * (numStr.length() > 1 ? 1.02f : 1.26f));
                Paint.FontMetrics fm = stampTextPaint.getFontMetrics();
                float textY = m.cy - (fm.ascent + fm.descent) / 2f;
                c.drawText(numStr, m.cx, textY, stampTextPaint);
            } else if (m.type == MaskAction.TYPE_MOSAIC) {
                drawMosaicCells(c, m.mosaicBlockSize, m.mosaicOffsetX, m.mosaicOffsetY,
                        m.mosaicCellXY, m.mosaicCellColors, m.mosaicCellCount);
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
            if (activeHighlightPath != null) {
                highlightPaint.setColor(activeHighlightColor);
                highlightPaint.setStrokeWidth(activeHighlightWidth);
                if (activeHighlightIsStraight) {
                    canvas.drawLine(downBmpX, downBmpY, activeHighlightEndX, activeHighlightEndY, highlightPaint);
                } else {
                    canvas.drawPath(activeHighlightPath, highlightPaint);
                }
            }
            if (drawingArrow) {
                drawArrow(canvas, downBmpX, downBmpY, activeArrowX2, activeArrowY2,
                        computeArrowStrokeBmp(), arrowColor);
            }
            if (activeMosaicRect != null) {
                previewFillPaint.setColor(Color.parseColor("#551E293B"));
                previewBorderPaint.setColor(Color.parseColor("#38BDF8"));
                canvas.drawRect(activeMosaicRect, previewFillPaint);
                previewBorderPaint.setStrokeWidth(Math.max(2f, 3f / scale));
                canvas.drawRect(activeMosaicRect, previewBorderPaint);
            }
            if (activeMosaicCount > 0) {
                drawMosaicCells(canvas, activeMosaicBlockSize, 0f, 0f,
                        activeMosaicXY, activeMosaicColors, activeMosaicCount);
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
            activeHighlightPath = null;
            drawingArrow = false;
            activeMosaicRect = null;
            activeMosaicCount = 0;
            activeMosaicVisited.clear();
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
                    stampIndex = (stampIndex + 1) % stampOptionCount;
                    if (onStampAdvanced != null) onStampAdvanced.run();
                    invalidate();
                }
                return true;
            }

            if (currentTool == TOOL_STEP) {
                if (event.getAction() == MotionEvent.ACTION_UP) {
                    float radius = computeStepRadius();
                    masks.add(MaskAction.createStep(bx, by, radius, stepNumber, stepColor));
                    stepNumber = Math.min(99, stepNumber + 1);
                    if (onStepChanged != null) onStepChanged.run();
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
                    } else if (currentTool == TOOL_HIGHLIGHT) {
                        activeHighlightColor = toHighlighterColor(highlightColor);
                        activeHighlightWidth = computeHighlightWidthBmp();
                        boolean metaShift = (event.getMetaState() & KeyEvent.META_SHIFT_ON) != 0;
                        activeHighlightIsStraight = highlightStraight || shiftHeld || metaShift;
                        activeHighlightEndX = bx;
                        activeHighlightEndY = by;
                        activeHighlightPath = new Path();
                        activeHighlightPath.moveTo(bx, by);
                        activeHighlightPath.lineTo(bx + 0.1f, by + 0.1f);
                    } else if (currentTool == TOOL_ARROW) {
                        drawingArrow = true;
                        activeArrowX2 = bx;
                        activeArrowY2 = by;
                    } else if (currentTool == TOOL_MOSAIC) {
                        if (mosaicMode == 0) {
                            activeMosaicRect = new RectF(bx, by, bx, by);
                        } else {
                            activeMosaicBlockSize = computeMosaicBlockSize();
                            activeMosaicCount = 0;
                            activeMosaicVisited.clear();
                            lastMosaicBx = bx;
                            lastMosaicBy = by;
                            appendMosaicBrushAt(bx, by);
                        }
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
                    } else if (currentTool == TOOL_HIGHLIGHT && activeHighlightPath != null) {
                        boolean metaShift = (event.getMetaState() & KeyEvent.META_SHIFT_ON) != 0;
                        if (highlightStraight || shiftHeld || metaShift) {
                            activeHighlightIsStraight = true;
                            // 接近水平时自动磁吸水平直线，划重点更整齐
                            float dx = bx - downBmpX;
                            float dy = by - downBmpY;
                            if (Math.abs(dx) > Math.abs(dy) * 2.2f) {
                                activeHighlightEndX = bx;
                                activeHighlightEndY = downBmpY;
                            } else if (Math.abs(dy) > Math.abs(dx) * 2.2f) {
                                activeHighlightEndX = downBmpX;
                                activeHighlightEndY = by;
                            } else {
                                activeHighlightEndX = bx;
                                activeHighlightEndY = by;
                            }
                        } else {
                            activeHighlightPath.lineTo(bx, by);
                        }
                    } else if (currentTool == TOOL_ARROW && drawingArrow) {
                        activeArrowX2 = bx;
                        activeArrowY2 = by;
                    } else if (currentTool == TOOL_MOSAIC) {
                        if (mosaicMode == 0 && activeMosaicRect != null) {
                            activeMosaicRect.set(
                                    Math.min(downBmpX, bx),
                                    Math.min(downBmpY, by),
                                    Math.max(downBmpX, bx),
                                    Math.max(downBmpY, by));
                        } else if (mosaicMode == 1) {
                            appendMosaicBrushSegment(lastMosaicBx, lastMosaicBy, bx, by);
                            lastMosaicBx = bx;
                            lastMosaicBy = by;
                        }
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
                    } else if (currentTool == TOOL_HIGHLIGHT && activeHighlightPath != null) {
                        if (activeHighlightIsStraight) {
                            Path straight = new Path();
                            straight.moveTo(downBmpX, downBmpY);
                            straight.lineTo(activeHighlightEndX, activeHighlightEndY);
                            masks.add(MaskAction.createHighlight(straight, activeHighlightWidth, activeHighlightColor));
                        } else {
                            masks.add(MaskAction.createHighlight(activeHighlightPath, activeHighlightWidth, activeHighlightColor));
                        }
                        activeHighlightPath = null;
                        activeHighlightIsStraight = false;
                    } else if (currentTool == TOOL_ARROW && drawingArrow) {
                        float distView = (float) Math.hypot(activeArrowX2 - downBmpX, activeArrowY2 - downBmpY) * scale;
                        if (distView >= 8f) {
                            masks.add(MaskAction.createArrow(
                                    downBmpX, downBmpY, activeArrowX2, activeArrowY2,
                                    computeArrowStrokeBmp(), arrowColor));
                        }
                        drawingArrow = false;
                    } else if (currentTool == TOOL_MOSAIC) {
                        if (mosaicMode == 0 && activeMosaicRect != null) {
                            if (activeMosaicRect.width() * scale >= 6f && activeMosaicRect.height() * scale >= 6f) {
                                MaskAction m = buildRectMosaicAction(activeMosaicRect);
                                if (m != null) masks.add(m);
                            }
                            activeMosaicRect = null;
                        } else if (mosaicMode == 1 && activeMosaicCount > 0) {
                            float[] xyCopy = Arrays.copyOf(activeMosaicXY, activeMosaicCount * 2);
                            int[] colCopy = Arrays.copyOf(activeMosaicColors, activeMosaicCount);
                            masks.add(MaskAction.createMosaic(activeMosaicBlockSize, xyCopy, colCopy, activeMosaicCount));
                            activeMosaicCount = 0;
                            activeMosaicVisited.clear();
                        }
                    }
                    invalidate();
                    return true;
                default:
                    return false;
            }
        }
    }
}

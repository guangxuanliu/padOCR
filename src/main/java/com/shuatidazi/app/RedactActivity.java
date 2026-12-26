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

import com.shuatidazi.app.core.AppExecutors;
import com.shuatidazi.app.core.BitmapDecodeUtils;
import com.shuatidazi.app.core.CrashReporter;
import com.shuatidazi.app.core.UiUtils;
import com.shuatidazi.app.redact.DockToolButton;
import com.shuatidazi.app.redact.MaskAction;
import com.shuatidazi.app.redact.RedactCanvasView;
import com.shuatidazi.app.redact.RedactExporter;
import com.shuatidazi.app.redact.SaveNameDialog;

import java.io.File;

import static com.shuatidazi.app.redact.RedactTools.*;

public class RedactActivity extends Activity {
    private static final String PREF_STAMP_COUNT = "redact_stamp_option_count";
    public static final String EXTRA_RESUME_EDIT = "resume_redact_edit";

    private static volatile boolean sessionAlive = false;
    private static volatile boolean sessionInBackground = false;

    public static boolean isBackgroundSessionActive() {
        return sessionAlive && sessionInBackground;
    }

    private RedactCanvasView canvasView;
    private DockToolButton btnCrop, btnRect, btnBrush, btnHighlight, btnArrow, btnStep, btnMosaic, btnText, btnStamp, btnAiStudio;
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
    private UiKit.LoadingHud loadHud;
    private int loadSeq = 0;
    private volatile boolean isExporting = false;
    private String ownedTempPath;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReporter.install(this);
        UiKit.syncRecentsVisibility(this);
        if (!loadFromIntent(getIntent(), true)) {
            finish();
            return;
        }
        sessionAlive = true;
        sessionInBackground = false;
        PhraseDockManager.refreshEditShortcut();
    }

    private boolean loadFromIntent(Intent intent, final boolean isInitial) {
        if (intent == null) return false;
        if (!isInitial && intent.getBooleanExtra(EXTRA_RESUME_EDIT, false)) {
            return true;
        }
        final String localPath = intent.getStringExtra(MainActivity.EXTRA_LOCAL_IMAGE_PATH);
        Uri tmpUri = intent.getData();
        if (tmpUri == null) {
            tmpUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        }
        final Uri imageUri = tmpUri;
        if ((localPath == null || localPath.isEmpty()) && imageUri == null) {
            if (isInitial) Toast.makeText(this, "未获取到图片", Toast.LENGTH_SHORT).show();
            return false;
        }

        if (isInitial) {
            View placeholder = new View(this);
            placeholder.setBackgroundColor(Color.parseColor("#141820"));
            setContentView(placeholder);
        }

        final int mySeq = ++loadSeq;
        if (loadHud != null) {
            loadHud.dismiss();
            loadHud = null;
        }
        final UiKit.LoadingHud hud = UiKit.showLoadingHud(this, "加载图片...", null);
        loadHud = hud;

        final Context appCtx = getApplicationContext();
        AppExecutors.runIo(() -> {
            Bitmap bmp = (localPath != null && !localPath.isEmpty())
                    ? BitmapDecodeUtils.decodeSampledFromFile(localPath, 2400, 16000, 24_000_000L)
                    : BitmapDecodeUtils.decodeSampledFromUri(appCtx, imageUri, 2400, 16000, 24_000_000L);
            runOnUiThread(() -> {
                if (mySeq != loadSeq) {
                    if (bmp != null && !bmp.isRecycled()) bmp.recycle();
                    return;
                }
                if (loadHud == hud) {
                    hud.dismiss();
                    loadHud = null;
                }
                if (isFinishing() || isDestroyed()) {
                    if (bmp != null && !bmp.isRecycled()) bmp.recycle();
                    return;
                }
                if (bmp == null) {
                    Toast.makeText(RedactActivity.this, "无法读取截屏图片", Toast.LENGTH_SHORT).show();
                    if (isInitial) finish();
                    return;
                }
                if (!isInitial) {
                    if (ownedTempPath != null && !ownedTempPath.equals(localPath)) {
                        MainActivity.deleteTempCropFileIfOwned(RedactActivity.this, ownedTempPath);
                    }
                    if (canvasView != null) {
                        canvasView.release();
                    }
                }
                ownedTempPath = localPath;
                buildUi(bmp);
            });
        });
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
        UiKit.syncRecentsVisibility(this);
        sessionInBackground = false;
        if (btnAiStudio != null) {
            btnAiStudio.setLabel(AiTargetStore.formatDockLabel(AiTargetStore.load(this)));
        }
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
        loadSeq++;
        if (loadHud != null) {
            loadHud.dismiss();
            loadHud = null;
        }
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

    private void buildUi(Bitmap bmp) {
        // 仿 PixPin 全画布沉浸式布局：画布铺满屏幕，顶部极简状态/缩放，底部悬浮紧凑工具坞
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#141820"));

        canvasView = new RedactCanvasView(this, bmp,
                () -> runOnUiThread(this::refreshStampSubBar),
                () -> runOnUiThread(this::refreshStepSubBar),
                new RedactCanvasView.TextInteractionListener() {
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
        btnAiStudio = new DockToolButton(
                this,
                DockToolButton.ICON_AI,
                AiTargetStore.formatDockLabel(AiTargetStore.load(this)),
                Color.parseColor("#38BDF8"));
        DockToolButton btnPin = new DockToolButton(this, DockToolButton.ICON_PIN, "贴图", Color.parseColor("#38BDF8"));
        DockToolButton btnShare = new DockToolButton(this, DockToolButton.ICON_SHARE, "分享", Color.parseColor("#A5B4FC"));
        DockToolButton btnSaveAs = new DockToolButton(this, DockToolButton.ICON_SAVE_AS, "另存", Color.parseColor("#FBBF24"));
        DockToolButton btnSaveCopy = new DockToolButton(this, DockToolButton.ICON_CONFIRM, "保存", Color.parseColor("#4ADE80"));
        addDockItem(dock, btnOcr, 2);
        LinearLayout.LayoutParams aiLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        aiLp.rightMargin = dp(2);
        dock.addView(btnAiStudio, aiLp);
        addDockItem(dock, btnPin, 2);
        addDockItem(dock, btnShare, 2);
        addDockItem(dock, btnSaveAs, 2);
        addDockItem(dock, btnSaveCopy, 0);

        dockScroll.addView(dock);
        bottomDockStack.addView(dockScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams stackLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stackLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        root.addView(bottomDockStack, stackLp);

        final Runnable syncCanvasInsets = () -> {
            if (canvasView == null) return;
            int topInset = Math.max(0, topOverlay.getBottom());
            int bottomInset = Math.max(0, root.getHeight() - bottomDockStack.getTop());
            canvasView.setOverlayInsets(topInset, bottomInset);
        };
        final View.OnLayoutChangeListener insetListener =
                (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> syncCanvasInsets.run();
        root.addOnLayoutChangeListener(insetListener);
        topOverlay.addOnLayoutChangeListener(insetListener);
        bottomDockStack.addOnLayoutChangeListener(insetListener);

        setContentView(root);
        root.post(syncCanvasInsets);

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
        btnSaveAs.setOnClickListener(v -> promptSaveAs());
        btnSaveCopy.setOnClickListener(v -> exportImage(false, null));
        btnAiStudio.setOnClickListener(v -> exportImage(false, AiTargetStore.load(this)));
        btnAiStudio.setOnLongClickListener(v -> {
            AiTargetDialogs.showPickerDialog(
                    this,
                    "🚀 发送图片到 AI（并设为默认）",
                    chosen -> {
                        if (btnAiStudio != null) {
                            btnAiStudio.setLabel(AiTargetStore.formatDockLabel(chosen));
                        }
                        exportImage(false, chosen);
                    },
                    null);
            return true;
        });
        btnShare.setOnClickListener(v -> exportImage(true, null));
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
        if (keyCode == KeyEvent.KEYCODE_S && event != null && event.isCtrlPressed()
                && !event.isAltPressed()) {
            if (event.isShiftPressed()) {
                promptSaveAs();
            } else {
                exportImage(false, null);
            }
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
        cropSubBar.setVisibility(tool == TOOL_CROP ? View.VISIBLE : View.GONE);
        brushSubBar.setVisibility(tool == TOOL_BRUSH ? View.VISIBLE : View.GONE);
        highlightSubBar.setVisibility(tool == TOOL_HIGHLIGHT ? View.VISIBLE : View.GONE);
        arrowSubBar.setVisibility(tool == TOOL_ARROW ? View.VISIBLE : View.GONE);
        stepSubBar.setVisibility(tool == TOOL_STEP ? View.VISIBLE : View.GONE);
        mosaicSubBar.setVisibility(tool == TOOL_MOSAIC ? View.VISIBLE : View.GONE);
        textSubBar.setVisibility(tool == TOOL_TEXT ? View.VISIBLE : View.GONE);
        stampSubBar.setVisibility(tool == TOOL_STAMP ? View.VISIBLE : View.GONE);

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


    /** 将当前处理后的图片直接送入文字识别（OCR），打通裁剪/遮挡 -> 提字闭环 */
    private void sendCurrentImageToOcr() {
        if (isExporting) return;
        if (canvasView != null && canvasView.getTool() == TOOL_CROP) {
            canvasView.applyCrop();
            selectTool(TOOL_NONE);
        }
        isExporting = true;
        exportHud = UiKit.showLoadingHud(this, "准备识别...", null);

        AppExecutors.runIo(() -> {
            Bitmap finalBmp = null;
            File outFile = null;
            Exception error = null;
            try {
                finalBmp = canvasView != null ? canvasView.renderFinalBitmapSafe() : null;
                if (finalBmp == null) throw new Exception("画布已释放");
                outFile = RedactExporter.writeTempOcrPng(RedactActivity.this, finalBmp);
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
        });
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

    private void promptSaveAs() {
        if (isExporting) return;
        if (canvasView != null && canvasView.getTool() == TOOL_CROP) {
            canvasView.applyCrop();
            selectTool(TOOL_NONE);
        }
        SaveNameDialog.show(this, null, (customName, appendTimestamp, stampHeader) ->
                exportImageWithOptions(false, null, customName, appendTimestamp, stampHeader));
    }

    private void exportImage(final boolean shareToApps, final AiTargetStore.Target aiTarget) {
        exportImageWithOptions(shareToApps, aiTarget, null, true, false);
    }

    private void exportImageWithOptions(final boolean shareToApps, final AiTargetStore.Target aiTarget,
                                        final String customName, final boolean appendTimestamp,
                                        final boolean stampHeader) {
        if (isExporting) return;
        if (canvasView != null && canvasView.getTool() == TOOL_CROP) {
            canvasView.applyCrop();
            selectTool(TOOL_NONE);
        }
        isExporting = true;

        exportHud = UiKit.showLoadingHud(this, "正在保存图片...", null);

        AppExecutors.runIo(() -> {
            Bitmap finalBmp = null;
            RedactExporter.SaveResult saved = null;
            Exception error = null;
            try {
                finalBmp = canvasView.renderFinalBitmapSafe();
                if (finalBmp == null) {
                    throw new Exception("画布已释放");
                }
                saved = RedactExporter.saveBitmapToGalleryWithOptions(
                        RedactActivity.this, finalBmp, customName, appendTimestamp, stampHeader);
            } catch (Exception e) {
                error = e;
            } finally {
                if (finalBmp != null && !finalBmp.isRecycled()) {
                    finalBmp.recycle();
                }
            }

            final RedactExporter.SaveResult finalRes = saved;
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
                if (finalRes == null || finalRes.uri == null) {
                    Toast.makeText(RedactActivity.this, "保存图片失败", Toast.LENGTH_LONG).show();
                    return;
                }

                Uri resultUri = finalRes.uri;
                if (shareToApps) {
                    Toast.makeText(RedactActivity.this, "✅ 已保存图片", Toast.LENGTH_SHORT).show();
                    RedactExporter.launchSystemImageShare(RedactActivity.this, resultUri);
                } else if (aiTarget != null) {
                    RedactExporter.launchAiImageShare(RedactActivity.this, resultUri, aiTarget);
                } else {
                    copyImageUriToClipboard(RedactActivity.this, resultUri);
                    String tip = (customName != null && !customName.trim().isEmpty())
                            ? "✅ 已保存并复制：" + finalRes.displayName
                            : "✅ 已保存到相册并复制图片到剪贴板";
                    Toast.makeText(RedactActivity.this, tip, Toast.LENGTH_LONG).show();
                }
                finish();
            });
        });
    }

    public static void copyImageUriToClipboard(Context context, Uri uri) {
        RedactExporter.copyImageUriToClipboard(context, uri);
    }

    private Uri saveBitmapToGallery(Bitmap bitmap) throws Exception {
        return RedactExporter.saveBitmapToGallery(this, bitmap);
    }

    public static Uri saveBitmapToGallery(Context context, Bitmap bitmap) throws Exception {
        return RedactExporter.saveBitmapToGallery(context, bitmap);
    }

    private int dp(int v) {
        return UiUtils.dp(this, v);
    }

}

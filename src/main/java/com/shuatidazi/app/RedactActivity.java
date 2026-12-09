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
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class RedactActivity extends Activity {
    private static final int TOOL_RECT = 0;
    private static final int TOOL_BRUSH = 1;
    private static final int TOOL_STAMP = 2;
    private static final int TOOL_LOCAL_DECOLOR = 3;

    private RedactCanvasView canvasView;
    private Button btnRect, btnBrush, btnStamp, btnLocalDecolor, btnDecolor;
    private LinearLayout stampSubBar;
    private final Button[] stampLetterBtns = new Button[4];
    private final Button[] stampSizeBtns = new Button[3];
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
            int maxSide = 2400;
            int w = raw.getWidth();
            int h = raw.getHeight();
            if (w > maxSide || h > maxSide) {
                float ratio = Math.min((float) maxSide / w, (float) maxSide / h);
                Bitmap scaled = Bitmap.createScaledBitmap(raw, Math.round(w * ratio), Math.round(h * ratio), true);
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

        btnRect = makeTopBtn("⬜遮框", "#3B82F6", "#FFFFFF");
        btnBrush = makeTopBtn("🖌️涂笔", "#334155", "#E2E8F0");
        btnStamp = makeTopBtn("🔤印章", "#334155", "#E2E8F0");
        btnLocalDecolor = makeTopBtn("🌈局消", "#334155", "#E2E8F0");
        btnDecolor = makeTopBtn("✨全消", "#334155", "#E2E8F0");
        Button btnUndo = makeTopBtn("↩撤销", "#334155", "#E2E8F0");
        Button btnReset = makeTopBtn("重置", "#334155", "#E2E8F0");

        addWeighted(topBar, btnRect, 1f, 4);
        addWeighted(topBar, btnBrush, 1f, 4);
        addWeighted(topBar, btnStamp, 1f, 4);
        addWeighted(topBar, btnLocalDecolor, 1f, 4);
        addWeighted(topBar, btnDecolor, 1f, 4);
        addWeighted(topBar, btnUndo, 0.9f, 4);
        addWeighted(topBar, btnReset, 0.72f, 0);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        stampSubBar = new LinearLayout(this);
        stampSubBar.setOrientation(LinearLayout.HORIZONTAL);
        stampSubBar.setGravity(Gravity.CENTER_VERTICAL);
        stampSubBar.setBackgroundColor(Color.parseColor("#172554"));
        stampSubBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        stampSubBar.setVisibility(View.GONE);

        TextView tvStampLabel = new TextView(this);
        tvStampLabel.setText("盖章(自动递进): ");
        tvStampLabel.setTextColor(Color.parseColor("#BFDBFE"));
        tvStampLabel.setTextSize(12);
        stampSubBar.addView(tvStampLabel);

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
            stampSubBar.addView(lb, lp);
        }

        TextView tvSizeLabel = new TextView(this);
        tvSizeLabel.setText("  大小:");
        tvSizeLabel.setTextColor(Color.parseColor("#BFDBFE"));
        tvSizeLabel.setTextSize(12);
        stampSubBar.addView(tvSizeLabel);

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
            stampSubBar.addView(sb, lp);
        }

        root.addView(stampSubBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvHint = new TextView(this);
        tvHint.setText("拖拽画框遮挡红绿圆圈（自动适配深浅底色），再点「🔤印章」补上中性 A/B/C/D");
        tvHint.setTextColor(Color.parseColor("#CBD5E1"));
        tvHint.setTextSize(12);
        tvHint.setGravity(Gravity.CENTER);
        tvHint.setPadding(dp(10), dp(5), dp(10), dp(5));
        root.addView(tvHint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        canvasView = new RedactCanvasView(this, bmp, () -> runOnUiThread(this::refreshStampSubBar));
        root.addView(canvasView, new LinearLayout.LayoutParams(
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

        btnRect.setOnClickListener(v -> selectTool(TOOL_RECT));
        btnBrush.setOnClickListener(v -> selectTool(TOOL_BRUSH));
        btnStamp.setOnClickListener(v -> selectTool(TOOL_STAMP));
        btnLocalDecolor.setOnClickListener(v -> selectTool(TOOL_LOCAL_DECOLOR));

        btnDecolor.setOnClickListener(v -> {
            if (canvasView.isDecolorBuilding()) return;
            boolean next = !canvasView.isDecolorEnabled();
            if (next) {
                btnDecolor.setEnabled(false);
                btnDecolor.setText("⏳消彩");
            }
            canvasView.setDecolorEnabledAsync(next, enabled -> runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                btnDecolor.setEnabled(true);
                setBtnStyle(btnDecolor, enabled ? "#059669" : "#334155", "#FFFFFF");
                btnDecolor.setText(enabled ? "✨已全消" : "✨全消");
            }));
        });

        btnUndo.setOnClickListener(v -> canvasView.undo());
        btnReset.setOnClickListener(v -> {
            canvasView.resetAll();
            btnDecolor.setEnabled(true);
            setBtnStyle(btnDecolor, "#334155", "#E2E8F0");
            btnDecolor.setText("✨全消");
            refreshStampSubBar();
        });

        btnSaveCopy.setOnClickListener(v -> exportImage(false, false));
        btnAiStudio.setOnClickListener(v -> exportImage(false, true));
        btnShare.setOnClickListener(v -> exportImage(true, false));
    }

    private void selectTool(int tool) {
        canvasView.setTool(tool);
        setBtnStyle(btnRect, tool == TOOL_RECT ? "#3B82F6" : "#334155", tool == TOOL_RECT ? "#FFFFFF" : "#E2E8F0");
        setBtnStyle(btnBrush, tool == TOOL_BRUSH ? "#3B82F6" : "#334155", tool == TOOL_BRUSH ? "#FFFFFF" : "#E2E8F0");
        setBtnStyle(btnStamp, tool == TOOL_STAMP ? "#3B82F6" : "#334155", tool == TOOL_STAMP ? "#FFFFFF" : "#E2E8F0");
        setBtnStyle(btnLocalDecolor, tool == TOOL_LOCAL_DECOLOR ? "#0D9488" : "#334155", tool == TOOL_LOCAL_DECOLOR ? "#FFFFFF" : "#E2E8F0");
        stampSubBar.setVisibility(tool == TOOL_STAMP ? View.VISIBLE : View.GONE);
        if (tool == TOOL_RECT) {
            tvHint.setText("当前：自适应遮框（拖拽画框盖住选项圈或答案区，自动匹配周边底色）");
        } else if (tool == TOOL_BRUSH) {
            tvHint.setText("当前：自适应涂笔（手指自由涂抹盖住标记，自动匹配周边底色）");
        } else if (tool == TOOL_LOCAL_DECOLOR) {
            tvHint.setText("当前：局部消彩框（只抹除框内红绿彩色标记，不误伤题干彩色图表）");
        } else {
            refreshStampSubBar();
            tvHint.setText("当前：中性印章（点一下直接盖上无颜色暗示的 A/B/C/D 圆章，自动递进）");
        }
    }

    private void refreshStampSubBar() {
        int curIdx = canvasView.getStampIndex();
        for (int i = 0; i < 4; i++) {
            setBtnStyle(stampLetterBtns[i], i == curIdx ? "#2563EB" : "#334155", "#FFFFFF");
        }
        int curSize = canvasView.getStampSizeLevel();
        for (int i = 0; i < 3; i++) {
            setBtnStyle(stampSizeBtns[i], i == curSize ? "#0EA5E9" : "#334155", "#FFFFFF");
        }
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

    private interface DecolorCallback {
        void onResult(boolean enabled);
    }

    private static class MaskAction {
        static final int TYPE_RECT = 0;
        static final int TYPE_BRUSH = 1;
        static final int TYPE_STAMP = 2;
        static final int TYPE_LOCAL_DECOLOR = 3;

        final int type;
        final RectF rect;
        final Path path;
        final float strokeWidth;
        final float cx, cy, radius;
        final String label;
        final int fillColor;
        final Bitmap patch;

        MaskAction(RectF rect, int fillColor) {
            this.type = TYPE_RECT;
            this.rect = rect;
            this.path = null;
            this.strokeWidth = 0f;
            this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
            this.fillColor = fillColor;
            this.patch = null;
        }

        MaskAction(Path path, float strokeWidth, int fillColor) {
            this.type = TYPE_BRUSH;
            this.rect = null;
            this.path = path;
            this.strokeWidth = strokeWidth;
            this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
            this.fillColor = fillColor;
            this.patch = null;
        }

        MaskAction(float cx, float cy, float radius, String label, int fillColor) {
            this.type = TYPE_STAMP;
            this.rect = null;
            this.path = null;
            this.strokeWidth = 0f;
            this.cx = cx; this.cy = cy; this.radius = radius; this.label = label;
            this.fillColor = fillColor;
            this.patch = null;
        }

        MaskAction(RectF rect, Bitmap patch) {
            this.type = TYPE_LOCAL_DECOLOR;
            this.rect = rect;
            this.path = null;
            this.strokeWidth = 0f;
            this.cx = 0; this.cy = 0; this.radius = 0; this.label = null;
            this.fillColor = Color.WHITE;
            this.patch = patch;
        }

        void recyclePatch() {
            if (patch != null && !patch.isRecycled()) {
                patch.recycle();
            }
        }
    }

    private static class RedactCanvasView extends View {
        private static final String[] LETTERS = {"A", "B", "C", "D"};

        private final Object bmpLock = new Object();
        private volatile boolean released = false;
        private int activeReaders = 0;

        private Bitmap originalBmp;
        private Bitmap decoloredBmp;
        private boolean decolorEnabled = false;
        private volatile boolean decolorBuilding = false;

        private final Runnable onStampAdvanced;
        private int currentTool = TOOL_RECT;
        private int stampIndex = 0;
        private int stampSizeLevel = 1;

        private final List<MaskAction> masks = new ArrayList<>();
        private final RectF imageRect = new RectF();
        private float scale = 1f;

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint brushPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint previewFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint previewBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stampBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stampTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private float downBmpX, downBmpY;
        private RectF activeRect;
        private Path activePath;
        private int activeBrushColor = Color.WHITE;
        private final float brushWidthBmp;

        RedactCanvasView(Context context, Bitmap bitmap, Runnable onStampAdvanced) {
            super(context);
            this.originalBmp = bitmap;
            this.onStampAdvanced = onStampAdvanced;
            this.brushWidthBmp = Math.max(24f, Math.max(bitmap.getWidth(), bitmap.getHeight()) * 0.032f);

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
        }

        void setTool(int tool) { this.currentTool = tool; }

        int getStampIndex() { return stampIndex; }

        void setStampIndex(int idx) { this.stampIndex = idx % 4; }

        int getStampSizeLevel() { return stampSizeLevel; }

        void setStampSizeLevel(int level) { this.stampSizeLevel = level; }

        boolean isDecolorEnabled() { return decolorEnabled; }

        boolean isDecolorBuilding() { return decolorBuilding; }

        void setDecolorEnabledAsync(final boolean enabled, final DecolorCallback callback) {
            if (!enabled) {
                this.decolorEnabled = false;
                invalidate();
                if (callback != null) callback.onResult(false);
                return;
            }
            if (decoloredBmp != null && !decoloredBmp.isRecycled()) {
                this.decolorEnabled = true;
                invalidate();
                if (callback != null) callback.onResult(true);
                return;
            }
            if (decolorBuilding) return;
            decolorBuilding = true;

            new Thread(() -> {
                Bitmap built = null;
                synchronized (bmpLock) {
                    if (released || originalBmp == null || originalBmp.isRecycled()) {
                        decolorBuilding = false;
                        if (callback != null) callback.onResult(false);
                        return;
                    }
                    activeReaders++;
                }
                try {
                    built = buildDecoloredBitmap(originalBmp);
                } catch (Throwable ignored) {
                    built = null;
                } finally {
                    synchronized (bmpLock) {
                        activeReaders--;
                        if (released) {
                            if (built != null && !built.isRecycled()) built.recycle();
                            built = null;
                            if (activeReaders == 0) recycleBitmapsLocked();
                        }
                    }
                    decolorBuilding = false;
                }

                final Bitmap finalBuilt = built;
                post(() -> {
                    synchronized (bmpLock) {
                        if (released || finalBuilt == null) {
                            if (finalBuilt != null && !finalBuilt.isRecycled()) finalBuilt.recycle();
                            if (callback != null) callback.onResult(false);
                            return;
                        }
                        if (decoloredBmp != null && !decoloredBmp.isRecycled()) {
                            decoloredBmp.recycle();
                        }
                        decoloredBmp = finalBuilt;
                        decolorEnabled = true;
                    }
                    invalidate();
                    if (callback != null) callback.onResult(true);
                });
            }).start();
        }

        void undo() {
            if (!masks.isEmpty()) {
                MaskAction removed = masks.remove(masks.size() - 1);
                if (removed.type == MaskAction.TYPE_STAMP) {
                    stampIndex = (stampIndex + 3) % 4;
                    if (onStampAdvanced != null) onStampAdvanced.run();
                }
                removed.recyclePatch();
                invalidate();
            }
        }

        void resetAll() {
            for (MaskAction m : masks) {
                m.recyclePatch();
            }
            masks.clear();
            decolorEnabled = false;
            stampIndex = 0;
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
                m.recyclePatch();
            }
            masks.clear();
            if (decoloredBmp != null && !decoloredBmp.isRecycled()) {
                decoloredBmp.recycle();
            }
            decoloredBmp = null;
            if (originalBmp != null && !originalBmp.isRecycled()) {
                originalBmp.recycle();
            }
            originalBmp = null;
        }

        private float computeStampRadius() {
            float minDim = Math.min(originalBmp.getWidth(), originalBmp.getHeight());
            float factor = (stampSizeLevel == 0) ? 0.028f : (stampSizeLevel == 2 ? 0.056f : 0.041f);
            return Math.max(18f, minDim * factor);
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

        private static int samplePageBackgroundColor(Bitmap src) {
            int w = src.getWidth();
            int h = src.getHeight();
            int[] samples = new int[49];
            int count = 0;
            for (int gy = 0; gy < 7; gy++) {
                int py = Math.min(h - 1, Math.max(0, (int) ((gy + 0.5f) * h / 7f)));
                for (int gx = 0; gx < 7; gx++) {
                    int px = Math.min(w - 1, Math.max(0, (int) ((gx + 0.5f) * w / 7f)));
                    int p = src.getPixel(px, py);
                    int r = (p >> 16) & 0xFF;
                    int g = (p >> 8) & 0xFF;
                    int b = p & 0xFF;
                    int max = Math.max(r, Math.max(g, b));
                    int min = Math.min(r, Math.min(g, b));
                    if (max - min <= 38) {
                        samples[count++] = Color.rgb(r, g, b);
                    }
                }
            }
            return pickMedianLuminanceColor(samples, count, Color.WHITE);
        }

        private Bitmap getSamplingSource() {
            return (decolorEnabled && decoloredBmp != null && !decoloredBmp.isRecycled())
                    ? decoloredBmp
                    : originalBmp;
        }

        private int sampleAdaptiveRectBg(RectF rect) {
            Bitmap src = getSamplingSource();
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
            Bitmap src = getSamplingSource();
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

        private Bitmap buildDecoloredBitmap(Bitmap src) {
            int w = src.getWidth();
            int h = src.getHeight();
            int replaceColor = samplePageBackgroundColor(src);
            int[] pixels = new int[w * h];
            src.getPixels(pixels, 0, w, 0, 0, w, h);
            for (int i = 0; i < pixels.length; i++) {
                int p = pixels[i];
                int r = (p >> 16) & 0xFF;
                int g = (p >> 8) & 0xFF;
                int b = p & 0xFF;
                int max = Math.max(r, Math.max(g, b));
                int min = Math.min(r, Math.min(g, b));
                if (max - min > 38) {
                    pixels[i] = replaceColor;
                }
            }
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            out.setPixels(pixels, 0, w, 0, 0, w, h);
            return out;
        }

        private void applyLocalDecolorAsync(final RectF rawRect) {
            if (originalBmp == null || originalBmp.isRecycled()) return;
            final int bw = originalBmp.getWidth();
            final int bh = originalBmp.getHeight();
            final int left = Math.max(0, Math.min(bw - 1, Math.round(rawRect.left)));
            final int top = Math.max(0, Math.min(bh - 1, Math.round(rawRect.top)));
            final int right = Math.max(left + 1, Math.min(bw, Math.round(rawRect.right)));
            final int bottom = Math.max(top + 1, Math.min(bh, Math.round(rawRect.bottom)));
            final int rw = right - left;
            final int rh = bottom - top;
            final RectF clampedRect = new RectF(left, top, right, bottom);

            new Thread(() -> {
                Bitmap patch = null;
                synchronized (bmpLock) {
                    if (released || originalBmp == null || originalBmp.isRecycled()) return;
                    activeReaders++;
                }
                try {
                    Bitmap src = getSamplingSource();
                    if (src == null || src.isRecycled()) return;
                    int bgColor = sampleAdaptiveRectBg(clampedRect);
                    int[] pixels = new int[rw * rh];
                    src.getPixels(pixels, 0, rw, left, top, rw, rh);
                    for (int i = 0; i < pixels.length; i++) {
                        int p = pixels[i];
                        int r = (p >> 16) & 0xFF;
                        int g = (p >> 8) & 0xFF;
                        int b = p & 0xFF;
                        int max = Math.max(r, Math.max(g, b));
                        int min = Math.min(r, Math.min(g, b));
                        if (max - min > 38) {
                            pixels[i] = bgColor;
                        }
                    }
                    patch = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
                    patch.setPixels(pixels, 0, rw, 0, 0, rw, rh);
                } catch (Throwable ignored) {
                    if (patch != null && !patch.isRecycled()) patch.recycle();
                    patch = null;
                } finally {
                    synchronized (bmpLock) {
                        activeReaders--;
                        if (released) {
                            if (patch != null && !patch.isRecycled()) patch.recycle();
                            patch = null;
                            if (activeReaders == 0) recycleBitmapsLocked();
                        }
                    }
                }

                final Bitmap finalPatch = patch;
                if (finalPatch == null) return;
                post(() -> {
                    synchronized (bmpLock) {
                        if (released) {
                            if (!finalPatch.isRecycled()) finalPatch.recycle();
                            return;
                        }
                        masks.add(new MaskAction(clampedRect, finalPatch));
                    }
                    invalidate();
                });
            }).start();
        }

        private void drawMaskAction(Canvas c, MaskAction m) {
            if (m.type == MaskAction.TYPE_RECT) {
                fillPaint.setColor(m.fillColor);
                c.drawRect(m.rect, fillPaint);
            } else if (m.type == MaskAction.TYPE_BRUSH) {
                brushPaint.setColor(m.fillColor);
                brushPaint.setStrokeWidth(m.strokeWidth);
                c.drawPath(m.path, brushPaint);
            } else if (m.type == MaskAction.TYPE_LOCAL_DECOLOR) {
                if (m.patch != null && !m.patch.isRecycled()) {
                    c.drawBitmap(m.patch, null, m.rect, null);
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
                Bitmap base = (decolorEnabled && decoloredBmp != null && !decoloredBmp.isRecycled())
                        ? decoloredBmp
                        : originalBmp;
                if (base == null || base.isRecycled()) return null;
                Bitmap out = base.copy(Bitmap.Config.ARGB_8888, true);
                Canvas c = new Canvas(out);
                for (MaskAction m : snapshotMasks) {
                    drawMaskAction(c, m);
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
            scale = Math.min(availW / bw, availH / bh);
            float drawW = bw * scale;
            float drawH = bh * scale;
            float left = (vw - drawW) / 2f;
            float top = (vh - drawH) / 2f;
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
            Bitmap base = (decolorEnabled && decoloredBmp != null && !decoloredBmp.isRecycled())
                    ? decoloredBmp
                    : originalBmp;
            canvas.drawBitmap(base, null, imageRect, null);

            canvas.save();
            canvas.translate(imageRect.left, imageRect.top);
            canvas.scale(scale, scale);

            for (MaskAction m : masks) {
                drawMaskAction(canvas, m);
            }

            if (activeRect != null) {
                if (currentTool == TOOL_LOCAL_DECOLOR) {
                    previewFillPaint.setColor(Color.parseColor("#3310B981"));
                    previewBorderPaint.setColor(Color.parseColor("#059669"));
                } else {
                    previewFillPaint.setColor(Color.parseColor("#B3FFFFFF"));
                    previewBorderPaint.setColor(Color.parseColor("#2563EB"));
                }
                canvas.drawRect(activeRect, previewFillPaint);
                previewBorderPaint.setStrokeWidth(Math.max(2f, 3f / scale));
                canvas.drawRect(activeRect, previewBorderPaint);
            }
            if (activePath != null) {
                brushPaint.setColor(activeBrushColor);
                brushPaint.setStrokeWidth(brushWidthBmp);
                canvas.drawPath(activePath, brushPaint);
            }

            canvas.restore();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (released || originalBmp == null || originalBmp.isRecycled()) return false;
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

            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    downBmpX = bx;
                    downBmpY = by;
                    if (currentTool == TOOL_RECT || currentTool == TOOL_LOCAL_DECOLOR) {
                        activeRect = new RectF(bx, by, bx, by);
                    } else {
                        activeBrushColor = sampleAdaptiveRingBg(bx, by, brushWidthBmp * 0.85f);
                        activePath = new Path();
                        activePath.moveTo(bx, by);
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if ((currentTool == TOOL_RECT || currentTool == TOOL_LOCAL_DECOLOR) && activeRect != null) {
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
                    } else if (currentTool == TOOL_LOCAL_DECOLOR && activeRect != null) {
                        if (activeRect.width() * scale >= 6f && activeRect.height() * scale >= 6f) {
                            applyLocalDecolorAsync(new RectF(activeRect));
                        }
                        activeRect = null;
                    } else if (currentTool == TOOL_BRUSH && activePath != null) {
                        masks.add(new MaskAction(activePath, brushWidthBmp, activeBrushColor));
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

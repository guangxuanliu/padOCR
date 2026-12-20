package com.shuatidazi.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.shuatidazi.app.clipboard.ClipboardTextCleaner;
import com.shuatidazi.app.core.CrashReporter;

/**
 * 剪贴板纯文本净化兜底透明页：
 * 当无障碍微窗在个别定制 ROM 上无法获取剪贴板焦点（或无障碍未开启而从悬浮球触发）时，
 * 瞬时获焦读取完整 ClipData（含 text/html 与 text/plain），清洗并覆写为纯文本后立即关闭。
 */
public class ClipboardCleanActivity extends Activity {
    public static final String EXTRA_PASTE_AFTER = "paste_after_clean";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean handled = false;
    private boolean pasteAfter = false;
    private final Runnable timeoutFinish = () -> {
        if (!handled) {
            handled = true;
            processAndFinish();
        }
    };

    public static void launch(Context ctx, boolean pasteAfter) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(ctx.getApplicationContext(), ClipboardCleanActivity.class);
            i.putExtra(EXTRA_PASTE_AFTER, pasteAfter);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            ctx.getApplicationContext().startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 核心剪贴板净化逻辑（需在已获得窗口焦点时调用）。
     *
     * @return 净化后的纯文本；若剪贴板为空或非文字内容则返回 null（已自行弹提示）。
     */
    public static String cleanCurrentClipboardNow(Context ctx, boolean silentOnSuccess) {
        if (ctx == null) return null;
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                Toast.makeText(ctx, "剪贴板为空", Toast.LENGTH_SHORT).show();
                return null;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                Toast.makeText(ctx, "剪贴板为空", Toast.LENGTH_SHORT).show();
                return null;
            }
            ClipData.Item item = clip.getItemAt(0);
            if (item == null) {
                Toast.makeText(ctx, "剪贴板为空", Toast.LENGTH_SHORT).show();
                return null;
            }
            CharSequence rawText = item.getText();
            String rawHtml = item.getHtmlText();
            // 保护图片等非文本剪贴板，不误把 content:// URI 当文字覆盖
            if (rawText == null && (rawHtml == null || rawHtml.isEmpty())) {
                Toast.makeText(ctx, "剪贴板当前不是文字内容", Toast.LENGTH_SHORT).show();
                return null;
            }
            String plain = rawText != null ? rawText.toString() : "";
            String cleaned = ClipboardTextCleaner.clean(plain, rawHtml);
            if (cleaned.isEmpty()) {
                Toast.makeText(ctx, "剪贴板无有效文字", Toast.LENGTH_SHORT).show();
                return null;
            }
            cm.setPrimaryClip(ClipData.newPlainText("ShuatiBuddy", cleaned));
            if (!silentOnSuccess) {
                Toast.makeText(ctx, "已净化为纯文本", Toast.LENGTH_SHORT).show();
            }
            return cleaned;
        } catch (Throwable t) {
            Toast.makeText(ctx, "读取剪贴板失败", Toast.LENGTH_SHORT).show();
            return null;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReporter.install(this);
        pasteAfter = getIntent() != null && getIntent().getBooleanExtra(EXTRA_PASTE_AFTER, false);
        handler.postDelayed(timeoutFinish, 320L);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !handled) {
            handled = true;
            handler.removeCallbacks(timeoutFinish);
            processAndFinish();
        }
    }

    private void processAndFinish() {
        final String cleaned = cleanCurrentClipboardNow(this, pasteAfter);
        finish();
        overridePendingTransition(0, 0);
        if (pasteAfter && cleaned != null) {
            ShortcutAccessibilityService.schedulePastePlainText(cleaned, 120L);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(timeoutFinish);
        super.onDestroy();
    }
}

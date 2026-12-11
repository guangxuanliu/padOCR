package com.shuatidazi.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.widget.Toast;

import java.util.Locale;

/**
 * 零依赖原生发音朗读工具（基于 Android 系统自带 TextToSpeech，离线可用）。
 * 自动识别英文 / 中文并切换对应语音包。
 */
public final class TtsHelper {
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static TextToSpeech tts;
    private static boolean ready = false;
    private static boolean initializing = false;
    private static String pendingText = null;
    private static Context appCtx;

    private TtsHelper() {}

    /** 朗读指定文本；若正在朗读相同文本则停止。 */
    public static synchronized void speak(Context ctx, String rawText) {
        if (ctx == null || rawText == null) return;
        final String text = rawText.trim();
        if (text.isEmpty()) return;
        appCtx = ctx.getApplicationContext();

        if (tts != null && ready) {
            speakNow(text);
            return;
        }
        pendingText = text;
        if (initializing) return;
        initializing = true;
        try {
            tts = new TextToSpeech(appCtx, status -> mainHandler.post(() -> {
                synchronized (TtsHelper.class) {
                    initializing = false;
                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        ready = true;
                        String queued = pendingText;
                        pendingText = null;
                        if (queued != null && !queued.isEmpty()) {
                            speakNow(queued);
                        }
                    } else {
                        ready = false;
                        pendingText = null;
                        if (appCtx != null) {
                            Toast.makeText(appCtx, "系统语音引擎初始化失败，请检查系统文字转语音设置", Toast.LENGTH_SHORT).show();
                        }
                    }
                }
            }));
        } catch (Throwable t) {
            initializing = false;
            ready = false;
            pendingText = null;
            Toast.makeText(appCtx, "无法启动系统朗读引擎", Toast.LENGTH_SHORT).show();
        }
    }

    public static synchronized boolean isSpeaking() {
        try {
            return tts != null && ready && tts.isSpeaking();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static synchronized void stop() {
        pendingText = null;
        if (tts != null && ready) {
            try {
                tts.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void speakNow(String text) {
        if (tts == null || !ready) return;
        try {
            Locale target = isMostlyEnglish(text) ? Locale.US : Locale.SIMPLIFIED_CHINESE;
            int res = tts.setLanguage(target);
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                if (target == Locale.US) {
                    res = tts.setLanguage(Locale.UK);
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.ENGLISH);
                    }
                } else {
                    tts.setLanguage(Locale.CHINESE);
                }
            }
            tts.setSpeechRate(target == Locale.US ? 0.95f : 1.0f);
            String clipped = text.length() > 1500 ? text.substring(0, 1500) : text;
            tts.speak(clipped, TextToSpeech.QUEUE_FLUSH, null, "sb_tts_" + System.currentTimeMillis());
        } catch (Throwable t) {
            if (appCtx != null) {
                Toast.makeText(appCtx, "朗读失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    public static boolean isMostlyEnglish(String text) {
        if (text == null || text.isEmpty()) return false;
        int latin = 0;
        int cjk = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')) {
                latin++;
            } else if (ch >= 0x4E00 && ch <= 0x9FFF) {
                cjk++;
            }
        }
        return latin > 0 && latin >= cjk * 2;
    }

    /** 检测文本中是否包含英文词（至少 2 个连续字母），用于显示英语学习辅助条。 */
    public static boolean containsEnglishWord(String text) {
        if (text == null || text.length() < 2) return false;
        int run = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')) {
                run++;
                if (run >= 2) return true;
            } else {
                run = 0;
            }
        }
        return false;
    }
}

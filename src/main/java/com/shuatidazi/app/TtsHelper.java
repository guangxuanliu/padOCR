package com.shuatidazi.app;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.widget.Toast;

import java.util.Locale;

/**
 * 零体积系统原生发音朗读工具（基于 Android 自带 TextToSpeech，自动识别英文/中文语种）。
 */
public final class TtsHelper {
    private static TextToSpeech tts;
    private static boolean initializing = false;
    private static boolean ready = false;
    private static String pendingText = null;
    private static Context appCtx;

    private TtsHelper() {}

    /** 若当前正在朗读则立即停止；否则朗读传入文本。 */
    public static synchronized void speakOrStop(Context ctx, String text) {
        if (tts != null && ready) {
            try {
                if (tts.isSpeaking()) {
                    tts.stop();
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        speak(ctx, text);
    }

    /** 立即打断并朗读指定单词或句子。 */
    public static synchronized void speak(final Context ctx, final String rawText) {
        if (ctx == null || rawText == null) return;
        final String clean = rawText.trim();
        if (clean.isEmpty()) {
            Toast.makeText(ctx, "没有可朗读的文字", Toast.LENGTH_SHORT).show();
            return;
        }
        appCtx = ctx.getApplicationContext();
        if (tts != null && ready) {
            doSpeak(clean);
            return;
        }
        pendingText = clean;
        if (initializing) return;
        initializing = true;
        try {
            tts = new TextToSpeech(appCtx, status -> {
                synchronized (TtsHelper.class) {
                    initializing = false;
                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        ready = true;
                        tts.setSpeechRate(0.96f);
                        String toRead = pendingText;
                        pendingText = null;
                        if (toRead != null && !toRead.isEmpty()) {
                            doSpeak(toRead);
                        }
                    } else {
                        ready = false;
                        pendingText = null;
                        if (appCtx != null) {
                            Toast.makeText(appCtx, "系统未安装离线语音朗读引擎 (TTS)", Toast.LENGTH_LONG).show();
                        }
                    }
                }
            });
        } catch (Throwable t) {
            initializing = false;
            ready = false;
            Toast.makeText(ctx, "无法启动系统语音引擎: " + t.getMessage(), Toast.LENGTH_SHORT).show();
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

    private static void doSpeak(String text) {
        if (tts == null || !ready) return;
        try {
            boolean mostlyEnglish = isMostlyEnglish(text);
            Locale target = mostlyEnglish ? Locale.US : Locale.SIMPLIFIED_CHINESE;
            int res = tts.setLanguage(target);
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(mostlyEnglish ? Locale.ENGLISH : Locale.CHINA);
            }
            String utterId = "sb_tts_" + System.currentTimeMillis();
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utterId);
        } catch (Throwable t) {
            if (appCtx != null) {
                Toast.makeText(appCtx, "朗读失败: " + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static boolean isMostlyEnglish(String s) {
        int latin = 0;
        int cjk = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                latin++;
            } else if (c >= 0x4E00 && c <= 0x9FFF) {
                cjk++;
            }
        }
        return latin > 0 && (cjk == 0 || latin >= cjk * 2);
    }
}

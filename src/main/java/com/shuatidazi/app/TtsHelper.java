package com.shuatidazi.app;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/**
 * 零依赖原生发音朗读工具（基于 Android 系统自带 TextToSpeech，离线可用）。
 * 自动识别英文 / 中文并切换对应语音包；初始化失败时自动清理并回退尝试可用引擎。
 */
public final class TtsHelper {
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static TextToSpeech tts;
    private static boolean ready = false;
    private static boolean initializing = false;
    private static String pendingText = null;
    private static Context appCtx;

    private TtsHelper() {}

    /** 朗读指定文本。 */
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
        initEngine(null, false);
    }

    private static synchronized void initEngine(final String enginePkg, final boolean isFallback) {
        initializing = true;
        shutdownLocked();
        try {
            TextToSpeech.OnInitListener listener = status -> mainHandler.post(() -> {
                synchronized (TtsHelper.class) {
                    initializing = false;
                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        ready = true;
                        String queued = pendingText;
                        pendingText = null;
                        if (queued != null && !queued.isEmpty()) {
                            speakNow(queued);
                        }
                        return;
                    }
                    // 若默认引擎失败，尝试回退到设备上已安装的其他 TTS 引擎
                    String altEngine = null;
                    if (!isFallback && tts != null) {
                        try {
                            List<TextToSpeech.EngineInfo> engines = tts.getEngines();
                            if (engines != null) {
                                String defPkg = tts.getDefaultEngine();
                                for (TextToSpeech.EngineInfo info : engines) {
                                    if (info != null && info.name != null && !info.name.isEmpty()
                                            && !info.name.equals(defPkg)) {
                                        altEngine = info.name;
                                        break;
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    shutdownLocked();
                    if (altEngine != null) {
                        initEngine(altEngine, true);
                        return;
                    }
                    pendingText = null;
                    if (appCtx != null) {
                        Toast.makeText(appCtx, "未检测到可用的系统文字转语音引擎，请在系统设置中启用语音引擎", Toast.LENGTH_LONG).show();
                    }
                }
            });
            tts = (enginePkg == null)
                    ? new TextToSpeech(appCtx, listener)
                    : new TextToSpeech(appCtx, listener, enginePkg);
        } catch (Throwable t) {
            initializing = false;
            shutdownLocked();
            pendingText = null;
            if (appCtx != null) {
                Toast.makeText(appCtx, "无法启动系统朗读引擎：" + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static void shutdownLocked() {
        ready = false;
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Throwable ignored) {
            }
            tts = null;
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

    public static void openSystemTtsSettings(Context ctx) {
        if (ctx == null) return;
        try {
            Intent i = new Intent("com.android.settings.TTS_SETTINGS");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable ignored) {
            Toast.makeText(ctx, "请在系统设置中搜索「文字转语音」进行配置", Toast.LENGTH_LONG).show();
        }
    }

    private static void speakNow(String text) {
        if (tts == null || !ready) return;
        try {
            boolean en = isMostlyEnglish(text);
            int res;
            if (en) {
                res = tts.setLanguage(Locale.US);
                if (isLangUnavailable(res)) res = tts.setLanguage(Locale.UK);
                if (isLangUnavailable(res)) res = tts.setLanguage(Locale.ENGLISH);
                // 部分国产平板内置中文语音包本身支持中英混读，英文语音缺失时回退默认语言避免静音
                if (isLangUnavailable(res)) tts.setLanguage(Locale.getDefault());
            } else {
                res = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                if (isLangUnavailable(res)) res = tts.setLanguage(Locale.CHINESE);
                if (isLangUnavailable(res)) tts.setLanguage(Locale.getDefault());
            }
            tts.setSpeechRate(en ? 0.95f : 1.0f);
            String clipped = text.length() > 1500 ? text.substring(0, 1500) : text;
            tts.speak(clipped, TextToSpeech.QUEUE_FLUSH, null, "sb_tts_" + System.currentTimeMillis());
        } catch (Throwable t) {
            if (appCtx != null) {
                Toast.makeText(appCtx, "朗读失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static boolean isLangUnavailable(int res) {
        return res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED;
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

package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import com.shuatidazi.app.core.AppPrefs;

import org.json.JSONArray;
import org.json.JSONObject;

import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 本地持久化存储（卸载重装后仍可自动恢复）。
 *
 * 将常用语、文字识别渠道/模型与 API Key、久坐提醒设置、倒数日、快捷开关、AI 对话历史
 * 统一保存在公共文档目录：Documents/Shuatidazi/shuatidazi_data.json（自动落盘时 API Key 经 AES-256-GCM 混淆加密）。
 */
public final class LocalDataStore {
    private LocalDataStore() {}

    private static final String DIR_NAME = "Shuatidazi";
    private static final String FILE_NAME = "shuatidazi_data.json";
    private static final String KEY_SYNCED = "local_store_synced_v1";
    private static final String KEY_LAST_SAVED_MS = "local_store_last_saved_ms";
    private static final long SAVE_DEBOUNCE_MS = 600L;
    private static final String DISK_KEY_PREFIX = "enc:v1:";
    private static final String DISK_KEY_SEED = "ShuatiBuddy::com.shuatidazi.app::LocalDiskKey::v1";
    private static final char[] HEX_CHARS = "0123456789abcdef".toCharArray();

    private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sb-local-store");
        t.setDaemon(true);
        return t;
    });
    private static Handler debounceHandler;
    private static Runnable pendingSaveTask;
    private static volatile boolean restoring = false;
    private static volatile long lastVerifiedExistsAtMs = 0L;

    public interface SyncCallback {
        void onDone(boolean ok);
    }

    /** 返回公共文档目录下的持久化文件路径。 */
    public static File getBackupFile() {
        File docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
        return new File(new File(docs, DIR_NAME), FILE_NAME);
    }

    public static String getDisplayPath() {
        return "Documents/" + DIR_NAME + "/" + FILE_NAME;
    }

    public static boolean hasBackupFile(Context ctx) {
        if (!PermissionHelper.isStorageGranted(ctx)) return false;
        File f = getBackupFile();
        return f.exists() && f.isFile() && f.length() > 2;
    }

    /** 供首页状态条展示最近一次同步时间（零磁盘 I/O，直接读 SharedPreferences）。 */
    public static String getLastBackupSummary(Context ctx) {
        if (ctx == null) return "自动守护中";
        long ts = ctx.getApplicationContext()
                .getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_SAVED_MS, 0L);
        if (ts <= 0L) return "自动守护中";
        long diffMs = System.currentTimeMillis() - ts;
        if (diffMs >= 0L && diffMs < 60_000L) return "刚刚";
        if (diffMs >= 0L && diffMs < 60L * 60_000L) return (diffMs / 60_000L) + " 分钟前";
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.setTimeInMillis(ts);
        if (now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "今天 " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date(ts));
        }
        return new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date(ts));
    }

    /**
     * 后台线程执行启动同步检查（避免主线程外部存储读写与加解密）：
     * - 已同步且 60 秒内已核验过文件存在时直接跳过；
     * - 若首次从备份恢复成功，则在主线程回调 onRestored.onDone(true)。
     */
    public static void syncOnStartupAsync(Context ctx, final SyncCallback onRestored) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        if (!PermissionHelper.isStorageGranted(app)) return;
        final SharedPreferences sp = app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        if (sp.getBoolean(KEY_SYNCED, false)
                && System.currentTimeMillis() - lastVerifiedExistsAtMs < 60_000L) {
            return;
        }
        IO_EXEC.execute(() -> {
            boolean restored = syncOnStartup(app);
            lastVerifiedExistsAtMs = System.currentTimeMillis();
            if (sp.getLong(KEY_LAST_SAVED_MS, 0L) == 0L) {
                File f = getBackupFile();
                if (f.exists() && f.isFile()) {
                    long m = f.lastModified();
                    if (m > 0L) {
                        sp.edit().putLong(KEY_LAST_SAVED_MS, m).apply();
                    }
                }
            }
            if (restored && onRestored != null) {
                getDebounceHandler().post(() -> onRestored.onDone(true));
            }
        });
    }

    /** 立即在后台线程强制落盘一份最新备份并回调主线程。 */
    public static void saveNowAsync(Context ctx, final SyncCallback callback) {
        if (ctx == null) {
            if (callback != null) callback.onDone(false);
            return;
        }
        final Context app = ctx.getApplicationContext();
        IO_EXEC.execute(() -> {
            final boolean ok = saveSync(app);
            if (ok) {
                lastVerifiedExistsAtMs = System.currentTimeMillis();
            }
            if (callback != null) {
                getDebounceHandler().post(() -> callback.onDone(ok));
            }
        });
    }

    /** 后台线程从公共文档目录备份强制覆盖恢复并回调主线程。 */
    public static void forceRestoreFromDiskAsync(Context ctx, final SyncCallback callback) {
        if (ctx == null) {
            if (callback != null) callback.onDone(false);
            return;
        }
        final Context app = ctx.getApplicationContext();
        IO_EXEC.execute(() -> {
            boolean ok = false;
            if (PermissionHelper.isStorageGranted(app)) {
                File f = getBackupFile();
                ok = f.exists() && f.isFile() && f.length() > 2 && restoreFromDisk(app, f);
                if (ok) {
                    lastVerifiedExistsAtMs = System.currentTimeMillis();
                    app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean(KEY_SYNCED, true)
                            .putLong(KEY_LAST_SAVED_MS, System.currentTimeMillis())
                            .apply();
                }
            }
            final boolean result = ok;
            if (callback != null) {
                getDebounceHandler().post(() -> callback.onDone(result));
            }
        });
    }

    /**
     * 首次获得存储权限或应用启动时调用：
     * - 若本机尚未初始化同步且本地已有备份文件，则自动恢复全部数据并返回 true；
     * - 若本地尚无备份文件，则将当前数据写入本地建立备份。
     */
    public static synchronized boolean syncOnStartup(Context ctx) {
        if (ctx == null) return false;
        Context app = ctx.getApplicationContext();
        if (!PermissionHelper.isStorageGranted(app)) return false;

        SharedPreferences sp = app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        boolean synced = sp.getBoolean(KEY_SYNCED, false);
        File file = getBackupFile();

        if (!synced) {
            if (file.exists() && file.isFile() && file.length() > 2) {
                boolean ok = restoreFromDisk(app, file);
                if (ok) {
                    sp.edit()
                            .putBoolean(KEY_SYNCED, true)
                            .putLong(KEY_LAST_SAVED_MS, System.currentTimeMillis())
                            .apply();
                    return true;
                }
            } else {
                sp.edit().putBoolean(KEY_SYNCED, true).apply();
                saveSync(app);
            }
        } else if (!file.exists()) {
            // 用户可能手动删掉了备份文件，重新补写一份
            saveAsync(app);
        }
        return false;
    }

    private static synchronized Handler getDebounceHandler() {
        if (debounceHandler == null) {
            debounceHandler = new Handler(Looper.getMainLooper());
        }
        return debounceHandler;
    }

    private static synchronized void cancelPendingDebouncedSave() {
        if (debounceHandler != null && pendingSaveTask != null) {
            debounceHandler.removeCallbacks(pendingSaveTask);
            pendingSaveTask = null;
        }
    }

    /** 异步保存全部配置到本地文件（600ms 防抖合并高频修改 + 单线程顺序落盘）。 */
    public static void saveAsync(Context ctx) {
        if (ctx == null || restoring) return;
        final Context app = ctx.getApplicationContext();
        if (!PermissionHelper.isStorageGranted(app)) return;
        synchronized (LocalDataStore.class) {
            Handler h = getDebounceHandler();
            if (pendingSaveTask != null) {
                h.removeCallbacks(pendingSaveTask);
            }
            pendingSaveTask = () -> {
                synchronized (LocalDataStore.class) {
                    pendingSaveTask = null;
                }
                IO_EXEC.execute(() -> saveSync(app));
            };
            h.postDelayed(pendingSaveTask, SAVE_DEBOUNCE_MS);
        }
    }

    /** 同步写出全部数据到公共文档目录（原子替换，防止写一半损坏）。 */
    public static synchronized boolean saveSync(Context ctx) {
        if (ctx == null || restoring) return false;
        cancelPendingDebouncedSave();
        Context app = ctx.getApplicationContext();
        if (!PermissionHelper.isStorageGranted(app)) return false;
        try {
            File target = getBackupFile();
            File dir = target.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            String json = buildSnapshotJson(app, true, true);
            File tmp = new File(dir, FILE_NAME + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(json.getBytes(StandardCharsets.UTF_8));
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (Throwable ignored) {
                }
            }
            if (target.exists() && !target.delete()) {
                // 某些文件系统不支持先删，直接覆盖
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    fos.write(json.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                }
                tmp.delete();
            } else if (!tmp.renameTo(target)) {
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    fos.write(json.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                }
                tmp.delete();
            }
            long nowMs = System.currentTimeMillis();
            lastVerifiedExistsAtMs = nowMs;
            app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_SYNCED, true)
                    .putLong(KEY_LAST_SAVED_MS, nowMs)
                    .apply();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 生成供 SAF 导出使用的备份文本（支持剔除 API Key 与可选 AES-256-GCM 口令加密）。 */
    public static String buildExportPayload(Context ctx, boolean includeApiKeys, String passphrase) throws Exception {
        String plainJson = buildSnapshotJson(ctx.getApplicationContext(), includeApiKeys, false);
        if (passphrase == null || passphrase.trim().isEmpty()) {
            return plainJson;
        }
        return encryptJsonPayload(plainJson, passphrase.trim());
    }

    /** 导入 SAF 备份文本（自动识别明文 JSON 或 AES-256-GCM 加密包）。 */
    public static boolean isEncryptedPayload(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) return false;
        try {
            JSONObject obj = new JSONObject(rawText.trim());
            return obj.optBoolean("encrypted", false) && obj.has("ciphertext");
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean importPayload(Context ctx, String rawText, String passphrase) throws Exception {
        if (ctx == null || rawText == null || rawText.trim().isEmpty()) return false;
        String jsonToRestore = rawText.trim();
        if (isEncryptedPayload(jsonToRestore)) {
            if (passphrase == null || passphrase.trim().isEmpty()) {
                throw new IllegalArgumentException("该备份已加密，请输入解密口令");
            }
            jsonToRestore = decryptJsonPayload(jsonToRestore, passphrase.trim());
        }
        boolean ok = restoreFromJsonString(ctx.getApplicationContext(), jsonToRestore);
        if (ok) {
            saveAsync(ctx.getApplicationContext());
        }
        return ok;
    }

    private static String encryptJsonPayload(String plainJson, String passphrase) throws Exception {
        SecureRandom rng = new SecureRandom();
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        rng.nextBytes(salt);
        rng.nextBytes(iv);

        SecretKeySpec key = deriveAesKey(passphrase, salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] cipherBytes = cipher.doFinal(plainJson.getBytes(StandardCharsets.UTF_8));

        JSONObject wrap = new JSONObject();
        wrap.put("format", "shuatibuddy_backup");
        wrap.put("encrypted", true);
        wrap.put("kdf", "PBKDF2WithHmacSHA256");
        wrap.put("iterations", 65536);
        wrap.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP));
        wrap.put("iv", Base64.encodeToString(iv, Base64.NO_WRAP));
        wrap.put("ciphertext", Base64.encodeToString(cipherBytes, Base64.NO_WRAP));
        return wrap.toString(2);
    }

    private static String decryptJsonPayload(String wrappedJson, String passphrase) throws Exception {
        JSONObject wrap = new JSONObject(wrappedJson);
        byte[] salt = Base64.decode(wrap.getString("salt"), Base64.NO_WRAP);
        byte[] iv = Base64.decode(wrap.getString("iv"), Base64.NO_WRAP);
        byte[] cipherBytes = Base64.decode(wrap.getString("ciphertext"), Base64.NO_WRAP);
        int iter = Math.max(10000, wrap.optInt("iterations", 65536));

        SecretKeySpec key = deriveAesKey(passphrase, salt, iter);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        try {
            byte[] plain = cipher.doFinal(cipherBytes);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalArgumentException("解密失败，请检查口令是否正确");
        }
    }

    private static SecretKeySpec deriveAesKey(String passphrase, byte[] salt) throws Exception {
        return deriveAesKey(passphrase, salt, 65536);
    }

    private static SecretKeySpec deriveAesKey(String passphrase, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256);
        SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        byte[] encoded = skf.generateSecret(spec).getEncoded();
        return new SecretKeySpec(encoded, "AES");
    }

    /** 供自动落盘使用的透明 AES-256-GCM 混淆加密（纯 Java 十六进制输出，兼容 API 24 与单测）。 */
    public static String protectApiKeyForDisk(String plainKey) {
        if (plainKey == null || plainKey.isEmpty() || plainKey.startsWith(DISK_KEY_PREFIX)) {
            return plainKey == null ? "" : plainKey;
        }
        try {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            SecretKeySpec key = deriveDiskAesKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] ct = cipher.doFinal(plainKey.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ct, 0, combined, iv.length, ct.length);
            return DISK_KEY_PREFIX + bytesToHex(combined);
        } catch (Throwable ignored) {
            return plainKey;
        }
    }

    /** 解密自动落盘的 API Key（向后兼容旧版明文 Key 与用户明文 SAF 导出）。 */
    public static String unprotectApiKeyFromDisk(String storedKey) {
        if (storedKey == null || storedKey.isEmpty()) return "";
        if (!storedKey.startsWith(DISK_KEY_PREFIX)) return storedKey;
        try {
            byte[] combined = hexToBytes(storedKey.substring(DISK_KEY_PREFIX.length()));
            if (combined.length <= 12 + 16) return "";
            byte[] iv = new byte[12];
            byte[] ct = new byte[combined.length - 12];
            System.arraycopy(combined, 0, iv, 0, 12);
            System.arraycopy(combined, 12, ct, 0, ct.length);
            SecretKeySpec key = deriveDiskAesKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] plain = cipher.doFinal(ct);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static SecretKeySpec deriveDiskAesKey() throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] hash = sha.digest(DISK_KEY_SEED.getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(hash, "AES");
    }

    private static String bytesToHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX_CHARS[v >>> 4];
            out[i * 2 + 1] = HEX_CHARS[v & 0x0F];
        }
        return new String(out);
    }

    private static byte[] hexToBytes(String hex) {
        int len = hex.length();
        if ((len & 1) != 0) throw new IllegalArgumentException("Invalid hex length");
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(hex.charAt(i), 16);
            int lo = Character.digit(hex.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("Invalid hex char");
            out[i / 2] = (byte) ((hi << 4) + lo);
        }
        return out;
    }

    private static String buildSnapshotJson(Context ctx, boolean includeApiKeys, boolean encryptKeysForAutoDisk) throws Exception {
        SharedPreferences sp = AppPrefs.get(ctx);
        JSONObject root = new JSONObject();
        root.put("version", 2);
        root.put("catalogVersion", ModelStore.getCatalogVersion(ctx));
        root.put("updatedAt", System.currentTimeMillis());

        // 1. 常用语
        List<PhraseStore.Phrase> phrases = PhraseStore.load(ctx);
        JSONArray phraseArr = new JSONArray();
        for (PhraseStore.Phrase p : phrases) {
            JSONObject o = new JSONObject();
            o.put("title", p.title == null ? "" : p.title);
            o.put("content", p.content == null ? "" : p.content);
            phraseArr.put(o);
        }
        root.put("phrases", phraseArr);

        // 2. 文字识别：渠道、模型、路由、AI 角色、快捷跳转 AI 与行为开关
        JSONObject ocr = new JSONObject();
        ocr.put("selectedRoute", sp.getString(OcrRouter.KEY_SELECTED_ROUTE, OcrRouter.ROUTE_AUTO));
        ocr.put("selectedChatRoute", sp.getString(OcrRouter.KEY_CHAT_ROUTE, OcrRouter.ROUTE_AUTO));
        ocr.put("autoFallback", sp.getBoolean(MainActivity.KEY_AUTO_FALLBACK, true));
        ocr.put("showVerify", sp.getBoolean(MainActivity.KEY_SHOW_VERIFY, true));
        ocr.put("customModel", sp.getString(OcrRouter.KEY_CUSTOM_MODEL, ""));
        ocr.put("explainRole", OcrRouter.loadExplainRole(ctx));
        ocr.put("remoteCatalogUrl", ModelStore.getRemoteCatalogUrl(ctx));

        AiTargetStore.Target aiTarget = AiTargetStore.load(ctx);
        JSONObject aiObj = new JSONObject();
        aiObj.put("id", aiTarget.id);
        aiObj.put("label", aiTarget.label);
        aiObj.put("pkg", aiTarget.packageName);
        aiObj.put("url", aiTarget.url);
        ocr.put("aiTarget", aiObj);

        JSONArray customAiArr = new JSONArray();
        for (AiTargetStore.Target ct : AiTargetStore.loadCustomTargets(ctx)) {
            JSONObject co = new JSONObject();
            co.put("id", ct.id);
            co.put("label", ct.label);
            co.put("pkg", ct.packageName);
            co.put("url", ct.url);
            customAiArr.put(co);
        }
        ocr.put("aiCustomTargets", customAiArr);

        JSONArray pArr = new JSONArray();
        for (ModelStore.ProviderConfig p : ModelStore.loadProviders(ctx)) {
            JSONObject o = new JSONObject();
            o.put("id", p.id);
            o.put("name", p.name);
            o.put("baseUrl", p.baseUrl);
            String storedKey = includeApiKeys
                    ? (encryptKeysForAutoDisk ? protectApiKeyForDisk(p.apiKey) : p.apiKey)
                    : "";
            o.put("apiKey", storedKey);
            o.put("colorHex", p.colorHex);
            o.put("hint", p.hint);
            o.put("defaultThinkingStyle", p.defaultThinkingStyle);
            pArr.put(o);
        }
        ocr.put("providers", pArr);

        JSONArray mArr = new JSONArray();
        for (ModelStore.ModelItem m : ModelStore.loadModels(ctx)) {
            JSONObject o = new JSONObject();
            o.put("providerId", m.providerId);
            o.put("modelId", m.modelId);
            o.put("shortLabel", m.shortLabel);
            o.put("note", m.note == null ? "" : m.note);
            o.put("dedicatedOcr", m.dedicatedOcr);
            o.put("capability", m.capability);
            o.put("disableThinking", m.disableThinking);
            o.put("autoFallback", m.autoFallback);
            o.put("paid", m.paid);
            o.put("thinkingStyle", m.thinkingStyle);
            o.put("maxTokens", m.maxTokens);
            o.put("probeCandidate", m.probeCandidate);
            mArr.put(o);
        }
        ocr.put("models", mArr);
        root.put("ocr", ocr);

        // 3. 久坐提醒
        HealthReminder.Config hc = HealthReminder.loadConfig(ctx);
        JSONObject health = new JSONObject();
        health.put("enabled", hc.enabled);
        health.put("focusMin", hc.focusMin);
        health.put("warnMin", hc.warnMin);
        health.put("restMin", hc.restMin);
        health.put("idleMin", hc.idleMin);
        health.put("snoozeMin", hc.snoozeMin);
        health.put("snoozeMax", hc.snoozeMax);
        health.put("dockLink", hc.dockLink);
        health.put("postureAlt", hc.postureAlt);
        health.put("eyeCare20", hc.eyeCare20);
        health.put("restEndSound", hc.restEndSound);
        health.put("dimOnRest", hc.dimOnRest);
        health.put("dailyGoalMin", hc.dailyGoalMin);
        health.put("stretch", hc.stretch == null ? "" : hc.stretch);
        root.put("health", health);

        // 3.5 按天专注统计历史
        TreeMap<String, HealthReminder.DayStat> focusHistory = HealthReminder.loadFocusHistoryMap(ctx);
        JSONObject histObj = new JSONObject();
        for (Map.Entry<String, HealthReminder.DayStat> entry : focusHistory.entrySet()) {
            HealthReminder.DayStat st = entry.getValue();
            if (st == null || (st.focusMs <= 0L && st.rounds <= 0)) continue;
            JSONObject dayObj = new JSONObject();
            dayObj.put("ms", st.focusMs);
            dayObj.put("r", st.rounds);
            histObj.put(entry.getKey(), dayObj);
        }
        root.put("focusHistory", histObj);

        // 3.6 模块掐表器预设
        JSONArray mtArr = new JSONArray();
        for (ModuleTimerManager.ModulePreset mp : ModuleTimerManager.loadPresets(ctx)) {
            JSONObject o = new JSONObject();
            o.put("n", mp.name);
            o.put("m", mp.minutes);
            mtArr.put(o);
        }
        root.put("moduleTimers", mtArr);

        // 4. 倒数日
        JSONArray cdArr = new JSONArray();
        for (CountdownStore.Event e : CountdownStore.load(ctx)) {
            JSONObject o = new JSONObject();
            o.put("id", e.id);
            o.put("name", e.name);
            o.put("y", e.year);
            o.put("m", e.month);
            o.put("d", e.day);
            o.put("star", e.starred);
            if (e.hasStartDate()) {
                o.put("sy", e.startYear);
                o.put("sm", e.startMonth);
                o.put("sd", e.startDay);
            }
            cdArr.put(o);
        }
        root.put("countdowns", cdArr);

        // 4.5 生词速记本
        JSONArray vocabArr = new JSONArray();
        for (VocabStore.Entry ve : VocabStore.load(ctx)) {
            JSONObject o = new JSONObject();
            o.put("id", ve.id);
            o.put("w", ve.word);
            o.put("ph", ve.phonetic);
            o.put("m", ve.meaning);
            o.put("ok", ve.mastered);
            o.put("t", ve.createdAt);
            vocabArr.put(o);
        }
        root.put("vocab", vocabArr);

        // 4.6 艾宾浩斯复习日历（配置 + 可选日期备忘）
        ReviewCalendarStore.Config rc = ReviewCalendarStore.loadConfig(ctx);
        JSONObject ebObj = new JSONObject();
        JSONArray ebIntArr = new JSONArray();
        for (int v : rc.intervals) ebIntArr.put(v);
        ebObj.put("intervals", ebIntArr);
        ebObj.put("startDate", rc.startDateKey == null ? "" : rc.startDateKey);
        ebObj.put("showOnHome", rc.showOnHome);
        ebObj.put("dayCutoffHour", rc.dayCutoffHour);
        ebObj.put("notifyEnabled", rc.notifyEnabled);
        ebObj.put("notifyHour", rc.notifyHour);
        ebObj.put("notifyMinute", rc.notifyMinute);
        JSONObject memosObj = new JSONObject();
        for (Map.Entry<String, String> me : ReviewCalendarStore.loadMemos(ctx).entrySet()) {
            memosObj.put(me.getKey(), me.getValue());
        }
        ebObj.put("memos", memosObj);
        root.put("ebbinghaus", ebObj);

        // 4.7 命名保存常用名称与偏好
        JSONObject snObj = new JSONObject();
        JSONArray snArr = new JSONArray();
        for (String name : com.shuatidazi.app.redact.SaveNameStore.loadHistory(ctx)) {
            snArr.put(name);
        }
        snObj.put("history", snArr);
        snObj.put("appendTs", com.shuatidazi.app.redact.SaveNameStore.isAppendTimestamp(ctx));
        snObj.put("stampHeader", com.shuatidazi.app.redact.SaveNameStore.isStampHeader(ctx));
        root.put("saveNames", snObj);

        // 4.8 AI 速问最近对话记录
        root.put("chatSessions", ChatHistoryStore.toJsonArray(ctx));

        // 4.9 自定义 AI 角色与提示词模板
        root.put("prompts", PromptStore.toBackupJson(ctx));

        // 5. 快捷功能开关
        JSONObject prefs = new JSONObject();
        prefs.put("enableAltA", sp.getBoolean(MainActivity.KEY_ENABLE_ALT_A, true));
        prefs.put("enablePhraseDock", sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true));
        prefs.put("hideFromRecentsV2", sp.getBoolean(MainActivity.KEY_HIDE_FROM_RECENTS, false));
        prefs.put("keepAliveFgs", sp.getBoolean(MainActivity.KEY_KEEP_ALIVE_FGS, true));
        root.put("prefs", prefs);

        return root.toString(2);
    }

    private static boolean restoreFromDisk(Context ctx, File file) {
        try {
            String raw;
            try (FileInputStream fis = new FileInputStream(file)) {
                byte[] buf = new byte[(int) file.length()];
                int off = 0;
                while (off < buf.length) {
                    int n = fis.read(buf, off, buf.length - off);
                    if (n <= 0) break;
                    off += n;
                }
                raw = new String(buf, 0, off, StandardCharsets.UTF_8);
            }
            boolean ok = restoreFromJsonString(ctx, raw);
            if (ok) {
                ctx.getApplicationContext()
                        .getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .putLong(KEY_LAST_SAVED_MS, System.currentTimeMillis())
                        .apply();
            }
            return ok;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean restoreFromJsonString(Context ctx, String raw) {
        restoring = true;
        try {
            if (raw == null || raw.trim().isEmpty()) return false;
            JSONObject root = new JSONObject(raw);
            SharedPreferences sp = AppPrefs.get(ctx);

            // 1. 常用语
            JSONArray phraseArr = root.optJSONArray("phrases");
            if (phraseArr != null) {
                List<PhraseStore.Phrase> list = new ArrayList<>();
                for (int i = 0; i < phraseArr.length(); i++) {
                    JSONObject o = phraseArr.optJSONObject(i);
                    if (o == null) continue;
                    String t = o.optString("title", "").trim();
                    String c = o.optString("content", "");
                    if (!c.trim().isEmpty()) {
                        list.add(new PhraseStore.Phrase(t, c));
                    }
                }
                PhraseStore.save(ctx, list);
            }

            // 2. 文字识别配置
            JSONObject ocr = root.optJSONObject("ocr");
            if (ocr != null) {
                JSONArray pArr = ocr.optJSONArray("providers");
                if (pArr != null && pArr.length() > 0) {
                    List<ModelStore.ProviderConfig> existingProvs = ModelStore.loadProviders(ctx);
                    List<ModelStore.ProviderConfig> providers = new ArrayList<>();
                    for (int i = 0; i < pArr.length(); i++) {
                        JSONObject o = pArr.optJSONObject(i);
                        if (o == null) continue;
                        String id = o.optString("id", "").trim();
                        if (id.isEmpty()) continue;
                        String apiKey = unprotectApiKeyFromDisk(o.optString("apiKey", "").trim()).trim();
                        if (apiKey.isEmpty()) {
                            ModelStore.ProviderConfig old = ModelStore.findProvider(existingProvs, id);
                            if (old != null && !old.apiKey.isEmpty()) apiKey = old.apiKey;
                        }
                        providers.add(new ModelStore.ProviderConfig(
                                id,
                                o.optString("name", ModelStore.getDefaultProviderName(id)),
                                o.optString("baseUrl", ModelStore.getDefaultBaseUrl(id)).trim(),
                                apiKey,
                                o.optString("colorHex", ModelStore.getProviderColorHex(id)),
                                o.optString("hint", ModelStore.getProviderHint(id)),
                                o.optString("defaultThinkingStyle", "")));
                    }
                    for (ModelStore.ProviderConfig def : ModelStore.getDefaultProviders(ctx)) {
                        if (ModelStore.findProvider(providers, def.id) == null) {
                            providers.add(def);
                        }
                    }
                    ModelStore.saveProviders(ctx, providers);
                }

                JSONArray mArr = ocr.optJSONArray("models");
                if (mArr != null && mArr.length() > 0) {
                    List<ModelStore.ModelItem> models = new ArrayList<>();
                    for (int i = 0; i < mArr.length(); i++) {
                        JSONObject o = mArr.optJSONObject(i);
                        if (o == null) continue;
                        String pid = o.optString("providerId", "").trim();
                        String mid = o.optString("modelId", "").trim();
                        if (pid.isEmpty() || mid.isEmpty()) continue;
                        models.add(new ModelStore.ModelItem(
                                pid, mid,
                                o.optString("shortLabel", mid),
                                o.optString("note", ""),
                                o.optBoolean("dedicatedOcr", false),
                                o.optBoolean("disableThinking", false),
                                o.optBoolean("autoFallback", true),
                                o.optBoolean("paid", false),
                                o.optString("thinkingStyle", ""),
                                o.optInt("maxTokens", 0),
                                o.optBoolean("probeCandidate", false),
                                o.optString("capability", "")));
                    }
                    ModelStore.saveModels(ctx, models);
                }

                int restoredCatalogVer = root.optInt("catalogVersion", 0);
                sp.edit()
                        .putInt(ModelStore.KEY_CATALOG_VERSION, restoredCatalogVer)
                        .putString(OcrRouter.KEY_SELECTED_ROUTE,
                                ocr.optString("selectedRoute", OcrRouter.ROUTE_AUTO))
                        .putString(OcrRouter.KEY_CHAT_ROUTE,
                                ocr.optString("selectedChatRoute", OcrRouter.ROUTE_AUTO))
                        .putBoolean(MainActivity.KEY_AUTO_FALLBACK,
                                ocr.optBoolean("autoFallback", true))
                        .putBoolean(MainActivity.KEY_SHOW_VERIFY,
                                ocr.optBoolean("showVerify", true))
                        .putString(OcrRouter.KEY_CUSTOM_MODEL,
                                ocr.optString("customModel", ""))
                        .putInt(OcrRouter.KEY_EXPLAIN_ROLE,
                                ocr.optInt("explainRole", OcrRouter.EXPLAIN_ROLE_LANGUAGE))
                        .apply();
                String rUrl = ocr.optString("remoteCatalogUrl", "").trim();
                if (!rUrl.isEmpty()) {
                    ModelStore.saveRemoteCatalogUrl(ctx, rUrl);
                }
                // 恢复旧版备份后立即触发一次幂等目录升级，防止失效预设复活
                ModelStore.ensureCatalogSynced(ctx);

                JSONArray customAiArr = ocr.optJSONArray("aiCustomTargets");
                if (customAiArr != null) {
                    List<AiTargetStore.Target> customTargets = new ArrayList<>();
                    for (int i = 0; i < customAiArr.length(); i++) {
                        JSONObject co = customAiArr.optJSONObject(i);
                        if (co == null) continue;
                        String cid = co.optString("id", "").trim();
                        if (cid.isEmpty() || AiTargetStore.isPresetId(cid)) continue;
                        String clbl = co.optString("label", "").trim();
                        String cpkg = co.optString("pkg", "").trim();
                        String curl = co.optString("url", "").trim();
                        if (cpkg.isEmpty() && curl.isEmpty()) continue;
                        customTargets.add(new AiTargetStore.Target(cid, clbl, cpkg, curl));
                    }
                    AiTargetStore.saveCustomTargets(ctx, customTargets);
                }

                JSONObject aiObj = ocr.optJSONObject("aiTarget");
                if (aiObj != null) {
                    AiTargetStore.save(ctx, new AiTargetStore.Target(
                            aiObj.optString("id", AiTargetStore.ID_AI_STUDIO),
                            aiObj.optString("label", "AI Studio"),
                            aiObj.optString("pkg", ""),
                            aiObj.optString("url", MainActivity.AI_STUDIO_URL)));
                }
            }

            // 3. 久坐提醒
            JSONObject health = root.optJSONObject("health");
            if (health != null) {
                HealthReminder.Config d = HealthReminder.defaultConfig();
                HealthReminder.Config hc = new HealthReminder.Config();
                hc.enabled = health.optBoolean("enabled", d.enabled);
                hc.focusMin = Math.max(1, health.optInt("focusMin", d.focusMin));
                hc.warnMin = Math.max(0, health.optInt("warnMin", d.warnMin));
                hc.restMin = Math.max(1, health.optInt("restMin", d.restMin));
                hc.idleMin = Math.max(0, health.optInt("idleMin", d.idleMin));
                hc.snoozeMin = Math.max(1, health.optInt("snoozeMin", d.snoozeMin));
                hc.snoozeMax = Math.max(0, health.optInt("snoozeMax", d.snoozeMax));
                hc.dockLink = health.optBoolean("dockLink", d.dockLink);
                hc.postureAlt = health.optBoolean("postureAlt", d.postureAlt);
                hc.eyeCare20 = health.optBoolean("eyeCare20", d.eyeCare20);
                hc.restEndSound = health.optBoolean("restEndSound", d.restEndSound);
                hc.dimOnRest = health.optBoolean("dimOnRest", d.dimOnRest);
                hc.dailyGoalMin = Math.max(0, health.optInt("dailyGoalMin", d.dailyGoalMin));
                hc.stretch = health.optString("stretch", d.stretch);
                HealthReminder.saveConfig(ctx, hc);
            }

            // 3.5 按天专注统计历史
            JSONObject histObj = root.optJSONObject("focusHistory");
            if (histObj != null) {
                TreeMap<String, HealthReminder.DayStat> incoming = new TreeMap<>();
                Iterator<String> it = histObj.keys();
                while (it.hasNext()) {
                    String day = it.next();
                    if (day == null || day.length() != 10) continue;
                    JSONObject item = histObj.optJSONObject(day);
                    if (item == null) continue;
                    long ms = Math.max(0L, Math.min(24L * 3600000L, item.optLong("ms", 0L)));
                    int r = Math.max(0, item.optInt("r", 0));
                    if (ms > 0L || r > 0) {
                        incoming.put(day, new HealthReminder.DayStat(day, ms, r));
                    }
                }
                HealthReminder.mergeFocusHistory(ctx, incoming);
            }

            // 3.6 模块掐表器预设
            JSONArray mtArr = root.optJSONArray("moduleTimers");
            if (mtArr != null && mtArr.length() > 0) {
                List<ModuleTimerManager.ModulePreset> presets = new ArrayList<>();
                for (int i = 0; i < mtArr.length(); i++) {
                    JSONObject o = mtArr.optJSONObject(i);
                    if (o == null) continue;
                    String n = o.optString("n", "").trim();
                    int m = o.optInt("m", 0);
                    if (!n.isEmpty()) {
                        presets.add(new ModuleTimerManager.ModulePreset(n, m));
                    }
                }
                if (!presets.isEmpty()) {
                    ModuleTimerManager.savePresets(ctx, presets);
                }
            }

            // 4. 倒数日
            JSONArray cdArr = root.optJSONArray("countdowns");
            if (cdArr != null) {
                List<CountdownStore.Event> events = new ArrayList<>();
                for (int i = 0; i < cdArr.length(); i++) {
                    JSONObject o = cdArr.optJSONObject(i);
                    if (o == null) continue;
                    String name = o.optString("name", "").trim();
                    int y = o.optInt("y", 0);
                    int m = o.optInt("m", 0);
                    int d = o.optInt("d", 0);
                    if (!name.isEmpty() && y > 0 && m > 0 && d > 0) {
                        events.add(new CountdownStore.Event(
                                o.optLong("id", System.nanoTime() + i), name, y, m, d,
                                o.optBoolean("star", false),
                                o.optInt("sy", 0), o.optInt("sm", 0), o.optInt("sd", 0)));
                    }
                }
                CountdownStore.save(ctx, events);
            }

            // 4.5 生词速记本
            JSONArray vocabArr = root.optJSONArray("vocab");
            if (vocabArr != null) {
                List<VocabStore.Entry> vocabList = new ArrayList<>();
                for (int i = 0; i < vocabArr.length(); i++) {
                    JSONObject o = vocabArr.optJSONObject(i);
                    if (o == null) continue;
                    String w = o.optString("w", "").trim();
                    if (!w.isEmpty()) {
                        vocabList.add(new VocabStore.Entry(
                                o.optLong("id", System.nanoTime() + i),
                                w,
                                o.optString("ph", ""),
                                o.optString("m", ""),
                                o.optBoolean("ok", false),
                                o.optLong("t", System.currentTimeMillis())));
                    }
                }
                VocabStore.save(ctx, vocabList);
            }

            // 4.6 艾宾浩斯复习日历（配置 + 可选日期备忘）
            JSONObject ebObj = root.optJSONObject("ebbinghaus");
            if (ebObj != null) {
                ReviewCalendarStore.Config rc = ReviewCalendarStore.defaultConfig();
                JSONArray intArr = ebObj.optJSONArray("intervals");
                if (intArr != null && intArr.length() > 0) {
                    int[] tmp = new int[intArr.length()];
                    for (int i = 0; i < intArr.length(); i++) {
                        tmp[i] = intArr.optInt(i, 0);
                    }
                    rc.intervals = tmp;
                }
                rc.startDateKey = ebObj.optString("startDate", "").trim();
                rc.showOnHome = ebObj.optBoolean("showOnHome", true);
                rc.dayCutoffHour = ebObj.optInt("dayCutoffHour",
                        com.shuatidazi.app.review.EbbinghausCalendar.DEFAULT_DAY_CUTOFF_HOUR);
                rc.notifyEnabled = ebObj.optBoolean("notifyEnabled", false);
                rc.notifyHour = ebObj.optInt("notifyHour", 8);
                rc.notifyMinute = ebObj.optInt("notifyMinute", 30);
                ReviewCalendarStore.saveConfigInternal(ctx, rc, false);

                JSONObject memosObj = ebObj.optJSONObject("memos");
                if (memosObj != null) {
                    TreeMap<String, String> incomingMemos = new TreeMap<>();
                    Iterator<String> mit = memosObj.keys();
                    while (mit.hasNext()) {
                        String k = mit.next();
                        String v = memosObj.optString(k, "").trim();
                        if (!v.isEmpty()) incomingMemos.put(k, v);
                    }
                    ReviewCalendarStore.saveMemosInternal(ctx, incomingMemos, false);
                }
            }

            // 4.7 命名保存常用名称与偏好
            JSONObject snObj = root.optJSONObject("saveNames");
            if (snObj != null) {
                JSONArray snArr = snObj.optJSONArray("history");
                if (snArr != null) {
                    List<String> names = new ArrayList<>();
                    for (int i = 0; i < snArr.length(); i++) {
                        String n = snArr.optString(i, "").trim();
                        if (!n.isEmpty() && !names.contains(n)) names.add(n);
                    }
                    com.shuatidazi.app.redact.SaveNameStore.saveHistoryInternal(ctx, names, false);
                }
                com.shuatidazi.app.redact.SaveNameStore.setOptionsInternal(
                        ctx,
                        snObj.optBoolean("appendTs", true),
                        snObj.optBoolean("stampHeader", false),
                        false);
            }

            // 4.8 AI 速问最近对话记录
            JSONArray chatArr = root.optJSONArray("chatSessions");
            if (chatArr != null) {
                ChatHistoryStore.restoreFromJsonArray(ctx, chatArr);
            }

            // 4.9 自定义 AI 角色与提示词模板（兼容旧版无 prompts 字段的备份）
            JSONObject promptsObj = root.optJSONObject("prompts");
            if (promptsObj != null) {
                PromptStore.restoreFromBackupJson(ctx, promptsObj, false);
            }

            // 5. 快捷开关
            JSONObject prefs = root.optJSONObject("prefs");
            if (prefs != null) {
                sp.edit()
                        .putBoolean(MainActivity.KEY_ENABLE_ALT_A,
                                prefs.optBoolean("enableAltA", true))
                        .putBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK,
                                prefs.optBoolean("enablePhraseDock", true))
                        .putBoolean(MainActivity.KEY_HIDE_FROM_RECENTS,
                                prefs.optBoolean("hideFromRecentsV2", false))
                        .putBoolean(MainActivity.KEY_KEEP_ALIVE_FGS,
                                prefs.optBoolean("keepAliveFgs", true))
                        .apply();
            }

            PhraseDockManager.refreshIfVisible(ctx);
            KeepAliveForegroundService.syncWithPreference(ctx);
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            restoring = false;
        }
    }
}

package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import com.shuatidazi.app.backup.BackupCrypto;
import com.shuatidazi.app.backup.BackupSection;
import com.shuatidazi.app.backup.BuiltinBackupSections;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地持久化存储协调器（卸载重装后仍可自动恢复）。
 *
 * 将常用语、文字识别渠道/模型与 API Key、久坐提醒设置、倒数日、生词本、艾宾浩斯日历、
 * 命名保存、AI 对话历史、自定义提示词与快捷开关统一保存在公共文档目录：
 * Documents/Shuatidazi/shuatidazi_data.json（自动落盘时 API Key 经 AES-256-GCM 混淆加密）。
 * 加解密逻辑已拆至 {@link BackupCrypto}，各业务分区已拆至 {@link BuiltinBackupSections}。
 */
public final class LocalDataStore {
    private LocalDataStore() {}

    private static final String DIR_NAME = "Shuatidazi";
    private static final String FILE_NAME = "shuatidazi_data.json";
    private static final String KEY_SYNCED = "local_store_synced_v1";
    private static final String KEY_LAST_SAVED_MS = "local_store_last_saved_ms";
    private static final long SAVE_DEBOUNCE_MS = 600L;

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
        return BackupCrypto.encryptJsonPayload(plainJson, passphrase.trim());
    }

    /** 判断备份文本是否为 AES-256-GCM 加密包。 */
    public static boolean isEncryptedPayload(String rawText) {
        return BackupCrypto.isEncryptedPayload(rawText);
    }

    /** 导入 SAF 备份文本（自动识别明文 JSON 或 AES-256-GCM 加密包）。 */
    public static boolean importPayload(Context ctx, String rawText, String passphrase) throws Exception {
        if (ctx == null || rawText == null || rawText.trim().isEmpty()) return false;
        String jsonToRestore = rawText.trim();
        if (BackupCrypto.isEncryptedPayload(jsonToRestore)) {
            if (passphrase == null || passphrase.trim().isEmpty()) {
                throw new IllegalArgumentException("该备份已加密，请输入解密口令");
            }
            jsonToRestore = BackupCrypto.decryptJsonPayload(jsonToRestore, passphrase.trim());
        }
        boolean ok = restoreFromJsonString(ctx.getApplicationContext(), jsonToRestore);
        if (ok) {
            saveAsync(ctx.getApplicationContext());
        }
        return ok;
    }

    /** 兼容旧调用方与单测：委托 {@link BackupCrypto#protectApiKeyForDisk(String)}。 */
    public static String protectApiKeyForDisk(String plainKey) {
        return BackupCrypto.protectApiKeyForDisk(plainKey);
    }

    /** 兼容旧调用方与单测：委托 {@link BackupCrypto#unprotectApiKeyFromDisk(String)}。 */
    public static String unprotectApiKeyFromDisk(String storedKey) {
        return BackupCrypto.unprotectApiKeyFromDisk(storedKey);
    }

    private static String buildSnapshotJson(Context ctx, boolean includeApiKeys, boolean encryptKeysForAutoDisk) throws Exception {
        JSONObject root = new JSONObject();
        root.put("version", 2);
        root.put("updatedAt", System.currentTimeMillis());
        BackupSection.BackupOptions options = new BackupSection.BackupOptions(includeApiKeys, encryptKeysForAutoDisk);
        for (BackupSection section : BuiltinBackupSections.all()) {
            section.exportTo(ctx, root, options);
        }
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
            for (BackupSection section : BuiltinBackupSections.all()) {
                section.restoreFrom(ctx, root);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            restoring = false;
        }
    }
}

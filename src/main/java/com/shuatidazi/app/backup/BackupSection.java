package com.shuatidazi.app.backup;

import android.content.Context;

import org.json.JSONObject;

/**
 * 备份分区导出/恢复协议：
 * 每个业务 Store 注册一个独立的 {@link BackupSection}，避免中心备份文件持续膨胀。
 */
public interface BackupSection {
    /** 备份导出选项。 */
    final class BackupOptions {
        public final boolean includeApiKeys;
        public final boolean encryptKeysForAutoDisk;

        public BackupOptions(boolean includeApiKeys, boolean encryptKeysForAutoDisk) {
            this.includeApiKeys = includeApiKeys;
            this.encryptKeysForAutoDisk = encryptKeysForAutoDisk;
        }
    }

    void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception;

    void restoreFrom(Context ctx, JSONObject root) throws Exception;
}

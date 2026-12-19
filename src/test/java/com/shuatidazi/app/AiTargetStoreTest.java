package com.shuatidazi.app;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AiTargetStoreTest {

    @Test
    public void isWebApkPackage_identifiesChromeAndBrowserWebApks() {
        assertTrue(AiTargetStore.isWebApkPackage("org.chromium.webapk.a1b2c3d4e5"));
        assertTrue(AiTargetStore.isWebApkPackage("ORG.CHROMIUM.WEBAPK.XYZ"));
        assertTrue(AiTargetStore.isWebApkPackage("com.microsoft.emmx.webapk.123"));

        assertFalse(AiTargetStore.isWebApkPackage("com.google.android.apps.bard"));
        assertFalse(AiTargetStore.isWebApkPackage("com.deepseek.chat"));
        assertFalse(AiTargetStore.isWebApkPackage("com.aliyun.tongyi"));
        assertFalse(AiTargetStore.isWebApkPackage(""));
        assertFalse(AiTargetStore.isWebApkPackage(null));
    }

    @Test
    public void targetConstructor_normalizesNullAndWhitespaceFields() {
        AiTargetStore.Target t = new AiTargetStore.Target(null, "  ", null, "  https://example.com  ");
        assertEquals(AiTargetStore.ID_AI_STUDIO, t.id);
        assertEquals("AI Studio", t.label);
        assertEquals("", t.packageName);
        assertEquals("https://example.com", t.url);
    }

    @Test
    public void describe_formatsPresetsCustomAppAndUrl() {
        assertTrue(AiTargetStore.describe(AiTargetStore.PRESETS[0]).contains("AI Studio"));
        assertTrue(AiTargetStore.describe(new AiTargetStore.Target(
                AiTargetStore.ID_CUSTOM_APP, "豆包", "com.larus.nova", "")).contains("com.larus.nova"));
        assertTrue(AiTargetStore.describe(new AiTargetStore.Target(
                AiTargetStore.ID_CUSTOM_URL, "自定义", "", "https://chat.example.com")).contains("https://chat.example.com"));
    }
}

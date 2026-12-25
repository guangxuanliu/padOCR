package com.shuatidazi.app;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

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

    @Test
    public void sameTarget_matchesPresetsAppsAndUrls() {
        assertTrue(AiTargetStore.sameTarget(AiTargetStore.PRESETS[0],
                new AiTargetStore.Target(AiTargetStore.ID_AI_STUDIO, "Renamed", "", "https://other.example")));
        assertFalse(AiTargetStore.sameTarget(AiTargetStore.PRESETS[0], AiTargetStore.PRESETS[1]));
        assertFalse(AiTargetStore.sameTarget(AiTargetStore.PRESETS[1],
                new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_APP, "Gemini", "com.google.android.apps.bard", "")));

        AiTargetStore.Target app1 = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_APP, "豆包", "com.larus.nova", "");
        AiTargetStore.Target app2 = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_APP, "Doubao", "COM.LARUS.NOVA", "");
        assertTrue(AiTargetStore.sameTarget(app1, app2));

        AiTargetStore.Target url1 = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_URL, "MyAI", "", "https://chat.example.com");
        AiTargetStore.Target url2 = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_URL, "Other", "", "HTTPS://CHAT.EXAMPLE.COM");
        assertTrue(AiTargetStore.sameTarget(url1, url2));
        assertFalse(AiTargetStore.sameTarget(app1, url1));
        assertFalse(AiTargetStore.sameTarget(app1, null));
    }

    @Test
    public void upsertCustomTargetList_dedupsIgnoresPresetsAndCapsSize() {
        AiTargetStore.Target a = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_APP, "豆包", "com.larus.nova", "");
        AiTargetStore.Target b = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_URL, "Kimi", "", "https://kimi.moonshot.cn");
        AiTargetStore.Target aUpdated = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_APP, "豆包新版", "com.larus.nova", "");

        List<AiTargetStore.Target> list = AiTargetStore.upsertCustomTargetList(Collections.singletonList(a), AiTargetStore.PRESETS[1]);
        assertEquals(1, list.size());
        assertEquals("豆包", list.get(0).label);

        list = AiTargetStore.upsertCustomTargetList(list, b);
        assertEquals(2, list.size());
        assertEquals("Kimi", list.get(0).label);

        list = AiTargetStore.upsertCustomTargetList(list, aUpdated);
        assertEquals(2, list.size());
        assertEquals("豆包新版", list.get(0).label);
        assertEquals("Kimi", list.get(1).label);

        List<AiTargetStore.Target> many = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            many.add(new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_URL, "AI" + i, "", "https://ai" + i + ".example.com"));
        }
        List<AiTargetStore.Target> capped = AiTargetStore.upsertCustomTargetList(many,
                new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_URL, "Newest", "", "https://new.example.com"));
        assertEquals(AiTargetStore.MAX_CUSTOM_TARGETS, capped.size());
        assertEquals("Newest", capped.get(0).label);
    }

    @Test
    public void mergeSelectableTargets_includesPresetsCustomAndLegacyCurrent() {
        AiTargetStore.Target custom = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_APP, "豆包", "com.larus.nova", "");
        AiTargetStore.Target legacyCurrent = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_URL, "旧自定义", "", "https://old.example.com");

        List<AiTargetStore.Target> merged = AiTargetStore.mergeSelectableTargets(
                legacyCurrent, Arrays.asList(custom, AiTargetStore.PRESETS[0], custom));
        assertEquals(AiTargetStore.PRESETS.length + 2, merged.size());
        assertEquals(AiTargetStore.ID_AI_STUDIO, merged.get(0).id);
        assertTrue(AiTargetStore.sameTarget(custom, merged.get(AiTargetStore.PRESETS.length)));
        assertTrue(AiTargetStore.sameTarget(legacyCurrent, merged.get(AiTargetStore.PRESETS.length + 1)));
    }

    @Test
    public void customTargetsJson_roundTripsAndSkipsInvalidEntries() {
        AiTargetStore.Target app = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_APP, "豆包", "com.larus.nova", "");
        AiTargetStore.Target url = new AiTargetStore.Target(AiTargetStore.ID_CUSTOM_URL, "Claude", "", "https://claude.ai");

        String json = AiTargetStore.serializeCustomTargetsJson(Arrays.asList(app, AiTargetStore.PRESETS[2], url));
        List<AiTargetStore.Target> parsed = AiTargetStore.parseCustomTargetsJson(json);
        assertEquals(2, parsed.size());
        assertTrue(AiTargetStore.sameTarget(app, parsed.get(0)));
        assertEquals("豆包", parsed.get(0).label);
        assertTrue(AiTargetStore.sameTarget(url, parsed.get(1)));
        assertEquals("https://claude.ai", parsed.get(1).url);

        String messy = "[{\"id\":\"gemini\",\"label\":\"Gemini\",\"pkg\":\"com.google.android.apps.bard\"},"
                + "{\"id\":\"custom_app\",\"label\":\"Empty\",\"pkg\":\"\",\"url\":\"\"},"
                + "{\"id\":\"custom_url\",\"label\":\"Valid\",\"pkg\":\"\",\"url\":\"https://v.example\"}]";
        List<AiTargetStore.Target> cleaned = AiTargetStore.parseCustomTargetsJson(messy);
        assertEquals(1, cleaned.size());
        assertEquals("Valid", cleaned.get(0).label);
        assertTrue(AiTargetStore.parseCustomTargetsJson("not-json").isEmpty());
    }

    @Test
    public void formatLabels_formatsAndTruncatesLongNames() {
        assertEquals("AI Studio ▾", AiTargetStore.formatChipLabel(AiTargetStore.PRESETS[0]));
        assertEquals("AI Studio▾", AiTargetStore.formatDockLabel(AiTargetStore.PRESETS[0]));
        assertEquals("Gemini ▾", AiTargetStore.formatChipLabel(AiTargetStore.PRESETS[1]));
        assertEquals("Gemini▾", AiTargetStore.formatDockLabel(AiTargetStore.PRESETS[1]));
        assertEquals("AI Studio ▾", AiTargetStore.formatChipLabel(null));

        AiTargetStore.Target longTarget = new AiTargetStore.Target(
                AiTargetStore.ID_CUSTOM_APP, "123456789012", "com.example.long", "");
        assertEquals("12345678… ▾", AiTargetStore.formatChipLabel(longTarget));
        assertEquals("12345678…▾", AiTargetStore.formatDockLabel(longTarget));
    }
}

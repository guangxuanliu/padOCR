package com.shuatidazi.app.redact;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SaveNameStoreTest {

    private static Date fixedDate(int year, int month, int day, int hour, int min, int sec) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.YEAR, year);
        cal.set(Calendar.MONTH, month - 1);
        cal.set(Calendar.DAY_OF_MONTH, day);
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, min);
        cal.set(Calendar.SECOND, sec);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTime();
    }

    @Test
    public void sanitizeFileNameBase_handlesChineseSpacesIllegalCharsAndExtensions() {
        assertEquals("码上成公", SaveNameStore.sanitizeFileNameBase("  码上成公  "));
        assertEquals("Obsidian_解析", SaveNameStore.sanitizeFileNameBase("Obsidian/解析.png"));
        assertEquals("微信小程序", SaveNameStore.sanitizeFileNameBase("...微信小程序.JPG..."));
        assertEquals("A_B_C", SaveNameStore.sanitizeFileNameBase("A:*?\"<>|B\\C"));
        assertEquals("", SaveNameStore.sanitizeFileNameBase("///...___   "));
        assertEquals("", SaveNameStore.sanitizeFileNameBase(null));
    }

    @Test
    public void sanitizeFileNameBase_truncatesVeryLongNames() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 80; i++) sb.append('测');
        String cleaned = SaveNameStore.sanitizeFileNameBase(sb.toString());
        assertEquals(SaveNameStore.MAX_NAME_LENGTH, cleaned.length());
    }

    @Test
    public void buildDisplayFileName_withAndWithoutTimestamp() {
        Date d = fixedDate(2026, 12, 19, 15, 20, 31);
        assertEquals("码上成公_20261219_152031.png",
                SaveNameStore.buildDisplayFileName("码上成公", true, d));
        assertEquals("码上成公.png",
                SaveNameStore.buildDisplayFileName("码上成公", false, d));
        assertEquals("ShuatiBuddy_20261219_152031.png",
                SaveNameStore.buildDisplayFileName("   ", false, d));
    }

    @Test
    public void withCollisionSuffix_appendsIndexBeforePng() {
        assertEquals("码上成公.png", SaveNameStore.withCollisionSuffix("码上成公.png", 1));
        assertEquals("码上成公_2.png", SaveNameStore.withCollisionSuffix("码上成公.png", 2));
        assertEquals("Obsidian_10.png", SaveNameStore.withCollisionSuffix("Obsidian.png", 10));
    }

    @Test
    public void formatBannerLabel_prependsPrefixWithoutDuplicating() {
        assertEquals("来源：码上成公", SaveNameStore.formatBannerLabel("  码上成公\n"));
        assertEquals("来源：Obsidian", SaveNameStore.formatBannerLabel("来源：Obsidian"));
        assertEquals("来源:微信小程序", SaveNameStore.formatBannerLabel("来源:微信小程序"));
        assertEquals("", SaveNameStore.formatBannerLabel("   "));
    }

    @Test
    public void mergeHistoryList_movesLatestToFrontDedupesAndCaps() {
        List<String> existing = Arrays.asList("Obsidian", "码上成公", "微信小程序");
        List<String> merged = SaveNameStore.mergeHistoryList(existing, "码上成公", 12);
        assertEquals(Arrays.asList("码上成公", "Obsidian", "微信小程序"), merged);

        List<String> capped = SaveNameStore.mergeHistoryList(existing, "粉笔", 3);
        assertEquals(Arrays.asList("粉笔", "Obsidian", "码上成公"), capped);
        assertTrue(capped.size() <= 3);
    }
}

package com.shuatidazi.app.health;

import com.shuatidazi.app.HealthReminder;

import org.junit.Test;

import java.util.Calendar;
import java.util.Locale;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FocusStatsStoreTest {

    @Test
    public void formatDurationShortOmitsZeroMinutesOnExactHours() {
        assertEquals("0分钟", FocusStatsStore.formatDurationShort(0L));
        assertEquals("45分钟", FocusStatsStore.formatDurationShort(45L * 60_000L));
        assertEquals("5小时", FocusStatsStore.formatDurationShort(300L * 60_000L));
        assertEquals("3小时25分钟", FocusStatsStore.formatDurationShort(205L * 60_000L));
        assertEquals("1小时", FocusStatsStore.formatDurationShort(60L * 60_000L));
    }

    @Test
    public void parseAndSerializeHistoryJsonFiltersClampsAndTrims() {
        String raw = "{"
                + "\"2026-12-29\":{\"ms\":3600000,\"r\":2},"
                + "\"2026-12-30\":{\"ms\":999999999,\"r\":-3},"
                + "\"bad-key\":{\"ms\":600000,\"r\":1},"
                + "\"2026-12-28\":{\"ms\":0,\"r\":0}"
                + "}";
        TreeMap<String, HealthReminder.DayStat> parsed = FocusStatsStore.parseHistoryJson(raw);
        assertEquals(2, parsed.size());
        assertEquals(3600000L, parsed.get("2026-12-29").focusMs);
        assertEquals(2, parsed.get("2026-12-29").rounds);
        assertEquals(24L * 3600000L, parsed.get("2026-12-30").focusMs);
        assertEquals(0, parsed.get("2026-12-30").rounds);

        // Exceed MAX_HISTORY_DAYS (180) and verify oldest entries are trimmed
        TreeMap<String, HealthReminder.DayStat> big = new TreeMap<>();
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(2026, Calendar.JANUARY, 1);
        String firstKey = FocusStatsStore.dateKey(cal);
        for (int i = 0; i < FocusStatsStore.MAX_HISTORY_DAYS + 5; i++) {
            String k = FocusStatsStore.dateKey(cal);
            big.put(k, new HealthReminder.DayStat(k, 120_000L, 1));
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        String lastKey = big.lastKey();
        String serialized = FocusStatsStore.toHistoryJson(big);
        TreeMap<String, HealthReminder.DayStat> roundTrip = FocusStatsStore.parseHistoryJson(serialized);
        assertEquals(FocusStatsStore.MAX_HISTORY_DAYS, roundTrip.size());
        assertFalse(roundTrip.containsKey(firstKey));
        assertTrue(roundTrip.containsKey(lastKey));

        assertEquals("{}", FocusStatsStore.toHistoryJson(null));
        assertTrue(FocusStatsStore.parseHistoryJson("not-json").isEmpty());
    }

    @Test
    public void computeStreakDaysHandlesTodayGraceAndBreaks() {
        Calendar today = Calendar.getInstance();
        today.clear();
        today.set(2026, Calendar.DECEMBER, 31);

        TreeMap<String, HealthReminder.DayStat> map = new TreeMap<>();
        map.put("2026-12-31", new HealthReminder.DayStat("2026-12-31", 120_000L, 1));
        map.put("2026-12-30", new HealthReminder.DayStat("2026-12-30", 180_000L, 1));
        map.put("2026-12-29", new HealthReminder.DayStat("2026-12-29", 60_000L, 1));
        map.put("2026-12-27", new HealthReminder.DayStat("2026-12-27", 600_000L, 2));
        assertEquals(3, FocusStatsStore.computeStreakDays(map, today));

        // Today < 1 min should still preserve streak through yesterday
        map.put("2026-12-31", new HealthReminder.DayStat("2026-12-31", 30_000L, 0));
        assertEquals(2, FocusStatsStore.computeStreakDays(map, today));

        // Missing yesterday breaks streak immediately
        map.remove("2026-12-30");
        assertEquals(0, FocusStatsStore.computeStreakDays(map, today));

        assertEquals(0, FocusStatsStore.computeStreakDays(null, today));
        assertEquals(String.format(Locale.US, "%04d-%02d-%02d", 2026, 12, 31), FocusStatsStore.dateKey(today));
    }
}

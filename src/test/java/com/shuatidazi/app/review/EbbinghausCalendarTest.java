package com.shuatidazi.app.review;

import org.junit.Test;

import java.util.Calendar;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EbbinghausCalendarTest {

    @Test
    public void testComputeDefaultReviewDatesBackward() {
        List<EbbinghausCalendar.ReviewDateEntry> list = EbbinghausCalendar.computeReviewDates(
                "2026-12-19", EbbinghausCalendar.DEFAULT_INTERVALS, "", false);
        assertEquals(6, list.size());
        assertEquals("2026-12-18", list.get(0).dateKey);
        assertEquals("12/18", list.get(0).shortSlash);
        assertEquals(1, list.get(0).offsetDays);
        assertEquals(1, list.get(0).roundIndex);
        assertEquals("2026-12-17", list.get(1).dateKey);
        assertEquals("2026-12-15", list.get(2).dateKey);
        assertEquals("2026-12-12", list.get(3).dateKey);
        assertEquals("2026-12-04", list.get(4).dateKey);
        assertEquals("2026-11-19", list.get(5).dateKey);
        assertEquals("12/18 · 12/17 · 12/15 · 12/12 · 12/04 · 11/19",
                EbbinghausCalendar.formatSummaryLine(list, " · "));
    }

    @Test
    public void testStartDateFilteringAndLeapYearShift() {
        List<EbbinghausCalendar.ReviewDateEntry> filtered = EbbinghausCalendar.computeReviewDates(
                "2026-12-19", EbbinghausCalendar.DEFAULT_INTERVALS, "2026-12-15", false);
        assertEquals(3, filtered.size());
        assertEquals("2026-12-18", filtered.get(0).dateKey);
        assertEquals("2026-12-17", filtered.get(1).dateKey);
        assertEquals("2026-12-15", filtered.get(2).dateKey);

        List<EbbinghausCalendar.ReviewDateEntry> all = EbbinghausCalendar.computeReviewDates(
                "2026-12-19", EbbinghausCalendar.DEFAULT_INTERVALS, "2026-12-15", true);
        assertEquals(6, all.size());
        assertFalse(all.get(2).beforeStart);
        assertTrue(all.get(3).beforeStart);

        // 闰年 2024-03-01 往前推 1 天应为 2024-02-29
        assertEquals("2024-02-29", EbbinghausCalendar.shiftDate("2024-03-01", -1));
        // 平年 2026-03-01 往前推 1 天应为 2026-02-28
        assertEquals("2026-02-28", EbbinghausCalendar.shiftDate("2026-03-01", -1));
    }

    @Test
    public void testForwardFutureDatesAcrossYearBoundary() {
        List<EbbinghausCalendar.ReviewDateEntry> future = EbbinghausCalendar.computeFutureDates(
                "2026-12-19", EbbinghausCalendar.DEFAULT_INTERVALS);
        assertEquals(6, future.size());
        assertEquals("2026-12-20", future.get(0).dateKey);
        assertEquals("2026-12-21", future.get(1).dateKey);
        assertEquals("2026-12-23", future.get(2).dateKey);
        assertEquals("2026-12-26", future.get(3).dateKey);
        assertEquals("2027-01-03", future.get(4).dateKey);
        assertEquals("2027-01-18", future.get(5).dateKey);
    }

    @Test
    public void testLogicalDayCutoffAt4Am() {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(2026, Calendar.DECEMBER, 19, 2, 30, 0);
        // 凌晨 2:30 在 4:00 换日规则下仍算 2026-12-18
        assertEquals("2026-12-18", EbbinghausCalendar.todayKey(c.getTimeInMillis(), 4));
        // 0:00 换日规则下算 2026-12-19
        assertEquals("2026-12-19", EbbinghausCalendar.todayKey(c.getTimeInMillis(), 0));

        c.set(2026, Calendar.DECEMBER, 19, 4, 0, 0);
        assertEquals("2026-12-19", EbbinghausCalendar.todayKey(c.getTimeInMillis(), 4));
    }

    @Test
    public void testIntervalParsingAndValidation() {
        int[] parsed = EbbinghausCalendar.parseIntervalsStrict("7, 1，2、15 4 / 30 · 7");
        assertNotNull(parsed);
        assertArrayEquals(new int[]{1, 2, 4, 7, 15, 30}, parsed);

        assertNull(EbbinghausCalendar.parseIntervalsStrict(""));
        assertNull(EbbinghausCalendar.parseIntervalsStrict("0, 1, 2"));
        assertNull(EbbinghausCalendar.parseIntervalsStrict("1, abc, 7"));
        assertNull(EbbinghausCalendar.parseIntervalsStrict("1, 400"));

        assertTrue(EbbinghausCalendar.isValidDateKey("2024-02-29"));
        assertFalse(EbbinghausCalendar.isValidDateKey("2026-02-29"));
        assertFalse(EbbinghausCalendar.isValidDateKey("2026-13-01"));
    }

    @Test
    public void testComputeNextTriggerMillis() {
        Calendar now = Calendar.getInstance();
        now.clear();
        now.set(2026, Calendar.DECEMBER, 19, 8, 0, 0);
        long t1 = EbbinghausCalendar.computeNextTriggerMillis(now.getTimeInMillis(), 8, 30);
        Calendar c1 = Calendar.getInstance();
        c1.setTimeInMillis(t1);
        assertEquals(19, c1.get(Calendar.DAY_OF_MONTH));
        assertEquals(8, c1.get(Calendar.HOUR_OF_DAY));
        assertEquals(30, c1.get(Calendar.MINUTE));

        // 09:00 已过 08:30，应顺延到次日 08:30
        now.set(2026, Calendar.DECEMBER, 19, 9, 0, 0);
        long t2 = EbbinghausCalendar.computeNextTriggerMillis(now.getTimeInMillis(), 8, 30);
        Calendar c2 = Calendar.getInstance();
        c2.setTimeInMillis(t2);
        assertEquals(20, c2.get(Calendar.DAY_OF_MONTH));
        assertEquals(8, c2.get(Calendar.HOUR_OF_DAY));
        assertEquals(30, c2.get(Calendar.MINUTE));
    }
}

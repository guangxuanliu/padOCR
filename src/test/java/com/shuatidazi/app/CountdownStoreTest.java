package com.shuatidazi.app;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CountdownStoreTest {

    @Test
    public void daysLeftProgressAndElapsedStudyDays() {
        long todayMid = CountdownStore.Event.midnightMillis(2026, 12, 31);
        CountdownStore.Event e = new CountdownStore.Event(
                1L, "山东事业编", 2027, 3, 22, true, 2026, 12, 16);

        assertEquals(81, e.daysLeftAt(todayMid));
        assertEquals("还有 81 天", CountdownStore.daysLabelAt(e, todayMid));
        assertEquals(15, e.elapsedStudyDaysAt(todayMid));
        // 15 / (15 + 81) = 15.625% -> 16%
        assertEquals(16, e.progressPercentAt(todayMid));

        // 起始日当天
        assertEquals(0, e.progressPercentAt(CountdownStore.Event.midnightMillis(2026, 12, 16)));
        assertEquals(0, e.elapsedStudyDaysAt(CountdownStore.Event.midnightMillis(2026, 12, 16)));
        // 目标日当天
        assertEquals(100, e.progressPercentAt(CountdownStore.Event.midnightMillis(2027, 3, 22)));
        assertEquals("就是今天！", CountdownStore.daysLabelAt(e, CountdownStore.Event.midnightMillis(2027, 3, 22)));
        // 目标日之后
        assertEquals("已过 2 天", CountdownStore.daysLabelAt(e, CountdownStore.Event.midnightMillis(2027, 3, 24)));

        CountdownStore.Event noStart = new CountdownStore.Event(2L, "无起始日", 2027, 3, 22);
        assertEquals(-1, noStart.progressPercentAt(todayMid));
        assertEquals(-1, noStart.elapsedStudyDaysAt(todayMid));

        CountdownStore.Event invalidRange = new CountdownStore.Event(3L, "倒挂", 2027, 1, 10, false, 2027, 1, 10);
        assertEquals(-1, invalidRange.progressPercentAt(todayMid));
        assertEquals(-1, invalidRange.elapsedStudyDaysAt(todayMid));
    }

    @Test
    public void sortAndPickPrimaryAndSecondary() {
        long todayMid = CountdownStore.Event.midnightMillis(2026, 12, 31);
        CountdownStore.Event expiredOld = new CountdownStore.Event(1L, "已过旧", 2026, 12, 1);
        CountdownStore.Event expiredNew = new CountdownStore.Event(2L, "已过新", 2026, 12, 25);
        CountdownStore.Event nearerUnstarred = new CountdownStore.Event(3L, "准考证", 2027, 2, 14); // 45 days
        CountdownStore.Event starredMain = new CountdownStore.Event(4L, "山东事业编", 2027, 3, 22, true, 0, 0, 0); // 81 days
        CountdownStore.Event later = new CountdownStore.Event(5L, "江苏事业编", 2027, 4, 18); // 108 days

        List<CountdownStore.Event> list = new ArrayList<>(Arrays.asList(
                expiredOld, later, nearerUnstarred, expiredNew, starredMain));
        CountdownStore.sortAt(list, todayMid);

        assertEquals(4L, list.get(0).id);
        assertEquals(3L, list.get(1).id);
        assertEquals(5L, list.get(2).id);
        assertEquals(2L, list.get(3).id);
        assertEquals(1L, list.get(4).id);

        CountdownStore.Event primary = CountdownStore.pickPrimaryEvent(list, todayMid);
        assertNotNull(primary);
        assertEquals(4L, primary.id);

        CountdownStore.Event secondary = CountdownStore.pickSecondaryUpcoming(list, primary.id, todayMid);
        assertNotNull(secondary);
        assertEquals(3L, secondary.id);

        assertNull(CountdownStore.pickPrimaryEvent(Arrays.asList(expiredOld, expiredNew), todayMid));
    }

    @Test
    public void isImminentSecondaryNodeDistinguishesImminentVsLater() {
        long todayMid = CountdownStore.Event.midnightMillis(2026, 12, 31);
        CountdownStore.Event primary81 = new CountdownStore.Event(1L, "山东事业编", 2027, 3, 22, true, 0, 0, 0);
        CountdownStore.Event later108 = new CountdownStore.Event(2L, "江苏事业编", 2027, 4, 18);
        CountdownStore.Event earlier45 = new CountdownStore.Event(3L, "报名截止", 2027, 2, 14);
        CountdownStore.Event soon5 = new CountdownStore.Event(4L, "打印准考证", 2027, 1, 5);
        CountdownStore.Event expired = new CountdownStore.Event(5L, "已过", 2026, 12, 20);

        assertEquals(81, primary81.daysLeftAt(todayMid));
        assertEquals(108, later108.daysLeftAt(todayMid));
        assertEquals(45, earlier45.daysLeftAt(todayMid));
        assertEquals(5, soon5.daysLeftAt(todayMid));

        assertFalse(CountdownStore.isImminentSecondaryNode(primary81, later108, todayMid));
        assertTrue(CountdownStore.isImminentSecondaryNode(primary81, earlier45, todayMid));
        assertTrue(CountdownStore.isImminentSecondaryNode(primary81, soon5, todayMid));
        assertFalse(CountdownStore.isImminentSecondaryNode(primary81, expired, todayMid));
        assertFalse(CountdownStore.isImminentSecondaryNode(primary81, null, todayMid));
    }

    @Test
    public void eventsJsonRoundTrip() {
        List<CountdownStore.Event> original = Arrays.asList(
                new CountdownStore.Event(10L, "国考", 2026, 11, 29, true, 2026, 6, 1),
                new CountdownStore.Event(20L, "省考", 2027, 3, 15, false, 0, 0, 0));
        String json = CountdownStore.toEventsJson(original);
        List<CountdownStore.Event> restored = CountdownStore.parseEventsJson(json);

        assertEquals(2, restored.size());
        assertEquals(10L, restored.get(0).id);
        assertEquals("国考", restored.get(0).name);
        assertTrue(restored.get(0).starred);
        assertEquals("2026-06-01", restored.get(0).startDateText());

        assertEquals(20L, restored.get(1).id);
        assertEquals("省考", restored.get(1).name);
        assertFalse(restored.get(1).starred);
        assertFalse(restored.get(1).hasStartDate());

        assertTrue(CountdownStore.parseEventsJson("").isEmpty());
        assertTrue(CountdownStore.parseEventsJson("not-json").isEmpty());
    }
}

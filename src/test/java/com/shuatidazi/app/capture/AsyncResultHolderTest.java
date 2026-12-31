package com.shuatidazi.app.capture;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AsyncResultHolderTest {

    @Test
    public void immediateComplete_isReadyAndConsumableOnce() throws Exception {
        AtomicInteger disposed = new AtomicInteger(0);
        AsyncResultHolder<String> holder = new AsyncResultHolder<>(s -> disposed.incrementAndGet());
        assertFalse(holder.isReady());

        holder.complete("stitched");
        assertTrue(holder.isReady());
        assertEquals("stitched", holder.takeOrAwait(1000L));
        assertFalse(holder.isReady());
        assertEquals(0, disposed.get());

        try {
            holder.takeOrAwait(100L);
            fail("Expected IllegalStateException on second consumption");
        } catch (IllegalStateException expected) {
            // ok
        }
    }

    @Test
    public void backgroundComplete_unblocksWaitingConsumer() throws Exception {
        AsyncResultHolder<String> holder = new AsyncResultHolder<>(null);
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<String> received = new AtomicReference<>();

        Thread producer = new Thread(() -> {
            try {
                started.await(1, TimeUnit.SECONDS);
                Thread.sleep(60L);
                holder.complete("async-bitmap");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        producer.start();
        started.countDown();

        received.set(holder.takeOrAwait(2000L));
        producer.join(1000L);
        assertEquals("async-bitmap", received.get());
    }

    @Test
    public void cancelBeforeComplete_disposesLateResultAndRejectsAwait() {
        AtomicInteger disposed = new AtomicInteger(0);
        AtomicReference<String> disposedValue = new AtomicReference<>();
        AsyncResultHolder<String> holder = new AsyncResultHolder<>(s -> {
            disposed.incrementAndGet();
            disposedValue.set(s);
        });

        holder.cancel();
        assertTrue(holder.isCancelled());
        assertFalse(holder.isReady());

        holder.complete("late-bitmap");
        assertEquals(1, disposed.get());
        assertEquals("late-bitmap", disposedValue.get());

        try {
            holder.takeOrAwait(100L);
            fail("Expected IllegalStateException after cancel");
        } catch (Exception expected) {
            assertTrue(expected instanceof IllegalStateException);
        }
    }

    @Test
    public void cancelAfterCompleteBeforeConsume_disposesUnconsumedValue() {
        AtomicInteger disposed = new AtomicInteger(0);
        AsyncResultHolder<String> holder = new AsyncResultHolder<>(s -> disposed.incrementAndGet());

        holder.complete("unused-bitmap");
        assertTrue(holder.isReady());
        holder.cancel();
        assertEquals(1, disposed.get());
        assertFalse(holder.isReady());
        assertTrue(holder.isCancelled());
    }

    @Test
    public void fail_propagatesExceptionToConsumer() {
        AsyncResultHolder<String> holder = new AsyncResultHolder<>(null);
        IllegalArgumentException boom = new IllegalArgumentException("oom");
        holder.fail(boom);
        assertFalse(holder.isReady());

        try {
            holder.takeOrAwait(500L);
            fail("Expected exception propagation");
        } catch (Exception e) {
            assertEquals(boom, e);
        }
    }
}

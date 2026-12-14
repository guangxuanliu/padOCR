package com.shuatidazi.app.core;

import android.os.Handler;
import android.os.Looper;

import java.net.HttpURLConnection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 应用统一线程调度器：替代散落的裸 new Thread(...)，提供命名守护线程与并发控制。
 */
public final class AppExecutors {
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO_EXECUTOR =
            Executors.newFixedThreadPool(3, namedFactory("sb-io-"));
    private static final ExecutorService NET_EXECUTOR =
            Executors.newFixedThreadPool(4, namedFactory("sb-net-"));

    private AppExecutors() {}

    private static ThreadFactory namedFactory(final String prefix) {
        final AtomicInteger seq = new AtomicInteger(1);
        return r -> {
            Thread t = new Thread(r, prefix + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
    }

    public static ExecutorService io() {
        return IO_EXECUTOR;
    }

    public static ExecutorService network() {
        return NET_EXECUTOR;
    }

    public static Handler mainHandler() {
        return MAIN_HANDLER;
    }

    public static void runIo(Runnable task) {
        if (task != null) IO_EXECUTOR.execute(task);
    }

    public static void runNetwork(Runnable task) {
        if (task != null) NET_EXECUTOR.execute(task);
    }

    public static void postMain(Runnable task) {
        if (task != null) MAIN_HANDLER.post(task);
    }

    public static void postMainDelayed(Runnable task, long delayMs) {
        if (task != null) MAIN_HANDLER.postDelayed(task, delayMs);
    }

    public static void disconnectQuietly(final HttpURLConnection conn) {
        if (conn == null) return;
        runIo(() -> {
            try {
                conn.disconnect();
            } catch (Throwable ignored) {
            }
        });
    }
}

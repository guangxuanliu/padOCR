package com.shuatidazi.app.capture;

import android.graphics.Bitmap;

import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * 线程安全的单次异步结果交接容器：
 * 用于长截图点击「命名保存」后立刻弹出输入窗、后台并行合成位图，并在取消或超时时自动释放延迟产出的资源。
 */
public final class AsyncResultHolder<T> {
    private final Object lock = new Object();
    private final Consumer<T> disposer;

    private boolean completed = false;
    private boolean cancelled = false;
    private boolean consumed = false;
    private T value;
    private Throwable error;

    public AsyncResultHolder(Consumer<T> disposer) {
        this.disposer = disposer;
    }

    public static AsyncResultHolder<Bitmap> forBitmap() {
        return new AsyncResultHolder<>(bmp -> {
            if (bmp != null && !bmp.isRecycled()) {
                bmp.recycle();
            }
        });
    }

    public static AsyncResultHolder<Bitmap> completedBitmap(Bitmap bmp) {
        AsyncResultHolder<Bitmap> holder = forBitmap();
        if (bmp != null && !bmp.isRecycled()) {
            holder.complete(bmp);
        } else {
            holder.fail(new IllegalStateException("图片无效或已释放"));
        }
        return holder;
    }

    /** 提交结果；若已取消或已提交过，则在锁外立即回收该对象以防内存泄漏。 */
    public void complete(T result) {
        boolean shouldDispose = false;
        synchronized (lock) {
            if (cancelled || completed) {
                shouldDispose = true;
            } else {
                value = result;
                completed = true;
                lock.notifyAll();
            }
        }
        if (shouldDispose) {
            disposeQuietly(result);
        }
    }

    /** 提交异常；若已取消或已完成则忽略。 */
    public void fail(Throwable t) {
        synchronized (lock) {
            if (cancelled || completed) {
                return;
            }
            error = (t != null) ? t : new RuntimeException("后台处理失败");
            completed = true;
            lock.notifyAll();
        }
    }

    /** 取消等待；若后台已产出结果但尚未被消费，则在锁外立即释放。 */
    public void cancel() {
        T toDispose = null;
        synchronized (lock) {
            if (cancelled) {
                return;
            }
            cancelled = true;
            if (completed && !consumed && value != null) {
                toDispose = value;
                value = null;
                consumed = true;
            }
            lock.notifyAll();
        }
        if (toDispose != null) {
            disposeQuietly(toDispose);
        }
    }

    public boolean isCancelled() {
        synchronized (lock) {
            return cancelled;
        }
    }

    public boolean isReady() {
        synchronized (lock) {
            return completed && !cancelled && !consumed && error == null && value != null;
        }
    }

    /** 阻塞等待至多 timeoutMs 毫秒并取走结果（仅可消费一次）。 */
    public T takeOrAwait(long timeoutMs) throws Exception {
        long deadlineNs = System.nanoTime() + Math.max(0L, timeoutMs) * 1_000_000L;
        synchronized (lock) {
            while (!completed && !cancelled) {
                long remainNs = deadlineNs - System.nanoTime();
                if (remainNs <= 0L) {
                    throw new TimeoutException("等待长截图合成超时");
                }
                long waitMs = remainNs / 1_000_000L;
                int waitNs = (int) (remainNs % 1_000_000L);
                try {
                    lock.wait(waitMs, waitNs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ie;
                }
            }
            if (cancelled) {
                throw new IllegalStateException("已取消保存");
            }
            if (error != null) {
                if (error instanceof Exception) {
                    throw (Exception) error;
                }
                throw new RuntimeException(error.getMessage(), error);
            }
            if (consumed) {
                throw new IllegalStateException("结果已被消费");
            }
            consumed = true;
            T out = value;
            value = null;
            return out;
        }
    }

    private void disposeQuietly(T target) {
        if (target == null || disposer == null) return;
        try {
            disposer.accept(target);
        } catch (Throwable ignored) {
        }
    }
}

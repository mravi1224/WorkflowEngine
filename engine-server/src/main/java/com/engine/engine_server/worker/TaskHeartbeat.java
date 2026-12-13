package com.engine.engine_server.worker;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

final class TaskHeartbeat {
    enum LostReason {
        LEASE_REJECTED,
        UNREACHABLE
    }

    private final Object lock = new Object();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private volatile boolean lost;
    private volatile LostReason lostReason;
    private volatile ScheduledFuture<?> future;
    private volatile Thread handlerThread;
    private volatile Runnable stopCallback;

    void onStop(Runnable stopCallback) {
        synchronized (lock) {
            this.stopCallback = stopCallback;
        }
    }

    void attach(ScheduledFuture<?> future, Thread handlerThread) {
        synchronized (lock) {
            this.future = future;
            this.handlerThread = handlerThread;
        }
    }

    void stop() {
        synchronized (lock) {
            stopped.set(true);
            ScheduledFuture<?> scheduled = future;
            if (scheduled != null) {
                scheduled.cancel(false);
            }
            if (stopCallback != null) {
                stopCallback.run();
            }
        }
    }

    boolean isStopped() {
        return stopped.get();
    }

    boolean isLost() {
        return lost;
    }

    LostReason lostReason() {
        return lostReason;
    }

    void markLost(LostReason reason) {
        synchronized (lock) {
            if (stopped.get()) {
                return;
            }
            lost = true;
            lostReason = reason;
            stopped.set(true);
            ScheduledFuture<?> scheduled = future;
            if (scheduled != null) {
                scheduled.cancel(false);
            }
            if (handlerThread != null) {
                handlerThread.interrupt();
            }
            if (stopCallback != null) {
                stopCallback.run();
            }
        }
    }
}

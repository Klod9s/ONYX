package com.onyx.perfmonitor;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;
import java.util.function.LongSupplier;

/** One deadline per recording owner, confined to the main looper. */
final class BenchmarkTimer {
    static final String MINUTES = "benchmark_minutes";
    static final String ENABLED = "benchmark_enabled";
    static final String AUTO = "benchmark_on_show";
    static final int MAX_MINUTES = 1440;

    static int minutes(SharedPreferences prefs) {
        int value = prefs.getInt(MINUTES, 5);
        return valid(value) ? value : 5;
    }

    static boolean valid(int minutes) {
        return minutes >= 1 && minutes <= MAX_MINUTES;
    }

    static int selected(SharedPreferences prefs) {
        return prefs.getBoolean(ENABLED, false) ? minutes(prefs) : 0;
    }

    static boolean onShow(SharedPreferences prefs) {
        return selected(prefs) > 0 && prefs.getBoolean(AUTO, true);
    }

    interface Queue {
        void post(Runnable task, long delay);
        void remove(Runnable task);
    }

    private final Queue queue;
    private final LongSupplier now;
    private Runnable alarm;
    private long deadline;

    BenchmarkTimer(Handler handler) {
        this(new Queue() {
            public void post(Runnable task, long delay) { handler.postDelayed(task, delay); }
            public void remove(Runnable task) { handler.removeCallbacks(task); }
        }, SystemClock::elapsedRealtime);
    }

    BenchmarkTimer(Queue queue, LongSupplier now) {
        this.queue = queue;
        this.now = now;
    }

    void start(long startedAt, int minutes, Runnable stop) {
        cancel();
        if (!valid(minutes) || startedAt < 0) return;
        deadline = startedAt + minutes * 60_000L;
        alarm = new Runnable() {
            @Override public void run() {
                if (alarm != this) return;
                long remaining = deadline - now.getAsLong();
                if (remaining > 0) {
                    queue.post(this, remaining);
                } else {
                    cancel();
                    stop.run();
                }
            }
        };
        alarm.run();
    }

    // Handler delays use uptime. Recheck elapsed time on existing sample ticks after sleep.
    void check() {
        if (alarm != null && now.getAsLong() >= deadline) alarm.run();
    }

    void cancel() {
        if (alarm != null) queue.remove(alarm);
        alarm = null;
    }
}

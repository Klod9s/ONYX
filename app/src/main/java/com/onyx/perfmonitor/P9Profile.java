package com.onyx.perfmonitor;

import android.os.Debug;
import android.os.SystemClock;

/** Opt-in stage timing. CPU is the current thread only; wall includes IPC/waiting.
 * No clocks, stamp allocations or aggregation on the disabled path.
 */
final class P9Profile {
    private final PerformanceTimings wall = new PerformanceTimings();
    private final PerformanceTimings cpu = new PerformanceTimings();

    static final class Stamp {
        final long wallNs, cpuNs;
        Stamp(long wallNs, long cpuNs) {
            this.wallNs = wallNs;
            this.cpuNs = cpuNs;
        }
    }

    static Stamp mark(boolean enabled) {
        return enabled ? new Stamp(SystemClock.elapsedRealtimeNanos(), Debug.threadCpuTimeNanos()) : null;
    }

    static long delta(long start, long end) {
        return start < 0 || end < start ? -1 : end - start;
    }

    void record(String stage, Stamp start, Stamp end) {
        if (start == null || end == null) return;
        long elapsed = delta(start.wallNs, end.wallNs);
        long threadCpu = delta(start.cpuNs, end.cpuNs);
        if (elapsed >= 0) wall.record("OnyxP9Wall", stage, elapsed);
        if (threadCpu >= 0) cpu.record("OnyxP9Cpu", stage, threadCpu);
    }

    void clear() {
        wall.clear();
        cpu.clear();
    }
}

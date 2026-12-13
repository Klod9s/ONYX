package com.onyx.perfmonitor;

/** Pure monotonic recording duration; no polling, hardware metrics or persistence. */
final class SessionDuration {
    private SessionDuration() {}
    static long seconds(long start, long now) {
        return start >= 0 && now >= start ? (now - start) / 1000 : 0;
    }
    static long nextDelay(long start, long now) {
        return start >= 0 && now >= start ? 1000 - (now - start) % 1000 : 0;
    }
    static String format(long seconds) {
        seconds = Math.max(0, seconds);
        long hours = seconds / 3600, minutes = seconds / 60 % 60, remainder = seconds % 60;
        return (hours > 0 ? two(hours) + ":" : "") + two(minutes) + ":" + two(remainder);
    }
    private static String two(long n) { return n < 10 ? "0" + n : Long.toString(n); }
}

package com.onyx.perfmonitor;

import java.util.Arrays;

/** Reusable, primitive timestamp buffer for SurfaceFlinger latency output. */
final class LatencyTimestampBuffer {
    long[] values = new long[128];
    int size;
    double refreshPeriodMs;

    void parse(String dump) {
        size = 0;
        refreshPeriodMs = -1;
        int length = dump.length();
        int headerEnd = dump.indexOf('\n');
        if (headerEnd < 0) headerEnd = length;
        int start = 0;
        while (start < headerEnd && dump.charAt(start) <= ' ') start++;
        int end = start;
        while (end < headerEnd && !space(dump.charAt(end))) end++;
        if (start < end) {
            try {
                double ns = Double.parseDouble(dump.substring(start, end));
                if (Double.isFinite(ns) && ns >= 1_000_000 && ns <= 100_000_000)
                    refreshPeriodMs = ns / 1_000_000.0;
            } catch (NumberFormatException ignored) {}
        }

        boolean sorted = true;
        for (int line = headerEnd + 1; line < length;) {
            int limit = dump.indexOf('\n', line);
            if (limit < 0) limit = length;
            int left = line, right = limit;
            while (left < right && dump.charAt(left) <= ' ') left++;
            while (right > left && dump.charAt(right - 1) <= ' ') right--;
            while (left < right && !space(dump.charAt(left))) left++;
            while (left < right && space(dump.charAt(left))) left++;
            int second = left;
            while (left < right && !space(dump.charAt(left))) left++;
            int secondEnd = left;
            while (left < right && space(dump.charAt(left))) left++;
            if (left < right && second < secondEnd) {
                long timestamp = positiveLong(dump, second, secondEnd);
                if (timestamp > 0 && timestamp < Long.MAX_VALUE / 2
                        && (size == 0 || values[size - 1] != timestamp)) {
                    if (size == values.length) values = Arrays.copyOf(values, size * 2);
                    if (size > 0 && values[size - 1] > timestamp) sorted = false;
                    values[size++] = timestamp;
                }
            }
            line = limit + 1;
        }
        if (!sorted) Arrays.sort(values, 0, size);
    }

    private static boolean space(char c) {
        return c == ' ' || (c >= '\t' && c <= '\r');
    }

    private static long positiveLong(String text, int start, int end) {
        if (text.charAt(start) == '+') start++;
        if (start == end) return -1;
        long value = 0;
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            int digit = c >= '0' && c <= '9' ? c - '0' : Character.digit(c, 10);
            if (digit < 0 || value > (Long.MAX_VALUE - digit) / 10) return -1;
            value = value * 10 + digit;
        }
        return value;
    }
}

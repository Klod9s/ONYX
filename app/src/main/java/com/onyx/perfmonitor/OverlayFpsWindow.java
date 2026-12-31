package com.onyx.perfmonitor;

import java.util.Objects;

/** Main-thread display window when timestamp collection runs faster than the requested FPS rate. */
final class OverlayFpsWindow {
    private String fps, frame, source;
    private int interval;
    private Object display;
    private long deadline;
    private boolean due;

    void reset() {
        interval = 0;
        deadline = 0;
    }

    long deadline() { return deadline; }
    boolean due() { return due; }

    String[] apply(String[] values, long now, int ms, Object scope) {
        due = false;
        if (ms <= 500) {
            reset();
            return values;
        }
        boolean restart = interval != ms || display != scope;
        due = !restart && now >= deadline;
        if (restart || due || !Objects.equals(source, values[11])
                || "--".equals(fps) != "--".equals(values[0])) {
            interval = ms;
            display = scope;
            if (restart || due) deadline = now + ms;
            fps = values[0];
            frame = values[2];
            source = values[11];
            return values;
        }
        if (Objects.equals(fps, values[0]) && Objects.equals(frame, values[2])) return values;
        // The snapshot is shared. Keep every unrelated metric live.
        String[] held = values.clone();
        held[0] = fps;
        held[2] = frame;
        return held;
    }
}

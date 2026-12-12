package com.onyx.perfmonitor;

/** Tracks diagnostics transitions only; has no influence on sampling decisions. */
final class MetricProfileRoute {
    private volatile Selection last;

    private static final class Selection {
        final String mode;
        final int generation;
        final Object profile;

        Selection(String mode, int generation, Object profile) {
            this.mode = mode;
            this.generation = generation;
            this.profile = profile;
        }

        boolean matches(String mode, int generation, Object profile) {
            return this.mode.equals(mode) && this.generation == generation && this.profile == profile;
        }
    }

    boolean changed(String mode, int generation, Object profile) {
        Selection current = last;
        if (current != null && current.matches(mode, generation, profile)) return false;
        synchronized (this) {
            current = last;
            if (current != null && current.matches(mode, generation, profile)) return false;
            last = new Selection(mode, generation, profile);
            return true;
        }
    }
}

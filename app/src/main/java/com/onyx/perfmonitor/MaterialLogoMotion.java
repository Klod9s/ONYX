package com.onyx.perfmonitor;

/** Time-based logo animation independent of the system animator duration scale. */
final class MaterialLogoMotion {
    static final long PERIOD_MS = 5200;
    static final long SWEEP_MS = 1850;
    static final long FACET_MS = 1200;
    // Stagger the existing crystalline faces from left to right.
    static final int[] FACET_START_MS = {1850, 2025, 2200, 2375, 2550, 2725, 2900};
    static final long ACTIVE_MS = 4100;

    private MaterialLogoMotion() {}

    static long phase(long elapsedMs) {
        return Math.floorMod(elapsedMs, PERIOD_MS);
    }

    static boolean active(long phaseMs) {
        return phaseMs >= 0 && phaseMs < ACTIVE_MS;
    }

    static float facetAmount(long phaseMs, int index) {
        long elapsed = phaseMs - FACET_START_MS[index];
        if (elapsed <= 0 || elapsed >= FACET_MS) return 0f;
        // Smooth isolated reflections, with no brightness jump at either end.
        // A broad bright peak makes the facets readable at normal logo size.
        float ramp = Math.min(1f, Math.min(elapsed, FACET_MS - elapsed) / 360f);
        return ramp * ramp * (3f - 2f * ramp);
    }

    static long idleDelay(long phaseMs) {
        return Math.max(1L, PERIOD_MS - phaseMs);
    }
}

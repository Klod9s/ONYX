package com.onyx.perfmonitor;

/** Conservative unit inference from a sustained window of battery power.
 * A plausible value alone is not enough: the alternative must be implausible. */
final class BatteryPowerUnitWindow {
    static final long WINDOW_MS = 10000, MIN_SPACING_MS = 400;
    private long first = -1, last = -1;
    private int flow, samples, ma, ua;
    private boolean finished, nextWindow;

    void reset() {
        first = last = -1;
        flow = samples = ma = ua = 0;
        finished = nextWindow = false;
    }

    static int vote(long raw, double volts, int flow) {
        if (!BatteryReadPolicy.validCurrent(raw) || raw == 0 || flow == 0
                || !Double.isFinite(volts) || volts < 2 || volts > 12)
            return CurrentUnitCalibration.UNKNOWN;
        double maWatts = Math.abs((double) raw) * volts / 1000.0;
        double uaWatts = maWatts / 1000.0;
        double plausibleMax = flow < 0 ? 20 : 60;
        double impossibleMax = flow < 0 ? 80 : 150;
        if (maWatts >= 0.25 && maWatts <= plausibleMax && uaWatts <= 0.01)
            return CurrentUnitCalibration.MILLIAMPS;
        if (uaWatts >= 0.25 && uaWatts <= plausibleMax && maWatts >= impossibleMax)
            return CurrentUnitCalibration.MICROAMPS;
        return CurrentUnitCalibration.UNKNOWN;
    }

    int observe(long raw, double volts, int direction, long now) {
        if (first < 0 || direction != flow || now < last || now - last > 15000) {
            reset();
            first = now;
            flow = direction;
        }
        if (last >= 0 && now - last < MIN_SPACING_MS) return 0;
        last = now;
        // Retry an inconclusive window using later ordinary observations,
        // without interrupting charge-counter fallback once it has begun.
        if (nextWindow) {
            first = now;
            samples = ma = ua = 0;
            nextWindow = false;
        }
        samples++;
        int vote = vote(raw, volts, direction);
        if (vote == CurrentUnitCalibration.MILLIAMPS) ma++;
        if (vote == CurrentUnitCalibration.MICROAMPS) ua++;
        long span = now - first;
        if (span < WINDOW_MS) return 0;
        // The fast phase has elapsed even if there were too few samples to
        // decide. Let the counter verifier start now, in parallel with the
        // extended power window, rather than waiting another 15-20 seconds.
        finished = true;
        if (samples < 6 && span < 30000) return 0;
        nextWindow = true;
        // Six or more actual observations, at least 80% support, no opposite votes.
        // Works with the 500 ms startup path or the existing two-second API cache.
        if (samples >= 6 && ma * 5 >= samples * 4 && ua == 0)
            return CurrentUnitCalibration.MILLIAMPS;
        if (samples >= 6 && ua * 5 >= samples * 4 && ma == 0)
            return CurrentUnitCalibration.MICROAMPS;
        return 0;
    }

    boolean finished() { return finished; }
}

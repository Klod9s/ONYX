package com.onyx.perfmonitor;

import java.util.function.LongSupplier;

/**
 * Persistent confirmed unit; temporary evidence is independently owned by each reader.
 * A large raw value rules out mA; a small raw value alone proves neither unit.
 * Charge-counter slope (uAh) is used only to distinguish 1x from 1000x units,
 * never as instantaneous current or to infer a dual-cell/charge-pump ratio.
 */
final class CurrentUnitCalibration {
    static final int UNKNOWN = 0, MILLIAMPS = 1, MICROAMPS = 1000;
    static final long OBSERVE_MS = 5000, WINDOW_MS = 60000, MAX_GAP_MS = 15000;
    private static final long MAX_COUNTER_UAH = 100_000_000L;
    private static final double MIN_RAW = 100, MAX_MA_RAW = 20000;

    private int unit, direction, votes, voteUnit, steps;
    private int highSamples, compatibilitySamples;
    private long lastHigh = -1, lastCompatibility = -1;
    private boolean compatibility;
    private long lastSeen = -1, lastObservation = -1, start = -1;
    private long startCharge, lastCharge;
    private double previousRaw, integral;

    void reset() {
        unit = UNKNOWN;
        compatibility = false;
        resetEvidence();
    }

    void restore(int saved) { restore(saved, false); }

    void restore(int saved, boolean fromCompatibility) {
        reset();
        if (saved == MILLIAMPS || saved == MICROAMPS) unit = saved;
        compatibility = unit == MILLIAMPS && fromCompatibility;
    }

    boolean fromCompatibility() { return compatibility; }

    int confirmedUnit() { return unit; }

    void resetEvidence() {
        direction = 0;
        lastSeen = -1;
        lastObservation = -1;
        highSamples = compatibilitySamples = 0;
        lastHigh = lastCompatibility = -1;
        clearWindow();
    }

    private void clearWindow() {
        start = -1;
        steps = 0;
        integral = 0;
        votes = 0;
        voteUnit = UNKNOWN;
    }

    /** direction: -1 known discharge, +1 known charge, 0 unknown/full. */
    double convert(long raw, boolean defaultMa, int flow, long now, LongSupplier counter) {
        if (!BatteryReadPolicy.validCurrent(raw)) {
            resetEvidence();
            return Double.NaN;
        }
        if (unit != UNKNOWN && !compatibility) {
            return BatteryCurrent.explicitMilliamps(raw, unit);
        }
        if (direction != flow || lastSeen < 0 || now < lastSeen
                || now - lastSeen > MAX_GAP_MS) resetEvidence();
        direction = flow;
        lastSeen = now;
        double magnitude = Math.abs((double) raw);
        if (magnitude > MAX_MA_RAW) {
            // Convert this sample safely, but never persist a decision from one spike.
            if (lastHigh < 0 || now - lastHigh >= OBSERVE_MS) {
                highSamples++;
                lastHigh = now;
            }
            compatibilitySamples = 0;
            lastCompatibility = -1;
            // More evidence is required before overriding an existing device default.
            if (highSamples >= (defaultMa || compatibility ? 5 : 3)) {
                unit = MICROAMPS;
                compatibility = false;
            }
            clearWindow();
            return raw / 1000.0;
        }
        highSamples = 0;
        lastHigh = -1;

        if (compatibility) return raw;
        if (defaultMa) {
            // This is a known compatibility policy, not independent calibration.
            // Three spaced, nontrivial observations establish that it is usable.
            // Avoid unreliable vendor counters on this path.
            if (flow != 0 && magnitude >= MIN_RAW) {
                if (lastCompatibility < 0 || now - lastCompatibility >= OBSERVE_MS) {
                    compatibilitySamples++;
                    lastCompatibility = now;
                }
                if (compatibilitySamples >= 3) {
                    unit = MILLIAMPS;
                    compatibility = true;
                }
            } else {
                compatibilitySamples = 0;
                lastCompatibility = -1;
            }
            return raw;
        }


        // Low raw values alone cannot establish the unit.
        if (unit != MICROAMPS && flow != 0 && magnitude >= MIN_RAW
                && (lastObservation < 0 || now - lastObservation >= OBSERVE_MS)) {
            lastObservation = now;
            long charge = counter == null ? Long.MIN_VALUE : counter.getAsLong();
            observe(magnitude, charge, now, flow);
        } else if (flow == 0 || magnitude < MIN_RAW) {
            // Never bridge an ambiguous zero, low-current or unknown-status interval.
            clearWindow();
        }

        return unit == MILLIAMPS || unit == UNKNOWN && defaultMa ? raw : raw / 1000.0;
    }

    private void observe(double magnitude, long charge, long now, int flow) {
        if (charge <= 0 || charge > MAX_COUNTER_UAH) {
            clearWindow();
            return;
        }
        if (start < 0) {
            begin(magnitude, charge, now);
            return;
        }

        long dt = now - previousTime;
        long change = charge - lastCharge;
        if (dt <= 0 || dt > MAX_GAP_MS || change * flow < 0) {
            clearWindow();
            begin(magnitude, charge, now);
            return;
        }
        if (change != 0) steps++;
        integral += (previousRaw + magnitude) * 0.5 * dt;
        previousTime = now;
        previousRaw = magnitude;
        lastCharge = charge;
        long span = now - start;
        if (span < WINDOW_MS) return;
        if (steps < 4) {
            if (span >= WINDOW_MS * 2) {
                clearWindow();
                begin(magnitude, charge, now);
            }
            return;
        }

        double meanRaw = integral / span;
        double meanMa = Math.abs((double) (charge - startCharge)) * 3600.0 / span;
        double ratio = meanMa / meanRaw;
        int evidence = UNKNOWN;
        if (meanMa >= 50 && meanMa <= MAX_MA_RAW && ratio >= 0.5 && ratio <= 2.0) {
            evidence = MILLIAMPS;
        }
        // At raw <= 20,000, a 1/1000 ratio implies <=40 mA.
        // A vendor counter reporting mAh instead of uAh can mimic this
        // ratio exactly. Do not let ambiguous counter evidence lock uA.

        if (evidence == UNKNOWN) {
            // A changing gauge, ambiguous counter units, or another scaling
            // factor is not evidence for a 1000x conversion.
            votes = 0;
            voteUnit = UNKNOWN;
        } else {
            if (evidence != voteUnit) {
                voteUnit = evidence;
                votes = 0;
            }
            if (++votes >= 2) {
                unit = evidence;
                votes = 2;
            }
        }
        begin(magnitude, charge, now);
    }

    private long previousTime;

    private void begin(double magnitude, long charge, long now) {
        start = previousTime = now;
        startCharge = lastCharge = charge;
        previousRaw = magnitude;
        integral = 0;
        steps = 0;
    }

    boolean confirmed() { return unit != UNKNOWN; }

    String description(boolean defaultMa) {
        if (unit == MICROAMPS) return "uA (confirmed)";
        if (unit == MILLIAMPS) return compatibility
                ? "mA (saved device compatibility)" : "mA (counter-confirmed)";
        return (defaultMa ? "mA (device compatibility default)" : "uA (default)")
                + (votes > 0 ? "; evidence windows " + votes + "/2" : "");
    }
}

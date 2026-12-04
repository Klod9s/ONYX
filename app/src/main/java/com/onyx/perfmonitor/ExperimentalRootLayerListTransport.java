package com.onyx.perfmonitor;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Root's isolated list path: exact ordered parity before trusting a connection. */
final class ExperimentalRootLayerListTransport {
    private final LongSupplier clock;
    private final FpsProbeStats stats;
    private final Consumer<String> log;
    private Object connection;
    private boolean verified;
    private long retryAt;

    ExperimentalRootLayerListTransport(LongSupplier clock, FpsProbeStats stats, Consumer<String> log) {
        this.clock = clock;
        this.stats = stats;
        this.log = log;
    }

    void setConnection(Object next) {
        if (connection != next) {
            connection = next;
            verified = false;
            retryAt = 0;
        }
    }

    private void count(FpsProbeStats.Event event) { if (stats != null) stats.add(event); }

    String read(boolean enabled, ExperimentalLatencyTransport.Read direct,
                ExperimentalLatencyTransport.Read legacy) throws Exception {
        if (!enabled) {
            verified = false;
            retryAt = 0;
            return legacy(legacy);
        }
        if (clock.getAsLong() < retryAt) return legacy(legacy);
        count(FpsProbeStats.Event.DIRECT_LIST);
        String result = null;
        try { result = direct.get(); }
        catch (InterruptedException interrupted) { throw interrupted; }
        catch (Exception | LinkageError ignored) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        }
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (usable(result)) {
            if (verified) return result;
            count(FpsProbeStats.Event.LIST_VERIFY);
            String baseline = legacy(legacy);
            if (usable(baseline) && result.trim().equals(baseline.trim())) {
                verified = true;
                count(FpsProbeStats.Event.LIST_VERIFIED);
                log.accept("Verified direct Binder layer list");
            } else {
                fallback();
            }
            return baseline;
        }
        fallback();
        return legacy(legacy);
    }

    private void fallback() {
        verified = false;
        retryAt = clock.getAsLong() + 5_000;
        count(FpsProbeStats.Event.LIST_FALLBACK);
    }

    private String legacy(ExperimentalLatencyTransport.Read read) throws Exception {
        count(FpsProbeStats.Event.LEGACY_LIST);
        return read.get();
    }

    private static boolean usable(String result) {
        return result != null && !result.trim().isEmpty()
                && !result.contains(ExperimentalLatencyTransport.ERROR_PREFIX)
                && !result.toLowerCase(java.util.Locale.ROOT).contains("permission denial");
    }
}

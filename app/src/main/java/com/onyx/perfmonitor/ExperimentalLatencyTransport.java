package com.onyx.perfmonitor;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Verify the experimental transport against the existing command before using it. */
final class ExperimentalLatencyTransport {
    static final String PREF = "experimental_binder_fps";
    static final String ERROR_PREFIX = "__ONYX_BINDER_ERROR__:";
    private static final int MAX_FAILURES = 3;
    private static final long RETRY_MS = 30_000;
    private static final long SPARSE_RETRY_MS = 2_000;
    private static final long VERIFIED_REUSE_MS = 30_000;
    private static final int MAX_VERIFIED_LAYERS = 16;
    private static final long SPARSE_REUSE_MS = 1_000;
    // Cross-layer confidence applies only to zero-presentation replies, never FPS.
    private static final long SESSION_PROOF_MS = 60_000;
    private static final long SPARSE_AUDIT_MS = 2_000;
    private static final int SPARSE_AUDIT_BUDGET = 4;
    private long sessionVerifiedAt = -1;
    private long sparseAuditAt = -1;
    private int sparseAuditSkips;
    private long sparseAuditHeader = -1;

    private void clearSparseConfidence() {
        sessionVerifiedAt = sparseAuditAt = sparseAuditHeader = -1;
        sparseAuditSkips = 0;
        sparseProofs.clear();
    }

    private boolean sessionProven(long now) {
        return sessionVerifiedAt >= 0 && now >= sessionVerifiedAt
                && now - sessionVerifiedAt < SESSION_PROOF_MS;
    }

    private boolean canSkipSparse(long now, long header) {
        return sessionProven(now) && sparseAuditAt >= 0 && now >= sparseAuditAt
                && now - sparseAuditAt < SPARSE_AUDIT_MS
                && sparseAuditSkips < SPARSE_AUDIT_BUDGET && sparseAuditHeader == header;
    }
    private static final java.util.regex.Pattern SPARSE_HEADER =
            java.util.regex.Pattern.compile("[0-9]+");
    private static final java.util.regex.Pattern SPARSE_ROW =
            java.util.regex.Pattern.compile("-?[0-9]+\\s+-?[0-9]+\\s+-?[0-9]+");
    private FpsProbeStats stats;
    private final java.util.LinkedHashMap<String, SparseProof> sparseProofs =
            new java.util.LinkedHashMap<>(MAX_VERIFIED_LAYERS, .75f, true);

    private static final class SparseProof {
        final long at, latest;
        final int size;
        final double refresh;
        SparseProof(long at, LatencyTimestampBuffer b) {
            this.at = at;
            size = b.size;
            latest = size == 0 ? 0 : b.values[size - 1];
            refresh = b.refreshPeriodMs;
        }
        boolean matches(long now, LatencyTimestampBuffer b) {
            return now >= at && now - at < SPARSE_REUSE_MS
                    && size == b.size && b.size < 2
                    && refresh == b.refreshPeriodMs
                    && latest == (b.size == 0 ? 0 : b.values[b.size - 1]);
        }
    }

    void setStats(FpsProbeStats stats) { this.stats = stats; }
    private void count(FpsProbeStats.Event event) {
        if (stats != null) stats.add(event);
    }
    private String readLegacy(Read legacy) throws Exception {
        count(FpsProbeStats.Event.LEGACY);
        return legacy.get();
    }
    // Only exact layer identities from this adapter/connection are eligible.
    private final java.util.LinkedHashMap<String, Long> recentVerified =
            new java.util.LinkedHashMap<>(MAX_VERIFIED_LAYERS, .75f, true);
    private long lastVerifiedReadAt;
    private Object connection;
    interface Read { String get() throws Exception; }

    private final LatencyTimestampBuffer candidate = new LatencyTimestampBuffer();
    private final LatencyTimestampBuffer reference = new LatencyTimestampBuffer();
    private final Consumer<String> log;
    private final LongSupplier clock;
    private String currentLayer = "";
    private boolean verified;
    private int failures;
    private boolean enabledLast;
    private long retryAt;

    ExperimentalLatencyTransport(Consumer<String> log) {
        this(log, () -> android.os.SystemClock.elapsedRealtime());
    }

    ExperimentalLatencyTransport(Consumer<String> log, LongSupplier clock) {
        this.log = log;
        this.clock = clock;
    }

    String read(boolean enabled, String layer, Read direct, Read legacy) throws Exception {
        return read(enabled, true, layer, direct, legacy);
    }

    String read(boolean enabled, boolean allowSessionSparse, String layer, Read direct, Read legacy)
            throws Exception {
        if (!enabled) {
            if (enabledLast) clearVerification();
            enabledLast = false;
            return readLegacy(legacy);
        }
        enabledLast = true;
        long now = clock.getAsLong();
        if (!layer.equals(currentLayer)) switchLayer(layer, now);
        if (now < retryAt) return readLegacy(legacy);
        if (failures >= MAX_FAILURES) failures = 0;

        String raw;
        count(FpsProbeStats.Event.DIRECT);
        try { raw = direct.get(); }
        catch (InterruptedException interrupted) { throw interrupted; }
        catch (Exception | LinkageError error) { raw = ERROR_PREFIX + error.getClass().getSimpleName(); }
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        String directError = error(raw);
        boolean directFrames = directError == null && valid(raw, candidate);
        SparseProof sparse = sparseProofs.get(layer);
        long checkedAt = clock.getAsLong();
        boolean hadSessionProof = sessionProven(checkedAt);
        long emptyHeader = !directFrames && directError == null && hadSessionProof
                ? zeroPresentationHeader(raw, candidate) : -1;
        boolean invalidSparse = hadSessionProof && !directFrames && emptyHeader < 0
                && (directError != null || !sparseShape(raw, candidate));
        if (invalidSparse) {
            clearSparseConfidence();
            sparse = null;
            count(FpsProbeStats.Event.SESSION_SPARSE_REVOKED);
        }
        if (allowSessionSparse && emptyHeader >= 0 && canSkipSparse(checkedAt, emptyHeader)) {
            // A fresh empty reply produces no FPS. Keep the expensive comparison
            // bounded by both a time window and a count, across all layers.
            verified = false;
            recentVerified.remove(layer);
            sparseProofs.remove(layer);
            sparseAuditSkips++;
            count(FpsProbeStats.Event.SESSION_SPARSE_SKIP);
            return raw;
        }
        boolean auditDue = allowSessionSparse && emptyHeader >= 0;
        if (!auditDue && !directFrames && directError == null && sparse != null
                && sparseShape(raw, candidate) && sparse.matches(now, candidate)) {
            count(FpsProbeStats.Event.SPARSE_REUSE);
            return raw;
        }
        sparseProofs.remove(layer);
        if (directFrames && verified) {
            failures = 0;
            retryAt = 0;
            lastVerifiedReadAt = now;
            return raw;
        }
        // Never cache a layer that just returned invalid data. It must
        // earn verification again, even if both paths are currently idle.
        verified = false;
        recentVerified.remove(layer);

        // Only diagnose a latency-data mismatch if dumpsys itself has enough data.
        // New, removed and idle layers often lack usable timestamps on BOTH paths.
        count(FpsProbeStats.Event.VERIFY);
        if (auditDue) count(FpsProbeStats.Event.SESSION_SPARSE_AUDIT);
        String baseline;
        try {
            baseline = readLegacy(legacy);
        } catch (Exception | LinkageError error) {
            if (auditDue) clearSparseConfidence();
            throw error;
        }
        if (Thread.currentThread().isInterrupted()) {
            if (auditDue) clearSparseConfidence();
            throw new InterruptedException();
        }
        boolean baselineFrames = valid(baseline, reference);
        long baselineHeader = auditDue && !baselineFrames
                ? zeroPresentationHeader(baseline, reference) : -1;
        if (auditDue && baselineHeader == emptyHeader) {
            sparseAuditAt = clock.getAsLong();
            sparseAuditHeader = emptyHeader;
            sparseAuditSkips = 0;
            count(FpsProbeStats.Event.SESSION_SPARSE_PROVEN);
            // Do not turn a successful sparse audit into a legacy-only cooldown.
            failures = 0;
            retryAt = 0;
            count(FpsProbeStats.Event.VERIFY_SPARSE_BOTH);
            return baseline;
        }
        if (!invalidSparse && (auditDue || directError != null)) {
            clearSparseConfidence();
            if (hadSessionProof) count(FpsProbeStats.Event.SESSION_SPARSE_REVOKED);
        }
        if (!baselineFrames) {
            if (directError != null) count(FpsProbeStats.Event.VERIFY_DIRECT_ERROR);
            else if (!directFrames) count(FpsProbeStats.Event.VERIFY_SPARSE_BOTH);
            else count(FpsProbeStats.Event.VERIFY_MISMATCH);
            // Only reuse a sparse response when both independent reads agreed
            // on the exact parsed shape. No FPS or historical dump is cached.
            if (directError == null && sparseShape(raw, candidate)
                    && sparseShape(baseline, reference)
                    && new SparseProof(now, candidate).matches(now, reference)) {
                sparseProofs.put(layer, new SparseProof(now, candidate));
                if (sparseProofs.size() > MAX_VERIFIED_LAYERS)
                    sparseProofs.remove(sparseProofs.keySet().iterator().next());
                retryAt = 0;
                failures = 0;
                return baseline;
            }
            retryAt = now + SPARSE_RETRY_MS;
            if (directError != null) {
                // Actual transport errors still count even when a layer is idle.
                failed(directError, now);
            }
            return baseline;
        }

        if (directFrames && overlap(candidate, reference)
                && Math.abs(candidate.refreshPeriodMs - reference.refreshPeriodMs) < 0.001) {
            verified = true;
            lastVerifiedReadAt = now;
            sessionVerifiedAt = clock.getAsLong();
            failures = 0;
            retryAt = 0;
            count(FpsProbeStats.Event.VERIFIED);
            log.accept("Verified direct Binder latency; using it for this layer");
        } else {
            clearSparseConfidence();
            count(directError != null ? FpsProbeStats.Event.VERIFY_DIRECT_ERROR
                    : FpsProbeStats.Event.VERIFY_MISMATCH);
            failed(directError != null ? directError
                    : directFrames ? "timestamp/refresh validation failed"
                    : "direct dump lacks valid timestamps while dumpsys has data", now);
        }
        return baseline;
    }

    // Root helpers can be replaced while an FPS adapter remains alive.
    void setConnection(Object next) {
        if (connection == next) return;
        connection = next;
        clearVerification();
    }

    private void clearVerification() {
        recentVerified.clear();
        clearSparseConfidence();
        reset("");
    }

    private void switchLayer(String layer, long now) {
        if (verified && !currentLayer.isEmpty() && failures == 0 && retryAt == 0) {
            recentVerified.put(currentLayer, lastVerifiedReadAt);
            if (recentVerified.size() > MAX_VERIFIED_LAYERS)
                recentVerified.remove(recentVerified.keySet().iterator().next());
        }
        reset(layer);
        Long previous = recentVerified.remove(layer);
        if (previous != null && now >= previous && now - previous < VERIFIED_REUSE_MS) {
            verified = true;
            lastVerifiedReadAt = previous;
            count(FpsProbeStats.Event.VERIFIED_REUSE);
        }
    }

    private void reset(String layer) {
        currentLayer = layer;
        lastVerifiedReadAt = 0;
        verified = false;
        failures = 0;
        retryAt = 0;
    }

    private void failed(String reason, long now) {
        verified = false;
        failures++;
        log.accept(reason + "; using dumpsys (" + failures + "/" + MAX_FAILURES + ")");
        if (failures >= MAX_FAILURES) {
            retryAt = now + RETRY_MS;
            log.accept("Experimental Binder latency cooling down for 30s; retries automatically");
        }
    }

    private static String error(String raw) {
        if (raw == null) return "direct transport returned null";
        if (raw.trim().startsWith(ERROR_PREFIX)) return raw.trim().substring(ERROR_PREFIX.length());
        if (raw.contains("permission")) return "direct dump permission denied";
        return null;
    }

    // Strict zero-presentation wire shape. A zero refresh header is accepted
    // only with explicit numeric rows and an exact paired legacy header audit.
    // Missing/malformed output, positive timestamps and overflow never qualify.
    private static long zeroPresentationHeader(String raw, LatencyTimestampBuffer buffer) {
        if (raw == null || raw.isEmpty() || raw.length() > 64 * 1024) return -1;
        String[] lines = raw.trim().split("\\r?\\n");
        if (lines.length == 0 || !SPARSE_HEADER.matcher(lines[0].trim()).matches()) return -1;
        try {
            long header = Long.parseLong(lines[0].trim());
            if (header != 0 && (header < 1_000_000 || header > 100_000_000)) return -1;
            boolean rowSeen = false;
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.isEmpty()) continue;
                if (!SPARSE_ROW.matcher(line).matches()) return -1;
                String[] columns = line.split("\\s+");
                Long.parseLong(columns[0]);
                long present = Long.parseLong(columns[1]);
                Long.parseLong(columns[2]);
                if (present != 0 && present != Long.MAX_VALUE) return -1;
                rowSeen = true;
            }
            if (header == 0 && !rowSeen) return -1;
            buffer.parse(raw);
            return buffer.size == 0 ? header : -1;
        } catch (NumberFormatException ignored) { return -1; }
    }

    private static boolean sparseShape(String raw, LatencyTimestampBuffer buffer) {
        if (raw == null || raw.trim().isEmpty() || raw.contains("permission")
                || raw.contains("does not exist") || raw.contains(ERROR_PREFIX)) return false;
        // A parser ignoring malformed lines is not evidence that a layer is
        // idle. Only accept the actual latency wire format for sparse reuse.
        String[] lines = raw.trim().split("\\r?\\n");
        if (lines.length == 0 || !SPARSE_HEADER.matcher(lines[0].trim()).matches()) return false;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (!line.isEmpty() && !SPARSE_ROW.matcher(line).matches())
                return false;
        }
        buffer.parse(raw);
        return buffer.refreshPeriodMs > 0 && buffer.size < 2;
    }

    private static boolean valid(String raw, LatencyTimestampBuffer buffer) {
        if (raw == null || raw.trim().isEmpty() || raw.contains("permission")
                || raw.contains("does not exist") || raw.contains(ERROR_PREFIX)) return false;
        buffer.parse(raw);
        return buffer.size >= 2 && buffer.refreshPeriodMs > 0
                && buffer.values[0] < buffer.values[buffer.size - 1];
    }

    private static boolean overlap(LatencyTimestampBuffer a, LatencyTimestampBuffer b) {
        int i = 0, j = 0, shared = 0;
        long last = -1;
        while (i < a.size && j < b.size) {
            long x = a.values[i], y = b.values[j];
            if (x == y) {
                if (x != last) {
                    last = x;
                    if (++shared >= 2) return true;
                }
                i++; j++;
            } else if (x < y) i++;
            else j++;
        }
        return false;
    }
}

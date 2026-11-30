package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests every candidate node with the given reader and builds a profile from
 * the ones that pass. Read-only by construction (see PathReader). The scan
 * either completes, in which case a complete profile is returned, or it is
 * cancelled / fails, in which case nothing is returned and the caller keeps
 * the previous profile untouched.
 */
final class HardwarePathScanner {

    interface Progress {
        void onProgress(int done, int total);
    }

    static final class Result {
        enum Kind { COMPLETED, CANCELLED, FAILED }

        final Kind kind;
        final String message;
        /** Non-null only when {@link #kind} is COMPLETED. */
        final HardwarePathProfile profile;

        final Map<String, Map<String, Integer>> pruneReasons;

        Result(Kind kind, String message, HardwarePathProfile profile) {
            this(kind, message, profile, null);
        }

        Result(Kind kind, String message, HardwarePathProfile profile,
               Map<String, Map<String, Integer>> pruneReasons) {
            this.kind = kind;
            this.message = message;
            this.profile = profile;
            this.pruneReasons = pruneReasons;
        }
    }

    private final long retryDelayMs;
    private final int maxAttempts;

    HardwarePathScanner() {
        this(150, 3);
    }

    HardwarePathScanner(long retryDelayMs, int maxAttempts) {
        this.retryDelayMs = Math.max(0, retryDelayMs);
        this.maxAttempts = Math.max(1, maxAttempts);
    }

    Result scan(String mode, String fingerprint, long nowMs, PathReader reader,
                Progress progress, AtomicBoolean cancel, long timeoutMs) {
        final long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        try {
            if (progress != null) progress.onProgress(0, 0);
            List<SensorCandidateRegistry.Candidate> candidates =
                    SensorCandidateRegistry.enumerate(reader, () -> cancel.get());
            if (cancel.get()) return new Result(Result.Kind.CANCELLED, "Scan cancelled.", null);
            if (reader.isBroken()) return broken();

            final int total = candidates.size();
            final SensorPathValidators.Outcome[] outcomes = new SensorPathValidators.Outcome[total];
            final AtomicInteger done = new AtomicInteger();
            if (progress != null) progress.onProgress(0, total);

            ExecutorService pool = Executors.newFixedThreadPool(
                    Math.max(1, reader.maxConcurrency()), daemonFactory());
            List<Future<?>> futures = new ArrayList<>();
            try {
                for (int i = 0; i < total; i++) {
                    final int index = i;
                    final SensorCandidateRegistry.Candidate candidate = candidates.get(i);
                    futures.add(pool.submit(() -> {
                        if (cancel.get() || reader.isBroken()) return;
                        outcomes[index] = probe(reader, candidate, cancel);
                        int finished = done.incrementAndGet();
                        if (progress != null) progress.onProgress(finished, total);
                    }));
                }
                for (Future<?> future : futures) {
                    long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
                    if (remainingMs <= 0) {
                        return new Result(Result.Kind.FAILED, "The scan took too long and was stopped.", null);
                    }
                    try {
                        future.get(remainingMs, TimeUnit.MILLISECONDS);
                    } catch (TimeoutException e) {
                        return new Result(Result.Kind.FAILED, "The scan took too long and was stopped.", null);
                    } catch (java.util.concurrent.ExecutionException e) {
                        return new Result(Result.Kind.FAILED, "The scan hit an unexpected error.", null);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return new Result(Result.Kind.CANCELLED, "Scan cancelled.", null);
                    }
                }
            } finally {
                pool.shutdownNow();
            }

            if (cancel.get()) return new Result(Result.Kind.CANCELLED, "Scan cancelled.", null);
            if (reader.isBroken()) return broken();
            for (SensorPathValidators.Outcome outcome : outcomes) {
                // A candidate that was never tested means the scan is incomplete.
                if (outcome == null) return new Result(Result.Kind.CANCELLED, "Scan did not finish.", null);
            }
            return new Result(Result.Kind.COMPLETED, "",
                    buildProfile(mode, fingerprint, nowMs, candidates, outcomes),
                    pruneReasons(candidates, outcomes));
        } finally {
            reader.close();
        }
    }

    private static Result broken() {
        return new Result(Result.Kind.FAILED,
                "Too many sensor nodes stopped responding, so the scan was stopped.", null);
    }

    private SensorPathValidators.Outcome probe(PathReader reader,
                                               SensorCandidateRegistry.Candidate candidate,
                                               AtomicBoolean cancel) {
        SensorPathValidators.Outcome last = null;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            if (cancel.get() || reader.isBroken()) return null;
            last = probeOnce(reader, candidate);
            // Only an undecidable value (e.g. an idle zero) is worth another look.
            if (last.verdict != SensorPathValidators.Verdict.INCONCLUSIVE) return last;
            if (attempt + 1 < maxAttempts && retryDelayMs > 0) {
                try {
                    Thread.sleep(retryDelayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        return last;
    }

    private static SensorPathValidators.Outcome probeOnce(PathReader reader,
                                                          SensorCandidateRegistry.Candidate c) {
        if (HardwarePathProfile.THERMAL_COOLING.equals(c.metric)) {
            return SensorPathValidators.validateCooling(c.label,
                    reader.read(ProbePaths.join(c.path, "cur_state")),
                    reader.read(ProbePaths.join(c.path, "max_state")));
        }
        return SensorPathValidators.validate(c.metric, c.path, reader.read(c.path));
    }

    static HardwarePathProfile buildProfile(
            String mode, String fingerprint, long nowMs,
            List<SensorCandidateRegistry.Candidate> candidates,
            SensorPathValidators.Outcome[] outcomes) {
        Map<String, List<HardwarePathProfile.Entry>> passing = new LinkedHashMap<>();
        Map<String, List<HardwarePathProfile.Entry>> undecided = new LinkedHashMap<>();
        Map<String, int[]> counts = new LinkedHashMap<>();
        for (String group : HardwarePathProfile.GROUPS) counts.put(group, new int[3]);

        for (int i = 0; i < candidates.size(); i++) {
            SensorCandidateRegistry.Candidate c = candidates.get(i);
            int[] groupCounts = counts.get(HardwarePathProfile.groupOf(c.metric));
            switch (outcomes[i].verdict) {
                case PASS:
                    groupCounts[0]++;
                    append(passing, c, HardwarePathProfile.STATUS_PASS);
                    break;
                case INCONCLUSIVE:
                    groupCounts[2]++;
                    append(undecided, c, HardwarePathProfile.STATUS_INCONCLUSIVE);
                    break;
                default:
                    groupCounts[1]++;
                    break;
            }
        }

        // Passing nodes first, so "first usable wins" readers try them before undecided ones.
        Map<String, List<HardwarePathProfile.Entry>> merged = new LinkedHashMap<>();
        for (String metric : HardwarePathProfile.ALL_METRICS) {
            List<HardwarePathProfile.Entry> list = new ArrayList<>();
            if (passing.containsKey(metric)) list.addAll(passing.get(metric));
            if (undecided.containsKey(metric)) list.addAll(undecided.get(metric));
            merged.put(metric, list);
        }

        Map<String, HardwarePathProfile.Counts> summary = new LinkedHashMap<>();
        for (String group : HardwarePathProfile.GROUPS) {
            int[] c = counts.get(group);
            summary.put(group, new HardwarePathProfile.Counts(c[0], c[1], c[2]));
        }
        return new HardwarePathProfile(HardwarePathProfile.SCHEMA_VERSION, mode, fingerprint,
                nowMs, true, merged, summary);
    }

    /** Group -> (reason -> count) for FAIL outcomes, so the dialog can say why nodes were pruned. */
    static Map<String, Map<String, Integer>> pruneReasons(
            List<SensorCandidateRegistry.Candidate> candidates,
            SensorPathValidators.Outcome[] outcomes) {
        Map<String, Map<String, Integer>> byGroup = new LinkedHashMap<>();
        for (int i = 0; i < candidates.size(); i++) {
            SensorPathValidators.Outcome outcome = outcomes[i];
            if (outcome == null || outcome.verdict != SensorPathValidators.Verdict.FAIL) continue;
            String group = HardwarePathProfile.groupOf(candidates.get(i).metric);
            String reason = normalizeReason(outcome.reason);
            Map<String, Integer> counts = byGroup.get(group);
            if (counts == null) {
                counts = new LinkedHashMap<>();
                byGroup.put(group, counts);
            }
            Integer n = counts.get(reason);
            counts.put(reason, n == null ? 1 : n + 1);
        }
        return byGroup;
    }

    /** Collapses reasons carrying a measured value ("out of range 546.0 MHz") into one bucket. */
    static String normalizeReason(String reason) {
        if (reason == null || reason.trim().isEmpty()) return "unreadable";
        String r = reason.trim();
        return r.startsWith("out of range") ? "out of range" : r;
    }

    private static void append(Map<String, List<HardwarePathProfile.Entry>> map,
                               SensorCandidateRegistry.Candidate c, String status) {
        List<HardwarePathProfile.Entry> list = map.get(c.metric);
        if (list == null) {
            list = new ArrayList<>();
            map.put(c.metric, list);
        }
        list.add(new HardwarePathProfile.Entry(c.path, c.label, c.slot, status));
    }

    private static ThreadFactory daemonFactory() {
        final AtomicInteger n = new AtomicInteger();
        return runnable -> {
            Thread t = new Thread(runnable, "OnyxPathScan-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }
}

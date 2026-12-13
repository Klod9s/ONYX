package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Exact, scoped buffer-counter verification for ambiguous rendering children only.
 * Presentation history may include refresh-rate repeats of a video buffer.
 * No package-wide counters, frame-rate hints, or fabricated frame intervals.
 */
final class RenderingChildCounter {
    private static final long INTERVAL_MS = 1000;
    private static final long MAX_GAP_MS = 3500;
    private static final int MAX_CHILDREN = 32;
    private static final String SOURCE = "SF Child Counter";
    private final Map<String, Long> baseline = new HashMap<>();
    private List<String> names = new ArrayList<>();
    private long sampledAt = -1;
    private String selected = "";
    private FpsDetector.Result result;
    private Map<String, String> underlayPairs = java.util.Collections.emptyMap();
    private String challenger = "";
    private int challengerSamples;

    void reset() {
        baseline.clear();
        names.clear();
        sampledAt = -1;
        selected = "";
        result = null;
        underlayPairs = java.util.Collections.emptyMap();
        clearChallenger();
    }

    private void clearChallenger() {
        challenger = "";
        challengerSamples = 0;
    }

    boolean active() { return sampledAt >= 0 && result != null; }
    boolean due(long now) { return !active() || now < sampledAt || now - sampledAt >= INTERVAL_MS; }
    String selected() { return selected; }
    FpsDetector.Result result() { return result; }

    FpsDetector.Result sample(String compact, List<String> candidates, String preferred,
                              long now, double maxFps) {
        return sample(compact, candidates, preferred, now, maxFps, null);
    }

    FpsDetector.Result sample(String compact, List<String> candidates, String preferred,
                              long now, double maxFps, Map<String, String> pairs) {
        if (candidates != null) {
            List<String> next = new ArrayList<>(candidates.subList(0, Math.min(MAX_CHILDREN, candidates.size())));
            if (!names.equals(next)) {
                // Reordering a list is not a layer replacement.
                if (names.size() != next.size() || !names.containsAll(next)) reset();
                names = next;
            }
        }
        if (pairs != null && !underlayPairs.equals(pairs)) {
            underlayPairs = new HashMap<>(pairs);
            clearChallenger();
        }
        Map<String, Long> current = exactCounters(compact, names);
        if (current.size() < 2) { reset(); return null; }
        if (!due(now) && current.containsKey(selected)) return result;
        long elapsed = now - sampledAt;
        if (!active() || elapsed <= 0 || elapsed > MAX_GAP_MS) {
            clearChallenger();
            baseline.clear();
            baseline.putAll(current);
            sampledAt = now;
            selected = current.containsKey(preferred) ? preferred : first(current);
            return result = new FpsDetector.Result(-1, SOURCE, true);
        }

        double cap = maxFps > 0 ? maxFps * 1.05 : 360;
        Map<String, Double> rates = new HashMap<>();
        for (String name : names) {
            Long old = baseline.get(name), value = current.get(name);
            if (old == null || value == null || value < old) continue;
            double fps = (value - old) * 1000.0 / elapsed;
            if (fps <= cap) rates.put(name, maxFps > 0 ? Math.min(fps, maxFps) : fps);
        }
        baseline.clear();
        baseline.putAll(current);
        sampledAt = now;

        // Keep the active child across transient sibling bursts, except when
        // a verified same-name underlay sustains its own distinctly slower
        // cadence. This lets newly playing content replace the compositor.
        Double rate = rates.get(selected);
        String candidateUnderlay = "";
        if (rate != null && rate > 0) {
            for (String name : names) {
                Double candidate = rates.get(name);
                if (selected.equals(underlayPairs.get(name)) && candidate != null
                        && candidate > 0 && candidate <= rate * 0.8) {
                    candidateUnderlay = name;
                    break;
                }
            }
        }
        if (candidateUnderlay.isEmpty()) {
            clearChallenger();
        } else {
            if (!candidateUnderlay.equals(challenger)) {
                challenger = candidateUnderlay;
                challengerSamples = 0;
            }
            if (++challengerSamples >= 2) {
                selected = challenger;
                rate = rates.get(selected);
                clearChallenger();
            }
        }
        if (rate == null || rate <= 0) {
            clearChallenger();
            selected = "";
            for (String name : names) {
                Double candidate = rates.get(name);
                if (candidate != null && candidate > 0) {
                    selected = name;
                    rate = candidate;
                    break;
                }
            }
        }
        if (selected.isEmpty()) {
            selected = first(current);
            // Do not claim idle when any present counter reset or lacks a baseline.
            if (rates.size() != current.size())
                return result = new FpsDetector.Result(-1, SOURCE, true);
            rate = 0.0;
        }
        return result = new FpsDetector.Result(rate, SOURCE, false);
    }

    private String first(Map<String, Long> current) {
        for (String name : names) if (current.containsKey(name)) return name;
        return "";
    }

    private static Map<String, Long> exactCounters(String compact, List<String> names) {
        Map<String, Long> values = new HashMap<>();
        if (DisplayComposition.failed(compact) || compact.length() > 64 * 1024) return values;
        String layer = "";
        for (String line : compact.split("\\n")) {
            if (line.startsWith("Layer [0] ")) {
                String name = line.substring("Layer [0] ".length());
                layer = names.contains(name) ? name : "";
            } else if (!layer.isEmpty() && line.startsWith("frame=")) {
                try {
                    long count = Long.parseLong(line.substring(6));
                    if (count >= 0) values.put(layer, count);
                } catch (NumberFormatException ignored) {}
                layer = "";
            } else {
                layer = "";
            }
        }
        return values;
    }
}

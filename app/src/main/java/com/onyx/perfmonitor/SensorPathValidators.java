package com.onyx.perfmonitor;

import java.util.Locale;

/**
 * Decides whether one read of a candidate node is usable. Each metric is
 * judged on its own, using the same parsers the engine uses at runtime, plus a
 * metric-specific plausibility range. There is deliberately no generic
 * "must be positive" rule: 0 % load is valid, and a value that merely cannot
 * be judged right now (an idle zero) is INCONCLUSIVE and kept, not pruned.
 */
final class SensorPathValidators {

    enum Verdict { PASS, FAIL, INCONCLUSIVE }

    static final class Outcome {
        final Verdict verdict;
        final String reason;

        Outcome(Verdict verdict, String reason) {
            this.verdict = verdict;
            this.reason = reason;
        }
    }

    // Plausible ranges after the engine's own unit conversion.
    static final double CPU_FREQ_MIN_MHZ = 50, CPU_FREQ_MAX_MHZ = 6000;
    static final double GPU_FREQ_MIN_MHZ = 20, GPU_FREQ_MAX_MHZ = 4000;
    static final double TEMP_MIN_C = 1, TEMP_MAX_C = 150;
    static final long CURRENT_MAX_ABS_UA = 20_000_000L;
    static final long VOLTAGE_MIN_UV = 2_000_000L, VOLTAGE_MAX_UV = 25_000_000L;

    private static final String[] ERROR_WORDS = {
            "permission denied", "no such file", "not permitted", "operation not supported",
            "invalid argument", "input/output error", "i/o error", "not found",
            "cannot", "error", "unknown", "n/a", "fail"
    };

    private SensorPathValidators() {
    }

    static Outcome validate(String metric, String path, PathReader.Result read) {
        Outcome statusProblem = checkStatus(read);
        if (statusProblem != null) return statusProblem;
        String text = read.text;

        switch (metric) {
            case HardwarePathProfile.CPU_USAGE:
                return cpuUsage(text);
            case HardwarePathProfile.CPU_FREQUENCY:
                return cpuFrequency(text);
            case HardwarePathProfile.SOC_TEMPERATURE:
                return socTemperature(text);
            case HardwarePathProfile.CPU_TEMPERATURE:
            case HardwarePathProfile.GPU_TEMPERATURE:
                return temperature(text, HardwarePathProfile.CPU_TEMPERATURE.equals(metric));
            case HardwarePathProfile.GPU_FREQUENCY:
                return gpuFrequency(text, path);
            case HardwarePathProfile.GPU_LOAD:
                return gpuLoad(text, path);
            case HardwarePathProfile.POWER_CURRENT:
                return batteryCurrent(BatteryReadPolicy.candidateValue(path, text, 0));
            case HardwarePathProfile.POWER_VOLTAGE:
                return batteryVoltage(BatteryReadPolicy.candidateValue(path, text, 1));
            case HardwarePathProfile.POWER_CAPACITY:
                return batteryCapacity(BatteryReadPolicy.candidateValue(path, text, 2));
            default:
                return fail("unknown metric");
        }
    }

    static Outcome validateCooling(String type, PathReader.Result cur, PathReader.Result max) {
        Outcome problem = checkStatus(cur);
        if (problem != null) return problem;
        problem = checkStatus(max);
        if (problem != null) return problem;
        if (type == null || type.trim().isEmpty()) return fail("no device type");

        String curLine = firstLine(cur.text);
        String maxLine = firstLine(max.text);
        if (parseLong(curLine) == null || parseLong(maxLine) == null) {
            return fail("non-numeric state");
        }
        ThermalCoolingReader.Reading reading =
                ThermalCoolingReader.read(type + " " + curLine + " " + maxLine);
        if (reading.cpuState < 0 && reading.gpuState < 0) return fail("state out of range");
        return pass();
    }

    // ---- per-metric rules ----

    private static Outcome cpuUsage(String text) {
        int cores = 0;
        for (String line : text.split("\\r?\\n")) {
            if (!line.startsWith("cpu")) continue;
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 5) continue;
            try {
                int id = Integer.parseInt(fields[0].substring(3));
                if (id < 0) continue;
                for (int i = 1; i <= 4; i++) {
                    if (Long.parseLong(fields[i]) < 0) throw new NumberFormatException();
                }
                cores++;
            } catch (NumberFormatException | IndexOutOfBoundsException ignored) {
                // Aggregate "cpu" row or malformed row.
            }
        }
        return cores > 0 ? pass() : fail("no per-core counters");
    }

    private static Outcome cpuFrequency(String text) {
        String line = firstLine(text);
        Outcome numeric = requireNumber(line);
        if (numeric != null) return numeric;
        long value = parseLong(line);
        if (value == 0) return inconclusive("zero reading");
        if (value < 0) return fail("negative frequency");

        double[] mhz = new double[1];
        MonitoringEngine.parseCpuFrequencies(String.valueOf(value), mhz);
        if (mhz[0] < 0) return fail("rejected by parser");
        if (mhz[0] < CPU_FREQ_MIN_MHZ || mhz[0] > CPU_FREQ_MAX_MHZ) {
            return fail("out of range " + mhz[0] + " MHz");
        }
        return pass();
    }

    private static Outcome gpuFrequency(String text, String path) {
        String line = GpuFrequency.rawValue(text, path);
        if (line.isEmpty()) return fail("unrecognized frequency format");
        if (Double.parseDouble(line) == 0) return inconclusive("zero reading");

        double mhz = GpuFrequency.mhz(line, path);
        if (mhz < 0) return fail("rejected by parser");
        if (mhz < GPU_FREQ_MIN_MHZ || mhz > GPU_FREQ_MAX_MHZ) {
            return fail("out of range " + mhz + " MHz");
        }
        return pass();
    }

    private static Outcome gpuLoad(String text, String path) {
        String line = firstLine(text);
        if (line.isEmpty()) return fail("empty");
        if (containsLetters(line)) return fail(looksLikeError(line) ? "error text" : "non-numeric");

        double load = MonitoringEngine.parseGpuLoadPercent(line + " " + path);
        if (load >= 0 && load <= 100) return pass();   // 0 % is a valid load

        // "busy total" counters with an empty window (0 0) just mean "no sample yet".
        String[] parts = line.split("\\s+");
        if (parts.length == 2 && "0".equals(parts[1]) && parseLong(parts[0]) != null) {
            return inconclusive("empty counter window");
        }
        return fail("rejected by parser");
    }

    private static Outcome socTemperature(String text) {
        String line = firstLine(text);
        Outcome numeric = requireNumber(line);
        if (numeric != null) return numeric;
        long value = parseLong(line);
        if (value == 0) return inconclusive("zero reading");
        Sample probe = new Sample();
        MonitoringEngine.parseThermalTemperatures("SOC " + value, probe);
        return probe.socTemperatureC > 0 ? pass() : fail("rejected by SoC parser");
    }

    private static Outcome temperature(String text, boolean cpu) {
        String line = firstLine(text);
        Outcome numeric = requireNumber(line);
        if (numeric != null) return numeric;
        long value = parseLong(line);
        if (value == 0) return inconclusive("zero reading");
        if (value < 0) return fail("negative temperature");

        Sample probe = new Sample();
        MonitoringEngine.parseThermalTemperatures((cpu ? "CPU " : "GPU ") + value, probe);
        double celsius = cpu ? probe.cpuTemperatureC : probe.gpuTemperatureC;
        if (celsius < 0) return fail("rejected by parser");
        if (celsius < TEMP_MIN_C || celsius > TEMP_MAX_C) return fail("out of range " + celsius + " C");
        return pass();
    }

    private static Outcome batteryCurrent(String text) {
        String line = firstLine(text);
        Outcome numeric = requireNumber(line);
        if (numeric != null) return numeric;
        long value = parseLong(line);
        if (!BatteryReadPolicy.validCurrent(value)) return fail("out of range");
        if (!MonitoringEngine.parseSysfsBatteryValues(value + " - -").hasCurrent()) {
            return fail("rejected by parser");
        }
        return value == 0 ? inconclusive("zero reading") : pass();
    }

    private static Outcome batteryVoltage(String text) {
        String line = firstLine(text);
        Outcome numeric = requireNumber(line);
        if (numeric != null) return numeric;
        long value = parseLong(line);
        if (BatteryReadPolicy.normalizeVoltage(value) < 0) return fail("out of range");
        if (!MonitoringEngine.parseSysfsBatteryValues("- " + value + " -").hasVoltage()) {
            return fail("rejected by parser");
        }
        return pass();
    }

    private static Outcome batteryCapacity(String text) {
        String line = firstLine(text);
        Outcome numeric = requireNumber(line);
        if (numeric != null) return numeric;
        long value = parseLong(line);
        if (value < 0 || value > 100) return fail("out of range");
        return pass();   // 0 % is a legitimate capacity
    }

    // ---- helpers ----

    /** Common failures for any single-number node, or null when the line is a usable number. */
    private static Outcome requireNumber(String line) {
        if (line.isEmpty()) return fail("empty");
        if (containsLetters(line)) return fail(looksLikeError(line) ? "error text" : "non-numeric");
        Long value = parseLong(line);
        if (value == null) return fail("non-numeric");
        if (isSentinel(value)) return fail("sentinel value");
        return null;
    }

    private static Outcome checkStatus(PathReader.Result read) {
        if (read == null) return fail("no result");
        switch (read.status) {
            case OK:
                return read.text.trim().isEmpty() ? fail("empty") : null;
            case EMPTY:
                return fail("empty");
            case DENIED:
                return fail("permission denied");
            case MISSING:
                return fail("missing");
            case TIMEOUT:
                return fail("read timed out");
            default:
                return fail("read error");
        }
    }

    static boolean isSentinel(long value) {
        return value == Long.MIN_VALUE || value == Integer.MIN_VALUE
                || value == Integer.MAX_VALUE || value == 4294967295L
                || value == -274000 || value == -273150;
    }

    static boolean looksLikeError(String line) {
        String lower = line.toLowerCase(Locale.ROOT);
        for (String word : ERROR_WORDS) {
            if (lower.contains(word)) return true;
        }
        return false;
    }

    private static boolean containsLetters(String line) {
        for (int i = 0; i < line.length(); i++) {
            if (Character.isLetter(line.charAt(i))) return true;
        }
        return false;
    }

    static String firstLine(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        int newline = trimmed.indexOf('\n');
        return (newline < 0 ? trimmed : trimmed.substring(0, newline)).trim();
    }

    /** Whole-line signed integer, or null. */
    static Long parseLong(String line) {
        if (line == null || !line.matches("[-+]?[0-9]{1,18}")) return null;
        try {
            return Long.parseLong(line.startsWith("+") ? line.substring(1) : line);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Outcome pass() {
        return new Outcome(Verdict.PASS, "");
    }

    private static Outcome fail(String reason) {
        return new Outcome(Verdict.FAIL, reason);
    }

    private static Outcome inconclusive(String reason) {
        return new Outcome(Verdict.INCONCLUSIVE, reason);
    }
}

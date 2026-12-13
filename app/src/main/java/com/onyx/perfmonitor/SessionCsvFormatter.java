/*
 * Copyright (C) 2026 Klod9s
 *
 * This file is part of ONYX Performance Monitor.
 *
 * ONYX Performance Monitor is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * ONYX Performance Monitor is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with ONYX Performance Monitor. If not, see <https://www.gnu.org/licenses/>.
 */

package com.onyx.perfmonitor;

import android.os.Build;

import java.util.Locale;

/**
 * Builds the CSV representation of a recorded ONYX session.
 *
 * This class is deliberately independent of Activity and Android views so
 * session formatting can be tested and maintained separately.
 */
final class SessionCsvFormatter {

    private SessionCsvFormatter() {
    }

    static void appendHeader(StringBuilder csv) {
        csv.append(headerLine());
    }

    /** Header row for this device: the legacy columns, then extra cores (if any) at the end. */
    static String headerLine() {
        return headerLine(CpuTopology.csvCoreCount());
    }

    static String headerLine(int csvCoreCount) {
        StringBuilder header = new StringBuilder(
                "Time,Time (ms),App,FPS,Current (mA),Voltage (V),Power (W)," +
                        "Battery (%),Temperature (°C)," +
                        "CPU 0 (%),CPU 1 (%),CPU 2 (%),CPU 3 (%)," +
                        "CPU 4 (%),CPU 5 (%),CPU 6 (%),CPU 7 (%)," +
                        "CPU 0 Frequency (MHz),CPU 1 Frequency (MHz)," +
                        "CPU 2 Frequency (MHz),CPU 3 Frequency (MHz)," +
                        "CPU 4 Frequency (MHz),CPU 5 Frequency (MHz)," +
                        "CPU 6 Frequency (MHz),CPU 7 Frequency (MHz)," +
                        "GPU Frequency (MHz),GPU Load (%)," +
                        "Average Frame Time (ms),Frame Time Std Dev (ms)," +
                        "Hitch Count (sampled window),FPS Source,Frame Intervals (ms)," +
                        "RAM Usage (%),CPU Temperature (°C),GPU Temperature (°C)," +
                        "Thermal Status,Cooling Device Active,Frame Refresh Period (ms)," +
                        "Frame Capture Gaps");
        // Appended after every legacy column so existing readers keep working.
        for (int core = CpuTopology.LEGACY_CORES; core < csvCoreCount; core++) {
            header.append(",CPU ").append(core).append(" (%)");
        }
        for (int core = CpuTopology.LEGACY_CORES; core < csvCoreCount; core++) {
            header.append(",CPU ").append(core).append(" Frequency (MHz)");
        }
        return header.append(",Power Valid,SoC Temperature (°C),SoC Temperature Source,Access Mode\n").toString();
    }

    /** Appends cores [from, to) as ",value" cells; unavailable or missing cores are empty. */
    static void appendCoreCells(StringBuilder row, double[] values, int from, int to) {
        for (int i = from; i < to; i++) {
            row.append(',');
            double value = values != null && i < values.length ? values[i] : -1;
            if (value >= 0) {
                FastDecimal.append(row, value, 1);
            }
        }
    }

    /** Cores beyond the legacy 8: usage cells, then frequency cells, matching the header. */
    static void appendExtraCpuCells(StringBuilder row, double[] usage, double[] frequency) {
        int count = CpuTopology.csvCoreCount();
        appendCoreCells(row, usage, CpuTopology.LEGACY_CORES, count);
        appendCoreCells(row, frequency, CpuTopology.LEGACY_CORES, count);
    }

    static void appendSample(StringBuilder csv, Sample sample, android.content.Context context) {
        appendSample(csv, SessionDataPreferences.forSession(sample, context));
    }

    static void appendSample(StringBuilder csv, Sample sample) {
        StringBuilder row = csv;

        appendElapsed(row, sample.timeMs);
        row.append(',').append(sample.timeMs).append(',');
        appendSafeText(row, sample.app);
        row.append(',');
        appendBasicMetrics(row, sample);

        appendCoreCells(row, sample.cpu, 0, CpuTopology.LEGACY_CORES);
        appendCoreCells(row, sample.cpuFreqMHz, 0, CpuTopology.LEGACY_CORES);

        row.append(',');
        if (sample.gpuFreqMHz >= 0) {
            FastDecimal.append(row, sample.gpuFreqMHz, 1);
        }

        row.append(',');
        if (sample.gpuLoadPercent >= 0) {
            FastDecimal.append(row, sample.gpuLoadPercent, 1);
        }

        row.append(',');
        if (sample.averageFrameTimeMs >= 0) {
            FastDecimal.append(row, sample.averageFrameTimeMs, 2);
        }

        row.append(',');
        if (sample.frameTimeStdDevMs >= 0) {
            FastDecimal.append(row, sample.frameTimeStdDevMs, 2);
        }

        row.append(',');
        if (sample.stutterCount >= 0) {
            row.append(sample.stutterCount);
        }

        row.append(',');
        appendSafeText(row, sample.fpsSource);

        row.append(',').append('"');
        double[] rawIntervals = sample.frameIntervalsMs.rawArray();
        for (int i = 0, n = sample.frameIntervalsMs.size(); i < n; i++) {
            if (i > 0) row.append(';');
            FastDecimal.append(row, rawIntervals[i], 3);
        }
        row.append('"').append(',');
        if (sample.ramUsagePercent >= 0) {
            FastDecimal.append(row, sample.ramUsagePercent, 1);
        }

        row.append(',');
        if (sample.cpuTemperatureC >= 0) {
            FastDecimal.append(row, sample.cpuTemperatureC, 1);
        }

        row.append(',');
        if (sample.gpuTemperatureC >= 0) {
            FastDecimal.append(row, sample.gpuTemperatureC, 1);
        }

        row.append(',').append(sample.thermalStatus >= 0
                ? Integer.toString(sample.thermalStatus) : "");
        row.append(',').append(sample.coolingDeviceActive >= 0
                ? Integer.toString(sample.coolingDeviceActive) : "");
        row.append(',');
        if (sample.frameRefreshPeriodMs > 0) {
            FastDecimal.append(row, sample.frameRefreshPeriodMs, 6);
        }
        row.append(',');
        if (sample.droppedFrameGaps > 0) {
            row.append(sample.droppedFrameGaps);
        }

        appendExtraCpuCells(row, sample.cpu, sample.cpuFreqMHz);
        appendPowerValidity(row, sample);
        appendSocTemperature(row, sample);
        appendAccessMode(row, sample);

        row.append('\n');
    }

    static String buildSessionCsv(
            StringBuilder readings, String summary, String monitoringMode) {
        return buildSessionCsv(readings, summary, monitoringMode, "");
    }

    static String buildSessionCsv(StringBuilder readings, String summary, String monitoringMode, String metadata) {
        StringBuilder output = new StringBuilder();

        output.append("SESSION INFO\n");
        output.append("Device,").append(quoteSafeText(deviceName())).append('\n');
        output.append("Android,").append(Build.VERSION.RELEASE).append('\n');
        output.append("Mode,").append(monitoringMode).append('\n');
        output.append(metadata == null ? "" : metadata);
        output.append("Summary\n");
        output.append(quoteSafeText(summary)).append("\n\n");

        output.append("PERFORMANCE READINGS\n");
        output.append(readings);

        return output.toString();
    }

    /**
     * Quotes a CSV text cell and neutralizes spreadsheet formulas.
     * A leading apostrophe makes formula-like values plain text in common
     * spreadsheet applications; CSV quoting alone does not prevent execution.
     */
    static String quoteSafeText(String value) {
        StringBuilder out = new StringBuilder();
        appendSafeText(out, value);
        return out.toString();
    }

    static void appendSafeText(StringBuilder out, String value) {
        out.append('"');
        String safe = value == null ? "" : value;
        int first = 0;
        while (first < safe.length()
                && (Character.isWhitespace(safe.charAt(first))
                || Character.isISOControl(safe.charAt(first)))) {
            first++;
        }

        if (first < safe.length()) {
            char initial = safe.charAt(first);
            if (initial == '=' || initial == '+' || initial == '-'
                    || initial == '@'
                    || Character.isISOControl(safe.charAt(0))) {
                out.append('\'');
            }
        } else if (!safe.isEmpty() && Character.isISOControl(safe.charAt(0))) {
            out.append('\'');
        }

        int from = 0;
        for (int i = safe.indexOf('"'); i >= 0; i = safe.indexOf('"', from)) {
            out.append(safe, from, i + 1).append('"');
            from = i + 1;
        }
        out.append(safe, from, safe.length()).append('"');
    }

    static void appendElapsed(StringBuilder row, long milliseconds) {
        long totalSeconds = milliseconds / 1000;
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        if (minutes < 0 || seconds < 0) {
            row.append(String.format(Locale.US, "%02d:%02d", minutes, seconds));
            return;
        }
        if (minutes < 10) row.append('0');
        row.append(minutes).append(':');
        if (seconds < 10) row.append('0');
        row.append(seconds);
    }

    static void appendSocTemperature(StringBuilder row, Sample sample) {
        row.append(',');
        boolean valid = Double.isFinite(sample.socTemperatureC) && sample.socTemperatureC > 0;
        if (valid) FastDecimal.append(row, sample.socTemperatureC, 1);
        row.append(',');
        if (valid) row.append(sample.socTemperatureEstimated ? "estimated" : "sensor");
    }

    static void appendAccessMode(StringBuilder row, Sample sample) {
        row.append(',').append(SessionAccessModes.normalize(sample.accessMode));
    }

    static void appendPowerValidity(StringBuilder row, Sample sample) {
        row.append(',').append(sample.hasPower() ? '1' : '0');
    }

    /** Shared numeric prefix, preserving the existing CSV column order and precision. */
    static void appendBasicMetrics(StringBuilder row, Sample s) {
        if (!(s.fps < 0)) FastDecimal.append(row, s.fps, 1);
        row.append(',');
        FastDecimal.append(row, s.currentMa, 0);
        row.append(',');
        FastDecimal.append(row, s.voltage, 3);
        row.append(',');
        FastDecimal.append(row, s.power, 2);
        row.append(',').append(s.battery).append(',');
        FastDecimal.append(row, s.temperatureC, 1);
    }

    private static String deviceName() {
        String soc = "";
        if (Build.VERSION.SDK_INT >= 31
                && !"unknown".equalsIgnoreCase(Build.SOC_MODEL)) {
            soc = " (" + Build.SOC_MODEL + ")";
        }
        return Build.MANUFACTURER + " " + Build.MODEL + soc;
    }
}
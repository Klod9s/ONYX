package com.onyx.perfmonitor;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.BufferedOutputStream;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Writes sessions started and stopped from the floating overlay. */
final class OverlaySessionRecorder {
    private static final String PREFS = "overlay_session_recorder";
    private static final String ROWS_FILE = "overlay_session_rows.tmp";
    private static final String HEADER = SessionCsvFormatter.headerLine();

    private final Context context;
    private final android.content.SharedPreferences prefs;
    private long previousSampleTime = -1;
    private int previousBattery = -1;
    private int cachedStartBattery = -1;
    private int cachedEndBattery = -1;
    private String cachedMode = "";
    private static final Object ROWS_FILE_LOCK = new Object();
    private static volatile boolean activeInProcess = false;
    private static volatile OverlaySessionRecorder activeRecorder;

    private BufferedOutputStream rowStream;
    private int unflushedRows = 0;

    static boolean isRecordingInProcess() {
        return activeInProcess;
    }

    static boolean preserveOrphanedRows(File filesDir) {
        if (filesDir == null) return false;
        synchronized (ROWS_FILE_LOCK) {
            if (activeInProcess) return false;
            File rows = new File(filesDir, ROWS_FILE);
            if (!rows.isFile()) return false;
            return preserveUnfinishedRows(rows, filesDir);
        }
    }

    OverlaySessionRecorder(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    synchronized boolean start() {
        synchronized (ROWS_FILE_LOCK) {
            if (activeRecorder != null && activeRecorder != this) return false;
            closeRowStream();
            File filesDir = context.getFilesDir();
            File rows = new File(filesDir, ROWS_FILE);
            if (!preserveUnfinishedRows(rows, filesDir)) {
                activeRecorder = null;
                activeInProcess = false;
                prefs.edit().putBoolean("recording", false).apply();
                return false;
            }
            activeRecorder = this;
            activeInProcess = true;
            try {
                rowStream = new BufferedOutputStream(new FileOutputStream(rows, false), 8192);
                rowStream.write(HEADER.getBytes(StandardCharsets.UTF_8));
                rowStream.flush();
                unflushedRows = 0;
                long now = System.currentTimeMillis();
                prefs.edit()
                        .putLong("start_wall_ms", now)
                        .putLong("start_elapsed_ms", SystemClock.elapsedRealtime())
                        .putInt("start_battery", -1)
                        .putInt("end_battery", -1)
                        .putString("mode", "ANDROID")
                        .putBoolean("recording", true)
                        .apply();
                previousSampleTime = -1;
                previousBattery = -1;
                cachedStartBattery = -1;
                cachedEndBattery = -1;
                cachedMode = "ANDROID";
                return true;
            } catch (Exception ignored) {
                activeRecorder = null;
                activeInProcess = false;
                closeRowStream();
                prefs.edit().putBoolean("recording", false).apply();
                return false;
            }
        }
    }

    private void closeRowStream() {
        if (rowStream != null) {
            try {
                rowStream.flush();
                rowStream.close();
            } catch (Exception ignored) {
            }
            rowStream = null;
            unflushedRows = 0;
        }
    }

    synchronized boolean hasUnfinishedRows() {
        File rows = new File(context.getFilesDir(), ROWS_FILE);
        return rows.exists() && rows.length()
                > HEADER.getBytes(StandardCharsets.UTF_8).length;
    }

    static boolean preserveUnfinishedRows(File rows, File filesDir) {
        if (!rows.exists()) return true;
        if (rows.length() <= HEADER.getBytes(StandardCharsets.UTF_8).length) {
            return rows.delete();
        }
        long stampMs = rows.lastModified() > 0
                ? rows.lastModified() : System.currentTimeMillis();
        String stamp = new SimpleDateFormat(
                "yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date(stampMs));
        File backup = new File(filesDir, "overlay_recovery_" + stamp + ".tmp");
        int suffix = 1;
        while (backup.exists() && suffix < 1000) {
            backup = new File(filesDir,
                    "overlay_recovery_" + stamp + "-" + suffix++ + ".tmp");
        }
        return rows.renameTo(backup);
    }

    synchronized boolean isRecording() {
        return activeRecorder == this && prefs.getBoolean("recording", false);
    }

    synchronized void append(Sample sample, String mode) {
        if (sample == null || !isRecording()) return;
        long startElapsed = prefs.getLong("start_elapsed_ms", -1);
        long elapsed = startElapsed >= 0
                ? Math.max(0, SystemClock.elapsedRealtime() - startElapsed)
                : Math.max(0, System.currentTimeMillis() - prefs.getLong(
                "start_wall_ms",
                prefs.getLong("start_ms", System.currentTimeMillis())));
        sample.timeMs = elapsed;

        if (previousSampleTime >= 0 && previousBattery >= 0
                && previousBattery <= 100 && sample.battery >= 0
                && sample.battery <= 100) {
            int drop = previousBattery - sample.battery;
            long interval = elapsed - previousSampleTime;
            if (drop > 0 && interval > 0) {
                sample.secondsPerPercent = (interval / 1000.0) / drop;
            }
        }
        previousSampleTime = elapsed;
        previousBattery = sample.battery;

        boolean batEnabled = SessionDataPreferences.metricEnabledForSettings(
                context, SessionDataPreferences.BATTERY_LEVEL, SessionDataPreferences.BATTERY);
        boolean batValid = sample.battery >= 0 && sample.battery <= 100;
        boolean updateStart = batEnabled && batValid && cachedStartBattery < 0;
        boolean updateEnd = batEnabled && batValid && sample.battery != cachedEndBattery;
        boolean updateMode = mode != null && !mode.equals(cachedMode);

        if (updateStart || updateEnd || updateMode) {
            android.content.SharedPreferences.Editor editor = prefs.edit();
            if (updateStart) {
                cachedStartBattery = sample.battery;
                editor.putInt("start_battery", sample.battery);
            }
            if (updateEnd) {
                cachedEndBattery = sample.battery;
                editor.putInt("end_battery", sample.battery);
            }
            if (updateMode) {
                cachedMode = mode;
                editor.putString("mode", mode);
            }
            editor.apply();
        }

        try {
            if (rowStream == null) {
                File rows = new File(context.getFilesDir(), ROWS_FILE);
                rowStream = new BufferedOutputStream(new FileOutputStream(rows, true), 8192);
            }
            Sample sessionSample = SessionDataPreferences.forSession(sample, context);
            rowStream.write(makeRow(sessionSample).getBytes(StandardCharsets.UTF_8));
            if (++unflushedRows >= 10) {
                rowStream.flush();
                unflushedRows = 0;
            }
        } catch (Exception ignored) {
            closeRowStream();
        }
    }

    synchronized boolean finish() {
        return finishInto(context.getFilesDir());
    }

    synchronized boolean finishInto(File filesDir) {
        synchronized (ROWS_FILE_LOCK) {
            if (activeRecorder != this) return false;
            try {
                closeRowStream();
                prefs.edit().putBoolean("recording", false).apply();
        long startWall = prefs.getLong("start_wall_ms",
                prefs.getLong("start_ms", System.currentTimeMillis()));
        long startElapsed = prefs.getLong("start_elapsed_ms", -1);
        long duration = startElapsed >= 0
                ? Math.max(0, SystemClock.elapsedRealtime() - startElapsed)
                : Math.max(0, System.currentTimeMillis() - startWall);
        int first = prefs.getInt("start_battery", -1);
        int last = prefs.getInt("end_battery", -1);
        String summary;
        if (!SessionDataPreferences.metricEnabledForSettings(
                context, SessionDataPreferences.BATTERY_LEVEL, SessionDataPreferences.BATTERY)) {
            summary = String.format(Locale.US,
                    "Run time: %.1f minutes\nBattery level: not collected",
                    duration / 60000.0);
        } else if (first >= 0 && last >= 0) {
            summary = String.format(Locale.US,
                    "Run time: %.1f minutes\nBattery level: %d%% → %d%% (%d%% change)",
                    duration / 60000.0, first, last, last - first);
        } else {
            summary = String.format(Locale.US,
                    "Run time: %.1f minutes\nBattery level: unavailable",
                    duration / 60000.0);
        }

        File rows = new File(context.getFilesDir(), ROWS_FILE);
        if (!rows.exists() || rows.length()
                <= HEADER.getBytes(StandardCharsets.UTF_8).length) {
            rows.delete();
            return false;
        }

        String stamp = new SimpleDateFormat(
                "yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date(startWall));
        String baseName = "session_" + stamp;
        String device = deviceName();
        String meta = "SESSION INFO\nDevice,\"" +
                device.replace("\"", "\"\"") + "\"\n" +
                "Android," + Build.VERSION.RELEASE + "\n" +
                "Mode," + prefs.getString("mode", "ANDROID") + "\n" +
                "Summary\n\"" + summary.replace("\"", "\"\"") +
                "\"\n\nPERFORMANCE READINGS\n";
                return finalizeRowsFile(rows, filesDir, baseName, meta);
            } finally {
                activeRecorder = null;
                activeInProcess = false;
            }
        }
    }

    static boolean finalizeRowsFile(File rows, File filesDir, String baseName, String meta) {
        return finalizeRowsFile(rows, filesDir, baseName, meta, false);
    }

    static boolean finalizeRowsFile(
            File rows,
            File filesDir,
            String baseName,
            String meta,
            boolean validateBeforeDelete) {
        File destination = null;
        File staging = null;
        try {
            if (filesDir == null) {
                throw new java.io.IOException("Session directory unavailable.");
            }
            destination = new File(filesDir, baseName + ".csv");
            int suffix = 1;
            while (!destination.createNewFile()) {
                if (!destination.exists() || suffix > 999999) {
                    throw new java.io.IOException("Could not reserve session filename.");
                }
                destination = new File(filesDir, baseName + "-" + suffix++ + ".csv");
            }

            staging = new File(filesDir, destination.getName() + ".tmp");
            try (BufferedOutputStream out = new BufferedOutputStream(
                    new FileOutputStream(staging, false), 8192)) {
                out.write(meta.getBytes(StandardCharsets.UTF_8));
                try (FileInputStream in = new FileInputStream(rows)) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                }
                out.flush();
            }

            if (destination.exists() && !destination.delete()) {
                throw new java.io.IOException("Could not replace reserved destination.");
            }
            if (!staging.renameTo(destination)) {
                throw new java.io.IOException("Could not finalize session file.");
            }
            staging = null;
            if (validateBeforeDelete && SessionData.load(destination) == null) {
                destination.delete();
                return false;
            }
            rows.delete();
            return true;
        } catch (Exception ignored) {
            if (staging != null) staging.delete();
            if (destination != null && destination.length() == 0) destination.delete();
            return false;
        }
    }

    private String makeRow(Sample s) {
        StringBuilder row = new StringBuilder();
        row.append(String.format(Locale.US, "%02d:%02d",
                        s.timeMs / 60000, (s.timeMs / 1000) % 60)).append(',')
                .append(s.timeMs).append(',')
                .append("\"").append((s.app == null ? "Unknown" : s.app)
                        .replace("\"", "\"\"")).append("\",")
                .append(s.fps < 0 ? "" : String.format(Locale.US, "%.1f", s.fps))
                .append(',')
                .append(String.format(Locale.US, "%.0f,%.3f,%.2f,%d",
                        s.currentMa, s.voltage, s.power, s.battery));
        row.append(',').append(String.format(Locale.US, "%.1f", s.temperatureC));
        SessionCsvFormatter.appendCoreCells(row, s.cpu, 0, CpuTopology.LEGACY_CORES);
        SessionCsvFormatter.appendCoreCells(row, s.cpuFreqMHz, 0, CpuTopology.LEGACY_CORES);
        row.append(',');
        if (s.gpuFreqMHz >= 0) row.append(String.format(Locale.US, "%.1f", s.gpuFreqMHz));
        row.append(',');
        if (s.gpuLoadPercent >= 0) row.append(String.format(Locale.US, "%.1f", s.gpuLoadPercent));
        row.append(',');
        if (s.averageFrameTimeMs >= 0) row.append(String.format(Locale.US, "%.2f", s.averageFrameTimeMs));
        row.append(',');
        if (s.frameTimeStdDevMs >= 0) row.append(String.format(Locale.US, "%.2f", s.frameTimeStdDevMs));
        row.append(',');
        if (s.stutterCount >= 0) row.append(s.stutterCount);
        row.append(',');
        if (s.fpsSource != null) row.append(s.fpsSource);
        row.append(',').append('"');
        for (int i = 0; i < s.frameIntervalsMs.size(); i++) {
            if (i > 0) row.append(';');
            row.append(String.format(Locale.US, "%.3f", s.frameIntervalsMs.get(i)));
        }
        row.append('"').append(',');
        if (s.ramUsagePercent >= 0) {
            row.append(String.format(Locale.US, "%.1f", s.ramUsagePercent));
        }
        row.append(',');
        if (s.cpuTemperatureC >= 0) {
            row.append(String.format(Locale.US, "%.1f", s.cpuTemperatureC));
        }
        row.append(',');
        if (s.gpuTemperatureC >= 0) {
            row.append(String.format(Locale.US, "%.1f", s.gpuTemperatureC));
        }
        row.append(',').append(s.thermalStatus >= 0
                ? Integer.toString(s.thermalStatus) : "");
        row.append(',').append(s.coolingDeviceActive >= 0
                ? Integer.toString(s.coolingDeviceActive) : "");
        row.append(',');
        if (s.frameRefreshPeriodMs > 0) {
            row.append(String.format(Locale.US, "%.6f", s.frameRefreshPeriodMs));
        }
        row.append(',');
        if (s.droppedFrameGaps > 0) {
            row.append(s.droppedFrameGaps);
        }
        SessionCsvFormatter.appendExtraCpuCells(row, s.cpu, s.cpuFreqMHz);
        return row.append('\n').toString();
    }

    static String deviceName() {
        String soc = "";
        if (Build.VERSION.SDK_INT >= 31
                && !"unknown".equalsIgnoreCase(Build.SOC_MODEL)) {
            soc = " (" + Build.SOC_MODEL + ")";
        }
        return Build.MANUFACTURER + " " + Build.MODEL + soc;
    }
}

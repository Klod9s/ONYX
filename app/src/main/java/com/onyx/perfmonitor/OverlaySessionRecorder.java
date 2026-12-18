package com.onyx.perfmonitor;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.LongSupplier;

/** Writes sessions started and stopped from the floating overlay. */
final class OverlaySessionRecorder {
    private static final String PREFS = "overlay_session_recorder";
    private static final String ROWS_FILE = "overlay_session_rows.tmp";
    private static final String HEADER = SessionCsvFormatter.headerLine();
    private static final int HEADER_BYTES = HEADER.getBytes(StandardCharsets.UTF_8).length;

    private final Context context;
    private HydraRecording hydra;
    private final LongSupplier elapsedRealtime;
    private final android.content.SharedPreferences prefs;
    private final BatteryDrainTracker batteryDrain = new BatteryDrainTracker();
    private int cachedStartBattery = -1;
    private int cachedEndBattery = -1;
    private final SessionAccessModes accessModes = new SessionAccessModes();
    private static final Object ROWS_FILE_LOCK = new Object();
    private static volatile boolean activeInProcess = false;
    private static volatile OverlaySessionRecorder activeRecorder;

    private Writer rowStream;
    private final StringBuilder rowBuffer = new StringBuilder(1024);
    private char[] rowChars = new char[1024];
    private final Sample sessionSample = new Sample();
    private int unflushedRows = 0;
    private boolean writeFailed;

    // Nonblocking UI read; caller also verifies the shared owner and completed start.
    long activeStartElapsedMs() {
        return activeRecorder == this && prefs.getBoolean("recording", false)
                ? prefs.getLong("start_elapsed_ms", -1) : -1;
    }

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
        this(context, SystemClock::elapsedRealtime);
    }

    OverlaySessionRecorder(Context context, LongSupplier elapsedRealtime) {
        this.elapsedRealtime = elapsedRealtime;
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    synchronized boolean start() {
        synchronized (ROWS_FILE_LOCK) {
            if (activeRecorder != null && activeRecorder != this) return false;
            // A restart retires the old recording even if opening new rows fails.
            if (hydra != null) {
                hydra.finish();
                hydra = null;
            }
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
                rowStream = new OutputStreamWriter(new FileOutputStream(rows, false), StandardCharsets.UTF_8);
                rowStream.write(HEADER);
                rowStream.flush();
                unflushedRows = 0;
                writeFailed = false;
                long now = System.currentTimeMillis();
                prefs.edit()
                        .putLong("start_wall_ms", now)
                        .putLong("start_elapsed_ms", elapsedRealtime.getAsLong())
                        .putInt("start_battery", -1)
                        .putInt("end_battery", -1)
                        .remove("mode")
                        .putString("advanced_metadata", SessionMetadata.capture(context))
                        .putBoolean("recording", true)
                        .apply();
                batteryDrain.reset();
                cachedStartBattery = -1;
                cachedEndBattery = -1;
                accessModes.reset();
                hydra = new HydraRecording(context);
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
        Writer stream = rowStream;
        rowStream = null;
        unflushedRows = 0;
        if (stream == null) return;
        try {
            stream.close(); // Writer.close also flushes; always attempt to close.
        } catch (IOException | RuntimeException error) {
            writeFailed = true;
            android.util.Log.w("OnyxRecorder", "Could not flush or close recording rows", error);
        }
    }

    synchronized boolean hasUnfinishedRows() {
        File rows = new File(context.getFilesDir(), ROWS_FILE);
        return rows.exists() && rows.length() > HEADER_BYTES;
    }

    static boolean preserveUnfinishedRows(File rows, File filesDir) {
        if (!rows.exists()) return true;
        // An older app or a different CPU topology can have a shorter header.
        // Only discard a small file when nothing follows its own header.
        if (rows.length() <= HEADER_BYTES) {
            boolean empty;
            try (BufferedInputStream input = new BufferedInputStream(new FileInputStream(rows))) {
                int c;
                do { c = input.read(); } while (c != -1 && c != '\n');
                empty = input.read() == -1;
            } catch (IOException error) {
                return false;
            }
            if (empty) return rows.delete();
        }
        long stampMs = rows.lastModified() > 0
                ? rows.lastModified() : System.currentTimeMillis();
        String stamp = new SimpleDateFormat(
                "yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date(stampMs));
        for (int suffix = 0; suffix < 1000; suffix++) {
            File backup = new File(filesDir, "overlay_recovery_" + stamp
                    + (suffix == 0 ? "" : "-" + suffix) + ".tmp");
            try {
                Files.move(rows.toPath(), backup.toPath());
                return true;
            } catch (FileAlreadyExistsException collision) {
                // Keep searching without overwriting a previous recovery.
            } catch (IOException error) {
                return false;
            }
        }
        return false;
    }

    synchronized boolean isRecording() {
        return activeRecorder == this && prefs.getBoolean("recording", false);
    }

    boolean append(Sample sample, String mode) {
        return append(sample, mode, MetricMask.fromCollectionSettings(context));
    }

    synchronized boolean append(Sample sample, String mode, MetricMask collection) {
        if (sample == null || !isRecording()) return true;
        if (writeFailed) return false;
        long startElapsed = prefs.getLong("start_elapsed_ms", -1);
        long elapsed = startElapsed >= 0
                ? Math.max(0, elapsedRealtime.getAsLong() - startElapsed)
                : Math.max(0, System.currentTimeMillis() - prefs.getLong(
                "start_wall_ms",
                prefs.getLong("start_ms", System.currentTimeMillis())));
        double drain = batteryDrain.observe(sample.battery, elapsed, sample.secondsPerPercent);
        boolean batValid = sample.battery >= 0 && sample.battery <= 100;

        boolean batEnabled = collection.has(MetricMask.BATTERY_LEVEL);
        boolean updateStart = batEnabled && batValid && cachedStartBattery < 0;
        boolean updateEnd = batEnabled && batValid && sample.battery != cachedEndBattery;
        if (updateStart || updateEnd) {
            android.content.SharedPreferences.Editor editor = prefs.edit();
            if (updateStart) {
                cachedStartBattery = sample.battery;
                editor.putInt("start_battery", sample.battery);
            }
            if (updateEnd) {
                cachedEndBattery = sample.battery;
                editor.putInt("end_battery", sample.battery);
            }
            editor.apply();
        }

        try {
            if (rowStream == null) {
                File rows = new File(context.getFilesDir(), ROWS_FILE);
                rowStream = new OutputStreamWriter(new FileOutputStream(rows, true), StandardCharsets.UTF_8);
            }
            boolean pacing = collection.has(MetricMask.FRAME_PACING);
            SessionDataPreferences.copyForSession(sample, collection, sessionSample, false);
            // The original sample has already been published to live readers.
            sessionSample.timeMs = elapsed;
            if (collection.has(MetricMask.BATTERY_DRAIN)) sessionSample.secondsPerPercent = drain;
            // Production samples carry their acquisition mode. The caller's
            // mode is only a compatibility fallback for an untagged sample.
            if (SessionAccessModes.normalize(sessionSample.accessMode).isEmpty())
                sessionSample.accessMode = SessionAccessModes.normalize(mode);
            accessModes.observe(sessionSample, pacing);
            appendRow(rowBuffer, sessionSample, pacing ? sample.frameIntervalsMs
                    : java.util.Collections.emptyList());
            rowChars = writeBufferedRow(rowStream, rowBuffer, rowChars);
            if (++unflushedRows >= 10) {
                rowStream.flush();
                unflushedRows = 0;
            }
        } catch (IOException | RuntimeException error) {
            writeFailed = true;
            android.util.Log.w("OnyxRecorder", "Recording write failed; preserving temporary rows", error);
            closeRowStream();
        } finally {
            // Keep the backing capacity but clear the count.
            sessionSample.frameIntervalsMs.clear();
        }
        return !writeFailed;
    }

    synchronized boolean hadWriteFailure() {
        return writeFailed;
    }

    synchronized boolean ownsRows() {
        return activeRecorder == this;
    }

    synchronized boolean finish() {
        return finishInto(context.getFilesDir());
    }

    synchronized boolean finishInto(File filesDir) {
        synchronized (ROWS_FILE_LOCK) {
            if (activeRecorder != this) return false;
            if (hydra != null) hydra.finish();
            try {
                closeRowStream();
                prefs.edit().putBoolean("recording", false).apply();
                // Never present a file with potentially truncated rows as a complete session.
                // The existing recovery path can recover valid rows from the temporary file.
                if (writeFailed) return false;
                long startWall = prefs.getLong("start_wall_ms",
                        prefs.getLong("start_ms", System.currentTimeMillis()));
                long startElapsed = prefs.getLong("start_elapsed_ms", -1);
                long duration = startElapsed >= 0
                        ? Math.max(0, elapsedRealtime.getAsLong() - startElapsed)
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
                if (!rows.exists() || rows.length() <= HEADER_BYTES) {
                    rows.delete();
                    return false;
                }

                String stamp = new SimpleDateFormat(
                        "yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date(startWall));
                String baseName = "session_" + stamp;
                String device = deviceName();
                String meta = "SESSION INFO\nDevice," +
                        SessionCsvFormatter.quoteSafeText(device) + "\n" +
                        "Android," + Build.VERSION.RELEASE + "\n" +
                        "Mode," + accessModes.mode() + "\n" +
                        prefs.getString("advanced_metadata", "") +
                        (hydra == null ? "" : hydra.metadata()) +
                        accessModes.metadata() +
                        "Summary\n" + SessionCsvFormatter.quoteSafeText(summary) +
                        "\n\nPERFORMANCE READINGS\n";
                return finalizeRowsFile(rows, filesDir, baseName, meta);
            } finally {
                hydra = null;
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
        try {
            return finalizeRowsFile(rows, filesDir, baseName, meta,
                    validateBeforeDelete ? scanRows(rows) : null);
        } catch (IOException e) {
            return false;
        }
    }

    static boolean finalizeRowsFile(File rows, File filesDir, String baseName,
                                    String meta, RecoveryScan scan) {
        File staging = null;
        try {
            if (filesDir == null) {
                throw new java.io.IOException("Session directory unavailable.");
            }
            long completeBytes = scan != null ? scan.completeBytes : rows.length();
            if (completeBytes <= 0) return false;
            staging = SessionPublication.stage(filesDir);
            try (FileOutputStream fos = new FileOutputStream(staging, false);
                 BufferedOutputStream out = new BufferedOutputStream(fos, 8192)) {
                out.write(meta.getBytes(StandardCharsets.UTF_8));
                try (FileInputStream in = new FileInputStream(rows)) {
                    byte[] buffer = new byte[8192];
                    long remaining = completeBytes;
                    while (remaining > 0) {
                        int count = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                        if (count < 0) throw new IOException("Recording rows changed during finalization");
                        out.write(buffer, 0, count);
                        remaining -= count;
                    }
                }
                out.flush();
                fos.getFD().sync();
            }

            // Validate every complete recovered record before removing the
            // original. Avoid building all metric and frame arrays during recovery.
            if (scan != null && !SessionData.isValidSession(staging)) return false;
            // Full recovery can be retried after a crash or a failed unlink.
            // Never deduplicate independent, normally completed recordings.
            if (scan == null || !new BackupSessionIndex(filesDir).contains(staging)) {
                SessionPublication.publish(staging, baseName);
                staging = null;
            }
            rows.delete();
            return true;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (staging != null) staging.delete();
        }
    }

    static final class RecoveryScan {
        long completeBytes = -1;
        long lastTimeMs = -1;
    }

    /** Recovery only: locate the last newline outside a quoted CSV field.
     * Keep the original file untouched until a valid recovered session is saved. */
    static long completeRowsLength(File rows) throws IOException {
        return scanRows(rows).completeBytes;
    }

    static RecoveryScan scanRows(File rows) throws IOException {
        RecoveryScan result = new RecoveryScan();
        long position = 0, records = 0;
        int field = 0;
        long elapsed = 0;
        boolean digits = false;
        boolean quoted = false;
        try (FileInputStream input = new FileInputStream(rows)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                for (int i = 0; i < count; i++) {
                    int value = buffer[i] & 0xff;
                    position++;
                    // A doubled quote toggles twice, leaving the quoted state intact.
                    if (value == '"') quoted = !quoted;
                    else if (value == '\n' && !quoted) {
                        if (++records >= 2) {
                            result.completeBytes = position;
                            if (field >= 2 && digits && elapsed >= 0) result.lastTimeMs = elapsed;
                        }
                        field = 0;
                        elapsed = 0;
                        digits = false;
                    } else if (!quoted && field < 2) {
                        // Recorder writes MM:SS,elapsedMs,"app",... . Commit
                        // the timestamp only at a complete CSV record boundary.
                        if (value == ',') field++;
                        else if (field == 1) {
                            int digit = value - '0';
                            if (digit < 0 || digit > 9 || elapsed > (Long.MAX_VALUE - digit) / 10)
                                elapsed = -1;
                            else if (elapsed >= 0) {
                                elapsed = elapsed * 10 + digit;
                                digits = true;
                            }
                        }
                    }
                }
            }
        }
        return result;
    }

    /** Copies characters into a reusable array instead of allocating a String and byte[] per row. */
    static char[] writeBufferedRow(Writer writer, StringBuilder row, char[] buffer) throws IOException {
        int length = row.length();
        if (buffer.length < length) buffer = new char[Math.max(length, buffer.length * 2)];
        // Avoid StringBuilder.getChars API-level restrictions while reusing the buffer.
        for (int i = 0; i < length; i++) buffer[i] = row.charAt(i);
        writer.write(buffer, 0, length);
        return buffer;
    }

    private static void appendSafeUnquotedToken(StringBuilder row, String value) {
        if (value == null || value.isEmpty()) return;
        boolean needsQuote = Character.isISOControl(value.charAt(0));
        if (!needsQuote) {
            int first = 0;
            while (first < value.length()
                    && (Character.isWhitespace(value.charAt(first))
                    || Character.isISOControl(value.charAt(first)))) {
                first++;
            }
            if (first < value.length()) {
                char initial = value.charAt(first);
                if (initial == '=' || initial == '+' || initial == '-' || initial == '@') {
                    needsQuote = true;
                }
            }
        }
        if (!needsQuote) {
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == ',' || c == '"' || c == '\r' || c == '\n') {
                    needsQuote = true;
                    break;
                }
            }
        }
        if (needsQuote) {
            SessionCsvFormatter.appendSafeText(row, value);
        } else {
            row.append(value);
        }
    }

    static void appendRow(StringBuilder row, Sample s) {
        appendRow(row, s, s.frameIntervalsMs);
    }

    static void appendRow(StringBuilder row, Sample s, java.util.List<Double> intervals) {
        row.setLength(0);
        SessionCsvFormatter.appendElapsed(row, s.timeMs);
        row.append(',').append(s.timeMs).append(',');
        SessionCsvFormatter.appendSafeText(row, s.app == null ? "Unknown" : s.app);
        row.append(',');
        SessionCsvFormatter.appendBasicMetrics(row, s);
        SessionCsvFormatter.appendCoreCells(row, s.cpu, 0, CpuTopology.LEGACY_CORES);
        SessionCsvFormatter.appendCoreCells(row, s.cpuFreqMHz, 0, CpuTopology.LEGACY_CORES);
        row.append(',');
        if (s.gpuFreqMHz >= 0) FastDecimal.append(row, s.gpuFreqMHz, 1);
        row.append(',');
        if (s.gpuLoadPercent >= 0) FastDecimal.append(row, s.gpuLoadPercent, 1);
        row.append(',');
        if (s.averageFrameTimeMs >= 0) FastDecimal.append(row, s.averageFrameTimeMs, 2);
        row.append(',');
        if (s.frameTimeStdDevMs >= 0) FastDecimal.append(row, s.frameTimeStdDevMs, 2);
        row.append(',');
        if (s.stutterCount >= 0) row.append(s.stutterCount);
        row.append(',');
        appendSafeUnquotedToken(row, s.fpsSource);
        row.append(',').append('"');
        if (intervals instanceof SessionData.DoubleList) {
            SessionData.DoubleList dl = (SessionData.DoubleList) intervals;
            double[] raw = dl.rawArray();
            for (int i = 0, n = dl.size(); i < n; i++) {
                if (i > 0) row.append(';');
                FastDecimal.append(row, raw[i], 3);
            }
        } else if (intervals instanceof SessionData.FixedDoubleList) {
            double[] raw = ((SessionData.FixedDoubleList) intervals).rawArray();
            for (int i = 0; i < raw.length; i++) {
                if (i > 0) row.append(';');
                FastDecimal.append(row, raw[i], 3);
            }
        } else {
            for (int i = 0, n = intervals.size(); i < n; i++) {
                if (i > 0) row.append(';');
                FastDecimal.append(row, intervals.get(i), 3);
            }
        }
        row.append('"').append(',');
        if (s.ramUsagePercent >= 0) {
            FastDecimal.append(row, s.ramUsagePercent, 1);
        }
        row.append(',');
        if (s.cpuTemperatureC >= 0) {
            FastDecimal.append(row, s.cpuTemperatureC, 1);
        }
        row.append(',');
        if (s.gpuTemperatureC >= 0) {
            FastDecimal.append(row, s.gpuTemperatureC, 1);
        }
        row.append(',');
        if (s.thermalStatus >= 0) row.append(s.thermalStatus);
        row.append(',');
        if (s.coolingDeviceActive >= 0) row.append(s.coolingDeviceActive);
        row.append(',');
        if (s.frameRefreshPeriodMs > 0) {
            FastDecimal.append(row, s.frameRefreshPeriodMs, 6);
        }
        row.append(',');
        if (s.droppedFrameGaps > 0) {
            row.append(s.droppedFrameGaps);
        }
        SessionCsvFormatter.appendExtraCpuCells(row, s.cpu, s.cpuFreqMHz);
        SessionCsvFormatter.appendPowerValidity(row, s);
        SessionCsvFormatter.appendSocTemperature(row, s);
        SessionCsvFormatter.appendAccessMode(row, s);
        row.append('\n');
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
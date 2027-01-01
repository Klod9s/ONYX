package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.RandomAccess;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One parsed ONYX session CSV: the readings plus info about where it came from.
 * Used by the analysis screen and the compare screen.
 */
public class SessionData {

    /**
     * Primitive-backed List<Double> to eliminate per-element Double boxing while
     * preserving full List<Double> compatibility for callers, charts, and tests.
     */
    public static final class DoubleList extends AbstractList<Double> implements RandomAccess {
        private static final double[] EMPTY = new double[0];
        private double[] data = EMPTY;
        private int size;

        public DoubleList() {
        }

        DoubleList(int initialCapacity) {
            if (initialCapacity > 0) data = new double[initialCapacity];
        }

        public void addDouble(double value) {
            if (size == data.length) grow(size + 1);
            data[size++] = value;
            modCount++;
        }

        public double getDouble(int index) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            return data[index];
        }

        public double setDouble(int index, double value) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            double old = data[index];
            data[index] = value;
            return old;
        }

        /** Direct backing array for internal primitive loops; valid indices are [0, size()). */
        double[] rawArray() {
            return data;
        }
        void ensureCapacity(int minCapacity) {
            if (minCapacity > data.length) grow(minCapacity);
        }

        void addAllFrom(double[] src, int count) {
            if (src == null || count <= 0) return;
            ensureCapacity(size + count);
            System.arraycopy(src, 0, data, size, count);
            size += count;
            modCount++;
        }

        void addAllFrom(DoubleList src) {
            if (src == null || src.size == 0) return;
            addAllFrom(src.data, src.size);
        }

        void trimLeading(int dropCount) {
            if (dropCount <= 0) return;
            if (dropCount >= size) {
                size = 0;
            } else {
                System.arraycopy(data, dropCount, data, 0, size - dropCount);
                size -= dropCount;
            }
            modCount++;
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public Double get(int index) {
            return getDouble(index);
        }

        @Override
        public Double set(int index, Double element) {
            return setDouble(index, element == null ? Double.NaN : element);
        }

        @Override
        public boolean add(Double element) {
            addDouble(element == null ? Double.NaN : element);
            return true;
        }

        @Override
        public void add(int index, Double element) {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            if (size == data.length) grow(size + 1);
            if (index < size) {
                System.arraycopy(data, index, data, index + 1, size - index);
            }
            data[index] = element == null ? Double.NaN : element;
            size++;
            modCount++;
        }

        @Override
        public Double remove(int index) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            double old = data[index];
            int moved = size - index - 1;
            if (moved > 0) System.arraycopy(data, index + 1, data, index, moved);
            size--;
            modCount++;
            return old;
        }

        @Override
        public void clear() {
            size = 0;
            modCount++;
        }

        private void grow(int minCapacity) {
            int oldCap = data.length;
            int newCap = oldCap == 0 ? 16 : (oldCap < 64 ? oldCap * 2 : oldCap + (oldCap >>> 1));
            if (newCap < minCapacity) newCap = minCapacity;
            data = Arrays.copyOf(data, newCap);
        }
    }

    /** Read-only List<Double> backed directly by a primitive double[] without boxing on creation. */
    static final class FixedDoubleList extends AbstractList<Double> implements RandomAccess {
        private final double[] data;

        FixedDoubleList(double[] data) {
            this.data = data;
        }

        double[] rawArray() {
            return data;
        }

        @Override
        public int size() {
            return data.length;
        }

        @Override
        public Double get(int index) {
            return data[index];
        }
    }


    /** Primitive-backed List<Boolean> to avoid boxed Boolean arrays. */
    static final class BooleanList extends AbstractList<Boolean> implements RandomAccess {
        private static final boolean[] EMPTY = new boolean[0];
        private boolean[] data = EMPTY;
        private int size;

        void addBoolean(boolean value) {
            if (size == data.length) grow(size + 1);
            data[size++] = value;
            modCount++;
        }

        boolean getBoolean(int index) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            return data[index];
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public Boolean get(int index) {
            return getBoolean(index);
        }

        @Override
        public boolean add(Boolean element) {
            addBoolean(Boolean.TRUE.equals(element));
            return true;
        }

        @Override
        public Boolean set(int index, Boolean element) {
            boolean old = getBoolean(index);
            data[index] = Boolean.TRUE.equals(element);
            return old;
        }

        @Override
        public void clear() {
            size = 0;
            modCount++;
        }

        private void grow(int minCapacity) {
            int oldCap = data.length;
            int newCap = oldCap == 0 ? 16 : (oldCap < 64 ? oldCap * 2 : oldCap + (oldCap >>> 1));
            if (newCap < minCapacity) newCap = minCapacity;
            data = Arrays.copyOf(data, newCap);
        }
    }

    // ---------- Info about the session ----------
    public String fileName = "";
    public String deviceName = ""; // empty = old session, device not recorded
    public String androidVersion = "";
    public String mode = ""; // ROOT / SHIZUKU / WADB / ANDROID / MIXED / RECOVERED
    public boolean imported = false;
    public String originalName = ""; // original file name, for imported sessions
    public long fileModifiedMs = 0;
    public final Map<String, String> advancedMetadata = new LinkedHashMap<>();
    public final List<String> apps = new ArrayList<>();
    /** Per-row acquisition mode; empty for sessions that did not record it. */
    public final List<String> accessModes = new ArrayList<>();
    final BooleanList preciseTime = new BooleanList();
    final BooleanList sampleCaptureGap = new BooleanList();

    // ---------- Readings (one entry per sample, -1 = unavailable) ----------
    public final DoubleList times = new DoubleList();
    public final DoubleList fps = new DoubleList();
    public final List<String> fpsSource = new ArrayList<>();
    public final DoubleList current = new DoubleList();
    public final DoubleList voltage = new DoubleList();
    // Signed power uses NaN for unavailable, because -1 W is a real reading.
    public final DoubleList power = new DoubleList();
    public final DoubleList battery = new DoubleList();
    public final DoubleList secondsPerPercent = new DoubleList();
    public final DoubleList temperature = new DoubleList();
    public final List<List<Double>> cpu = new ArrayList<>();
    public final List<List<Double>> cpuFreq = new ArrayList<>();
    public final DoubleList gpuFreq = new DoubleList();
    public final DoubleList gpuLoad = new DoubleList();
    public final DoubleList averageFrameTime = new DoubleList();
    public final DoubleList frameTimeStdDev = new DoubleList();
    public final DoubleList stutterCount = new DoubleList();
    boolean legacyStutterCountColumn = false;
    // Exclusive end of each CSV row's batch, including rows with no intervals.
    final DoubleList frameBatchEnds = new DoubleList();
    public final DoubleList frameIntervalsMs = new DoubleList();

    /** Number of SurfaceFlinger buffer/queue gaps where frame intervals were lost. */
    public int frameCaptureGapCount = 0;
    /** Indices in frameIntervalsMs where a capture gap broke frame continuity. */
    public final Set<Integer> frameCaptureGapIndices = new HashSet<>();

    public final DoubleList frameIntervalRefreshPeriodsMs = new DoubleList();
    public final DoubleList ramUsage = new DoubleList();
    public final DoubleList cpuTemperature = new DoubleList();
    public final DoubleList gpuTemperature = new DoubleList();
    public final DoubleList socTemperature = new DoubleList();
    public final DoubleList socHotspotEstimate = new DoubleList();
    public final DoubleList thermalStatus = new DoubleList();
    public final DoubleList coolingDeviceActive = new DoubleList();

    private final DoubleList[] cpuCols = new DoubleList[CpuTopology.MAX_CORES];
    private final DoubleList[] cpuFreqCols = new DoubleList[CpuTopology.MAX_CORES];
    private int coreListCount = 0;

    private boolean foundReadingsMarker = false;
    private static final String RECORDED_AT = "Recorded at,";
    private long recordedAtMs = -1;

    private static final Pattern CPU_USAGE_HEADER = Pattern.compile("CPU (\\d+) \\(%\\)");
    private static final Pattern CPU_FREQUENCY_HEADER =
            Pattern.compile("CPU (\\d+) Frequency \\(MHz\\)");

    private static final double[] POW10 = {
            1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7,
            1e8, 1e9, 1e10, 1e11, 1e12, 1e13, 1e14, 1e15
    };

    private static final ThreadLocal<SimpleDateFormat> NAME_DATE_FORMAT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US));

    /**
     * Header column of each core beyond the legacy 8 (-1 = not in this file).
     * The first 8 cores are read by position, as they always were; later cores
     * are appended at the end of each row, so they are found by header name.
     */
    private final int[] extraCpuColumn = unmappedColumns();
    private final int[] extraCpuFreqColumn = unmappedColumns();

    /** True when the file carries a millisecond-precision time column. */
    boolean hasTimeMsColumn = false;

    private SessionData() {
        ensureCoreLists(CpuTopology.LEGACY_CORES);
    }

    private static int[] unmappedColumns() {
        int[] columns = new int[CpuTopology.MAX_CORES];
        Arrays.fill(columns, -1);
        return columns;
    }

    private void ensureCoreLists(int coreCount) {
        int target = Math.min(coreCount, CpuTopology.MAX_CORES);
        while (coreListCount < target) {
            DoubleList load = new DoubleList();
            DoubleList freq = new DoubleList();
            cpuCols[coreListCount] = load;
            cpuFreqCols[coreListCount] = freq;
            cpu.add(load);
            cpuFreq.add(freq);
            coreListCount++;
        }
    }

    /** Records "CPU 8 (%)" / "CPU 8 Frequency (MHz)" header columns for cores beyond the legacy 8. */
    private void registerCoreColumn(String name, int column) {
        Matcher usage = CPU_USAGE_HEADER.matcher(name);
        Matcher frequency = CPU_FREQUENCY_HEADER.matcher(name);
        boolean isUsage = usage.matches();
        if (!isUsage && !frequency.matches()) return;

        int core;
        try {
            core = Integer.parseInt((isUsage ? usage : frequency).group(1));
        } catch (NumberFormatException e) {
            return;
        }
        if (core < CpuTopology.LEGACY_CORES || core >= CpuTopology.MAX_CORES) return;

        (isUsage ? extraCpuColumn : extraCpuFreqColumn)[core] = column;
        ensureCoreLists(core + 1);
    }

    /** Cores to show for CPU load: highest core with any reading, plus one (0 = none). */
    public int activeCpuCoreCount() {
        return activeCores(cpu);
    }

    /** Cores to show for CPU frequency: highest core with any reading, plus one (0 = none). */
    public int activeCpuFreqCoreCount() {
        return activeCores(cpuFreq);
    }

    private static int activeCores(List<List<Double>> series) {
        for (int core = series.size() - 1; core >= 0; core--) {
            List<Double> list = series.get(core);
            if (list instanceof DoubleList) {
                DoubleList dl = (DoubleList) list;
                double[] raw = dl.rawArray();
                for (int i = 0, n = dl.size(); i < n; i++) {
                    double value = raw[i];
                    if (Double.isFinite(value) && value >= 0) return core + 1;
                }
            } else {
                for (Double value : list) {
                    if (value != null && Double.isFinite(value) && value >= 0) return core + 1;
                }
            }
        }
        return 0;
    }

    // ---------- Public API ----------

    /** Full load without knowing if it was imported. Returns null if unreadable. */
    public static SessionData load(File file) {
        return load(null, file);
    }

    /** Full load including the "imported" info. Returns null if unreadable. */
    public static SessionData load(Context context, File file) {
        SessionData data = parse(context, file, false);
        if (data == null || !data.foundReadingsMarker || data.times.isEmpty()) {
            return null;
        }
        return data;
    }

    /** Fast load of only the info (device, imported, date). No readings. */
    public static SessionData readMeta(Context context, File file) {
        return parse(context, file, true);
    }

    // A pending frame batch can contain 20,000 intervals. Leave room for
    // those rows, while bounding malformed physical AND logical CSV records.
    static final int MAX_RECORD_CHARS = 256 * 1024;

    /** Streaming import check; never allocates the full session's metric arrays. */
    static boolean isValidSession(File file) {
        if (file == null || !file.isFile()) return false;
        try (InputStreamReader reader = new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8)) {
            CsvRecordReader records = new CsvRecordReader(reader);
            CsvRow row = new CsvRow();
            String line;
            boolean inReadings = false;
            boolean expectHeader = false;
            int timeMsColumn = -1;
            int headerColumns = 0;
            boolean hasRows = false;
            while ((line = records.next()) != null) {
                if (!inReadings) {
                    if (line.equals("PERFORMANCE READINGS")) {
                        inReadings = true;
                        expectHeader = true;
                    }
                    continue;
                }
                if (expectHeader) {
                    row.parse(line);
                    timeMsColumn = importTimeColumn(row);
                    if (timeMsColumn == -2) return false;
                    headerColumns = row.size();
                    expectHeader = false;
                    continue;
                }
                if (line.trim().isEmpty()) continue;
                row.parse(line);
                if (!validReading(row, headerColumns, timeMsColumn)) return false;
                hasRows = true;
            }
            return inReadings && !expectHeader && hasRows;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    // SessionData's reader uses positional columns. Match its actual current
    // and legacy prefixes, including the older unitless names and drain column.
    // -2 = invalid header; -1 = legacy time only; 1 = precise time column.
    private static int importTimeColumn(CsvRow row) {
        if (!headerIs(row, 0, "Time")) return -2;
        boolean precise = headerIs(row, 1, "Time (ms)");
        int p = precise ? 2 : 1;
        if (!(headerIs(row, p++, "App", "Unused"))
                || !headerIs(row, p++, "FPS")
                || !headerIs(row, p++, "Current (mA)", "Current")
                || !headerIs(row, p++, "Voltage (V)", "Voltage")
                || !headerIs(row, p++, "Power (W)", "Power")
                || !headerIs(row, p++, "Battery (%)", "Battery")) return -2;
        if (headerIs(row, p, "Seconds per 1% drain")) {
            // The full reader recognizes this legacy field by its exact name.
            if (!"Seconds per 1% drain".equals(row.getString(p))) return -2;
            p++;
        }
        if (!headerIs(row, p, "Temperature (°C)", "Temperature")) return -2;
        for (int i = p + 1; i < row.size(); i++) {
            if (headerIs(row, i, "Time (ms)", "Time", "Seconds per 1% drain")) return -2;
        }
        return precise ? 1 : -1;
    }

    private static boolean headerIs(CsvRow row, int col, String... names) {
        if (col >= row.size()) return false;
        String actual = row.getString(col).trim();
        for (String name : names) {
            if (name.equalsIgnoreCase(actual)) return true;
        }
        return false;
    }

    private static boolean isValidTimestamp(CsvRow row, int timeMsColumn) {
        if (timeMsColumn >= 0 && timeMsColumn < row.size()) {
            double ms = row.number(timeMsColumn);
            if (Double.isFinite(ms) && ms >= 0) return true;
        }
        return Double.isFinite(parseSeconds(row, 0));
    }

    private static boolean validReading(CsvRow row, int headerColumns, int timeMsColumn) {
        // Historical recordings may omit trailing optional metrics.
        return row.size() >= 8 && row.size() <= headerColumns && isValidTimestamp(row, timeMsColumn);
    }

    /** Called only for damaged recorder files. Never relax ordinary import validation. */
    static long copyRecoverableRows(File source, Writer out) throws IOException {
        try (InputStreamReader input = new InputStreamReader(
                new FileInputStream(source), StandardCharsets.UTF_8)) {
            CsvRecordReader records = new CsvRecordReader(input);
            String header = records.next();
            if (header == null || !records.terminated) return 0;
            CsvRow row = new CsvRow();
            row.parse(header);
            int timeColumn = importTimeColumn(row);
            if (timeColumn == -2) return 0;
            int columns = row.size();
            int gapColumn = -1;
            for (int i = 0; i < columns; i++) {
                if ("Frame Capture Gaps".equals(row.getString(i).trim())) gapColumn = i;
            }
            out.write(header);
            if (gapColumn < 0) {
                // Keep the original width for validation. Older files can end
                // before the last positional metric (cooling device at 36 + offset).
                // Pad past it so the gap flag cannot become a CPU or sensor value.
                int timeOffset = timeColumn >= 0 ? 1 : 0;
                int offset = timeOffset + (headerIs(row, 7 + timeOffset, "Seconds per 1% drain") ? 0 : -1);
                gapColumn = Math.max(columns, 37 + offset);
                for (int i = columns; i <= gapColumn; i++) out.write(',');
                out.write("Frame Capture Gaps");
            }
            out.write('\n');
            long kept = 0;
            boolean gap = false, damaged = false;
            while (true) {
                String line;
                try {
                    line = records.next(true);
                } catch (CsvFormatException unsafeBoundary) {
                    // A line after a broken quote might be part of the same field.
                    // Stop here. Real I/O failures still abort the entire operation.
                    damaged = true;
                    break;
                }
                if (line == null) break;
                if (!records.terminated) {
                    damaged = true;
                    break;
                }
                if (records.oversized) {
                    damaged = true;
                    gap = true;
                    continue;
                }
                if (line.trim().isEmpty()) continue;
                row.parse(line);
                if (!validReading(row, columns, timeColumn)) {
                    damaged = true;
                    gap = true;
                    continue;
                }
                // Do not calculate continuous frame windows across a discarded row.
                if (gap && kept > 0 && row.number(gapColumn) < 1) {
                    if (gapColumn >= row.size()) {
                        out.write(line);
                        for (int i = row.size(); i <= gapColumn; i++) out.write(',');
                        out.write('1');
                    } else {
                        int start = row.start(gapColumn), end = row.end(gapColumn);
                        out.write(line, 0, start);
                        out.write('1');
                        out.write(line, end, line.length() - end);
                    }
                } else {
                    out.write(line);
                }
                out.write('\n');
                gap = false;
                kept++;
            }
            // A failed save of an intact file must not be relabeled as partial.
            return damaged ? kept : 0;
        }
    }

    private static final class CsvFormatException extends IOException {
        CsvFormatException(String message) { super(message); }
    }

    /** All CSV paths enforce the same limit before appending to the record buffer. */
    private static final class CsvRecordReader {
        private static final int FIELD_START = 0, PLAIN = 1, QUOTED = 2, AFTER_QUOTE = 3;
        private final java.io.Reader reader;
        private final char[] chunk;
        private final StringBuilder record = new StringBuilder(512);
        private int pos, limit;
        private boolean skipLf, terminated, oversized;

        CsvRecordReader(java.io.Reader reader) {
            this(reader, 8192);
        }

        CsvRecordReader(java.io.Reader reader, int chunkSize) {
            this.reader = reader;
            chunk = new char[chunkSize];
        }

        private boolean available() throws IOException {
            while (pos == limit) {
                limit = reader.read(chunk);
                pos = 0;
                if (limit < 0) {
                    limit = 0;
                    return false;
                }
            }
            return true;
        }

        // History and analysis accept legacy quoting. Scan a chunk at a time,
        // normalizing embedded CRLF as before without allocating physical lines.
        String nextLegacy() throws IOException {
            record.setLength(0);
            boolean quoted = false;
            while (available()) {
                if (skipLf) {
                    skipLf = false;
                    if (chunk[pos] == '\n') {
                        pos++;
                        continue;
                    }
                }
                int start = pos;
                while (pos < limit) {
                    char c = chunk[pos];
                    if (c == '\r' || c == '\n') break;
                    if (c == '"') quoted = !quoted;
                    pos++;
                }
                int length = pos - start;
                if (length > MAX_RECORD_CHARS - record.length())
                    throw new CsvFormatException("CSV record exceeds size limit");
                if (pos == limit) {
                    record.append(chunk, start, length);
                    continue;
                }
                skipLf = chunk[pos++] == '\r';
                if (!quoted && record.length() == 0) return new String(chunk, start, length);
                record.append(chunk, start, length);
                if (!quoted) return record.toString();
                if (record.length() == MAX_RECORD_CHARS)
                    throw new CsvFormatException("CSV record exceeds size limit");
                record.append('\n');
            }
            return record.length() == 0 ? null : record.toString();
        }

        // Import and recovery require well-formed fields and unambiguous boundaries.
        String next() throws IOException {
            return next(false);
        }

        String next(boolean skipOversized) throws IOException {
            oversized = false;
            terminated = false;
            record.setLength(0);
            int state = FIELD_START;
            for (;;) {
                int c = available() ? chunk[pos++] : -1;
                if (c < 0) {
                    if (state == QUOTED) throw new CsvFormatException("Unclosed CSV quote");
                    return record.length() == 0 ? null : record.toString();
                }
                if (skipLf) {
                    skipLf = false;
                    if (c == '\n') continue;
                }
                if (state != QUOTED && (c == '\r' || c == '\n')) {
                    skipLf = c == '\r';
                    terminated = true;
                    return oversized ? "" : record.toString();
                }
                if (state == FIELD_START) {
                    if (c == '"') state = QUOTED;
                    else if (c != ',') state = PLAIN;
                } else if (state == PLAIN) {
                    if (c == '"') throw new CsvFormatException("Unexpected CSV quote");
                    if (c == ',') state = FIELD_START;
                } else if (state == QUOTED) {
                    if (c == '"') state = AFTER_QUOTE;
                } else {
                    if (c == '"') state = QUOTED;
                    else if (c == ',') state = FIELD_START;
                    else throw new CsvFormatException("Unexpected text after CSV quote");
                }
                if (record.length() >= MAX_RECORD_CHARS) {
                    if (!skipOversized) throw new CsvFormatException("CSV record exceeds size limit");
                    // Continue checking quotes until the record really ends.
                    oversized = true;
                } else {
                    record.append((char) c);
                }
            }
        }
    }

    /** Read just the session-card metrics, without allocating sample or frame lists. */
    static double[] readQuickSummary(File file) {
        try (InputStreamReader input = new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8)) {
            CsvRecordReader reader = new CsvRecordReader(input, 64 * 1024);
            String line;
            do {
                line = reader.nextLegacy();
                if (line == null) return null;
            } while (!"PERFORMANCE READINGS".equals(line));
            line = reader.nextLegacy();
            if (line == null) return null;
            CsvRow row = new CsvRow();
            row.parse(line);
            int offset = headerIs(row, 1, "Time (ms)") ? 1 : 0;
            long rows = 0, fpsCount = 0;
            double last = 0, fpsSum = 0, firstBattery = -1, lastBattery = -1;
            while ((line = reader.nextLegacy()) != null) {
                row.parsePrefix(line, 8);
                if (row.size() < 8) continue;
                double time = offset == 1 ? row.number(1) / 1000.0 : -1;
                if (time < 0) time = parseSeconds(row, 0);
                last = Double.isFinite(time) ? time : (rows == 0 ? 0 : last + 1);
                rows++;
                double fps = row.number(2 + offset);
                if (fps > 0) {
                    fpsSum += fps;
                    fpsCount++;
                }
                double battery = row.number(6 + offset);
                if (battery >= 0) {
                    if (firstBattery < 0) firstBattery = battery;
                    lastBattery = battery;
                }
            }
            return rows == 0 ? null : new double[]{rows, last,
                    fpsCount == 0 ? -1 : fpsSum / fpsCount, firstBattery, lastBattery};
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
            return null;
        }
    }

    /** "Honor 400 Pro" or "Unknown device". */
    public String deviceLabel() {
        return deviceName.isEmpty() ? "Unknown device" : deviceName;
    }

    /** Date of the session, e.g. "Nov 22, 2026 03:15 PM". */
    public String dateLabel() {
        SimpleDateFormat out =
                new SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.getDefault());

        return out.format(sessionDate());
    }

    long embeddedTimestamp() { return recordedAtMs; }

    String recordingDateLine() {
        return RECORDED_AT + NAME_DATE_FORMAT.get().format(sessionDate()) + "\n";
    }

    /** Older CSVs encode the date only in the original or internal filename. */
    public Date sessionDate() {
        if (recordedAtMs >= 0) return new Date(recordedAtMs);
        Date d = dateFromName(originalName);
        if (d == null) d = dateFromName(fileName);
        return d != null ? d : new Date(fileModifiedMs);
    }

    // ---------- Parsing ----------

    static String originalName(SharedPreferences meta, String fileName) {
        if (meta == null) return null;
        try {
            return meta.getString(fileName + ".original", null);
        } catch (ClassCastException invalid) {
            // A damaged label must not make an imported recording look native.
            return fileName.startsWith("session_imported_") ? fileName : null;
        }
    }

    private static SessionData parse(Context context, File file, boolean metaOnly) {
        if (file == null || !file.exists()) return null;

        SessionData data = new SessionData();
        data.fileName = file.getName();
        data.fileModifiedMs = file.lastModified();

        if (context != null) {
            SharedPreferences meta =
                    context.getSharedPreferences("session_meta", Context.MODE_PRIVATE);
            String original = originalName(meta, file.getName());
            if (original != null) {
                data.imported = true;
                data.originalName = original;
            }
        }

        try (InputStreamReader input = new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8)) {
            CsvRecordReader reader = new CsvRecordReader(input, metaOnly ? 2048 : 64 * 1024);
            String line;
            int metaLines = 0;
            int metaChars = 0;
            boolean inReadings = false;
            boolean skipHeader = false;
            boolean hasSecondsPerPercentColumn = true;
            int frameRefreshPeriodColumn = -1;
            int frameCaptureGapsColumn = -1;
            int timeMsColumn = -1;
            int powerValidColumn = -1;
            int socTempColumn = -1, socSourceColumn = -1;
            int accessModeColumn = -1;

            CsvRow row = metaOnly ? null : new CsvRow();
            StringPool appPool = metaOnly ? null : new StringPool();
            StringPool fpsSourcePool = metaOnly ? null : new StringPool();
            AccessModePool accessModePool = metaOnly ? null : new AccessModePool();

            while ((line = reader.nextLegacy()) != null) {

                // Everything before "PERFORMANCE READINGS" is session info.
                if (!inReadings) {
                    metaLines++;
                    metaChars += line.length() + 1;
                    if (line.startsWith(RECORDED_AT) && data.recordedAtMs < 0) {
                        String stamp = line.substring(RECORDED_AT.length());
                        if (STAMP.matcher(stamp).matches())
                            data.recordedAtMs = SessionFileManager.getOriginalSessionTimestamp(stamp);
                    } else if (line.startsWith("Device,")) {
                        data.deviceName = secondColumn(line);
                    } else if (line.startsWith("Android,")) {
                        data.androidVersion = secondColumn(line);
                    } else if (line.startsWith("Mode,")) {
                        data.mode = secondColumn(line);
                    } else if (line.startsWith("Meta ")) {
                        int comma = line.indexOf(',');
                        if (comma > 5) data.advancedMetadata.put(line.substring(5, comma), secondColumn(line));
                    } else if (line.equals("PERFORMANCE READINGS")) {
                        inReadings = true;
                        skipHeader = true;
                        data.foundReadingsMarker = true;
                        if (metaOnly) break;
                    }
                    if (metaOnly && (metaLines >= 64 || metaChars >= 16384)) break;
                    continue;
                }

                // The first line after the marker is the column header row.
                if (skipHeader) {
                    String normalizedHeader = line.toLowerCase(Locale.US);
                    data.legacyStutterCountColumn = normalizedHeader.contains("stutter count")
                            || normalizedHeader.contains("stuttercount");

                    row.parse(line);
                    for (int i = 0; i < row.size(); i++) {
                        String name = row.getString(i).trim();
                        if ("Frame Refresh Period (ms)".equals(name)) {
                            frameRefreshPeriodColumn = i;
                        } else if ("Frame Capture Gaps".equals(name)) {
                            frameCaptureGapsColumn = i;
                        } else if ("Power Valid".equalsIgnoreCase(name)) {
                            powerValidColumn = i;
                        } else if ("SoC Temperature (°C)".equalsIgnoreCase(name)) {
                            socTempColumn = i;
                        } else if ("SoC Temperature Source".equalsIgnoreCase(name)) {
                            socSourceColumn = i;
                        } else if ("Access Mode".equalsIgnoreCase(name)) {
                            accessModeColumn = i;
                        } else if ("Time (ms)".equalsIgnoreCase(name)) {
                            timeMsColumn = i;
                        } else {
                            data.registerCoreColumn(name, i);
                        }
                    }

                    // Older files have no millisecond column, so every later
                    // index shifts by one when it is present.
                    data.hasTimeMsColumn = timeMsColumn >= 0;
                    hasSecondsPerPercentColumn = headerIs(row, data.hasTimeMsColumn ? 8 : 7,
                            "Seconds per 1% drain");
                    skipHeader = false;
                    continue;
                }

                row.parse(line);
                data.addRow(row, hasSecondsPerPercentColumn,
                        frameRefreshPeriodColumn, frameCaptureGapsColumn, timeMsColumn,
                        powerValidColumn, socTempColumn, socSourceColumn, accessModeColumn,
                        appPool, fpsSourcePool, accessModePool);
            }

            return data;

        } catch (Exception e) {
            return null;
        } catch (OutOfMemoryError e) {
            // A very large session can exceed the app's heap. Treat it as
            // unreadable instead of crashing the loading thread.
            return null;
        }
    }

    private void addRow(CsvRow row, boolean hasSecondsPerPercentColumn,
                        int frameRefreshPeriodColumn, int frameCaptureGapsColumn,
                        int timeMsColumn, int powerValidColumn, int socTempColumn,
                        int socSourceColumn, int accessModeColumn,
                        StringPool appPool, StringPool fpsSourcePool,
                        AccessModePool accessModePool) {
        int colCount = row.size();
        if (colCount < 8) return;

        // Files without the drain column are one shorter from that point on;
        // files with the millisecond column are one longer from the start.
        int offset = hasSecondsPerPercentColumn ? 0 : -1;
        int timeOffset = timeMsColumn >= 0 ? 1 : 0;
        offset += timeOffset;

        // Prefer the millisecond value; MM:SS is whole seconds only and several
        // samples can share the same second.
        double timestamp = timeMsColumn >= 0
                ? row.number(timeMsColumn) / 1000.0
                : -1;
        preciseTime.addBoolean(timeMsColumn >= 0 && timestamp >= 0 && Double.isFinite(timestamp));
        if (timestamp < 0) {
            timestamp = parseSeconds(row, 0);
            if (!Double.isFinite(timestamp))
                timestamp = times.isEmpty() ? 0 : times.getDouble(times.size() - 1) + 1;
        }
        times.addDouble(timestamp);

        apps.add(appPool.intern(row, 1 + timeOffset));
        accessModes.add(accessModeColumn >= 0 && accessModeColumn < colCount
                ? accessModePool.intern(row, accessModeColumn) : "");
        sampleCaptureGap.addBoolean(frameCaptureGapsColumn >= 0 && row.number(frameCaptureGapsColumn) > 0);

        fps.addDouble(row.number(2 + timeOffset));
        fpsSource.add(colCount > 30 + offset ? fpsSourcePool.intern(row, 30 + offset) : "");
        current.addDouble(row.number(3 + timeOffset));
        voltage.addDouble(row.number(4 + timeOffset));
        power.addDouble(parsePower(row, 5 + timeOffset, powerValidColumn));
        battery.addDouble(row.number(6 + timeOffset));
        secondsPerPercent.addDouble(hasSecondsPerPercentColumn
                ? row.number(7 + timeOffset) : -1);
        temperature.addDouble(row.number(8 + offset));

        for (int i = 0; i < CpuTopology.LEGACY_CORES; i++) {
            cpuCols[i].addDouble(row.number(9 + offset + i));
        }
        for (int i = 0; i < CpuTopology.LEGACY_CORES; i++) {
            cpuFreqCols[i].addDouble(row.number(17 + offset + i));
        }
        // Cores beyond the legacy 8 (only present when the header names them).
        for (int core = CpuTopology.LEGACY_CORES; core < coreListCount; core++) {
            cpuCols[core].addDouble(row.number(extraCpuColumn[core]));
            cpuFreqCols[core].addDouble(row.number(extraCpuFreqColumn[core]));
        }

        gpuFreq.addDouble(row.number(25 + offset));
        gpuLoad.addDouble(row.number(26 + offset));
        averageFrameTime.addDouble(row.number(27 + offset));
        frameTimeStdDev.addDouble(row.number(28 + offset));
        stutterCount.addDouble(row.number(29 + offset));

        if (frameCaptureGapsColumn >= 0) {
            double gaps = row.number(frameCaptureGapsColumn);
            if (gaps > 0) {
                frameCaptureGapCount += (int) Math.min(Integer.MAX_VALUE - frameCaptureGapCount,
                        Math.round(gaps));
                if (!frameIntervalsMs.isEmpty()) {
                    frameCaptureGapIndices.add(frameIntervalsMs.size());
                }
            }
        }
        if (colCount > 31 + offset) {
            double refreshPeriod = frameRefreshPeriodColumn >= 0
                    ? row.number(frameRefreshPeriodColumn) : -1;
            addFrameIntervals(row, 31 + offset, refreshPeriod);
        }
        frameBatchEnds.addDouble(frameIntervalsMs.size());

        ramUsage.addDouble(row.number(32 + offset));
        cpuTemperature.addDouble(row.number(33 + offset));
        gpuTemperature.addDouble(row.number(34 + offset));

        double soc = row.number(socTempColumn);
        boolean hasSoc = soc > 0 && socSourceColumn >= 0 && socSourceColumn < colCount;
        socTemperature.addDouble(hasSoc && row.equalsTrimmed(socSourceColumn, "sensor") ? soc : -1);
        socHotspotEstimate.addDouble(hasSoc && row.equalsTrimmed(socSourceColumn, "estimated") ? soc : -1);

        thermalStatus.addDouble(row.number(35 + offset));
        coolingDeviceActive.addDouble(row.number(36 + offset));
    }

    private void addFrameIntervals(CsvRow row, int col, double refreshPeriodMs) {
        CharSequence src;
        int start, end;
        if (!row.isEscaped(col)) {
            src = row.line;
            start = row.start(col);
            end = row.end(col);
        } else {
            StringBuilder decoded = row.decodeIntoScratch(col);
            src = decoded;
            start = 0;
            end = decoded.length();
        }
        if (start >= end) return;

        int pos = start;
        while (pos <= end) {
            int sep = indexOfChar(src, ';', pos, end);
            int segEnd = sep < 0 ? end : sep;
            if (segEnd > pos) {
                double interval = parseFiniteDouble(src, pos, segEnd, -1);
                if (interval > 0) {
                    frameIntervalsMs.addDouble(interval);
                    frameIntervalRefreshPeriodsMs.addDouble(refreshPeriodMs);
                }
            }
            if (sep < 0) break;
            pos = sep + 1;
        }
    }

    private static String secondColumn(String line) {
        CsvRow row = new CsvRow();
        row.parse(line);
        return row.size() > 1 ? row.getString(1).trim() : "";
    }

    private static double parsePower(CsvRow row, int index, int validColumn) {
        if (index < 0 || index >= row.size()) return Double.NaN;
        double value = row.parseDoubleOr(index, Double.NaN);
        if (!Double.isFinite(value)) return Double.NaN;
        // Legacy files cannot distinguish a real -1 W from missing power.
        if (validColumn < 0 || validColumn >= row.size()) {
            return value == -1 ? Double.NaN : value;
        }
        return row.equalsTrimmed(validColumn, "1") ? value : Double.NaN;
    }

    // Shared by import validation, session cards and full analysis. Parse seconds,
    // MM:SS or HH:MM:SS directly from the CSV slice without splitting each row.
    private static double parseSeconds(CsvRow row, int col) {
        if (col < 0 || col >= row.size()) return Double.NaN;
        CharSequence src = row.line;
        int start = row.start(col), end = row.end(col);
        if (row.isEscaped(col)) {
            src = row.decodeIntoScratch(col);
            start = 0;
            end = src.length();
        }
        int parts = 0;
        double seconds = 0;
        for (int i = start; i <= end; i++) {
            if (i < end && src.charAt(i) != ':') continue;
            if (++parts > 3) return Double.NaN;
            double part = parseFiniteDouble(src, start, i, Double.NaN);
            if (!Double.isFinite(part) || part < 0) return Double.NaN;
            seconds = seconds * 60 + part;
            start = i + 1;
        }
        return seconds;
    }

    private static int indexOfChar(CharSequence s, char target, int start, int end) {
        if (s instanceof String) {
            int idx = ((String) s).indexOf(target, start);
            return (idx >= 0 && idx < end) ? idx : -1;
        }
        for (int i = start; i < end; i++) {
            if (s.charAt(i) == target) return i;
        }
        return -1;
    }

    private static boolean sliceEquals(CharSequence s, int start, int end, String target) {
        int len = end - start;
        if (len != target.length()) return false;
        for (int i = 0; i < len; i++) {
            if (s.charAt(start + i) != target.charAt(i)) return false;
        }
        return true;
    }

    /**
     * Zero-allocation finite decimal parser for the common <=15-digit CSV case;
     * falls back to Double.parseDouble for scientific notation or >15 digits.
     */
    private static double parseFiniteDouble(CharSequence s, int start, int end, double fallback) {
        while (start < end && s.charAt(start) <= ' ') start++;
        while (end > start && s.charAt(end - 1) <= ' ') end--;
        if (start >= end) return fallback;

        char first = s.charAt(start);
        if ((first < '0' || first > '9') && first != '-' && first != '+' && first != '.') {
            return fallback;
        }

        boolean negative = false;
        int i = start;
        if (first == '-') {
            negative = true;
            i++;
        } else if (first == '+') {
            i++;
        }
        if (i >= end) return fallback;

        long mantissa = 0;
        int sigDigits = 0;
        int fracDigits = 0;
        boolean seenDot = false;
        boolean seenDigit = false;
        boolean slow = false;

        for (; i < end; i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                seenDigit = true;
                int d = c - '0';
                if (sigDigits > 0 || d != 0) {
                    if (++sigDigits > 15) {
                        slow = true;
                        break;
                    }
                    mantissa = mantissa * 10 + d;
                }
                if (seenDot) {
                    if (++fracDigits > 15) {
                        slow = true;
                        break;
                    }
                }
            } else if (c == '.' && !seenDot) {
                seenDot = true;
            } else {
                slow = true;
                break;
            }
        }

        if (!slow) {
            if (!seenDigit) return fallback;
            double value = fracDigits == 0 ? (double) mantissa : mantissa / POW10[fracDigits];
            return negative ? -value : value;
        }

        try {
            double parsed = Double.parseDouble(s.subSequence(start, end).toString());
            return Double.isFinite(parsed) ? parsed : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Zero-allocation slice view over one CSV line. */
    private static final class CsvRow {
        String line = "";
        private int[] starts = new int[64];
        private int[] ends = new int[64];
        private boolean[] escaped = new boolean[64];
        private int count;
        private final StringBuilder scratch = new StringBuilder(128);

        int size() {
            return count;
        }

        int start(int col) {
            return starts[col];
        }

        int end(int col) {
            return ends[col];
        }

        boolean isEscaped(int col) {
            return escaped[col];
        }

        void parse(String line) {
            parsePrefix(line, Integer.MAX_VALUE);
        }

        void parsePrefix(String line, int maxColumns) {
            this.line = line;
            count = 0;
            int len = line.length();
            int i = 0;
            while (count < maxColumns) {
                if (count == starts.length) grow();
                if (i < len && line.charAt(i) == '"') {
                    int fieldStart = i;
                    int contentStart = i + 1;
                    int q = line.indexOf('"', contentStart);
                    if (q >= 0 && (q + 1 == len || line.charAt(q + 1) == ',')) {
                        starts[count] = contentStart;
                        ends[count] = q;
                        escaped[count] = false;
                        count++;
                        if (q + 1 == len) break;
                        i = q + 2;
                        continue;
                    }
                    boolean inQuotes = true;
                    i = contentStart;
                    while (i < len) {
                        char c = line.charAt(i);
                        if (c == '"') {
                            if (inQuotes && i + 1 < len && line.charAt(i + 1) == '"') {
                                i += 2;
                                continue;
                            }
                            inQuotes = !inQuotes;
                        } else if (c == ',' && !inQuotes) {
                            break;
                        }
                        i++;
                    }
                    starts[count] = fieldStart;
                    ends[count] = i;
                    escaped[count] = true;
                    count++;
                    if (i >= len) break;
                    i++;
                } else {
                    int fieldStart = i;
                    boolean hasQuote = false;
                    while (i < len) {
                        char c = line.charAt(i);
                        if (c == ',') break;
                        if (c == '"') {
                            hasQuote = true;
                            break;
                        }
                        i++;
                    }
                    if (!hasQuote) {
                        starts[count] = fieldStart;
                        ends[count] = i;
                        escaped[count] = false;
                        count++;
                        if (i >= len) break;
                        i++;
                    } else {
                        boolean inQuotes = false;
                        i = fieldStart;
                        while (i < len) {
                            char c = line.charAt(i);
                            if (c == '"') {
                                if (inQuotes && i + 1 < len && line.charAt(i + 1) == '"') {
                                    i += 2;
                                    continue;
                                }
                                inQuotes = !inQuotes;
                            } else if (c == ',' && !inQuotes) {
                                break;
                            }
                            i++;
                        }
                        starts[count] = fieldStart;
                        ends[count] = i;
                        escaped[count] = true;
                        count++;
                        if (i >= len) break;
                        i++;
                    }
                }
            }
        }

        double number(int col) {
            return parseDoubleOr(col, -1);
        }

        double parseDoubleOr(int col, double fallback) {
            if (col < 0 || col >= count) return fallback;
            if (!escaped[col]) {
                return parseFiniteDouble(line, starts[col], ends[col], fallback);
            }
            StringBuilder decoded = decodeIntoScratch(col);
            return parseFiniteDouble(decoded, 0, decoded.length(), fallback);
        }

        boolean equalsTrimmed(int col, String expected) {
            if (col < 0 || col >= count) return false;
            CharSequence src;
            int s, e;
            if (!escaped[col]) {
                src = line;
                s = starts[col];
                e = ends[col];
            } else {
                StringBuilder decoded = decodeIntoScratch(col);
                src = decoded;
                s = 0;
                e = decoded.length();
            }
            while (s < e && src.charAt(s) <= ' ') s++;
            while (e > s && src.charAt(e - 1) <= ' ') e--;
            return sliceEquals(src, s, e, expected);
        }

        String getString(int col) {
            if (col < 0 || col >= count) return "";
            if (!escaped[col]) {
                int s = starts[col], e = ends[col];
                return s >= e ? "" : line.substring(s, e);
            }
            return decodeIntoScratch(col).toString();
        }

        StringBuilder decodeIntoScratch(int col) {
            scratch.setLength(0);
            int s = starts[col], e = ends[col];
            boolean quoted = false;
            for (int i = s; i < e; i++) {
                char c = line.charAt(i);
                if (c == '"') {
                    if (quoted && i + 1 < e && line.charAt(i + 1) == '"') {
                        scratch.append('"');
                        i++;
                    } else {
                        quoted = !quoted;
                    }
                } else {
                    scratch.append(c);
                }
            }
            return scratch;
        }

        private void grow() {
            int newCap = starts.length * 2;
            starts = Arrays.copyOf(starts, newCap);
            ends = Arrays.copyOf(ends, newCap);
            escaped = Arrays.copyOf(escaped, newCap);
        }
    }

    /** Deduplicates repeated per-row strings (app package, FPS source) without per-row allocations. */
    private static final class StringPool {
        private String last = "";
        private final Map<String, String> cache = new HashMap<>(8);

        String intern(CsvRow row, int col) {
            if (col < 0 || col >= row.size()) return "";
            if (!row.isEscaped(col)) {
                int s = row.start(col), e = row.end(col);
                if (s >= e) return "";
                if (sliceEquals(row.line, s, e, last)) return last;
                String value = row.line.substring(s, e);
                String existing = cache.get(value);
                if (existing != null) {
                    last = existing;
                    return existing;
                }
                if (cache.size() < 64) cache.put(value, value);
                last = value;
                return value;
            }
            String value = row.getString(col);
            if (value.isEmpty()) return "";
            if (value.equals(last)) return last;
            String existing = cache.get(value);
            if (existing != null) {
                last = existing;
                return existing;
            }
            if (cache.size() < 64) cache.put(value, value);
            last = value;
            return value;
        }
    }

    /** Caches normalized Access Mode strings so identical consecutive rows allocate nothing. */
    private static final class AccessModePool {
        private String lastRaw = "";
        private String lastNorm = "";

        String intern(CsvRow row, int col) {
            CharSequence src;
            int s, e;
            if (!row.isEscaped(col)) {
                src = row.line;
                s = row.start(col);
                e = row.end(col);
            } else {
                StringBuilder decoded = row.decodeIntoScratch(col);
                src = decoded;
                s = 0;
                e = decoded.length();
            }
            while (s < e && src.charAt(s) <= ' ') s++;
            while (e > s && src.charAt(e - 1) <= ' ') e--;
            if (s >= e) return "";
            if (sliceEquals(src, s, e, lastRaw)) return lastNorm;
            String raw = src.subSequence(s, e).toString();
            String norm = SessionAccessModes.normalize(raw);
            lastRaw = raw;
            lastNorm = norm;
            return norm;
        }
    }

    private static final Pattern STAMP =
            Pattern.compile("(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})");

    private static Date dateFromName(String name) {
        if (name == null || name.isEmpty()) return null;

        Matcher m = STAMP.matcher(name);
        if (!m.find()) return null;

        try {
            return NAME_DATE_FORMAT.get().parse(m.group(1));
        } catch (Exception e) {
            return null;
        }
    }
}
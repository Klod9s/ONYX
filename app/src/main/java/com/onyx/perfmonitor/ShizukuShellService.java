package com.onyx.perfmonitor;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import android.os.RemoteException;

public class ShizukuShellService extends IOnyxUserService.Stub {
    private static final long CLIENT_STARTUP_TIMEOUT_MS = 20_000;
    private final HelperClientLifetime<android.os.IBinder> clientLifetime;
    private final java.util.concurrent.CountDownLatch clientRegistered;

    /** Shizuku constructs the service reflectively. Root uses the local constructor. */
    public ShizukuShellService() {
        this(true);
    }

    ShizukuShellService(boolean remoteClientRequired) {
        clientLifetime = remoteClientRequired ? new HelperClientLifetime<>() : null;
        clientRegistered = remoteClientRequired ? new java.util.concurrent.CountDownLatch(1) : null;
        if (remoteClientRequired) {
            Thread startup = new Thread(() -> {
                try {
                    if (!clientRegistered.await(CLIENT_STARTUP_TIMEOUT_MS,
                            java.util.concurrent.TimeUnit.MILLISECONDS)
                            && clientLifetime.expireUnregistered())
                        exitHelper("Shizuku client registration timeout");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    if (clientLifetime.expireUnregistered()) exitHelper("Shizuku registration interrupted");
                }
            }, "OnyxClientRegistration");
            startup.setDaemon(true);
            startup.start();
        }
    }

    @Override
    public int getProtocolVersion() {
        return ShizukuController.USER_SERVICE_VERSION;
    }

    @Override
    public boolean registerClient(android.os.IBinder token) throws RemoteException {
        if (clientLifetime == null || token == null) return false;
        try {
            boolean accepted = clientLifetime.register(token, owner ->
                    owner.linkToDeath(() -> {
                        if (clientLifetime.ownerDied(owner)) exitHelper("Shizuku owner died");
                    }, 0));
            if (accepted) clientRegistered.countDown();
            return accepted;
        } catch (Exception failure) {
            return false;
        }
    }

    private static void exitHelper(String reason) {
        javaFdCache.closeAll();
        android.util.Log.i("OnyxHelperLifecycle", reason + " pid=" + android.os.Process.myPid());
        System.exit(0);
    }

    @Override
    public void destroyForShizuku() {
        destroy();
    }

    // Keep Binder replies comfortably below the ~1 MB shared transaction buffer (~200 KB UTF-16).
    private static final int MAX_OUTPUT_CHARS = 100 * 1024;
    private static final int MAX_COMPONENT_OUTPUT_CHARS = 8 * 1024;
    private static final long COMMAND_TIMEOUT_SECONDS = 15;

    @Override
    public String readMetrics(String cachedGpuFreqPath, String cachedGpuLoadPath,
                              String cachedMaliPath, boolean searchMali, int maskBits)
            throws RemoteException {
        MetricMask mask = new MetricMask(maskBits);
        if (!mask.needsSysfsMetrics()) {
            return emptyLegacyReply();
        }

        String freqPath = safeSysfsPath(cachedGpuFreqPath);
        String loadPath = safeSysfsPath(cachedGpuLoadPath);

        boolean needGpuFreq = mask.needsGpuFrequency();
        boolean needGpuLoad = mask.needsGpuUsage();
        boolean needGpuDiscovery = (needGpuFreq || needGpuLoad) && searchMali;

        if (!needGpuDiscovery) {
            String fast = readMetricsJava(freqPath, loadPath, safeSysfsPath(cachedMaliPath), mask);
            if (fast != null) return fast;
        }
        return readMetricsShell(cachedGpuFreqPath, cachedGpuLoadPath,
                cachedMaliPath, searchMali, mask);
    }

    static String emptyLegacyReply() {
        return "__BATTERY_BLOCK__\n"
                + "__PROC_STAT__\n"
                + "__CPU_FREQ__\n"
                + "__GPU_FREQ_BLOCK__\n"
                + "__GPU_LOAD_BLOCK__\n"
                + "__THERMAL_BLOCK__\n"
                + "__COOLING_BLOCK__\n"
                + "__MALI_BLOCK__\n"
                + "__END__\n";
    }

    private static final class ThermalZoneEntry {
        final String kind;
        final String tempPath;

        ThermalZoneEntry(String kind, String tempPath) {
            this.kind = kind;
            this.tempPath = tempPath;
        }
    }

    private static final class CoolingDeviceEntry {
        final String type;
        final String curStatePath;
        final String maxState;

        CoolingDeviceEntry(String type, String curStatePath, String maxState) {
            this.type = type;
            this.curStatePath = curStatePath;
            this.maxState = maxState;
        }
    }

    private static volatile java.util.List<String> cachedBatterySupplies;
    private static volatile java.util.List<ThermalZoneEntry> cachedThermalZones;
    private static volatile java.util.List<CoolingDeviceEntry> cachedCoolingDevices;
    private static volatile long lastBatteryScanMs = 0;
    private static volatile long lastThermalScanMs = 0;
    private static volatile long lastCoolingScanMs = 0;
    private static final long EMPTY_SCAN_RETRY_MS = 30_000;

    private static final ThreadLocal<SensorTextReader> sensorReader =
            ThreadLocal.withInitial(SensorTextReader::new);
    private static final PersistentSysfsCache javaFdCache = new PersistentSysfsCache();

    private final ProfiledReadSpec.Cache profileSpecCache = new ProfiledReadSpec.Cache();
    private static final BatteryTemperature.Reader BATTERY_TEMPERATURE = new BatteryTemperature.Reader();
    private static final ProfiledMetricsReader.Files PROFILE_FILES = new ProfiledMetricsReader.Files() {
        @Override
        public String firstLine(String path) {
            return readFirstLine(path);
        }

        @Override
        public String whole(String path) {
            return readWhole(path);
        }

        @Override
        public String[] thermalZoneNames() {
            return new File(BatteryTemperature.THERMAL_ROOT).list((dir, name) -> name.startsWith("thermal_zone"));
        }

        @Override
        public String batteryTemperature() {
            return BATTERY_TEMPERATURE.read(this, android.os.SystemClock.elapsedRealtime());
        }

        @Override
        public String cpuBlock(ProfiledReadSpec.Spec spec, int coreCount) {
            return NativeMetricBatch.readCpu(spec, coreCount);
        }

        @Override
        public String tailBlock(ProfiledReadSpec.Spec spec, int coreCount) {
            return NativeMetricBatch.readTail(spec, coreCount);
        }
    };

    /**
     * Pure-Java persistent FileDescriptor cache using Os.open + Os.pread at offset 0.
     * Used whenever libonyx_native.so is unavailable; gracefully falls back to FileInputStream
     * on plain JVM unit tests or unseekable vendor sysfs/proc drivers.
     */
    private static final class PersistentSysfsCache {
        private static final int MAX_FDS = 64;
        private static final boolean OS_AVAILABLE = checkOs();
        private static final ThreadLocal<byte[]> READ_BUF = ThreadLocal.withInitial(() -> new byte[4096]);
        private final Object cacheLock = new Object();
        private final java.util.LinkedHashMap<String, CachedFd> fds =
                new java.util.LinkedHashMap<>(32, 0.75f, true);
        // Tracks all open FDs managed by this cache, including evicted entries awaiting their last reader.
        private int openCount = 0;
        private final java.util.Set<String> noPread =
                java.util.concurrent.ConcurrentHashMap.newKeySet();

        private static final class CachedFd {
            final FileDescriptor fd;
            int refCount;
            boolean evicted;

            CachedFd(FileDescriptor fd) {
                this.fd = fd;
            }
        }

        private static boolean checkOs() {
            try {
                int ignored = android.system.OsConstants.O_RDONLY;
                return ignored >= 0;
            } catch (Throwable ignored) {
                return false;
            }
        }

        private CachedFd acquire(String path) {
            synchronized (cacheLock) {
                CachedFd entry = fds.get(path);
                if (entry != null && !entry.evicted) {
                    entry.refCount++;
                    return entry;
                }
                return null;
            }
        }

        private void release(String path, CachedFd entry, boolean invalidate) {
            FileDescriptor toClose = null;
            synchronized (cacheLock) {
                if (invalidate) {
                    if (fds.get(path) == entry) {
                        fds.remove(path);
                    }
                    entry.evicted = true;
                }
                entry.refCount--;
                if (entry.evicted && entry.refCount == 0) {
                    openCount--;
                    toClose = entry.fd;
                }
            }
            closeQuiet(toClose);
        }

        void closeAll() {
            java.util.ArrayList<FileDescriptor> toClose = new java.util.ArrayList<>();
            synchronized (cacheLock) {
                for (CachedFd entry : fds.values()) {
                    entry.evicted = true;
                    if (entry.refCount == 0) {
                        openCount--;
                        toClose.add(entry.fd);
                    }
                }
                fds.clear();
            }
            for (FileDescriptor fd : toClose) {
                closeQuiet(fd);
            }
        }

        String read(String path, boolean firstLine, boolean procStatCpuRows) {
            // O_CLOEXEC is exposed by Android's public Java API starting at 27.
            // On API 26 use the existing streaming FileInputStream fallback.
            if (android.os.Build.VERSION.SDK_INT < 27 || !OS_AVAILABLE || noPread.contains(path)) return null;
            byte[] buf = READ_BUF.get();
            for (int attempt = 0; attempt < 2; attempt++) {
                CachedFd entry = acquire(path);
                FileDescriptor uncachedFd = null;
                if (entry == null) {
                    FileDescriptor opened;
                    try {
                        opened = android.system.Os.open(path,
                                android.system.OsConstants.O_RDONLY | android.system.OsConstants.O_CLOEXEC, 0);
                    } catch (Throwable unavailable) {
                        return "";
                    }
                    java.util.ArrayList<FileDescriptor> toClose = null;
                    synchronized (cacheLock) {
                        CachedFd existing = fds.get(path);
                        if (existing != null && !existing.evicted) {
                            existing.refCount++;
                            entry = existing;
                            toClose = new java.util.ArrayList<>(1);
                            toClose.add(opened);
                        } else {
                            // Evict idle LRU entries first so openCount (active + evicted-in-flight) stays <= MAX_FDS.
                            if (openCount >= MAX_FDS && !fds.isEmpty()) {
                                java.util.Iterator<java.util.Map.Entry<String, CachedFd>> it = fds.entrySet().iterator();
                                while (openCount >= MAX_FDS && it.hasNext()) {
                                    CachedFd candidate = it.next().getValue();
                                    if (candidate.refCount == 0) {
                                        it.remove();
                                        candidate.evicted = true;
                                        openCount--;
                                        if (toClose == null) toClose = new java.util.ArrayList<>(2);
                                        toClose.add(candidate.fd);
                                    }
                                }
                            }
                            if (openCount < MAX_FDS) {
                                CachedFd fresh = new CachedFd(opened);
                                fresh.refCount = 1;
                                fds.put(path, fresh);
                                openCount++;
                                entry = fresh;
                            } else {
                                // All MAX_FDS descriptors are currently in-flight; read without caching.
                                uncachedFd = opened;
                            }
                        }
                    }
                    if (toClose != null) {
                        for (FileDescriptor fd : toClose) closeQuiet(fd);
                    }
                }

                FileDescriptor activeFd = entry != null ? entry.fd : uncachedFd;
                boolean invalidate = false;
                try {
                    return readFromFd(activeFd, buf, firstLine, procStatCpuRows);
                } catch (android.system.ErrnoException e) {
                    invalidate = true;
                    if (e.errno == android.system.OsConstants.ESPIPE
                            || e.errno == android.system.OsConstants.EINVAL) {
                        noPread.add(path);
                        return null;
                    }
                    if (attempt == 1) return "";
                } catch (Throwable ignored) {
                    invalidate = true;
                    return null;
                } finally {
                    if (entry != null) {
                        release(path, entry, invalidate);
                    } else {
                        closeQuiet(uncachedFd);
                    }
                }
            }
            return "";
        }

        private static String readFromFd(FileDescriptor fd, byte[] buf,
                                         boolean firstLine, boolean procStatCpuRows)
                throws android.system.ErrnoException, java.io.InterruptedIOException {
            int n = android.system.Os.pread(fd, buf, 0, buf.length, 0);
            if (n <= 0) return "";
            if (firstLine) {
                for (int i = 0; i < n; i++) {
                    if (buf[i] == '\n' || buf[i] == '\r') {
                        return new String(buf, 0, i, StandardCharsets.UTF_8).trim();
                    }
                }
                if (n < buf.length) {
                    return new String(buf, 0, n, StandardCharsets.UTF_8).trim();
                }
                // Unusually long single line: defer to streaming reader.
                return null;
            }
            if (procStatCpuRows) {
                int row = 0;
                while (row + 3 <= n) {
                    if (buf[row] != 'c' || buf[row + 1] != 'p' || buf[row + 2] != 'u') {
                        return new String(buf, 0, row, StandardCharsets.UTF_8);
                    }
                    int end = row + 3;
                    while (end < n && buf[end] != '\n') end++;
                    if (end == n) break;
                    row = end + 1;
                }
                if (n < buf.length) return new String(buf, 0, n, StandardCharsets.UTF_8);
                return null;
            }
            if (n < buf.length) {
                return new String(buf, 0, n, StandardCharsets.UTF_8);
            }
            // Multi-chunk whole file: read remaining chunks via pread.
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(buf.length * 2);
            out.write(buf, 0, n);
            long offset = n;
            while (offset < 64 * 1024) {
                int more = android.system.Os.pread(fd, buf, 0, buf.length, offset);
                if (more <= 0) break;
                out.write(buf, 0, more);
                offset += more;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }

        private static void closeQuiet(FileDescriptor fd) {
            if (fd == null) return;
            try { android.system.Os.close(fd); } catch (Throwable ignored) {}
        }
    }

    /** Reads exactly the nodes of a saved hardware path profile; never lists or searches. */
    @Override
    public String readMetricsProfiled(String spec) throws RemoteException {
        return ProfiledMetricsReader.read(profileSpecCache.get(spec), PROFILE_FILES, CpuTopology.coreCount());
    }

    /**
     * Hardware path scan: one bounded, read-only read. Only plain /sys paths and
     * /proc/stat are accepted. Reply is "STATUS:" followed by the text.
     */
    @Override
    public String probeRead(String path, int maxBytes) throws RemoteException {
        if (!ProbePaths.isSafe(path)) return "ERROR:";
        File file = new File(path);
        if (!file.exists()) return "MISSING:";
        if (file.isDirectory()) return "ERROR:";
        int limit = Math.max(1, Math.min(maxBytes, 16 * 1024));
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[limit];
            int length = 0;
            int read;
            while (length < limit && (read = in.read(buffer, length, limit - length)) > 0) {
                length += read;
            }
            if (length == 0) return "EMPTY:";
            return "OK:" + new String(buffer, 0, length, StandardCharsets.UTF_8);
        } catch (java.io.FileNotFoundException e) {
            String m = String.valueOf(e.getMessage());
            return (m.contains("EACCES") || m.contains("EPERM") || m.contains("Permission denied"))
                    ? "DENIED:" : "MISSING:";
        } catch (java.io.IOException e) {
            return "ERROR:";
        }
    }

    /** Hardware path scan: names inside a /sys directory, one per line. Read-only. */
    @Override
    public String probeList(String dir) throws RemoteException {
        if (!ProbePaths.isSafe(dir)) return "";
        String[] names = new File(dir).list();
        if (names == null) return "";
        java.util.Arrays.sort(names);
        StringBuilder sb = new StringBuilder();
        for (String name : names) {
            if (name.indexOf('\n') >= 0) continue;
            sb.append(name).append('\n');
            if (sb.length() > 64 * 1024) break;
        }
        return sb.toString();
    }

    private static String extraBatteryReading(String value, String[] paths, int kind,
                                              BatteryReadPolicy.CandidateReader battery) {
        for (String path : paths) {
            if (BatteryReadPolicy.complete(value, kind)) break;
            value = battery.select(value, path, kind);
        }
        return value;
    }

    private static String readFirstLine(String path) {
        String nativeVal = OnyxNative.tryReadSensor(path, true);
        if (nativeVal != null) return nativeVal;
        String cached = javaFdCache.read(path, true, false);
        if (cached != null) return cached;
        try (FileInputStream in = new FileInputStream(path)) {
            return sensorReader.get().read(in, true);
        } catch (Exception e) {
            return "";
        }
    }

    private static String readWhole(String path) {
        boolean isProcStat = "/proc/stat".equals(path);
        String nativeVal = OnyxNative.tryReadSensor(path, false);
        if (nativeVal != null) return nativeVal;
        String cached = javaFdCache.read(path, false, isProcStat);
        if (cached != null) return cached;
        try (FileInputStream in = new FileInputStream(path)) {
            return isProcStat ? sensorReader.get().readCpuRows(in)
                    : sensorReader.get().read(in, false);
        } catch (Exception e) {
            return "";
        }
    }

    /** A cpufreq reading is usable when it is a positive whole number. */
    private static boolean usableFreq(String v) {
        return ProfiledMetricsReader.positiveInteger(v);
    }

    private static String[] cpuPolicyPaths() {
        File[] files = new File("/sys/devices/system/cpu/cpufreq").listFiles();
        if (files == null) return new String[0];
        java.util.ArrayList<String> paths = new java.util.ArrayList<>();
        for (File p : files) {
            if (p.getName().startsWith("policy")) paths.add(p.getPath());
        }
        return paths.toArray(new String[0]);
    }

    private static java.util.List<String> batterySupplyPaths() {
        java.util.List<String> supplies = cachedBatterySupplies;
        long now = android.os.SystemClock.elapsedRealtime();
        if (supplies == null && (lastBatteryScanMs == 0 || now - lastBatteryScanMs >= EMPTY_SCAN_RETRY_MS)) {
            lastBatteryScanMs = now;
            File[] dirs = new File("/sys/class/power_supply").listFiles();
            if (dirs != null) {
                java.util.Arrays.sort(dirs);
                java.util.ArrayList<String> discovered = new java.util.ArrayList<>(2);
                for (File p : dirs) {
                    if ("Battery".equals(readFirstLine(p.getPath() + "/type"))) {
                        discovered.add(p.getPath());
                    }
                }
                if (!discovered.isEmpty()) {
                    cachedBatterySupplies = discovered;
                    supplies = discovered;
                }
            }
        }
        return supplies;
    }

    /** Same marker format as the shell script. Returns null if a requested GPU node can't be read. */
    private static String readMetricsJava(String freqPath, String loadPath,
                                          String maliPath, MetricMask mask) {
        String gpuFreq = (mask.needsGpuFrequency() && !freqPath.isEmpty())
                ? GpuFrequency.rawValue(GpuFrequency.structured(freqPath) ? readWhole(freqPath)
                : readFirstLine(freqPath), freqPath) : "";
        String gpuLoad = (mask.needsGpuUsage() && !loadPath.isEmpty())
                ? readFirstLine(loadPath) : "";

        StringBuilder sb = new StringBuilder(8192);

        // Battery: cached Battery-typed supplies first, then bms and alternate current nodes.
        if (mask.has(MetricMask.BATTERY_TEMP)) BatteryTemperature.append(sb, PROFILE_FILES.batteryTemperature());
        sb.append("__BATTERY_BLOCK__\n");
        if (mask.needsBatterySysfs()) {
            boolean needCur = mask.needsBatteryCurrent();
            boolean needVol = mask.needsBatteryVoltage();
            boolean needCap = mask.needsBatteryLevel();
            String cur = "-", vol = "-", cap = "-";
            BatteryReadPolicy.CandidateReader battery = new BatteryReadPolicy.CandidateReader(PROFILE_FILES);
            java.util.List<String> supplies = batterySupplyPaths();
            if (supplies != null) {
                for (int i = 0; i < supplies.size(); i++) {
                    String base = supplies.get(i);
                    if (needCur && !BatteryReadPolicy.complete(cur, 0))
                        cur = battery.select(cur, base + "/current_now", 0);
                    if (needVol && !BatteryReadPolicy.complete(vol, 1))
                        vol = battery.select(vol, base + "/voltage_now", 1);
                    if (needCap && !BatteryReadPolicy.complete(cap, 2))
                        cap = battery.select(cap, base + "/capacity", 2);
                    if ((!needCur || BatteryReadPolicy.complete(cur, 0))
                            && (!needVol || BatteryReadPolicy.complete(vol, 1))
                            && (!needCap || BatteryReadPolicy.complete(cap, 2))) break;
                }
            }
            if (needCur && !BatteryReadPolicy.complete(cur, 0))
                cur = battery.select(cur, "/sys/class/power_supply/bms/current_now", 0);
            if (needVol && !BatteryReadPolicy.complete(vol, 1))
                vol = battery.select(vol, "/sys/class/power_supply/bms/voltage_now", 1);
            if (needCap && !BatteryReadPolicy.complete(cap, 2))
                cap = battery.select(cap, "/sys/class/power_supply/bms/capacity", 2);
            if ((needCur && !BatteryReadPolicy.complete(cur, 0))
                    || (needVol && !BatteryReadPolicy.complete(vol, 1))
                    || (needCap && !BatteryReadPolicy.complete(cap, 2))) {
                if (needCur) cur = extraBatteryReading(cur, BatteryReadPolicy.EXTRA_CURRENT, 0, battery);
                if (needVol) vol = extraBatteryReading(vol, BatteryReadPolicy.EXTRA_VOLTAGE, 1, battery);
                if (needCap) cap = extraBatteryReading(cap, BatteryReadPolicy.EXTRA_CAPACITY, 2, battery);
            }
            sb.append(cur).append(' ').append(vol).append(' ').append(cap).append('\n');
        }

        // Batch only the deterministic CPU reads. The covering-policy fallback
        // remains lazy and legacy GPU/battery/thermal discovery stays unchanged.
        if (!LegacyCpuBatch.append(sb, mask.needsCpuUsage(), mask.needsCpuFrequency(),
                CpuTopology.coreCount(), () -> new CpuPolicyRead(
                        ShizukuShellService::cpuPolicyPaths, ShizukuShellService::readFirstLine))) {
            // CPU usage counters
            sb.append("__PROC_STAT__\n");
            if (mask.needsCpuUsage()) {
                String stat = readWhole("/proc/stat");
                sb.append(stat);
                if (!stat.endsWith("\n")) sb.append('\n');
            }

            // CPU frequencies: scaling, then cpuinfo, then the covering policy.
            sb.append("__CPU_FREQ__\n");
            if (mask.needsCpuFrequency()) {
                CpuPolicyRead fallback = null;
                for (int i = 0, cores = CpuTopology.coreCount(); i < cores; i++) {
                    String v = readFirstLine(LegacyCpuFrequencyPaths.scaling(i));
                    if (!usableFreq(v)) v = readFirstLine(LegacyCpuFrequencyPaths.cpuinfo(i));
                    if (!usableFreq(v)) {
                        if (fallback == null) fallback = new CpuPolicyRead(
                                ShizukuShellService::cpuPolicyPaths, ShizukuShellService::readFirstLine);
                        v = fallback.frequency(i);
                    }
                    sb.append(usableFreq(v) ? v : "-1").append('\n');
                }
            }
        }

        // GPU
        sb.append("__GPU_FREQ_BLOCK__\n");
        if (mask.needsGpuFrequency() && !gpuFreq.isEmpty()) {
            sb.append(gpuFreq).append('\n').append(freqPath).append('\n');
        }
        sb.append("__GPU_LOAD_BLOCK__\n");
        if (mask.needsGpuUsage() && !gpuLoad.isEmpty()) {
            sb.append(gpuLoad).append(' ').append(loadPath).append('\n');
        }

        // Thermal zones: discover once per process, then read only /temp.
        sb.append("__THERMAL_BLOCK__\n");
        if (mask.needsThermalSysfs()) {
            java.util.List<ThermalZoneEntry> zones = cachedThermalZones;
            long now = android.os.SystemClock.elapsedRealtime();
            if (zones == null && (lastThermalScanMs == 0 || now - lastThermalScanMs >= EMPTY_SCAN_RETRY_MS)) {
                lastThermalScanMs = now;
                File[] files = new File("/sys/class/thermal")
                        .listFiles((d, n) -> n.startsWith("thermal_zone"));
                if (files != null) {
                    java.util.ArrayList<ThermalZoneEntry> discovered = new java.util.ArrayList<>();
                    for (File z : files) {
                        String type = readFirstLine(z.getPath() + "/type");
                        String kind = SensorCandidateRegistry.classifyZone(type);
                        if (!kind.isEmpty()) {
                            discovered.add(new ThermalZoneEntry(kind, z.getPath() + "/temp"));
                        }
                    }
                    if (!discovered.isEmpty()) {
                        cachedThermalZones = discovered;
                        zones = discovered;
                    }
                }
            }
            if (zones != null) {
                for (ThermalZoneEntry z : zones) {
                    if ("CPU".equals(z.kind) && !mask.needsCpuTemp()) continue;
                    if ("GPU".equals(z.kind) && !mask.needsGpuTemp()) continue;
                    if ("SOC".equals(z.kind) && !mask.has(MetricMask.SOC_TEMP)) continue;
                    String temp = readFirstLine(z.tempPath);
                    if (temp.isEmpty()) continue;
                    sb.append(z.kind).append(' ').append(temp).append(' ')
                            .append(z.tempPath).append('\n');
                }
            }
        }

        // Cooling devices: discover type and max_state once, then read only cur_state.
        sb.append("__COOLING_BLOCK__\n");
        if (mask.needsCoolingSysfs()) {
            java.util.List<CoolingDeviceEntry> cools = cachedCoolingDevices;
            long now = android.os.SystemClock.elapsedRealtime();
            if (cools == null && (lastCoolingScanMs == 0 || now - lastCoolingScanMs >= EMPTY_SCAN_RETRY_MS)) {
                lastCoolingScanMs = now;
                File[] files = new File("/sys/class/thermal")
                        .listFiles((d, n) -> n.startsWith("cooling_device"));
                if (files != null) {
                    java.util.ArrayList<CoolingDeviceEntry> discovered = new java.util.ArrayList<>();
                    for (File c : files) {
                        String type = readFirstLine(c.getPath() + "/type");
                        if (!(type.contains("cpu") || type.contains("gpu")
                                || type.contains("devfreq"))) continue;
                        String m = readFirstLine(c.getPath() + "/max_state");
                        discovered.add(new CoolingDeviceEntry(
                                type, c.getPath() + "/cur_state", m));
                    }
                    if (!discovered.isEmpty()) {
                        cachedCoolingDevices = discovered;
                        cools = discovered;
                    }
                }
            }
            if (cools != null) {
                for (CoolingDeviceEntry c : cools) {
                    String s = readFirstLine(c.curStatePath);
                    sb.append(c.type).append(' ').append(s).append(' ')
                            .append(c.maxState).append('\n');
                }
            }
        }

        sb.append("__MALI_BLOCK__\n");
        if (mask.needsGpuSysfs()) {
            sb.append(maliPath.isEmpty() ? "none" : maliPath).append('\n');
        }
        sb.append("__END__\n");
        return sb.toString();
    }

    private String readMetricsShell(String cachedGpuFreqPath, String cachedGpuLoadPath,
                                    String cachedMaliPath, boolean searchMali, MetricMask mask) {
        // Even when GPU discovery needs a shell, temperature uses the same
        // process-local reader/cache. Do not scan zones again in that shell.
        boolean batteryTemp = mask.has(MetricMask.BATTERY_TEMP);
        MetricMask shellMask = batteryTemp ? new MetricMask(mask.bits & ~MetricMask.BATTERY_TEMP) : mask;
        String script = buildMetricsShellScript(
                cachedGpuFreqPath, cachedGpuLoadPath, cachedMaliPath, searchMali, shellMask);
        String reply = run(new String[]{"sh", "-c", script}, 10, MAX_OUTPUT_CHARS);
        if (!batteryTemp || reply == null) return reply;
        StringBuilder temperature = new StringBuilder(96);
        BatteryTemperature.append(temperature, PROFILE_FILES.batteryTemperature());
        return temperature.append(reply).toString();
    }

    static String buildMetricsShellScript(String cachedGpuFreqPath, String cachedGpuLoadPath,
                                          String cachedMaliPath, boolean searchMali,
                                          MetricMask mask) {
        if (mask == null) mask = MetricMask.ALL;
        StringBuilder script = new StringBuilder(4096);

        if (mask.has(MetricMask.BATTERY_TEMP)) BatteryTemperature.appendShell(script);
        script.append("echo __BATTERY_BLOCK__; ");
        if (mask.needsBatterySysfs()) {
            boolean needCur = mask.needsBatteryCurrent();
            boolean needVol = mask.needsBatteryVoltage();
            boolean needCap = mask.needsBatteryLevel();
            BatteryReadPolicy.appendLegacyShell(script, needCur, needVol, needCap, false);
            script.append("echo \"$CURRENT $VOLTAGE $CAPACITY\"; ");
        }

        script.append("echo __PROC_STAT__; ");
        if (mask.needsCpuUsage()) {
            script.append("cat /proc/stat; ");
        }

        script.append("echo __CPU_FREQ__; ");
        if (mask.needsCpuFrequency()) {
            script.append("for i in ").append(CpuTopology.coreIndexList()).append("; do ")
                    .append("F=/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq; V=; ")
                    .append("[ -r \"$F\" ] && V=$(cat \"$F\" 2>/dev/null); ")
                    .append("case \"$V\" in \"\"|*[!0-9]*) V=;; esac; ")
                    .append("if [ -z \"$V\" ] || [ \"$V\" -le 0 ] 2>/dev/null; then ")
                    .append(" F=/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_cur_freq; V=; ")
                    .append(" [ -r \"$F\" ] && V=$(cat \"$F\" 2>/dev/null); ")
                    .append(" case \"$V\" in \"\"|*[!0-9]*) V=;; esac; ")
                    .append("fi; ")
                    .append("if [ -z \"$V\" ] || [ \"$V\" -le 0 ] 2>/dev/null; then ")
                    .append(" for P in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"$P\" ] || continue; ")
                    .append(" RC=; IFS= read -r RC < \"$P/related_cpus\" 2>/dev/null; ")
                    .append(" case \" $RC \" in *\" $i \"*) ;; *) continue;; esac; ")
                    .append(" for N in scaling_cur_freq cpuinfo_cur_freq; do V=; ")
                    .append(" [ -r \"$P/$N\" ] && V=$(cat \"$P/$N\" 2>/dev/null); ")
                    .append(" case \"$V\" in \"\"|*[!0-9]*) V=;; esac; ")
                    .append(" if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then break; fi; done; ")
                    .append(" if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then break; fi; done; ")
                    .append("fi; ")
                    .append("if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then echo \"$V\"; else echo -1; fi; ")
                    .append("done; ");
        }

        if (mask.needsGpuSysfs()) {
            script.append("CACHED_MALI='").append(safeSysfsPath(cachedMaliPath)).append("'; ")
                    .append("MALI_PATH=\"$CACHED_MALI\"; MALI_RETRY=0; ")
                    .append("if [ -n \"$MALI_PATH\" ] && [ ! -d \"$MALI_PATH\" ]; then ")
                    .append(" MALI_PATH=''; MALI_RETRY=1; fi; ")
                    .append("if [ -z \"$MALI_PATH\" ] && { ")
                    .append(searchMali ? "[ 1 = 1 ]" : "[ 1 = 0 ]")
                    .append(" || [ \"$MALI_RETRY\" = 1 ]; }; then ")
                    .append(" if [ -d /sys/class/misc/mali0/device ]; then ")
                    .append(" MALI_PATH='/sys/class/misc/mali0/device'; ")
                    .append(" else ")
                    .append(" MALI_PATH=$(find /sys/devices/platform -maxdepth 8 -name '*.mali' -type d 2>/dev/null | head -n 1); ")
                    .append(" fi; fi; ");
        }

        if (mask.needsGpuFrequency()) {
            script.append("rd() { R=; [ -r \"$1\" ] && { IFS= read -r R < \"$1\"; } 2>/dev/null; return 0; }; ").append(GpuFrequency.shellReader()).append("CACHED_FREQ='").append(safeSysfsPath(cachedGpuFreqPath)).append("'; ")
                    .append("GPU_FREQ=-1; FOUND_FREQ='none'; ")
                    .append("if [ -r /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq ]; then ")
                    .append(" GPU_FREQ=$(cat /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq); FOUND_FREQ='/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq'; ")
                    .append("elif [ -r /sys/class/kgsl/kgsl-3d0/gpuclk ]; then ")
                    .append(" GPU_FREQ=$(cat /sys/class/kgsl/kgsl-3d0/gpuclk); FOUND_FREQ='/sys/class/kgsl/kgsl-3d0/gpuclk'; ")
                    .append("elif [ -r /sys/class/kgsl/kgsl-3d0/clock_mhz ]; then ")
                    .append(" GPU_FREQ=$(cat /sys/class/kgsl/kgsl-3d0/clock_mhz); FOUND_FREQ='/sys/class/kgsl/kgsl-3d0/clock_mhz'; ")
                    .append("elif [ -n \"$CACHED_FREQ\" ] && [ -r \"$CACHED_FREQ\" ]; then ")
                    .append(" gf_read \"$CACHED_FREQ\"; GPU_FREQ=$R; FOUND_FREQ=\"$CACHED_FREQ\"; [ -n \"$R\" ] || FOUND_FREQ=none; ")
                    .append("elif [ -n \"$MALI_PATH\" ]; then ")
                    .append(" for F in \"$MALI_PATH\"/devfreq/cur_freq \"$MALI_PATH\"/devfreq/*/cur_freq; do ")
                    .append(" if [ -r \"$F\" ]; then GPU_FREQ=$(cat \"$F\"); FOUND_FREQ=\"$F\"; break; fi; done; ")
                    .append(" if [ \"$FOUND_FREQ\" = 'none' ] && [ -r \"$MALI_PATH/device/clock\" ]; then ")
                    .append(" GPU_FREQ=$(cat \"$MALI_PATH/device/clock\"); FOUND_FREQ=\"$MALI_PATH/device/clock\"; ")
                    .append(" elif [ \"$FOUND_FREQ\" = 'none' ] && [ -r \"$MALI_PATH/clock\" ]; then ")
                    .append(" GPU_FREQ=$(cat \"$MALI_PATH/clock\"); FOUND_FREQ=\"$MALI_PATH/clock\"; fi; ")
                    .append("fi; ")
                    .append("if [ \"$FOUND_FREQ\" = 'none' ]; then ")
                    .append(" for D in /sys/class/devfreq/*; do ")
                    .append(" [ -d \"$D\" ] || continue; N=${D##*/}; ")
                    .append(" if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; ")
                    .append(" N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); ")
                    .append(" case \"$N\" in ").append(GpuDevfreqMatcher.shellCasePatterns())
                    .append(") ;; *) continue;; esac; ")
                    .append(" if [ -r \"$D/cur_freq\" ]; then ")
                    .append(" GPU_FREQ=$(cat \"$D/cur_freq\"); FOUND_FREQ=\"$D/cur_freq\"; break; fi; done; ")
                    .append("fi; ")
                    .append("if [ \"$FOUND_FREQ\" = 'none' ] && ")
                    .append(searchMali ? "[ 1 = 1 ]" : "[ 1 = 0 ]")
                    .append("; then ")
                    .append(" for F in $(find /sys/devices -maxdepth 8 -type f \\( -path '*/devfreq/cur_freq' -o -path '*/devfreq/*/cur_freq' \\) -print 2>/dev/null); do ")
                    .append(" [ -r \"$F\" ] || continue; D=${F%/cur_freq}; N=${D##*/}; ")
                    .append(" if [ \"$N\" = 'devfreq' ]; then P=${D%/devfreq}; N=${P##*/}; fi; ")
                    .append(" if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; ")
                    .append(" N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); ")
                    .append(" case \"$N\" in *busmon*) continue;; esac; ")
                    .append(" case \"$N\" in ").append(GpuDevfreqMatcher.shellCasePatterns())
                    .append(") ;; *) continue;; esac; ")
                    .append(" GPU_FREQ=$(cat \"$F\" 2>/dev/null); FOUND_FREQ=\"$F\"; break; done; ")
                    .append("fi; ")
                    .append("if [ \"$FOUND_FREQ\" = 'none' ]; then ")
                    .append(" for F in ").append(GpuFrequency.fallbackPaths()).append("; do ")
                    .append(" if [ -r \"$F\" ]; then gf_read \"$F\"; [ -n \"$R\" ] && { GPU_FREQ=$R; FOUND_FREQ=\"$F\"; break; }; fi; done; ")
                    .append("fi; ")
                    .append("echo __GPU_FREQ_BLOCK__; echo \"$GPU_FREQ\"; echo \"$FOUND_FREQ\"; ");
        } else {
            script.append("echo __GPU_FREQ_BLOCK__; ");
        }

        if (mask.needsGpuUsage()) {
            script.append("CACHED_LOAD='").append(safeSysfsPath(cachedGpuLoadPath)).append("'; ")
                    .append("GPU_LOAD_CANDIDATES=''; GPU_LOAD_ADDED=0; ")
                    .append("add_gpu_load_candidate() { ")
                    .append(" F=\"$1\"; [ -r \"$F\" ] || return; ")
                    .append(" V=$(cat \"$F\" 2>/dev/null) || return; [ -n \"$V\" ] || return; ")
                    .append(" if [ -n \"$GPU_LOAD_CANDIDATES\" ]; then ")
                    .append(" GPU_LOAD_CANDIDATES=\"${GPU_LOAD_CANDIDATES}\n\"; fi; ")
                    .append(" GPU_LOAD_CANDIDATES=\"${GPU_LOAD_CANDIDATES}${V} ${F}\"; ")
                    .append(" GPU_LOAD_ADDED=1; }; ")
                    .append("add_gpu_load_candidate /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage; ")
                    .append("add_gpu_load_candidate /sys/class/kgsl/kgsl-3d0/gpubusy; ")
                    .append("if [ \"$GPU_LOAD_ADDED\" != 1 ]; then ")
                    .append(" for F in /sys/devices/platform/soc/*/kgsl/kgsl-3d0/gpubusy; do ")
                    .append(" add_gpu_load_candidate \"$F\"; done; fi; ")
                    .append("if [ -n \"$CACHED_LOAD\" ] && [ \"$CACHED_LOAD\" != \"/sys/class/kgsl/kgsl-3d0/gpubusy\" ]; then ")
                    .append(" add_gpu_load_candidate \"$CACHED_LOAD\"; fi; ")
                    .append("if [ -n \"$MALI_PATH\" ]; then ")
                    .append(" for F in \"$MALI_PATH\"/devfreq/load \"$MALI_PATH\"/devfreq/*/load ")
                    .append(" \"$MALI_PATH\"/devfreq/utilisation \"$MALI_PATH\"/devfreq/*/utilisation ")
                    .append(" \"$MALI_PATH\"/devfreq/utilization \"$MALI_PATH\"/devfreq/*/utilization ")
                    .append(" \"$MALI_PATH\"/device/utilisation \"$MALI_PATH\"/device/utilization; do ")
                    .append(" add_gpu_load_candidate \"$F\"; done; fi; ")
                    .append("for D in /sys/class/devfreq/*; do ")
                    .append(" [ -d \"$D\" ] || continue; N=${D##*/}; ")
                    .append(" if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; ")
                    .append(" N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); ")
                    .append(" case \"$N\" in *busmon*) continue;; esac; ")
                    .append(" case \"$N\" in ").append(GpuDevfreqMatcher.shellCasePatterns())
                    .append(") ;; *) continue;; esac; ")
                    .append(" for F in \"$D/load\" \"$D/utilisation\" \"$D/utilization\"; do ")
                    .append(" add_gpu_load_candidate \"$F\"; done; done; ")
                    .append(searchMali ? "if [ 1 = 1 ]; then " : "if [ 1 = 0 ]; then ")
                    .append("for F in $(find /sys/devices -maxdepth 8 -type f \\( ")
                    .append(" -path '*/devfreq/load' -o -path '*/devfreq/utilisation' -o -path '*/devfreq/utilization' ")
                    .append(" -o -path '*/devfreq/*/load' -o -path '*/devfreq/*/utilisation' -o -path '*/devfreq/*/utilization' ")
                    .append(" \\) -print 2>/dev/null); do ")
                    .append(" [ -r \"$F\" ] || continue; D=${F%/*}; N=${D##*/}; ")
                    .append(" if [ \"$N\" = 'devfreq' ]; then P=${D%/devfreq}; N=${P##*/}; fi; ")
                    .append(" if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; ")
                    .append(" N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); ")
                    .append(" case \"$N\" in *busmon*) continue;; esac; ")
                    .append(" case \"$N\" in ").append(GpuDevfreqMatcher.shellCasePatterns())
                    .append(") ;; *) continue;; esac; ")
                    .append(" add_gpu_load_candidate \"$F\"; done; fi; ")
                    .append("add_gpu_load_candidate /sys/kernel/gpu/gpu_busy; ")
                    .append("add_gpu_load_candidate /sys/kernel/ged/hal/gpu_utilization; ")
                    .append("echo __GPU_LOAD_BLOCK__; printf '%s\\n' \"$GPU_LOAD_CANDIDATES\"; ");
        } else {
            script.append("echo __GPU_LOAD_BLOCK__; ");
        }

        script.append("echo __THERMAL_BLOCK__; ");
        if (mask.needsThermalSysfs()) {
            script.append("for Z in /sys/class/thermal/thermal_zone*; do ")
                    .append("T=; IFS= read -r T < \"$Z/type\" 2>/dev/null; ")
                    .append("case \"$(printf '%s' \"$T\" | tr '[:upper:]' '[:lower:]')\" in ");
            script.append(" ").append(SensorCandidateRegistry.nonDieShellCasePatterns()).append(") continue;; ");
            if (mask.has(MetricMask.SOC_TEMP))
                script.append(" ").append(SensorCandidateRegistry.socShellCasePatterns()).append(") K=SOC;; ");
            else script.append(" ").append(SensorCandidateRegistry.socShellCasePatterns()).append(") continue;; ");
            if (mask.needsCpuTemp() && mask.needsGpuTemp()) {
                script.append(" *cpu*) K=CPU;; *gpu*) K=GPU;; ")
                        .append(" *kryo*|*cortex*|*big*|*little*|*cluster*) K=CPU;; ")
                        .append(" ").append(GpuDevfreqMatcher.shellCasePatterns()).append(") K=GPU;; *) continue;; ");
            } else if (mask.needsCpuTemp()) {
                script.append(" *cpu*) K=CPU;; *gpu*) continue;; ")
                        .append(" *kryo*|*cortex*|*big*|*little*|*cluster*) K=CPU;; *) continue;; ");
            } else {
                script.append(" *cpu*) continue;; *gpu*) K=GPU;; ")
                        .append(" *kryo*|*cortex*|*big*|*little*|*cluster*) continue;; ")
                        .append(" ").append(GpuDevfreqMatcher.shellCasePatterns()).append(") K=GPU;; *) continue;; ");
            }
            script.append("esac; ")
                    .append(" V=; IFS= read -r V < \"$Z/temp\" 2>/dev/null; ")
                    .append(" echo \"$K $V $Z/temp\"; ")
                    .append("done; ");
        }

        script.append("echo __COOLING_BLOCK__; ");
        if (mask.needsCoolingSysfs()) {
            script.append("for C in /sys/class/thermal/cooling_device*; do ")
                    .append(" [ -d \"$C\" ] || continue; ")
                    .append(" T=; IFS= read -r T < \"$C/type\" 2>/dev/null; ")
                    .append(" case \"$T\" in *cpu*|*gpu*|*cpufreq*|*devfreq*) ;; *) continue;; esac; ")
                    .append(" S=; M=; IFS= read -r S < \"$C/cur_state\" 2>/dev/null; ")
                    .append(" IFS= read -r M < \"$C/max_state\" 2>/dev/null; ")
                    .append(" echo \"$T $S $M\"; done; ");
        }

        script.append("echo __MALI_BLOCK__; ");
        if (mask.needsGpuSysfs()) {
            script.append("[ -n \"$MALI_PATH\" ] && echo \"$MALI_PATH\" || echo none; ");
        }
        script.append("echo __END__;");
        return script.toString();
    }

    private final ForegroundBinderDump windowForeground = new ForegroundBinderDump(true);
    private final ForegroundBinderDump activityForeground = new ForegroundBinderDump(false);
    private final StructuredForegroundQuery structuredForeground = new StructuredForegroundQuery();

    @Override
    public String watchDisplayTasks(int displayId, IOnyxTaskChangeCallback owner, boolean renewOnly) {
        return structuredForeground.watchDisplay(displayId, owner, renewOnly);
    }

    @Override
    public String getForegroundPackageForDisplay(int displayId, IOnyxTaskChangeCallback owner,
                                                 boolean useEvents, boolean notifyChanges, boolean forceFresh, boolean fallback) {
        if (!fallback)
            return structuredForeground.readDisplayPackage(displayId, owner, useEvents, notifyChanges, forceFresh);
        String direct = windowForeground.readPackage(displayId);
        if (ForegroundLookupPolicy.realApp(direct)) return direct;
        // OEMs sometimes reject Binder dumpAsync or exceed its bounded pipe
        // budget. Keep display headers in a bounded shell fallback.
        String shell = ForegroundDumpParser.parseDisplay(
                run(new String[]{"sh", "-c", ForegroundDumpParser.DISPLAY_DUMP_COMMAND}, 2, 16 * 1024),
                displayId);
        return ForegroundLookupPolicy.realApp(shell) ? shell
                : ExperimentalLatencyTransport.ERROR_PREFIX + "display fallback: "
                + (direct == null || direct.isEmpty() ? "empty Binder dump" : direct) + "; shell empty";
    }

    boolean wadbListenerActive() { return structuredForeground.wadbListenerActive(); }

    String getWadbForegroundPackageForDisplay(int displayId, IOnyxTaskChangeCallback callback,
                                             boolean notify, boolean fresh) {
        return structuredForeground.readWadbPackageForDisplay(displayId, callback, notify, fresh);
    }

    String getWadbForegroundPackage(IOnyxTaskChangeCallback callback, boolean notify, boolean fresh) {
        return structuredForeground.readWadbPackage(callback, notify, fresh);
    }

    @Override
    public String getForegroundPackageStructured() throws RemoteException {
        return structuredForeground.readPackage();
    }

    @Override
    public String getForegroundPackageEventDriven(boolean rootFocus) throws RemoteException {
        return structuredForeground.readPackage(true, rootFocus);
    }

    @Override
    public String getForegroundPackageEager(boolean rootFocus, IOnyxTaskChangeCallback callback)
            throws RemoteException {
        return structuredForeground.readPackage(true, rootFocus, callback);
    }

    @Override
    public String getForegroundPackageEventChecked(boolean rootFocus, IOnyxTaskChangeCallback callback,
                                                   boolean forceFresh) throws RemoteException {
        return structuredForeground.readPackage(true, rootFocus, callback, forceFresh);
    }

    @Override
    public void releaseForegroundEvents(long requestedAt) {
        structuredForeground.releaseEvents(requestedAt);
    }

    @Override
    public String getOwnedForegroundPackage(IOnyxTaskChangeCallback owner, boolean notifyChanges,
                                            boolean forceFresh) {
        return structuredForeground.readOwnedPackage(owner, notifyChanges, forceFresh);
    }

    @Override
    public void releaseOwnedForegroundEvents(IOnyxTaskChangeCallback owner, long requestedAt,
                                             boolean handoff) {
        structuredForeground.releaseOwnedEvents(owner, requestedAt, handoff);
    }

    @Override
    public String getForegroundPackageDirect(boolean rootFocus) throws RemoteException {
        return (rootFocus ? windowForeground : activityForeground).readPackage();
    }

    @Override
    public String getResumedActivityDump() throws RemoteException {
        String script = "dumpsys activity activities 2>/dev/null | " +
                "grep -E 'topResumedActivity|ResumedActivity|mFocusedApp'";
        String dump = run(new String[]{"sh", "-c", script}, 5, 16 * 1024);
        return extractComponentReferences(dump);
    }

    @Override
    public String getWindowDump() throws RemoteException {
        String filter = " 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp|mFocusedWindow'";
        String dump = run(new String[]{"sh", "-c", "dumpsys window displays" + filter}, 5, 16 * 1024);
        String components = extractComponentReferences(dump);
        if (!components.isEmpty()) return components;
        return extractComponentReferences(run(new String[]{"sh", "-c", "dumpsys window" + filter},
                5, 16 * 1024));
    }

    @Override
    public String getSurfaceFlingerDump() throws RemoteException {
        return run(new String[]{"dumpsys", "SurfaceFlinger"});
    }

    @Override
    public String getSurfaceFlingerLayers() throws RemoteException {
        // Filter to SurfaceView, VRI-, and window layers so the reply stays
        // well inside Binder's transaction limit while preserving MagicOS/UI fallbacks.
        return run(new String[]{"/system/bin/sh", "-c",
                        "dumpsys SurfaceFlinger --list 2>/dev/null | grep -iE 'SurfaceView|VRI-|/'"},
                COMMAND_TIMEOUT_SECONDS, MAX_OUTPUT_CHARS);
    }

    // Explicit fallback only: normal direct and legacy lists deliberately
    // omit generic child names. Preserve parent IDs in this separate read.
    @Override public String getGfxInfo(String packageName) {
        String command = GfxInfoFallback.command(packageName);
        return command == null ? "" : run(new String[]{"sh", "-c", command}, 2, GfxInfoFallback.MAX_CHARS);
    }

    @Override public String getRenderingHierarchy() {
        return run(new String[]{"dumpsys", "SurfaceFlinger", "--list"}, 2, 100 * 1024);
    }

    private ResolutionQuery resolutionQuery;

    @Override public synchronized String getSurfaceResolution(String request) {
        if (!ResolutionQuery.valid(request)) return SurfaceResolution.NA;
        if (resolutionQuery == null) {
            resolutionQuery = new ResolutionQuery(ResolutionQuery.worker("OnyxSurfaceBuffer"),
                    new ResolutionQuery.Reader() {
                private final SurfaceFlingerBinderDump snapshots = new SurfaceFlingerBinderDump();
                public int stack(int display) {
                    String id = getDisplayLayerStack(display);
                    return id.isEmpty() ? -1 : Integer.parseInt(id);
                }
                public String buffer(int stack, String pkg, int layer) {
                    return snapshots.resolution(stack, pkg, layer);
                }
            });
        }
        return resolutionQuery.request(request, android.os.SystemClock.elapsedRealtime());
    }

    private final SurfaceFlingerBinderDump binderDump = new SurfaceFlingerBinderDump();

    // Heavy composition dumps must not hold the regular latency transport's lock.
    private final SurfaceFlingerBinderDump displayDump = new SurfaceFlingerBinderDump();
    private final Object compositionLock = new Object();
    private long compositionDirectRetryAt = -1;

    @Override
    public String getDisplayComposition(int stack, boolean directEnabled) {
        if (stack < 0) return ExperimentalLatencyTransport.ERROR_PREFIX + "invalid stack";
        synchronized (compositionLock) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (directEnabled && now >= compositionDirectRetryAt) {
                String compact = displayDump.displayComposition(stack);
                // A successfully parsed but empty stack is not a transport error.
                if (!DisplayComposition.failed(compact)) return compact;
                compositionDirectRetryAt = android.os.SystemClock.elapsedRealtime() + 15_000;
            }
            return DisplayComposition.selectOrError(run(new String[]{"dumpsys", "SurfaceFlinger"},
                    2, 2 * 1024 * 1024), stack);
        }
    }

    @Override
    public String getFpsDiagnosticReport(int displayId) {
        return FpsDiagnostics.collect(displayId);
    }

    @Override
    public String getDisplayLayerStack(int displayId) {
        if (displayId < 0) return "";
        String raw = run(new String[]{"sh", "-c",
                "dumpsys display 2>/dev/null | grep 'DisplayInfo{'"},
                2, 128 * 1024);
        int stack = DisplayComposition.layerStack(raw, displayId);
        return stack < 0 ? "" : Integer.toString(stack);
    }

    @Override
    public String getSurfaceFlingerCounterDirect(String packageName) throws RemoteException {
        return binderDump.counter(packageName);
    }

    @Override
    public String getSurfaceFlingerLayersDirect() throws RemoteException {
        return binderDump.layers();
    }

    @Override
    public String getSurfaceFlingerLatencyDirect(String layerName) throws RemoteException {
        return binderDump.latency(layerName);
    }

    @Override
    public String getSurfaceFlingerLatency(String layerName) throws RemoteException {
        if (!isSafeLayerName(layerName)) return "";
        return run(new String[]{"dumpsys", "SurfaceFlinger", "--latency", layerName});
    }

    @Override
    public String getSurfaceFlingerLayerLatencySnapshot(
            String packageName, boolean blastOnly) throws RemoteException {
        if (packageName == null
                || !packageName.matches("[A-Za-z0-9_.]+")) {
            return "";
        }
        String script = FpsDetector.buildSurfaceFlingerLayerLatencyScript(
                packageName, blastOnly);
        return run(new String[]{"sh", "-c", script}, COMMAND_TIMEOUT_SECONDS,
                MAX_OUTPUT_CHARS);
    }

    @Override
    public String getSurfaceFlingerTimeStatsDump() throws RemoteException {
        return run(new String[]{"dumpsys", "SurfaceFlinger",
                "--timestats", "-maxlayers", "64", "-dump"});
    }

    @Override
    public String getSurfaceFlingerTimeStatsSnapshot() throws RemoteException {
        String script = "echo __ONYX_LAYERS__; " +
                "dumpsys SurfaceFlinger --list 2>/dev/null; " +
                "echo __ONYX_TIMESTATS__; " +
                "dumpsys SurfaceFlinger --timestats -maxlayers 64 -dump 2>/dev/null";
        return run(new String[]{"sh", "-c", script}, COMMAND_TIMEOUT_SECONDS,
                MAX_OUTPUT_CHARS);
    }

    private static boolean isSafeLayerName(String value) {
        return value != null && !value.isEmpty() && value.length() <= 512
                && !value.startsWith("-")
                && value.matches("[A-Za-z0-9_ .:/()\\[\\]{}#@+\\-=,]+");
    }

    private static String safeSysfsPath(String value) {
        if (value == null || value.isEmpty() || value.length() > 256
                || (!value.startsWith("/sys/") && !GpuFrequency.allowedProc(value))
                || value.contains("..")
                || !value.matches("[A-Za-z0-9_./,-]+")) {
            return "";
        }
        return value;
    }

    private static String run(String[] command) {
        return run(command, COMMAND_TIMEOUT_SECONDS, MAX_OUTPUT_CHARS);
    }

    private static final java.util.regex.Pattern COMPONENT_REF_PATTERN =
            java.util.regex.Pattern.compile("([A-Za-z0-9_]+(?:[.][A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+");

    private static String extractComponentReferences(String dump) {
        if (dump == null || dump.isEmpty()) return "";
        java.util.regex.Matcher matcher = COMPONENT_REF_PATTERN.matcher(dump);
        StringBuilder result = new StringBuilder();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        while (matcher.find() && result.length() < MAX_COMPONENT_OUTPUT_CHARS) {
            String component = matcher.group();
            if (seen.add(component)) {
                if (result.length() > 0) result.append('\n');
                result.append(component);
            }
        }
        return result.toString();
    }

    static String run(String[] command, long timeoutSeconds, int maxOutputChars) {
        return runInner(command, timeoutSeconds, maxOutputChars);
    }

    // Reuse pipe-draining workers during frequent FPS/foreground probes. Idle
    // workers retire; concurrent commands retain independent streams and deadlines.
    private static final java.util.concurrent.ThreadPoolExecutor OUTPUT_READERS =
            new java.util.concurrent.ThreadPoolExecutor(0, 4, 30, TimeUnit.SECONDS,
                    new java.util.concurrent.SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "OnyxShizukuOutput");
                thread.setDaemon(true);
                return thread;
            });
    private static final ThreadLocal<char[]> OUTPUT_SCRATCH =
            ThreadLocal.withInitial(() -> new char[4096]);

    private static String runInner(String[] command, long timeoutSeconds, int maxOutputChars) {
        Process process = null;
        java.util.concurrent.FutureTask<String> drain = null;

        // A cancelled multi-command WADB fallback must not start another child.
        if (Thread.currentThread().isInterrupted()) return "";
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            final Process activeProcess = process;
            drain = new java.util.concurrent.FutureTask<>(() -> {
                try (InputStream input = activeProcess.getInputStream();
                     InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                    return BoundedCommandOutput.read(reader, OUTPUT_SCRATCH.get(), maxOutputChars);
                }
            });
            try {
                OUTPUT_READERS.execute(drain);
            } catch (java.util.concurrent.RejectedExecutionException busy) {
                // Preserve the old independent-thread path during unusual bursts.
                Thread fallback = new Thread(drain, "OnyxShizukuOutputBurst");
                fallback.setDaemon(true);
                fallback.start();
            }

            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(500, TimeUnit.MILLISECONDS);
                return "";
            }
            // Never publish a partially drained reply. Future.get establishes
            // visibility without synchronization on each buffer read.
            return drain.get(1000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (process != null) process.destroyForcibly();
            return "";
        } catch (Exception ignored) {
            if (process != null) process.destroyForcibly();
            return "";
        } finally {
            if (drain != null && !drain.isDone()) drain.cancel(true);
            if (process != null) {
                try { process.getInputStream().close(); } catch (Exception ignored) {}
                try { process.getOutputStream().close(); } catch (Exception ignored) {}
                try { process.getErrorStream().close(); } catch (Exception ignored) {}
                process.destroy();
            }
        }
    }

    @Override
    public void destroy() {
        exitHelper("Shizuku destroy");
    }
}
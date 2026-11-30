package com.onyx.perfmonitor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;

import android.os.RemoteException;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

public class ShizukuShellService extends IOnyxUserService.Stub {
    // Keep Binder replies comfortably below the transaction-size limit.
    private static final int MAX_OUTPUT_CHARS = 256 * 1024;
    private static final int MAX_COMPONENT_OUTPUT_CHARS = 8 * 1024;
    private static final long COMMAND_TIMEOUT_SECONDS = 15;

    @Override
    public String readMetrics(String cachedGpuFreqPath, String cachedGpuLoadPath,
                              String cachedMaliPath, boolean searchMali)
            throws RemoteException {
        String freqPath = safeSysfsPath(cachedGpuFreqPath);
        String loadPath = safeSysfsPath(cachedGpuLoadPath);

        // Fast path only once GPU nodes are known; otherwise let the shell discover them.
        if (!searchMali && !freqPath.isEmpty() && !loadPath.isEmpty()) {
            String fast = readMetricsJava(freqPath, loadPath, safeSysfsPath(cachedMaliPath));
            if (fast != null) return fast;
        }
        return readMetricsShell(cachedGpuFreqPath, cachedGpuLoadPath,
                cachedMaliPath, searchMali);
    }

    /** Reads exactly the nodes of a saved hardware path profile; never lists or searches. */
    @Override
    public String readMetricsProfiled(String spec) throws RemoteException {
        return ProfiledMetricsReader.read(spec, new ProfiledMetricsReader.Files() {
            @Override
            public String firstLine(String path) {
                return readFirstLine(path);
            }

            @Override
            public String whole(String path) {
                return readWhole(path);
            }
        });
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

    private static String readFirstLine(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String s = r.readLine();
            return s == null ? "" : s.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static String readWhole(String path) {
        try (FileInputStream in = new FileInputStream(path);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** A cpufreq reading is usable when it is a positive whole number. */
    private static boolean usableFreq(String v) {
        return v != null && v.matches("[0-9]+") && !v.matches("0+");
    }

    /** Fallback for cores whose own cpufreq directory is missing: find the policy that covers them. */
    private static String policyFreq(int core) {
        File[] policies = new File("/sys/devices/system/cpu/cpufreq").listFiles();
        if (policies == null) return "";
        java.util.Arrays.sort(policies);
        for (File p : policies) {
            if (!p.getName().startsWith("policy")) continue;
            String related = readFirstLine(p.getPath() + "/related_cpus");
            boolean covers = false;
            for (String tok : related.trim().split("[\\s,]+")) {
                try {
                    if (Integer.parseInt(tok) == core) { covers = true; break; }
                } catch (NumberFormatException ignored) {
                }
            }
            if (!covers) continue;
            String v = readFirstLine(p.getPath() + "/scaling_cur_freq");
            if (usableFreq(v)) return v;
            v = readFirstLine(p.getPath() + "/cpuinfo_cur_freq");
            if (usableFreq(v)) return v;
        }
        return "";
    }

    /** Same marker format as the shell script. Returns null if the GPU nodes can't be read. */
    private static String readMetricsJava(String freqPath, String loadPath, String maliPath) {
        String gpuFreq = readFirstLine(freqPath);
        String gpuLoad = readFirstLine(loadPath);
        if (gpuFreq.isEmpty() || gpuLoad.isEmpty()) return null;

        StringBuilder sb = new StringBuilder(8192);

        // Battery: Battery-typed supply first, then bms and alternate current nodes.
        sb.append("__BATTERY_BLOCK__\n");
        String cur = "-", vol = "-", cap = "-";
        File[] supplies = new File("/sys/class/power_supply").listFiles();
        if (supplies != null) {
            java.util.Arrays.sort(supplies);
            for (File p : supplies) {
                if (!"Battery".equals(readFirstLine(p.getPath() + "/type"))) continue;
                String c = readFirstLine(p.getPath() + "/current_now");
                String v = readFirstLine(p.getPath() + "/voltage_now");
                String cp = readFirstLine(p.getPath() + "/capacity");
                if (!c.isEmpty()) cur = c;
                if (!v.isEmpty()) vol = v;
                if (!cp.isEmpty()) cap = cp;
                break;
            }
        }
        if ("-".equals(cur)) { String c = readFirstLine("/sys/class/power_supply/bms/current_now"); if (!c.isEmpty()) cur = c; }
        if ("-".equals(vol)) { String v = readFirstLine("/sys/class/power_supply/bms/voltage_now"); if (!v.isEmpty()) vol = v; }
        if ("-".equals(cap)) { String cp = readFirstLine("/sys/class/power_supply/bms/capacity"); if (!cp.isEmpty()) cap = cp; }
        if ("-".equals(cur)) { String c = readFirstLine("/sys/class/power_supply/battery/batt_current_ua_now"); if (!c.isEmpty()) cur = c; }
        if ("-".equals(cur)) { String c = readFirstLine("/sys/class/power_supply/battery/current_avg"); if (!c.isEmpty()) cur = c; }
        sb.append(cur).append(' ').append(vol).append(' ').append(cap).append('\n');

        // CPU usage counters
        sb.append("__PROC_STAT__\n");
        String stat = readWhole("/proc/stat");
        sb.append(stat);
        if (!stat.endsWith("\n")) sb.append('\n');

        // CPU frequencies: scaling, then cpuinfo, then the covering policy.
        sb.append("__CPU_FREQ__\n");
        for (int i = 0, cores = CpuTopology.coreCount(); i < cores; i++) {
            String base = "/sys/devices/system/cpu/cpu" + i + "/cpufreq/";
            String v = readFirstLine(base + "scaling_cur_freq");
            if (!usableFreq(v)) v = readFirstLine(base + "cpuinfo_cur_freq");
            if (!usableFreq(v)) v = policyFreq(i);
            sb.append(usableFreq(v) ? v : "-1").append('\n');
        }

        // GPU
        sb.append("__GPU_FREQ_BLOCK__\n")
                .append(gpuFreq).append('\n').append(freqPath).append('\n');
        sb.append("__GPU_LOAD_BLOCK__\n")
                .append(gpuLoad).append(' ').append(loadPath).append('\n');

        // Thermal zones: same classifier the probe uses.
        sb.append("__THERMAL_BLOCK__\n");
        File[] zones = new File("/sys/class/thermal")
                .listFiles((d, n) -> n.startsWith("thermal_zone"));
        if (zones != null) {
            for (File z : zones) {
                String type = readFirstLine(z.getPath() + "/type");
                String kind = SensorCandidateRegistry.classifyZone(type);
                if (kind.isEmpty()) continue;
                String temp = readFirstLine(z.getPath() + "/temp");
                if (temp.isEmpty()) continue;
                sb.append(kind).append(' ').append(temp).append('\n');
            }
        }

        // Cooling devices
        sb.append("__COOLING_BLOCK__\n");
        File[] cools = new File("/sys/class/thermal")
                .listFiles((d, n) -> n.startsWith("cooling_device"));
        if (cools != null) {
            for (File c : cools) {
                String type = readFirstLine(c.getPath() + "/type");
                if (!(type.contains("cpu") || type.contains("gpu")
                        || type.contains("devfreq"))) continue;
                String s = readFirstLine(c.getPath() + "/cur_state");
                String m = readFirstLine(c.getPath() + "/max_state");
                sb.append(type).append(' ').append(s).append(' ').append(m).append('\n');
            }
        }

        sb.append("__MALI_BLOCK__\n")
                .append(maliPath.isEmpty() ? "none" : maliPath).append('\n');
        sb.append("__END__\n");
        return sb.toString();
    }

    private String readMetricsShell(String cachedGpuFreqPath, String cachedGpuLoadPath,
                                    String cachedMaliPath, boolean searchMali) {
        String script =         "echo __BATTERY_BLOCK__; " +
                "CURRENT=-; VOLTAGE=-; CAPACITY=-; " +
                "for P in /sys/class/power_supply/*; do " +
                " [ -d \"$P\" ] || continue; " +
                " TYPE=$(cat \"$P/type\" 2>/dev/null); " +
                " [ \"$TYPE\" = \"Battery\" ] || continue; " +
                " V=$(cat \"$P/current_now\" 2>/dev/null); [ -n \"$V\" ] && CURRENT=$V; " +
                " V=$(cat \"$P/voltage_now\" 2>/dev/null); [ -n \"$V\" ] && VOLTAGE=$V; " +
                " V=$(cat \"$P/capacity\" 2>/dev/null); [ -n \"$V\" ] && CAPACITY=$V; " +
                " break; " +
                "done; " +
                "B=/sys/class/power_supply/bms; " +
                "if [ \"$CURRENT\" = \"-\" ]; then V=$(cat \"$B/current_now\" 2>/dev/null); [ -n \"$V\" ] && CURRENT=$V; fi; " +
                "if [ \"$VOLTAGE\" = \"-\" ]; then V=$(cat \"$B/voltage_now\" 2>/dev/null); [ -n \"$V\" ] && VOLTAGE=$V; fi; " +
                "if [ \"$CAPACITY\" = \"-\" ]; then V=$(cat \"$B/capacity\" 2>/dev/null); [ -n \"$V\" ] && CAPACITY=$V; fi; " +
                "if [ \"$CURRENT\" = \"-\" ]; then V=$(cat /sys/class/power_supply/battery/batt_current_ua_now 2>/dev/null); [ -n \"$V\" ] && CURRENT=$V; fi; " +
                "if [ \"$CURRENT\" = \"-\" ]; then V=$(cat /sys/class/power_supply/battery/current_avg 2>/dev/null); [ -n \"$V\" ] && CURRENT=$V; fi; " +
                "echo \"$CURRENT $VOLTAGE $CAPACITY\"; " +
                "echo __PROC_STAT__; cat /proc/stat; " +
                "echo __CPU_FREQ__; " +
                "for i in " + CpuTopology.coreIndexList() + "; do " +
                "F=/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq; V=; " +
                "[ -r \"$F\" ] && V=$(cat \"$F\" 2>/dev/null); " +
                "case \"$V\" in \"\"|*[!0-9]*) V=;; esac; " +
                "if [ -z \"$V\" ] || [ \"$V\" -le 0 ] 2>/dev/null; then " +
                " F=/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_cur_freq; V=; " +
                " [ -r \"$F\" ] && V=$(cat \"$F\" 2>/dev/null); " +
                " case \"$V\" in \"\"|*[!0-9]*) V=;; esac; " +
                "fi; " +
                "if [ -z \"$V\" ] || [ \"$V\" -le 0 ] 2>/dev/null; then " +
                " for P in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"$P\" ] || continue; " +
                "  RC=; IFS= read -r RC < \"$P/related_cpus\" 2>/dev/null; " +
                "  case \" $RC \" in *\" $i \"*) ;; *) continue;; esac; " +
                "  for N in scaling_cur_freq cpuinfo_cur_freq; do V=; " +
                "   [ -r \"$P/$N\" ] && V=$(cat \"$P/$N\" 2>/dev/null); " +
                "   case \"$V\" in \"\"|*[!0-9]*) V=;; esac; " +
                "   if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then break; fi; done; " +
                "  if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then break; fi; done; " +
                "fi; " +
                "if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then echo \"$V\"; else echo -1; fi; " +
                "done; " +
                "CACHED_FREQ='" + safeSysfsPath(cachedGpuFreqPath) + "'; " +
                "CACHED_LOAD='" + safeSysfsPath(cachedGpuLoadPath) + "'; " +
                "CACHED_MALI='" + safeSysfsPath(cachedMaliPath) + "'; " +
                "GPU_FREQ=-1; GPU_LOAD='-1 -1'; FOUND_FREQ='none'; FOUND_LOAD='none'; " +
                "MALI_PATH=\"$CACHED_MALI\"; " +
                "MALI_RETRY=0; " +
                "if [ -n \"$MALI_PATH\" ] && [ ! -d \"$MALI_PATH\" ]; then " +
                " MALI_PATH=''; " +
                " MALI_RETRY=1; " +
                "fi; " +
                "if [ -z \"$MALI_PATH\" ] && { " +
                (searchMali ? "[ 1 = 1 ]" : "[ 1 = 0 ]") +
                " || [ \"$MALI_RETRY\" = 1 ]; }; then " +
                " if [ -d /sys/class/misc/mali0/device ]; then " +
                "  MALI_PATH='/sys/class/misc/mali0/device'; " +
                " else " +
                "  MALI_PATH=$(find /sys/devices/platform -maxdepth 8 -name '*.mali' -type d 2>/dev/null | head -n 1); " +
                " fi; " +
                "fi; " +

                // GPU Frequency
                "if [ -r /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq ]; then " +
                " GPU_FREQ=$(cat /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq); FOUND_FREQ='/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq'; " +
                "elif [ -r /sys/class/kgsl/kgsl-3d0/gpuclk ]; then " +
                " GPU_FREQ=$(cat /sys/class/kgsl/kgsl-3d0/gpuclk); FOUND_FREQ='/sys/class/kgsl/kgsl-3d0/gpuclk'; " +
                "elif [ -r /sys/class/kgsl/kgsl-3d0/clock_mhz ]; then " +
                " GPU_FREQ=$(cat /sys/class/kgsl/kgsl-3d0/clock_mhz); FOUND_FREQ='/sys/class/kgsl/kgsl-3d0/clock_mhz'; " +
                "elif [ -n \"$CACHED_FREQ\" ] && [ -r \"$CACHED_FREQ\" ]; then " +
                " GPU_FREQ=$(cat \"$CACHED_FREQ\"); FOUND_FREQ=\"$CACHED_FREQ\"; " +
                "elif [ -n \"$MALI_PATH\" ]; then " +
                " for F in \"$MALI_PATH\"/devfreq/cur_freq \"$MALI_PATH\"/devfreq/*/cur_freq; do " +
                "  if [ -r \"$F\" ]; then " +
                "   GPU_FREQ=$(cat \"$F\"); FOUND_FREQ=\"$F\"; break; " +
                "  fi; " +
                " done; " +
                " if [ \"$FOUND_FREQ\" = 'none' ] && [ -r \"$MALI_PATH/device/clock\" ]; then " +
                "  GPU_FREQ=$(cat \"$MALI_PATH/device/clock\"); FOUND_FREQ=\"$MALI_PATH/device/clock\"; " +
                " elif [ \"$FOUND_FREQ\" = 'none' ] && [ -r \"$MALI_PATH/clock\" ]; then " +
                "  GPU_FREQ=$(cat \"$MALI_PATH/clock\"); FOUND_FREQ=\"$MALI_PATH/clock\"; " +
                " fi; " +
                "fi; " +
                "if [ \"$FOUND_FREQ\" = 'none' ]; then " +
                " for D in /sys/class/devfreq/*; do " +
                "  [ -d \"$D\" ] || continue; " +
                "  N=${D##*/}; " +
                "  if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; " +
                "  N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); " +
                "  case \"$N\" in " + GpuDevfreqMatcher.shellCasePatterns() +
                ") ;; *) continue;; esac; " +
                "  if [ -r \"$D/cur_freq\" ]; then " +
                "   GPU_FREQ=$(cat \"$D/cur_freq\"); FOUND_FREQ=\"$D/cur_freq\"; break; " +
                "  fi; " +
                " done; " +
                "fi; " +

                // One-time fallback for device-level devfreq nodes.
                "if [ \"$FOUND_FREQ\" = 'none' ] && " +
                (searchMali ? "[ 1 = 1 ]" : "[ 1 = 0 ]") +
                "; then " +
                " for F in $(find /sys/devices -maxdepth 8 -type f \\( -path '*/devfreq/cur_freq' -o -path '*/devfreq/*/cur_freq' \\) -print 2>/dev/null); do " +
                "  [ -r \"$F\" ] || continue; " +
                "  D=${F%/cur_freq}; N=${D##*/}; " +
                "  if [ \"$N\" = 'devfreq' ]; then P=${D%/devfreq}; N=${P##*/}; fi; " +
                "  if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; " +
                "  N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); " +
                "  case \"$N\" in *busmon*) continue;; esac; " +
                "  case \"$N\" in " + GpuDevfreqMatcher.shellCasePatterns() +
                ") ;; *) continue;; esac; " +
                "  GPU_FREQ=$(cat \"$F\" 2>/dev/null); FOUND_FREQ=\"$F\"; break; " +
                " done; " +
                "fi; " +
                "if [ \"$FOUND_FREQ\" = 'none' ]; then " +
                " for F in /sys/kernel/gpu/gpu_clock /sys/kernel/ged/hal/current_freqency; do " +
                "  if [ -r \"$F\" ]; then GPU_FREQ=$(cat \"$F\" 2>/dev/null); FOUND_FREQ=\"$F\"; break; fi; " +
                " done; " +
                "fi; " +
                "echo __GPU_FREQ_BLOCK__; echo $GPU_FREQ; echo $FOUND_FREQ; " +


                // GPU Load: collect candidates in priority order.
                // Java will select the first candidate with a valid reading.
                "GPU_LOAD_CANDIDATES=''; " +
                "GPU_LOAD_ADDED=0; " +
                "add_gpu_load_candidate() { " +
                " F=\"$1\"; " +
                " [ -r \"$F\" ] || return; " +
                " V=$(cat \"$F\" 2>/dev/null) || return; " +
                " [ -n \"$V\" ] || return; " +
                " if [ -n \"$GPU_LOAD_CANDIDATES\" ]; then " +
                "  GPU_LOAD_CANDIDATES=\"${GPU_LOAD_CANDIDATES}\n\"; " +
                " fi; " +
                " GPU_LOAD_CANDIDATES=\"${GPU_LOAD_CANDIDATES}${V} ${F}\"; " +
                " GPU_LOAD_ADDED=1; " +
                "}; " +
                "add_gpu_load_candidate /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage; " +
                "add_gpu_load_candidate /sys/class/kgsl/kgsl-3d0/gpubusy; " +
                "if [ \"$GPU_LOAD_ADDED\" != 1 ]; then " +
                " for F in /sys/devices/platform/soc/*/kgsl/kgsl-3d0/gpubusy; do " +
                "  add_gpu_load_candidate \"$F\"; " +
                " done; " +
                "fi; " +
                "if [ -n \"$CACHED_LOAD\" ] && " +
                "   [ \"$CACHED_LOAD\" != \"/sys/class/kgsl/kgsl-3d0/gpubusy\" ]; then " +
                " add_gpu_load_candidate \"$CACHED_LOAD\"; " +
                "fi; " +
                "if [ -n \"$MALI_PATH\" ]; then " +
                " for F in " +
                "  \"$MALI_PATH\"/devfreq/load " +
                "  \"$MALI_PATH\"/devfreq/*/load " +
                "  \"$MALI_PATH\"/devfreq/utilisation " +
                "  \"$MALI_PATH\"/devfreq/*/utilisation " +
                "  \"$MALI_PATH\"/devfreq/utilization " +
                "  \"$MALI_PATH\"/devfreq/*/utilization " +
                "  \"$MALI_PATH\"/device/utilisation " +
                "  \"$MALI_PATH\"/device/utilization; do " +
                "  add_gpu_load_candidate \"$F\"; " +
                " done; " +
                "fi; " +
                "for D in /sys/class/devfreq/*; do " +
                " [ -d \"$D\" ] || continue; " +
                " N=${D##*/}; " +
                " if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; " +
                " N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); " +
                " case \"$N\" in *busmon*) continue;; esac; " +
                " case \"$N\" in " + GpuDevfreqMatcher.shellCasePatterns() +
                ") ;; *) continue;; esac; " +
                " for F in \"$D/load\" \"$D/utilisation\" \"$D/utilization\"; do " +
                "  add_gpu_load_candidate \"$F\"; " +
                " done; " +
                "done; " +
                (searchMali ? "if [ 1 = 1 ]; then " : "if [ 1 = 0 ]; then ") +
                "for F in $(find /sys/devices -maxdepth 8 -type f \\( " +
                " -path '*/devfreq/load' -o -path '*/devfreq/utilisation' -o -path '*/devfreq/utilization' " +
                " -o -path '*/devfreq/*/load' -o -path '*/devfreq/*/utilisation' -o -path '*/devfreq/*/utilization' " +
                " \\) -print 2>/dev/null); do " +
                " [ -r \"$F\" ] || continue; " +
                " D=${F%/*}; N=${D##*/}; " +
                " if [ \"$N\" = 'devfreq' ]; then P=${D%/devfreq}; N=${P##*/}; fi; " +
                " if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; " +
                " N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); " +
                " case \"$N\" in *busmon*) continue;; esac; " +
                " case \"$N\" in " + GpuDevfreqMatcher.shellCasePatterns() +
                ") ;; *) continue;; esac; " +
                " add_gpu_load_candidate \"$F\"; " +
                "done; " +
                "fi; " +
                "add_gpu_load_candidate /sys/kernel/gpu/gpu_busy; " +
                "add_gpu_load_candidate /sys/kernel/ged/hal/gpu_utilization; " +
                "echo __GPU_LOAD_BLOCK__; " +
                "printf '%s\n' \"$GPU_LOAD_CANDIDATES\"; " +

                "echo __THERMAL_BLOCK__; " +
                "for Z in /sys/class/thermal/thermal_zone*; do " +
                "T=; IFS= read -r T < \"$Z/type\" 2>/dev/null; " +
                "case \"$(printf '%s' \"$T\" | tr '[:upper:]' '[:lower:]')\" in " +
                " *cpu*) K=CPU;; *gpu*) K=GPU;; " +
                " *kryo*|*cortex*|*big*|*little*|*cluster*) K=CPU;; " +
                " " + GpuDevfreqMatcher.shellCasePatterns() + ") K=GPU;; *) continue;; esac; " +
                " V=; IFS= read -r V < \"$Z/temp\" 2>/dev/null; " +
                " echo \"$K $V\"; " +
                "done; " +
                "echo __COOLING_BLOCK__; " +
                "for C in /sys/class/thermal/cooling_device*; do " +
                " [ -d \"$C\" ] || continue; " +
                " T=; IFS= read -r T < \"$C/type\" 2>/dev/null; " +
                " case \"$T\" in *cpu*|*gpu*|*cpufreq*|*devfreq*) ;; *) continue;; esac; " +
                " S=; M=; IFS= read -r S < \"$C/cur_state\" 2>/dev/null; " +
                " IFS= read -r M < \"$C/max_state\" 2>/dev/null; " +
                " echo \"$T $S $M\"; " +
                "done; " +
                "echo __MALI_BLOCK__; " +
                "[ -n \"$MALI_PATH\" ] && echo \"$MALI_PATH\" || echo none; " +
                "echo __END__;";
        return run(new String[]{"sh", "-c", script}, 10, MAX_OUTPUT_CHARS);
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
        String script = "dumpsys window 2>/dev/null | " +
                "grep -E 'mCurrentFocus|mFocusedApp|mFocusedWindow'";
        String dump = run(new String[]{"sh", "-c", script}, 5, 16 * 1024);
        return extractComponentReferences(dump);
    }



    @Override
    public String getSurfaceFlingerDump() throws RemoteException {
        return run(new String[]{"dumpsys", "SurfaceFlinger"});
    }

    @Override
    public String getSurfaceFlingerLayers() throws RemoteException {
        // Only SurfaceView layers matter to the detector; filtering here keeps the
        // reply well inside Binder's transaction limit on devices with many layers.
        return run(new String[]{"/system/bin/sh", "-c",
                        "dumpsys SurfaceFlinger --list 2>/dev/null | grep -i SurfaceView"},
                COMMAND_TIMEOUT_SECONDS, MAX_OUTPUT_CHARS);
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
                && value.matches("[A-Za-z0-9_ .:/()\\[\\]{}#@+\\-=,]+");
    }

    private static String safeSysfsPath(String value) {
        if (value == null || value.isEmpty() || value.length() > 256
                || !value.startsWith("/sys/")
                || value.contains("..")
                || !value.matches("/sys/[A-Za-z0-9_./-]+")) {
            return "";
        }
        return value;
    }

    private static String run(String[] command) {
        return run(command, COMMAND_TIMEOUT_SECONDS, MAX_OUTPUT_CHARS);
    }

    private static String extractComponentReferences(String dump) {
        if (dump == null || dump.isEmpty()) return "";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                        "([A-Za-z0-9_]+(?:[.][A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+")
                .matcher(dump);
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

    private static String run(String[] command, long timeoutSeconds, int maxOutputChars) {
        return runInner(command, timeoutSeconds, maxOutputChars);
    }

    private static String runInner(String[] command, long timeoutSeconds, int maxOutputChars) {
        Process process = null;
        Thread readerThread = null;
        StringBuilder output = new StringBuilder();
        java.util.concurrent.atomic.AtomicBoolean truncated =
                new java.util.concurrent.atomic.AtomicBoolean(false);


        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            final Process activeProcess = process;
            readerThread = new Thread(() -> {
                try (InputStream input = activeProcess.getInputStream();
                     InputStreamReader streamReader =
                             new InputStreamReader(input, StandardCharsets.UTF_8);
                     BufferedReader reader = new BufferedReader(streamReader)) {
                    char[] buffer = new char[4096];
                    int count;
                    while ((count = reader.read(buffer)) != -1) {
                        synchronized (output) {
                            int remaining = maxOutputChars - output.length();
                            if (count <= remaining) {
                                output.append(buffer, 0, count);
                            } else {
                                output.append(buffer, 0, Math.max(0, remaining));
                                truncated.set(true);
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }, "OnyxShizukuOutput");
            readerThread.setDaemon(true);
            readerThread.start();

            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(500, TimeUnit.MILLISECONDS);
                readerThread.join(500);
                return "";
            }

            readerThread.join(1000);
            if (readerThread.isAlive()) {
                process.destroyForcibly();
                return "";
            }

            synchronized (output) {
                if (truncated.get()) {
                    // A partial dumpsys can still parse as valid data, which would
                    // report a wrong reading. Signal failure instead.
                    return null;
                }
                return output.toString();
            }
        } catch (Exception ignored) {
            if (process != null) process.destroyForcibly();
            return "";
        } finally {
            if (process != null) {
                try {
                    process.getInputStream().close();
                } catch (Exception ignored) {
                }
                process.destroy();
            }
        }
    }

    @Override
    public void destroy() {
        System.exit(0);
    }
}
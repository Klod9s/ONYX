package com.onyx.adbprobe;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import java.util.Locale;

/** Diagnostic subset of the existing helper protocol. Not production calibration. */
final class LiveTelemetry {
    // Existing M mask: battery level/current/voltage, CPU load/temp/freq,
    // GPU load/temp/freq, dedicated SoC temp. No cooling or frame capture.
    private static final int MASK = (1<<2)|(1<<3)|(1<<4)|(1<<8)|(1<<9)
            |(1<<10)|(1<<11)|(1<<12)|(1<<13)|(1<<17);
    private final Context context;
    private long previousTotal = -1, previousIdle = -1;
    private String freqPath = "", loadPath = "", maliPath = "";
    LiveTelemetry(Context context) { this.context = context; }

    boolean needsGpuDiscovery() { return freqPath.isEmpty() || loadPath.isEmpty(); }
    String command(boolean discover) {
        return "M\t" + freqPath + "\t" + loadPath + "\t" + maliPath
                + "\t" + (discover ? "1" : "0") + "\t" + MASK;
    }

    String read(String raw) {
        if (!raw.contains("__PROC_STAT__") || !raw.contains("__END__")) {
            previousTotal = previousIdle = -1;
            return "\nTelemetry unavailable";
        }
        double cpu = cpu(block(raw, "__PROC_STAT__", "__CPU_FREQ__"));
        double cpuMhz = -1;
        for (String row : block(raw, "__CPU_FREQ__", "__GPU_FREQ_BLOCK__").split("\\s+")) {
            double khz = number(row);
            if (khz >= 10000 && khz <= 10000000) cpuMhz = Math.max(cpuMhz, khz / 1000);
        }
        String[] freq = block(raw, "__GPU_FREQ_BLOCK__", "__GPU_LOAD_BLOCK__").split("\\s+");
        double gpuMhz = -1;
        if (freq.length == 2 && safePath(freq[1])) {
            freqPath = freq[1];
            double v = number(freq[0]);
            // Only use known scalar Hz paths. Do not guess vendor units.
            if (freqPath.contains("/kgsl/") || freqPath.endsWith("/cur_freq")) {
                if (v >= 10000000 && v <= 5000000000.0) gpuMhz = v / 1000000;
            }
        } else freqPath = "";
        double gpu = -1;
        String selectedLoad = "";
        for (String row : block(raw, "__GPU_LOAD_BLOCK__", "__THERMAL_BLOCK__").split("\\r?\\n")) {
            String[] parts = row.trim().split("\\s+");
            if (parts.length < 2 || parts.length > 3 || !safePath(parts[parts.length-1])) continue;
            double v = number(parts[0].replace("%", ""));
            if (parts.length == 3 && !parts[1].equals("%")) {
                double total = number(parts[1]);
                if (total > 0 && v >= 0 && v <= total) v = v / total * 100;
                else if (total != -1) continue;
            }
            if (v >= 0 && v <= 100) { gpu = v; selectedLoad = parts[parts.length-1]; break; }
        }
        loadPath = selectedLoad;
        String mali = block(raw, "__MALI_BLOCK__", "__END__");
        maliPath = safePath(mali) ? mali : "";
        double cpuTemp = -1, gpuTemp = -1, socTemp = -1;
        for (String row : block(raw, "__THERMAL_BLOCK__", "__COOLING_BLOCK__").split("\\r?\\n")) {
            String[] parts = row.trim().split("\\s+");
            if (parts.length < 3) continue;
            double t = number(parts[1]);
            if (t >= 1000) t /= 1000;
            if (t < 10 || t > 110) continue;
            if ("CPU".equals(parts[0])) cpuTemp = Math.max(cpuTemp,t);
            if ("GPU".equals(parts[0])) gpuTemp = Math.max(gpuTemp,t);
            if ("SOC".equals(parts[0])) socTemp = Math.max(socTemp,t);
        }
        double ram = -1, batteryTemp = -1, watts = -1;
        try {
            ActivityManager am = context.getSystemService(ActivityManager.class);
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            if (am != null) {
                am.getMemoryInfo(info);
                if (info.totalMem > 0 && info.availMem >= 0 && info.availMem <= info.totalMem)
                    ram = 100.0 * (info.totalMem - info.availMem) / info.totalMem;
            }
            Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int t = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (t >= -200 && t <= 1000) batteryTemp = t / 10.0;
            }
            String[] fields = block(raw, "__BATTERY_BLOCK__", "__PROC_STAT__").split("\\s+");
            double current = fields.length > 0 ? number(fields[0]) : Double.NaN;
            double voltage = fields.length > 1 ? number(fields[1]) : Double.NaN;
            if (voltage >= 2000 && voltage <= 25000) voltage *= 1000;
            // Diagnostic magnitude only: ambiguous units are unavailable, not
            // assumed. Fall back to the documented BatteryManager microamps.
            if (!Double.isFinite(current) || Math.abs(current) < 20000 || Math.abs(current) > 30000000) {
                BatteryManager bm = context.getSystemService(BatteryManager.class);
                current = bm == null ? Double.NaN : bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            }
            if (!(voltage >= 2000000 && voltage <= 25000000) && battery != null)
                voltage = battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) * 1000.0;
            if (Double.isFinite(current) && Math.abs(current) >= 20000 && Math.abs(current) <= 30000000
                    && voltage >= 2000000 && voltage <= 25000000)
                watts = Math.abs(current) * voltage / 1e12;
        } catch (RuntimeException ignored) {}
        return "\nCPU " + fmt(cpu, "%") + " @ " + fmt(cpuMhz, " MHz")
                + "\nGPU " + fmt(gpu, "%") + " @ " + fmt(gpuMhz, " MHz")
                + "\nRAM " + fmt(ram, "%") + " · |P| " + fmt(watts, " W")
                + "\nCPU " + fmt(cpuTemp, "°") + " GPU " + fmt(gpuTemp, "°")
                + "\nSoC " + fmt(socTemp, "°") + " BAT " + fmt(batteryTemp, "°");
    }
    private double cpu(String raw) {
        for (String line : raw.split("\\r?\\n")) {
            if (!line.startsWith("cpu ")) continue;
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 5) break;
            try {
                long total = 0, idle = 0;
                // guest time is already included in user/nice.
                for (int i=1; i<Math.min(parts.length,9); i++) {
                    long n = Long.parseLong(parts[i]);
                    if (n < 0) throw new NumberFormatException();
                    total += n;
                    if (i==4 || i==5) idle += n;
                }
                long dt = total - previousTotal, di = idle - previousIdle;
                double result = previousTotal >= 0 && dt > 0 && di >= 0 && di <= dt
                        ? 100.0 * (dt-di) / dt : -1;
                previousTotal = total; previousIdle = idle;
                return result;
            } catch (NumberFormatException ignored) { break; }
        }
        previousTotal = previousIdle = -1;
        return -1;
    }
    private static String block(String raw, String from, String to) {
        int a = raw.indexOf(from + "\n");
        if (a < 0) return "";
        a += from.length() + 1;
        int b = raw.indexOf(to, a);
        return b < a ? "" : raw.substring(a,b).trim();
    }
    private static boolean safePath(String path) {
        return path.length() <= 512 && path.matches("/(?:sys|proc)/[A-Za-z0-9_./:@+\\-]+")
                && !path.contains("/../") && !path.endsWith("/..");
    }
    private static double number(String value) {
        try { double n = Double.parseDouble(value); return Double.isFinite(n) ? n : Double.NaN; }
        catch (NumberFormatException e) { return Double.NaN; }
    }
    private static String fmt(double value, String unit) {
        return Double.isFinite(value) && value >= 0 ? String.format(Locale.US, "%.1f%s", value, unit) : "--";
    }
}

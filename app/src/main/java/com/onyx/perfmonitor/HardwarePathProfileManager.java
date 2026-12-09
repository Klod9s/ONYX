package com.onyx.perfmonitor;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Owns the saved hardware path profiles: one file per access mode in ONYX's
 * private storage, so ROOT, SHIZUKU, WADB and NONE never share results. Profiles are
 * replaced atomically, kept in memory after the first read (no file access on
 * the sampling path), and never touched by anything except a completed scan or
 * Reset Default Paths. Session data and settings are not stored here.
 */
final class HardwarePathProfileManager {
    private static final String DIR_NAME = "hwprofiles";

    private static volatile HardwarePathProfileManager instance;

    private final File dir;
    private final String fingerprint;
    private final AtomicInteger generation = new AtomicInteger();
    /** key -> loaded state. A slot with a null profile means "looked, nothing usable". */
    private final ConcurrentHashMap<String, Slot> cache = new ConcurrentHashMap<>();

    private static final class Slot {
        final HardwarePathProfile profile;

        Slot(HardwarePathProfile profile) {
            this.profile = profile;
        }
    }

    HardwarePathProfileManager(File baseDir, String fingerprint) {
        this.dir = new File(baseDir, DIR_NAME);
        this.fingerprint = fingerprint == null ? "" : fingerprint;
    }

    static HardwarePathProfileManager get(Context context) {
        HardwarePathProfileManager local = instance;
        if (local == null) {
            synchronized (HardwarePathProfileManager.class) {
                local = instance;
                if (local == null) {
                    local = new HardwarePathProfileManager(
                            context.getApplicationContext().getFilesDir(), currentFingerprint());
                    instance = local;
                }
            }
        }
        return local;
    }

    /** Changes when the firmware or kernel changes, so stale sensor numbering is not trusted. */
    static String currentFingerprint() {
        String kernel = System.getProperty("os.version", "");
        return Build.FINGERPRINT + "|" + Build.VERSION.INCREMENTAL + "|" + kernel;
    }

    /** "ROOT" / "SHIZUKU" map to their own files; anything else is NONE. */
    /** Selected WADB profiles remain authoritative while the transport reconnects.
     * This is presentation policy only: the sampling mode remains truthful. */
    static String presentationMode(String actualMode, boolean wadbSelected) {
        return wadbSelected ? "WADB" : actualMode;
    }

    static String modeKey(String engineMode) {
        if ("ROOT".equals(engineMode)) return "root";
        if ("SHIZUKU".equals(engineMode)) return "shizuku";
        if ("WADB".equals(engineMode)) return "wadb";
        return "none";
    }

    String fingerprint() {
        return fingerprint;
    }

    /** Bumps on every save/reset so long-lived readers can drop their own caches. */
    int generation() {
        return generation.get();
    }

    /**
     * The usable profile for a mode, or null when there is none, the scan never
     * completed, or it is stale (other firmware/kernel or older schema). A stale
     * profile stays on disk; it is simply not trusted.
     */
    HardwarePathProfile active(String engineMode) {
        String key = modeKey(engineMode);
        Slot slot = cache.get(key);
        if (slot == null) slot = load(key);
        HardwarePathProfile profile = slot.profile;
        if (profile == null) return null;
        if (!profile.scanCompleted || !profile.isCurrentSchema()) return null;
        if (!key.equals(modeKey(profile.mode))) return null;
        if (!fingerprint.equals(profile.deviceFingerprint)) return null;
        return profile;
    }

    boolean hasProfile(String engineMode) {
        return active(engineMode) != null;
    }

    /**
     * Whether a metric still has a data source in the mode's profile. UNKNOWN
     * (no gating at all) without a profile and always in NONE mode, where the
     * engine reads no sysfs nodes whatever the scan found.
     */
    HardwarePathProfile.Support support(String engineMode, String metric) {
        if (!"ROOT".equals(engineMode) && !"SHIZUKU".equals(engineMode) && !"WADB".equals(engineMode)) {
            return HardwarePathProfile.Support.UNKNOWN;
        }
        HardwarePathProfile profile = active(engineMode);
        if (profile == null) return HardwarePathProfile.Support.UNKNOWN;
        return profile.has(metric)
                ? HardwarePathProfile.Support.SUPPORTED
                : HardwarePathProfile.Support.UNSUPPORTED;
    }

    /** Writes a completed profile atomically. Returns false (and changes nothing) on failure. */
    synchronized boolean save(HardwarePathProfile profile) {
        if (profile == null || !profile.scanCompleted) return false;
        String key = modeKey(profile.mode);
        if (!dir.isDirectory() && !dir.mkdirs()) return false;

        File target = new File(dir, key + ".json");
        File temp = new File(dir, key + ".json.tmp");
        try {
            byte[] bytes = HardwareProfileCodec.encode(profile).getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(bytes);
                out.flush();
                out.getFD().sync();
            }
            moveAtomically(temp, target);
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return false;
        }
        cache.put(key, new Slot(profile));
        generation.incrementAndGet();
        HardwareProfileEvents.PROFILE.fire();
        return true;
    }

    /** Reset Default Paths: forgets every mode's profile and nothing else. */
    synchronized void resetAll() {
        for (String key : new String[]{"root", "shizuku", "wadb", "none"}) {
            //noinspection ResultOfMethodCallIgnored
            new File(dir, key + ".json").delete();
            //noinspection ResultOfMethodCallIgnored
            new File(dir, key + ".json.tmp").delete();
            cache.put(key, new Slot(null));
        }
        generation.incrementAndGet();
        HardwareProfileEvents.PROFILE.fire();
    }

    private synchronized Slot load(String key) {
        Slot existing = cache.get(key);
        if (existing != null) return existing;
        Slot slot = new Slot(read(new File(dir, key + ".json")));
        cache.put(key, slot);
        return slot;
    }

    private static HardwarePathProfile read(File file) {
        if (!file.isFile()) return null;
        try (FileInputStream in = new FileInputStream(file)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > 1_000_000) return null;   // never a real profile
            }
            return HardwareProfileCodec.decode(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    private static void moveAtomically(File from, File to) throws IOException {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}

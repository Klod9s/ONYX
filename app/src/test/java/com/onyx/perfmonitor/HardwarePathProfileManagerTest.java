package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class HardwarePathProfileManagerTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private HardwarePathProfileManager manager(String fingerprint) {
        return new HardwarePathProfileManager(temp.getRoot(), fingerprint);
    }

    private static HardwarePathProfile profile(String mode, String fingerprint, String... usagePaths) {
        Map<String, List<HardwarePathProfile.Entry>> m = new LinkedHashMap<>();
        List<HardwarePathProfile.Entry> list = new ArrayList<>();
        for (String path : usagePaths) list.add(new HardwarePathProfile.Entry(path, "", -1, "pass"));
        m.put(HardwarePathProfile.GPU_LOAD, list);
        return new HardwarePathProfile(HardwarePathProfile.SCHEMA_VERSION, mode, fingerprint, 1L, true, m, null);
    }

    // ---- no profile vs completed-with-nothing ----

    @Test
    public void noProfileKeepsDefaultBehavior() {
        HardwarePathProfileManager m = manager("fp");
        assertNull(m.active("ROOT"));
        assertFalse(m.hasProfile("ROOT"));
        assertEquals(HardwarePathProfile.Support.UNKNOWN, m.support("ROOT", HardwarePathProfile.GPU_LOAD));
    }

    @Test
    public void completedScanWithZeroValidCandidatesIsDifferentFromNoProfile() {
        HardwarePathProfileManager m = manager("fp");
        assertTrue(m.save(profile("ROOT", "fp")));
        assertNotNull(m.active("ROOT"));
        assertEquals(HardwarePathProfile.Support.UNSUPPORTED, m.support("ROOT", HardwarePathProfile.GPU_LOAD));
        assertEquals(HardwarePathProfile.Support.UNSUPPORTED, m.support("ROOT", HardwarePathProfile.CPU_USAGE));
    }

    // ---- persistence ----

    @Test
    public void savedProfileIsRestoredByANewManager() {
        assertTrue(manager("fp").save(profile("ROOT", "fp", "/sys/class/kgsl/kgsl-3d0/gpubusy")));
        HardwarePathProfile restored = manager("fp").active("ROOT");
        assertNotNull(restored);
        assertEquals("/sys/class/kgsl/kgsl-3d0/gpubusy", restored.entries(HardwarePathProfile.GPU_LOAD).get(0).path);
        assertEquals(HardwarePathProfile.Support.SUPPORTED,
                manager("fp").support("ROOT", HardwarePathProfile.GPU_LOAD));
    }

    @Test
    public void saveLeavesNoTemporaryFileBehind() {
        manager("fp").save(profile("ROOT", "fp"));
        File[] files = new File(temp.getRoot(), "hwprofiles").listFiles();
        assertNotNull(files);
        for (File f : files) assertFalse(f.getName(), f.getName().endsWith(".tmp"));
    }

    // ---- ROOT / SHIZUKU / NONE isolation ----

    @Test
    public void modesNeverShareProfiles() {
        HardwarePathProfileManager m = manager("fp");
        m.save(profile("ROOT", "fp", "/sys/root"));
        assertNotNull(m.active("ROOT"));
        assertNull(m.active("SHIZUKU"));
        assertNull(m.active("ANDROID"));

        m.save(profile("SHIZUKU", "fp", "/sys/shizuku"));
        assertEquals("/sys/root", m.active("ROOT").entries(HardwarePathProfile.GPU_LOAD).get(0).path);
        assertEquals("/sys/shizuku", m.active("SHIZUKU").entries(HardwarePathProfile.GPU_LOAD).get(0).path);
        assertNull(m.active("ANDROID"));
    }

    @Test
    public void profileSavedForOneModeIsIgnoredIfFoundInAnothersFile() throws Exception {
        // A ROOT profile copied into the SHIZUKU slot must not be used there.
        HardwarePathProfileManager m = manager("fp");
        m.save(profile("ROOT", "fp", "/sys/root"));
        File dir = new File(temp.getRoot(), "hwprofiles");
        java.nio.file.Files.copy(new File(dir, "root.json").toPath(), new File(dir, "shizuku.json").toPath());
        assertNull(manager("fp").active("SHIZUKU"));
    }

    @Test
    public void noneModeNeverGatesMetricsWhateverTheScanFound() {
        HardwarePathProfileManager m = manager("fp");
        m.save(profile("ANDROID", "fp"));                 // completed, nothing found
        assertNotNull(m.active("ANDROID"));
        assertEquals(HardwarePathProfile.Support.UNKNOWN, m.support("ANDROID", HardwarePathProfile.GPU_LOAD));
    }

    // ---- interruption ----

    @Test
    public void interruptedScanKeepsThePreviousProfile() {
        HardwarePathProfileManager m = manager("fp");
        m.save(profile("ROOT", "fp", "/sys/previous"));

        FakePathReader reader = new FakePathReader();
        reader.dir("/sys/class/devfreq", "gpu0").file("/sys/class/devfreq/gpu0/load", "10");
        AtomicBoolean cancel = new AtomicBoolean(true);
        HardwarePathScanner.Result result = new HardwarePathScanner(0, 3)
                .scan("ROOT", "fp", 2L, reader, null, cancel, 10_000);
        if (result.kind == HardwarePathScanner.Result.Kind.COMPLETED) m.save(result.profile);

        assertEquals(HardwarePathScanner.Result.Kind.CANCELLED, result.kind);
        assertEquals("/sys/previous", m.active("ROOT").entries(HardwarePathProfile.GPU_LOAD).get(0).path);
    }

    @Test
    public void failedWriteKeepsThePreviousProfile() {
        HardwarePathProfileManager m = manager("fp");
        assertTrue(m.save(profile("ROOT", "fp", "/sys/previous")));

        // A directory where the temp file must go makes the write fail.
        File blocker = new File(new File(temp.getRoot(), "hwprofiles"), "root.json.tmp");
        assertTrue(blocker.mkdirs());
        new File(blocker, "keep").mkdirs();               // non-empty so it cannot be deleted either

        assertFalse(m.save(profile("ROOT", "fp", "/sys/replacement")));
        assertEquals("/sys/previous", m.active("ROOT").entries(HardwarePathProfile.GPU_LOAD).get(0).path);
        assertEquals("/sys/previous",
                manager("fp").active("ROOT").entries(HardwarePathProfile.GPU_LOAD).get(0).path);
    }

    @Test
    public void incompleteProfilesAreNeverSaved() {
        HardwarePathProfileManager m = manager("fp");
        HardwarePathProfile partial = new HardwarePathProfile(1, "ROOT", "fp", 1L, false, null, null);
        assertFalse(m.save(partial));
        assertNull(m.active("ROOT"));
    }

    // ---- stale profiles ----

    @Test
    public void profileFromOtherFirmwareIsNotTrustedButIsNotDeleted() {
        manager("fingerprint-A").save(profile("ROOT", "fingerprint-A", "/sys/old"));
        HardwarePathProfileManager updated = manager("fingerprint-B");
        assertNull(updated.active("ROOT"));
        assertEquals(HardwarePathProfile.Support.UNKNOWN, updated.support("ROOT", HardwarePathProfile.GPU_LOAD));
        assertTrue(new File(new File(temp.getRoot(), "hwprofiles"), "root.json").isFile());
        // Going back to the original firmware makes it valid again.
        assertNotNull(manager("fingerprint-A").active("ROOT"));
    }

    @Test
    public void profileFromAnOlderSchemaIsIgnored() {
        HardwarePathProfile old = new HardwarePathProfile(0, "ROOT", "fp", 1L, true, null, null);
        HardwarePathProfileManager m = manager("fp");
        assertTrue(m.save(old));
        assertNull(manager("fp").active("ROOT"));
    }

    @Test
    public void corruptedFileIsIgnoredAndCanBeReplaced() throws Exception {
        File dir = new File(temp.getRoot(), "hwprofiles");
        assertTrue(dir.mkdirs());
        try (FileWriter w = new FileWriter(new File(dir, "root.json"))) {
            w.write("{ this is not json");
        }
        HardwarePathProfileManager m = manager("fp");
        assertNull(m.active("ROOT"));
        assertTrue(m.save(profile("ROOT", "fp", "/sys/new")));
        assertNotNull(manager("fp").active("ROOT"));
    }

    // ---- Reset Default Paths ----

    @Test
    public void resetRestoresDefaultsWithoutTouchingAnythingElse() throws Exception {
        HardwarePathProfileManager m = manager("fp");
        m.save(profile("ROOT", "fp", "/sys/root"));
        m.save(profile("SHIZUKU", "fp", "/sys/shizuku"));

        File sessions = temp.newFolder("sessions");
        File session = new File(sessions, "session1.csv");
        try (FileWriter w = new FileWriter(session)) {
            w.write("keep me");
        }
        File settings = temp.newFile("settings.xml");

        int before = m.generation();
        m.resetAll();

        assertNull(m.active("ROOT"));
        assertNull(m.active("SHIZUKU"));
        assertEquals(HardwarePathProfile.Support.UNKNOWN, m.support("ROOT", HardwarePathProfile.GPU_LOAD));
        assertTrue(m.generation() > before);
        assertNull("also gone for a fresh manager", manager("fp").active("ROOT"));
        assertTrue(session.isFile());
        assertTrue(settings.isFile());
    }

    @Test
    public void generationChangesOnSaveAndReset() {
        HardwarePathProfileManager m = manager("fp");
        int g0 = m.generation();
        m.save(profile("ROOT", "fp"));
        int g1 = m.generation();
        m.resetAll();
        assertTrue(g1 > g0);
        assertTrue(m.generation() > g1);
    }

    @Test
    public void wadbProfilesPersistAndRemainIndependent() {
        HardwarePathProfileManager m = manager("fp");
        assertTrue(m.save(profile("ROOT", "fp", "/sys/root")));
        assertTrue(m.save(profile("SHIZUKU", "fp", "/sys/shizuku")));
        assertTrue(m.save(profile("ANDROID", "fp", "/sys/none")));
        assertNull(m.active("WADB"));
        assertEquals(HardwarePathProfile.Support.UNKNOWN, m.support("WADB", HardwarePathProfile.GPU_LOAD));
        assertTrue(m.save(profile("WADB", "fp", "/sys/wadb")));
        HardwarePathProfileManager restored = manager("fp");
        assertEquals("/sys/wadb", restored.active("WADB").entries(HardwarePathProfile.GPU_LOAD).get(0).path);
        assertEquals("/sys/root", restored.active("ROOT").entries(HardwarePathProfile.GPU_LOAD).get(0).path);
        assertEquals("/sys/shizuku", restored.active("SHIZUKU").entries(HardwarePathProfile.GPU_LOAD).get(0).path);
        assertEquals("/sys/none", restored.active("ANDROID").entries(HardwarePathProfile.GPU_LOAD).get(0).path);
        assertEquals(HardwarePathProfile.Support.SUPPORTED, restored.support("WADB", HardwarePathProfile.GPU_LOAD));
        assertTrue(restored.save(profile("WADB", "fp")));
        assertEquals(HardwarePathProfile.Support.UNSUPPORTED, restored.support("WADB", HardwarePathProfile.GPU_LOAD));
        assertEquals(ProfiledReadSpec.EMPTY, restored.active("WADB").readSpec());
        restored.resetAll();
        assertNull(manager("fp").active("WADB"));
    }

    @Test
    public void wadbPruningRemainsStableDuringAndroidFallback() {
        HardwarePathProfileManager m = manager("fp");
        assertTrue(m.save(profile("WADB", "fp")));
        assertTrue(m.save(profile("SHIZUKU", "fp", "/sys/shizuku")));
        for (String actual : new String[]{"WADB", "ANDROID", "WADB", "ANDROID"}) {
            String selected = HardwarePathProfileManager.presentationMode(actual, true);
            assertEquals("WADB", selected);
            assertEquals(HardwarePathProfile.Support.UNSUPPORTED,
                    m.support(selected, HardwarePathProfile.GPU_LOAD));
        }
        assertEquals("ANDROID", HardwarePathProfileManager.presentationMode("ANDROID", false));
        assertEquals("ROOT", HardwarePathProfileManager.presentationMode("ROOT", false));
        assertEquals(HardwarePathProfile.Support.SUPPORTED, m.support(
                HardwarePathProfileManager.presentationMode("SHIZUKU", false),
                HardwarePathProfile.GPU_LOAD));
        assertEquals(HardwarePathProfile.Support.UNKNOWN, m.support(
                HardwarePathProfileManager.presentationMode("ANDROID", false),
                HardwarePathProfile.GPU_LOAD));
    }

    @Test
    public void modeKeysMapEngineModes() {
        assertEquals("wadb", HardwarePathProfileManager.modeKey("WADB"));
        assertEquals("root", HardwarePathProfileManager.modeKey("ROOT"));
        assertEquals("shizuku", HardwarePathProfileManager.modeKey("SHIZUKU"));
        assertEquals("none", HardwarePathProfileManager.modeKey("ANDROID"));
        assertEquals("none", HardwarePathProfileManager.modeKey(null));
    }
}

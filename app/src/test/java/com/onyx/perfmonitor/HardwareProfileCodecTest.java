package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

public class HardwareProfileCodecTest {

    static HardwarePathProfile sample(String mode, String fingerprint) {
        Map<String, List<HardwarePathProfile.Entry>> m = new LinkedHashMap<>();
        m.put(HardwarePathProfile.CPU_USAGE, entries(new HardwarePathProfile.Entry("/proc/stat", "", -1, "pass")));
        m.put(HardwarePathProfile.CPU_FREQUENCY, entries(
                new HardwarePathProfile.Entry("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq", "cpu0", 0, "pass"),
                new HardwarePathProfile.Entry("/sys/devices/system/cpu/cpufreq/policy4/scaling_cur_freq", "policy4", 4, "pass")));
        m.put(HardwarePathProfile.CPU_TEMPERATURE, entries(
                new HardwarePathProfile.Entry("/sys/class/thermal/thermal_zone3/temp", "cpu-1-0-usr", -1, "pass")));
        m.put(HardwarePathProfile.GPU_FREQUENCY, entries(
                new HardwarePathProfile.Entry("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq", "", -1, "inconclusive")));
        Map<String, HardwarePathProfile.Counts> summary = new LinkedHashMap<>();
        summary.put("CPU", new HardwarePathProfile.Counts(4, 7, 0));
        summary.put("GPU", new HardwarePathProfile.Counts(0, 3, 1));
        return new HardwarePathProfile(HardwarePathProfile.SCHEMA_VERSION, mode, fingerprint, 1700000000123L,
                true, m, summary);
    }

    private static List<HardwarePathProfile.Entry> entries(HardwarePathProfile.Entry... e) {
        return new ArrayList<>(java.util.Arrays.asList(e));
    }

    @Test
    public void roundTripPreservesEverything() {
        HardwarePathProfile original = sample("ROOT", "google/pixel|1234|6.1.23");
        HardwarePathProfile decoded = HardwareProfileCodec.decode(HardwareProfileCodec.encode(original));
        assertNotNull(decoded);
        assertEquals(original.version, decoded.version);
        assertEquals("ROOT", decoded.mode);
        assertEquals(original.deviceFingerprint, decoded.deviceFingerprint);
        assertEquals(1700000000123L, decoded.scannedAt);
        assertTrue(decoded.scanCompleted);
        for (String metric : HardwarePathProfile.ALL_METRICS) {
            assertEquals(metric, original.entries(metric).size(), decoded.entries(metric).size());
            for (int i = 0; i < original.entries(metric).size(); i++) {
                HardwarePathProfile.Entry a = original.entries(metric).get(i);
                HardwarePathProfile.Entry b = decoded.entries(metric).get(i);
                assertEquals(a.path, b.path);
                assertEquals(a.label, b.label);
                assertEquals(a.slot, b.slot);
                assertEquals(a.status, b.status);
            }
        }
        assertEquals(7, decoded.summary("CPU").pruned);
        assertEquals(1, decoded.summary("GPU").inconclusive);
    }

    @Test
    public void jsonFollowsTheDocumentedShape() {
        String json = HardwareProfileCodec.encode(sample("SHIZUKU", "fp"));
        assertTrue(json.contains("\"version\": 1"));
        assertTrue(json.contains("\"mode\": \"SHIZUKU\""));
        assertTrue(json.contains("\"scanCompleted\": true"));
        assertTrue(json.contains("\"categories\""));
        assertTrue(json.contains("\"cpu\""));
        assertTrue(json.contains("\"usage\""));
        assertTrue(json.contains("\"frequency\""));
        assertTrue(json.contains("\"power\""));
    }

    @Test
    public void specialCharactersInLabelsSurvive() {
        Map<String, List<HardwarePathProfile.Entry>> m = new LinkedHashMap<>();
        m.put(HardwarePathProfile.CPU_TEMPERATURE, entries(
                new HardwarePathProfile.Entry("/sys/x", "zone \"A\"\\ \u00e9\n", -1, "pass")));
        HardwarePathProfile p = new HardwarePathProfile(1, "ROOT", "fp\"x", 1L, true, m, null);
        HardwarePathProfile d = HardwareProfileCodec.decode(HardwareProfileCodec.encode(p));
        assertNotNull(d);
        assertEquals("zone \"A\"\\ \u00e9\n", d.entries(HardwarePathProfile.CPU_TEMPERATURE).get(0).label);
        assertEquals("fp\"x", d.deviceFingerprint);
    }

    @Test
    public void malformedJsonDecodesToNull() {
        String[] bad = {null, "", "not json", "{", "[]", "{\"version\":1}", "{\"version\":1,\"mode\":\"ROOT\"}",
                HardwareProfileCodec.encode(sample("ROOT", "fp")) + "garbage",
                "{\"version\":1,\"mode\":\"ROOT\",\"categories\":{\"cpu\":{\"usage\":[{\"nopath\":1}]}}}",
                "{\"version\":1,\"mode\":\"ROOT\",\"categories\":{\"cpu\":{\"usage\":[1,2]}}}"};
        for (String json : bad) {
            assertNull(String.valueOf(json), HardwareProfileCodec.decode(json));
        }
    }

    @Test
    public void unknownFieldsAndMetricsAreIgnored() {
        String json = "{\"version\":1,\"mode\":\"ROOT\",\"deviceFingerprint\":\"fp\",\"scannedAt\":5,"
                + "\"scanCompleted\":true,\"future\":{\"a\":[1,2,3]},"
                + "\"categories\":{\"cpu\":{\"usage\":[{\"path\":\"/proc/stat\",\"extra\":true}],"
                + "\"quantum\":[{\"path\":\"/sys/q\"}]},\"warp\":{\"x\":[]}}}";
        HardwarePathProfile p = HardwareProfileCodec.decode(json);
        assertNotNull(p);
        assertTrue(p.has(HardwarePathProfile.CPU_USAGE));
        assertEquals("pass", p.entries(HardwarePathProfile.CPU_USAGE).get(0).status);
    }

    @Test
    public void completedFlagDefaultsToFalseWhenMissing() {
        String json = "{\"version\":1,\"mode\":\"ROOT\",\"categories\":{}}";
        HardwarePathProfile p = HardwareProfileCodec.decode(json);
        assertNotNull(p);
        assertEquals(false, p.scanCompleted);
    }
}

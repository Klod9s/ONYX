
package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

public class BatteryCurrentTest {

    @Test
    public void calibrationRequiresFourConsecutiveVotes() {
        BatteryCurrent.SignCalibration calibration =
                new BatteryCurrent.SignCalibration(false);

        for (int i = 0; i < 3; i++) {
            calibration.addSample(500, true);
            assertFalse(calibration.isInverted());
        }

        calibration.addSample(500, true);
        assertTrue(calibration.isInverted());
    }

    @Test
    public void sysfsAndBatteryManagerCalibrationsRemainIndependent() {
        BatteryCurrent.SignCalibration batteryManager =
                new BatteryCurrent.SignCalibration(false);
        BatteryCurrent.SignCalibration sysfs =
                new BatteryCurrent.SignCalibration(false);

        for (int i = 0; i < 4; i++) {
            sysfs.addSample(500, true);
        }

        assertTrue(sysfs.isInverted());
        assertFalse(batteryManager.isInverted());
    }

    @Test
    public void negativeDischargeReadingsKeepNormalSign() {
        BatteryCurrent.SignCalibration calibration =
                new BatteryCurrent.SignCalibration(false);

        for (int i = 0; i < 4; i++) {
            calibration.addSample(-500, true);
        }

        assertFalse(calibration.isInverted());
    }

    @Test
    public void pluggedInSamplesDoNotTeachCalibration() {
        BatteryCurrent.SignCalibration calibration =
                new BatteryCurrent.SignCalibration(false);

        for (int i = 0; i < 10; i++) {
            calibration.addSample(500, false);
        }

        assertFalse(calibration.isInverted());
    }

    @Test
    public void lowCurrentSamplesDoNotTeachCalibration() {
        BatteryCurrent.SignCalibration calibration =
                new BatteryCurrent.SignCalibration(false);

        for (int i = 0; i < 10; i++) {
            calibration.addSample(100, true);
        }

        assertFalse(calibration.isInverted());
    }

    @Test
    public void interruptedVoteSequenceRestartsCalibration() {
        BatteryCurrent.SignCalibration calibration =
                new BatteryCurrent.SignCalibration(false);

        calibration.addSample(500, true);
        calibration.addSample(500, true);
        calibration.addSample(500, true);
        calibration.addSample(0, true);
        calibration.addSample(500, true);
        calibration.addSample(500, true);
        calibration.addSample(500, true);

        assertFalse(calibration.isInverted());

        calibration.addSample(500, true);
        assertTrue(calibration.isInverted());
    }

    @Test
    public void existingCalibrationIsPreservedInitially() {
        BatteryCurrent.SignCalibration calibration =
                new BatteryCurrent.SignCalibration(true);

        assertTrue(calibration.isInverted());
    }

    @Test
    public void sysfsUnitConversionRemainsUnchanged() {
        assertEquals(1250.0,
                BatteryCurrent.sysfsMicroampsToMilliamps(1250000L), 0.0001);
        assertEquals(-850.0,
                BatteryCurrent.sysfsMicroampsToMilliamps(-850000L), 0.0001);
    }

    @Test
    public void legacyCalibrationMigratesToBothIndependentSources() {
        FakeSharedPreferences preferences = new FakeSharedPreferences();
        preferences.edit().putBoolean("current_inverted", true).apply();

        new BatteryCurrent(preferences, true);

        assertTrue(preferences.getBoolean(
                "battery_manager_current_inverted", false));
        assertTrue(preferences.getBoolean("sysfs_current_inverted", false));
    }

    @Test
    public void partialMigrationPreservesExistingSourceCalibration() {
        FakeSharedPreferences preferences = new FakeSharedPreferences();
        preferences.edit()
                .putBoolean("current_inverted", true)
                .putBoolean("battery_manager_current_inverted", false)
                .apply();

        new BatteryCurrent(preferences, true);

        assertFalse(preferences.getBoolean(
                "battery_manager_current_inverted", true));
        assertTrue(preferences.getBoolean("sysfs_current_inverted", false));
    }

    @Test
    public void batteryManagerCalibrationPersistsAcrossInstances() {
        FakeSharedPreferences preferences = new FakeSharedPreferences();
        BatteryCurrent first = new BatteryCurrent(preferences, true);

        for (int i = 0; i < 4; i++) {
            first.toMilliamps(500, true);
        }

        assertTrue(preferences.getBoolean(
                "battery_manager_current_inverted", false));

        BatteryCurrent restored = new BatteryCurrent(preferences, true);
        assertEquals(-500.0, restored.toMilliamps(500, true), 0.0001);
    }

    @Test
    public void sysfsCalibrationPersistsIndependentlyAcrossInstances() {
        FakeSharedPreferences preferences = new FakeSharedPreferences();
        BatteryCurrent first = new BatteryCurrent(preferences, true);

        for (int i = 0; i < 4; i++) {
            first.toMilliampsFromSysfs(500000, true);
        }

        assertTrue(preferences.getBoolean("sysfs_current_inverted", false));
        assertFalse(preferences.getBoolean(
                "battery_manager_current_inverted", false));

        BatteryCurrent restored = new BatteryCurrent(preferences, true);
        assertEquals(-500.0,
                restored.toMilliampsFromSysfs(500000, true), 0.0001);
        assertFalse(preferences.getBoolean(
                "battery_manager_current_inverted", false));
    }

    @Test
    public void apiAndSysfsUnitEvidenceRemainIndependent() {
        BatteryCurrent c = new BatteryCurrent(new FakeSharedPreferences(), false);
        c.toMilliamps(-400000, true, -1, 0, () -> Long.MIN_VALUE);
        for (long t = 0; t <= 120000; t += 5000) {
            final long q = 5_000_000 - Math.round(400 * t / 3600.0);
            c.toMilliampsFromSysfs(-400, true, -1, t, () -> q);
            c.toMilliamps(-400000, true, -1, t, () -> Long.MIN_VALUE);
        }
        assertEquals(-400.0, c.toMilliampsFromSysfs(-400, true, -1, 125000, () -> 4986111), 0.001);
        assertEquals(-0.4, c.toMilliamps(-400, true, -1, 125000, () -> Long.MIN_VALUE), 0.001);
        c.resetSysfsUnits();
        assertTrue(c.sysfsUnitConfirmed());
        assertEquals(-400, c.toMilliampsFromSysfs(-400, true, -1, 130000, () -> Long.MIN_VALUE), 0.001);
    }

    @Test
    public void manualOverridesAreIndependentAndPersistAcrossInstances() {
        FakeSharedPreferences prefs = new FakeSharedPreferences();
        BatteryCurrent current = new BatteryCurrent(prefs, false);
        prefs.edit().putInt(BatteryCurrent.API_UNIT, BatteryCurrent.MA).apply();
        assertEquals(-425.0, current.toMilliamps(-425, true, -1, 0, () -> Long.MIN_VALUE), 0.001);
        assertEquals(-0.425, current.toMilliampsFromSysfs(-425, true, -1, 0, () -> Long.MIN_VALUE), 0.001);
        prefs.edit().putInt(BatteryCurrent.SYSFS_UNIT, BatteryCurrent.MA).apply();
        current = new BatteryCurrent(prefs, false);
        assertEquals(-425.0, current.toMilliampsFromSysfs(-425, true, -1, 0, () -> Long.MIN_VALUE), 0.001);
        assertTrue(current.sysfsUnitConfirmed());
        assertTrue(current.unitDiagnostics().contains("Milliamps (mA) (manual)"));
        current.resetUnitEvidence();
        assertEquals(-425.0, current.toMilliampsFromSysfs(-425, true, -1, 180000, () -> Long.MIN_VALUE), 0.001);
        prefs.edit().putInt(BatteryCurrent.SYSFS_UNIT, BatteryCurrent.AUTO).apply();
        assertEquals(-0.425, current.toMilliampsFromSysfs(-425, true, -1, 181000, () -> Long.MIN_VALUE), 0.001);
        assertFalse(current.sysfsUnitConfirmed());
    }

    @Test
    public void manualMicroampsOverridesManufacturerDefaultAndRejectsBadMa() {
        FakeSharedPreferences prefs = new FakeSharedPreferences();
        BatteryCurrent current = new BatteryCurrent(prefs, true);
        prefs.edit().putInt(BatteryCurrent.API_UNIT, BatteryCurrent.UA).apply();
        assertEquals(-0.425, current.toMilliamps(-425, true, -1, 0, () -> Long.MIN_VALUE), 0.001);
        prefs.edit().putInt(BatteryCurrent.API_UNIT, BatteryCurrent.MA).apply();
        assertTrue(Double.isNaN(current.toMilliamps(-425000, true, -1, 1000, () -> Long.MIN_VALUE)));
        assertTrue(Double.isNaN(BatteryCurrent.explicitMilliamps(Long.MIN_VALUE, BatteryCurrent.MA)));
        assertEquals(0.0, BatteryCurrent.explicitMilliamps(0, BatteryCurrent.MA), 0.001);
        assertEquals(1.784575, MonitoringEngine.calculatePowerWatts(425, 4.199, true), 0.000001);
    }

    @Test
    public void verifiedOnePlusDeviceDefaultIsNarrowlyScoped() {
        assertTrue(BatteryCurrent.knownMilliampDevice("OnePlus", "CPH2645", 35));
        assertFalse(BatteryCurrent.knownMilliampDevice("OnePlus", "CPH2645", 36));
        assertFalse(BatteryCurrent.knownMilliampDevice("OnePlus", "CPH2647", 35));
        assertFalse(BatteryCurrent.knownMilliampDevice("Xiaomi", "CPH2645", 35));
        assertFalse(BatteryCurrent.knownMilliampDevice(null, null, 35));
    }

    @Test
    public void deviceDefaultWorksImmediatelyButStrongMicroampEvidenceWins() {
        FakeSharedPreferences prefs = new FakeSharedPreferences();
        BatteryCurrent current = new BatteryCurrent(prefs, true, true);
        assertEquals(-425.0, current.toMilliamps(-425, true, -1, 0, () -> Long.MIN_VALUE), 0.001);
        assertEquals(-425.0, current.toMilliampsFromSysfs(-425, true, -1, 0, () -> Long.MIN_VALUE), 0.001);
        assertTrue(current.unitDiagnostics().contains("mA (device compatibility default)"));
        assertEquals(-425.0, current.toMilliamps(-425000, true, -1, 5000, () -> Long.MIN_VALUE), 0.001);
        assertEquals(-425, current.toMilliamps(-425, true, -1, 10000, () -> Long.MIN_VALUE), 0.001);
        assertFalse(current.apiUnitConfirmed());
        assertEquals(-425.0, current.toMilliampsFromSysfs(-425, true, -1, 10000, () -> Long.MIN_VALUE), 0.001);
        prefs.edit().putInt(BatteryCurrent.SYSFS_UNIT, BatteryCurrent.UA).apply();
        assertEquals(-0.425, current.toMilliampsFromSysfs(-425, true, -1, 15000, () -> Long.MIN_VALUE), 0.001);
    }

    @Test
    public void savedCompatibilitySurvivesRestartAndCanBeOverriddenByStrongEvidence() {
        FakeSharedPreferences prefs = new FakeSharedPreferences();
        BatteryCurrent first = new BatteryCurrent(prefs, true);
        for(long t=0;t<=10000;t+=5000)
            first.toMilliamps(-400,true,-1,t,()->{throw new AssertionError();});
        assertTrue(first.apiUnitConfirmed());
        assertTrue(BatteryCurrent.savedCompatibility(prefs,BatteryCurrent.API_DETECTED));
        assertFalse(first.sysfsUnitConfirmed());
        BatteryCurrent restored = new BatteryCurrent(prefs,true);
        assertEquals(-400,restored.toMilliamps(-400,true,-1,0,()->{throw new AssertionError();}),0);
        for(long t=5000;t<=25000;t+=5000)
            restored.toMilliamps(-400000,true,-1,t,()->{throw new AssertionError();});
        assertEquals(BatteryCurrent.UA,BatteryCurrent.selectedUnit(prefs,BatteryCurrent.API_DETECTED));
        assertFalse(BatteryCurrent.savedCompatibility(prefs,BatteryCurrent.API_DETECTED));
        BatteryCurrent.clearAutomaticCalibration(prefs);
        assertFalse(restored.apiUnitConfirmed());
        assertFalse(prefs.contains(BatteryCurrent.compatibilityKey(BatteryCurrent.API_DETECTED)));
    }

    @Test
    public void confirmedUnitsSurviveNewReaderAndExplicitReset() {
        FakeSharedPreferences prefs = new FakeSharedPreferences();
        BatteryCurrent first = new BatteryCurrent(prefs, false);
        for(long t=0;t<=10000;t+=5000)
            first.toMilliamps(-400000,true,-1,t,()->Long.MIN_VALUE);
        for (long t = 0; t <= 120000; t += 5000) {
            final long q = 5_000_000 - Math.round(400 * t / 3600.0);
            first.toMilliampsFromSysfs(-400, true, -1, t, () -> q);
        }
        BatteryCurrent restored = new BatteryCurrent(prefs, false);
        assertEquals(-0.4, restored.toMilliamps(-400, true, -1, 0,
                () -> { throw new AssertionError(); }), 0.001);
        assertEquals(400, restored.toMilliampsFromSysfs(400, false, 1, 0,
                () -> { throw new AssertionError(); }), 0.001);
        restored.resetUnitEvidence();
        assertEquals(-400, restored.toMilliampsFromSysfs(-400, true, -1, 300000,
                () -> { throw new AssertionError(); }), 0.001);
        assertTrue(Double.isNaN(restored.toMilliampsFromSysfs(-400000, true, -1, 305000,
                () -> { throw new AssertionError(); })));
        BatteryCurrent.clearAutomaticCalibration(prefs);
        assertEquals(-0.4, restored.toMilliampsFromSysfs(-400, true, -1, 310000,
                () -> Long.MIN_VALUE), 0.001);
        assertFalse(restored.sysfsUnitConfirmed());
    }

    private static final class FakeSharedPreferences implements SharedPreferences {
        private final Map<String, Object> values = new HashMap<>();

        @Override
        public Map<String, ?> getAll() {
            return Collections.unmodifiableMap(new HashMap<>(values));
        }

        @Override
        public String getString(String key, String defaultValue) {
            Object value = values.get(key);
            return value instanceof String ? (String) value : defaultValue;
        }

        @SuppressWarnings("unchecked")
        @Override
        public Set<String> getStringSet(String key, Set<String> defaultValue) {
            Object value = values.get(key);
            return value instanceof Set ? (Set<String>) value : defaultValue;
        }

        @Override
        public int getInt(String key, int defaultValue) {
            Object value = values.get(key);
            return value instanceof Integer ? (Integer) value : defaultValue;
        }

        @Override
        public long getLong(String key, long defaultValue) {
            Object value = values.get(key);
            return value instanceof Long ? (Long) value : defaultValue;
        }

        @Override
        public float getFloat(String key, float defaultValue) {
            Object value = values.get(key);
            return value instanceof Float ? (Float) value : defaultValue;
        }

        @Override
        public boolean getBoolean(String key, boolean defaultValue) {
            Object value = values.get(key);
            return value instanceof Boolean ? (Boolean) value : defaultValue;
        }

        @Override
        public boolean contains(String key) {
            return values.containsKey(key);
        }

        @Override
        public Editor edit() {
            return new FakeEditor();
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {
        }

        @Override
        public void unregisterOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {
        }

        private final class FakeEditor implements Editor {
            private final Map<String, Object> updates = new HashMap<>();
            private boolean clear;

            @Override
            public Editor putString(String key, String value) {
                updates.put(key, value);
                return this;
            }

            @Override
            public Editor putStringSet(String key, Set<String> value) {
                updates.put(key, value);
                return this;
            }

            @Override
            public Editor putInt(String key, int value) {
                updates.put(key, value);
                return this;
            }

            @Override
            public Editor putLong(String key, long value) {
                updates.put(key, value);
                return this;
            }

            @Override
            public Editor putFloat(String key, float value) {
                updates.put(key, value);
                return this;
            }

            @Override
            public Editor putBoolean(String key, boolean value) {
                updates.put(key, value);
                return this;
            }

            @Override
            public Editor remove(String key) {
                updates.put(key, this);
                return this;
            }

            @Override
            public Editor clear() {
                clear = true;
                return this;
            }

            @Override
            public boolean commit() {
                apply();
                return true;
            }

            @Override
            public void apply() {
                if (clear) {
                    values.clear();
                }
                for (Map.Entry<String, Object> entry : updates.entrySet()) {
                    if (entry.getValue() == this) {
                        values.remove(entry.getKey());
                    } else {
                        values.put(entry.getKey(), entry.getValue());
                    }
                }
            }
        }
    }

}

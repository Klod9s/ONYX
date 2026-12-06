
package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * Converts battery current to mA using one convention:
 * negative = discharging, positive = charging.
 * BatteryManager and sysfs maintain independent sign calibration.
 */
public final class BatteryCurrent {

    private static final String PREFS = "battery_calibration";
    static final String API_UNIT = "battery_manager_unit_override";
    static final String SYSFS_UNIT = "sysfs_unit_override";
    static final int AUTO = 0, UA = 1000, MA = 1;
    private int apiOverride = AUTO, sysfsOverride = AUTO;
    private static final String KEY_BATTERY_MANAGER_INVERTED =
            "battery_manager_current_inverted";
    private static final String KEY_SYSFS_INVERTED =
            "sysfs_current_inverted";

    private static final double MIN_LEARN_MA = 150;
    private static final int VOTES_NEEDED = 4;

    private final SharedPreferences prefs;
    private final boolean rawInMilliamps;
    private final boolean sysfsDefaultMa;

    private final SignCalibration batteryManagerCalibration;
    private final SignCalibration sysfsCalibration;
    private final CurrentUnitCalibration apiUnits = new CurrentUnitCalibration();
    private final CurrentUnitCalibration sysfsUnits = new CurrentUnitCalibration();

    public BatteryCurrent(Context context) {
        this(getPreferences(context),
                manufacturerUsesMilliamps() || knownMilliampDevice(Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT),
                knownMilliampDevice(Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT));
    }

    // Package-private injection keeps persistence behavior testable without
    // requiring an Android runtime or adding a test-only dependency.
    BatteryCurrent(SharedPreferences preferences, boolean rawInMilliamps) {
        this(preferences, rawInMilliamps, false);
    }

    BatteryCurrent(SharedPreferences preferences, boolean rawInMilliamps, boolean sysfsDefaultMa) {
        prefs = preferences;
        this.rawInMilliamps = rawInMilliamps;
        this.sysfsDefaultMa = sysfsDefaultMa;

        // Migrate the previous shared calibration to both sources.
        boolean legacyInverted = prefs.getBoolean("current_inverted", false);

        boolean hasBatteryManagerCalibration =
                prefs.contains(KEY_BATTERY_MANAGER_INVERTED);
        boolean hasSysfsCalibration = prefs.contains(KEY_SYSFS_INVERTED);

        boolean batteryManagerInverted = prefs.getBoolean(
                KEY_BATTERY_MANAGER_INVERTED, legacyInverted);
        boolean sysfsInverted = prefs.getBoolean(
                KEY_SYSFS_INVERTED, legacyInverted);

        batteryManagerCalibration = new SignCalibration(batteryManagerInverted);
        sysfsCalibration = new SignCalibration(sysfsInverted);

        if (!hasBatteryManagerCalibration || !hasSysfsCalibration) {
            prefs.edit()
                    .putBoolean(KEY_BATTERY_MANAGER_INVERTED, batteryManagerInverted)
                    .putBoolean(KEY_SYSFS_INVERTED, sysfsInverted)
                    .apply();
        }
    }

    static SharedPreferences getPreferences(Context context) {
        Context appContext = context.getApplicationContext();
        return appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean manufacturerUsesMilliamps() {
        return Build.MANUFACTURER != null
                && Build.MANUFACTURER.toLowerCase(java.util.Locale.ROOT)
                .contains("honor");
    }

    // Confirmed by a real CPH2645 Android 15 report and manual mA test.
    // A default, not a forced override: large raw readings and charge-counter
    // evidence can still establish microamps. Other models/OS versions learn normally.
    static boolean knownMilliampDevice(String manufacturer, String model, int sdk) {
        return "oneplus".equalsIgnoreCase(manufacturer)
                && "CPH2645".equalsIgnoreCase(model) && sdk == 35;
    }

    private static double defaultConversion(long raw, boolean defaultMa) {
        if (!BatteryReadPolicy.validCurrent(raw)) return Double.NaN;
        return defaultMa && Math.abs(raw) <= 20000 ? raw : raw / 1000.0;
    }

    static int selectedUnit(SharedPreferences prefs, String key) {
        int value = prefs.getInt(key, AUTO);
        return value == MA || value == UA ? value : AUTO;
    }

    static String unitLabel(int unit) {
        return unit == MA ? "Milliamps (mA)" : unit == UA ? "Microamps (µA)" : "Automatic";
    }

    synchronized int apiUnitPreference() { return selectedUnit(prefs, API_UNIT); }

    private void refreshOverrides() {
        int api = selectedUnit(prefs, API_UNIT);
        int sysfs = selectedUnit(prefs, SYSFS_UNIT);
        if (api != apiOverride) {
            apiOverride = api;
            apiUnits.reset();
            batteryManagerCalibration.resetVotes();
        }
        if (sysfs != sysfsOverride) {
            sysfsOverride = sysfs;
            sysfsUnits.reset();
            sysfsCalibration.resetVotes();
        }
    }

    // Explicit mA must not turn a normal microamp reading into hundreds of amps.
    // Invalid forced-unit readings are unavailable, not silently reinterpreted.
    static double explicitMilliamps(long raw, int unit) {
        if (!BatteryReadPolicy.validCurrent(raw)) return Double.NaN;
        if (unit == MA) return Math.abs(raw) <= 20000 ? raw : Double.NaN;
        return raw / 1000.0;
    }

    /** raw = BATTERY_PROPERTY_CURRENT_NOW. Returns mA. */
    public synchronized double toMilliamps(long raw, boolean unplugged) {
        refreshOverrides();
        return calibrateApiSign(apiOverride == AUTO
                ? defaultConversion(raw, rawInMilliamps)
                : explicitMilliamps(raw, apiOverride), unplugged);
    }

    synchronized double toMilliamps(long raw, boolean unplugged, int flow, long now,
                                    java.util.function.LongSupplier counter) {
        refreshOverrides();
        return calibrateApiSign(apiOverride == AUTO
                ? apiUnits.convert(raw, rawInMilliamps, flow, now, counter)
                : explicitMilliamps(raw, apiOverride), unplugged);
    }

    private double calibrateApiSign(double ma, boolean unplugged) {
        boolean before = batteryManagerCalibration.isInverted();

        batteryManagerCalibration.addSample(ma, unplugged);

        if (before != batteryManagerCalibration.isInverted()) {
            prefs.edit().putBoolean(
                    KEY_BATTERY_MANAGER_INVERTED,
                    batteryManagerCalibration.isInverted()).apply();
        }

        return batteryManagerCalibration.isInverted() ? -ma : ma;
    }

    /** Linux power_supply current_now is reported in microamps. */
    public synchronized double toMilliampsFromSysfs(
            long rawMicroamps, boolean unplugged) {
        refreshOverrides();
        return calibrateSysfsSign(sysfsOverride == AUTO ? defaultConversion(rawMicroamps, sysfsDefaultMa)
                : explicitMilliamps(rawMicroamps, sysfsOverride), unplugged);
    }

    synchronized double toMilliampsFromSysfs(long raw, boolean unplugged, int flow, long now,
                                             java.util.function.LongSupplier counter) {
        refreshOverrides();
        return calibrateSysfsSign(sysfsOverride == AUTO
                ? sysfsUnits.convert(raw, sysfsDefaultMa, flow, now, counter)
                : explicitMilliamps(raw, sysfsOverride), unplugged);
    }

    synchronized boolean sysfsUnitConfirmed() {
        refreshOverrides();
        return sysfsOverride != AUTO || sysfsUnits.confirmed();
    }

    synchronized void resetApiUnits() { apiUnits.reset(); }
    synchronized void resetSysfsUnits() { sysfsUnits.reset(); }
    synchronized void resetUnitEvidence() { apiUnits.reset(); sysfsUnits.reset(); }

    synchronized String unitDiagnostics() {
        refreshOverrides();
        return "BatteryManager units: " + (apiOverride == AUTO ? apiUnits.description(rawInMilliamps)
                : unitLabel(apiOverride) + " (manual)")
                + "\nSysfs units: " + (sysfsOverride == AUTO ? sysfsUnits.description(sysfsDefaultMa)
                : unitLabel(sysfsOverride) + " (manual)");
    }

    private double calibrateSysfsSign(double ma, boolean unplugged) {
        boolean before = sysfsCalibration.isInverted();

        sysfsCalibration.addSample(ma, unplugged);

        if (before != sysfsCalibration.isInverted()) {
            prefs.edit().putBoolean(
                    KEY_SYSFS_INVERTED,
                    sysfsCalibration.isInverted()).apply();
        }

        return sysfsCalibration.isInverted() ? -ma : ma;
    }

    static double sysfsMicroampsToMilliamps(long rawMicroamps) {
        return rawMicroamps / 1000.0;
    }

    static final class SignCalibration {
        private boolean inverted;
        private int lastVote = -1;
        private int voteCount;

        SignCalibration(boolean initiallyInverted) {
            inverted = initiallyInverted;
        }

        boolean isInverted() {
            return inverted;
        }

        void resetVotes() {
            lastVote = -1;
            voteCount = 0;
        }

        void addSample(double ma, boolean unplugged) {
            if (unplugged && Double.isFinite(ma)
                    && Math.abs(ma) >= MIN_LEARN_MA) {
                int vote = ma > 0 ? 1 : 0;

                if (vote == lastVote) {
                    voteCount++;
                } else {
                    lastVote = vote;
                    voteCount = 1;
                }

                if (voteCount >= VOTES_NEEDED) {
                    inverted = vote == 1;
                }
            } else {
                lastVote = -1;
                voteCount = 0;
            }
        }
    }
}

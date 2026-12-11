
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
    static final String API_DETECTED = "battery_manager_detected_unit";
    static final String SYSFS_DETECTED = "sysfs_detected_unit";
    private static final String UNIT_FIRMWARE = "unit_calibration_fingerprint";
    private static final String UNIT_ALGORITHM = "unit_calibration_algorithm";
    private static final int CALIBRATION_VERSION = 3;
    static String inferenceKey(String detectedKey) { return detectedKey + "_power_inferred"; }
    static boolean powerInferred(SharedPreferences prefs, String key) {
        return selectedUnit(prefs,key) != AUTO && prefs.getBoolean(inferenceKey(key),false);
    }
    private void restoreUnit(CurrentUnitCalibration calibration,String key) {
        calibration.restore(selectedUnit(prefs,key),powerInferred(prefs,key));
    }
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
    private static BatteryCurrent shared;
    private long lastTimedApi = -1, lastTimedSysfs = -1;

    // Production monitoring and setup share in-memory evidence and persisted units.
    static synchronized BatteryCurrent shared(Context context) {
        if (shared == null) shared = new BatteryCurrent(context.getApplicationContext());
        return shared;
    }

    synchronized boolean recentApiObservation(long now) {
        return recentlyObserved(lastTimedApi,now,400);
    }
    synchronized boolean recentSysfsObservation(long now) {
        return recentlyObserved(lastTimedSysfs,now,400);
    }
    private static boolean recentlyObserved(long at,long now,long interval) {
        return at >= 0 && now >= at && now-at < interval;
    }
    static boolean recent(long at,long now) {
        return at >= 0 && now >= at && now - at < 4000;
    }

    synchronized int apiConversionUnit() {
        int selected = selectedUnit(prefs, API_UNIT);
        return selected != AUTO ? selected : selectedUnit(prefs, API_DETECTED);
    }

    // Recheck after I/O in case a live reader supplied evidence meanwhile.
    synchronized void learnStartupApi(long raw,boolean unplugged,int flow,long now,double volts,
            java.util.function.LongSupplier counter) {
        if (!apiUnitConfirmed() && !recentApiObservation(now))
            toMilliamps(raw,unplugged,flow,now,volts,counter);
    }
    synchronized void learnStartupSysfs(long raw,boolean unplugged,int flow,long now,double volts,
            java.util.function.LongSupplier counter) {
        if (!sysfsUnitConfirmed() && !recentSysfsObservation(now))
            toMilliampsFromSysfs(raw,unplugged,flow,now,volts,counter);
    }

    public BatteryCurrent(Context context) {
        this(firmwarePreferences(context),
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
        apiOverride = selectedUnit(prefs, API_UNIT);
        sysfsOverride = selectedUnit(prefs, SYSFS_UNIT);
        restoreUnit(apiUnits, API_DETECTED);
        restoreUnit(sysfsUnits, SYSFS_DETECTED);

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

    private static SharedPreferences firmwarePreferences(Context context) {
        SharedPreferences prefs = getPreferences(context);
        String fingerprint = Build.FINGERPRINT;
        if (prefs.getInt(UNIT_ALGORITHM, 0) != CALIBRATION_VERSION
                || fingerprint != null && !fingerprint.equals(prefs.getString(UNIT_FIRMWARE, ""))) {
            prefs.edit().remove(API_DETECTED).remove(SYSFS_DETECTED)
                    .remove(inferenceKey(API_DETECTED)).remove(inferenceKey(SYSFS_DETECTED))
                    .putString(UNIT_FIRMWARE, fingerprint)
                    .putInt(UNIT_ALGORITHM, CALIBRATION_VERSION).apply();
        }
        return prefs;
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
            restoreUnit(apiUnits, API_DETECTED);
            batteryManagerCalibration.resetVotes();
        }
        if (sysfs != sysfsOverride) {
            sysfsOverride = sysfs;
            restoreUnit(sysfsUnits, SYSFS_DETECTED);
            sysfsCalibration.resetVotes();
        }
    }

    private double autoConvert(CurrentUnitCalibration calibration, String key,
                               long raw, boolean defaultMa, int flow, long now,
                               java.util.function.LongSupplier counter) {
        return autoConvert(calibration,key,raw,defaultMa,flow,now,Double.NaN,counter,false);
    }

    private double autoConvert(CurrentUnitCalibration calibration,String key,long raw,
            boolean defaultMa,int flow,long now,double volts,
            java.util.function.LongSupplier counter,boolean usePowerWindow) {
        int saved = selectedUnit(prefs,key);
        if (saved != calibration.confirmedUnit()) restoreUnit(calibration,key);
        double result = usePowerWindow ? calibration.convert(raw,defaultMa,flow,now,volts,counter)
                : calibration.convert(raw,defaultMa,flow,now,counter);
        int detected = calibration.confirmedUnit();
        if (detected != AUTO && detected != saved) {
            prefs.edit().putInt(key,detected)
                    .putBoolean(inferenceKey(key),calibration.powerInferred()).apply();
        }
        return result;
    }

    private double autoWithoutCounter(CurrentUnitCalibration calibration, String key,
                                      long raw, boolean defaultMa) {
        int saved = selectedUnit(prefs, key);
        if (saved != AUTO) return explicitMilliamps(raw, saved);
        // Untimed diagnostics can convert a large sample but cannot confirm
        // consecutive independent observations or persist a new unit.
        if (BatteryReadPolicy.validCurrent(raw) && Math.abs((double) raw) > 20000)
            return explicitMilliamps(raw, UA);
        return defaultConversion(raw, defaultMa);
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
                ? autoWithoutCounter(apiUnits, API_DETECTED, raw, rawInMilliamps)
                : explicitMilliamps(raw, apiOverride), unplugged);
    }

    synchronized double toMilliamps(long raw, boolean unplugged, int flow, long now,
                                    java.util.function.LongSupplier counter) {
        refreshOverrides();
        if (BatteryReadPolicy.validCurrent(raw)) lastTimedApi = now;
        return calibrateApiSign(apiOverride == AUTO
                ? autoConvert(apiUnits, API_DETECTED, raw, rawInMilliamps, flow, now, counter)
                : explicitMilliamps(raw, apiOverride), unplugged);
    }

    synchronized double toMilliamps(long raw,boolean unplugged,int flow,long now,double volts,
                                    java.util.function.LongSupplier counter) {
        refreshOverrides();
        if (BatteryReadPolicy.validCurrent(raw)) lastTimedApi=now;
        return calibrateApiSign(apiOverride == AUTO
                ? autoConvert(apiUnits,API_DETECTED,raw,rawInMilliamps,flow,now,volts,counter,true)
                : explicitMilliamps(raw,apiOverride),unplugged);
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
        return calibrateSysfsSign(sysfsOverride == AUTO ? autoWithoutCounter(sysfsUnits, SYSFS_DETECTED, rawMicroamps, sysfsDefaultMa)
                : explicitMilliamps(rawMicroamps, sysfsOverride), unplugged);
    }

    synchronized double toMilliampsFromSysfs(long raw, boolean unplugged, int flow, long now,
                                             java.util.function.LongSupplier counter) {
        refreshOverrides();
        if (BatteryReadPolicy.validCurrent(raw)) lastTimedSysfs = now;
        return calibrateSysfsSign(sysfsOverride == AUTO
                ? autoConvert(sysfsUnits, SYSFS_DETECTED, raw, sysfsDefaultMa, flow, now, counter)
                : explicitMilliamps(raw, sysfsOverride), unplugged);
    }

    synchronized double toMilliampsFromSysfs(long raw,boolean unplugged,int flow,long now,double volts,
                                    java.util.function.LongSupplier counter) {
        refreshOverrides();
        if (BatteryReadPolicy.validCurrent(raw)) lastTimedSysfs=now;
        return calibrateSysfsSign(sysfsOverride == AUTO
                ? autoConvert(sysfsUnits,SYSFS_DETECTED,raw,sysfsDefaultMa,flow,now,volts,counter,true)
                : explicitMilliamps(raw,sysfsOverride),unplugged);
    }

    synchronized boolean apiUnitConfirmed() {
        refreshOverrides();
        return apiOverride != AUTO || selectedUnit(prefs, API_DETECTED) != AUTO;
    }

    synchronized boolean sysfsUnitConfirmed() {
        refreshOverrides();
        return sysfsOverride != AUTO || selectedUnit(prefs, SYSFS_DETECTED) != AUTO;
    }

    synchronized void resetApiUnits() { apiUnits.resetEvidence(); }
    synchronized void resetSysfsUnits() { sysfsUnits.resetEvidence(); }
    synchronized void resetUnitEvidence() { apiUnits.resetEvidence(); sysfsUnits.resetEvidence(); }

    static void clearAutomaticCalibration(SharedPreferences prefs) {
        prefs.edit().remove(API_DETECTED).remove(SYSFS_DETECTED)
                .remove(inferenceKey(API_DETECTED)).remove(inferenceKey(SYSFS_DETECTED)).apply();
    }

    synchronized String unitDiagnostics() {
        refreshOverrides();
        int savedApi = selectedUnit(prefs, API_DETECTED);
        int savedSysfs = selectedUnit(prefs, SYSFS_DETECTED);
        if (apiUnits.confirmedUnit() != savedApi) restoreUnit(apiUnits,API_DETECTED);
        if (sysfsUnits.confirmedUnit() != savedSysfs) restoreUnit(sysfsUnits,SYSFS_DETECTED);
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

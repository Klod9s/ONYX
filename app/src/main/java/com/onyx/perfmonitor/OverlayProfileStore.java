package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Independent, atomic per-package overlay settings; never writes global settings. */
final class OverlayProfileStore {
    private static final String PREFS = "overlay_profiles";
    private static final String COUNT = "__count";
    static final String FONT = "overlay_font";
    static final String RAM_GB = "overlay_ram_gb";
    static final String AUTO = "auto_start_overlay", KEEP = "auto_keep_running";
    static final String[] EXTRA = {AUTO, KEEP};
    private static final String PAUSED = "__automation_paused";
    private static volatile boolean armed;

    static void pauseAutomation(Context context) {
        armed = false;
        prefs(context).edit().putBoolean(PAUSED, true).apply();
    }

    static boolean watchEnabled(Context context) {
        return !prefs(context).getBoolean(PAUSED, false) && hasAutomation(context)
                && android.provider.Settings.canDrawOverlays(context);
    }

    static boolean armed() { return armed; }

    static void syncAutomation(android.app.Activity activity) {
        SharedPreferences profiles = prefs(activity);
        if (profiles.getBoolean(PAUSED, false)) profiles.edit().remove(PAUSED).apply();
        boolean previous = armed;
        armed = hasAutomation(activity);
        if (!armed && !previous) return;
        if (armed && !android.provider.Settings.canDrawOverlays(activity)) {
            if (!previous) android.widget.Toast.makeText(activity,
                    "Allow ONYX to display over other apps to use auto-start", android.widget.Toast.LENGTH_LONG).show();
            armed = false;
            if (!FloatingFpsService.isServiceAlive()) return;
        }
        android.content.Intent intent = new android.content.Intent(activity, FloatingFpsService.class)
                .setAction(FloatingFpsService.ACTION_WATCH);
        OverlayDisplayTarget.putActivityHint(activity, intent);
        try {
            activity.startForegroundService(intent);
        } catch (RuntimeException error) {
            android.widget.Toast.makeText(activity, "Unable to start the app listener",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    static boolean hasAutomation(Context context) {
        if (android.os.Build.VERSION.SDK_INT < 31 || !hasProfiles(context)) return false;
        SharedPreferences settings = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
        if (!settings.getBoolean(StructuredForegroundQuery.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED)
                || !settings.getBoolean(StructuredForegroundQuery.EVENT_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED)
                || !settings.getBoolean(StructuredForegroundQuery.EAGER_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED))
            return false;
        for (String pkg : prefs(context).getAll().keySet()) {
            if (!validPackage(pkg)) continue;
            Config profile = resolve(context, pkg);
            if (!profile.hidden && profile.getBoolean(AUTO, false)) return true;
        }
        return false;
    }

    static final String CUSTOM_OPACITY_OVERRIDE = "custom_background_opacity_override";
    static final String LOCKED = "overlay_locked";
    static final String PORTRAIT_POSITION = "overlay_position_portrait";
    static final String LANDSCAPE_POSITION = "overlay_position_landscape";
    static final String EXTERNAL_PORTRAIT_POSITION = "overlay_position_external_portrait";
    static final String EXTERNAL_LANDSCAPE_POSITION = "overlay_position_external_landscape";
    static final String[] POSITION_KEYS = {PORTRAIT_POSITION, LANDSCAPE_POSITION,
            EXTERNAL_PORTRAIT_POSITION, EXTERNAL_LANDSCAPE_POSITION};
    static final String RESET_POSITION = "reset_position";

    static String positionKey(boolean external, boolean landscape) {
        return external ? (landscape ? EXTERNAL_LANDSCAPE_POSITION : EXTERNAL_PORTRAIT_POSITION)
                : (landscape ? LANDSCAPE_POSITION : PORTRAIT_POSITION);
    }

    static boolean isPositionKey(String key) {
        for (String candidate : POSITION_KEYS) if (candidate.equals(key)) return true;
        return false;
    }
    private static final java.util.regex.Pattern PACKAGE_PATTERN =
            java.util.regex.Pattern.compile("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+");
    static final String[] BOOLEAN_KEYS = {
            "show_fps", "show_temperature", "show_frame_time_graph", "show_cpu",
            "show_cpu_freq", "show_gpu", "show_gpu_freq", "show_ram"};
    static final String[] LABELS = {
            "Show FPS counter", "Show temperature", "Show frame-time graph", "Show CPU load",
            "Show CPU frequency", "Show GPU load", "Show GPU frequency", "Show RAM usage"};
    static final String[] INT_KEYS = {"overlay_style", "overlay_opacity", "overlay_scale",
            "overlay_accent_color", "overlay_text_color", "overlay_background_color"};
    static final int[] INT_DEFAULTS = {0, 85, 100, 0xff45a8f5, 0xffffffff, 0xff141920};
    private static final Map<String, Cached> CACHE = new ConcurrentHashMap<>();
    private static volatile Config globalConfig;

    private static final class Cached {
        final String raw;
        final Config config;
        Cached(String raw, Config config) {
            this.raw = raw;
            this.config = config;
        }
    }

    static final class Config {
        final boolean hidden;
        final String profilePackage;
        private final SharedPreferences defaults;
        private final Map<String, Object> overrides;

        Config(SharedPreferences defaults, Map<String, Object> overrides, boolean hidden,
               String profilePackage) {
            this.profilePackage = profilePackage;
            this.defaults = defaults;
            this.overrides = overrides;
            this.hidden = hidden;
        }

        boolean getBoolean(String key, boolean fallback) {
            Object value = overrides == null ? null : overrides.get(key);
            if (value instanceof Boolean) return (Boolean) value;
            // An existing profile without a remembered lock starts unlocked,
            // independent of the global overlay's last lock state.
            if ((LOCKED.equals(key) || CUSTOM_OPACITY_OVERRIDE.equals(key)) && !profilePackage.isEmpty()) return false;
            return defaults.getBoolean(key, fallback);
        }

        Boolean fullOpacityOverride() {
            Object value = overrides == null ? null : overrides.get(OverlayInteractionPolicy.FULL_OPACITY);
            return value instanceof Boolean ? (Boolean) value : null;
        }

        int getInt(String key, int fallback) {
            Object value = overrides == null ? null : overrides.get(key);
            return value instanceof Number ? ((Number) value).intValue() : defaults.getInt(key, fallback);
        }

        String getString(String key, String fallback) {
            Object value = overrides == null ? null : overrides.get(key);
            return value instanceof String ? (String) value : defaults.getString(key, fallback);
        }

        int customBackgroundOpacity() {
            return getBoolean(CUSTOM_OPACITY_OVERRIDE, false)
                    ? Math.max(0, Math.min(100, getInt("overlay_opacity", 85))) : -1;
        }

        CustomOverlayLayout customLayout() {
            return CustomOverlayStore.load(defaults, getInt("overlay_style", 0));
        }

        Map<String, Object> copySettings() {
            Map<String, Object> result = new HashMap<>();
            for (String key : BOOLEAN_KEYS) result.put(key, getBoolean(key, true));
            for (int i = 0; i < INT_KEYS.length; i++) {
                result.put(INT_KEYS[i], getInt(INT_KEYS[i], INT_DEFAULTS[i]));
            }
            result.put(FONT, getString(FONT, OverlayFonts.DEFAULT));
            result.put(RAM_GB, getBoolean(RAM_GB, false));
            for (String key : EXTRA) result.put(key, getBoolean(key, false));
            result.put(CUSTOM_OPACITY_OVERRIDE, getBoolean(CUSTOM_OPACITY_OVERRIDE, false));
            Boolean opacityOverride = fullOpacityOverride();
            if (opacityOverride != null) result.put(OverlayInteractionPolicy.FULL_OPACITY, opacityOverride);
            return result;
        }
    }

    private static final ForegroundProfileState FOREGROUND = new ForegroundProfileState();

    static void setForegroundListener(Runnable listener) { FOREGROUND.setListener(listener); }
    static void removeForegroundListener(Runnable listener) { FOREGROUND.removeListener(listener); }
    static void setForegroundConfidenceListener(Runnable listener) { FOREGROUND.setConfidenceListener(listener); }
    static void removeForegroundConfidenceListener(Runnable listener) { FOREGROUND.removeConfidenceListener(listener); }
    static ForegroundProfileState.Snapshot foregroundSnapshot() { return FOREGROUND.snapshot(); }

    private OverlayProfileStore() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean hasProfiles(Context context) {
        return prefs(context).getInt(COUNT, 0) > 0;
    }

    static int count(Context context) {
        return prefs(context).getInt(COUNT, 0);
    }

    static boolean validPackage(String pkg) {
        return pkg != null && PACKAGE_PATTERN.matcher(pkg).matches();
    }

    private static boolean isProfileForeground(String pkg) {
        return validPackage(pkg) && !"com.android.systemui".equals(pkg);
    }

    static void publishForeground(String pkg) {
        // Unknown results and SystemUI retain the last real profile target.
        FOREGROUND.publish(pkg, isProfileForeground(pkg), SystemClock.elapsedRealtime());
    }

    static void clearCache() { CACHE.clear(); globalConfig = null; }

    static void clearForeground() {
        clearForeground(SystemClock.elapsedRealtime());
    }

    static void clearForeground(long now) {
        FOREGROUND.clear(now);
    }

    static String currentPackage() {
        ForegroundProfileState.Snapshot value = FOREGROUND.snapshot();
        return value.timestamp != 0 && SystemClock.elapsedRealtime() - value.timestamp <= 5000
                ? value.pkg : "";
    }

    static String lastConfirmedPackage() {
        return FOREGROUND.snapshot().pkg;
    }

    static Config resolveForeground(Context context, String confirmedPackage) {
        // Keep one profile for appearance, visibility, sampling and interaction
        // while the shade is open or detection is temporarily unavailable.
        // A confirmed real app switch (including an unprofiled app) ends this.
        String target = isProfileForeground(confirmedPackage) ? confirmedPackage : lastConfirmedPackage();
        return resolve(context, target);
    }

    static Config global(Context context) {
        SharedPreferences defaults = context.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE);
        Config cached = globalConfig;
        if (cached != null && cached.defaults == defaults) return cached;
        Config next = new Config(defaults, null, false, "");
        globalConfig = next;
        return next;
    }

    static Config resolve(Context context, String pkg) {
        if (pkg == null || pkg.isEmpty()) return global(context);
        String raw = prefs(context).getString(pkg, null);
        if (raw == null) return global(context);
        Cached cached = CACHE.get(pkg);
        if (cached != null && raw.equals(cached.raw)) return cached.config;
        try {
            JSONObject json = new JSONObject(raw);
            Map<String, Object> values = new HashMap<>();
            for (String key : BOOLEAN_KEYS) {
                if (json.has(key)) values.put(key, json.getBoolean(key));
            }
            for (String key : INT_KEYS) {
                if (json.has(key)) values.put(key, json.getInt(key));
            }
            if (json.has(FONT)) values.put(FONT, json.getString(FONT));
            if (json.has(RAM_GB)) values.put(RAM_GB, json.getBoolean(RAM_GB));
            for (String key : EXTRA) if (json.has(key)) values.put(key, json.getBoolean(key));
            if (json.has(CUSTOM_OPACITY_OVERRIDE)) values.put(CUSTOM_OPACITY_OVERRIDE, json.getBoolean(CUSTOM_OPACITY_OVERRIDE));
            if (json.has(LOCKED)) values.put(LOCKED, json.getBoolean(LOCKED));
            if (json.has(OverlayInteractionPolicy.FULL_OPACITY))
                values.put(OverlayInteractionPolicy.FULL_OPACITY, json.getBoolean(OverlayInteractionPolicy.FULL_OPACITY));
            for (String key : POSITION_KEYS) {
                if (json.has(key)) values.put(key, json.getInt(key));
            }
            Config result = new Config(global(context).defaults, values, json.optBoolean("hidden"), pkg);
            CACHE.put(pkg, new Cached(raw, result));
            return result;
        } catch (Exception ignored) {
            return global(context);
        }
    }

    static List<String> packages(Context context) {
        List<String> packages = new ArrayList<>();
        for (String key : prefs(context).getAll().keySet()) {
            if (validPackage(key)) packages.add(key);
        }
        Collections.sort(packages);
        return packages;
    }

    static synchronized void save(Context context, String pkg, boolean hidden,
                                  Map<String, Object> settings) {
        if (!validPackage(pkg)) throw new IllegalArgumentException("Invalid package");
        SharedPreferences p = prefs(context);
        JSONObject json;
        try {
            json = new JSONObject(p.getString(pkg, "{}"));
        } catch (org.json.JSONException ignored) {
            json = new JSONObject();
        }
        try {
            json.put("hidden", hidden);
            for (String key : BOOLEAN_KEYS) json.put(key, settings.get(key));
            for (String key : INT_KEYS) json.put(key, settings.get(key));
            if (settings.get(FONT) instanceof String) json.put(FONT, settings.get(FONT));
            if (settings.get(RAM_GB) instanceof Boolean) json.put(RAM_GB, settings.get(RAM_GB));
            for (String key : EXTRA) if (settings.get(key) instanceof Boolean) json.put(key, settings.get(key));
            if (settings.get(CUSTOM_OPACITY_OVERRIDE) instanceof Boolean)
                json.put(CUSTOM_OPACITY_OVERRIDE, settings.get(CUSTOM_OPACITY_OVERRIDE));
            if (settings.get(LOCKED) instanceof Boolean) json.put(LOCKED, settings.get(LOCKED));
            else if (!json.has(LOCKED)) json.put(LOCKED, false);
            if (settings.containsKey(OverlayInteractionPolicy.FULL_OPACITY)) {
                Object mode = settings.get(OverlayInteractionPolicy.FULL_OPACITY);
                if (mode instanceof Boolean) json.put(OverlayInteractionPolicy.FULL_OPACITY, mode);
                else json.remove(OverlayInteractionPolicy.FULL_OPACITY);
            }
            if (Boolean.TRUE.equals(settings.get(RESET_POSITION))) {
                for (String key : POSITION_KEYS) json.remove(key);
            }
        } catch (org.json.JSONException e) {
            throw new IllegalArgumentException(e);
        }
        int count = p.getInt(COUNT, 0) + (p.contains(pkg) ? 0 : 1);
        p.edit().putString(pkg, json.toString()).putInt(COUNT, count).apply();
        CACHE.remove(pkg);
    }

    // Interaction changes merge into the latest profile rather than overwriting its settings.
    // A removed profile is never recreated by a delayed drag or notification action.
    static synchronized void saveInteraction(Context context, String pkg, String key, Object value) {
        if (!LOCKED.equals(key) && !isPositionKey(key))
            throw new IllegalArgumentException("Unknown interaction key");
        if (pkg == null || pkg.isEmpty()) {
            SharedPreferences.Editor edit = global(context).defaults.edit();
            if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
            else edit.putInt(key, (Integer) value);
            edit.apply();
            return;
        }
        SharedPreferences p = prefs(context);
        String raw = p.getString(pkg, null);
        if (raw == null) return;
        try {
            JSONObject json = new JSONObject(raw);
            json.put(key, value);
            p.edit().putString(pkg, json.toString()).apply();
            CACHE.remove(pkg);
        } catch (org.json.JSONException ignored) {}
    }

    static void resetGlobalPosition(Context context) {
        SharedPreferences.Editor edit = global(context).defaults.edit();
        for (String key : POSITION_KEYS) edit.remove(key);
        edit.apply();
    }

    /** Preserve all other per-app fields when a custom layout is deleted. */
    static synchronized void replaceLayoutReferences(Context context, int style) {
        SharedPreferences p = prefs(context);
        SharedPreferences.Editor edit = p.edit();
        for (String pkg : packages(context)) {
            try {
                JSONObject json = new JSONObject(p.getString(pkg, "{}"));
                if (json.optInt("overlay_style", -1) != style) continue;
                json.put("overlay_style", 0);
                edit.putString(pkg, json.toString());
                CACHE.remove(pkg);
            } catch (org.json.JSONException ignored) {}
        }
        edit.apply();
    }

    static synchronized void remove(Context context, String pkg) {
        SharedPreferences p = prefs(context);
        if (!validPackage(pkg) || !p.contains(pkg)) return;
        p.edit().remove(pkg).putInt(COUNT, Math.max(0, p.getInt(COUNT, 0) - 1)).apply();
        CACHE.remove(pkg);
    }
}

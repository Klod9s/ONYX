package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.nio.charset.StandardCharsets;

/** Explicit portable settings only; never copies private preference files or device probe state. */
final class AppBackup {
    static final String[] LABELS = {"Appearance preferences", "Custom overlay layouts", "Imported fonts",
            "Per-app overlay profiles", "Data collection and analysis preferences", "Recorded sessions",
            "Monitoring compatibility preferences", "Automatic update preferences"};
    static final int EXPERIMENTAL = 6, UPDATES = 7;
    static final String[] KEYS = {"appearance", "layouts", "fonts", "profiles", "data", "sessions",
            "experimental", "updates"};
    private static final String[] EXPERIMENTAL_BOOL = {
            ExperimentalLatencyTransport.PREF, ExperimentalForegroundTransport.PREF,
            StructuredForegroundQuery.PREF, StructuredForegroundQuery.EVENT_PREF,
            StructuredForegroundQuery.EAGER_PREF};
    private static final long MAX_TOTAL = 256L * 1024 * 1024;
    private static final int MAX_MANIFEST = 8 * 1024 * 1024, MAX_ENTRIES = 1500;
    private static final String[] APP_BOOL = {"allow_animations"};
    private static final String[] DATA_BOOL = {"show_thermal_throttling", "analysis_thermal_visible"};
    // Optional additions keep older backup manifests valid.
    private static final String[] OPTIONAL_DATA_BOOL = {AnalysisDisplayPreferences.EFFICIENCY, AnalysisDisplayPreferences.METADATA, AnalysisDisplayPreferences.FRAMES};
    private static final String[] COLLECT = {
        SessionDataPreferences.FPS, SessionDataPreferences.BATTERY, SessionDataPreferences.CPU,
        SessionDataPreferences.GPU, SessionDataPreferences.RAM, SessionDataPreferences.FPS_VALUE,
        SessionDataPreferences.FRAME_PACING, SessionDataPreferences.FRAME_AVERAGE,
        SessionDataPreferences.FRAME_VARIATION, SessionDataPreferences.FRAME_STUTTERS,
        SessionDataPreferences.FRAME_INTERVALS, SessionDataPreferences.BATTERY_LEVEL,
        SessionDataPreferences.BATTERY_CURRENT, SessionDataPreferences.BATTERY_VOLTAGE,
        SessionDataPreferences.BATTERY_POWER, SessionDataPreferences.BATTERY_DRAIN,
        SessionDataPreferences.BATTERY_TEMP, SessionDataPreferences.CPU_USAGE, SessionDataPreferences.CPU_TEMP,
        SessionDataPreferences.CPU_FREQUENCY, SessionDataPreferences.GPU_USAGE, SessionDataPreferences.GPU_TEMP,
        SessionDataPreferences.GPU_FREQUENCY, SessionDataPreferences.RAM_USAGE, SessionDataPreferences.SOC_TEMP};
    private AppBackup() {}
    static boolean[] dependencies(boolean[] requested) {
        boolean[] b = requested.clone();
        if (b[0] || b[3]) { b[1] = true; b[2] = true; }
        return b;
    }

    private static SharedPreferences app(Context c) { return c.getSharedPreferences("app_settings", Context.MODE_PRIVATE); }
    private static SharedPreferences overlay(Context c) { return c.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE); }
    private static SharedPreferences meta(Context c) { return c.getSharedPreferences("session_meta", Context.MODE_PRIVATE); }
    private static String slotKey(int style) { return "builder_layout_" + (style - CustomOverlayLayout.FIRST_STYLE); }

    private static JSONObject appearance(Context c) throws Exception {
        JSONObject j = new JSONObject(), ui = new JSONObject();
        ui.put("app_accent_color", app(c).getInt("app_accent_color", 0xff45a8f5));
        ui.put(AppUiStyle.PREF, AppUiStyle.selected(c));
        ui.put(AppUiStyle.MINIMAL_LIGHT, AppUiStyle.lightSelected(c));
        for (String key : APP_BOOL) ui.put(key, app(c).getBoolean(key, true));
        j.put("app", ui);
        j.put("overlay", profile(OverlayProfileStore.global(c)));
        j.put(OverlayPolling.GUIDE, overlay(c).getBoolean(OverlayPolling.GUIDE, false));
        j.put(OverlayPolling.PEAK, overlay(c).getBoolean(OverlayPolling.PEAK, false));
        j.put(OverlayInteractionPolicy.FULL_OPACITY, overlay(c).getBoolean(OverlayInteractionPolicy.FULL_OPACITY, false));
        return j;
    }

    private static JSONObject profile(OverlayProfileStore.Config config) throws Exception {
        JSONObject j = new JSONObject();
        for (Map.Entry<String,Object> e : config.copySettings().entrySet()) j.put(e.getKey(), e.getValue());
        j.put("hidden", config.hidden);
        j.put(OverlayProfileStore.LOCKED, config.getBoolean(OverlayProfileStore.LOCKED, false));
        for (String key : OverlayProfileStore.POSITION_KEYS) {
            int v = config.getInt(key, OverlayPosition.UNSET);
            if (OverlayPosition.valid(v)) j.put(key, v);
        }
        return j;
    }

    private static JSONObject data(Context c) throws Exception {
        JSONObject j = new JSONObject(), collection = new JSONObject(), analysis = new JSONObject();
        SharedPreferences sp = SessionDataPreferences.get(c);
        // Preserve absence of legacy overrides, which is meaningful to SessionDataPreferences.
        for (String key : COLLECT) if (sp.contains(key)) collection.put(key, sp.getBoolean(key, true));
        for (String key : DATA_BOOL) analysis.put(key, app(c).getBoolean(key, true));
        for (String key : OPTIONAL_DATA_BOOL) analysis.put(key, app(c).getBoolean(key, true));
        analysis.put(OverlayPolling.ENABLED, app(c).getBoolean(OverlayPolling.ENABLED, false));
        analysis.put(OverlayPolling.INTERVAL, app(c).getInt(OverlayPolling.INTERVAL, 500));
        analysis.put(OverlayPolling.METRICS, app(c).getInt(OverlayPolling.METRICS, 0));
        analysis.put(AnalysisContentBuilder.PREF_CHART_ZOOM, AnalysisContentBuilder.savedChartZoom(c));
        j.put("collection", collection); j.put("analysis", analysis);
        return j;
    }

    static boolean[] defaultSelection() {
        boolean[] selected = new boolean[KEYS.length];
        Arrays.fill(selected, true);
        selected[5] = false; // Recorded sessions remain opt-in.
        return selected;
    }

    private static boolean selected(boolean[] selection, int index) {
        return index < selection.length && selection[index];
    }

    private static SharedPreferences updates(Context c) {
        return c.getSharedPreferences(AboutUpdateCard.PREFS, Context.MODE_PRIVATE);
    }

    static JSONObject experimental(Context c) throws Exception {
        JSONObject result = new JSONObject();
        SharedPreferences preferences = app(c);
        for (String key : EXPERIMENTAL_BOOL)
            result.put(key, preferences.getBoolean(key, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        return result;
    }

    static void export(Context c, OutputStream out, boolean[] requested, List<String> sessions) throws Exception {
        boolean[] b = dependencies(requested);
        JSONObject manifest = new JSONObject();
        manifest.put("format", "onyx-backup"); manifest.put("version", 1);
        Map<String,File> files = new LinkedHashMap<>();
        if (b[0]) manifest.put(KEYS[0], appearance(c));
        if (b[1]) {
            JSONObject layouts = new JSONObject();
            for (int style : CustomOverlayStore.savedStyles(overlay(c))) {
                CustomOverlayLayout l = CustomOverlayStore.load(overlay(c), style);
                layouts.put(String.valueOf(style), CustomOverlayStore.encode(l));
            }
            manifest.put(KEYS[1], layouts);
        }
        if (b[2]) {
            JSONObject fonts = new JSONObject();
            for (String id : OverlayFonts.imported(c)) {
                File f = OverlayFonts.fontFile(c, id);
                if (f == null || !f.isFile()) throw new IOException("Missing font");
                fonts.put(id, OverlayFonts.label(c, id)); files.put("fonts/" + id, f);
            }
            manifest.put(KEYS[2], fonts);
        }
        if (b[3]) {
            JSONObject profiles = new JSONObject();
            for (String pkg : OverlayProfileStore.packages(c)) profiles.put(pkg, profile(OverlayProfileStore.resolve(c, pkg)));
            manifest.put(KEYS[3], profiles);
        }
        if (b[4]) manifest.put(KEYS[4], data(c));
        if (b[5]) {
            JSONObject entries = new JSONObject();
            for (String name : sessions) {
                if (!SessionFileManager.isSafeSessionFilename(name)) continue;
                File f = new File(c.getFilesDir(), name);
                if (!f.isFile()) continue;
                JSONObject details = new JSONObject();
                details.put("modified", f.lastModified());
                details.put("original", meta(c).getString(name + ".original", ""));
                details.put("imported_at", meta(c).getLong(name + ".imported_at", 0));
                details.put("label", SessionLabels.get(c, name));
                details.put("localOnly", SessionLabels.localOnly(c, name));
                details.put("group", SessionGroups.group(c, name));
                entries.put(name, details); files.put("sessions/" + name, f);
            }
            manifest.put(KEYS[5], entries);
        }
        // Keep the original v1 archive key so earlier backups remain readable.
        if (selected(b, EXPERIMENTAL)) manifest.put(KEYS[EXPERIMENTAL], experimental(c));
        if (selected(b, UPDATES)) manifest.put(KEYS[UPDATES], new JSONObject()
                .put(AboutUpdateCard.AUTO, updates(c).getBoolean(AboutUpdateCard.AUTO, true)));
        byte[] json = manifest.toString().getBytes(StandardCharsets.UTF_8);
        if (json.length > MAX_MANIFEST || files.size() >= MAX_ENTRIES) throw new IOException("Backup too large");
        long total = json.length;
        for (Map.Entry<String,File> e : files.entrySet()) {
            long size = e.getValue().length(), limit = limit(e.getKey());
            if (size <= 0 || size > limit || size > MAX_TOTAL - total) throw new IOException("Backup exceeds size limit");
            total += size;
        }
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out, 64 * 1024))) {
            zip.putNextEntry(new ZipEntry("manifest.json")); zip.write(json); zip.closeEntry();
            long written = json.length;
            for (Map.Entry<String,File> e : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                try (InputStream input = new FileInputStream(e.getValue())) {
                    written += copy(input, zip, Math.min(limit(e.getKey()), MAX_TOTAL - written));
                }
                zip.closeEntry();
            }
        }
    }

    static final class Staged implements AutoCloseable {
        JSONObject manifest;
        final Map<String,File> files = new LinkedHashMap<>();
        final Map<Integer,CustomOverlayLayout> layouts = new LinkedHashMap<>();
        final File dir;
        Staged(Context c) throws IOException {
            dir = File.createTempFile("onyx-backup-", ".stage", c.getCacheDir());
            if (!dir.delete() || !dir.mkdir()) throw new IOException("Cannot stage backup");
        }
        String summary() throws Exception {
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < KEYS.length; i++) if (manifest.has(KEYS[i])) {
                s.append(LABELS[i]);
                if (i == 1 || i == 2 || i == 3 || i == 5) s.append(" (").append(manifest.getJSONObject(KEYS[i]).length()).append(")");
                s.append('\n');
            }
            return s.toString().trim();
        }
        @Override public void close() {
            File[] children = dir.listFiles();
            if (children != null) for (File f : children) f.delete();
            dir.delete();
        }
    }

    static Staged read(Context c, InputStream input) throws Exception {
        Staged stage = new Staged(c);
        boolean ok = false;
        try {
            long total = 0;
            Set<String> seen = new HashSet<>();
            try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(input))) {
                ZipEntry e;
                while ((e = zip.getNextEntry()) != null) {
                    String name = e.getName();
                    if (e.isDirectory() || !seen.add(name) || seen.size() > MAX_ENTRIES)
                        throw new IOException("Unexpected archive entry");
                    long max = Math.min(limit(name), MAX_TOTAL - total);
                    if (max <= 0) throw new IOException("Backup exceeds size limit");
                    if ("manifest.json".equals(name)) {
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        total += copy(zip, bytes, max);
                        stage.manifest = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                    } else {
                        File f = File.createTempFile("entry-", ".tmp", stage.dir);
                        try (OutputStream out = new FileOutputStream(f)) { total += copy(zip, out, max); }
                        stage.files.put(name, f);
                    }
                    zip.closeEntry();
                }
            }
            validate(stage);
            ok = true;
            return stage;
        } finally { if (!ok) stage.close(); }
    }

    private static long limit(String name) throws IOException {
        if ("manifest.json".equals(name)) return MAX_MANIFEST;
        if (name.startsWith("fonts/") && OverlayFonts.isCustom(name.substring(6))) return CustomOverlayArchive.MAX_FONT;
        if (name.startsWith("sessions/") && SessionFileManager.isSafeSessionFilename(name.substring(9)))
            return SessionFileManager.MAX_IMPORT_BYTES;
        throw new IOException("Unknown backup entry");
    }

    private static long copy(InputStream in, OutputStream out, long max) throws IOException {
        byte[] buffer = new byte[8192]; long total = 0; int n;
        while ((n = in.read(buffer)) != -1) {
            if (n > max - total) throw new IOException("Backup exceeds size limit");
            out.write(buffer, 0, n); total += n;
        }
        return total;
    }

    private static void validate(Staged s) throws Exception {
        JSONObject m = s.manifest;
        if (m == null || !"onyx-backup".equals(m.getString("format")) || m.getInt("version") != 1)
            throw new IOException("Unsupported backup");
        boolean any = false;
        for (String key : KEYS) if (m.has(key)) { m.getJSONObject(key); any = true; }
        if (!any) throw new IOException("Empty backup");
        if ((m.has("appearance") || m.has("profiles")) && (!m.has("layouts") || !m.has("fonts")))
            throw new IOException("Missing layout/font dependencies");
        JSONObject layouts = m.optJSONObject("layouts");
        if (layouts != null) for (Iterator<String> it = layouts.keys(); it.hasNext();) {
            String key = it.next(); int style = Integer.parseInt(key);
            if (!CustomOverlayLayout.isCustom(style) || !key.equals(String.valueOf(style))) throw new IOException("Invalid slot");
            s.layouts.put(style, CustomOverlayArchive.validateLayout(layouts.getJSONObject(key)));
        }
        JSONObject fonts = m.optJSONObject("fonts");
        Set<String> expected = new HashSet<>();
        if (fonts != null) for (Iterator<String> it = fonts.keys(); it.hasNext();) {
            String id = it.next(); File file = s.files.get("fonts/" + id);
            if (!OverlayFonts.isCustom(id) || file == null || fonts.getString(id).length() > 100) throw new IOException("Invalid font");
            try (InputStream in = new FileInputStream(file)) {
                byte[] h = new byte[4];
                if (in.read(h) != 4 || !((h[0] == 0 && h[1] == 1 && h[2] == 0 && h[3] == 0)
                        || (h[0] == 'O' && h[1] == 'T' && h[2] == 'T' && h[3] == 'O')) || file.length() < 12)
                    throw new IOException("Invalid font");
            }
            Typeface.createFromFile(file); expected.add("fonts/" + id);
        }
        if (m.has("appearance")) {
            JSONObject a = m.getJSONObject("appearance"), ui = a.getJSONObject("app");
            ui.getInt("app_accent_color"); for (String key : APP_BOOL) ui.getBoolean(key);
            if (ui.has(AppUiStyle.MINIMAL_LIGHT)) ui.getBoolean(AppUiStyle.MINIMAL_LIGHT);
            if (ui.has(AppUiStyle.PREF)) {
                String style = ui.getString(AppUiStyle.PREF);
                if (!style.equals(AppUiStyle.normalize(style))) throw new IOException("Invalid app UI style");
            }
            if (a.has(OverlayInteractionPolicy.FULL_OPACITY)) a.getBoolean(OverlayInteractionPolicy.FULL_OPACITY);
            validateProfile(a.getJSONObject("overlay"), fonts, s.layouts);
        }
        JSONObject profiles = m.optJSONObject("profiles");
        if (profiles != null) for (Iterator<String> it = profiles.keys(); it.hasNext();) {
            String pkg = it.next();
            if (!OverlayProfileStore.validPackage(pkg) || pkg.length() > 255) throw new IOException("Invalid profile");
            validateProfile(profiles.getJSONObject(pkg), fonts, s.layouts);
        }
        if (m.has("data")) {
            JSONObject d = m.getJSONObject("data"), collection = d.getJSONObject("collection"), analysis = d.getJSONObject("analysis");
            for (String key : COLLECT) if (collection.has(key)) collection.getBoolean(key);
            for (String key : DATA_BOOL) analysis.getBoolean(key);
            for (String key : OPTIONAL_DATA_BOOL) if (analysis.has(key)) analysis.getBoolean(key);
            int zoom = analysis.getInt(AnalysisContentBuilder.PREF_CHART_ZOOM);
            if (zoom < AnalysisContentBuilder.MIN_CHART_ZOOM || zoom > AnalysisContentBuilder.MAX_CHART_ZOOM)
                throw new IOException("Invalid chart zoom");
        }
        if (m.has(KEYS[EXPERIMENTAL])) {
            JSONObject flags = m.getJSONObject(KEYS[EXPERIMENTAL]);
            for (String key : EXPERIMENTAL_BOOL) requireBoolean(flags, key);
        }
        if (m.has(KEYS[UPDATES])) requireBoolean(m.getJSONObject(KEYS[UPDATES]), AboutUpdateCard.AUTO);
        JSONObject sessions = m.optJSONObject("sessions");
        if (sessions != null) for (Iterator<String> it = sessions.keys(); it.hasNext();) {
            String name = it.next(); File f = s.files.get("sessions/" + name);
            if (!SessionFileManager.isSafeSessionFilename(name) || f == null || !SessionFileManager.isValidImportedSession(f))
                throw new IOException("Invalid session");
            JSONObject info = sessions.getJSONObject(name);
            if (info.getLong("modified") < 0) throw new IOException("Invalid session timestamp");
            info.getLong("imported_at");
            if (info.getString("original").length() > 512) throw new IOException("Invalid session metadata");
            expected.add("sessions/" + name);
        }
        if (!s.files.keySet().equals(expected)) throw new IOException("Unexpected or missing backup assets");
    }

    private static void requireBoolean(JSONObject object, String key) throws Exception {
        if (!(object.get(key) instanceof Boolean)) throw new IOException("Invalid preference: " + key);
    }

    private static void validateProfile(JSONObject j, JSONObject fonts, Map<Integer,CustomOverlayLayout> layouts) throws Exception {
        for (String key : OverlayProfileStore.BOOLEAN_KEYS) j.getBoolean(key);
        for (String key : OverlayProfileStore.INT_KEYS) j.getInt(key);
        j.getBoolean("hidden"); j.getBoolean(OverlayProfileStore.LOCKED);
        if (j.has(OverlayProfileStore.RAM_GB)) requireBoolean(j, OverlayProfileStore.RAM_GB);
        for (String key : OverlayProfileStore.EXTRA) if (j.has(key)) requireBoolean(j, key);
        if (j.has(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE)) requireBoolean(j, OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE);
        if (j.has(OverlayInteractionPolicy.FULL_OPACITY)) j.getBoolean(OverlayInteractionPolicy.FULL_OPACITY);
        int style = j.getInt("overlay_style"), opacity = j.getInt("overlay_opacity"), scale = j.getInt("overlay_scale");
        if (style < 0 || (style > 1 && !layouts.containsKey(style)) || opacity < 0 || opacity > 100
                || scale < 50 || scale > 150) throw new IOException("Invalid overlay settings");
        String font = j.getString(OverlayProfileStore.FONT);
        if (!Arrays.asList(OverlayFonts.IDS).contains(font) && (fonts == null || !fonts.has(font)))
            throw new IOException("Missing font");
        for (String key : OverlayProfileStore.POSITION_KEYS)
            if (j.has(key) && !OverlayPosition.valid(j.getInt(key))) throw new IOException("Invalid position");
    }

    private static void requireIdle(Context c) throws IOException {
        if (overlay(c).getBoolean("overlay_enabled", false)
                || c.getSharedPreferences("session_state", Context.MODE_PRIVATE).getBoolean("recording", false)
                || OverlaySessionRecorder.isRecordingInProcess())
            throw new IOException("Stop monitoring before restore");
    }

    static int restore(Context c, Staged s) throws Exception {
        return restore(c, s, true, true);
    }

    static int restore(Context c, Staged s, boolean restoreExperimental, boolean restoreUpdates) throws Exception {
        requireIdle(c);
        JSONObject m = s.manifest;
        Map<String,String> fontIds = new HashMap<>();
        JSONObject fonts = m.optJSONObject("fonts");
        if (fonts != null) for (Iterator<String> it = fonts.keys(); it.hasNext();) {
            String id = it.next();
            fontIds.put(id, OverlayFonts.importFont(c, Uri.fromFile(s.files.get("fonts/" + id)), fonts.getString(id)));
        }
        int restored = 0;
        JSONObject sessions = m.optJSONObject("sessions");
        BackupSessionIndex sessionIndex = sessions == null ? null : new BackupSessionIndex(c.getFilesDir());
        if (sessions != null) for (Iterator<String> it = sessions.keys(); it.hasNext();) {
            String name = it.next();
            File source = s.files.get("sessions/" + name);
            if (sessionIndex.contains(source)) continue;
            File destination = new File(c.getFilesDir(), name);
            // Merge, never overwrite. If the original name collides, use a fresh safe imported filename.
            if (destination.exists()) {
                String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date());
                int suffix = 0;
                do {
                    destination = new File(c.getFilesDir(), "session_imported_" + stamp
                            + (suffix == 0 ? "" : "-" + suffix) + ".csv");
                    if (++suffix > 999999) throw new IOException("No session filename");
                } while (destination.exists());
            }
            File staging = SessionPublication.stage(c.getFilesDir());
            boolean done = false;
            try {
                try (InputStream in = new FileInputStream(source); OutputStream out = new FileOutputStream(staging)) {
                    copy(in, out, SessionFileManager.MAX_IMPORT_BYTES);
                }
                JSONObject info = sessions.getJSONObject(name);
                staging.setLastModified(info.getLong("modified"));
                String filename = destination.getName();
                destination = SessionPublication.publish(staging, filename.substring(0, filename.length() - 4));
                String original = info.getString("original");
                long importedAt = info.getLong("imported_at");
                String savedName = destination.getName();
                if (!original.isEmpty() || !savedName.equals(name)) {
                    meta(c).edit().putString(savedName + ".original", original.isEmpty() ? name : original)
                            .putLong(savedName + ".imported_at", importedAt > 0 ? importedAt : System.currentTimeMillis())
                            .apply();
                }
                meta(c).edit().putString(savedName + ".label", SessionLabels.clean(info.optString("label")))
                        .putBoolean(savedName + ".local", info.optBoolean("localOnly"))
                        .putString(savedName + ".group", SessionGroups.clean(info.optString("group")))
                        .apply();
                done = true; restored++;
                sessionIndex.add(destination);
            } finally { if (!done) staging.delete(); }
        }
        requireIdle(c);
        SharedPreferences.Editor ae = app(c).edit(), oe = overlay(c).edit();
        if (m.has("layouts")) {
            for (int style = CustomOverlayLayout.FIRST_STYLE; style < CustomOverlayLayout.FIRST_STYLE + CustomOverlayLayout.SLOT_COUNT; style++) {
                if (s.layouts.containsKey(style)) oe.putString(slotKey(style), CustomOverlayStore.encode(s.layouts.get(style)).toString());
                else oe.remove(slotKey(style));
            }
            if (!m.has("appearance")) {
                int selected = overlay(c).getInt("overlay_style", 0);
                if (selected > 1 && !s.layouts.containsKey(selected)) oe.putInt("overlay_style", 0);
            }
        }
        if (m.has("appearance")) {
            JSONObject a = m.getJSONObject("appearance"), ui = a.getJSONObject("app");
            ae.putInt("app_accent_color", ui.getInt("app_accent_color"));
            if (ui.has(AppUiStyle.PREF)) ae.putString(AppUiStyle.PREF, ui.getString(AppUiStyle.PREF));
            if (ui.has(AppUiStyle.MINIMAL_LIGHT)) ae.putBoolean(AppUiStyle.MINIMAL_LIGHT, ui.getBoolean(AppUiStyle.MINIMAL_LIGHT));
            for (String key : APP_BOOL) ae.putBoolean(key, ui.getBoolean(key));
            if (a.has(OverlayInteractionPolicy.FULL_OPACITY))
                oe.putBoolean(OverlayInteractionPolicy.FULL_OPACITY, a.getBoolean(OverlayInteractionPolicy.FULL_OPACITY));
            JSONObject p = remap(a.getJSONObject("overlay"), fontIds);
            for (String key : OverlayProfileStore.BOOLEAN_KEYS) oe.putBoolean(key, p.getBoolean(key));
            for (String key : OverlayProfileStore.INT_KEYS) oe.putInt(key, p.getInt(key));
            if (p.has(OverlayProfileStore.RAM_GB)) oe.putBoolean(OverlayProfileStore.RAM_GB, p.getBoolean(OverlayProfileStore.RAM_GB));
            oe.putBoolean(OverlayProfileStore.SHARP, p.optBoolean(OverlayProfileStore.SHARP, false));
            oe.putBoolean(OverlayPolling.GUIDE, a.optBoolean(OverlayPolling.GUIDE, false));
            oe.putBoolean(OverlayPolling.PEAK, a.optBoolean(OverlayPolling.PEAK, false));
            oe.putBoolean(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE, p.optBoolean(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE, false));
            oe.putString(OverlayProfileStore.FONT, p.getString(OverlayProfileStore.FONT));
            oe.putBoolean(OverlayProfileStore.LOCKED, p.getBoolean(OverlayProfileStore.LOCKED));
            for (String key : OverlayProfileStore.POSITION_KEYS) {
                if (p.has(key)) oe.putInt(key, p.getInt(key)); else oe.remove(key);
            }
        }
        if (m.has("data")) {
            JSONObject d = m.getJSONObject("data"), collection = d.getJSONObject("collection"), analysis = d.getJSONObject("analysis");
            SharedPreferences.Editor ce = SessionDataPreferences.get(c).edit();
            for (String key : COLLECT) {
                if (collection.has(key)) ce.putBoolean(key, collection.getBoolean(key)); else ce.remove(key);
            }
            if (!ce.commit()) throw new IOException("Could not save data preferences");
            for (String key : DATA_BOOL) ae.putBoolean(key, analysis.getBoolean(key));
            for (String key : OPTIONAL_DATA_BOOL) if (analysis.has(key)) ae.putBoolean(key, analysis.getBoolean(key));
            if (analysis.has(OverlayPolling.ENABLED)) ae.putBoolean(OverlayPolling.ENABLED, analysis.optBoolean(OverlayPolling.ENABLED));
            if (analysis.has(OverlayPolling.INTERVAL)) ae.putInt(OverlayPolling.INTERVAL,
                    OverlayPolling.interval(analysis.optInt(OverlayPolling.INTERVAL, 500)));
            if (analysis.has(OverlayPolling.METRICS)) ae.putInt(OverlayPolling.METRICS,
                    analysis.optInt(OverlayPolling.METRICS, 0) & OverlayPolling.ALLOWED);
            ae.putInt(AnalysisContentBuilder.PREF_CHART_ZOOM, analysis.getInt(AnalysisContentBuilder.PREF_CHART_ZOOM));
        }
        boolean restoreFlags = restoreExperimental && m.has(KEYS[EXPERIMENTAL]);
        if (restoreFlags) {
            JSONObject flags = m.getJSONObject(KEYS[EXPERIMENTAL]);
            for (String key : EXPERIMENTAL_BOOL) ae.putBoolean(key, flags.getBoolean(key));
        }
        if (!oe.commit() || !ae.commit()) throw new IOException("Could not save preferences");
        if (restoreFlags) {
            JSONObject expected = m.getJSONObject(KEYS[EXPERIMENTAL]);
            JSONObject actual = experimental(c);
            for (String key : EXPERIMENTAL_BOOL)
                if (actual.getBoolean(key) != expected.getBoolean(key))
                    throw new IOException("Monitoring compatibility preference not restored: " + key);
        }
        if (restoreUpdates && m.has(KEYS[UPDATES])
                && !updates(c).edit().putBoolean(AboutUpdateCard.AUTO,
                        m.getJSONObject(KEYS[UPDATES]).getBoolean(AboutUpdateCard.AUTO)).commit())
            throw new IOException("Could not save update preferences");
        if (m.has("profiles")) {
            JSONObject profiles = m.getJSONObject("profiles");
            SharedPreferences.Editor pe = OverlayProfileStore.prefs(c).edit();
            for (String pkg : OverlayProfileStore.packages(c)) pe.remove(pkg);
            for (Iterator<String> it = profiles.keys(); it.hasNext();) {
                String pkg = it.next(); pe.putString(pkg, remap(profiles.getJSONObject(pkg), fontIds).toString());
            }
            pe.putInt("__count", profiles.length());
            if (!pe.commit()) throw new IOException("Could not save profiles");
        } else if (m.has("layouts")) {
            for (int style = CustomOverlayLayout.FIRST_STYLE; style < CustomOverlayLayout.FIRST_STYLE + CustomOverlayLayout.SLOT_COUNT; style++)
                if (!s.layouts.containsKey(style)) OverlayProfileStore.replaceLayoutReferences(c, style);
        }
        OverlayProfileStore.clearCache();
        OverlayProfileStore.clearForeground();
        return restored;
    }

    private static JSONObject remap(JSONObject j, Map<String,String> ids) throws Exception {
        JSONObject result = new JSONObject();
        for (String key : OverlayProfileStore.BOOLEAN_KEYS) result.put(key, j.getBoolean(key));
        for (String key : OverlayProfileStore.INT_KEYS) result.put(key, j.getInt(key));
        result.put("hidden", j.getBoolean("hidden"));
        if (j.has(OverlayProfileStore.RAM_GB)) result.put(OverlayProfileStore.RAM_GB, j.getBoolean(OverlayProfileStore.RAM_GB));
        for (String key : OverlayProfileStore.EXTRA) if (j.has(key)) result.put(key, j.getBoolean(key));
        if (j.has(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE)) result.put(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE, j.getBoolean(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE));
        result.put(OverlayProfileStore.LOCKED, j.getBoolean(OverlayProfileStore.LOCKED));
        if (j.has(OverlayInteractionPolicy.FULL_OPACITY))
            result.put(OverlayInteractionPolicy.FULL_OPACITY, j.getBoolean(OverlayInteractionPolicy.FULL_OPACITY));
        String font = j.getString(OverlayProfileStore.FONT);
        result.put(OverlayProfileStore.FONT, ids.containsKey(font) ? ids.get(font) : font);
        for (String key : OverlayProfileStore.POSITION_KEYS)
            if (j.has(key)) result.put(key, j.getInt(key));
        return result;
    }

}

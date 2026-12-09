package com.onyx.perfmonitor;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AppBackupInstrumentedTest {
    private static final class Isolated extends ContextWrapper implements AutoCloseable {
        final String prefix = "backup_test_" + UUID.randomUUID() + "_";
        final Set<String> prefs = new HashSet<>();
        final File files, cache;
        Isolated() throws IOException {
            super(InstrumentationRegistry.getInstrumentation().getTargetContext());
            files = File.createTempFile("backup-test-files", ".tmp", super.getCacheDir());
            assertTrue(files.delete() && files.mkdir());
            cache = new File(files, "cache");
            assertTrue(cache.mkdir());
        }
        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            prefs.add(name); return super.getSharedPreferences(prefix + name, mode);
        }
        @Override public File getFilesDir() { return files; }
        @Override public File getCacheDir() { return cache; }
        @Override public void close() {
            for (String name : prefs) super.getSharedPreferences(prefix + name, MODE_PRIVATE).edit().clear().commit();
            remove(files);
            OverlayProfileStore.clearCache();
        }
        private static void remove(File f) {
            File[] children = f.listFiles();
            if (children != null) for (File child : children) remove(child);
            f.delete();
        }
    }

    @Test public void restoresPreferencesProfilesAndLayoutsWithoutDeviceState() throws Exception {
        try (Isolated source = new Isolated(); Isolated target = new Isolated()) {
            SharedPreferences sp = source.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE);
            int style = CustomOverlayLayout.FIRST_STYLE;
            CustomOverlayLayout layout = new CustomOverlayLayout(0);
            layout.name = "Shared layout"; layout.addElement(CustomOverlayLayout.BATTERY_LEVEL);
            layout.enableIndependentInteraction();
            layout.resize(60,40); layout.moveInteraction(80,60);
            layout.addElement(CustomOverlayLayout.POWER);
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(16, 8,
                    android.graphics.Bitmap.Config.ARGB_8888);
            ByteArrayOutputStream frameBytes = new ByteArrayOutputStream();
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, frameBytes);
            bitmap.recycle();
            assertTrue(layout.importFrame(android.util.Base64.encodeToString(
                    frameBytes.toByteArray(), android.util.Base64.NO_WRAP)));
            layout.showDefaultOutline = false;
            layout.recordingStatusBorder = false;
            CustomOverlayLayout.Element frame = layout.elements[CustomOverlayLayout.CUSTOM_FRAME];
            frame.opacity = 160; frame.imageHue = -75; frame.width = 250; frame.height = 130;
            frame.x = 20; frame.y = 30;
            layout.constrain(frame);
            assertTrue(layout.importBackground(frame.imageData));
            CustomOverlayLayout.Element back = layout.elements[CustomOverlayLayout.BACKGROUND];
            back.fitToFrame = true; back.imageHue = 50;
            back.imageFit = CustomOverlayLayout.IMAGE_FREE;
            back.imageWidthScale = 150; back.imageHeightScale = 90;
            back.eraseMask = BackgroundEraseMask.polygon(new int[]{-1000,0,3000,0,3000,4000,-1000,4000},4);
            layout.syncBackgroundToFrame();
            layout.addElement(CustomOverlayLayout.RECORDING_STATUS);
            CustomOverlayLayout.Element indicator = layout.elements[CustomOverlayLayout.RECORDING_STATUS];
            indicator.imageData = android.util.Base64.encodeToString(frameBytes.toByteArray(), android.util.Base64.NO_WRAP);
            indicator.recordingColor = 0xff33bbff;
            indicator.idleColor = 0xff888888;
            indicator.hideWhenIdle = true;
            indicator.opacity = 180;
            indicator.recordingHue = 90; indicator.idleHue = -45; indicator.colorizeIdle = true;
            CustomOverlayStore.save(sp, style, layout);
            sp.edit().putInt("overlay_style", style).putString(OverlayProfileStore.FONT, "serif")
                    .putBoolean(OverlayInteractionPolicy.FULL_OPACITY, true)
                    .putBoolean(OverlayProfileStore.LOCKED, true)
                    .putBoolean("overlay_engine_active", true).commit();
            source.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit()
                    .putInt("app_accent_color", 0xff123456).putBoolean("allow_animations", false)
                    .putString(AppUiStyle.PREF, AppUiStyle.MATERIAL)
                    .putBoolean("show_thermal_throttling", false).putInt("chart_zoom_percent", 110).commit();
            SessionDataPreferences.get(source).edit().putBoolean(SessionDataPreferences.BATTERY_LEVEL, false).commit();
            Map<String,Object> config = OverlayProfileStore.global(source).copySettings();
            config.put(OverlayProfileStore.FONT, "monospace");
            config.put(OverlayInteractionPolicy.FULL_OPACITY, false);
            OverlayProfileStore.save(source, "example.game", true, config);
            config.remove(OverlayInteractionPolicy.FULL_OPACITY);
            OverlayProfileStore.save(source, "example.inherit", false, config);
            OverlayProfileStore.saveInteraction(source, "example.inherit", OverlayProfileStore.LOCKED, true);
            OverlayProfileStore.saveInteraction(source, "example.inherit", OverlayProfileStore.PORTRAIT_POSITION, 1234);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            AppBackup.export(source, bytes, new boolean[]{true,false,false,true,true,false}, Collections.emptyList());
            target.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit().putBoolean("unrelated", true).commit();
            try (AppBackup.Staged staged = AppBackup.read(target, new ByteArrayInputStream(bytes.toByteArray()))) {
                assertTrue(staged.summary().contains("Appearance preferences"));
                assertEquals(0, AppBackup.restore(target, staged));
            }
            SharedPreferences restored = target.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE);
            assertEquals(style, restored.getInt("overlay_style", 0));
            assertEquals("serif", restored.getString(OverlayProfileStore.FONT, ""));
            assertTrue(restored.getBoolean(OverlayInteractionPolicy.FULL_OPACITY, false));
            assertTrue(restored.getBoolean(OverlayProfileStore.LOCKED, false));
            assertFalse(restored.getBoolean("overlay_engine_active", false));
            assertEquals("Shared layout", CustomOverlayStore.load(restored, style).name);
            assertTrue(CustomOverlayStore.load(restored, style).elements[CustomOverlayLayout.BATTERY_LEVEL].enabled);
            CustomOverlayLayout restoredLayout = CustomOverlayStore.load(restored, style);
            assertTrue("All layout fields survive full backup", layout.sameContent(restoredLayout));
            assertTrue(restoredLayout.backgroundFollowsFrame());
            assertEquals(layout.maskBits(), restoredLayout.maskBits());
            assertTrue(restoredLayout.elements[CustomOverlayLayout.CUSTOM_FRAME].enabled);
            assertEquals(layout.elements[CustomOverlayLayout.CUSTOM_FRAME].imageData,
                    restoredLayout.elements[CustomOverlayLayout.CUSTOM_FRAME].imageData);
            assertEquals(160, restoredLayout.elements[CustomOverlayLayout.CUSTOM_FRAME].opacity);
            assertFalse(restoredLayout.showDefaultOutline);
            assertFalse(restoredLayout.recordingStatusBorder);
            CustomOverlayLayout.Element restoredIndicator = restoredLayout.elements[CustomOverlayLayout.RECORDING_STATUS];
            assertTrue(restoredIndicator.enabled);
            assertEquals(indicator.imageData, restoredIndicator.imageData);
            assertEquals(indicator.recordingColor, restoredIndicator.recordingColor);
            assertEquals(indicator.idleColor, restoredIndicator.idleColor);
            assertEquals(180, restoredIndicator.opacity);
            assertTrue(restoredIndicator.hideWhenIdle);
            assertTrue(OverlayProfileStore.resolve(target, "example.game").hidden);
            assertEquals(Boolean.FALSE, OverlayProfileStore.resolve(target, "example.game").fullOpacityOverride());
            assertFalse(OverlayProfileStore.resolve(target, "example.game").getBoolean(OverlayInteractionPolicy.FULL_OPACITY, true));
            assertNull(OverlayProfileStore.resolve(target, "example.inherit").fullOpacityOverride());
            assertTrue(OverlayProfileStore.resolve(target, "example.inherit").getBoolean(OverlayProfileStore.LOCKED, false));
            assertEquals(1234, OverlayProfileStore.resolve(target, "example.inherit").getInt(OverlayProfileStore.PORTRAIT_POSITION, -1));
            assertTrue(OverlayProfileStore.resolve(target, "example.inherit").getBoolean(OverlayInteractionPolicy.FULL_OPACITY, false));
            assertEquals("monospace", OverlayProfileStore.resolve(target, "example.game").getString(OverlayProfileStore.FONT, ""));
            SharedPreferences app = target.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
            assertEquals(0xff123456, app.getInt("app_accent_color", 0));
            assertEquals(AppUiStyle.MATERIAL, AppUiStyle.selected(target));
            assertFalse(app.getBoolean("allow_animations", true));
            assertTrue(app.getBoolean("unrelated", false));
            assertEquals(110, app.getInt("chart_zoom_percent", 0));
            assertFalse(SessionDataPreferences.get(target).getBoolean(SessionDataPreferences.BATTERY_LEVEL, true));
        }
    }

    @Test public void invalidBackupCannotChangePreferences() throws Exception {
        try (Isolated target = new Isolated()) {
            SharedPreferences app = target.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
            app.edit().putInt("app_accent_color", 123).commit();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry("../overlay_settings.xml"));
                zip.write(1); zip.closeEntry();
            }
            try {
                AppBackup.read(target, new ByteArrayInputStream(bytes.toByteArray())).close();
                fail("Unexpected entry accepted");
            } catch (IOException expected) {}
            assertEquals(123, app.getInt("app_accent_color", 0));
        }
    }
    private static String sessionCsv(double fps) {
        Sample sample = new Sample();
        sample.timeMs = 1000;
        sample.app = "Backup test";
        sample.fps = fps;
        sample.currentMa = 500;
        sample.voltage = 4.0;
        sample.power = 2.0;
        sample.battery = 80;
        StringBuilder csv = new StringBuilder("SESSION INFO\nDevice,Backup test\nAndroid,17\nMode,ROOT\nPERFORMANCE READINGS\n");
        SessionCsvFormatter.appendHeader(csv);
        SessionCsvFormatter.appendSample(csv, sample);
        return csv.toString();
    }

    @Test public void repeatedRestoreDoesNotDuplicateRenamedSessions() throws Exception {
        try (Isolated source = new Isolated(); Isolated target = new Isolated()) {
            String name = "session_2026-12-03_12-00-00.csv";
            String csv = sessionCsv(60);
            String different = sessionCsv(90);
            File original = new File(target.getFilesDir(), name);
            try (FileWriter w = new FileWriter(original)) { w.write(different); }
            try (FileWriter w = new FileWriter(new File(source.getFilesDir(), name))) { w.write(csv); }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            AppBackup.export(source, bytes, new boolean[]{false,false,false,false,false,true},
                    Collections.singletonList(name));
            for (int pass = 0; pass < 2; pass++) {
                try (AppBackup.Staged staged = AppBackup.read(target, new ByteArrayInputStream(bytes.toByteArray()))) {
                    assertEquals(pass == 0 ? 1 : 0, AppBackup.restore(target, staged));
                }
            }
            File[] sessions = target.getFilesDir().listFiles((dir, file) -> SessionFileManager.isSafeSessionFilename(file));
            assertNotNull(sessions);
            assertEquals(2, sessions.length);
            assertEquals(different, new String(java.nio.file.Files.readAllBytes(original.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8));
        }
    }


    @Test public void experimentalAndUpdatePreferencesArePortableAndIndependentlyRestorable() throws Exception {
        try (Isolated source = new Isolated(); Isolated target = new Isolated()) {
            String[] keys = {ExperimentalLatencyTransport.PREF, ExperimentalForegroundTransport.PREF,
                    StructuredForegroundQuery.PREF, StructuredForegroundQuery.EVENT_PREF, StructuredForegroundQuery.EAGER_PREF};
            SharedPreferences src = source.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
            SharedPreferences dst = target.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
            SharedPreferences su = source.getSharedPreferences(AboutUpdateCard.PREFS, Context.MODE_PRIVATE);
            SharedPreferences du = target.getSharedPreferences(AboutUpdateCard.PREFS, Context.MODE_PRIVATE);
            SharedPreferences.Editor se = src.edit(), de = dst.edit();
            for (int j = 0; j < keys.length; j++) {
                se.putBoolean(keys[j], j % 2 == 0);
                de.putBoolean(keys[j], j % 2 != 0);
            }
            se.putBoolean(PerformanceTimings.PREF, true).commit();
            de.putBoolean(PerformanceTimings.PREF, false).commit();
            su.edit().putBoolean(AboutUpdateCard.AUTO, false).putLong("stable_success", 123).commit();
            du.edit().putBoolean(AboutUpdateCard.AUTO, true).putLong("stable_success", 456).commit();
            boolean[] flags = new boolean[AppBackup.KEYS.length];
            flags[AppBackup.EXPERIMENTAL] = flags[AppBackup.UPDATES] = true;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            AppBackup.export(source, bytes, flags, Collections.emptyList());
            try (AppBackup.Staged staged = AppBackup.read(target, new ByteArrayInputStream(bytes.toByteArray()))) {
                assertEquals(keys.length, staged.manifest.getJSONObject("experimental").length());
                assertEquals(1, staged.manifest.getJSONObject("updates").length());
                assertEquals(0, AppBackup.restore(target, staged, true, false));
                for (int j = 0; j < keys.length; j++) assertEquals(j % 2 == 0, dst.getBoolean(keys[j], false));
                assertTrue(du.getBoolean(AboutUpdateCard.AUTO, false));
                dst.edit().putBoolean(keys[0], false).commit();
                assertEquals(0, AppBackup.restore(target, staged, false, true));
                assertFalse(dst.getBoolean(keys[0], true));
                assertFalse(du.getBoolean(AboutUpdateCard.AUTO, true));
                assertFalse(dst.getBoolean(PerformanceTimings.PREF, true));
                assertEquals(456L, du.getLong("stable_success", 0));
            }
        }
    }

    @Test public void promotedMonitoringDefaultsAndExplicitOptOutsSurviveBackup() throws Exception {
        try (Isolated source = new Isolated(); Isolated target = new Isolated()) {
            String[] keys = {ExperimentalLatencyTransport.PREF, ExperimentalForegroundTransport.PREF,
                    StructuredForegroundQuery.PREF, StructuredForegroundQuery.EVENT_PREF, StructuredForegroundQuery.EAGER_PREF};
            SharedPreferences src = source.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
            SharedPreferences dst = target.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
            for (String key : keys) {
                assertFalse(src.contains(key));
                assertTrue(AppBackup.experimental(source).getBoolean(key));
            }
            src.edit().putBoolean(keys[0], false).putBoolean(keys[3], false).commit();
            boolean[] flags = new boolean[AppBackup.KEYS.length];
            flags[AppBackup.EXPERIMENTAL] = true;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            AppBackup.export(source, bytes, flags, Collections.emptyList());
            try (AppBackup.Staged staged = AppBackup.read(target, new ByteArrayInputStream(bytes.toByteArray()))) {
                assertEquals(0, AppBackup.restore(target, staged, true, false));
                for (int i = 0; i < keys.length; i++) {
                    assertTrue(dst.contains(keys[i]));
                    assertEquals(i != 0 && i != 3, dst.getBoolean(keys[i], false));
                }
                assertFalse(dst.contains(PerformanceTimings.PREF));
            }
        }
    }

    @Test public void legacySelectionDoesNotRestoreNewPreferenceCategories() throws Exception {
        try (Isolated source = new Isolated(); Isolated target = new Isolated()) {
            SharedPreferences dst = target.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
            SharedPreferences du = target.getSharedPreferences(AboutUpdateCard.PREFS, Context.MODE_PRIVATE);
            dst.edit().putBoolean(StructuredForegroundQuery.EAGER_PREF, true).commit();
            du.edit().putBoolean(AboutUpdateCard.AUTO, false).commit();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            AppBackup.export(source, bytes, new boolean[]{false,false,false,false,true,false}, Collections.emptyList());
            try (AppBackup.Staged staged = AppBackup.read(target, new ByteArrayInputStream(bytes.toByteArray()))) {
                assertFalse(staged.manifest.has("experimental"));
                assertFalse(staged.manifest.has("updates"));
                AppBackup.restore(target, staged);
            }
            assertTrue(dst.getBoolean(StructuredForegroundQuery.EAGER_PREF, false));
            assertFalse(du.getBoolean(AboutUpdateCard.AUTO, true));
        }
    }
}

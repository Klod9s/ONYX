package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.util.Base64;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class CustomOverlayArchiveInstrumentedTest {
    private Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private String image() {
        Bitmap b = Bitmap.createBitmap(12, 8, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.BLUE);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
        b.recycle();
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    @Test public void roundTripPreservesMetricsImagesAndGeometry() throws Exception {
        Context c = context();
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        source.name = "Portable layout";
        source.resize(240, 100);
        source.addElement(CustomOverlayLayout.BATTERY_LEVEL);
        source.elements[CustomOverlayLayout.BATTERY_LEVEL].prefix = "BAT ";
        assertTrue(source.importIcon(image()) >= 0);
        assertTrue(source.importBackground(image()));
        CustomOverlayLayout.Element bg = source.elements[CustomOverlayLayout.BACKGROUND];
        bg.imageFit = CustomOverlayLayout.IMAGE_FREE;
        bg.imageWidthScale = 130;
        bg.imageHeightScale = 120;
        bg.opacity = 140;
        source.resize(source.width, source.height);
        byte[] archive = CustomOverlayArchive.exportLayout(c, source, "monospace", false);
        CustomOverlayArchive.Imported result = CustomOverlayArchive.read(c, new ByteArrayInputStream(archive));
        assertEquals("Monospace", result.fontName);
        assertNull(result.font);
        assertTrue(source.sameContent(result.layout));
    }

    @Test public void frameAndOutlinePreferencesRoundTripWithBackground() throws Exception {
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        source.resize(250, 110);
        assertTrue(source.importBackground(image()));
        assertTrue(source.importFrame(image()));
        CustomOverlayLayout.Element frame = source.elements[CustomOverlayLayout.CUSTOM_FRAME];
        frame.width = 180; frame.height = 70; frame.x = 12; frame.y = 5;
        frame.imageFit = CustomOverlayLayout.IMAGE_FIT;
        frame.opacity = 170;
        frame.imageHue = -65;
        source.elements[CustomOverlayLayout.BACKGROUND].imageHue = 120;
        source.showDefaultOutline = false;
        source.recordingStatusBorder = false;
        byte[] archive = CustomOverlayArchive.exportLayout(context(), source, "default", false);
        CustomOverlayArchive.Imported result = CustomOverlayArchive.read(context(), new ByteArrayInputStream(archive));
        assertTrue(source.sameContent(result.layout));
    }

    @Test public void preFrameLayoutsKeepDefaultOutlineSettings() throws Exception {
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        JSONObject data = CustomOverlayStore.encode(source);
        data.remove("showDefaultOutline");
        data.remove("recordingStatusBorder");
        org.json.JSONArray array = data.getJSONArray("elements");
        // Legacy archives contain only the slots that existed at the time.
        while (array.length() > CustomOverlayLayout.CUSTOM_FRAME) array.remove(array.length() - 1);
        CustomOverlayLayout restored = CustomOverlayArchive.validateLayout(data);
        assertTrue(restored.showDefaultOutline);
        assertTrue(restored.recordingStatusBorder);
        assertFalse(restored.elements[CustomOverlayLayout.CUSTOM_FRAME].enabled);
        assertTrue(source.sameContent(restored));
    }

    @Test public void rejectsUnknownEntriesAndOversizedInput() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("../unexpected"));
            zip.write(1);
            zip.closeEntry();
        }
        try {
            CustomOverlayArchive.read(context(), new ByteArrayInputStream(out.toByteArray()));
            fail("Unexpected archive entry accepted");
        } catch (IOException expected) {}
        try {
            CustomOverlayArchive.readBounded(new ByteArrayInputStream(new byte[33]), 32);
            fail("Oversized entry accepted");
        } catch (IOException expected) {}
    }

    @Test public void rejectsUnsupportedVersionAndBadImage() throws Exception {
        Context c = context();
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        JSONObject manifest = new JSONObject();
        manifest.put("format", "onyx-overlay");
        manifest.put("version", 999);
        manifest.put("layout", CustomOverlayStore.encode(source));
        manifest.put("font", "default");
        reject(manifest);
        manifest.put("version", 1);
        source.importBackground("not-a-valid-image");
        manifest.put("layout", CustomOverlayStore.encode(source));
        reject(manifest);
    }

    private void reject(JSONObject manifest) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("layout.json"));
            zip.write(manifest.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        try {
            CustomOverlayArchive.read(context(), new ByteArrayInputStream(out.toByteArray()));
            fail("Invalid archive accepted");
        } catch (IOException expected) {}
    }

    @Test public void freeSlotSaveNeverReplacesExistingLayout() {
        SharedPreferences prefs = context().getSharedPreferences("archive_slots_test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        try {
            for (int i = 0; i < CustomOverlayLayout.SLOT_COUNT; i++) {
                CustomOverlayLayout layout = new CustomOverlayLayout(i);
                layout.name = "Original " + i;
                assertEquals(CustomOverlayLayout.FIRST_STYLE + i, CustomOverlayStore.saveNew(prefs, layout));
            }
            assertEquals(-1, CustomOverlayStore.saveNew(prefs, new CustomOverlayLayout(0)));
            for (int i = 0; i < CustomOverlayLayout.SLOT_COUNT; i++)
                assertEquals("Original " + i, CustomOverlayStore.load(prefs, CustomOverlayLayout.FIRST_STYLE + i).name);
        } finally { prefs.edit().clear().commit(); }
    }

    @Test public void optionalFontArchiveUsesLibraryWithoutDuplicatingFont() throws Exception {
        Context c = context();
        File font = new File("/system/fonts/Roboto-Regular.ttf");
        assumeTrue(font.isFile() && font.length() <= CustomOverlayArchive.MAX_FONT);
        List<String> before = OverlayFonts.imported(c);
        String id = OverlayFonts.importFont(c, Uri.fromFile(font));
        try {
            List<String> withFont = OverlayFonts.imported(c);
            CustomOverlayLayout source = new CustomOverlayLayout(0);
            byte[] archive = CustomOverlayArchive.exportLayout(c, source, id, true);
            CustomOverlayArchive.Imported imported = CustomOverlayArchive.read(c, new ByteArrayInputStream(archive));
            assertNotNull(imported.font);
            assertEquals(withFont, OverlayFonts.imported(c));
            CustomOverlayArchive.installFont(c, imported);
            assertEquals(withFont, OverlayFonts.imported(c));
            byte[] without = CustomOverlayArchive.exportLayout(c, source, id, false);
            assertNull(CustomOverlayArchive.read(c, new ByteArrayInputStream(without)).font);
        } finally {
            if (!before.contains(id)) OverlayFonts.delete(c, id);
        }
    }

    @Test public void independentInteractionAndVisualGeometrySurviveArchive() throws Exception {
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        source.enableIndependentInteraction();
        assertTrue(source.importFrame(image()));
        assertTrue(source.importBackground(image()));
        CustomOverlayLayout.Element background = source.elements[CustomOverlayLayout.BACKGROUND];
        background.x = 15; background.y = 20; background.width = 280; background.height = 140;
        background.imageFit = CustomOverlayLayout.IMAGE_FREE;
        background.eraseMask = BackgroundEraseMask.segment(100, 200, 300, 400, 50, 60)
                + BackgroundEraseMask.shape(BackgroundEraseMask.SQUARE, 0, 0, 200, 300)
                + BackgroundEraseMask.shape(BackgroundEraseMask.CIRCLE, 400, 500, 800, 900)
                + BackgroundEraseMask.shape(BackgroundEraseMask.DIAMOND, 1000, 1100, 2000, 2100)
                + BackgroundEraseMask.polygon(new int[]{-1000,-1000, 900,100, 800,500, 200,700}, 4)
                + BackgroundEraseMask.shape(BackgroundEraseMask.CIRCLE, 8000,8000,12000,12000);
        CustomOverlayLayout.Element frame = source.elements[CustomOverlayLayout.CUSTOM_FRAME];
        frame.width = 320; frame.height = 180;
        source.constrain(background); source.constrain(frame);
        source.resize(40, 30);
        source.moveInteraction(100, 60);
        byte[] archive = CustomOverlayArchive.exportLayout(context(), source, "default", false);
        CustomOverlayLayout restored = CustomOverlayArchive.read(context(), new ByteArrayInputStream(archive)).layout;
        assertTrue(source.sameContent(restored));
        assertTrue(restored.needsSeparateTouch(restored.visualBounds()));
        assertEquals(320, restored.visualBounds().width());
        assertEquals(40, restored.width);
    }

    @Test public void recordingStatusIconAndColorsSurviveArchive() throws Exception {
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        source.enableIndependentInteraction();
        source.addElement(CustomOverlayLayout.RECORDING_STATUS);
        CustomOverlayLayout.Element status = source.elements[CustomOverlayLayout.RECORDING_STATUS];
        status.imageData = image();
        status.recordingColor = 0xff00aaff;
        status.idleColor = 0xff777777;
        status.hideWhenIdle = true;
        status.opacity = 170;
        status.recordingHue = 90;
        status.idleHue = -45;
        status.colorizeIdle = true;
        byte[] archive = CustomOverlayArchive.exportLayout(context(), source, "default", false);
        CustomOverlayLayout restored = CustomOverlayArchive.read(context(), new ByteArrayInputStream(archive)).layout;
        assertTrue(source.sameContent(restored));
        assertTrue(restored.elements[CustomOverlayLayout.RECORDING_STATUS].statusVisible(true));
        assertFalse(restored.elements[CustomOverlayLayout.RECORDING_STATUS].statusVisible(false));
    }

    @Test public void resolutionsKeepTheirStylesAndDoNotChangeOlderLayouts() throws Exception {
        int display = CustomOverlayLayout.DISPLAY_RESOLUTION;
        int surface = CustomOverlayLayout.SURFACE_RESOLUTION;
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        source.addElement(display);
        source.addElement(surface);
        source.elements[display].prefix = "";
        source.elements[surface].prefix = "Game ";
        source.elements[surface].bold = true;
        byte[] archive = CustomOverlayArchive.exportLayout(context(), source, "default", false);
        CustomOverlayLayout restored = CustomOverlayArchive.read(context(), new ByteArrayInputStream(archive)).layout;
        assertTrue(source.sameContent(restored));

        JSONObject data = CustomOverlayStore.encode(source);
        org.json.JSONArray elements = data.getJSONArray("elements");
        while (elements.length() > display) elements.remove(elements.length() - 1);
        CustomOverlayLayout old = CustomOverlayArchive.validateLayout(data);
        assertFalse(old.elements[display].enabled);
        assertFalse(old.elements[surface].enabled);
        assertEquals("DISP ", old.elements[display].prefix);
        assertEquals("RES ", old.elements[surface].prefix);
        assertEquals(source.maskBits(), old.maskBits());
    }

    @Test public void durationRoundTripsAndOlderArchivesKeepItDisabled() throws Exception {
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        int id = CustomOverlayLayout.SESSION_DURATION;
        source.addElement(id);
        source.elements[id].prefix = "TIME ";
        byte[] archive = CustomOverlayArchive.exportLayout(context(), source, "default", false);
        CustomOverlayLayout restored = CustomOverlayArchive.read(context(), new ByteArrayInputStream(archive)).layout;
        assertTrue(source.sameContent(restored));
        source.elements[id].enabled = false;
        source.elements[id].prefix = "";
        JSONObject data = CustomOverlayStore.encode(new CustomOverlayLayout(0));
        org.json.JSONArray array = data.getJSONArray("elements");
        while (array.length() > id) array.remove(array.length() - 1);
        assertFalse(CustomOverlayArchive.validateLayout(data).elements[id].enabled);
    }

    @Test public void preStatusArchiveDefaultsToDisabledIndicator() throws Exception {
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        org.json.JSONObject data = CustomOverlayStore.encode(source);
        org.json.JSONArray array = data.getJSONArray("elements");
        while (array.length() > CustomOverlayLayout.RECORDING_STATUS) array.remove(array.length() - 1);
        CustomOverlayLayout restored = CustomOverlayArchive.validateLayout(data);
        assertFalse(restored.elements[CustomOverlayLayout.RECORDING_STATUS].enabled);
        assertTrue(source.sameContent(restored));
    }
    @Test public void cutoutsCoverBackgroundCornersFromOutside() {
        android.graphics.Path path = new android.graphics.Path();
        android.graphics.Region region = new android.graphics.Region();
        android.graphics.Region bounds = new android.graphics.Region(0, 0, 100, 100);
        for (int shape = BackgroundEraseMask.SQUARE; shape <= BackgroundEraseMask.DIAMOND; shape++) {
            BackgroundEraseMask.build(path, BackgroundEraseMask.shape(shape, -3000,-3000,3000,3000),
                    0,0,100,100);
            region.setPath(path, bounds);
            assertTrue(region.contains(0,0));
            assertFalse(region.contains(90,90));
            BackgroundEraseMask.build(path, BackgroundEraseMask.shape(shape,7000,7000,13000,13000),
                    0,0,100,100);
            region.setPath(path, bounds);
            assertTrue(region.contains(99,99));
        }
        BackgroundEraseMask.build(path, BackgroundEraseMask.polygon(
                new int[]{-1000,-1000,11000,-1000,11000,11000,-1000,11000},4), 0,0,100,100);
        region.setPath(path,bounds);
        assertTrue(region.contains(0,0));
        assertTrue(region.contains(99,99));
    }

    @Test public void overlappingCutsNeverRestoreEarlierPixels() {
        android.graphics.Path path = new android.graphics.Path();
        android.graphics.Region region = new android.graphics.Region();
        android.graphics.Region bounds = new android.graphics.Region(0,0,100,100);
        String first = BackgroundEraseMask.shape(BackgroundEraseMask.SQUARE, 0,0,6000,6000);
        String polygon = BackgroundEraseMask.polygon(new int[]{3000,3000,9000,3000,9000,9000,3000,9000},4);
        String circle = BackgroundEraseMask.shape(BackgroundEraseMask.CIRCLE, 2000,2000,8000,8000);
        BackgroundEraseMask.build(path, first + polygon, 0,0,100,100);
        BackgroundEraseMask.build(path, first + polygon + circle + first, 0,0,100,100);
        region.setPath(path,bounds);
        assertTrue(region.contains(10,10));
        assertTrue(region.contains(45,45));
        assertTrue(region.contains(85,85));
        assertFalse(region.contains(95,5));
    }

    @Test public void frameSilhouetteFillsClosedInteriorAndExcludesExterior() {
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(9,9,android.graphics.Bitmap.Config.ARGB_8888);
        for (int y = 2; y <= 6; y++) for (int x = 2; x <= 6; x++)
            if (x == 2 || x == 6 || y == 2 || y == 6) bitmap.setPixel(x,y,0xffffffff);
        android.graphics.Region region = new android.graphics.Region();
        region.setPath(FrameInteriorMask.build(bitmap), new android.graphics.Region(0,0,9,9));
        assertTrue(region.contains(4,4));
        assertTrue(region.contains(2,4));
        assertFalse(region.contains(0,0));
        bitmap.recycle();
    }

    @Test public void allCustomizationFieldsSurviveSaveReloadDuplicateAndArchive() throws Exception {
        SharedPreferences prefs = context().getSharedPreferences("f6_layout_test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        try {
            CustomOverlayLayout source = new CustomOverlayLayout(0);
            source.name = "F6 combined layout";
            source.enableIndependentInteraction();
            source.resize(72, 48);
            source.moveInteraction(110, 90);
            source.showDefaultOutline = false;
            source.recordingStatusBorder = false;
            source.addElement(CustomOverlayLayout.POWER);
            source.addElement(CustomOverlayLayout.BATTERY_LEVEL);
            source.addElement(CustomOverlayLayout.RECORDING_STATUS);
            source.resizeGraph(true, 210);
            source.resizeGraph(false, 40);
            assertTrue(source.importFrame(image()));
            assertTrue(source.importBackground(image()));
            assertTrue(source.importIcon(image()) >= 0);
            CustomOverlayLayout.Element frame = source.elements[CustomOverlayLayout.CUSTOM_FRAME];
            frame.x = 30; frame.y = 40; frame.width = 240; frame.height = 120;
            frame.scalePercent = 125; frame.opacity = 199; frame.imageHue = -88;
            source.constrain(frame);
            CustomOverlayLayout.Element back = source.elements[CustomOverlayLayout.BACKGROUND];
            back.fitToFrame = true;
            back.imageFit = CustomOverlayLayout.IMAGE_FREE;
            back.imageWidthScale = 156; back.imageHeightScale = 179;
            back.imageX = 650; back.imageY = 310; back.imageHue = 93; back.opacity = 185;
            back.eraseMask = BackgroundEraseMask.shape(BackgroundEraseMask.SQUARE,-1000,-1000,1000,2000)
                    + BackgroundEraseMask.shape(BackgroundEraseMask.DIAMOND,2000,1000,4000,3000)
                    + BackgroundEraseMask.shape(BackgroundEraseMask.CIRCLE,8000,8000,12000,12000)
                    + BackgroundEraseMask.polygon(new int[]{-1000,2000,1000,2000,1000,4000,-1000,4000},4);
            source.syncBackgroundToFrame();
            CustomOverlayLayout.Element status = source.elements[CustomOverlayLayout.RECORDING_STATUS];
            status.imageData = image(); status.recordingHue = 77; status.idleHue = -60;
            status.recordingColor = 0xff0099ff; status.idleColor = 0xffabcdef;
            status.colorizeIdle = true; status.hideWhenIdle = true; status.opacity = 123;
            source.constrain(status);
            int first = CustomOverlayStore.saveNew(prefs, source);
            CustomOverlayLayout loaded = CustomOverlayStore.load(prefs, first);
            assertTrue("Preference round trip", source.sameContent(loaded));
            // Switch cache owner, so reloading cannot accidentally reuse the cached instance.
            CustomOverlayStore.load(context().getSharedPreferences("f6_other_cache", Context.MODE_PRIVATE), first);
            CustomOverlayLayout reloaded = CustomOverlayStore.load(prefs, first);
            assertNotSame(loaded, reloaded);
            assertTrue("Reload", source.sameContent(reloaded));
            CustomOverlayLayout duplicate = reloaded.copy();
            duplicate.name = "Duplicate";
            int second = CustomOverlayStore.saveNew(prefs, duplicate);
            assertNotEquals(first, second);
            assertTrue(duplicate.sameContent(CustomOverlayStore.load(prefs, second)));
            assertTrue(source.sameContent(CustomOverlayStore.load(prefs, first)));
            byte[] archive = CustomOverlayArchive.exportLayout(context(), reloaded, "default", false);
            CustomOverlayLayout imported = CustomOverlayArchive.read(context(), new ByteArrayInputStream(archive)).layout;
            assertTrue("Portable archive round trip", source.sameContent(imported));
            assertEquals(source.maskBits(), imported.maskBits());
            assertTrue(imported.backgroundFollowsFrame());
            assertTrue(imported.needsSeparateTouch(imported.visualBounds()));
        } finally { prefs.edit().clear().commit(); }
    }

    @Test public void malformedEraseMaskIsRejectedInsteadOfSilentlyRestoringBackground() throws Exception {
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        JSONObject data = CustomOverlayStore.encode(source);
        JSONObject bg = data.getJSONArray("elements").getJSONObject(CustomOverlayLayout.BACKGROUND);
        for (String bad : new String[]{"broken;", ";", "1,0,0,100,100;;", "P,0,0,100,100;"}) {
            bg.put("eraseMask", bad);
            try {
                CustomOverlayArchive.validateLayout(data);
                fail("Invalid mask accepted: " + bad);
            } catch (IOException expected) {
                assertEquals("Invalid background erase mask", expected.getMessage());
            }
        }
    }
}

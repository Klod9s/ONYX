package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class CustomOverlayStoreInstrumentedTest {
    @Test public void slotsPersistIndependentlyAndDriveMetricMask() {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences p = c.getSharedPreferences("custom_overlay_test", Context.MODE_PRIVATE);
        p.edit().clear().commit();
        try {
            for (int i = 0; i < CustomOverlayLayout.SLOT_COUNT; i++) {
                int style = CustomOverlayLayout.FIRST_STYLE + i;
                CustomOverlayLayout l = CustomOverlayStore.load(p, style).copy();
                l.name = "Game " + i;
                l.resize(100 + i, 48);
                for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
                l.elements[CustomOverlayLayout.GPU].enabled = true;
                l.scaleElement(CustomOverlayLayout.GPU, 75);
                l.elements[CustomOverlayLayout.LABEL_START + CustomOverlayLayout.GPU].icon = true;
                CustomOverlayStore.save(p, style, l);
            }
            for (int i = 0; i < CustomOverlayLayout.SLOT_COUNT; i++) {
                int style = CustomOverlayLayout.FIRST_STYLE + i;
                CustomOverlayLayout l = CustomOverlayStore.load(p, style);
                assertEquals("Game " + i, l.name);
                assertEquals(100 + i, l.width);
                assertEquals(75, l.elements[CustomOverlayLayout.GPU].scalePercent);
                assertTrue(l.elements[CustomOverlayLayout.LABEL_START + CustomOverlayLayout.GPU].icon);
                p.edit().putInt("overlay_style", style).apply();
                assertEquals(MetricMask.GPU_USAGE, MetricMask.fromOverlaySettings(
                        new OverlayProfileStore.Config(p, null, false)).bits);
            }
            assertNull(CustomOverlayStore.load(p, 1));
            assertNull(CustomOverlayStore.load(p, 7));
        } finally {
            p.edit().clear().commit();
        }
    }
    @Test public void importedImagesAndColorsRoundTripWithLayout() {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences p = c.getSharedPreferences("custom_overlay_import_test", Context.MODE_PRIVATE);
        p.edit().clear().commit();
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(
                8, 4, android.graphics.Bitmap.Config.ARGB_8888);
        try {
            image.eraseColor(0x80ff0000);
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bytes));
            String encoded = android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP);
            int style = CustomOverlayLayout.FIRST_STYLE;
            CustomOverlayLayout draft = CustomOverlayStore.load(p, style).copy();
            int id = draft.importIcon(encoded);
            assertEquals(CustomOverlayLayout.IMPORT_START, id);
            draft.elements[id].customColor = 0xff00ff00;
            draft.elements[CustomOverlayLayout.FPS].customColor = 0xffff6600;
            CustomOverlayStore.save(p, style, draft);
            CustomOverlayLayout stored = CustomOverlayStore.load(p, style);
            assertTrue(stored.elements[id].enabled);
            assertEquals(encoded, stored.elements[id].imageData);
            assertEquals(Integer.valueOf(0xff00ff00), stored.elements[id].customColor);
            assertEquals(Integer.valueOf(0xffff6600), stored.elements[CustomOverlayLayout.FPS].customColor);
            android.graphics.Bitmap decoded = OverlayIconImporter.decode(stored.elements[id].imageData);
            assertNotNull(decoded);
            try {
                assertEquals(8, decoded.getWidth());
                assertEquals(4, decoded.getHeight());
                assertEquals(128, android.graphics.Color.alpha(decoded.getPixel(0, 0)));
            } finally {
                decoded.recycle();
            }
            assertNull(OverlayIconImporter.decode("invalid!"));
        } finally {
            image.recycle();
            p.edit().clear().commit();
        }
    }

    @Test public void genericLabelAndThermalIconRoundTrip() {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences p = c.getSharedPreferences("custom_overlay_thermal_test", Context.MODE_PRIVATE);
        p.edit().clear().commit();
        try {
            int style = CustomOverlayLayout.FIRST_STYLE;
            CustomOverlayLayout draft = CustomOverlayStore.load(p, style).copy();
            int id = draft.addCustomLabel();
            draft.elements[id].label = "Custom text";
            draft.addElement(CustomOverlayLayout.THERMAL_ICON);
            draft.elements[CustomOverlayLayout.THERMAL_ICON].customColor = 0xff11aa22;
            CustomOverlayStore.save(p, style, draft);
            CustomOverlayLayout stored = CustomOverlayStore.load(p, style);
            assertEquals("Custom text", stored.elements[id].label);
            assertTrue(stored.elements[CustomOverlayLayout.THERMAL_ICON].enabled);
            assertEquals(Integer.valueOf(0xff11aa22), stored.elements[CustomOverlayLayout.THERMAL_ICON].customColor);
            assertTrue((stored.maskBits() & MetricMask.THERMAL) != 0);
        } finally {
            p.edit().clear().commit();
        }
    }

    @Test public void duplicatedStripPreservesGraphRangeAndSeparators() {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences p = c.getSharedPreferences("custom_overlay_separator_test", Context.MODE_PRIVATE);
        p.edit().clear().commit();
        try {
            int style = CustomOverlayLayout.FIRST_STYLE;
            CustomOverlayLayout l = CustomOverlayPresets.create(1, MetricMask.FPS
                    | MetricMask.FRAME_PACING | MetricMask.CPU_USAGE | MetricMask.GPU_USAGE);
            int dot = l.addDecoration(CustomOverlayLayout.DOT);
            l.elements[dot].customColor = 0xff123456;
            CustomOverlayStore.save(p, style, l);
            CustomOverlayLayout stored = CustomOverlayStore.load(p, style);
            assertEquals(20, stored.elements[CustomOverlayLayout.GRAPH].graphRange);
            assertEquals("CPU ", stored.elements[CustomOverlayLayout.CPU].prefix);
            assertEquals(CustomOverlayLayout.DOT, stored.elements[dot].decoration);
            assertEquals(Integer.valueOf(0xff123456), stored.elements[dot].customColor);
            assertEquals(l.maskBits(), stored.maskBits());
        } finally {
            p.edit().clear().commit();
        }
    }

    @Test public void onlySavedLayoutsAreListedAndCreationUsesFreeSlots() {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences p = c.getSharedPreferences("custom_overlay_creation_test", Context.MODE_PRIVATE);
        p.edit().clear().commit();
        try {
            int first = CustomOverlayLayout.FIRST_STYLE;
            assertTrue(CustomOverlayStore.savedStyles(p).isEmpty());
            assertEquals(first, CustomOverlayStore.firstFreeStyle(p));
            CustomOverlayLayout draft = CustomOverlayStore.load(p, first).copy();
            draft.name = "New layout";
            // Opening and cancelling an editor must not create a saved slot.
            assertTrue(CustomOverlayStore.savedStyles(p).isEmpty());
            CustomOverlayStore.save(p, first, draft);
            assertEquals(java.util.Collections.singletonList(first), CustomOverlayStore.savedStyles(p));
            assertEquals(first + 1, CustomOverlayStore.firstFreeStyle(p));
            // Preserve previously selected default layouts without affecting other slots.
            CustomOverlayStore.preserveReferencedStyle(p, first + 3);
            CustomOverlayStore.preserveReferencedStyle(p, first);
            CustomOverlayStore.preserveReferencedStyle(p, 0);
            assertEquals(java.util.Arrays.asList(first, first + 3), CustomOverlayStore.savedStyles(p));
            assertEquals("New layout", CustomOverlayStore.load(p, first).name);
            assertEquals(first + 1, CustomOverlayStore.firstFreeStyle(p));
            for (int style = first; style < first + CustomOverlayLayout.SLOT_COUNT; style++) {
                CustomOverlayStore.preserveReferencedStyle(p, style);
            }
            assertEquals(CustomOverlayLayout.SLOT_COUNT, CustomOverlayStore.savedStyles(p).size());
            assertEquals(-1, CustomOverlayStore.firstFreeStyle(p));
        } finally {
            p.edit().clear().commit();
        }
    }
}

package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class OverlayFontAndBatteryInstrumentedTest {
    @Test public void importedFontIsListedAndDuplicateImportReusesId() throws Exception {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File font = new File("/system/fonts/Roboto-Regular.ttf");
        assumeTrue(font.isFile() && font.length() <= 4 * 1024 * 1024);
        List<String> before = OverlayFonts.imported(c);
        String id = OverlayFonts.importFont(c, Uri.fromFile(font));
        try {
            assertTrue(OverlayFonts.imported(c).contains(id));
            assertEquals(id, OverlayFonts.importFont(c, Uri.fromFile(font)));
            if (!before.contains(id)) {
                assertEquals("Roboto-Regular", OverlayFonts.label(c, id));
                SharedPreferences p = c.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE);
                String old = p.getString(OverlayProfileStore.FONT, null);
                try {
                    p.edit().putString(OverlayProfileStore.FONT, id).commit();
                    assertTrue(OverlayFonts.inUse(c, id));
                    assertFalse(OverlayFonts.delete(c, id));
                } finally {
                    if (old == null) p.edit().remove(OverlayProfileStore.FONT).commit();
                    else p.edit().putString(OverlayProfileStore.FONT, old).commit();
                }
                assertTrue(OverlayFonts.delete(c, id));
                assertFalse(OverlayFonts.imported(c).contains(id));
            }
        } finally {
            if (!before.contains(id) && OverlayFonts.imported(c).contains(id)) OverlayFonts.delete(c, id);
        }
    }

    @Test public void batteryElementPersistsAndOldLayoutsKeepItDisabled() throws Exception {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences p = c.getSharedPreferences("battery_element_test", Context.MODE_PRIVATE);
        int style = CustomOverlayLayout.FIRST_STYLE;
        int id = CustomOverlayLayout.BATTERY_LEVEL;
        p.edit().clear().commit();
        try {
            CustomOverlayLayout layout = new CustomOverlayLayout(0);
            layout.addElement(id);
            layout.elements[id].prefix = "BAT ";
            CustomOverlayStore.save(p, style, layout);
            CustomOverlayLayout loaded = CustomOverlayStore.load(p, style);
            assertTrue(loaded.elements[id].enabled);
            assertEquals("BAT ", loaded.elements[id].prefix);
            assertTrue((loaded.maskBits() & MetricMask.BATTERY_LEVEL) != 0);

            JSONObject saved = new JSONObject(p.getString("builder_layout_0", ""));
            JSONArray oldElements = new JSONArray();
            JSONArray elements = saved.getJSONArray("elements");
            for (int i = 0; i < id; i++) oldElements.put(elements.get(i));
            saved.put("elements", oldElements);
            p.edit().putString("builder_layout_0", saved.toString()).commit();
            CustomOverlayLayout old = CustomOverlayStore.load(p, style);
            assertFalse(old.elements[id].enabled);
            assertEquals(0, old.maskBits() & MetricMask.BATTERY_LEVEL);
            assertEquals(layout.backgroundRadius(), old.backgroundRadius());
        } finally {
            p.edit().clear().commit();
        }
    }
}

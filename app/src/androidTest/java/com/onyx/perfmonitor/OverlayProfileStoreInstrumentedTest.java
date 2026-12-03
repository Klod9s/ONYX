package com.onyx.perfmonitor;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.Map;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class OverlayProfileStoreInstrumentedTest {
    @Test public void profilesAreIndependentAndHiddenOverlayRequestsNoMetrics() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String a = "com.onyx.test.profile.a", b = "com.onyx.test.profile.b";
        OverlayProfileStore.remove(context, a);
        OverlayProfileStore.remove(context, b);
        try {
            Map<String, Object> original = OverlayProfileStore.global(context).copySettings();
            Map<String, Object> draft = OverlayProfileStore.global(context).copySettings();
            for (String key : OverlayProfileStore.BOOLEAN_KEYS) draft.put(key, false);
            draft.put("show_gpu", true);
            draft.put("overlay_scale", 75);
            OverlayProfileStore.save(context, a, false, draft);
            OverlayProfileStore.save(context, b, true, original);

            OverlayProfileStore.Config profile = OverlayProfileStore.resolve(context, a);
            assertEquals(75, profile.getInt("overlay_scale", 100));
            assertEquals(MetricMask.GPU_USAGE, MetricMask.fromOverlaySettings(profile).bits);
            assertTrue(OverlayProfileStore.resolve(context, b).hidden);
            assertEquals(0, MetricMask.fromOverlaySettings(OverlayProfileStore.resolve(context, b)).bits);
            assertEquals(original, OverlayProfileStore.global(context).copySettings());

            OverlayProfileStore.remove(context, a);
            assertEquals(original, OverlayProfileStore.resolve(context, a).copySettings());
            assertTrue(OverlayProfileStore.resolve(context, b).hidden);
        } finally {
            OverlayProfileStore.remove(context, a);
            OverlayProfileStore.remove(context, b);
        }
    }
    @Test public void hiddenProfileSurvivesUnknownForegroundUntilConfirmedSwitch() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String hidden = "com.onyx.test.hidden";
        String visible = "com.onyx.test.visible";
        OverlayProfileStore.clearForeground();
        try {
            OverlayProfileStore.save(context, hidden, true,
                    OverlayProfileStore.global(context).copySettings());
            OverlayProfileStore.publishForeground(hidden);
            OverlayProfileStore.publishForeground("");
            assertEquals("", OverlayProfileStore.currentPackage());
            assertTrue(OverlayProfileStore.resolveForeground(context, "").hidden);
            assertEquals(hidden, OverlayProfileStore.lastConfirmedPackage());
            OverlayProfileStore.publishForeground(visible);
            assertFalse(OverlayProfileStore.resolveForeground(context, visible).hidden);
            assertEquals(visible, OverlayProfileStore.lastConfirmedPackage());
        } finally {
            OverlayProfileStore.remove(context, hidden);
            OverlayProfileStore.clearForeground();
        }
    }
}

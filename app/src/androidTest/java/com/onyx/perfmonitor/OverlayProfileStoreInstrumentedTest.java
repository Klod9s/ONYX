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
    @Test public void lateMetricsSampleCannotRestoreHiddenForeground() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String hidden = "com.onyx.test.stalehidden", visible = "com.onyx.test.newforeground";
        OverlayProfileStore.clearForeground();
        OverlayMetricsStore.setAppSamplingNeeded(false);
        int generation = OverlayMetricsStore.claimServiceSampling();
        try {
            OverlayProfileStore.save(context, hidden, true,
                    OverlayProfileStore.global(context).copySettings());
            OverlayMetricsStore.publishOwnedForeground(generation, hidden);
            assertTrue(OverlayProfileStore.resolveForeground(context,
                    OverlayProfileStore.currentPackage()).hidden);
            Sample delayed = new Sample();
            delayed.app = hidden;
            OverlayMetricsStore.publishOwnedForeground(generation, visible);
            assertTrue(new OverlayMetricsStore(context).publishOwnedSample(delayed, "ROOT", generation));
            assertEquals(visible, OverlayProfileStore.lastConfirmedPackage());
            assertFalse(OverlayProfileStore.resolveForeground(context,
                    OverlayProfileStore.currentPackage()).hidden);
        } finally {
            OverlayMetricsStore.releaseServiceSampling(generation);
            OverlayProfileStore.remove(context, hidden);
            OverlayProfileStore.clearForeground();
        }
    }

    @Test public void interactionUpdatesAreIndependentAndSurviveProfileEdits() {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String a = "com.onyx.test.interaction.a", b = "com.onyx.test.interaction.b";
        try {
            Map<String, Object> draft = OverlayProfileStore.global(c).copySettings();
            draft.put(OverlayProfileStore.LOCKED, false);
            OverlayProfileStore.save(c, a, false, draft);
            OverlayProfileStore.save(c, b, false, draft);
            Map<String, Object> oldDraft = OverlayProfileStore.resolve(c, a).copySettings();
            OverlayProfileStore.saveInteraction(c, a, OverlayProfileStore.LOCKED, true);
            OverlayProfileStore.saveInteraction(c, a, OverlayProfileStore.PORTRAIT_POSITION, 1234);
            OverlayProfileStore.saveInteraction(c, a, OverlayProfileStore.LANDSCAPE_POSITION, 5678);
            OverlayProfileStore.save(c, a, false, oldDraft);
            assertTrue(OverlayProfileStore.resolve(c, a).getBoolean(OverlayProfileStore.LOCKED, false));
            assertFalse(OverlayProfileStore.resolve(c, b).getBoolean(OverlayProfileStore.LOCKED, true));
            assertEquals(1234, OverlayProfileStore.resolve(c, a).getInt(OverlayProfileStore.PORTRAIT_POSITION, -1));
            assertEquals(5678, OverlayProfileStore.resolve(c, a).getInt(OverlayProfileStore.LANDSCAPE_POSITION, -1));
            oldDraft.put(OverlayProfileStore.RESET_POSITION, true);
            OverlayProfileStore.save(c, a, false, oldDraft);
            assertEquals(OverlayProfileStore.global(c).getInt(OverlayProfileStore.PORTRAIT_POSITION, -1),
                    OverlayProfileStore.resolve(c, a).getInt(OverlayProfileStore.PORTRAIT_POSITION, -1));
            OverlayProfileStore.remove(c, a);
            OverlayProfileStore.saveInteraction(c, a, OverlayProfileStore.LOCKED, true);
            assertFalse(OverlayProfileStore.prefs(c).contains(a));
        } finally {
            OverlayProfileStore.remove(c, a);
            OverlayProfileStore.remove(c, b);
        }
    }
    @Test public void visibleProfileSurvivesShadeAndUnknownForeground() {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String game = "com.onyx.test.shadegame", other = "com.onyx.test.unprofiled";
        OverlayProfileStore.clearForeground();
        try {
            Map<String, Object> draft = OverlayProfileStore.global(c).copySettings();
            for (String key : OverlayProfileStore.BOOLEAN_KEYS) draft.put(key, false);
            draft.put("show_gpu", true);
            draft.put("overlay_style", 1);
            draft.put(OverlayProfileStore.LOCKED, true);
            OverlayProfileStore.save(c, game, false, draft);
            OverlayProfileStore.saveInteraction(c, game, OverlayProfileStore.LANDSCAPE_POSITION, 1234);
            OverlayProfileStore.publishForeground(game);
            // The sampling resolver may see SystemUI before the worker publishes it.
            assertEquals(game, OverlayProfileStore.resolveForeground(c, "com.android.systemui").profilePackage);
            OverlayProfileStore.publishForeground("com.android.systemui");
            assertEquals(game, OverlayProfileStore.lastConfirmedPackage());
            OverlayProfileStore.Config config = OverlayProfileStore.resolveForeground(c, OverlayProfileStore.currentPackage());
            assertEquals(game, config.profilePackage);
            assertEquals(1, config.getInt("overlay_style", 0));
            assertTrue(config.getBoolean(OverlayProfileStore.LOCKED, false));
            assertEquals(1234, config.getInt(OverlayProfileStore.LANDSCAPE_POSITION, -1));
            assertEquals(MetricMask.GPU_USAGE, MetricMask.fromOverlaySettings(config).bits);
            OverlayProfileStore.publishForeground("");
            assertEquals(game, OverlayProfileStore.resolveForeground(c, "").profilePackage);
            OverlayProfileStore.publishForeground(other);
            assertEquals("", OverlayProfileStore.resolveForeground(c, other).profilePackage);
        } finally {
            OverlayProfileStore.remove(c, game);
            OverlayProfileStore.clearForeground();
        }
    }

    @Test public void newAndLegacyProfilesDefaultToUnlockedEvenIfGlobalIsLocked() {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        android.content.SharedPreferences global = c.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE);
        String key = OverlayProfileStore.LOCKED, pkg = "com.onyx.test.newlock";
        boolean existed = global.contains(key), prior = global.getBoolean(key, false);
        try {
            global.edit().putBoolean(key, true).apply();
            OverlayProfileStore.remove(c, pkg);
            OverlayProfileStore.save(c, pkg, false, OverlayProfileStore.global(c).copySettings());
            assertFalse(OverlayProfileStore.resolve(c, pkg).getBoolean(key, true));
            android.content.SharedPreferences profiles = OverlayProfileStore.prefs(c);
            org.json.JSONObject legacy = new org.json.JSONObject(profiles.getString(pkg, "{}"));
            legacy.remove(key);
            profiles.edit().putString(pkg, legacy.toString()).apply();
            assertFalse(OverlayProfileStore.resolve(c, pkg).getBoolean(key, true));
            OverlayProfileStore.saveInteraction(c, pkg, key, true);
            assertTrue(OverlayProfileStore.resolve(c, pkg).getBoolean(key, false));
        } catch (org.json.JSONException error) {
            throw new AssertionError(error);
        } finally {
            OverlayProfileStore.remove(c, pkg);
            if (existed) global.edit().putBoolean(key, prior).apply();
            else global.edit().remove(key).apply();
        }
    }

    @Test public void fullOpacityOverridesAreIndependentAndInheritanceIsLive() {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        android.content.SharedPreferences global = c.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE);
        String key = OverlayInteractionPolicy.FULL_OPACITY;
        String a = "com.onyx.test.opacity.a", b = "com.onyx.test.opacity.b", inherited = "com.onyx.test.opacity.inherit";
        boolean existed = global.contains(key), previous = global.getBoolean(key, false);
        try {
            global.edit().putBoolean(key, false).apply();
            Map<String,Object> draft = OverlayProfileStore.global(c).copySettings();
            OverlayProfileStore.save(c, inherited, false, draft);
            draft.put(key, true);
            draft.put(OverlayProfileStore.LOCKED, true);
            OverlayProfileStore.save(c, a, false, draft);
            draft.put(key, false);
            OverlayProfileStore.save(c, b, false, draft);
            assertTrue(OverlayProfileStore.resolve(c,a).getBoolean(key,false));
            assertFalse(OverlayProfileStore.resolve(c,b).getBoolean(key,true));
            assertNull(OverlayProfileStore.resolve(c,inherited).fullOpacityOverride());
            assertFalse(OverlayProfileStore.resolve(c,inherited).getBoolean(key,false));
            global.edit().putBoolean(key,true).apply();
            assertTrue(OverlayProfileStore.resolve(c,inherited).getBoolean(key,false));
            assertFalse(OverlayProfileStore.resolve(c,b).getBoolean(key,true));
            Map<String,Object> edit = OverlayProfileStore.resolve(c,a).copySettings();
            assertEquals(Boolean.TRUE, edit.get(key));
            edit.put(key,null);
            OverlayProfileStore.save(c,a,false,edit);
            assertNull(OverlayProfileStore.resolve(c,a).fullOpacityOverride());
            assertTrue(OverlayProfileStore.resolve(c,a).getBoolean(OverlayProfileStore.LOCKED,false));
            global.edit().putBoolean(key,false).apply();
            assertFalse(OverlayProfileStore.resolve(c,a).getBoolean(key,true));
        } finally {
            OverlayProfileStore.remove(c,a);
            OverlayProfileStore.remove(c,b);
            OverlayProfileStore.remove(c,inherited);
            if (existed) global.edit().putBoolean(key,previous).apply();
            else global.edit().remove(key).apply();
        }
    }
}

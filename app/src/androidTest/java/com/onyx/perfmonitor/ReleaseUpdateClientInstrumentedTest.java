package com.onyx.perfmonitor;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ReleaseUpdateClientInstrumentedTest {
    private JSONObject release(String tag, boolean pre, boolean draft, boolean apk) throws Exception {
        return new JSONObject().put("tag_name", tag).put("prerelease", pre).put("draft", draft)
                .put("body", "## What's new\n- **Improved overlay**")
                .put("assets", new JSONArray().put(new JSONObject().put("name", apk ? "ONYX.apk" : "source.zip")));
    }

    @Test public void selectsHighestEligiblePublishedApkNotFirstResult() throws Exception {
        JSONArray list = new JSONArray().put(release("v1.4.1-beta.2", true, false, true))
                .put(release("v1.4.1-beta.10", true, false, true))
                .put(release("v2.0.0", false, true, true))
                .put(release("v1.9.0", false, false, false));
        ReleaseUpdateClient.Release best = ReleaseUpdateClient.select(list, "1.4.1-beta.1");
        assertEquals("v1.4.1-beta.10", best.tag);
        assertEquals("https://github.com/Klod9s/ONYX/releases/tag/v1.4.1-beta.10", best.url());
        assertTrue(best.notes.contains("Improved overlay"));
        assertNull(ReleaseUpdateClient.select(list, "1.4.1"));
    }
}

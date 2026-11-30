package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.XmlResourceParser;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class BackupPolicyInstrumentedTest {

    private Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    @Test
    public void applicationBackupIsDisabled() throws Exception {
        ApplicationInfo info = context().getPackageManager().getApplicationInfo(
                context().getPackageName(), 0);
        assertFalse((info.flags & ApplicationInfo.FLAG_ALLOW_BACKUP) != 0);
    }

    @Test
    public void legacyBackupRulesExcludeFilesAndSharedPreferences() {
        Map<String, Set<String>> exclusions = readExclusions(R.xml.backup_rules);

        assertEquals(setOf("."), exclusions.get("file"));
        assertEquals(setOf("."), exclusions.get("sharedpref"));
        assertEquals(2, exclusions.size());
    }

    @Test
    public void modernBackupRulesExcludeFilesAndSharedPreferencesFromCloudAndTransfer() {
        Map<String, Set<String>> exclusions = readExclusions(R.xml.data_extraction_rules);

        assertEquals(setOf("."), exclusions.get("cloud-backup:file"));
        assertEquals(setOf("."), exclusions.get("cloud-backup:sharedpref"));
        assertEquals(setOf("."), exclusions.get("device-transfer:file"));
        assertEquals(setOf("."), exclusions.get("device-transfer:sharedpref"));
        assertEquals(4, exclusions.size());
    }

    private Map<String, Set<String>> readExclusions(int resourceId) {
        Map<String, Set<String>> exclusions = new HashMap<>();
        String section = "";
        try (XmlResourceParser parser = context().getResources().getXml(resourceId)) {
            int event;
            while ((event = parser.next()) != XmlResourceParser.END_DOCUMENT) {
                if (event != XmlResourceParser.START_TAG) continue;

                String tag = parser.getName();
                if ("cloud-backup".equals(tag) || "device-transfer".equals(tag)) {
                    section = tag;
                } else if ("exclude".equals(tag)) {
                    String domain = parser.getAttributeValue(null, "domain");
                    String path = parser.getAttributeValue(null, "path");
                    assertTrue("Backup exclusion must declare a domain", domain != null);
                    assertTrue("Backup exclusion must declare a path", path != null);
                    String key = section.isEmpty() ? domain : section + ":" + domain;
                    exclusions.computeIfAbsent(key, ignored -> new HashSet<>()).add(path);
                }
            }
        } catch (Exception e) {
            throw new AssertionError("Unable to read backup rules resource", e);
        }
        return exclusions;
    }

    private Set<String> setOf(String value) {
        Set<String> values = new HashSet<>();
        values.add(value);
        return values;
    }
}

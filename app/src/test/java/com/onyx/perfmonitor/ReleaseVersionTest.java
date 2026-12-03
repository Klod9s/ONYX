package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class ReleaseVersionTest {
    @Test public void numericVersionsAndBetaRevisionsCompareCorrectly() {
        assertTrue(ReleaseVersion.eligible("v1.4.1-beta.10", true, "1.4.1-beta.2"));
        assertFalse(ReleaseVersion.eligible("v1.4.1-beta.2", true, "1.4.1-beta.10"));
        assertTrue(ReleaseVersion.eligible("v1.10.0", false, "1.9.9"));
        assertFalse(ReleaseVersion.eligible("v1.4.1-beta.1", true, "1.4.1-beta.1"));
    }

    @Test public void stableChannelIgnoresPrereleasesButBetaCanUpdateToStable() {
        assertFalse(ReleaseVersion.eligible("v1.5.0-beta.1", true, "1.4.1"));
        assertFalse(ReleaseVersion.eligible("v1.5.0", true, "1.4.1"));
        assertTrue(ReleaseVersion.eligible("v1.4.1", false, "1.4.1-beta.9"));
        assertTrue(ReleaseVersion.eligible("v1.5.0-beta.1", true, "1.4.1-beta.9"));
    }

    @Test public void invalidTagsAndBuildMetadataDoNotCreateFalseUpdates() {
        assertNull(ReleaseVersion.parse("latest"));
        assertNull(ReleaseVersion.parse("v1.4.1-beta.01"));
        assertNull(ReleaseVersion.parse("v1.4.1/other"));
        assertFalse(ReleaseVersion.eligible("v1.4.1+build.2", false, "1.4.1+build.1"));
        assertFalse(ReleaseVersion.eligible("v1.4.1", false, "unknown"));
    }
}

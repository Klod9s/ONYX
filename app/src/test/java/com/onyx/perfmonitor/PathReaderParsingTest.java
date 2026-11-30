package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;

import org.junit.Test;

/** The reply formats the Root and Shizuku probe readers rely on. */
public class PathReaderParsingTest {

    @Test
    public void rootReplyIsParsedIntoStatuses() {
        assertEquals(PathReader.Status.OK, RootPathReader.parseRead(Arrays.asList("45000", "", "__ST_RC0")).status);
        assertEquals("45000\n\n", RootPathReader.parseRead(Arrays.asList("45000", "", "__ST_RC0")).text);
        assertEquals(PathReader.Status.EMPTY, RootPathReader.parseRead(Arrays.asList("", "__ST_RC0")).status);
        assertEquals(PathReader.Status.DENIED, RootPathReader.parseRead(Arrays.asList("__ST_DENIED")).status);
        assertEquals(PathReader.Status.MISSING, RootPathReader.parseRead(Arrays.asList("__ST_MISSING")).status);
        assertEquals(PathReader.Status.ERROR, RootPathReader.parseRead(Arrays.asList("__ST_ERROR")).status);
    }

    @Test
    public void rootReadThatFailedOrNeverFinishedIsAnError() {
        assertEquals(PathReader.Status.ERROR, RootPathReader.parseRead(Arrays.asList("x", "__ST_RC1")).status);
        assertEquals(PathReader.Status.ERROR, RootPathReader.parseRead(Arrays.asList("x")).status);
        assertEquals(PathReader.Status.ERROR, RootPathReader.parseRead(Arrays.asList("x", "__ST_RCabc")).status);
    }

    @Test
    public void shizukuReplyIsParsedIntoStatuses() {
        assertEquals(PathReader.Status.OK, ShizukuPathReader.parseReply("OK:1804800\n").status);
        assertEquals("1804800\n", ShizukuPathReader.parseReply("OK:1804800\n").text);
        assertEquals("text with: colons", ShizukuPathReader.parseReply("OK:text with: colons").text);
        assertEquals(PathReader.Status.EMPTY, ShizukuPathReader.parseReply("OK:  \n").status);
        assertEquals(PathReader.Status.EMPTY, ShizukuPathReader.parseReply("EMPTY:").status);
        assertEquals(PathReader.Status.DENIED, ShizukuPathReader.parseReply("DENIED:").status);
        assertEquals(PathReader.Status.MISSING, ShizukuPathReader.parseReply("MISSING:").status);
        assertEquals(PathReader.Status.ERROR, ShizukuPathReader.parseReply("ERROR:").status);
        assertEquals(PathReader.Status.ERROR, ShizukuPathReader.parseReply("nonsense").status);
        assertEquals(PathReader.Status.ERROR, ShizukuPathReader.parseReply(null).status);
    }

    @Test
    public void directReadErrorMessagesAreClassified() {
        assertEquals(PathReader.Status.DENIED, DirectPathReader.classify("/sys/x (Permission denied)"));
        assertEquals(PathReader.Status.DENIED, DirectPathReader.classify("open failed: EACCES (Permission denied)"));
        assertEquals(PathReader.Status.MISSING, DirectPathReader.classify("/sys/x (No such file or directory)"));
        assertEquals(PathReader.Status.ERROR, DirectPathReader.classify("something else"));
        assertEquals(PathReader.Status.ERROR, DirectPathReader.classify(null));
    }
}

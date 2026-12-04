package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class ExperimentalForegroundTransportTest {
    private static final String A = "com.example.one";
    private static final String B = "com.example.two";

    @Test public void sameFocusOrderingAsExistingCommands() {
        String dump = "other=com.ignore.app/.Main\n"
                + "  mFocusedApp=ActivityRecord{2 u0 com.example.one/.Main}\n"
                + "  mCurrentFocus=Window{3 u0 com.example.two/.Other}\n"
                + "  topResumedActivity=ActivityRecord{4 u0 com.example.two/.Other}\n";
        assertEquals(A, ForegroundDumpParser.parse(dump, false));
        assertEquals(B, ForegroundDumpParser.parse(dump, true));
    }

    @Test public void missingOrMalformedFocusDoesNotInventPackage() {
        assertEquals("", ForegroundDumpParser.parse("mCurrentFocus=Window{bad}\n"
                + "mCurrentFocus=Window{3 u0 com.example.two/.Other}", true));
        assertEquals("", ForegroundDumpParser.parse("permission denied", false));
        assertEquals("", ForegroundDumpParser.parse("mCurrentFocus=Window{3 u0 com.example.two/.Other}", false));
    }

    @Test public void disabledUsesLegacyOnly() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(false, this, 0, () -> { throw new AssertionError(); }, () -> A));
    }

    @Test public void validatesFirstResultAndEachChangeAndPeriodicCheck() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        assertEquals(A, t.read(true, this, 1000, () -> A, () -> { throw new AssertionError(); }));
        assertEquals(B, t.read(true, this, 2000, () -> B, () -> B));
        assertEquals(A, t.read(true, this, 62000, () -> B, () -> A));
        assertEquals(A, t.read(true, this, 63000, () -> { throw new AssertionError(); }, () -> A));
        assertEquals(A, t.read(true, this, 64000, () -> A, () -> A));
    }

    @Test public void mismatchesUseLegacyAndRecoverAfterCooldown() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        for (int i = 0; i < 3; i++)
            assertEquals(A, t.read(true, this, 1000 + i * 2000, () -> B, () -> A));
        assertEquals(A, t.read(true, this, 10000, () -> { throw new AssertionError(); }, () -> A));
        assertEquals(B, t.read(true, this, 35000, () -> B, () -> B));
        assertEquals(B, t.read(true, this, 36000, () -> B, () -> { throw new AssertionError(); }));
    }

    @Test public void independentRecoveryForcesFreshReadBeforeEagerReuse() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        t.invalidate();
        assertEquals("", t.readEager(true, this, 2, () -> { throw new AssertionError(); }));
        assertEquals(B, t.read(true, this, 3,
                () -> { throw new AssertionError("must bypass cached task"); },
                () -> B, () -> B));
        assertEquals(B, t.readEager(true, this, 4, () -> B));
    }

    @Test public void reconnectRequiresVerification() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        assertEquals(B, t.read(true, new Object(), 100, () -> A, () -> B));
    }
}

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

    @Test public void obsoleteDirectQueryDoesNotStartFallbackOrCooldown() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        for (int i = 0; i < 4; i++) {
            try {
                t.read(true, this, 100 + i, () -> { throw new ExperimentalForegroundTransport.Obsolete(); },
                        () -> { throw new AssertionError("obsolete fallback"); });
                fail("expected obsolete request");
            } catch (ExperimentalForegroundTransport.Obsolete expected) { }
        }
        assertEquals(A, t.read(true, this, 200, () -> A,
                () -> { throw new AssertionError("proof poisoned"); }));
    }

    @Test public void obsoleteNestedWindowAuditDoesNotBecomeStructuredMismatch() {
        ExperimentalForegroundTransport structured = new ExperimentalForegroundTransport(s -> {});
        ExperimentalForegroundTransport window = new ExperimentalForegroundTransport(s -> {});
        try {
            structured.read(true, this, 1000, () -> A,
                    () -> window.read(true, this, 1000, () -> A,
                            () -> { throw new ExperimentalForegroundTransport.Obsolete(); }));
            fail("expected obsolete request");
        } catch (ExperimentalForegroundTransport.Obsolete expected) { }
        assertEquals(B, structured.read(true, this, 1001, () -> B,
                () -> window.read(true, this, 1001, () -> B, () -> B)));
        assertEquals(B, structured.readEager(true, this, 1002, () -> B));
    }

    @Test public void obsoleteEagerQueryDoesNotRevokeProof() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        try {
            t.readEager(true, this, 2, () -> { throw new ExperimentalForegroundTransport.Obsolete(); });
            fail("expected obsolete request");
        } catch (ExperimentalForegroundTransport.Obsolete expected) { }
        assertEquals(B, t.readEager(true, this, 3, () -> B));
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

    @Test public void busyRejectionsDoNotEscalateOrPublishUnverifiedFocus() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        String busy = ExperimentalLatencyTransport.ERROR_PREFIX + "previous structured query still busy";
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        for (int i = 0; i < 5; i++) {
            long now = 1000 + i * 500;
            assertEquals(B, t.read(true, this, now, () -> busy, () -> B));
            assertEquals(B, t.read(true, this, now + 499,
                    () -> { throw new AssertionError("busy retry too early"); }, () -> B));
        }
        assertEquals(B, t.read(true, this, 3500,
                () -> { throw new AssertionError("must force fresh"); }, () -> B, () -> B));
        assertEquals(B, t.readEager(true, this, 3501, () -> B));
    }

    @Test public void eagerBusyDoesNotStartLongCooldown() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        assertEquals("", t.readEager(true, this, 100,
                () -> ExperimentalLatencyTransport.ERROR_PREFIX + "previous foreground helper query still busy"));
        assertEquals(B, t.read(true, this, 599,
                () -> { throw new AssertionError("early retry"); }, () -> B));
        assertEquals(B, t.read(true, this, 600,
                () -> { throw new AssertionError("must force fresh"); }, () -> B, () -> B));
    }

    @Test public void busyRecoveryMustVerifyEvenWhenCandidateMatchesOldProof() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        assertEquals(B, t.read(true, this, 1000,
                () -> ExperimentalLatencyTransport.ERROR_PREFIX + "previous structured query still busy",
                () -> B));
        assertEquals(B, t.read(true, this, 1500, () -> A, () -> B));
        assertEquals("", t.readEager(true, this, 1501, () -> {
            throw new AssertionError("old proof must not become eager");
        }));
    }

    @Test public void realTimeoutStillEscalatesAfterBusyRejections() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        String error = ExperimentalLatencyTransport.ERROR_PREFIX;
        assertEquals(A, t.read(true, this, 1000, () -> error + "structured query timed out", () -> A));
        assertEquals(A, t.read(true, this, 3000, () -> error + "previous structured query still busy", () -> A));
        assertEquals(A, t.read(true, this, 3500, () -> error + "structured query timed out", () -> A));
        assertEquals(A, t.read(true, this, 5500, () -> error + "structured query timed out", () -> A));
        assertEquals(A, t.read(true, this, 10000,
                () -> { throw new AssertionError("real cooldown lost"); }, () -> A));
    }

    @Test public void reconnectRequiresVerification() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        assertEquals(B, t.read(true, new Object(), 100, () -> A, () -> B));
    }

    @Test public void expiredRootVerificationCanRecoverOnHiddenExitEvent() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {},
                5000, "structured", "window");
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        assertFalse(t.needsEventVerification(this, 5000));
        assertTrue(t.needsEventVerification(this, 5001));
        assertEquals(B, t.verifyFromEvent(this, 5001, () -> B, () -> B));
        assertEquals(B, t.readEager(true, this, 5002, () -> B));
        assertFalse(t.needsEventVerification(this, 5002));
    }

    @Test public void invalidatedRootProofRequiresIndependentAgreementOnExit() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        t.invalidate();
        assertEquals("", t.verifyFromEvent(this, 10, () -> B, () -> A));
        assertFalse(t.needsEventVerification(this, 509));
        assertEquals("", t.readEager(true, this, 11, () -> { throw new AssertionError(); }));
        // A failed event attempt must not delay regular verification.
        assertEquals(B, t.read(true, this, 12,
                () -> { throw new AssertionError(); }, () -> B, () -> B));
        assertEquals(B, t.readEager(true, this, 13, () -> B));
    }

    @Test public void eventVerificationCannotBypassConnectionOrRegularCooldown() {
        ExperimentalForegroundTransport t = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        t.invalidate();
        assertFalse(t.needsEventVerification(new Object(), 2));
        assertEquals(A, t.read(true, this, 10, () -> B, () -> A));
        assertFalse(t.needsEventVerification(this, 2009));
        assertEquals("", t.verifyFromEvent(this, 2009,
                () -> { throw new AssertionError(); }, () -> { throw new AssertionError(); }));
        assertTrue(t.needsEventVerification(this, 2010));
        assertEquals(B, t.verifyFromEvent(this, 2010, () -> B, () -> B));
    }
}

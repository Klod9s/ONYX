package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class DeviceCapabilityCheckTest {
    @Test public void completesOnlyOnFourthAcceptedWadbSampleAndNotifiesOnce() {
        AtomicInteger calls = new AtomicInteger();
        DeviceCapabilityCheck.LiveCheck check = DeviceCapabilityCheck.beginLive(100, c -> calls.incrementAndGet());
        try {
            check.accept(null, "WADB");
            check.accept(new Sample(), "ANDROID");
            for (int i = 0; i < 3; i++) check.accept(new Sample(), "WADB");
            assertFalse(check.complete());
            assertSame(check, DeviceCapabilityCheck.activeLive(200));
            assertEquals(0, calls.get());
            check.accept(new Sample(), "WADB");
            assertTrue(check.complete());
            assertEquals(1, calls.get());
            assertNull(DeviceCapabilityCheck.activeLive(200));
            check.accept(new Sample(), "WADB");
            check.cancel();
            assertEquals(1, calls.get());
        } finally {
            DeviceCapabilityCheck.finishLive(check);
        }
    }

    @Test public void timeoutAndCancellationKeepPartialResultsInconclusive() {
        AtomicInteger calls = new AtomicInteger();
        DeviceCapabilityCheck.LiveCheck check = DeviceCapabilityCheck.beginLive(100, c -> calls.incrementAndGet());
        try {
            check.accept(new Sample(), "WADB");
            assertNull(DeviceCapabilityCheck.activeLive(check.deadline));
            DeviceCapabilityCheck.onDisplayScopeChanged(1);
            assertEquals(1, calls.get());
            assertNull(DeviceCapabilityCheck.activeLive(200));
            check.accept(new Sample(), "WADB");
            assertFalse(check.complete());
            for (DeviceCapabilityCheck.Row row : check.results())
                assertNotEquals(DeviceCapabilityCheck.UNAVAILABLE, row.state);
        } finally {
            DeviceCapabilityCheck.finishLive(check);
        }
    }

    @Test public void supersededChecksCannotCompleteOrClearReplacement() {
        AtomicInteger calls = new AtomicInteger();
        DeviceCapabilityCheck.LiveCheck old = DeviceCapabilityCheck.beginLive(100, c -> calls.incrementAndGet());
        DeviceCapabilityCheck.LiveCheck replacement = DeviceCapabilityCheck.beginLive(200, c -> calls.incrementAndGet());
        try {
            for (int i = 0; i < 4; i++) old.accept(new Sample(), "WADB");
            old.cancel();
            DeviceCapabilityCheck.finishLive(old);
            assertEquals(0, calls.get());
            assertSame(replacement, DeviceCapabilityCheck.activeLive(300));
            DeviceCapabilityCheck.finishLive(replacement);
            replacement.accept(new Sample(), "WADB");
            assertEquals(0, calls.get());
            assertNull(DeviceCapabilityCheck.activeLive(300));
        } finally {
            DeviceCapabilityCheck.finishLive(replacement);
        }
    }
}

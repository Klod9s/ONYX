package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class DeviceCapabilityLiveCheckTest {
    @Test public void fallbackDoesNotCompleteOrMarkHardwareUnsupported() {
        DeviceCapabilityCheck.LiveCheck check = new DeviceCapabilityCheck.LiveCheck(100);
        // Null/Android readings cannot establish WADB capabilities.
        check.accept(null, "ANDROID");
        assertFalse(check.complete());
        for (DeviceCapabilityCheck.Row row : check.results())
            assertEquals(DeviceCapabilityCheck.UNTESTED, row.state);
    }

    @Test public void requestExpiresAndOldCompletionCannotClearNewRequest() {
        DeviceCapabilityCheck.LiveCheck first = DeviceCapabilityCheck.beginLive(100);
        DeviceCapabilityCheck.LiveCheck second = DeviceCapabilityCheck.beginLive(200);
        try {
            DeviceCapabilityCheck.finishLive(first);
            assertSame(second, DeviceCapabilityCheck.activeLive(201));
            assertNull(DeviceCapabilityCheck.activeLive(second.deadline));
        } finally {
            DeviceCapabilityCheck.finishLive(second);
        }
    }
}

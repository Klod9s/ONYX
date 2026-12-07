package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WadbIdentityGateTest {
    @Test public void activeSetupAndConnectionsPreventResetUntilCleanup() {
        WadbIdentityGate gate = new WadbIdentityGate();
        WadbIdentityGate.Lease setup = gate.acquire(false);
        WadbIdentityGate.Lease connection = gate.acquire(false);
        assertNotNull(setup);
        assertNotNull(connection);
        assertNull(gate.acquire(true));
        setup.close();
        setup.close();
        assertNull(gate.acquire(true));
        connection.close();
        try (WadbIdentityGate.Lease reset = gate.acquire(true)) {
            assertNotNull(reset);
            assertNull(gate.acquire(false));
            assertNull(gate.acquire(true));
        }
        try (WadbIdentityGate.Lease next = gate.acquire(false)) {
            assertNotNull(next);
        }
    }

    @Test public void resetInvalidatesOldPairingAndScanEpoch() {
        WadbIdentityGate gate = new WadbIdentityGate();
        long previous = gate.epoch();
        assertTrue(gate.current(previous));
        try (WadbIdentityGate.Lease reset = gate.acquire(true)) {
            assertNotNull(reset);
            assertFalse(gate.current(previous));
            assertFalse(gate.current(gate.epoch()));
        }
        assertFalse(gate.current(previous));
        assertTrue(gate.current(gate.epoch()));
    }

    @Test public void shizukuReconnectRejectsOldServiceEvenIfSameBinderReturns() {
        Object first = new Object(), second = new Object();
        assertTrue(MonitoringEngine.acceptsShizukuProbe(first, first, 1, 1));
        assertFalse(MonitoringEngine.acceptsShizukuProbe(first, second, 1, 2));
        assertFalse(MonitoringEngine.acceptsShizukuProbe(first, null, 1, 2));
        assertFalse(MonitoringEngine.acceptsShizukuProbe(first, first, 1, 3));
        assertFalse(MonitoringEngine.acceptsShizukuProbe(null, null, 1, 1));
    }
}

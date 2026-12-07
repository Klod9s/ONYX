package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WirelessAdbDiscoveryBudgetTest {
    @Test public void elapsedBudgetIsSharedAcrossSources() {
        WirelessAdbDiscoveryBudget b = new WirelessAdbDiscoveryBudget();
        b.start(100);
        assertTrue(b.acquire(37000, 100));
        assertEquals(1, b.remaining(15099));
        assertFalse(b.acquire(37001, 15100));
        assertEquals(0, b.remaining(16000));
    }

    @Test public void duplicateAdvertisementsCannotFloodSamePort() {
        WirelessAdbDiscoveryBudget b = new WirelessAdbDiscoveryBudget();
        assertTrue(b.acquire(37000, 0));
        for (long now = 1; now < 5000; now += 100)
            assertFalse(b.acquire(37000, now));
        assertTrue(b.acquire(37000, 5000));
        assertFalse(b.acquire(37000, 20000));
        assertEquals(2, b.attempts());
        assertTrue(b.acquire(37001, 5001));
    }

    @Test public void uniquePortsAreBoundedAcrossAllDiscoverySources() {
        WirelessAdbDiscoveryBudget b = new WirelessAdbDiscoveryBudget();
        assertFalse(b.acquire(-1, 0));
        assertFalse(b.acquire(1024, 0));
        for (int i = 0; i < 6; i++) assertTrue(b.acquire(37000 + i, i));
        assertTrue(b.exhausted());
        assertFalse(b.acquire(38000, 10000));
        assertEquals(6, b.attempts());
        assertTrue(new WirelessAdbDiscoveryBudget().acquire(37000, 0));
    }
}

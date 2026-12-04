package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class ForegroundEventOwnersTest {
    @Test public void releasingOneOwnerPreservesAnother() {
        ForegroundEventOwners owners = new ForegroundEventOwners();
        assertTrue(owners.renew("activity", 10));
        assertTrue(owners.renew("overlay", 20));
        assertTrue(owners.remove("activity", 30));
        assertTrue(owners.hasActive(30));
        assertTrue(owners.remove("overlay", 40));
        assertFalse(owners.hasActive(40));
    }

    @Test public void delayedReleaseCannotRemoveReplacementOwner() {
        ForegroundEventOwners owners = new ForegroundEventOwners();
        Object old = new Object(), replacement = new Object();
        owners.renew(old, 10);
        owners.renew(replacement, 20);
        assertTrue(owners.remove(old, 30));
        assertFalse(owners.remove(old, 40));
        assertTrue(owners.hasActive(40));
    }

    @Test public void expiredOwnerDoesNotKeepListenerAlive() {
        ForegroundEventOwners owners = new ForegroundEventOwners();
        owners.renew("old", 0);
        owners.renew("new", 1000);
        assertFalse(owners.remove("old", TaskChangeSignal.LEASE_MS));
        assertTrue(owners.hasActive(TaskChangeSignal.LEASE_MS));
        assertFalse(owners.hasActive(TaskChangeSignal.LEASE_MS + 1000));
    }

    @Test public void boundedRegistryRenewsExistingOwnersAndReusesExpiredSlots() {
        ForegroundEventOwners owners = new ForegroundEventOwners();
        for (int i = 0; i < 8; i++) assertTrue(owners.renew(i, 0));
        assertFalse(owners.renew(8, 1));
        assertTrue(owners.renew(0, 1));
        assertTrue(owners.renew(8, TaskChangeSignal.LEASE_MS));
        assertTrue(owners.hasActive(TaskChangeSignal.LEASE_MS));
        owners.clear();
        assertFalse(owners.hasActive(TaskChangeSignal.LEASE_MS));
    }
}

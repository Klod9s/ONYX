package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class HelperClientLifetimeTest {
    @Test public void sharedProcessTokenLinksOnceAcrossActivityOverlayHandoff() throws Exception {
        HelperClientLifetime<Object> life = new HelperClientLifetime<>();
        Object token = new Object();
        assertTrue(life.register(token, owner -> {}));
        assertTrue(life.register(token, owner -> { throw new AssertionError("duplicate death recipient"); }));
        assertFalse(life.expireUnregistered());
        assertTrue(life.ownerDied(token));
        assertFalse(life.ownerDied(token));
        assertFalse(life.register(token, owner -> {}));
    }

    @Test public void staleDeathCannotTerminateDifferentLiveOwner() throws Exception {
        HelperClientLifetime<String> life = new HelperClientLifetime<>();
        assertTrue(life.register("first", owner -> {}));
        assertTrue(life.register("second", owner -> {}));
        assertFalse(life.ownerDied("first"));
        assertFalse(life.ownerDied("first"));
        assertFalse(life.expireUnregistered());
        assertTrue(life.ownerDied("second"));
        assertFalse(life.register("third", owner -> {}));
    }

    @Test public void registrationTimeoutIsTerminal() throws Exception {
        HelperClientLifetime<String> life = new HelperClientLifetime<>();
        assertTrue(life.expireUnregistered());
        assertFalse(life.expireUnregistered());
        assertFalse(life.register("late", owner -> { throw new AssertionError("late link"); }));
    }

    @Test public void failedDeathLinkDoesNotLeavePhantomOwner() throws Exception {
        HelperClientLifetime<String> life = new HelperClientLifetime<>();
        try {
            life.register("dead", owner -> { throw new java.io.IOException("dead"); });
            fail("expected failed link");
        } catch (java.io.IOException expected) { }
        assertTrue(life.expireUnregistered());
    }

    @Test public void ownerLimitDoesNotEvictLiveOwners() throws Exception {
        HelperClientLifetime<Integer> life = new HelperClientLifetime<>();
        for (int i = 0; i < 8; i++) assertTrue(life.register(i, owner -> {}));
        assertFalse(life.register(8, owner -> { throw new AssertionError("over limit link"); }));
        for (int i = 0; i < 7; i++) assertFalse(life.ownerDied(i));
        assertTrue(life.ownerDied(7));
    }
}

package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WirelessAdbOwnershipTest {
    @Test public void handoffReusesTransportButInvalidatesOldConsumer() {
        WirelessAdbOwnership state = new WirelessAdbOwnership();
        Object app = new Object(), overlay = new Object(), transport = new Object();
        WirelessAdbOwnership.Ticket a = state.claim(app, 13, transport);
        assertSame(a, state.claim(app, 13, transport));
        WirelessAdbOwnership.Ticket b = state.claim(overlay, 15, transport);
        assertSame(transport, b.transport);
        assertFalse(state.accepts(a, g -> true));
        assertTrue(state.accepts(b, g -> g == 15));
        assertFalse(state.release(app));
        assertTrue(state.accepts(b, g -> g == 15));
    }

    @Test public void generationChangeAndReconnectInvalidateOldTicket() {
        WirelessAdbOwnership state = new WirelessAdbOwnership();
        Object client = new Object(), transport = new Object();
        WirelessAdbOwnership.Ticket a = state.claim(client, 18, transport);
        assertFalse(state.accepts(a, g -> g == 19));
        WirelessAdbOwnership.Ticket b = state.claim(client, 19, transport);
        assertNotSame(a, b);
        WirelessAdbOwnership.Ticket c = state.claim(client, 19, new Object());
        assertNotSame(b, c);
        assertFalse(state.accepts(b, g -> true));
        assertTrue(state.accepts(c, g -> true));
        assertTrue(state.release(client));
        assertFalse(state.accepts(c, g -> true));
        assertNull(state.current());
    }

    @Test public void idleReleaseAndNewClaimKeepPhysicalIdentitySeparate() {
        WirelessAdbOwnership state = new WirelessAdbOwnership();
        Object transport = new Object(), app = new Object();
        WirelessAdbOwnership.Ticket a = state.claim(app, 1, transport);
        assertTrue(state.release(app));
        WirelessAdbOwnership.Ticket b = state.claim(new Object(), 2, transport);
        assertSame(a.transport, b.transport);
        assertFalse(state.accepts(a, g -> true));
        state.clear();
        assertFalse(state.accepts(b, g -> true));
    }
}

package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class InternetLatencyProbeTest {
    @Test public void retainsTwoFailuresThenClearsAndRecovers() {
        InternetLatencyProbe.ReadingState state = new InternetLatencyProbe.ReadingState();
        assertEquals("-- ms", state.accept(-1));
        assertEquals("24 ms", state.accept(24));
        assertEquals("~24 ms", state.accept(-1));
        assertEquals("~24 ms", state.accept(-1));
        assertEquals("-- ms", state.accept(-1));
        assertEquals("31 ms", state.accept(31));
        state.reset();
        assertEquals("-- ms", state.accept(-1));
    }

    @Test public void networkObservationPausesAndRestartsOnlyOnActualChanges() {
        InternetLatencyProbe.NetworkState state = new InternetLatencyProbe.NetworkState();
        Object wifi = new Object(), mobile = new Object();
        assertTrue(state.canProbe()); // Permission/registration fallback.
        assertTrue(state.available(null));
        assertFalse(state.canProbe());
        assertFalse(state.available(null));
        assertTrue(state.available(wifi));
        assertTrue(state.canProbe());
        assertFalse(state.available(wifi));
        assertTrue(state.available(mobile));
        assertFalse(state.lost(wifi)); // Late loss of superseded route.
        assertTrue(state.canProbe());
        assertTrue(state.lost(mobile));
        assertFalse(state.canProbe());
        assertFalse(state.lost(mobile));
        assertTrue(state.available(wifi));
        assertTrue(state.canProbe());
        state.reset();
        assertTrue(state.canProbe());
        assertFalse(state.lost(wifi));
    }

    @Test public void routeRemembersWorkingMethodAndHost() {
        InternetLatencyProbe.RouteState route = new InternetLatencyProbe.RouteState();
        assertEquals(0, route.method());
        assertEquals(0, route.target());
        route.accept(-1);
        assertEquals(1, route.target());
        route.accept(24);
        route.accept(-1);
        assertEquals(0, route.method());
        assertEquals(1, route.target());
        route.accept(25);
        route.accept(-1);
        route.accept(-1);
        assertEquals(1, route.method());
        assertEquals(0, route.target());
    }

    @Test public void unsupportedDirectSocketSkipsBothDirectRoutes() {
        InternetLatencyProbe.RouteState route = new InternetLatencyProbe.RouteState();
        route.accept(DirectIcmpProbe.UNSUPPORTED);
        assertEquals(1, route.method());
        route.accept(-1);
        assertEquals(1, route.target());
        route.accept(-1);
        assertEquals(2, route.method());
        route.accept(-1);
        route.accept(-1);
        assertEquals(1, route.method());
        route.reset();
        assertEquals(0, route.method());
    }

    @Test public void directReplyRequiresMatchingSequenceAndPayload() {
        byte[] sent = DirectIcmpProbe.request(0x0123456789ABCDEFL);
        byte[] reply = sent.clone();
        reply[0] = 0;
        reply[4] = 42; // Kernel-owned identifier.
        assertTrue(DirectIcmpProbe.matches(sent, reply, reply.length));
        assertFalse(DirectIcmpProbe.matches(sent, reply, 8));
        reply[15] ^= 1;
        assertFalse(DirectIcmpProbe.matches(sent, reply, reply.length));
        assertFalse(DirectIcmpProbe.matches(sent, sent, sent.length));
    }

    @Test public void parsesActualReplyNotSummaryOrErrors() {
        assertEquals(24, InternetLatencyProbe.parsePing("64 bytes from 1.1.1.1: icmp_seq=1 ttl=56 time=24.2 ms"));
        assertEquals(1, InternetLatencyProbe.parsePing("64 bytes: time<1 ms"));
        assertEquals(-1, InternetLatencyProbe.parsePing("1 packets transmitted, 0 received"));
        assertEquals(-1, InternetLatencyProbe.parsePing("rtt min/avg/max/mdev = 1/2/3/4 ms"));
    }
}

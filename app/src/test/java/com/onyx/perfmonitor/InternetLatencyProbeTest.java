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

    @Test public void parsesActualReplyNotSummaryOrErrors() {
        assertEquals(24, InternetLatencyProbe.parsePing("64 bytes from 1.1.1.1: icmp_seq=1 ttl=56 time=24.2 ms"));
        assertEquals(1, InternetLatencyProbe.parsePing("64 bytes: time<1 ms"));
        assertEquals(-1, InternetLatencyProbe.parsePing("1 packets transmitted, 0 received"));
        assertEquals(-1, InternetLatencyProbe.parsePing("rtt min/avg/max/mdev = 1/2/3/4 ms"));
    }
}

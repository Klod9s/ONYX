package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class HelperProcessIdentityTest {
    private static String stat(int pid, String comm, String state, String start) {
        StringBuilder line = new StringBuilder(pid + " (" + comm + ") " + state);
        for (int field = 4; field <= 21; field++) line.append(" 0");
        return line.append(" ").append(start).append(" 0 0").toString();
    }

    @Test public void parsesStartTicksWithSpacesAndParenthesesInName() {
        assertEquals(982341L, HelperProcessIdentity.parseStartTime(
                stat(123, "some ) process (name)", "S", "982341"), 123));
    }

    @Test public void refusesWrongPidAndDeadStates() {
        assertEquals(-1L, HelperProcessIdentity.parseStartTime(stat(123, "onyx", "S", "99"), 124));
        for (String state : new String[]{"Z", "X", "x"})
            assertEquals(-1L, HelperProcessIdentity.parseStartTime(stat(123, "onyx", state, "99"), 123));
    }

    @Test public void refusesTruncatedMalformedOrNegativeStartTicks() {
        assertEquals(-1L, HelperProcessIdentity.parseStartTime(null, 123));
        assertEquals(-1L, HelperProcessIdentity.parseStartTime("123 (onyx) S 0", 123));
        assertEquals(-1L, HelperProcessIdentity.parseStartTime(stat(123, "onyx", "S", "bad"), 123));
        assertEquals(-1L, HelperProcessIdentity.parseStartTime(stat(123, "onyx", "S", "-1"), 123));
    }

    @Test public void reusedPidHasDifferentIdentity() {
        long original = HelperProcessIdentity.parseStartTime(stat(123, "onyx", "S", "99"), 123);
        long reused = HelperProcessIdentity.parseStartTime(stat(123, "another", "S", "101"), 123);
        assertNotEquals(original, reused);
    }
}

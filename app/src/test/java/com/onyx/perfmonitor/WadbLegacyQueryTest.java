package com.onyx.perfmonitor;

import java.util.ArrayDeque;
import java.util.concurrent.RejectedExecutionException;
import org.junit.Test;
import static org.junit.Assert.*;

public class WadbLegacyQueryTest {
    @Test public void onlyLegacyWadbCommandsUseBoundedLane() {
        for (String command : new String[]{"WF", "WL", "WTS", "WT\tlayer", "WC\tpkg"})
            assertTrue(command, WadbLegacyQuery.handles(command));
        for (String command : new String[]{"F", "T", "L\tlayer", "WFG\tWQ",
                "H\t1\tS", "M\t", "P\t", "WR\t", "WD\t", "PING"})
            assertFalse(command, WadbLegacyQuery.handles(command));
    }

    @Test public void completeRepliesArePreservedAndFailuresAreUnavailable() {
        WadbLegacyQuery query = new WadbLegacyQuery(Runnable::run, 100);
        assertEquals("reply", query.read(() -> "reply"));
        assertEquals("", query.read(() -> null));
        assertEquals("", query.read(() -> { throw new java.io.IOException(); }));
        assertEquals("next", query.read(() -> "next"));
    }

    @Test public void expiredWorkCannotPublishOrExecuteLate() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        WadbLegacyQuery query = new WadbLegacyQuery(queue::add, 0);
        boolean[] executed = {false};
        assertEquals("", query.read(() -> { executed[0] = true; return "late"; }));
        queue.remove().run();
        assertFalse(executed[0]);
    }

    @Test public void busyLaneDoesNotEnqueueAnotherQuery() {
        WadbLegacyQuery query = new WadbLegacyQuery(task -> {
            throw new RejectedExecutionException();
        }, 100);
        assertEquals("", query.read(() -> { fail("Must not run"); return ""; }));
    }
}

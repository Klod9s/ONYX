package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.concurrent.TimeoutException;
import static org.junit.Assert.*;

public class RootForegroundRepliesTest {
    private String reply(long id, String value) {
        return RootMetricsHelper.FOREGROUND_REPLY + id + "\t" + value;
    }

    @Test public void routesForegroundAndLeavesTelemetryUntouched() throws Exception {
        RootForegroundReplies lane = new RootForegroundReplies();
        RootForegroundReplies.Pending pending = lane.begin(1);
        assertFalse(lane.accept("cpu=12"));
        assertFalse(lane.accept(RootMetricsHelper.END_MARKER));
        assertTrue(lane.accept(reply(1, "com.example.game")));
        assertEquals("com.example.game", pending.await(100));
        lane.end(pending);
    }

    @Test public void lateReplyCannotCompleteNextRequest() throws Exception {
        RootForegroundReplies lane = new RootForegroundReplies();
        RootForegroundReplies.Pending first = lane.begin(1);
        lane.end(first);
        RootForegroundReplies.Pending next = lane.begin(2);
        assertTrue(lane.accept(reply(1, "com.old.app")));
        try {
            next.await(1);
            fail("stale reply completed new request");
        } catch (TimeoutException expected) {}
        assertTrue(lane.accept(reply(2, "com.new.app")));
        assertEquals("com.new.app", next.await(100));
    }

    @Test public void closeUnblocksForegroundAndRejectsNewRequests() throws Exception {
        RootForegroundReplies lane = new RootForegroundReplies();
        RootForegroundReplies.Pending pending = lane.begin(1);
        lane.close();
        assertNull(pending.await(100));
        try {
            lane.begin(2);
            fail("closed lane accepted request");
        } catch (IllegalStateException expected) {}
    }
}

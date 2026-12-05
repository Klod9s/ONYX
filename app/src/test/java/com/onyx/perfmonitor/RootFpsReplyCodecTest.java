package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.concurrent.TimeoutException;

public class RootFpsReplyCodecTest {
    private static String record(long id, String value) {
        return RootFpsReplyCodec.PREFIX + id + "\t" + RootFpsReplyCodec.encode(value);
    }

    @Test public void preservesMultilineAndUnicodeWithoutProtocolMarkers() {
        String payload = "SurfaceView com.example.game#1\n"
                + RootMetricsHelper.END_MARKER + "\n" + "window é\t\n";
        String encoded = RootFpsReplyCodec.encode(payload);
        assertFalse(encoded.contains("\n"));
        assertFalse(encoded.contains("\t"));
        assertEquals(payload, RootFpsReplyCodec.decode(encoded));
        assertNull(RootFpsReplyCodec.decode("!not base64!"));
    }

    @Test public void rejectsOversizedReplyWithoutTruncatingIt() {
        String oversized = new String(new char[401 * 1024]).replace('\0', 'x');
        assertTrue(RootFpsReplyCodec.decode(RootFpsReplyCodec.encode(oversized))
                .startsWith(ExperimentalLatencyTransport.ERROR_PREFIX));
    }

    @Test public void onlyAllowsCounterAndListCommands() {
        assertTrue(RootFpsReplyCodec.validCommand("S"));
        assertTrue(RootFpsReplyCodec.validCommand("D\t20"));
        assertFalse(RootFpsReplyCodec.validCommand("D\t-1"));
        assertFalse(RootFpsReplyCodec.validCommand("D\t20;id"));
        assertTrue(RootFpsReplyCodec.validCommand("C\tcom.example.game"));
        assertFalse(RootFpsReplyCodec.validCommand("C\tcom.example.game;id"));
        assertFalse(RootFpsReplyCodec.validCommand("C\t"));
        assertFalse(RootFpsReplyCodec.validCommand("G\t1\tF"));
        assertFalse(RootFpsReplyCodec.validCommand("M"));
        assertFalse(RootFpsReplyCodec.validCommand(null));
    }

    @Test public void heavyFpsAndForegroundDoNotConsumeEachOthersReplies() throws Exception {
        RootForegroundReplies fg = new RootForegroundReplies();
        RootForegroundReplies fps = new RootForegroundReplies(RootFpsReplyCodec.PREFIX);
        RootForegroundReplies.Pending foreground = fg.begin(1);
        RootForegroundReplies.Pending heavy = fps.begin(2);
        String raw = "100\nSurfaceView com.example.game#1";
        assertFalse(fg.accept(record(2, raw)));
        assertFalse(fps.accept(RootMetricsHelper.FOREGROUND_REPLY + "1\tcom.example.game"));
        assertFalse(fps.accept("CPU=10"));
        assertFalse(fps.accept(RootMetricsHelper.END_MARKER));
        assertTrue(fps.accept(record(2, raw)));
        assertTrue(fg.accept(RootMetricsHelper.FOREGROUND_REPLY + "1\tcom.example.game"));
        assertEquals(raw, RootFpsReplyCodec.decode(heavy.await(100)));
        assertEquals("com.example.game", foreground.await(100));
    }

    @Test public void lateHeavyReplyDoesNotCompleteNextRequest() throws Exception {
        RootForegroundReplies fps = new RootForegroundReplies(RootFpsReplyCodec.PREFIX);
        RootForegroundReplies.Pending old = fps.begin(10);
        fps.end(old);
        RootForegroundReplies.Pending current = fps.begin(11);
        assertTrue(fps.accept(record(10, "old")));
        try {
            current.await(1);
            fail("late reply completed current request");
        } catch (TimeoutException expected) {}
        assertTrue(fps.accept(record(11, "new")));
        assertEquals("new", RootFpsReplyCodec.decode(current.await(100)));
    }

    @Test public void closingHeavyLaneUnblocksWaiterWithoutClosingForeground() throws Exception {
        RootForegroundReplies fg = new RootForegroundReplies();
        RootForegroundReplies fps = new RootForegroundReplies(RootFpsReplyCodec.PREFIX);
        RootForegroundReplies.Pending foreground = fg.begin(1);
        RootForegroundReplies.Pending heavy = fps.begin(2);
        fps.close();
        assertNull(heavy.await(100));
        assertTrue(fg.accept(RootMetricsHelper.FOREGROUND_REPLY + "1\tcom.example.game"));
        assertEquals("com.example.game", foreground.await(100));
    }
}

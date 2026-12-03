package com.onyx.perfmonitor;

import java.io.StringReader;
import org.junit.Test;
import static org.junit.Assert.*;

public class CommandOutputEfficiencyTest {
    @Test public void rootReplyPreservesLinesAndSeparatesCommands() {
        ShellReplyCollector collector = new ShellReplyCollector(100);
        collector.expect("done1");
        assertNull(collector.acceptLine("first"));
        assertNull(collector.acceptLine(""));
        assertNull(collector.acceptLine("done1-not-marker"));
        ShellReplyCollector.Reply reply = collector.acceptLine("done1");
        assertFalse(reply.eof);
        assertEquals("first\n\ndone1-not-marker\n", reply.output);
        collector.expect("done2");
        assertNull(collector.acceptLine("next"));
        assertEquals("next\n", collector.acceptLine("done2").output);
        assertTrue(ShellReplyCollector.EOF.eof);
    }

    @Test public void rootTruncatedReplyDoesNotContaminateNextCommand() {
        ShellReplyCollector collector = new ShellReplyCollector(4);
        collector.expect("done");
        assertNull(collector.acceptLine("1234"));
        assertNull(collector.acceptLine("x"));
        assertNull(collector.acceptLine("done").output);
        collector.expect("done");
        assertNull(collector.acceptLine("abc"));
        assertEquals("abc\n", collector.acceptLine("done").output);
    }

    @Test public void shizukuOutputIsCompleteOrRejectedAtExactLimit() throws Exception {
        char[] scratch = new char[3];
        assertEquals("a\nb\n", BoundedCommandOutput.read(new StringReader("a\nb\n"), scratch, 4));
        StringReader excess = new StringReader("0123456789abcdef");
        assertNull(BoundedCommandOutput.read(excess, scratch, 4));
        assertEquals(-1, excess.read());
        assertEquals("next", BoundedCommandOutput.read(new StringReader("next"), scratch, 4));
    }
}

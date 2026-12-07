package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class FpsDiagnosticsTest {
    @Test public void scopedCandidatesArePreferredAndDeduplicated() {
        String scoped = "SurfaceView[com.game/.Main](BLAST)#7\nVRI-com.game/.Main#8";
        String global = "SurfaceView[com.game/.Main](BLAST)#7\nSurfaceView[com.other/.Main]#2\nSurfaceView[com.game/.Main]#9";
        assertEquals(Arrays.asList("SurfaceView[com.game/.Main](BLAST)#7", "VRI-com.game/.Main#8",
                "SurfaceView[com.game/.Main]#9"), FpsDiagnostics.candidates(scoped, global, "com.game"));
    }

    @Test public void noPackageDoesNotGuessGlobalLayer() {
        assertTrue(FpsDiagnostics.candidates("", "SurfaceView[com.game/.Main]#7", "").isEmpty());
    }
}

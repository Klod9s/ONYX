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

    @Test public void launcherFramingPreservesReportAndStatus() {
        String raw = "startup\r\n" + FpsDiagnostics.BEGIN + "\r\nreport text\r\n"
                + FpsDiagnostics.END + "=0\r\n";
        assertEquals("report text\nLauncher exit: 0", FpsDiagnostics.decodeLaunch(raw));
        assertTrue(FpsDiagnostics.decodeLaunch("permission denied").contains("permission denied"));
        assertTrue(FpsDiagnostics.decodeLaunch(FpsDiagnostics.BEGIN + "\npartial").contains("incomplete"));
    }

    @Test public void noPackageDoesNotGuessGlobalLayer() {
        assertTrue(FpsDiagnostics.candidates("", "SurfaceView[com.game/.Main]#7", "").isEmpty());
    }

    @Test public void requestedLayerStateIsUnwrappedBeforeLatencyQuery() {
        String blast = "2b8260 SurfaceView[com.tj.skyrim/com.tj.skyrim.SkyrimActivity]@0(BLAST)#3427";
        String global = "RequestedLayerState{" + blast + " parentId=3426}\n"
                + "RequestedLayerState{Background for SurfaceView[com.tj.skyrim/.SkyrimActivity]#3428 parentId=3426}\n"
                + "RequestedLayerState{VRI-com.tj.skyrim/.SkyrimActivity#3423 parentId=3268}";
        assertEquals(Arrays.asList(blast, "VRI-com.tj.skyrim/.SkyrimActivity#3423"),
                FpsDiagnostics.candidates(blast, global, "com.tj.skyrim"));
    }
    @Test public void prefersVisibleBrowserChildrenOverContainersAndInputControls() {
        String child = "com.android.chrome/ChromeChildSurface#14";
        String video = "com.android.chrome/ChromeChildSurface#15";
        String main = "com.android.chrome/Main#9";
        String global = "RequestedLayerState{SurfaceView[com.android.chrome/Main](BLAST)#10 parentId=9}\n"
                + "RequestedLayerState{com.android.chrome/ChromeNativeWindowSurface#11 parentId=10}\n"
                + "RequestedLayerState{ChromeInputSurfaceControl#13 parentId=11}\n"
                + "RequestedLayerState{" + child + " parentId=11}\n"
                + "RequestedLayerState{" + video + " parentId=11 z=-1}";
        assertEquals(Arrays.asList(child, video, main),
                FpsDiagnostics.candidates(main + "\n" + child + "\n" + video, global, "com.android.chrome"));
    }
}

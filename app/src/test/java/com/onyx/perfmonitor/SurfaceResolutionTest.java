package com.onyx.perfmonitor;

import org.junit.Test;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import static org.junit.Assert.*;

public class SurfaceResolutionTest {
    static final String PKG = "com.example.game";
    static final String GAME = "SurfaceView[" + PKG + "/.Main](BLAST)#33";
    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (byte[] part : parts) bytes.write(part, 0, part.length);
        return bytes.toByteArray();
    }
    private static byte[] var(int n) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        while (n >= 128) { bytes.write(n | 128); n >>>= 7; }
        bytes.write(n);
        return bytes.toByteArray();
    }
    private static byte[] num(int key, int n) { return join(var(key << 3), var(n)); }
    private static byte[] msg(int key, byte[]... parts) {
        byte[] data = join(parts);
        return join(var(key << 3 | 2), var(data.length), data);
    }
    static byte[] layer(String name, int id, int stack, int width, int height, boolean visible) {
        byte[] rect = msg(2, num(3, 1920), num(4, 1080));
        return msg(1, num(1, id), msg(2, name.getBytes(StandardCharsets.UTF_8)), num(9, stack),
                msg(7, visible ? rect : new byte[0]), msg(30, rect),
                msg(27, num(1, width), num(2, height), num(3, 2048)));
    }
    static byte[] trace(byte[]... layers) { return msg(2, msg(3, layers)); }

    @Test public void onlyTheSubmittedBufferCounts() {
        for (int w : new int[]{1920,1600,1280}) {
            byte[] data = trace(layer(GAME, 33, 0, w, w * 9 / 16, true));
            assertEquals(w + " × " + w * 9 / 16, SurfaceResolution.read(data, 0, PKG, 33));
        }
        assertEquals("720 × 1280", SurfaceResolution.size(720,1280));
        assertEquals("N/A", SurfaceResolution.size(1,1));
    }

    @Test public void hashedSurfaceUsesGameBufferInsteadOfFullSizeWindow() {
        String surface = "a123bc4 " + GAME;
        byte[] data = trace(layer(PKG + "/.Main#31",31,0,2772,1280,true),
                layer("Background for " + surface,32,0,2772,1280,true),
                layer(surface,33,0,2119,979,true));
        assertEquals("2119 × 979", SurfaceResolution.read(data,0,PKG,-1));
        assertEquals("2119 × 979", SurfaceResolution.read(data,0,PKG,SurfaceResolution.layerId(surface)));
        assertEquals("N/A", SurfaceResolution.read(data,0,PKG,32));
        for (String prefix : new String[]{"window ", "123456789 ", "abc xyz ", " abc "})
            assertEquals("N/A", SurfaceResolution.read(trace(layer(prefix + GAME,33,0,2119,979,true)),0,PKG,-1));
    }

    @Test public void rejectsOtherAppsDisplaysUiAndHiddenSurfaces() {
        for (String invalid : new String[]{"VRI-" + PKG + "/.Main", "Background " + GAME,
                GAME + " leash", GAME + " overlay", GAME.replace(PKG, PKG + ".beta"),
                GAME.replace(PKG, "fake." + PKG), "StatusBar"}) {
            assertEquals("N/A", SurfaceResolution.read(trace(layer(invalid,33,0,1920,1080,true)),0,PKG,-1));
        }
        byte[] data = trace(layer(GAME,33,0,1080,2400,true), layer(GAME,34,23,1280,720,true),
                layer(GAME,35,23,960,540,false));
        assertEquals("1280 × 720", SurfaceResolution.read(data,23,PKG,-1));
        assertEquals("N/A", SurfaceResolution.read(data,23,PKG,33));
        assertEquals("N/A", SurfaceResolution.read(data,2,PKG,-1));
        assertEquals("N/A", SurfaceResolution.read(data,-1,PKG,-1));
    }

    @Test public void requiresUniqueLayerOrFpsMatch() {
        byte[] data = trace(layer(GAME,33,0,1280,720,true), layer(GAME,34,0,1600,900,true));
        assertEquals("N/A", SurfaceResolution.read(data,0,PKG,-1));
        assertEquals("1280 × 720", SurfaceResolution.read(data,0,PKG,SurfaceResolution.layerId(GAME)));
        assertEquals("N/A", SurfaceResolution.read(data,0,PKG,35));
        assertEquals(-1, SurfaceResolution.layerId("VRI-" + PKG + "#33"));
    }

    @Test public void malformedOversizeOrUnsupportedNeverFallBackToDisplay() {
        byte[] data = trace(layer(GAME,33,0,1280,720,true));
        for (int n=0;n<data.length;n++)
            assertEquals("N/A", SurfaceResolution.read(Arrays.copyOf(data,n),0,PKG,-1));
        for (byte[] bad : new byte[][]{null, new byte[SurfaceResolution.LIMIT+1], join(data,data),
                new byte[]{18,-1,-1,-1,-1,127}, "Permission Denial".getBytes(StandardCharsets.UTF_8),
                trace(layer(GAME,33,0,0,720,true)), trace(layer(GAME,33,0,65535,720,true))})
            assertEquals("N/A", SurfaceResolution.read(bad,0,PKG,-1));
    }
}

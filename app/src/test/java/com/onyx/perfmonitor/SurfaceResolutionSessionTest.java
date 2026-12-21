package com.onyx.perfmonitor;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import static org.junit.Assert.*;

public class SurfaceResolutionSessionTest {
    private static final String GAME = "com.example.game";
    private final AtomicLong clock = new AtomicLong(100);
    private final Object backend = new Object();
    private final ManualWorker worker = new ManualWorker();
    private final SurfaceResolutionSession session = new SurfaceResolutionSession(
            7, 1234, clock::get, () -> {}, worker);

    private static final class ManualWorker extends AbstractExecutorService {
        Runnable task;
        boolean closed;
        public void execute(Runnable r) { assertNull(task); task = r; }
        void finish() { Runnable r = task; task = null; r.run(); }
        public void shutdown() { closed = true; }
        public List<Runnable> shutdownNow() { shutdown(); return Collections.emptyList(); }
        public boolean isShutdown() { return closed; }
        public boolean isTerminated() { return closed && task == null; }
        public boolean awaitTermination(long n, TimeUnit unit) { return isTerminated(); }
    }

    private void sample(String reply) {
        session.observe(GAME,10,1,"ROOT",backend,33, command -> {
            assertTrue(ResolutionQuery.valid(command));
            assertTrue(command.endsWith("\t7\t" + GAME + "\t33"));
            return reply;
        });
    }

    @Test public void rechecksChangingBufferWithoutPollingEverySample() {
        sample("WAIT"); worker.finish();
        assertEquals("N/A", session.value(GAME,10,1));
        clock.addAndGet(500);
        sample("1280 × 720"); worker.finish();
        assertEquals("1280 × 720", session.value(GAME,10,1));
        clock.addAndGet(4000);
        sample("ignored");
        assertNull(worker.task);
        clock.addAndGet(500);
        sample("1600 × 900"); worker.finish();
        assertEquals("1600 × 900", session.value(GAME,10,1));
        clock.addAndGet(SurfaceResolutionSession.EXPIRE_MS);
        assertEquals("N/A", session.value(GAME,10,1));
    }

    @Test public void appSwitchAndReturnDiscardLateReplies() {
        sample("1920 × 1080");
        session.observe("com.other.game",11,1,"ROOT",backend,34, c -> "1280 × 720");
        worker.finish();
        assertEquals("N/A", session.value(GAME,10,1));
        sample("1280 × 720"); worker.finish();
        assertEquals("N/A", session.value("com.other.game",11,1));
        assertEquals("N/A", session.value(GAME,12,1));
        assertEquals("N/A", session.value(GAME,10,2));
        session.close();
        sample("1280 × 720");
        assertTrue(worker.closed);
        assertNull(worker.task);
        assertEquals("N/A", session.value(GAME,10,1));
    }

    @Test public void backendChangesAndUnprivilegedModeClearTheReading() {
        for (String mode : new String[]{"ROOT","SHIZUKU","WADB"}) {
            session.observe(GAME,10,1,mode,new Object(),33,c -> "1280 × 720");
            assertEquals("N/A",session.value(GAME,10,1));
            worker.finish();
            assertEquals("1280 × 720",session.value(GAME,10,1));
        }
        session.observe(GAME,10,1,"ANDROID",null,33,c -> "1920 × 1080");
        assertNull(worker.task);
        assertEquals("N/A",session.value(GAME,10,1));
    }

    @Test public void hintsRequireTheSameAcceptedFpsResult() {
        Object first = new Object();
        session.rememberLayer(first, "SurfaceView[com.example.game/.Main]#33");
        assertEquals(33, session.layerFor(first));
        assertEquals(-1, session.layerFor(null));
        assertEquals(-1, session.layerFor(new Object()));
        session.rememberLayer(new Object(), "VRI-com.example.game/.Main#62");
        assertEquals(-1, session.layerFor(first));
    }

    @Test public void invalidTransportAndTimeoutBackOff() {
        sample("unsupported"); worker.finish();
        clock.addAndGet(500);
        sample("ignored"); assertNull(worker.task);
        clock.addAndGet(1500);
        sample("1280 × 720");
        clock.addAndGet(SurfaceResolutionSession.TIMEOUT_MS);
        worker.finish();
        assertEquals("N/A",session.value(GAME,10,1));
        sample("ignored"); assertNull(worker.task);
    }

    @Test public void helperIsSingleFlightAndRequiresFreshStackForNewDisplayLifetime() {
        int[] reads = new int[2];
        ResolutionQuery query = new ResolutionQuery(worker, new ResolutionQuery.Reader() {
            public int stack(int display) { reads[0]++; return display == 7 ? 23 : -1; }
            public String buffer(int stack,String pkg,int id) {
                reads[1]++;
                assertEquals(23,stack); assertEquals(GAME,pkg); assertEquals(33,id);
                return "1280 × 720";
            }
        });
        String key = "RS\t1\t12\t7\t" + GAME + "\t33";
        assertEquals("WAIT",query.request(key,0));
        assertEquals("WAIT",query.request(key,100));
        worker.finish();
        assertEquals("1280 × 720",query.request(key,500));
        query.request(key.replace("1\t12","2\t12"),5000); worker.finish();
        assertEquals(1, reads[0]); assertEquals(2, reads[1]);
        query.request(key.replace("1\t12","3\t13"),6000); worker.finish();
        assertEquals(2, reads[0]);
        String missing = key.replace("\t7\t","\t9\t");
        query.request(missing,7000); worker.finish();
        assertEquals("N/A",query.request(missing,7500));
        assertEquals(3,reads[1]);
    }

    @Test public void repliesAreBoundToFixedCommands() {
        String key = "RS\t1\t12\t7\t" + GAME + "\t-1";
        assertTrue(WadbOfflineMain.valid(key));
        for (String bad : new String[]{key+"\n",key+"\t1",key.replace(GAME,"game;id"),
                key.replace("\t7\t","\t-2\t"),key.replace("-1","9999999999"),key.replace("-1","-2")}) {
            assertFalse(ResolutionQuery.valid(bad));
            assertFalse(WadbOfflineMain.valid(bad));
        }
    }
}

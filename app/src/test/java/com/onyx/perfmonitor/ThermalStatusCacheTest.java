package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.function.IntConsumer;
import static org.junit.Assert.*;

public class ThermalStatusCacheTest {
    private static final class FakeSource implements ThermalStatusCache.Source {
        int reads, subscriptions, removals, status;
        boolean deny;
        IntConsumer callback;
        @Override public int read() { reads++; return status; }
        @Override public Runnable subscribe(IntConsumer listener) {
            subscriptions++;
            if (deny) throw new SecurityException("denied");
            callback = listener;
            return () -> removals++;
        }
    }

    @Test public void cachesStableStatusAndReceivesChangesWithoutNewReads() {
        ThermalStatusCache cache = new ThermalStatusCache(g -> g == 1);
        Object owner = new Object();
        FakeSource s = new FakeSource();
        assertEquals(0, cache.read(owner, 1, 100, s));
        for (int i = 0; i < 100; i++) assertEquals(0, cache.read(owner, 1, 101 + i, s));
        assertEquals(1, s.reads);
        assertEquals(1, s.subscriptions);
        s.callback.accept(3);
        assertEquals(3, cache.read(owner, 1, 1000, s));
        assertEquals(1, s.reads);
        s.status = 2;
        assertEquals(2, cache.read(owner, 1, 60_100, s));
        assertEquals(2, s.reads);
    }

    @Test public void handoffRejectsQueuedCallbacksAndOldRelease() {
        int[] current = {1};
        ThermalStatusCache cache = new ThermalStatusCache(g -> g == current[0]);
        Object a = new Object(), b = new Object();
        FakeSource first = new FakeSource(), second = new FakeSource();
        cache.read(a, 1, 100, first);
        IntConsumer late = first.callback;
        current[0] = 2;
        second.status = 2;
        assertEquals(2, cache.read(b, 2, 200, second));
        assertEquals(1, first.removals);
        late.accept(6);
        cache.release(a);
        assertEquals(2, cache.read(b, 2, 300, second));
        assertEquals(0, second.removals);
        cache.release(b);
        assertEquals(1, second.removals);
        second.callback.accept(5);
        assertEquals(2, cache.read(b, 2, 400, second));
        assertEquals(2, second.subscriptions);
    }

    @Test public void deniedRegistrationFallsBackAndOneOffReadsDoNotStealLease() {
        ThermalStatusCache cache = new ThermalStatusCache(g -> g == 1);
        Object owner = new Object();
        FakeSource s = new FakeSource(), oneOff = new FakeSource();
        s.deny = true;
        assertEquals(0, cache.read(owner, 1, 100, s));
        s.status = 4;
        assertEquals(4, cache.read(owner, 1, 200, s));
        assertEquals(1, s.subscriptions);
        oneOff.status = 2;
        assertEquals(2, cache.read(new Object(), 0, 300, oneOff));
        assertEquals(2, cache.read(new Object(), 7, 310, oneOff));
        assertEquals(0, oneOff.subscriptions);
        assertEquals(4, cache.read(owner, 1, 400, s));
        assertEquals(1, s.subscriptions);
    }

    @Test public void unknownStatusIsNeverReportedAsNormal() {
        ThermalStatusCache cache = new ThermalStatusCache(g -> g == 1);
        FakeSource s = new FakeSource();
        Object owner = new Object();
        s.status = -1;
        assertEquals(-1, cache.read(owner, 1, 100, s));
        s.status = 2;
        assertEquals(2, cache.read(owner, 1, 200, s));
        s.callback.accept(99);
        s.status = -1;
        assertEquals(-1, cache.read(owner, 1, 300, s));
    }
}

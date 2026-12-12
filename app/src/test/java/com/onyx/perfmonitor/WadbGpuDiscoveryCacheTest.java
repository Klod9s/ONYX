package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;

public class WadbGpuDiscoveryCacheTest {
    private static final String COMPLETE = "__GPU_FREQ_BLOCK__\n__END__";

    @Test public void samePhysicalSessionReusesPositiveOrNegativeHints() throws Exception {
        AtomicLong now = new AtomicLong(10);
        AtomicInteger calls = new AtomicInteger();
        WadbGpuDiscoveryCache cache = new WadbGpuDiscoveryCache(now::get);
        assertEquals(COMPLETE, cache.read(3, "GPU:FL", () -> { calls.incrementAndGet(); return COMPLETE; }));
        now.addAndGet(14999);
        assertEquals(COMPLETE, cache.read(3, "GPU:FL", () -> { calls.incrementAndGet(); return COMPLETE; }));
        assertEquals(1, calls.get());
        now.incrementAndGet();
        cache.read(3, "GPU:FL", () -> { calls.incrementAndGet(); return COMPLETE; });
        assertEquals(2, calls.get());
    }

    @Test public void differentCommandsProfilesAndHelpersDoNotShareHints() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        WadbGpuDiscoveryCache cache = new WadbGpuDiscoveryCache(() -> 1L);
        java.util.concurrent.Callable<String> scan = () -> { calls.incrementAndGet(); return COMPLETE; };
        cache.read(1, "GPU:F", scan);
        cache.read(1, "GPU:L", scan);
        cache.read(2, "GPU:F", scan);
        new WadbGpuDiscoveryCache(() -> 1L).read(2, "GPU:F", scan);
        assertEquals(4, calls.get());
    }

    @Test public void incompleteAndFailedScansAreNotCached() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        WadbGpuDiscoveryCache cache = new WadbGpuDiscoveryCache(() -> 1L);
        cache.read(1, "GPU:F", () -> { calls.incrementAndGet(); return "partial"; });
        try {
            cache.read(1, "GPU:F", () -> { calls.incrementAndGet(); throw new java.io.IOException("test"); });
            fail("expected failure");
        } catch (java.io.IOException expected) { }
        cache.read(1, "GPU:F", () -> { calls.incrementAndGet(); return COMPLETE; });
        assertEquals(3, calls.get());
    }

    @Test public void invalidateDropsOldReplyAndKeepsSingleFlight() throws Exception {
        WadbGpuDiscoveryCache cache = new WadbGpuDiscoveryCache(() -> 1L);
        assertEquals(null, cache.read(1, "GPU:F", () -> {
            cache.invalidate();
            assertEquals(null, cache.read(1, "GPU:F", () -> { fail("overlapping scan"); return COMPLETE; }));
            return COMPLETE;
        }));
        assertEquals("fresh\n__END__", cache.read(1, "GPU:F", () -> "fresh\n__END__"));
    }

    @Test public void knownPathFailureAllowsImmediateFreshScan() throws Exception {
        WadbGpuDiscoveryCache cache = new WadbGpuDiscoveryCache(() -> 1L);
        cache.read(1, "GPU:F", () -> COMPLETE);
        cache.invalidate();
        assertEquals("new\n__END__", cache.read(1, "GPU:F", () -> "new\n__END__"));
    }

    @Test public void clockRegressionExpiresEntry() throws Exception {
        AtomicLong now = new AtomicLong(10);
        WadbGpuDiscoveryCache cache = new WadbGpuDiscoveryCache(now::get);
        cache.read(1, "GPU:F", () -> COMPLETE);
        now.set(1);
        assertEquals("fresh\n__END__", cache.read(1, "GPU:F", () -> "fresh\n__END__"));
    }
}

package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;
import java.util.concurrent.*;

public class WadbMetricsLaneTest {
    @Test public void onlyMetricCommandsQualifyForParallelRouting() {
        assertTrue(WadbRequestPolicy.isMetricsCommand("M\t\t\t\t0\t256"));
        assertTrue(WadbRequestPolicy.isMetricsCommand("P\tCS"));
        for (String command : new String[]{null, "", "PING", "T", "F", "WFG\tOFF",
                "L\tlayer", "H\tS", "WT\tlayer", "WC\tpkg", "WR\t/sys/test", "M", "P"}) {
            assertFalse(WadbRequestPolicy.isMetricsCommand(command));
        }
        assertTrue(WadbRequestPolicy.separateMetricsLane(true, true));
        assertFalse(WadbRequestPolicy.separateMetricsLane(true, false));
        assertFalse(WadbRequestPolicy.separateMetricsLane(false, true));
    }

    @Test public void blockedFpsDoesNotDelayMetricsAndSameLaneCannotOverlap() throws Exception {
        ExecutorService caller = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (WadbOfflineLane fps = new WadbOfflineLane("test-fps", false, () -> 0);
             WadbOfflineLane metrics = new WadbOfflineLane("test-metrics", false, () -> 0)) {
            Future<String> pending = caller.submit(() -> fps.call("fps", 5000, () -> {
                entered.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("test release timeout");
                return "fps";
            }));
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                assertEquals("metrics", metrics.call("metrics", 2000, () -> "metrics"));
                assertFalse(pending.isDone());
                try {
                    fps.call("duplicate", 1000, () -> { throw new AssertionError("overlapping work"); });
                    fail("Same lane must reject overlapping request");
                } catch (IOException expected) {
                    assertTrue(expected.getMessage().contains("busy"));
                }
            } finally {
                release.countDown();
            }
            assertEquals("fps", pending.get(2, TimeUnit.SECONDS));
            assertEquals("next", fps.call("next", 2000, () -> "next"));
        } finally {
            release.countDown();
            caller.shutdownNow();
        }
    }

    @Test public void lateSuccessfulReplyDrainsWithoutOpeningAnotherWorker() throws Exception {
        ExecutorService caller = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (WadbOfflineLane lane = new WadbOfflineLane("test-drain", true, () -> 0)) {
            Future<String> pending = caller.submit(() -> lane.call("late", 50, () -> {
                entered.countDown();
                if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("test release timeout");
                return "late";
            }));
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            // The first 50 ms deadline must have elapsed; the same call is
            // allowed to finish during the additional one-second drain grace.
            Thread.sleep(150);
            assertFalse(pending.isDone());
            release.countDown();
            try {
                pending.get(2, TimeUnit.SECONDS);
                fail("Late reply must not be published");
            } catch (ExecutionException expected) {
                assertTrue(expected.getCause() instanceof WadbOfflineLane.SchedulingGap);
                assertTrue(WadbRequestPolicy.retainAfterSchedulingGap(true, true, expected.getCause()));
            }
            assertEquals("fresh", lane.call("fresh", 2000, () -> "fresh"));
        } finally {
            release.countDown();
            caller.shutdownNow();
        }
    }

    @Test public void stillBlockedReplyIsNotRecoverable() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (WadbOfflineLane lane = new WadbOfflineLane("test-blocked", true, () -> 0)) {
            try {
                lane.call("blocked", 20, () -> {
                    release.await(5, TimeUnit.SECONDS);
                    return "unexpected";
                });
                fail("Expected bounded timeout");
            } catch (IOException expected) {
                assertFalse(expected instanceof WadbOfflineLane.SchedulingGap);
                assertFalse(WadbRequestPolicy.retainAfterSchedulingGap(true, true, expected));
            }
        } finally {
            release.countDown();
        }
    }

    @Test public void metricsLaneRetainsExistingSchedulingGapPolicy() throws Exception {
        // Constant fake time avoids Android logging in this JVM test.
        try (WadbOfflineLane lane = new WadbOfflineLane("test-metrics", true, () -> 0)) {
            assertEquals("sample", lane.call("metrics", 2000, () -> "sample"));
            assertEquals("next", lane.call("metrics", 2000, () -> "next"));
        }
        assertTrue(WadbRequestPolicy.retainAfterSchedulingGap(true, true,
                new WadbOfflineLane.SchedulingGap("metrics", 9000)));
    }
}

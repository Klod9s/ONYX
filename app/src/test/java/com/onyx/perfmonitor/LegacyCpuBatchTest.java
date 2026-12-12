package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class LegacyCpuBatchTest {
    private static final String EMPTY = "__PROC_STAT__\n__CPU_FREQ__\n";
    private static final String STAT = "__PROC_STAT__\ncpu 1 2 3 4\ncpu0 1 2 3 4\n__CPU_FREQ__\n";

    @Test public void planUsesOriginalCandidatesInOrderAndIsReused() {
        String p = LegacyCpuBatch.plan(true, 2);
        assertEquals("S\nF\t" + LegacyCpuFrequencyPaths.scaling(0) + "\t"
                + LegacyCpuFrequencyPaths.cpuinfo(0) + "\nF\t" + LegacyCpuFrequencyPaths.scaling(1)
                + "\t" + LegacyCpuFrequencyPaths.cpuinfo(1) + "\n", p);
        assertSame(p, LegacyCpuBatch.plan(true, 2));
        assertEquals(p.substring(2), LegacyCpuBatch.plan(false, 2));
        assertNull(LegacyCpuBatch.plan(true, 0));
        assertNull(LegacyCpuBatch.plan(true, CpuTopology.MAX_CORES + 1));
    }

    @Test public void validBlockDoesNotDiscoverPolicies() {
        String block = STAT + "1230000\n456000\n";
        StringBuilder out = new StringBuilder("battery\n");
        assertTrue(LegacyCpuBatch.appendBlock(out, block, true, 2, () -> {
            throw new AssertionError("unexpected policy discovery");
        }));
        assertEquals("battery\n" + block, out.toString());
    }

    @Test public void missingCoresUseOneLazyPolicySnapshot() {
        int[] factories = {0};
        StringBuilder out = new StringBuilder();
        assertTrue(LegacyCpuBatch.appendBlock(out, EMPTY + "-1\n2000000\n-1\n", false, 3, () -> {
            factories[0]++;
            return new CpuPolicyRead(() -> new String[]{"/policy0"}, path -> {
                if (path.endsWith("related_cpus")) return "0 2";
                if (path.endsWith("scaling_cur_freq")) return "1000000";
                return "";
            });
        }));
        assertEquals(1, factories[0]);
        assertEquals(EMPTY + "1000000\n2000000\n1000000\n", out.toString());
    }

    @Test public void missingPolicyValueStaysUnavailable() {
        StringBuilder out = new StringBuilder();
        assertTrue(LegacyCpuBatch.appendBlock(out, EMPTY + "-1\n", false, 1,
                () -> new CpuPolicyRead(() -> new String[0], path -> "")));
        assertEquals(EMPTY + "-1\n", out.toString());
    }

    @Test public void malformedOrIncompleteNativeReplyNeverChangesOutput() {
        for (String bad : new String[]{null, "", EMPTY, EMPTY + "0\n", EMPTY + "1",
                EMPTY + "1\n2\n", EMPTY + "-2\n", EMPTY + "abc\n", STAT + "1\n"}) {
            StringBuilder out = new StringBuilder("battery\n");
            assertFalse(LegacyCpuBatch.appendBlock(out, bad, false, 1, () -> {
                throw new AssertionError("unexpected policy discovery");
            }));
            assertEquals("battery\n", out.toString());
        }
        assertFalse(LegacyCpuBatch.appendBlock(new StringBuilder(), EMPTY + "1\n", true, 1, () -> null));
    }
}

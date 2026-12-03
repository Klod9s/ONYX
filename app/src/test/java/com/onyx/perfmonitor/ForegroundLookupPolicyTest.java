package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;

public class ForegroundLookupPolicyTest {
    @Test public void keepsExistingRefreshIntervalsAndRefreshesEmptyCache() {
        assertTrue(ForegroundLookupPolicy.due("", 1000, 1001, 1500));
        assertFalse(ForegroundLookupPolicy.due("com.example.game", 1000, 1999, 1000));
        assertTrue(ForegroundLookupPolicy.due("com.example.game", 1000, 2000, 1000));
        assertFalse(ForegroundLookupPolicy.due("com.example.game", 1000, 2499, 1500));
        assertTrue(ForegroundLookupPolicy.due("com.example.game", 1000, 2500, 1500));
    }
}

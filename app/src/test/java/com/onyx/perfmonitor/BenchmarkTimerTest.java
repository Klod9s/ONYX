package com.onyx.perfmonitor;

import android.content.SharedPreferences;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class BenchmarkTimerTest {
    private long now = 20_000, delay;
    private int stops;
    private Runnable pending;
    private final BenchmarkTimer timer = new BenchmarkTimer(new BenchmarkTimer.Queue() {
        public void post(Runnable task, long ms) {
            assertNull(pending);
            pending = task;
            delay = ms;
        }
        public void remove(Runnable task) {
            if (pending == task) pending = null;
        }
    }, () -> now);

    @Test public void normalModeNeverSchedulesOrAutoStarts() {
        SharedPreferences prefs = mock(SharedPreferences.class);
        when(prefs.getBoolean(BenchmarkTimer.AUTO, true)).thenReturn(true);
        assertFalse(BenchmarkTimer.onShow(prefs));
        timer.start(now, BenchmarkTimer.selected(prefs), () -> stops++);
        assertNull(pending);
        when(prefs.getBoolean(BenchmarkTimer.ENABLED, false)).thenReturn(true);
        when(prefs.getInt(BenchmarkTimer.MINUTES, 5)).thenReturn(10);
        assertTrue(BenchmarkTimer.onShow(prefs));
        when(prefs.getBoolean(BenchmarkTimer.AUTO, true)).thenReturn(false);
        assertFalse(BenchmarkTimer.onShow(prefs));
        assertEquals(10, BenchmarkTimer.selected(prefs));
    }

    @Test public void manualStartGetsFullDurationAfterWaitingOnOverlay() {
        SharedPreferences prefs = mock(SharedPreferences.class);
        when(prefs.getBoolean(BenchmarkTimer.ENABLED, false)).thenReturn(true);
        when(prefs.getInt(BenchmarkTimer.MINUTES, 5)).thenReturn(5);
        when(prefs.getBoolean(BenchmarkTimer.AUTO, true)).thenReturn(false);
        assertFalse(BenchmarkTimer.onShow(prefs));
        now += 360_000;
        timer.start(now, BenchmarkTimer.selected(prefs), () -> stops++);
        assertEquals(300_000, delay);
        now += 299_999;
        timer.check();
        assertEquals(0, stops);
        now++;
        timer.check();
        assertEquals(1, stops);
    }

    @Test public void usesRealStartAndFiresOnceEvenAfterSleep() {
        timer.start(now - 1200, 1, () -> stops++);
        assertEquals(58800, delay);
        now += 58799;
        timer.check();
        assertEquals(0, stops);
        Runnable old = pending;
        now += 10000;
        timer.check();
        assertNull(pending);
        old.run();
        assertEquals(1, stops);
    }

    @Test public void earlyStopAndRestartCannotStopNewRecording() {
        timer.start(now, 1, () -> stops++);
        Runnable first = pending;
        timer.cancel();
        assertNull(pending);
        timer.start(now, 2, () -> stops++);
        now += 60000;
        first.run();
        assertEquals(0, stops);
        now += 60000;
        pending.run();
        assertEquals(1, stops);
        assertNull(pending);
    }

    @Test public void invalidOrMissingStartCannotArmTimer() {
        timer.start(-1, 1, () -> fail());
        timer.start(now, -1, () -> fail());
        timer.start(now, 1441, () -> fail());
        assertNull(pending);
        timer.start(now, 1440, () -> fail());
        assertEquals(86_400_000L, delay);
    }
}

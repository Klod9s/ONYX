package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class ForegroundProfileStateTest {
    @Test public void onlyConfirmedPackageChangesNotify() {
        ForegroundProfileState s = new ForegroundProfileState();
        AtomicInteger events = new AtomicInteger();
        s.setListener(events::incrementAndGet);
        s.publish("com.example.game", true, 100);
        s.publish("com.example.game", true, 120);
        assertEquals(1, events.get());
        assertEquals(120, s.snapshot().timestamp);
        assertEquals(100, s.snapshot().changedAt);
        s.publish("com.android.systemui", false, 130);
        s.publish("", false, 140);
        assertEquals(1, events.get());
        assertEquals("com.example.game", s.snapshot().pkg);
        assertEquals(0, s.snapshot().timestamp);
        s.publish("com.example.game", true, 150);
        assertEquals(1, events.get());
        s.publish("com.example.other", true, 200);
        assertEquals(2, events.get());
        assertEquals("com.example.other", s.snapshot().pkg);
        assertEquals(200, s.snapshot().changedAt);
    }

    @Test public void confidenceChangesDoNotDuplicatePackageEvents() {
        ForegroundProfileState s = new ForegroundProfileState();
        AtomicInteger packages = new AtomicInteger(), confidence = new AtomicInteger();
        Runnable observer = confidence::incrementAndGet;
        s.setListener(packages::incrementAndGet);
        s.setConfidenceListener(observer);
        s.publish("com.example.game", true, 100);
        s.publish("com.example.game", true, 110);
        assertEquals(1, packages.get());
        assertEquals(0, confidence.get());
        s.publish("", false, 120);
        s.publish("", false, 130);
        assertEquals(1, confidence.get());
        s.publish("com.example.game", true, 140);
        assertEquals(2, confidence.get());
        assertEquals(1, packages.get());
        s.removeConfidenceListener(observer);
        s.publish("", false, 150);
        assertEquals(2, confidence.get());
    }

    @Test public void staleServiceCannotRemoveReplacementListener() {
        ForegroundProfileState s = new ForegroundProfileState();
        AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
        Runnable old = first::incrementAndGet, replacement = second::incrementAndGet;
        s.setListener(old);
        s.setListener(replacement);
        s.removeListener(old);
        s.publish("com.example.game", true, 100);
        assertEquals(0, first.get());
        assertEquals(1, second.get());
        s.removeListener(replacement);
        s.publish("com.example.other", true, 200);
        assertEquals(1, second.get());
    }

    @Test public void clearNotifiesOnceAndCallbackFailureDoesNotLoseState() {
        ForegroundProfileState s = new ForegroundProfileState();
        s.setListener(() -> { throw new IllegalStateException(); });
        s.publish("com.example.game", true, 100);
        assertEquals("com.example.game", s.snapshot().pkg);
        AtomicInteger events = new AtomicInteger();
        s.setListener(events::incrementAndGet);
        s.clear(200);
        s.clear(201);
        assertEquals(1, events.get());
        assertEquals("", s.snapshot().pkg);
    }
}

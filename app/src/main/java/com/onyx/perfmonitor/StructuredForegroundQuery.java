package com.onyx.perfmonitor;

import android.content.ComponentName;
import android.os.Build;
import android.os.IBinder;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Read-only task query in the existing privileged process, using the device's own framework proxy. */
final class StructuredForegroundQuery {
    static final String PREF = "experimental_structured_foreground";
    static final String EVENT_PREF = "experimental_task_listener";
    static final String EAGER_PREF = "experimental_eager_foreground";
    private static final long TIMEOUT_MS = 500;
    private static final long LISTENER_LEASE_MS = 12_000;
    private static final long LISTENER_RETRY_MS = 30_000;

    // One outstanding query at most. A blocked Binder call cannot be reliably
    // interrupted; never queue additional work or spawn replacement workers.
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            0, 1, 15, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
                Thread thread = new Thread(r, "OnyxFocusedTask");
                thread.setDaemon(true);
                return thread;
            });
    // Starts only when a listener is registered, and expires when unused.
    private final ScheduledThreadPoolExecutor leaseTimer = new ScheduledThreadPoolExecutor(1, r -> {
        Thread thread = new Thread(r, "OnyxTaskLease");
        thread.setDaemon(true);
        return thread;
    });

    private final TaskChangeSignal taskSignal = new TaskChangeSignal(leaseTimer, SystemClock::elapsedRealtime);

    StructuredForegroundQuery() {
        leaseTimer.setKeepAliveTime(30, TimeUnit.SECONDS);
        leaseTimer.allowCoreThreadTimeOut(true);
        leaseTimer.setRemoveOnCancelPolicy(true);
    }

    // Framework state is accessed only by the executor's single worker.
    private IBinder binder;
    private Object manager;
    private Method focusedTask;
    private Method displayTasks;
    private int cacheDisplay = -1;
    private Field topActivity;
    private Object listener;
    private Object listenerManager;
    private IBinder listenerBinder;
    private Method unregisterListener;
    private boolean listenerRegistered;
    private boolean leaseScheduled;
    private long listenerRetryAt;
    private volatile long lastEventRequestAt;
    private volatile long lastLegacyEventRequestAt = -1;
    // Owned lease state is accessed only on the existing foreground worker.
    private final ForegroundEventOwners owners = new ForegroundEventOwners();
    private long lastOwnedRequestAt = -1;
    private final TaskEventCache eventCache = new TaskEventCache();
    private boolean reportedEvent;
    private boolean wadbListenerStatusReported;
    private volatile boolean lastWadbListenerActive;

    boolean wadbListenerActive() { return lastWadbListenerActive; }
    private int eventReads, cachedReads, eventMisses, expiredMisses, initialMisses, forcedMisses;

    String readPackage() {
        return readPackage(false, false);
    }

    String readPackage(boolean useEvents, boolean rootFocus) {
        return readPackage(useEvents, rootFocus, null);
    }

    String readPackage(boolean useEvents, boolean rootFocus, IOnyxTaskChangeCallback callback) {
        return readPackage(useEvents, rootFocus, callback, false);
    }

    String readPackage(boolean useEvents, boolean rootFocus, IOnyxTaskChangeCallback callback,
                       boolean forceFresh) {
        return readPackage(useEvents, rootFocus, callback, forceFresh, null, -1);
    }

    String readOwnedPackage(IOnyxTaskChangeCallback owner, boolean notifyChanges, boolean forceFresh) {
        if (owner == null) return error("foreground owner unavailable");
        return readPackage(true, false, notifyChanges ? owner : null, forceFresh, owner.asBinder(), -1);
    }

    String readDisplayPackage(int displayId, IOnyxTaskChangeCallback owner, boolean useEvents,
                              boolean notifyChanges, boolean forceFresh) {
        if (displayId < 0) return error("invalid display");
        return readPackage(useEvents, false, notifyChanges ? owner : null, forceFresh,
                owner == null ? null : owner.asBinder(), displayId);
    }

    // A standby client must know whether subscription actually worked.
    // Do not silently fall through to ordinary polling on unsupported devices.
    static final String RENEWED = "lease-renewed";
    String watchDisplay(int displayId, IOnyxTaskChangeCallback owner, boolean renewOnly) {
        if (displayId < 0 || owner == null || Build.VERSION.SDK_INT < 31) return "";
        return readPackage(true, false, owner, !renewOnly, owner.asBinder(),
                displayId, false, true, true);
    }

    /** The WADB helper is process-local and has exactly one listener subscriber.
     * Do not depend on the remote Shizuku ownership ABI for that subscriber. */
    String readWadbPackage(IOnyxTaskChangeCallback callback, boolean notify, boolean fresh) {
        return readWadbPackageForDisplay(-1, callback, notify, fresh);
    }

    String readWadbPackageForDisplay(int displayId, IOnyxTaskChangeCallback callback,
                                    boolean notify, boolean fresh) {
        if (displayId < -1) return error("invalid display");
        return readPackage(true, false, callback, fresh, null, displayId, true, notify, false);
    }

    private String readPackage(boolean useEvents, boolean rootFocus, IOnyxTaskChangeCallback callback,
                               boolean forceFresh, IBinder owner, int displayId) {
        return readPackage(useEvents, rootFocus, callback, forceFresh, owner, displayId, false, false, false);
    }

    private String readPackage(boolean useEvents, boolean rootFocus, IOnyxTaskChangeCallback callback,
                               boolean forceFresh, IBinder owner, int displayId,
                               boolean wadb, boolean notify, boolean standby) {
        int uid = Process.myUid();
        if (uid != 0 && uid != 2000) return error("structured query requires root or shell");
        if (useEvents) {
            long now = SystemClock.elapsedRealtime();
            lastEventRequestAt = now;
            if (owner == null) lastLegacyEventRequestAt = now;
        }
        Future<String> future;
        try {
            future = executor.submit(() -> query(useEvents, rootFocus, callback, forceFresh, owner, displayId, wadb, notify, standby));
        } catch (RejectedExecutionException e) {
            return error("previous structured query still busy");
        }
        try {
            return future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            return error("structured query timed out");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return error("structured query interrupted");
        } catch (Exception e) {
            return error("structured query failed");
        }
    }

    private String query(boolean useEvents, boolean rootFocus, IOnyxTaskChangeCallback callback,
                         boolean forceFresh, IBinder owner, int displayId,
                         boolean wadb, boolean notify, boolean standby) {
        try {
            if (binder == null || !binder.isBinderAlive() || manager == null) {
                stopListener();
                binder = (IBinder) Class.forName("android.os.ServiceManager")
                        .getMethod("checkService", String.class).invoke(null, "activity_task");
                if (binder == null) return error("activity_task unavailable");
                Class<?> type = Class.forName("android.app.IActivityTaskManager");
                manager = Class.forName("android.app.IActivityTaskManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, binder);
                if (manager == null) return error("task manager unavailable");
                focusedTask = type.getMethod("getFocusedRootTaskInfo");
                topActivity = null;
                displayTasks = null;
            }
            if (cacheDisplay != displayId) {
                cacheDisplay = displayId;
                eventCache.reset();
            }

            long now = SystemClock.elapsedRealtime();
            boolean events = useEvents && Build.VERSION.SDK_INT >= 31;
            if (events) {
                ensureListener(now);
                if (standby && !listenerRegistered) return "";
                if (wadb && (!wadbListenerStatusReported || lastWadbListenerActive != listenerRegistered)) {
                    wadbListenerStatusReported = true;
                    lastWadbListenerActive = listenerRegistered;
                    Log.i("OnyxTaskEvents", "WADB listener active=" + listenerRegistered
                            + " uid=" + Process.myUid());
                }
                if (listenerRegistered) {
                    boolean accepted = owner == null || owners.renew(owner, now);
                    if (standby && !accepted) return "";
                    if (owner != null && accepted) {
                        lastOwnedRequestAt = now;
                        if (callback == null) taskSignal.unsubscribe(owner);
                    }
                    if (accepted && callback != null) {
                        if (wadb && !notify) taskSignal.unsubscribe(callback);
                        else taskSignal.subscribe(wadb ? callback : callback.asBinder(), () -> {
                            try { callback.onTaskChanged(); } catch (android.os.RemoteException ignored) {}
                        });
                    }
                    if (standby && !forceFresh) return RENEWED;
                    if (eventCache.hasObservedEvent() && !reportedEvent) {
                        reportedEvent = true;
                        if (wadb) Log.i("OnyxTaskEvents", "WADB TaskStackListener callback received");
                        else if (Log.isLoggable("OnyxTaskEvents", Log.DEBUG))
                            Log.d("OnyxTaskEvents", "TaskStackListener callback received; event cache active");
                    }
                    long maxAge = rootFocus ? TaskEventCache.ROOT_MAX_AGE_MS : TaskEventCache.SHIZUKU_MAX_AGE_MS;
                    // A quiet or unsupported callback must not pin WADB to an old
                    // package across owner transfers. Force regular safety reads.
                    if (wadb) maxAge = WirelessAdbForegroundPolicy.eventCacheMaxAge(eventCache.hasObservedEvent());
                    String cached = eventCache.cached(now, maxAge);
                    if (!forceFresh && !cached.isEmpty()) {
                        recordEventRead(true);
                        return cached;
                    }
                    String reason = eventCache.missReason(now, maxAge);
                    if (forceFresh) forcedMisses++;
                    else if ("event".equals(reason)) eventMisses++;
                    else if ("expired".equals(reason)) expiredMisses++;
                    else initialMisses++;
                }
            } else if (listener != null && !ownedListenerRecent(now)) {
                // Plain/diagnostic reads must not tear down another engine's cache.
                stopListener();
            }

            long token = eventCache.generation();
            String result = displayId < 0 ? queryFocusedPackage() : queryDisplayPackage(displayId);
            if (events && listenerRegistered) {
                eventCache.publish(token, result, SystemClock.elapsedRealtime());
                recordEventRead(false);
            }
            return result;
        } catch (Exception | LinkageError failure) {
            stopListener();
            binder = null;
            manager = null;
            focusedTask = null;
            displayTasks = null;
            topActivity = null;
            Throwable cause = failure instanceof InvocationTargetException
                    && failure.getCause() != null ? failure.getCause() : failure;
            return error("structured query " + cause.getClass().getSimpleName());
        }
    }

    private String queryDisplayPackage(int displayId) {
        try {
            // Fast path remains safe when global focus belongs to this display.
            try {
                Object focused = focusedTask.invoke(manager);
                if (focused != null && focused.getClass().getField("displayId").getInt(focused) == displayId) {
                    Object component = focused.getClass().getField("topActivity").get(focused);
                    if (component instanceof ComponentName
                            && !"com.android.systemui".equals(((ComponentName) component).getPackageName()))
                        return ((ComponentName) component).getPackageName();
                }
            } catch (Exception | LinkageError ignored) {
                // OEMs may restrict global focus reflection but allow per-display tasks.
            }
            // Framework returns root tasks in top-to-bottom order for this display.
            if (displayTasks == null)
                displayTasks = Class.forName("android.app.IActivityTaskManager")
                        .getMethod("getAllRootTaskInfosOnDisplay", int.class);
            Object result = displayTasks.invoke(manager, displayId);
            if (!(result instanceof java.util.List)) return "";
            for (Object task : (java.util.List<?>) result) {
                if (task == null) continue;
                Class<?> type = task.getClass();
                if (type.getField("displayId").getInt(task) != displayId) continue;
                if (!type.getField("visible").getBoolean(task)) continue;
                Object component = type.getField("topActivity").get(task);
                if (component instanceof ComponentName)
                    return ((ComponentName) component).getPackageName();
            }
            return "";
        } catch (Exception | LinkageError failure) {
            // Do not tear down an otherwise healthy listener or use global focus.
            Throwable cause = failure instanceof InvocationTargetException
                    && failure.getCause() != null ? failure.getCause() : failure;
            return error("display task query " + cause.getClass().getSimpleName());
        }
    }

    private String queryFocusedPackage() throws Exception {
        Object task = focusedTask.invoke(manager);
        if (task == null) return "";
        if (topActivity == null || !topActivity.getDeclaringClass().isInstance(task)) {
            topActivity = task.getClass().getField("topActivity");
        }
        Object component = topActivity.get(task);
        return component instanceof ComponentName
                ? ((ComponentName) component).getPackageName() : "";
    }

    private void ensureListener(long now) {
        if (listenerRegistered || now < listenerRetryAt) return;
        // If unregistration failed, never register a second callback.
        if (listener != null && !stopListener()) return;
        try {
            Class<?> type = Class.forName("android.app.IActivityTaskManager");
            Class<?> listenerType = Class.forName("android.app.ITaskStackListener");
            Method register = type.getMethod("registerTaskStackListener", listenerType);
            unregisterListener = type.getMethod("unregisterTaskStackListener", listenerType);
            eventCache.reset();
            reportedEvent = false;
            eventReads = cachedReads = eventMisses = expiredMisses = initialMisses = forcedMisses = 0;
            listener = new OnyxTaskStackListener(() -> {
                eventCache.invalidate();
                taskSignal.trigger();
            });
            listenerManager = manager;
            listenerBinder = binder;
            register.invoke(listenerManager, listener);
            listenerRegistered = true;
            if (Log.isLoggable("OnyxTaskEvents", Log.DEBUG))
                Log.d("OnyxTaskEvents", "Registered TaskStackListener; cache available after initial query");
            scheduleLeaseCheck();
        } catch (Exception | LinkageError e) {
            stopListener();
            listenerRetryAt = now + LISTENER_RETRY_MS;
            Throwable cause = e instanceof InvocationTargetException && e.getCause() != null
                    ? e.getCause() : e;
            Log.i("OnyxTaskEvents", "TaskStackListener unavailable ("
                    + cause.getClass().getSimpleName() + "); using structured polling");
        }
    }

    private boolean stopListener() {
        listenerRegistered = false;
        lastWadbListenerActive = false;
        wadbListenerStatusReported = false;
        eventCache.reset();
        taskSignal.clear();
        owners.clear();
        lastOwnedRequestAt = -1;
        if (listener == null) return true;
        try {
            if (listenerBinder != null && listenerBinder.isBinderAlive()
                    && unregisterListener != null && listenerManager != null) {
                unregisterListener.invoke(listenerManager, listener);
            }
            listener = null;
            listenerBinder = null;
            listenerManager = null;
            unregisterListener = null;
            return true;
        } catch (Exception | LinkageError ignored) {
            // Keep the reference to retry removal, never add a duplicate listener.
            listenerRetryAt = SystemClock.elapsedRealtime() + LISTENER_RETRY_MS;
            scheduleLeaseCheck();
            return false;
        }
    }

    private boolean ownedListenerRecent(long now) {
        return owners.hasActive(now) || (lastOwnedRequestAt >= 0
                && now - lastOwnedRequestAt < LISTENER_LEASE_MS);
    }

    void releaseOwnedEvents(IOnyxTaskChangeCallback owner, long requestedAt, boolean handoff) {
        if (owner == null) return;
        IBinder key = owner.asBinder();
        leaseTimer.execute(() -> releaseOwnedWhenIdle(key, requestedAt, handoff, 0));
    }

    private void releaseOwnedWhenIdle(IBinder key, long requestedAt, boolean handoff, int attempt) {
        try {
            executor.execute(() -> {
                long now = SystemClock.elapsedRealtime();
                boolean removed = owners.remove(key, now);
                taskSignal.unsubscribe(key);
                // On handoff retain the warm cache for the incoming owner. The
                // existing idle lease removes the listener if nobody takes over.
                // A mode exit may remove the listener only if this exact owner
                // existed and no other owned or recent legacy reader needs it.
                if (!removed || handoff || listener == null || owners.hasActive(now)
                        || lastLegacyEventRequestAt >= requestedAt
                        || (lastLegacyEventRequestAt >= 0
                        && now - lastLegacyEventRequestAt < LISTENER_LEASE_MS)) return;
                if (stopListener()) Log.i("OnyxTaskEvents", "TaskStackListener released (mode switch)");
            });
        } catch (RejectedExecutionException busy) {
            if (attempt < 10) leaseTimer.schedule(
                    () -> releaseOwnedWhenIdle(key, requestedAt, handoff, attempt + 1),
                    100, TimeUnit.MILLISECONDS);
            // Stalled Binder calls still fall back to the existing idle lease.
        }
    }

    // Legacy global release is retained for ABI compatibility but may not
    // tear down a live owned listener or a warm handoff cache.
    void releaseEvents(long requestedAt) {
        leaseTimer.execute(() -> releaseEventsWhenIdle(requestedAt, 0));
    }

    private void releaseEventsWhenIdle(long requestedAt, int attempt) {
        if (lastEventRequestAt >= requestedAt) return;
        try {
            executor.execute(() -> {
                if (lastEventRequestAt >= requestedAt || listener == null
                        || ownedListenerRecent(SystemClock.elapsedRealtime())) return;
                if (stopListener()) Log.i("OnyxTaskEvents", "TaskStackListener released (mode switch)");
            });
        } catch (RejectedExecutionException busy) {
            if (attempt < 10) leaseTimer.schedule(
                    () -> releaseEventsWhenIdle(requestedAt, attempt + 1), 100, TimeUnit.MILLISECONDS);
            // The existing lease remains the fallback for stuck Binder calls.
        }
    }

    private void scheduleLeaseCheck() {
        if (leaseScheduled) return;
        leaseScheduled = true;
        leaseTimer.schedule(this::checkLease, LISTENER_LEASE_MS, TimeUnit.MILLISECONDS);
    }

    private void checkLease() {
        try {
            executor.execute(() -> {
                leaseScheduled = false;
                if (listener == null) return;
                long idle = SystemClock.elapsedRealtime() - lastEventRequestAt;
                if (idle >= LISTENER_LEASE_MS || !listenerRegistered) {
                    if (stopListener()) Log.i("OnyxTaskEvents", "TaskStackListener released");
                } else {
                    scheduleLeaseCheck();
                }
            });
        } catch (RejectedExecutionException e) {
            // A Binder request is in flight. Reuse the one scheduled check.
            leaseTimer.schedule(this::checkLease, 1, TimeUnit.SECONDS);
        }
    }

    private void recordEventRead(boolean cached) {
        if (cached) cachedReads++;
        if (++eventReads >= 30) {
            if (Log.isLoggable("OnyxTaskEvents", Log.DEBUG)) Log.d("OnyxTaskEvents", "foreground checks=" + eventReads
                    + " cached=" + cachedReads + " task queries=" + (eventReads - cachedReads)
                    + " event=" + eventMisses + " expiry=" + expiredMisses
                    + " initial=" + initialMisses + " forced=" + forcedMisses);
            eventReads = cachedReads = eventMisses = expiredMisses = initialMisses = forcedMisses = 0;
        }
    }

    private static String error(String reason) {
        return ExperimentalLatencyTransport.ERROR_PREFIX + reason;
    }
}

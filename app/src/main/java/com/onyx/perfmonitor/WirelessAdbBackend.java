package com.onyx.perfmonitor;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import androidx.annotation.RequiresApi;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Process-wide authenticated transport with separate sampling ownership.
 * A retired consumer cannot submit or publish a request for its successor.
 * In-flight replies are drained on the serial worker before the next command.
 */
@RequiresApi(30)
final class WirelessAdbBackend {
    static final String PREFS = "wadb_setup";
    static final String ENABLED = "live_experimental";
    static final String PORT = "last_verified_port";
    static final String MODE = "WADB";
    private static final long IDLE_GRACE_MS = WirelessAdbRecoveryPolicy.IDLE_GRACE_MS;
    private static final WirelessAdbRecoveryPolicy RECOVERY = new WirelessAdbRecoveryPolicy();
    private static final Object LOCK = new Object();
    private static final ScheduledThreadPoolExecutor IO = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "OnyxWadbTransport");
        t.setDaemon(true);
        return t;
    });
    // Hardware sampling is independent only when the authenticated helper
    // advertised the separate Binder lane. Keep the existing serial IO for
    // control, foreground, FPS and compatibility stream requests.
    private static final ScheduledThreadPoolExecutor METRICS_IO = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "OnyxWadbMetricsTransport");
        t.setDaemon(true);
        return t;
    });
    static {
        IO.setRemoveOnCancelPolicy(true);
        METRICS_IO.setRemoveOnCancelPolicy(true);
        METRICS_IO.setKeepAliveTime(15, TimeUnit.SECONDS);
        METRICS_IO.allowCoreThreadTimeOut(true);
    }
    private static final WirelessAdbOwnership OWNERS = new WirelessAdbOwnership();
    private static Session session;
    private static android.database.ContentObserver usbObserver;
    private static ScheduledFuture<?> idleClose;
    private static ScheduledFuture<?> taskPump;
    private static WirelessAdbOwnership.Ticket taskOwner;
    private static Runnable taskCallback;
    private static long taskRenewedAt;
    private static long retainedWaitSince = -1;
    private final Context context;
    private volatile boolean profiling;
    private final PerformanceTimings requestTimings = new PerformanceTimings();

    void setProfiling(boolean enabled) {
        if (profiling != enabled) {
            requestTimings.clear();
            profiling = enabled;
        }
    }

    WirelessAdbBackend(Context context) { this.context = context.getApplicationContext(); }

    static boolean requested(Context context) {
        return Build.VERSION.SDK_INT >= 30 &&
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false);
    }

    static boolean selectedForDisplay(Context context) {
        return requested(context) && OverlayMetricsStore.displayScope().id < 0
                && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean("access_picker_wadb", true);
    }

    private static final class Session {
        final Context context;
        final AtomicBoolean cancelled = new AtomicBoolean();
        final WadbFpsProofCache fpsProofs = new WadbFpsProofCache();
        final WadbForegroundProofCache foregroundProofs = new WadbForegroundProofCache();
        final WadbDirectMetrics directMetrics = new WadbDirectMetrics();
        final WadbGpuDiscoveryCache gpuDiscovery =
                new WadbGpuDiscoveryCache(android.os.SystemClock::elapsedRealtime);
        boolean ready;
        long readySince = -1;
        WirelessAdbConnection connection;
        WirelessAdbHelperChannel channel;
        Session(Context context) { this.context = context; }
        boolean stopped() { return cancelled.get() || !requested(context); }
        void cleanup() {
            try { if (channel != null) channel.close(); }
            finally {
                channel = null;
                if (connection != null) connection.close();
                connection = null;
            }
        }
    }

    static boolean usbEnabled(Context context) {
        try { return android.provider.Settings.Global.getInt(context.getContentResolver(),
                android.provider.Settings.Global.ADB_ENABLED, 0) == 1; }
        catch (RuntimeException unavailable) { return false; }
    }
    static boolean wirelessDebuggingEnabled(Context context) {
        try {
            return android.provider.Settings.Global.getInt(
                    context.getContentResolver(), "adb_wifi_enabled", 0) == 1;
        } catch (RuntimeException unavailable) { return false; }
    }

    private static boolean bootstrapAvailable(Context context) {
        return usbEnabled(context) && wirelessDebuggingEnabled(context);
    }

    // Immediate foreground startup path. Active sampling recovery below waits
    // for a retained offer before attempting the opt-in setting write.
    static boolean enableWirelessForStart(Context context) {
        synchronized (LOCK) {
            if (wirelessDebuggingEnabled(context)) return true;
            if (!WadbAutoBootstrap.mayEnable(WadbAutoBootstrap.enabled(context),
                    WadbAutoBootstrap.granted(context), usbEnabled(context),
                    session != null, WadbOfflineTicket.load(context) != null)) return false;
            return WadbAutoBootstrap.enableWireless(context);
        }
    }
    private static void observeUsbLocked(Context context) {
        if (usbObserver != null) return;
        usbObserver = new android.database.ContentObserver(new android.os.Handler(android.os.Looper.getMainLooper())) {
            @Override public void onChange(boolean selfChange) {
                if (!usbEnabled(context)) revokeUsb(context);
            }
        };
        try { context.getContentResolver().registerContentObserver(
                android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ADB_ENABLED),
                false, usbObserver); }
        catch (RuntimeException unavailable) { usbObserver = null; }
    }
    private static void revokeUsb(Context context) {
        synchronized (LOCK) {
            if (session != null) retireLocked(session, "USB debugging disabled");
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, false).apply();
            retainedWaitSince = -1;
            RECOVERY.reset();
        }
    }
    static WirelessAdbHelperChannel scanChannel(Context context) {
        synchronized (LOCK) {
            return selectedForDisplay(context) && usbEnabled(context) && session != null
                    && session.ready && session.channel != null && session.channel.offlineAlive()
                    ? session.channel : null;
        }
    }
    static String scanRead(Context context, WirelessAdbHelperChannel source, String request) throws Exception {
        if (scanChannel(context) != source) throw new IOException("Offline scan helper retired");
        String value = source.offlineScan(request);
        if (scanChannel(context) != source) throw new IOException("Offline scan reply retired");
        return value;
    }
    // Only automatic discovery gets a cache. Device Check, manual path scans,
    // and live metrics continue to use their existing fresh read paths.
    static String scanGpuDiscovery(Context context, WirelessAdbHelperChannel source,
                                   String request, int profileGeneration) throws Exception {
        final Session physical;
        synchronized (LOCK) {
            if (source == null || scanChannel(context) != source)
                throw new IOException("Offline scan helper retired");
            physical = session;
        }
        String reply = physical.gpuDiscovery.read(profileGeneration, request,
                () -> scanRead(context, source, request));
        if (scanChannel(context) != source) throw new IOException("Offline scan reply retired");
        return reply;
    }
    static void invalidateGpuDiscovery(WirelessAdbHelperChannel source) {
        synchronized (LOCK) {
            if (session != null && source != null && session.channel == source)
                session.gpuDiscovery.invalidate();
        }
    }
    static String shortStatus(Context context) {
        synchronized (LOCK) {
            if (session != null) return session.ready ? "WADB · READY" : "WADB · CONNECTING";
            return bootstrapAvailable(context) ? "WADB · RECONNECTING" : "WADB · RECONNECT";
        }
    }
    static String status(Context context) {
        synchronized (LOCK) {
            if (session != null && session.ready && session.channel != null)
                return (OWNERS.current() == null ? "Offline helper idle · PID " : "Offline helper ready · PID ")
                        + session.channel.helperPid();
            if (session != null) return "Starting offline helper… keep Wi-Fi on";
            if (WadbOfflineTicket.load(context) != null && usbEnabled(context))
                return "Reconnecting to existing helper…";
            return usbEnabled(context) ? "Helper unavailable · enable Wireless debugging and reconnect"
                    : "USB debugging disabled · enable it explicitly to reconnect";
        }
    }
    /** Accept only the provider's authenticated offer. No app restart or network needed. */
    static void offerRecovered(Context context, WadbOfflineProvider.Pending offer) {
        IO.execute(() -> {
            final Session next;
            synchronized (LOCK) {
                // Offers may have waited behind a bootstrap or explicit Stop.
                // Revalidate the original capability before attempting ATTACH.
                WadbOfflineTicket currentTicket = WadbOfflineTicket.load(context);
                if (SystemClock.elapsedRealtime() >= offer.expires || currentTicket == null
                        || offer.ticket == null || currentTicket.pid != offer.helperPid
                        || currentTicket.ticks != offer.ticket.ticks
                        || !WadbOfflineTicket.matches(currentTicket.secret, offer.ticket.secret)) return;
                if (session != null && session.ready) return;
                if (session != null) {
                    // Bootstrap may have been queued just before the offer. Let its
                    // normal failure/cleanup finish before taking the retained helper.
                    if (!session.cancelled.get()) {
                        IO.schedule(() -> offerRecovered(context, offer), 250, TimeUnit.MILLISECONDS);
                        return;
                    }
                }
                next = new Session(context);
                session = next;
                observeUsbLocked(context);
            }
            try {
                WadbOfflineClient client = new WadbOfflineClient(context, offer);
                next.channel = new WirelessAdbHelperChannel(client, next::stopped);
                next.channel.onDeath(() -> fail(next, new android.os.DeadObjectException()));
                next.channel.setTaskSignal(() -> dispatchTask(next));
                synchronized (LOCK) {
                    if (session != next || next.stopped() || !usbEnabled(context)) {
                        retireLocked(next, "retained helper no longer requested");
                        return;
                    }
                    next.ready = true;
                    next.readySince = SystemClock.elapsedRealtime();
                    retainedWaitSince = -1;
                    RECOVERY.reset();
                    android.util.Log.i("OnyxWadb", "Retained helper ready without ADB pid=" + next.channel.helperPid());
                    idleLocked(next);
                }
            } catch (Exception | LinkageError failure) {
                fail(next, failure);
            }
        });
    }

    static void warm(Context context) { warm(context, false); }
    static void retry(Context context) { warm(context, true); }
    private static void warm(Context context, boolean explicitRetry) {
        Context app = context.getApplicationContext();
        synchronized (LOCK) {
            if (!selectedForDisplay(app) || !usbEnabled(app) || session != null) return;
            if (explicitRetry) RECOVERY.reset();
            else if (!RECOVERY.due(SystemClock.elapsedRealtime())) return;
            if (WadbOfflineTicket.load(app) != null) return;
            // warm() is invoked on Activity resume, retry() by an explicit start/retry.
            // An unresolved retained capability always wins over automatic startup.
            if (!wirelessDebuggingEnabled(app) && !enableWirelessForStart(app)) return;
            observeUsbLocked(app);
            Session next = new Session(app);
            session = next;
            IO.execute(() -> connect(next));
        }
    }
    private static void idleLocked(Session current) {
        cancelIdleLocked();
        idleClose = IO.schedule(() -> {
            synchronized (LOCK) {
                if (session != current || OWNERS.current() != null) return;
            }
            try { if (current.channel != null) current.channel.idle(); }
            catch (Exception | LinkageError failure) { fail(current, failure); }
        }, IDLE_GRACE_MS, TimeUnit.MILLISECONDS);
    }

    private static boolean validGeneration(int owner) {
        return owner == 0 || OverlayMetricsStore.isCurrentGeneration(owner);
    }

    private static boolean accepts(WirelessAdbOwnership.Ticket ticket) {
        return OWNERS.accepts(ticket, WirelessAdbBackend::validGeneration)
                && session != null && ticket.transport == session && session.ready && !session.stopped()
                && selectedForDisplay(session.context);
    }

    boolean ensure(int owner) {
        synchronized (LOCK) {
            if (!validGeneration(owner) || !selectedForDisplay(context)) return false;
            if (!usbEnabled(context)) { revokeUsb(context); return false; }
            observeUsbLocked(context);
            if (session != null && session.stopped()) retireLocked(session, "selection changed");
            WirelessAdbOwnership.Ticket active = OWNERS.current();
            // A one-shot diagnostic (owner zero) must not steal a live sampling lease.
            if (owner == 0 && active != null && active.generation != 0
                    && validGeneration(active.generation)) return false;
            if (session == null) {
                long now = SystemClock.elapsedRealtime();
                boolean retained = WadbOfflineTicket.load(context) != null;
                if (retained) {
                    if (retainedWaitSince < 0) retainedWaitSince = now;
                    // Give the retained process observer first chance to deliver
                    // its Binder. Only an active sampler may attempt recovery.
                    if (!WirelessAdbRecoveryPolicy.mayRecoverRetained(owner != 0, retainedWaitSince, now))
                        return false;
                } else retainedWaitSince = -1;
                if (!RECOVERY.due(now)) return false;
                if (!wirelessDebuggingEnabled(context)) {
                    // No background diagnostic can turn on debugging. A real
                    // app/overlay sampling lease is an opted-in startup demand.
                    // With a ticket, the authenticated shell will verify the
                    // previous PID/start time before any replacement launch.
                    if (owner == 0 || !WadbAutoBootstrap.enableWireless(context)) {
                        RECOVERY.failed(now, -1);
                        return false;
                    }
                }
                Session next = new Session(context);
                session = next;
                IO.execute(() -> connect(next));
            }
            WirelessAdbOwnership.Ticket previous = OWNERS.current();
            WirelessAdbOwnership.Ticket ticket = OWNERS.claim(this, owner, session);
            cancelIdleLocked();
            if (previous != ticket) clearTaskPumpLocked();
            if (owner == 0) {
                Session current = session;
                idleClose = IO.schedule(() -> {
                    synchronized (LOCK) {
                        if (session == current && OWNERS.current() == ticket)
                            { OWNERS.clear(); clearTaskPumpLocked(); idleLocked(current); }
                    }
                }, IDLE_GRACE_MS, TimeUnit.MILLISECONDS);
            }
            if (previous != ticket && session.ready)
                android.util.Log.i("OnyxWadb", "Sampling owner transferred to " + owner
                        + " (transport reused)");
            return accepts(ticket);
        }
    }

    private static void connect(Session next) {
        try {
            if (next.stopped()) throw new InterruptedException();
            int port = next.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(PORT, -1);
            next.connection = WirelessAdbConnection.discoverAndConnect(next.context, port,
                    next::stopped, ignored -> {}, new WirelessAdbDiscoveryBudget());
            int verifiedPort = next.connection.port();
            // Optional permission is attempted only after explicit consent and
            // authenticated local ADB. A rejected grant does not prevent monitoring.
            try {
                next.connection.grantAutoBootstrap(next.context, next::stopped);
            } catch (InterruptedException interrupted) {
                throw interrupted;
            } catch (Exception | LinkageError denied) {
                android.util.Log.w("OnyxWadb", "Optional startup permission unavailable: "
                        + denied.getClass().getSimpleName());
            }
            if (next.stopped()) throw new InterruptedException();
            next.channel = next.connection.openOfflineHelper(next.context, next::stopped);
            next.connection = null; // bootstrap closed its TLS transport
            next.channel.onDeath(() -> fail(next, new android.os.DeadObjectException()));
            next.channel.setTaskSignal(() -> dispatchTask(next));
            synchronized (LOCK) {
                if (session != next || next.stopped()) throw new InterruptedException();
                next.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(PORT, verifiedPort).apply();
                next.ready = true;
                next.readySince = SystemClock.elapsedRealtime();
                retainedWaitSince = -1;
                WirelessAdbOwnership.Ticket owner = OWNERS.current();
                android.util.Log.i("OnyxWadb", "Live transport ready owner="
                        + (owner == null ? "idle" : owner.generation)
                        + " offline Binder pid=" + next.channel.helperPid() + "; ADB transport closed");
                if (owner == null) idleLocked(next);
            }
        } catch (Exception | LinkageError failure) {
            fail(next, failure);
        }
    }

    boolean ready() { return readyToken() != null; }

    // Changes on either a physical reconnect or sampling owner change.
    Object readyToken() {
        synchronized (LOCK) {
            WirelessAdbOwnership.Ticket ticket = OWNERS.current();
            return ticket != null && ticket.client == this && accepts(ticket) ? ticket : null;
        }
    }

    WadbFpsProofCache.Access fpsProofs(Object token, java.util.function.BooleanSupplier current) {
        return new WadbFpsProofCache.Access() {
            private WadbFpsProofCache active() {
                if (!(token instanceof WirelessAdbOwnership.Ticket)) return null;
                WirelessAdbOwnership.Ticket ticket = (WirelessAdbOwnership.Ticket) token;
                return ticket.client == WirelessAdbBackend.this && accepts(ticket)
                        && current.getAsBoolean() ? session.fpsProofs : null;
            }
            @Override public boolean matches(String key, String layer, long now) {
                synchronized (LOCK) {
                    WadbFpsProofCache cache = active();
                    return cache != null && cache.matches(key, layer, now);
                }
            }
            @Override public void verified(String key, String layer, long now) {
                synchronized (LOCK) {
                    WadbFpsProofCache cache = active();
                    if (cache != null) cache.verified(key, layer, now);
                }
            }
            @Override public void revoke(String key) {
                synchronized (LOCK) {
                    WadbFpsProofCache cache = active();
                    if (cache != null) cache.revoke(key);
                }
            }
            @Override public void clear() {
                synchronized (LOCK) {
                    WadbFpsProofCache cache = active();
                    if (cache != null) cache.clear();
                }
            }
        };
    }

    ExperimentalForegroundTransport.HandoffProof foregroundProofs(Object token, int flags) {
        if (!(token instanceof WirelessAdbOwnership.Ticket)) return null;
        WirelessAdbOwnership.Ticket ticket = (WirelessAdbOwnership.Ticket) token;
        synchronized (LOCK) {
            if (ticket.client != this || !accepts(ticket)) return null;
            session.foregroundProofs.configure(flags);
        }
        return new ExperimentalForegroundTransport.HandoffProof() {
            private WadbForegroundProofCache active() {
                return ticket.client == WirelessAdbBackend.this && accepts(ticket)
                        ? session.foregroundProofs : null;
            }
            @Override public boolean reuse(String pkg, long now) {
                synchronized (LOCK) {
                    WadbForegroundProofCache cache = active();
                    return cache != null && cache.reuse(ticket, flags, pkg, now);
                }
            }
            @Override public void verified(String pkg, long now) {
                synchronized (LOCK) {
                    WadbForegroundProofCache cache = active();
                    if (cache != null) cache.verified(ticket, flags, pkg, now);
                }
            }
            @Override public void invalidate() {
                synchronized (LOCK) {
                    WadbForegroundProofCache cache = active();
                    if (cache != null) cache.clear(flags);
                }
            }
        };
    }

    /** Local notification pump: no extra ADB commands or second socket. */
    void taskNotifications(Object token, Runnable callback) {
        synchronized (LOCK) {
            if (!(token instanceof WirelessAdbOwnership.Ticket)) return;
            WirelessAdbOwnership.Ticket ticket = (WirelessAdbOwnership.Ticket) token;
            if (ticket.client != this || !accepts(ticket)) return;
            if (callback == null || !session.channel.notificationsReady()) {
                clearTaskPumpLocked();
                return;
            }
            taskOwner = ticket;
            taskCallback = callback;
            taskRenewedAt = SystemClock.elapsedRealtime();
            if (!session.channel.offline() && taskPump == null)
                taskPump = IO.scheduleWithFixedDelay(WirelessAdbBackend::pumpTasks,
                        100, 100, TimeUnit.MILLISECONDS);
        }
    }

    private static void dispatchTask(Session source) {
        Runnable callback;
        synchronized (LOCK) {
            callback = session == source && accepts(taskOwner)
                    && SystemClock.elapsedRealtime() - taskRenewedAt <= 3000 ? taskCallback : null;
        }
        if (callback != null) {
            try { callback.run(); } catch (RuntimeException ignored) { }
        }
    }

    private static void pumpTasks() {
        final Session current;
        synchronized (LOCK) {
            if (!accepts(taskOwner) || !session.channel.notificationsReady()
                    || SystemClock.elapsedRealtime() - taskRenewedAt > 3000) {
                clearTaskPumpLocked();
                return;
            }
            current = session;
        }
        try { current.channel.drainTaskSignals(); }
        catch (Exception | LinkageError failure) { fail(current, failure); }
    }

    private static void clearTaskPumpLocked() {
        if (taskPump != null) taskPump.cancel(false);
        taskPump = null;
        taskOwner = null;
        taskCallback = null;
    }

    interface Read<T> { T get(WirelessAdbHelperChannel channel) throws Exception; }

    <T> T read(Object token, Read<T> read) throws Exception {
        return read(token, () -> true, read);
    }

    <T> T read(Object token, java.util.function.BooleanSupplier current, Read<T> read) throws Exception {
        return readOn(token, current, read, false);
    }

    String profiledMetrics(Object token, String spec) throws Exception {
        return readOn(token, () -> true, channel -> channel.profiledMetrics(spec), true);
    }

    String metrics(Object token, String freq, String load, int bits) throws Exception {
        return readOn(token, () -> true, channel -> channel.metrics(freq, load, bits), true);
    }

    private <T> T readOn(Object token, java.util.function.BooleanSupplier current,
                         Read<T> read, boolean metrics) throws Exception {
        ObsoleteFpsProbeException.requireCurrent(current);
        if (Thread.currentThread().isInterrupted())
            throw new InterruptedException("WADB consumer interrupted");
        if (!(token instanceof WirelessAdbOwnership.Ticket))
            throw new IOException("WADB sampling owner unavailable");
        WirelessAdbOwnership.Ticket ticket = (WirelessAdbOwnership.Ticket) token;
        final Session transport;
        final WirelessAdbHelperChannel channel;
        final boolean separate;
        synchronized (LOCK) {
            if (ticket.client != this || !accepts(ticket))
                throw new IOException("WADB sampling owner retired");
            transport = session;
            channel = transport.channel;
            separate = WadbRequestPolicy.separateMetricsLane(metrics,
                    channel != null && channel.supportsMetricsLane());
        }
        if (separate && channel != null && channel.offline()) {
            final boolean measure = profiling;
            final long startedNs = measure ? SystemClock.elapsedRealtimeNanos() : 0;
            try {
                return transport.directMetrics.run(() -> {
                    ObsoleteFpsProbeException.requireCurrent(current);
                    if (Thread.currentThread().isInterrupted())
                        throw new InterruptedException("WADB consumer interrupted");
                    synchronized (LOCK) {
                        if (!accepts(ticket)) throw new IOException("WADB sampling owner retired");
                    }
                }, () -> read.get(channel), failure -> fail(transport, failure));
            } finally {
                if (measure && profiling) {
                    requestTimings.record("OnyxWadbPerf", "metrics/service",
                            SystemClock.elapsedRealtimeNanos() - startedNs);
                }
            }
        }
        final boolean measure = profiling;
        final String stage = metrics ? (separate ? "metrics" : "metrics-serial") : "control-fps";
        final long submitted = measure ? SystemClock.elapsedRealtimeNanos() : 0;
        AtomicLong startedAt = new AtomicLong(-1);
        Future<T> task = (separate ? METRICS_IO : IO).submit(() -> {
            // Skip obsolete queued work before entering the protocol failure path.
            ObsoleteFpsProbeException.requireCurrent(current);
            synchronized (LOCK) {
                if (!accepts(ticket)) throw new IOException("WADB queued owner retired");
                startedAt.set(SystemClock.elapsedRealtime());
            }
            final long startedNs = measure ? SystemClock.elapsedRealtimeNanos() : 0;
            if (measure && profiling)
                requestTimings.record("OnyxWadbPerf", stage + "/queue", startedNs - submitted);
            T value;
            try {
                value = read.get(channel);
            } catch (ObsoleteFpsProbeException obsolete) {
                // A foreground change is cancellation, not transport failure.
                throw obsolete;
            } catch (WadbRequestPolicy.LocalRejection invalid) {
                // Rejected before writing anything. The authenticated stream is intact.
                android.util.Log.d("OnyxWadb", "Local request rejected: " + invalid.getMessage());
                throw invalid;
            } catch (Exception | LinkageError failure) {
                // The failure classifier preserves only successfully drained late
                // Binder replies. Unknown outstanding responses still retire the transport.
                fail(transport, failure);
                throw failure;
            } finally {
                startedAt.set(-1);
                if (measure && profiling)
                    requestTimings.record("OnyxWadbPerf", stage + "/service",
                            SystemClock.elapsedRealtimeNanos() - startedNs);
            }
            synchronized (LOCK) {
                if (!accepts(ticket)) throw new IOException("WADB reply owner retired");
            }
            return value;
        });
        try {
            T value = task.get(WadbRequestPolicy.CONSUMER_MS, TimeUnit.MILLISECONDS);
            ObsoleteFpsProbeException.requireCurrent(current);
            return value;
        }
        catch (InterruptedException interrupted) {
            // If already started, drain the reply on IO; never interrupt its stream.
            task.cancel(false);
            throw interrupted;
        } catch (TimeoutException timeout) {
            task.cancel(false);
            synchronized (LOCK) {
                long started = startedAt.get();
                if (accepts(ticket) && WadbRequestPolicy.retireOnConsumerDeadline(
                        transport.channel != null && transport.channel.offline(),
                        started, SystemClock.elapsedRealtime())) {
                    scheduleRetryLocked(transport);
                    retireLocked(transport, "active request deadline");
                } else {
                    // Queue delay and a suspended Binder consumer are not proof of a
                    // broken transport. The bounded Binder lane decides whether the
                    // native transaction drained or remained blocked.
                    android.util.Log.d("OnyxWadb", "Consumer deadline: dropping queued request or draining active reply");
                }
            }
            throw new IOException("WADB request deadline", timeout);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof ObsoleteFpsProbeException)
                throw (ObsoleteFpsProbeException) failed.getCause();
            if (failed.getCause() instanceof WadbRequestPolicy.LocalRejection)
                throw (WadbRequestPolicy.LocalRejection) failed.getCause();
            throw new IOException("WADB request failed", failed.getCause());
        }
    }

    // May be called by either request worker or Binder death callback.
    // Cleanup remains on the original control/transport lane.
    private static void fail(Session current, Throwable failure) {
        synchronized (LOCK) {
            if (session != current || current.cancelled.get()) return; // retirement already queued cleanup
            boolean intentional = current.stopped();
            if (!intentional && WadbRequestPolicy.retainAfterSchedulingGap(
                    current.ready, current.channel != null && current.channel.offlineAlive(), failure)) {
                android.util.Log.w("OnyxWadb", "Discarded late Binder reply; retaining offline helper pid="
                        + current.channel.helperPid() + " elapsed="
                        + ((WadbOfflineLane.SchedulingGap) failure).elapsed + "ms");
                return;
            }
            if (!intentional) scheduleRetryLocked(current);
            retireLocked(current, intentional ? "selection changed"
                    : "failure: " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    private static void scheduleRetryLocked(Session failed) {
        long delay = RECOVERY.failed(SystemClock.elapsedRealtime(), failed.readySince);
        android.util.Log.i("OnyxWadb", "Recovery scheduled on next active sample after " + delay + "ms");
    }

    static Object physicalTransport(Object token) {
        return token instanceof WirelessAdbOwnership.Ticket
                ? ((WirelessAdbOwnership.Ticket) token).transport : null;
    }

    private static void cancelIdleLocked() {
        if (idleClose != null) idleClose.cancel(false);
        idleClose = null;
    }

    private static void retireLocked(Session current, String reason) {
        if (session != current) return;
        cancelIdleLocked();
        session = null;
        OWNERS.clear();
        clearTaskPumpLocked();
        current.cancelled.set(true);
        current.ready = false;
        android.util.Log.i("OnyxWadb", "Live transport retiring: " + reason);
        IO.execute(current::cleanup);
    }

    void stop() { stop(false); }

    void suspend() { stop(true); }

    private void stop(boolean screenIdle) {
        synchronized (LOCK) {
            if (!OWNERS.release(this)) return; // late stop from the previous engine
            clearTaskPumpLocked();
            Session current = session;
            if (current == null) return;
            if (current.stopped()) {
                retireLocked(current, "selection changed");
                return;
            }
            // Preserve the detached helper during screen-off and ordinary idle.
            // Only the callback lease is released after the handoff grace.
            idleLocked(current);
        }
    }

    static void stopHelper(Context context, java.util.function.Consumer<Boolean> completed) {
        Context app = context.getApplicationContext();
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, false).commit();
        disableLive();
        IO.execute(() -> {
            WadbOfflineClient.retryPreviousStop();
            boolean confirmed = WadbOfflineTicket.load(app) == null && !WadbOfflineClient.shutdownUnconfirmed();
            synchronized (LOCK) { confirmed = confirmed && session == null; }
            final boolean result = confirmed;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> completed.accept(result));
        });
    }

    static void disableLive() {
        synchronized (LOCK) {
            if (session != null) retireLocked(session, "disabled by user");
            retainedWaitSince = -1;
            RECOVERY.reset();
        }
    }
}

package com.onyx.perfmonitor;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** One-shot shell-only Binder delivery. Never returns a privileged Binder to a caller. */
public class WadbOfflineProvider extends ContentProvider {
    static final String AUTHORITY = "com.onyx.perfmonitor.wadb";
    static final String METHOD = "attachHelper";
    static final String REATTACH = "reattachHelper";
    static final String TAG = "OnyxWadb";
    private static Pending pending;

    static final class Pending {
        final String nonce;
        WadbOfflineTicket ticket;
        final long expires = SystemClock.elapsedRealtime() + 25000;
        final CountDownLatch ready = new CountDownLatch(1);
        final IBinder owner = new Binder();
        IBinder helper;
        int helperPid;
        Pending(String nonce) { this.nonce = nonce; }
        void await(BooleanSupplier cancelled) throws Exception {
            while (SystemClock.elapsedRealtime() < expires) {
                if (cancelled.getAsBoolean()) throw new InterruptedException("Cancelled");
                if (ready.await(200, TimeUnit.MILLISECONDS)) return;
            }
            throw new IOException("No Binder delivery within startup deadline");
        }
    }

    static synchronized Pending begin(String nonce) {
        if (pending != null) throw new IllegalStateException("Helper already pending");
        return pending = new Pending(nonce);
    }

    static synchronized void end(Pending p) {
        if (pending == p) pending = null;
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid(), pid = Binder.getCallingPid();
        Log.i(TAG, "Provider call received uid=" + uid + " pid=" + pid);
        if (uid != 2000 || pid <= 0 || (!METHOD.equals(method) && !REATTACH.equals(method)))
            throw new SecurityException("Shell helper delivery only");
        if (REATTACH.equals(method)) {
            if (android.os.Build.VERSION.SDK_INT < 30) throw new SecurityException("Unsupported platform");
            android.content.Context context = getContext().getApplicationContext();
            WadbOfflineTicket ticket = WadbOfflineTicket.load(context);
            if (ticket == null || ticket.pid != pid || !WadbOfflineTicket.matches(ticket.secret, arg)
                    || extras == null || extras.getBinder("helper") == null)
                throw new SecurityException("No matching retained helper");
            Pending offer = new Pending("");
            offer.ticket = ticket;
            offer.helper = extras.getBinder("helper");
            offer.helperPid = pid;
            WirelessAdbBackend.offerRecovered(context, offer);
            Bundle ack = new Bundle();
            ack.putBinder("owner", offer.owner);
            return ack;
        }
        synchronized (WadbOfflineProvider.class) {
            Pending p = pending;
            if (p == null || p.helper != null || SystemClock.elapsedRealtime() >= p.expires
                    || !p.nonce.equals(arg) || extras == null)
                throw new SecurityException("No matching pending probe");
            IBinder helper = extras.getBinder("helper");
            if (helper == null) throw new IllegalArgumentException("Missing helper");
            p.helper = helper;
            p.helperPid = pid;
            Bundle ack = new Bundle();
            ack.putBinder("owner", p.owner);
            p.ready.countDown();
            Log.i(TAG, "Binder delivered by shell pid=" + pid);
            return ack;
        }
    }

    @Override public boolean onCreate() { Log.i(TAG, "Helper provider created"); return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { throw new UnsupportedOperationException(); }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}

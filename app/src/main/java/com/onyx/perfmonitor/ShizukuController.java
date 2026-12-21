package com.onyx.perfmonitor;

import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

/** Owns Shizuku permission, binder, and user-service lifecycle. */
final class ShizukuController {
    private static final int REQUEST_CODE = 1001;
    static final int USER_SERVICE_VERSION = 22;
    // Keep the service identity in sync with its wire protocol so upgrades
    // cannot accidentally bind an older cached privileged process.
    private static final String USER_SERVICE_TAG = "onyx-monitor-v" + USER_SERVICE_VERSION;
    private static final IBinder CLIENT_TOKEN = new android.os.Binder();

    static IOnyxUserService registerClient(IBinder binder) {
        if (binder == null || !binder.pingBinder()) return null;
        IOnyxUserService service = IOnyxUserService.Stub.asInterface(binder);
        try {
            int protocol = service.getProtocolVersion();
            if (protocol != USER_SERVICE_VERSION) {
                android.util.Log.w("OnyxHelperLifecycle", "Shizuku protocol mismatch: expected="
                        + USER_SERVICE_VERSION + " actual=" + protocol);
                return null;
            }
            if (service.registerClient(CLIENT_TOKEN)) {
                android.util.Log.i("OnyxHelperLifecycle", "Shizuku protocol verified: " + protocol);
                return service;
            }
        } catch (Exception | LinkageError error) {
            android.util.Log.w("OnyxHelperLifecycle", "Shizuku protocol/registration failed", error);
            // Never publish an unowned or incompatible privileged service.
        }
        android.util.Log.w("OnyxHelperLifecycle", "Shizuku client registration failed");
        return null;
    }

    private final MainActivity activity;
    private final Shizuku.UserServiceArgs serviceArgs;
    private volatile boolean holdsShizukuClient = false;

    private final Shizuku.OnRequestPermissionResultListener permissionListener;

    private final ServiceConnection serviceConnection =
            new ServiceConnection();

    private final Shizuku.OnBinderReceivedListener binderReceivedListener;

    private final Shizuku.OnBinderDeadListener binderDeadListener;
    private long bindRequestedAtMs = 0;

    ShizukuController(MainActivity activity) {
        this.activity = activity;

        permissionListener = (requestCode, grantResult) -> {
            if (requestCode != REQUEST_CODE) return;
            HardwareProfileEvents.ACCESS.fire();

            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this.activity,
                        "Shizuku permission granted!",
                        Toast.LENGTH_SHORT).show();
                startService();
            } else {
                Toast.makeText(this.activity,
                        "Shizuku permission denied.",
                        Toast.LENGTH_SHORT).show();
            }
        };

        binderReceivedListener = () -> {
            this.activity.cachedMonitoringMode = "";
            if (this.activity.monitoringEngine != null) {
                this.activity.monitoringEngine.resetMonitoringModeCheck();
            }

            HardwareProfileEvents.ACCESS.fire();
            this.activity.runOnUiThread(() -> {
                this.activity.shizukuBindRequested = false;
                startService();
            });
        };

        binderDeadListener = () -> {
            setService(null);
            if (this.activity.monitoringEngine != null) {
                this.activity.monitoringEngine.onShizukuDisconnected();
            }
            this.activity.shizukuBindRequested = false;
            HardwareProfileEvents.ACCESS.fire();
            this.activity.runOnUiThread(() ->
                    this.activity.setStatus("SHIZUKU · DISCONNECTED", true));
        };

        serviceArgs = createUserServiceArgs(activity.getPackageName());
    }

    // Activity and overlay must use exactly the same service identity.
    static Shizuku.UserServiceArgs createUserServiceArgs(String packageName) {
        return new Shizuku.UserServiceArgs(new ComponentName(packageName,
                ShizukuShellService.class.getName()))
                .tag(USER_SERVICE_TAG)
                .daemon(false)
                .processNameSuffix("onyx")
                .debuggable(false)
                .version(USER_SERVICE_VERSION);
    }

    private static final java.util.concurrent.atomic.AtomicInteger ACTIVE_CLIENTS =
            new java.util.concurrent.atomic.AtomicInteger(0);

    static void acquireUserServiceClient() {
        ACTIVE_CLIENTS.incrementAndGet();
    }

    /** Decrements the count and returns true only when no clients remain. */
    static boolean releaseUserServiceClient() {
        int remaining = ACTIVE_CLIENTS.updateAndGet(v -> Math.max(0, v - 1));
        return remaining == 0;
    }

    void registerListeners() {
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addBinderReceivedListener(binderReceivedListener);
        Shizuku.addRequestPermissionResultListener(permissionListener);
    }

    void unregisterListeners() {
        Shizuku.removeBinderDeadListener(binderDeadListener);
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeRequestPermissionResultListener(permissionListener);
    }

    /** Only a deliberate button tap may launch another app. Binder callbacks never do. */
    void connectFromUser() {
        if (Shizuku.pingBinder()) {
            startService();
            return;
        }
        try {
            android.content.Intent launch = activity.getPackageManager()
                    .getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (launch != null) {
                activity.startActivity(launch);
                return;
            }
        } catch (RuntimeException ignored) {}
        Toast.makeText(activity, "Shizuku is not running. Install or open Shizuku first.",
                Toast.LENGTH_LONG).show();
    }

    void startService() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (!Shizuku.pingBinder()) {
            activity.shizukuBindRequested = false;
            Toast.makeText(activity,
                    "Shizuku is not running.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        if (Shizuku.checkSelfPermission()
                != PackageManager.PERMISSION_GRANTED) {
            activity.shizukuBindRequested = false;
            requestAccess();
            return;
        }

        boolean acquiredHere = false;
        try {
            if (activity.shizukuService != null
                    && activity.shizukuService.asBinder().pingBinder()
                    && activity.monitoringEngine != null
                    && activity.monitoringEngine.hasLiveShizukuService()) {
                activity.shizukuBindRequested = false;
                return;
            }
            long now = android.os.SystemClock.elapsedRealtime();
            if (activity.shizukuBindRequested && now - bindRequestedAtMs < 4000) {
                return;
            }

            // A responsive Activity proxy is not proof the engine still owns
            // a usable connection. Rebind through the existing shared client.
            setService(null);
            activity.shizukuBindRequested = true;
            bindRequestedAtMs = now;
            if (!holdsShizukuClient) {
                holdsShizukuClient = true;
                acquiredHere = true;
                acquireUserServiceClient();
            }
            Shizuku.bindUserService(serviceArgs, serviceConnection);
        } catch (Exception e) {
            if (acquiredHere) {
                holdsShizukuClient = false;
                releaseUserServiceClient();
            }
            Toast.makeText(activity,
                    "Failed to start Shizuku service: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
            activity.shizukuBindRequested = false;
        }
    }

    void unbindService() {
        setService(null);
        activity.shizukuBindRequested = false;
        if (holdsShizukuClient && serviceArgs != null) {
            holdsShizukuClient = false;
            boolean removeService = releaseUserServiceClient()
                    && !FloatingFpsService.isOverlayAttached;
            try {
                Shizuku.unbindUserService(serviceArgs, serviceConnection, removeService);
            } catch (Exception ignored) {
            }
        }
    }

    private void requestAccess() {
        if (!Shizuku.pingBinder()) {
            Toast.makeText(activity,
                    "Shizuku is not running. Please start it first.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (Shizuku.isPreV11()) {
            Toast.makeText(activity,
                    "Your Shizuku version is not supported.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (Shizuku.checkSelfPermission()
                == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(activity,
                    "Shizuku access already granted!",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        Shizuku.requestPermission(REQUEST_CODE);
    }

    private void setService(IOnyxUserService service) {
        activity.shizukuService = service;
        if (activity.monitoringEngine != null) {
            activity.monitoringEngine.setShizukuService(service);
        }
    }

    private final class ServiceConnection
            implements android.content.ServiceConnection {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (!holdsShizukuClient || activity.isFinishing() || activity.isDestroyed()) return;
            IOnyxUserService service = registerClient(binder);
            setService(service);
            activity.shizukuBindRequested = false;
            if (service == null) {
                unbindService();
                return;
            }
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    Toast.makeText(activity,
                            "Shizuku service connected!",
                            Toast.LENGTH_SHORT).show();
                }
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            setService(null);
            activity.shizukuBindRequested = false;
            if (!holdsShizukuClient) return;
            if (Shizuku.pingBinder()) {
                activity.runOnUiThread(ShizukuController.this::startService);
            }
        }
    }
}

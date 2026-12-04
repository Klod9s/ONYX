package com.onyx.perfmonitor;

import android.content.ComponentName;
import android.os.IBinder;
import android.os.Process;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Read-only task query in the existing privileged process, using the device's own framework proxy. */
final class StructuredForegroundQuery {
    static final String PREF = "experimental_structured_foreground";
    private static final long TIMEOUT_MS = 500;

    // One outstanding query at most. A blocked Binder call cannot be reliably
    // interrupted; never queue additional work or spawn replacement workers.
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            0, 1, 15, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
                Thread thread = new Thread(r, "OnyxFocusedTask");
                thread.setDaemon(true);
                return thread;
            });

    // Accessed only by the executor's single worker.
    private IBinder binder;
    private Object manager;
    private Method focusedTask;
    private Field topActivity;

    String readPackage() {
        int uid = Process.myUid();
        if (uid != 0 && uid != 2000) return error("structured query requires root or shell");
        Future<String> future;
        try {
            future = executor.submit(this::query);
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

    private String query() {
        try {
            if (binder == null || !binder.isBinderAlive() || manager == null) {
                binder = (IBinder) Class.forName("android.os.ServiceManager")
                        .getMethod("checkService", String.class).invoke(null, "activity_task");
                if (binder == null) return error("activity_task unavailable");
                Class<?> type = Class.forName("android.app.IActivityTaskManager");
                manager = Class.forName("android.app.IActivityTaskManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, binder);
                if (manager == null) return error("task manager unavailable");
                focusedTask = type.getMethod("getFocusedRootTaskInfo");
                topActivity = null;
            }
            Object task = focusedTask.invoke(manager);
            if (task == null) return "";
            if (topActivity == null || !topActivity.getDeclaringClass().isInstance(task)) {
                topActivity = task.getClass().getField("topActivity");
            }
            Object component = topActivity.get(task);
            return component instanceof ComponentName
                    ? ((ComponentName) component).getPackageName() : "";
        } catch (Exception | LinkageError failure) {
            binder = null;
            manager = null;
            focusedTask = null;
            topActivity = null;
            Throwable cause = failure instanceof InvocationTargetException
                    && failure.getCause() != null ? failure.getCause() : failure;
            return error("structured query " + cause.getClass().getSimpleName());
        }
    }

    private static String error(String reason) {
        return ExperimentalLatencyTransport.ERROR_PREFIX + reason;
    }
}

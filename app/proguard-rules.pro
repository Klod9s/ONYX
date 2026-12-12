# libadb 3.1.1 TLS identity reset uses this exact private static field.
-keep class io.github.muntashirakon.adb.SslUtils {
    private static javax.net.ssl.SSLContext sslContext;
}

# Deadline watchdog closes the actual libadb socket on stalled operations.
-keep class io.github.muntashirakon.adb.AdbConnection {
    private java.net.Socket mSocket;
}

# Detached shell entry point loaded by app_process.
-keep class com.onyx.perfmonitor.WadbOfflineMain { public static void main(java.lang.String[]); }

-keep class com.onyx.perfmonitor.OnyxNative {
    native <methods>;
}

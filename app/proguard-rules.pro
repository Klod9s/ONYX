# libadb 3.1.1 TLS identity reset uses this exact private static field.
-keep class io.github.muntashirakon.adb.SslUtils {
    private static javax.net.ssl.SSLContext sslContext;
}

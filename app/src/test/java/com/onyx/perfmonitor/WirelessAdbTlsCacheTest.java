package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WirelessAdbTlsCacheTest {
    @Test public void pinnedTransportSocketLayoutIsCompatible() throws Exception {
        Class<?> type = Class.forName("io.github.muntashirakon.adb.AdbConnection", false,
                getClass().getClassLoader());
        java.lang.reflect.Field field = type.getDeclaredField("mSocket");
        assertEquals(java.net.Socket.class, field.getType());
        assertFalse(java.lang.reflect.Modifier.isStatic(field.getModifiers()));
    }

    @Test public void pinnedLibraryCacheLayoutIsCompatible() throws Exception {
        Class<?> type = Class.forName("io.github.muntashirakon.adb.SslUtils", false,
                getClass().getClassLoader());
        java.lang.reflect.Field field = type.getDeclaredField("sslContext");
        assertEquals(javax.net.ssl.SSLContext.class, field.getType());
        assertTrue(java.lang.reflect.Modifier.isStatic(field.getModifiers()));
        assertFalse(java.lang.reflect.Modifier.isFinal(field.getModifiers()));
    }
}

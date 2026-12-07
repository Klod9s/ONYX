package com.onyx.perfmonitor;

import org.junit.Test;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class WadbIoDeadlineTest {
    @Test public void deadlineClosesBlockedSocket() throws Exception {
        blockedRead(false);
    }

    @Test public void cancellationClosesBlockedSocket() throws Exception {
        blockedRead(true);
    }

    private void blockedRead(boolean cancel) throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        AtomicBoolean cancelled = new AtomicBoolean();
        CountDownLatch armed = new CountDownLatch(1);
        try (ServerSocket listener = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
             Socket client = new Socket(listener.getInetAddress(), listener.getLocalPort());
             Socket peer = listener.accept()) {
            Future<Boolean> result = worker.submit(() -> {
                try (WadbIoDeadline guard = new WadbIoDeadline(client, cancel ? 10000 : 250,
                        cancelled::get)) {
                    armed.countDown();
                    try {
                        client.getInputStream().read();
                        return false;
                    } catch (IOException expected) {
                        try { guard.complete(); return false; }
                        catch (IOException aborted) { return client.isClosed(); }
                    }
                }
            });
            assertTrue(armed.await(3, TimeUnit.SECONDS));
            if (cancel) cancelled.set(true);
            assertTrue(result.get(5, TimeUnit.SECONDS));
        } finally { worker.shutdownNow(); }
    }

    @Test public void completionDisarmsTimeoutAndCancellation() throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean();
        try (Socket socket = new Socket()) {
            try (WadbIoDeadline guard = new WadbIoDeadline(socket, 500, cancelled::get)) {
                guard.complete();
                cancelled.set(true);
                Thread.sleep(700);
                assertFalse(socket.isClosed());
                assertFalse(Thread.currentThread().isInterrupted());
            }
        }
    }

    @Test public void closedGuardCannotAffectNextOperation() throws Exception {
        try (Socket socket = new Socket()) {
            try (WadbIoDeadline guard = new WadbIoDeadline(socket, 300, null)) {
                guard.complete();
            }
            try (WadbIoDeadline next = new WadbIoDeadline(socket, 3000, null)) {
                Thread.sleep(500);
                next.complete();
                assertFalse(socket.isClosed());
                assertFalse(Thread.currentThread().isInterrupted());
            }
        }
    }
}

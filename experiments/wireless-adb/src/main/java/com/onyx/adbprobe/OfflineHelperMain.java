package com.onyx.adbprobe;

import android.net.Credentials;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileReader;
import java.io.IOException;

/** Bounded read-only shell-UID experiment. Never accepts commands or files from clients. */
public final class OfflineHelperMain {
    private static final String TAG = "OnyxWadbOffline";
    static final int MAGIC = 0x4f4e5935;
    static final int PING = 1;
    static final int STOP = 2;

    public static void main(String[] args) {
        // Hard lifetime bound, even if connect or a write blocks.
        Thread watchdog = new Thread(() -> {
            SystemClock.sleep(120000);
            Log.w(TAG, "Helper hard deadline reached");
            System.exit(1);
        }, "offline-probe-deadline");
        watchdog.setDaemon(true);
        watchdog.start();
        int result = 1;
        try {
            if (Process.myUid() != 2000 || args.length != 3
                    || !args[0].matches("onyx_offline_[a-f0-9]{32}"))
                throw new IOException("Expected shell UID and valid launch arguments");
            int ownerUid = Integer.parseInt(args[1]);
            int ownerPid = Integer.parseInt(args[2]);
            if (ownerUid < 10000 || ownerPid <= 0) throw new IOException("Invalid owner");
            try (LocalSocket socket = new LocalSocket()) {
                socket.connect(new LocalSocketAddress(args[0], LocalSocketAddress.Namespace.ABSTRACT));
                Credentials peer = socket.getPeerCredentials();
                if (peer.getUid() != ownerUid || peer.getPid() != ownerPid)
                    throw new IOException("Owner credential mismatch");
                socket.setSoTimeout(12000);
                DataInputStream in = new DataInputStream(socket.getInputStream());
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                Log.i(TAG, "Shell helper attached pid=" + Process.myPid() + " owner=" + ownerPid);
                while (true) {
                    int request = in.readUnsignedByte();
                    if (request == STOP) { result = 0; break; }
                    if (request != PING) throw new IOException("Unknown request");
                    // Prove that the helper can still perform a privileged read.
                    String cpu;
                    try (BufferedReader reader = new BufferedReader(new FileReader("/proc/stat"))) {
                        cpu = reader.readLine();
                    }
                    if (cpu == null || !cpu.startsWith("cpu ")) throw new IOException("CPU stat unavailable");
                    out.writeInt(MAGIC);
                    out.writeInt(Process.myUid());
                    out.writeInt(Process.myPid());
                    out.writeUTF(cpu);
                    out.flush();
                }
            }
        } catch (Exception failure) {
            Log.w(TAG, "Helper exit: " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
        } finally {
            Log.i(TAG, "Helper stopped pid=" + Process.myPid());
            System.exit(result);
        }
    }
}

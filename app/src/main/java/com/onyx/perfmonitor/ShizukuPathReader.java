package com.onyx.perfmonitor;

import android.os.RemoteException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Reads nodes through the Shizuku user service (shell uid). */
final class ShizukuPathReader extends GuardedPathReader {
    private final IOnyxUserService service;

    ShizukuPathReader(IOnyxUserService service) {
        super(DEFAULT_TIMEOUT_MS, DEFAULT_MAX_ABANDONED, 2);
        this.service = service;
    }

    @Override
    protected Result readNow(String path) {
        try {
            return parseReply(service.probeRead(path, MAX_BYTES));
        } catch (RemoteException | RuntimeException e) {
            return Result.of(Status.ERROR);
        }
    }

    @Override
    protected List<String> listNow(String dir) {
        try {
            String reply = service.probeList(dir);
            if (reply == null || reply.isEmpty()) return Collections.emptyList();
            List<String> names = new ArrayList<>();
            for (String name : reply.split("\n")) {
                if (!name.trim().isEmpty()) names.add(name.trim());
            }
            return names;
        } catch (RemoteException | RuntimeException e) {
            return Collections.emptyList();
        }
    }

    /** Reply is "STATUS:" followed by the text; see ShizukuShellService.probeRead. */
    static Result parseReply(String reply) {
        if (reply == null) return Result.of(Status.ERROR);
        int colon = reply.indexOf(':');
        if (colon < 0) return Result.of(Status.ERROR);
        String status = reply.substring(0, colon);
        String text = reply.substring(colon + 1);
        switch (status) {
            case "OK":
                return text.trim().isEmpty() ? Result.of(Status.EMPTY) : Result.ok(text);
            case "EMPTY":
                return Result.of(Status.EMPTY);
            case "DENIED":
                return Result.of(Status.DENIED);
            case "MISSING":
                return Result.of(Status.MISSING);
            default:
                return Result.of(Status.ERROR);
        }
    }
}

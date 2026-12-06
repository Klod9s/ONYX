package com.onyx.perfmonitor;

import java.util.function.BooleanSupplier;

/** A foreground probe is no longer needed, not a transport failure or thread interruption. */
final class ObsoleteFpsProbeException extends Exception {
    static void requireCurrent(BooleanSupplier current) throws ObsoleteFpsProbeException {
        if (!current.getAsBoolean()) throw new ObsoleteFpsProbeException();
    }
}

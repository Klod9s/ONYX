package com.onyx.perfmonitor;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** One bounded, single-line reply for the optional heavy FPS lane. */
final class RootFpsReplyCodec {
    static final String PREFIX = "__ONYX_FPS_REPLY__\t";
    private static final int MAX_BYTES = 400 * 1024;
    private static final int MAX_ENCODED = ((MAX_BYTES + 2) / 3) * 4;
    private RootFpsReplyCodec() {}

    static String encode(String reply) {
        byte[] bytes = (reply == null ? "" : reply).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES)
            bytes = (ExperimentalLatencyTransport.ERROR_PREFIX + "heavy FPS reply too large")
                    .getBytes(StandardCharsets.UTF_8);
        return Base64.getEncoder().encodeToString(bytes);
    }

    static String decode(String encoded) {
        if (encoded == null || encoded.length() > MAX_ENCODED) return null;
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            return bytes.length <= MAX_BYTES ? new String(bytes, StandardCharsets.UTF_8) : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static boolean validCommand(String command) {
        return "S".equals(command) || (command != null && command.matches("D\\t[0-9]{1,10}")) || (command != null && command.startsWith("C\t")
                && command.length() <= 258 && command.substring(2).matches("[A-Za-z0-9_.]+"));
    }
}

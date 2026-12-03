package com.onyx.perfmonitor;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Content-based session deduplication, scoped to a single backup restore.
 * Only safe session filenames are indexed; unrelated files are never opened.
 * Hashes are computed lazily for matching sizes and cached for this restore.
 */
final class BackupSessionIndex {
    private final Map<Long, List<File>> bySize = new HashMap<>();
    private final Map<File, String> hashes = new HashMap<>();

    BackupSessionIndex(File directory) {
        File[] existing = directory.listFiles((dir, name) -> SessionFileManager.isSafeSessionFilename(name));
        if (existing != null) for (File file : existing) if (file.isFile()) add(file);
    }

    void add(File file) {
        bySize.computeIfAbsent(file.length(), ignored -> new ArrayList<>()).add(file);
    }

    boolean contains(File source) throws IOException {
        List<File> candidates = bySize.get(source.length());
        if (candidates == null || candidates.isEmpty()) return false;
        String hash = digest(source);
        for (File candidate : candidates) {
            if (!candidate.isFile() || candidate.length() != source.length()) continue;
            String existing = hashes.get(candidate);
            if (existing == null) {
                existing = digest(candidate);
                hashes.put(candidate, existing);
            }
            if (hash.equals(existing)) return true;
        }
        return false;
    }

    private static String digest(File file) throws IOException {
        final MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException(e); }
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n);
        }
        byte[] hash = digest.digest();
        // Base64 is unnecessary; use portable hexadecimal without Android APIs.
        char[] chars = new char[hash.length * 2];
        String alphabet = "0123456789abcdef";
        for (int i = 0; i < hash.length; i++) {
            int value = hash[i] & 0xff;
            chars[2 * i] = alphabet.charAt(value >>> 4);
            chars[2 * i + 1] = alphabet.charAt(value & 15);
        }
        return new String(chars);
    }
}

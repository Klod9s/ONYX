package com.onyx.perfmonitor;

public class SessionItem {
    public final String fileName;
    public final long lastModified;
    private final long length;
    private final boolean metadataRead;
    final boolean recovered;
    final boolean partialRecovery;
    public final long sessionTimeMs;
    public final String deviceLabel;
    public final boolean imported;
    public final String originalName;

    public SessionItem(String fileName, long lastModified, long sessionTimeMs,
                       String deviceLabel, boolean imported, String originalName) {
        this(fileName, lastModified, sessionTimeMs, deviceLabel, imported, originalName, -1);
    }

    SessionItem(String fileName, long lastModified, long sessionTimeMs,
                String deviceLabel, boolean imported, String originalName, long length) {
        this(fileName, lastModified, sessionTimeMs, deviceLabel, imported, originalName, length, null);
    }

    SessionItem(String fileName, long lastModified, long sessionTimeMs,
                String deviceLabel, boolean imported, String originalName, long length, SessionData meta) {
        recovered = meta != null && "RECOVERED".equals(meta.mode);
        partialRecovery = recovered && "Partial".equals(meta.advancedMetadata.get("Recovery"));
        this.length = length;
        metadataRead = meta != null;
        this.fileName = fileName;
        this.lastModified = lastModified;
        this.sessionTimeMs = sessionTimeMs;
        this.deviceLabel = deviceLabel;
        this.imported = imported;
        this.originalName = originalName;
    }

    boolean matchesFile(long modified, long bytes) {
        return modified > 0 && bytes > 0 && lastModified == modified && length == bytes;
    }

    boolean canReuse(long modified, long bytes, String original) {
        return metadataRead && matchesFile(modified, bytes) && imported == (original != null)
                && (!imported || originalName.equals(original));
    }

    boolean sameStatsSource(SessionItem other) {
        return other != null && fileName.equals(other.fileName)
                && lastModified == other.lastModified && length == other.length
                && imported == other.imported && recovered == other.recovered;
    }
}

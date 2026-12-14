package com.onyx.perfmonitor;

public class SessionItem {
    public final String fileName;
    public final long lastModified;
    private final long length;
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
        this.length = length;
        this.fileName = fileName;
        this.lastModified = lastModified;
        this.sessionTimeMs = sessionTimeMs;
        this.deviceLabel = deviceLabel;
        this.imported = imported;
        this.originalName = originalName;
    }

    boolean sameStatsSource(SessionItem other) {
        return other != null && fileName.equals(other.fileName)
                && lastModified == other.lastModified && length == other.length
                && imported == other.imported;
    }
}

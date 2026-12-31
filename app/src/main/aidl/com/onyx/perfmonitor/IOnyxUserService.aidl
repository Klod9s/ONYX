package com.onyx.perfmonitor;

import com.onyx.perfmonitor.IOnyxTaskChangeCallback;

interface IOnyxUserService {
    void destroy() = 0;
    String readMetrics(String cachedGpuFreqPath, String cachedGpuLoadPath,
                           String cachedMaliPath, boolean searchMali, int maskBits) = 1;
    // Hardware path profile: read exactly the saved nodes (no discovery).
    String readMetricsProfiled(String spec) = 2;
    // Hardware path scan: one bounded, read-only node read / directory listing.
    String probeRead(String path, int maxBytes) = 3;
    String probeList(String dir) = 4;
    String getResumedActivityDump() = 5;
    String getWindowDump() = 6;
    String getSurfaceFlingerDump() = 7;
    String getSurfaceFlingerLayers() = 8;
    String getSurfaceFlingerLatency(String layerName) = 9;
    String getSurfaceFlingerLayerLatencySnapshot(String packageName, boolean blastOnly) = 10;
    String getSurfaceFlingerTimeStatsDump() = 11;
    String getSurfaceFlingerTimeStatsSnapshot() = 12;
    // Append-only so existing transaction IDs do not change.
    String getSurfaceFlingerLatencyDirect(String layerName) = 13;
    String getForegroundPackageDirect(boolean rootFocus) = 14;
    String getForegroundPackageStructured() = 15;
    String getForegroundPackageEventDriven(boolean rootFocus) = 16;
    String getForegroundPackageEager(boolean rootFocus, IOnyxTaskChangeCallback callback) = 17;
    String getForegroundPackageEventChecked(boolean rootFocus, IOnyxTaskChangeCallback callback, boolean forceFresh) = 18;
    oneway void releaseForegroundEvents(long requestedAt) = 19;
    // An owner Binder identifies one sampling ownership period even with eager notifications off.
    String getOwnedForegroundPackage(IOnyxTaskChangeCallback owner, boolean notifyChanges, boolean forceFresh) = 20;
    oneway void releaseOwnedForegroundEvents(IOnyxTaskChangeCallback owner, long requestedAt, boolean handoff) = 21;
    String getSurfaceFlingerLayersDirect() = 22;
    String getSurfaceFlingerCounterDirect(String packageName) = 23;
    // Process-owned token shared by Activity and overlay.
    boolean registerClient(IBinder token) = 24;
    String getForegroundPackageForDisplay(int displayId, IOnyxTaskChangeCallback owner,
            boolean useEvents, boolean notifyChanges, boolean forceFresh, boolean fallback) = 25;
    int getProtocolVersion() = 26;
    String getDisplayComposition(int layerStack, boolean directEnabled) = 27;
    String getDisplayLayerStack(int displayId) = 28;
    String getFpsDiagnosticReport(int displayId) = 29;
    String getRenderingHierarchy() = 30;
    String getGfxInfo(String packageName) = 31;
    String getSurfaceResolution(String request) = 32;
    String watchDisplayTasks(int displayId, IOnyxTaskChangeCallback owner, boolean renewOnly) = 33;
    // Reserved Shizuku removal/version-change transaction.
    void destroyForShizuku() = 16777114;
}

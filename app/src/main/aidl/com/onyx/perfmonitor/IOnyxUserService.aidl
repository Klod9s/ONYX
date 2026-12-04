package com.onyx.perfmonitor;

import com.onyx.perfmonitor.IOnyxTaskChangeCallback;

interface IOnyxUserService {
    void destroy();
    String readMetrics(String cachedGpuFreqPath, String cachedGpuLoadPath,
                           String cachedMaliPath, boolean searchMali, int maskBits);
    // Hardware path profile: read exactly the saved nodes (no discovery).
    String readMetricsProfiled(String spec);
    // Hardware path scan: one bounded, read-only node read / directory listing.
    String probeRead(String path, int maxBytes);
    String probeList(String dir);
    String getResumedActivityDump();
    String getWindowDump();
    String getSurfaceFlingerDump();
    String getSurfaceFlingerLayers();
    String getSurfaceFlingerLatency(String layerName);
    String getSurfaceFlingerLayerLatencySnapshot(String packageName, boolean blastOnly);
    String getSurfaceFlingerTimeStatsDump();
    String getSurfaceFlingerTimeStatsSnapshot();
    // Append-only so existing transaction IDs do not change.
    String getSurfaceFlingerLatencyDirect(String layerName);
    String getForegroundPackageDirect(boolean rootFocus);
    String getForegroundPackageStructured();
    String getForegroundPackageEventDriven(boolean rootFocus);
    String getForegroundPackageEager(boolean rootFocus, IOnyxTaskChangeCallback callback);
    String getForegroundPackageEventChecked(boolean rootFocus, IOnyxTaskChangeCallback callback, boolean forceFresh);
    oneway void releaseForegroundEvents(long requestedAt);
    // An owner Binder identifies one sampling ownership period even with eager notifications off.
    String getOwnedForegroundPackage(IOnyxTaskChangeCallback owner, boolean notifyChanges, boolean forceFresh);
    oneway void releaseOwnedForegroundEvents(IOnyxTaskChangeCallback owner, long requestedAt, boolean handoff);
    String getSurfaceFlingerLayersDirect();
    String getSurfaceFlingerCounterDirect(String packageName);
}

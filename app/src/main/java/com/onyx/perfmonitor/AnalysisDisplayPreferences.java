package com.onyx.perfmonitor;

import android.content.Context;

/** Display-only controls; never consulted by recording or live sampling. */
final class AnalysisDisplayPreferences {
    static final String FRAMES = "analysis_frame_graph";
    static final String EFFICIENCY = "show_performance_efficiency";
    static final String METADATA = "show_advanced_session_metadata";

    private AnalysisDisplayPreferences() {}

    static boolean visible(Context context, String key) {
        return context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean(key, true);
    }
}

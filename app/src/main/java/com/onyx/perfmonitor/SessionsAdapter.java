package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SessionsAdapter extends RecyclerView.Adapter<SessionsAdapter.Holder> {

    public interface Host {
        boolean isPinned(String fileName);
        void onCardTap(String fileName);
        void onMenu(View anchor, String fileName);
    }

    private final Context context;
    private final Host host;
    private final boolean material, minimal;
    private final List<SessionItem> items = new ArrayList<>();
    private final SimpleDateFormat cardDateFormat =
            new SimpleDateFormat("MMM dd, yyyy", Locale.getDefault());
    private final SimpleDateFormat cardTimeFormat =
            new SimpleDateFormat("hh:mm a", Locale.getDefault());

    private static final Object STATS_CHANGED = new Object();
    private static final Object ACCENT_CHANGED = new Object();

    /** Recolor rows without reloading session metadata or CSV summaries. */
    void refreshAccent() {
        if (!items.isEmpty()) notifyItemRangeChanged(0, items.size(), ACCENT_CHANGED);
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService statsWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "onyx-session-stats");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, String> statsCache = new HashMap<>();
    private final Set<String> statsLoading = new HashSet<>();

    private void applyCardPadding(View card) {
        if (minimal) card.setPadding(dp(12), dp(4), dp(8), dp(10));
        else if (material) card.setPadding(dp(16), dp(8), dp(12), dp(16));
        else card.setPadding(dp(14), dp(4), dp(6), dp(10));
    }

    private void bindStats(Holder h, String fileName) {
        String cached = statsCache.get(fileName);
        if (cached != null) {
            h.stats.setText(cached);
            return;
        }
        h.stats.setText(" "); // keeps the card height while loading
        loadStats(fileName);
    }

    private void loadStats(final String fileName) {
        if (!statsLoading.add(fileName)) return; // already on its way

        statsWorker.execute(() -> {
            File file = new File(context.getFilesDir(), fileName);
            long modified = file.lastModified();
            long length = file.length();
            android.content.SharedPreferences stored = context.getSharedPreferences(
                    SessionStatsCache.PREFS_NAME, Context.MODE_PRIVATE);

            // Reuse the saved summary when the file has not changed; on a miss,
            // scan only the time, FPS, and battery columns (skipping frame intervals).
            String cachedLine = SessionStatsCache.decode(
                    stored.getString(fileName, null), modified, length);
            if (cachedLine == null) {
                double[] quick = readQuickSummary(file);
                boolean valid = quick != null && quick[0] > 0;
                cachedLine = valid ? formatQuickSummary(quick) : "No readings";
                // Do not persist a failed load: it may be a temporary
                // low-memory condition rather than a bad file.
                if (valid && modified > 0) {
                    stored.edit().putString(fileName,
                                    SessionStatsCache.encode(modified, length, cachedLine))
                            .apply();
                }
            }
            final String line = cachedLine;

            mainHandler.post(() -> {
                statsLoading.remove(fileName);
                statsCache.put(fileName, line);
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i).fileName.equals(fileName)) {
                        notifyItemChanged(i, STATS_CHANGED); // partial rebind only
                        break;
                    }
                }
            });
        });
    }

    /**
     * Returns [rowCount, lastTimeSec, avgFpsOrNeg1, firstBatteryOrNeg1, lastBatteryOrNeg1],
     * or null on unreadable/empty file. Uses Rust native scanner when available.
     */
    private static double[] readQuickSummary(File file) {
        if (file == null || !file.isFile()) return null;
        if (OnyxNative.isAvailable()) {
            double[] nativeResult = OnyxNative.tryReadSessionQuickSummary(file.getAbsolutePath());
            if (nativeResult != null && nativeResult.length == 5) return nativeResult;
        }
        return readQuickSummaryJava(file);
    }

    static double[] readQuickSummaryJava(File file) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8), 64 * 1024)) {
            String line;
            boolean foundMarker = false;
            while ((line = reader.readLine()) != null) {
                if ("PERFORMANCE READINGS".equals(line)) {
                    foundMarker = true;
                    break;
                }
            }
            if (!foundMarker) return null;
            String header = reader.readLine();
            if (header == null) return null;

            int timeMsCol = -1;
            int[] pos = {0};
            int colIdx = 0;
            String field;
            while ((field = nextCsvField(header, pos)) != null) {
                if ("Time (ms)".equalsIgnoreCase(field.trim())) timeMsCol = colIdx;
                colIdx++;
            }

            int timeOffset = timeMsCol >= 0 ? 1 : 0;
            int fpsCol = 2 + timeOffset;
            int batCol = 6 + timeOffset;
            int stopAfter = Math.max(batCol, Math.max(timeMsCol, 7));

            long rowCount = 0;
            double lastTime = 0;
            double fpsSum = 0;
            long fpsCount = 0;
            double firstBat = -1, lastBat = -1;

            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) continue;
                pos[0] = 0;
                int c = 0;
                String c0 = "", timeMsStr = "", fpsStr = "", batStr = "";
                while ((field = nextCsvField(line, pos)) != null) {
                    if (c == 0) c0 = field;
                    if (c == timeMsCol) timeMsStr = field;
                    if (c == fpsCol) fpsStr = field;
                    if (c == batCol) batStr = field;
                    c++;
                    if (c > stopAfter) break;
                }
                if (c < 8) continue;

                double ts = -1;
                if (timeMsCol >= 0) {
                    double ms = parseDouble(timeMsStr);
                    if (Double.isFinite(ms)) ts = ms / 1000.0;
                }
                if (ts < 0) ts = parseMmss(c0, rowCount == 0 ? 0 : lastTime + 1);
                lastTime = ts;
                rowCount++;

                double f = parseDouble(fpsStr);
                if (Double.isFinite(f) && f > 0) {
                    fpsSum += f;
                    fpsCount++;
                }
                double b = parseDouble(batStr);
                if (Double.isFinite(b) && b >= 0) {
                    if (firstBat < 0) firstBat = b;
                    lastBat = b;
                }
            }
            if (rowCount == 0) return null;
            return new double[]{
                    rowCount, lastTime, fpsCount > 0 ? fpsSum / fpsCount : -1, firstBat, lastBat
            };
        } catch (Exception | OutOfMemoryError ignored) {
            return null;
        }
    }

    private static String nextCsvField(String line, int[] pos) {
        int len = line.length();
        int i = pos[0];
        if (i > len) return null;
        if (i == len) {
            pos[0] = len + 1;
            return "";
        }
        if (line.charAt(i) == '"') {
            int start = ++i;
            while (i < len) {
                if (line.charAt(i) == '"') {
                    if (i + 1 < len && line.charAt(i + 1) == '"') {
                        i += 2;
                        continue;
                    }
                    int end = i++;
                    while (i < len && line.charAt(i) != ',') i++;
                    pos[0] = i < len ? i + 1 : len + 1;
                    return line.substring(start, end);
                }
                i++;
            }
            pos[0] = len + 1;
            return line.substring(start);
        }
        int comma = line.indexOf(',', i);
        if (comma < 0) {
            pos[0] = len + 1;
            return line.substring(i);
        }
        pos[0] = comma + 1;
        return line.substring(i, comma);
    }

    private static double parseDouble(String raw) {
        if (raw == null) return Double.NaN;
        String s = raw.trim();
        if (s.isEmpty()) return Double.NaN;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static double parseMmss(String raw, double fallback) {
        if (raw == null || raw.isEmpty()) return fallback;
        String s = raw.trim();
        int c1 = s.indexOf(':');
        if (c1 < 0) {
            double v = parseDouble(s);
            return Double.isFinite(v) ? v : fallback;
        }
        int c2 = s.indexOf(':', c1 + 1);
        double sec;
        if (c2 < 0) {
            sec = parseDouble(s.substring(0, c1)) * 60.0 + parseDouble(s.substring(c1 + 1));
        } else {
            sec = parseDouble(s.substring(0, c1)) * 3600.0
                    + parseDouble(s.substring(c1 + 1, c2)) * 60.0
                    + parseDouble(s.substring(c2 + 1));
        }
        return Double.isFinite(sec) ? sec : fallback;
    }

    private static String formatQuickSummary(double[] quick) {
        List<String> parts = new ArrayList<>(3);
        double seconds = quick[1];
        parts.add(seconds < 60
                ? String.format(Locale.US, "%.0f s", seconds)
                : String.format(Locale.US, "%.1f min", seconds / 60.0));

        if (quick[2] > 0) {
            parts.add(String.format(Locale.US, "avg %.0f FPS", quick[2]));
        }
        if (quick[3] >= 0) {
            int change = (int) Math.round(quick[4] - quick[3]);
            parts.add(change == 0
                    ? "0% battery"
                    : (change > 0 ? "+" : "−") + Math.abs(change) + "% battery");
        }
        return TextUtils.join(" · ", parts);
    }

    public SessionsAdapter(Context context, Host host) {
        this.context = context;
        this.host = host;
        this.minimal = context instanceof MainActivity
                ? ((MainActivity) context).isMinimalUi() : AppUiStyle.MINIMAL.equals(AppUiStyle.selected(context));
        this.material = context instanceof MainActivity
                ? ((MainActivity) context).isMaterialUi()
                : AppUiStyle.MATERIAL.equals(AppUiStyle.selected(context));
    }

    public void submit(List<SessionItem> newItems) {
        final List<SessionItem> old = new ArrayList<>(items);

        DiffUtil.DiffResult result = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return old.size(); }
            @Override public int getNewListSize() { return newItems.size(); }
            @Override public boolean areItemsTheSame(int o, int n) {
                return old.get(o).fileName.equals(newItems.get(n).fileName);
            }
            @Override public boolean areContentsTheSame(int o, int n) {
                return false;
            }
        });

        items.clear();
        items.addAll(newItems);
        result.dispatchUpdatesTo(this);
        pruneStatsCache(newItems);
    }

    /** Drops saved summaries of sessions that no longer exist. */
    private void pruneStatsCache(List<SessionItem> current) {
        final Set<String> keep = new HashSet<>();
        for (SessionItem item : current) keep.add(item.fileName);

        // Same single worker as loadStats, so the two never interleave.
        statsWorker.execute(() -> {
            android.content.SharedPreferences stored = context.getSharedPreferences(
                    SessionStatsCache.PREFS_NAME, Context.MODE_PRIVATE);
            android.content.SharedPreferences.Editor editor = null;
            for (String key : stored.getAll().keySet()) {
                if (!keep.contains(key)) {
                    if (editor == null) editor = stored.edit();
                    editor.remove(key);
                }
            }
            if (editor != null) editor.apply();
        });
    }

    public String fileNameAt(int position) {
        return position >= 0 && position < items.size()
                ? items.get(position).fileName : null;
    }

    private int dp(float v) {
        return (int) (v * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView text(int size, boolean bold, int color) {
        TextView t = new TextView(context);
        t.setTextSize(size);
        t.setTextColor(AppUiStyle.textColor(context, color));
        if (material) t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        else if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private LinearLayout.LayoutParams lp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    /** Card with a still, constant glow: two faint rings behind an accent border. */
    private Drawable pinnedBackground(int accent) {
        if (minimal) {
            GradientDrawable selected = AppUiStyle.minimalSurface(context, dp(6), dp(1));
            selected.setColor(Color.BLACK);
            selected.setStroke(dp(1), Color.WHITE);
            return selected;
        }
        if (material) {
            GradientDrawable selected = AppUiStyle.solid(AppUiStyle.accentContainer(accent), dp(24));
            selected.setStroke(dp(1), accent);
            return selected;
        }
        int r = Color.red(accent), g = Color.green(accent), b = Color.blue(accent);

        GradientDrawable outer = new GradientDrawable();
        outer.setColor(Color.argb(20, r, g, b));
        outer.setCornerRadius(dp(21));

        GradientDrawable inner = new GradientDrawable();
        inner.setColor(Color.argb(56, r, g, b));
        inner.setCornerRadius(dp(17));

        GradientDrawable card = new GradientDrawable();
        card.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        card.setColors(new int[]{Color.rgb(22, 32, 48), Color.rgb(15, 22, 34)});
        card.setCornerRadius(dp(14));
        card.setStroke(dp(1.5f), accent);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{outer, inner, card});
        layers.setLayerInset(0, -dp(7), -dp(7), -dp(7), -dp(7));
        layers.setLayerInset(1, -dp(3), -dp(3), -dp(3), -dp(3));
        return layers;
    }

    static class Holder extends RecyclerView.ViewHolder {
        LinearLayout card;
        GradientDrawable bg;
        View menu;
        TextView badge, date, stats, device, imported;
        String fileName = "";

        Holder(LinearLayout card) {
            super(card);
            this.card = card;
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        applyCardPadding(card);

        // Same gradient as the Monitor cards. Keep the radius at 14dp:
        // the swipe strips in SwipeCallback are drawn with the same radius.
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(22, 32, 48), Color.rgb(15, 22, 34)});
        if (minimal) bg = AppUiStyle.minimalSurface(context, dp(6), dp(1));
        else if (material) bg = AppUiStyle.solid(AppUiStyle.CONTAINER, dp(24));
        else bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        card.setElevation(material || minimal ? 0 : dp(3));

        RecyclerView.LayoutParams rlp = new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(material ? 12 : 8);
        card.setLayoutParams(rlp);

        Holder h = new Holder(card);
        h.bg = bg;

        LinearLayout titleRow = new LinearLayout(context);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        h.date = text(material ? 16 : 15, true, Color.WHITE);
        titleRow.addView(h.date, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (minimal) {
            TextView more = text(12, true, AppUiStyle.minimalMuted(context));
            more.setText("More");
            more.setGravity(Gravity.CENTER);
            more.setFocusable(true);
            h.menu = more;
        } else {
            ImageButton more = new ImageButton(context);
            more.setImageResource(R.drawable.ic_more_vert);
            more.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (material) more.setColorFilter(AppUiStyle.MUTED);
            more.setPadding(dp(8), dp(8), dp(8), dp(8));
            h.menu = more;
        }
        h.menu.setTooltipText("Options");
        h.menu.setContentDescription("Session options");
        h.menu.setBackgroundColor(Color.TRANSPARENT);
        h.menu.setOnClickListener(v -> host.onMenu(v, h.fileName));
        titleRow.addView(h.menu, new LinearLayout.LayoutParams(dp(material || minimal ? 48 : 40), dp(material || minimal ? 48 : 40)));

        // "A" badge: shown instead of the menu on the pinned card
        h.badge = new TextView(context);
        h.badge.setText("A");
        h.badge.setTextSize(14);
        h.badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        h.badge.setGravity(Gravity.CENTER);
        h.badge.setVisibility(View.GONE);
        LinearLayout.LayoutParams badgeParams =
                new LinearLayout.LayoutParams(dp(26), dp(26));
        badgeParams.setMargins(0, 0, dp(7), 0);
        titleRow.addView(h.badge, badgeParams);

        card.addView(titleRow);

        h.stats = text(material ? 14 : 12, false, material ? Color.WHITE : Color.rgb(180, 194, 210));
        card.addView(h.stats, lp(0));

        h.device = text(material ? 12 : 10, false, material ? AppUiStyle.MUTED : Color.rgb(125, 136, 150));
        card.addView(h.device, lp(material ? 6 : 3));

        h.imported = text(material ? 11 : 10, true, Color.rgb(255, 190, 80));
        card.addView(h.imported, lp(material ? 4 : 2));

        int side = dp(material ? 0 : 6);
        h.date.setPadding(side, 0, 0, 0);
        h.stats.setPadding(side, 0, 0, 0);
        h.device.setPadding(side, 0, 0, 0);
        h.imported.setPadding(side, 0, 0, 0);

        return h;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        SessionItem item = items.get(position);
        h.fileName = item.fileName;

        bindAccent(h);
        bindDate(h, item);
        bindStats(h, item.fileName);
        h.device.setText(item.deviceLabel);

        h.imported.setVisibility(item.imported ? View.VISIBLE : View.GONE);
        if (item.imported) {
            h.imported.setText((material ? "Imported · " : "IMPORTED · ") + item.originalName);
        }

        h.card.setOnClickListener(v -> host.onCardTap(h.fileName));
    }

    private void bindAccent(Holder h) {
        boolean pinned = host.isPinned(h.fileName);
        int accent = AppColors.accent(context);
        if (pinned) {
            h.card.setBackground(pinnedBackground(accent));
            h.card.setElevation(0);
        } else {
            if (minimal) {
                h.bg.setColor(AppUiStyle.minimalSurfaceColor(context));
                h.bg.setStroke(dp(1), AppUiStyle.minimalLine(context));
            } else if (material) {
                // Dark tonal wash rather than a saturated card; pinned cards
                // remain visibly stronger with their full accent outline.
                h.bg.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
                h.bg.setColors(new int[]{
                        GlassStyle.mix(0xff292630, accent, .10f),
                        GlassStyle.mix(0xff211f26, accent, .045f)});
                h.bg.setStroke(dp(1), GlassStyle.mix(AppUiStyle.OUTLINE, accent, .18f));
            } else {
                h.bg.setStroke(dp(1), Color.argb(110,
                        Color.red(accent), Color.green(accent), Color.blue(accent)));
            }
            h.card.setBackground(h.bg);
            h.card.setElevation(material || minimal ? 0 : dp(3));
        }
        // setBackground can change the padding (pinned glow), so always reapply
        applyCardPadding(h.card);

        if (minimal) {
            h.date.setTextColor(pinned ? Color.WHITE : AppUiStyle.foreground(context));
            h.stats.setTextColor(pinned ? 0xffd0d0d0 : AppUiStyle.minimalMuted(context));
            h.device.setTextColor(pinned ? 0xffb0b0b0 : AppUiStyle.minimalMuted(context));
            // Preserve the imported-session marker in both Minimal palettes, including pinned cards.
            h.imported.setTextColor(pinned ? Color.rgb(255, 190, 80)
                    : AppUiStyle.textColor(context, Color.rgb(255, 190, 80)));
        }
        h.menu.setVisibility(pinned ? View.GONE : View.VISIBLE);

        h.badge.setVisibility(pinned ? View.VISIBLE : View.GONE);
        if (pinned) {
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(minimal ? Color.BLACK : accent);
            if (minimal) badgeBg.setStroke(dp(1), Color.WHITE);
            badgeBg.setCornerRadius(dp(material ? 13 : 8));
            h.badge.setBackground(badgeBg);
            h.badge.setTextColor(minimal ? Color.WHITE :
                    androidx.core.graphics.ColorUtils.calculateLuminance(accent) > 0.6
                            ? Color.rgb(13, 18, 26) : Color.WHITE);
        }
    }

    private void bindDate(Holder h, SessionItem item) {
        int accent = AppColors.accent(context);
        Date when = new Date(item.sessionTimeMs);
        String d = cardDateFormat.format(when);
        String t = cardTimeFormat.format(when);

        SpannableStringBuilder line = new SpannableStringBuilder(d + "  ·  " + t);
        line.setSpan(new ForegroundColorSpan(material ? AppUiStyle.MUTED : accent),
                d.length() + 5, line.length(), 0);
        String label = SessionLabels.get(context, item.fileName);
        h.date.setText(label.isEmpty() ? line : label + "\n" + line);
    }

    // When stats finish loading, only the stats line is updated, so a card
    // that's mid-swipe isn't disturbed.
    @Override
    public void onBindViewHolder(@NonNull Holder h, int position,
                                 @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && position < items.size()) {
            boolean known = true;
            for (Object payload : payloads)
                known &= payload == STATS_CHANGED || payload == ACCENT_CHANGED;
            if (known) {
                SessionItem item = items.get(position);
                if (payloads.contains(ACCENT_CHANGED)) {
                    bindAccent(h);
                    bindDate(h, item);
                }
                if (payloads.contains(STATS_CHANGED)) bindStats(h, item.fileName);
                return;
            }
        }
        super.onBindViewHolder(h, position, payloads);
    }

    // Return the currently displayed session filenames without touching disk.
    public List<String> fileNames() {
        List<String> names = new ArrayList<>(items.size());
        for (SessionItem item : items) {
            names.add(item.fileName);
        }
        return names;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }
}
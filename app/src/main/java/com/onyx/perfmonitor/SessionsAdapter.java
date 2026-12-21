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

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SessionsAdapter extends RecyclerView.Adapter<SessionsAdapter.Holder> {

    public interface Host {
        String pinBadge(String fileName);
        boolean selecting();
        void onPin(String fileName);
        void onSection(String name);
        void onCardTap(String fileName);
        void onMenu(View anchor, String fileName);
    }

    private final Context context;
    private final Host host;
    private final boolean material, minimal;
    private static final int SESSION = 0, SECTION = 1, PINNED_SESSION = 2;
    private List<SessionRow> items = java.util.Collections.emptyList();
    private Map<String, SessionItem> history = java.util.Collections.emptyMap();
    private final SimpleDateFormat cardDateFormat =
            new SimpleDateFormat("MMM dd, yyyy", Locale.getDefault());
    private final SimpleDateFormat cardTimeFormat =
            new SimpleDateFormat("hh:mm a", Locale.getDefault());

    private static final Object STATS_CHANGED = new Object();
    private static final Object ACCENT_CHANGED = new Object();

    /** Recolor rows without reloading session metadata or CSV summaries. */
    void refreshAppearance() {
        if (!items.isEmpty()) notifyItemRangeChanged(0, items.size(), ACCENT_CHANGED);
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService statsWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "onyx-session-stats");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, String> statsCache = new HashMap<>();
    private final Map<String, SessionItem> statsLoading = new HashMap<>();
    private boolean closed;

    void close() {
        closed = true;
        statsWorker.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        statsLoading.clear();
        statsCache.clear();
    }

    private void applyCardPadding(View card) {
        if (minimal) card.setPadding(dp(12), dp(4), dp(8), dp(10));
        else if (material) card.setPadding(dp(16), dp(8), dp(12), dp(16));
        else card.setPadding(dp(14), dp(4), dp(6), dp(10));
    }

    private void bindStats(Holder h, SessionItem item) {
        if (closed) return;
        String fileName = item.fileName;
        String cached = statsCache.get(fileName);
        if (cached != null) {
            h.stats.setText(cached);
            return;
        }
        h.stats.setText(" "); // keeps the card height while loading
        if (statsLoading.putIfAbsent(fileName, item) != null) return;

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
                // A delete or restore can replace this name while the worker is reading.
                if (closed || !statsLoading.remove(fileName, item)) return;
                statsCache.put(fileName, line);
                for (int i = 0; i < items.size(); i++) {
                    if (fileName.equals(fileNameAt(i))) {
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
    static double[] readQuickSummary(File file) {
        if (file == null || !file.isFile()) return null;
        double[] result = OnyxNative.tryReadSessionQuickSummary(file.getAbsolutePath());
        return result != null ? result : readQuickSummaryJava(file);
    }

    static double[] readQuickSummaryJava(File file) {
        return SessionData.readQuickSummary(file);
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

    void updateHistory(List<SessionItem> allItems) {
        if (closed) return;
        Map<String, SessionItem> incoming = new HashMap<>();
        for (SessionItem item : allItems) incoming.put(item.fileName, item);
        for (SessionItem item : history.values()) {
            if (!item.sameStatsSource(incoming.get(item.fileName))) {
                statsCache.remove(item.fileName);
                statsLoading.remove(item.fileName);
            }
        }
        history = incoming;
        pruneStatsCache(incoming.keySet());
    }

    void submit(List<SessionRow> newItems) {
        if (closed) return;
        List<SessionRow> old = items;
        DiffUtil.DiffResult result = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return old.size(); }
            @Override public int getNewListSize() { return newItems.size(); }
            @Override public boolean areItemsTheSame(int o, int n) {
                return old.get(o).sameRow(newItems.get(n));
            }
            @Override public boolean areContentsTheSame(int o, int n) {
                SessionRow before = old.get(o), after = newItems.get(n);
                if (before.item != null)
                    return before.item == after.item && before.nested() == after.nested();
                return before.count == after.count && before.expanded == after.expanded;
            }
        });
        items = newItems;
        result.dispatchUpdatesTo(this);
    }

    /** Drops saved summaries of sessions that no longer exist. */
    private void pruneStatsCache(Set<String> keep) {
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
        if (position < 0 || position >= items.size()) return null;
        SessionItem item = items.get(position).item;
        return item == null ? null : item.fileName;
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
            selected.setColor(AppUiStyle.foreground(context));
            selected.setStroke(dp(1), AppUiStyle.foreground(context));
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
        SettingsContentBuilder.ChevronView chevron;

        Holder(LinearLayout card) {
            super(card);
            this.card = card;
        }
    }

    @Override public int getItemViewType(int position) {
        return viewType(items.get(position), host);
    }

    static int viewType(SessionRow row, Host host) {
        if (row.item == null) return SECTION;
        // ItemTouchHelper releases a completed swipe when its holder detaches.
        // A payload rebind alone can leave the same card translated offscreen.
        return host.pinBadge(row.item.fileName) == null ? SESSION : PINNED_SESSION;
    }

    private Holder createSection() {
        LinearLayout header = new LinearLayout(context);
        Holder h = new Holder(header);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(material ? 64 : 56));
        header.setFocusable(true);
        header.setPadding(dp(16), dp(10), dp(12), dp(10));
        RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(-1, -2);
        params.bottomMargin = dp(material ? 12 : 8);
        header.setLayoutParams(params);
        if (material) {
            ImageView icon = new ImageView(context);
            icon.setImageResource(R.drawable.ic_nav_sessions);
            icon.setPadding(dp(8), dp(8), dp(8), dp(8));
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(38), dp(38));
            iconParams.setMarginEnd(dp(10));
            header.addView(icon, iconParams);
            h.menu = icon;
        }
        h.date = text(material ? 16 : 14, true, Color.WHITE);
        if (!material && !minimal) {
            h.date.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_section_mark, 0, 0, 0);
            h.date.setCompoundDrawablePadding(dp(8));
        }
        header.addView(h.date, new LinearLayout.LayoutParams(0, -2, 1f));
        h.stats = text(12, false, minimal ? AppUiStyle.minimalMuted(context) : AppUiStyle.MUTED);
        h.stats.setPadding(dp(8), 0, dp(8), 0);
        header.addView(h.stats);
        h.chevron = new SettingsContentBuilder.ChevronView(context, context.getResources().getDisplayMetrics().density);
        header.addView(h.chevron, new LinearLayout.LayoutParams(dp(32), dp(20)));
        return h;
    }

    private void bindSection(Holder h, SessionRow row) {
        int accent = AppColors.accent(context);
        if (minimal) h.card.setBackground(AppUiStyle.minimalSurface(context, dp(6), dp(1)));
        else if (material) {
            h.card.setBackground(AppUiStyle.raisedSurface(dp(24), AppUiStyle.MUTED, false, dp(1)));
            ((ImageView) h.menu).setColorFilter(accent);
            h.menu.setBackground(AppUiStyle.solid(AppUiStyle.accentContainer(accent), dp(14)));
        } else {
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.rgb(22, 32, 48), Color.rgb(15, 22, 34)});
            bg.setCornerRadius(dp(16));
            bg.setStroke(dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 110));
            h.card.setBackground(bg);
            h.date.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(accent));
        }
        String name = SessionGroups.title(row.group);
        h.date.setText(name);
        h.date.setTextColor(material ? Color.WHITE : accent);
        h.stats.setText(String.valueOf(row.count));
        h.chevron.setOpen(row.expanded);
        h.card.setContentDescription((row.expanded ? "Collapse " : "Expand ") + name
                + ", " + row.count + (row.count == 1 ? " session" : " sessions"));
        h.card.setOnClickListener(v -> host.onSection(row.group));
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == SECTION) return createSection();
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

        // Pin order doubles as comparison order for a pair.
        h.badge = new TextView(context);
        h.badge.setMinWidth(dp(26));
        h.badge.setMinHeight(dp(26));
        h.badge.setPadding(dp(5), 0, dp(5), 0);
        h.badge.setTextSize(14);
        h.badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        h.badge.setGravity(Gravity.CENTER);
        h.badge.setVisibility(View.GONE);
        LinearLayout.LayoutParams badgeParams =
                new LinearLayout.LayoutParams(-2, -2);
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
        SessionRow row = items.get(position);
        if (row.item == null) {
            bindSection(h, row);
            return;
        }
        // Inset the whole card so the swipe background follows its leading edge.
        RecyclerView.LayoutParams params = (RecyclerView.LayoutParams) h.card.getLayoutParams();
        int inset = row.nested() ? dp(16) : 0;
        if (params.getMarginStart() != inset) {
            params.setMarginStart(inset);
            h.card.setLayoutParams(params);
        }
        SessionItem item = row.item;
        h.fileName = item.fileName;

        bindAccent(h);
        bindDate(h, item);
        bindStats(h, item);
        h.device.setText(item.deviceLabel);

        h.imported.setVisibility(item.imported || item.partialRecovery ? View.VISIBLE : View.GONE);
        if (item.partialRecovery) {
            h.imported.setText((material ? "Partial recovery" : "PARTIAL RECOVERY")
                    + (item.imported ? " · " + item.originalName : ""));
        } else if (item.imported) {
            h.imported.setText((material ? "Imported · " : "IMPORTED · ") + item.originalName);
        }

        h.card.setOnClickListener(v -> host.onCardTap(h.fileName));
        h.card.setOnLongClickListener(v -> {
            host.onPin(h.fileName);
            return true;
        });
    }

    private void bindAccent(Holder h) {
        String badge = host.pinBadge(h.fileName);
        boolean pinned = badge != null;
        h.card.setSelected(pinned);
        h.badge.setContentDescription(pinned ? "Pinned " + badge : null);
        h.badge.setText(badge);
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
            int ink = pinned ? AppUiStyle.minimalBg(context) : AppUiStyle.foreground(context);
            int muted = pinned ? (AppUiStyle.light(context) ? 0xffcdcdcd : 0xff494949)
                    : AppUiStyle.minimalMuted(context);
            h.date.setTextColor(ink);
            h.stats.setTextColor(muted);
            h.device.setTextColor(muted);
            // Preserve the imported-session marker in both Minimal palettes, including pinned cards.
            h.imported.setTextColor(pinned ? ink
                    : AppUiStyle.textColor(context, Color.rgb(255, 190, 80)));
        }
        h.menu.setVisibility(pinned || host.selecting() ? View.GONE : View.VISIBLE);

        h.badge.setVisibility(pinned ? View.VISIBLE : View.GONE);
        if (pinned) {
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(minimal ? AppUiStyle.minimalBg(context) : accent);
            badgeBg.setCornerRadius(dp(material ? 13 : 8));
            h.badge.setBackground(badgeBg);
            h.badge.setTextColor(minimal ? AppUiStyle.foreground(context) :
                    androidx.core.graphics.ColorUtils.calculateLuminance(accent) > 0.6
                            ? Color.rgb(13, 18, 26) : Color.WHITE);
        }
    }

    private void bindDate(Holder h, SessionItem item) {
        int accent = minimal && host.pinBadge(item.fileName) != null ? AppUiStyle.minimalBg(context) : AppColors.accent(context);
        Date when = new Date(item.sessionTimeMs);
        String d = cardDateFormat.format(when);
        String t = cardTimeFormat.format(when);

        SpannableStringBuilder line = new SpannableStringBuilder(d + "  ·  " + t);
        line.setSpan(new ForegroundColorSpan(material ? AppUiStyle.MUTED : accent),
                d.length() + 5, line.length(), 0);
        String label = SessionLabels.get(context, item.fileName);
        h.date.setText(label.isEmpty() ? line : android.text.TextUtils.concat(label, "\n", line));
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
                SessionItem item = items.get(position).item;
                if (item == null) {
                    bindSection(h, items.get(position));
                    return;
                }
                if (payloads.contains(ACCENT_CHANGED)) {
                    bindAccent(h);
                    bindDate(h, item);
                }
                if (payloads.contains(STATS_CHANGED)) bindStats(h, item);
                return;
            }
        }
        super.onBindViewHolder(h, position, payloads);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }
}
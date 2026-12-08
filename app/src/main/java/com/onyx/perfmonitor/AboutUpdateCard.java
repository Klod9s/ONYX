package com.onyx.perfmonitor;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Activity-scoped About card. No background service, scheduled polling or monitor worker use. */
final class AboutUpdateCard {
    private static final long CACHE_MS = 6L * 60 * 60 * 1000;
    private static final long RETRY_MS = 15L * 60 * 1000;
    private static final int MUTED = 0xff919eaf;
    static final String PREFS = "release_updates";
    static final String AUTO = "automatic";
    private final MainActivity activity;
    private final SharedPreferences prefs;
    private final String installed, prefix;
    private final ReleaseVersion installedVersion;
    private final LinearLayout card, availableBox, notesBox, buttons;
    private final TextView heading, status, available, notes, later, releaseButton, check;
    private final ImageView icon;
    private final SettingsToggle auto;
    private ReleaseUpdateClient.Release update;
    private Thread worker;
    private boolean checking, destroyed;
    private String error = "";

    AboutUpdateCard(MainActivity activity, String installed) {
        this.activity = activity;
        this.installed = installed;
        installedVersion = ReleaseVersion.parse(installed);
        prefix = installedVersion != null && installedVersion.isPrerelease() ? "beta_" : "stable_";
        prefs = activity.getSharedPreferences(PREFS, MainActivity.MODE_PRIVATE);
        card = column();
        card.setPadding(activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(14));
        card.setBackground(activity.cardBg(activity.isMaterialUi() ? 24 : 16));

        LinearLayout header = row();
        icon = new ImageView(activity);
        icon.setImageResource(R.drawable.ic_update_download);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(activity.dp(22), activity.dp(22));
        ip.rightMargin = activity.dp(10);
        if (!activity.isMinimalUi()) header.addView(icon, ip);
        LinearLayout copy = column();
        heading = activity.text("App updates", 15, true, Color.WHITE);
        status = activity.text("", 12, false, activity.isMaterialUi() ? AppUiStyle.MUTED : MUTED);
        copy.addView(heading);
        // MainActivity.add's third argument is a width in pixels, not top spacing.
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = activity.dp(3);
        copy.addView(status, statusParams);
        header.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        activity.add(card, header, 0, 14);

        LinearLayout versions = row();
        LinearLayout local = column();
        local.addView(activity.text("Installed", 11, false, activity.isMaterialUi() ? AppUiStyle.MUTED : MUTED));
        local.addView(activity.text(display(installed), 14, true, Color.WHITE));
        versions.addView(local, new LinearLayout.LayoutParams(0, -2, 1));
        availableBox = column();
        availableBox.addView(activity.text("Available", 11, false, activity.isMaterialUi() ? AppUiStyle.MUTED : MUTED));
        available = activity.text("—", 14, true, Color.WHITE);
        availableBox.addView(available);
        versions.addView(availableBox, new LinearLayout.LayoutParams(0, -2, 1));
        activity.add(card, versions, 0, 12);

        notesBox = column();
        View divider = new View(activity);
        divider.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff374658);
        notesBox.addView(divider, new LinearLayout.LayoutParams(-1, activity.dp(1)));
        LinearLayout.LayoutParams notesTitleParams = new LinearLayout.LayoutParams(-1, -2);
        notesTitleParams.topMargin = activity.dp(12);
        notesTitleParams.bottomMargin = activity.dp(8);
        notesBox.addView(activity.text("What's new", 14, true, Color.WHITE), notesTitleParams);
        notes = activity.text("", 12, false, 0xffd2dce8);
        notes.setLineSpacing(activity.dp(3), 1f);
        activity.add(notesBox, notes, 0, 10);
        activity.add(card, notesBox, 0, 0);

        buttons = row();
        later = button("Later");
        releaseButton = button("View release");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, activity.dp(42), 1);
        lp.rightMargin = activity.dp(6);
        buttons.addView(later, lp);
        buttons.addView(releaseButton, new LinearLayout.LayoutParams(0, activity.dp(42), 1));
        activity.add(card, buttons, 0, 12);
        later.setOnClickListener(v -> {
            if (update == null) return;
            if (dismissed()) prefs.edit().remove(prefix + "dismissed").apply();
            else prefs.edit().putString(prefix + "dismissed", update.tag).apply();
            render();
        });
        releaseButton.setOnClickListener(v -> {
            if (update != null) activity.openUrl(update.url());
        });

        auto = new SettingsToggle(activity);
        auto.setText("Automatically check for updates");
        auto.setTextColor(AppUiStyle.foreground(activity));
        auto.setTextSize(13);
        auto.setChecked(prefs.getBoolean(AUTO, true));
        activity.add(card, auto, 0, 2);
        activity.add(card, activity.text("Checks when About is opened, at most every 6 hours after a successful check. No background checks.", 11, false, activity.isMaterialUi() ? AppUiStyle.MUTED : MUTED), 0, 10);
        check = button("Check for updates");
        card.addView(check, new LinearLayout.LayoutParams(-1, activity.dp(42)));
        check.setOnClickListener(v -> check(true));
        auto.setOnCheckedChangeListener((v, enabled) -> {
            prefs.edit().putBoolean(AUTO, enabled).apply();
            if (enabled) onShown();
            else render();
        });

        String tag = prefs.getString(prefix + "tag", "");
        if (ReleaseVersion.eligible(tag, false, installed))
            update = new ReleaseUpdateClient.Release(tag, prefs.getString(prefix + "notes", ""));
        render();
        activity.aboutRefreshers.add(this::style);
    }

    View view() { return card; }

    static String display(String version) {
        if (version == null || "unknown".equals(version)) return "Unknown";
        return version.startsWith("v") || version.startsWith("V") ? version : "v" + version;
    }

    private boolean dismissed() {
        return update != null && update.tag.equals(prefs.getString(prefix + "dismissed", ""));
    }

    private LinearLayout column() {
        LinearLayout v = new LinearLayout(activity);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    private LinearLayout row() {
        LinearLayout v = new LinearLayout(activity);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    private TextView button(String label) {
        TextView v = activity.text(label, 13, true, Color.WHITE);
        v.setGravity(Gravity.CENTER);
        v.setPadding(activity.dp(6), 0, activity.dp(6), 0);
        v.setFocusable(true);
        return v;
    }

    private void buttonStyle(TextView v, boolean primary) {
        int accent = activity.getAppAccentColor();
        if (activity.isMinimalUi()) {
            v.setBackground(AppUiStyle.minimalAction(activity, accent, false, activity.dp(6), activity.dp(1)));
            v.setTextColor(accent);
            return;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(activity.dp(22));
        int fill = activity.isMaterialUi() ? AppUiStyle.actionColor(accent) : accent;
        bg.setColor(primary ? fill : Color.TRANSPARENT);
        if (!primary) bg.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff374658);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff), bg, null));
        v.setTextColor(primary && androidx.core.graphics.ColorUtils.calculateLuminance(fill) > .5
                ? 0xff0d121a : Color.WHITE);
    }

    private void style() {
        int accent = activity.getAppAccentColor();
        icon.setColorFilter(accent);
        available.setTextColor(accent);
        auto.refreshAccent();
        buttonStyle(later, false);
        buttonStyle(releaseButton, true);
        buttonStyle(check, false);
        check.setAlpha(checking || installedVersion == null ? .55f : 1f);
    }

    private void render() {
        boolean found = update != null;
        heading.setText(found ? "Update available" : "App updates");
        String message;
        if (checking) message = "Checking GitHub…";
        else if (!error.isEmpty()) message = error;
        else if (installedVersion == null) message = "Installed version could not be identified.";
        else if (found) message = "A newer version of ONYX is available.";
        else if (prefs.getLong(prefix + "success", 0) > 0) message = "You're up to date as of the last check.";
        else message = "Check GitHub for a newer version.";
        status.setText(message);
        availableBox.setVisibility(found ? View.VISIBLE : View.INVISIBLE);
        available.setText(found ? display(update.tag) : "—");
        notesBox.setVisibility(found && !dismissed() ? View.VISIBLE : View.GONE);
        notes.setText(found ? update.notes : "");
        buttons.setVisibility(found ? View.VISIBLE : View.GONE);
        later.setText(dismissed() ? "What's new" : "Later");
        check.setText(checking ? "Checking…" : "Check for updates");
        check.setEnabled(!checking && installedVersion != null);
        style();
    }

    private static boolean recent(long timestamp, long now, long duration) {
        return timestamp > 0 && now >= timestamp && now - timestamp < duration;
    }

    void onShown() {
        if (prefs.getBoolean(AUTO, true)) check(false);
    }

    private void check(boolean manual) {
        if (destroyed || checking || installedVersion == null) return;
        long now = System.currentTimeMillis();
        if (!manual && (recent(prefs.getLong(prefix + "success", 0), now, CACHE_MS)
                || recent(prefs.getLong(prefix + "attempt", 0), now, RETRY_MS))) return;
        prefs.edit().putLong(prefix + "attempt", now).apply();
        checking = true;
        error = "";
        render();
        worker = new Thread(() -> {
            ReleaseUpdateClient.Release result = null;
            boolean ok = false;
            try {
                result = ReleaseUpdateClient.fetch(installed);
                ok = true;
            } catch (Exception ignored) {}
            final ReleaseUpdateClient.Release fetched = result;
            final boolean success = ok;
            activity.runOnUiThread(() -> {
                if (destroyed || activity.isDestroyed() || activity.isFinishing()) return;
                checking = false;
                worker = null;
                if (success) {
                    update = fetched;
                    SharedPreferences.Editor edit = prefs.edit().putLong(prefix + "success", System.currentTimeMillis());
                    if (fetched == null) edit.remove(prefix + "tag").remove(prefix + "notes");
                    else edit.putString(prefix + "tag", fetched.tag).putString(prefix + "notes", fetched.notes);
                    edit.apply();
                } else {
                    error = "Couldn't check GitHub. Check your connection and try again.";
                }
                render();
            });
        }, "OnyxReleaseCheck");
        worker.start();
    }

    void destroy() {
        destroyed = true;
        if (worker != null) worker.interrupt();
    }
}

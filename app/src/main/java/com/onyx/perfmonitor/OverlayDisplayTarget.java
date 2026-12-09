package com.onyx.perfmonitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckedTextView;
import android.widget.ListAdapter;
import android.widget.ListView;
import java.util.ArrayList;
import java.util.List;

/** Initial attachment policy. Never automatically jump to an arbitrary virtual display. */
final class OverlayDisplayTarget {
    static final String EXTRA_DISPLAY_ID = "overlay_start_display";
    static final int AUTOMATIC = -1;
    // Manual selection is process-local until stable display identity/migration is implemented.
    private static int selected = AUTOMATIC;
    private static String selectedName;

    private OverlayDisplayTarget() {}

    static void putActivityHint(Activity activity, Intent intent) {
        Display d = activity.getWindow().getDecorView().getDisplay();
        intent.putExtra(EXTRA_DISPLAY_ID, d == null ? Display.DEFAULT_DISPLAY : d.getDisplayId());
    }

    private static DisplayManager manager(Context c) {
        return (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
    }

    static boolean usable(Display d) {
        return d != null && d.isValid() && (d.getDisplayId() == Display.DEFAULT_DISPLAY
                || (d.getState() == Display.STATE_ON && (d.getFlags() & Display.FLAG_PRIVATE) == 0));
    }

    static String diagnosticSelection() {
        return selected == AUTOMATIC ? "Automatic" : selected + " (" + selectedName + ")";
    }

    static int chooseId(int choice, int hint, int[] available) {
        int wanted = choice == AUTOMATIC ? hint : choice;
        for (int id : available) if (id == wanted) return id;
        return Display.DEFAULT_DISPLAY;
    }

    static Display resolve(Context context, int hint) {
        DisplayManager dm = manager(context);
        if (dm == null) {
            DisplayDiagnostics.event("Resolve: DisplayManager unavailable");
            return null;
        }
        int choice = selected;
        Display explicit = choice == AUTOMATIC ? null : dm.getDisplay(choice);
        if (choice != AUTOMATIC && (!usable(explicit) || !explicit.getName().equals(selectedName))) {
            DisplayDiagnostics.event("Explicit selection unavailable or name changed: " + choice
                    + "; current=" + DisplayDiagnostics.describe(explicit));
            choice = Display.DEFAULT_DISPLAY;
        }
        Display[] displays = dm.getDisplays();
        int[] ids = new int[displays.length];
        int count = 0;
        for (Display display : displays) if (usable(display)) ids[count++] = display.getDisplayId();
        int resolved = chooseId(choice, hint, java.util.Arrays.copyOf(ids, count));
        DisplayDiagnostics.event("Resolve: selected=" + diagnosticSelection() + ", activity hint=" + hint
                + ", eligible=" + java.util.Arrays.toString(java.util.Arrays.copyOf(ids, count))
                + ", resolved=" + resolved);
        return dm.getDisplay(resolved);
    }

    static String label(Context c) {
        if (selected == AUTOMATIC) return "Overlay display: Automatic";
        if (selected == Display.DEFAULT_DISPLAY) return "Overlay display: Phone";
        DisplayManager dm = manager(c);
        Display d = dm == null ? null : dm.getDisplay(selected);
        return "Overlay display: " + (usable(d) && d.getName().equals(selectedName)
                ? d.getName() : "Disconnected (phone fallback)");
    }

    // Preserve the framework dialog layout, typography and radio button placement.
    private static CharSequence themedText(String text, int color) {
        android.text.SpannableString styled = new android.text.SpannableString(text);
        styled.setSpan(new android.text.style.ForegroundColorSpan(color),
                0, styled.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return styled;
    }

    static void showPicker(MainActivity activity, Runnable refresh) {
        DisplayManager dm = manager(activity);
        if (dm == null) return;
        List<String> labels = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        labels.add("Automatic (follow ONYX)");
        ids.add(AUTOMATIC);
        labels.add("Phone display");
        ids.add(Display.DEFAULT_DISPLAY);
        for (Display d : dm.getDisplays()) {
            if (!usable(d) || d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
            labels.add(d.getName() + " (Display " + d.getDisplayId() + ")");
            ids.add(d.getDisplayId());
        }
        int foreground = AppUiStyle.foreground(activity);
        CharSequence[] themedLabels = new CharSequence[labels.size()];
        for (int i = 0; i < labels.size(); i++)
            themedLabels[i] = themedText(labels.get(i), foreground);
        AlertDialog.Builder builder = activity.isMinimalUi()
                ? activity.darkDialogBuilder() : new AlertDialog.Builder(activity);
        AlertDialog dialog = builder
                .setTitle(themedText("Overlay display", foreground))
                .setSingleChoiceItems(themedLabels, ids.indexOf(selected), (d, which) -> {
                    selected = ids.get(which);
                    Display display = selected >= 0 ? dm.getDisplay(selected) : null;
                    selectedName = display == null ? null : display.getName();
                    refresh.run();
                    activity.requestOverlayDisplayUpdate();
                    d.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
        int accent = activity.getAppAccentColor();
        int inactive = activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : android.graphics.Color.WHITE;
        tintDisplayChoices(dialog.getListView(), ids.indexOf(selected), accent, inactive, foreground);
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(
                activity.isMinimalUi() ? AppUiStyle.minimalSurface(activity, activity.dp(6), activity.dp(1))
                        : activity.cardBg(16));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(accent);
        if (activity.isMinimalUi()) {
            android.widget.Button cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            cancel.setAllCaps(false);
            cancel.setBackgroundTintList(null);
            cancel.setStateListAnimator(null);
            cancel.setElevation(0f);
            cancel.setBackground(new android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf(activity.isMinimalLightUi() ? 0x18000000 : 0x22ffffff),
                    null, AppUiStyle.solid(android.graphics.Color.WHITE, activity.dp(6))));
        }
    }

    private static void tintDisplayChoices(ListView list, int selectedIndex, int accent, int inactive, int foreground) {
        if (list == null || list.getAdapter() == null) return;
        ListAdapter original = list.getAdapter();
        ColorStateList tint = new ColorStateList(
                new int[][] {{android.R.attr.state_checked}, {}},
                new int[] {accent, inactive});
        // Reuse the framework's own row views, including their checkmark placement.
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return original.getCount(); }
            @Override public Object getItem(int position) { return original.getItem(position); }
            @Override public long getItemId(int position) { return original.getItemId(position); }
            @Override public boolean hasStableIds() { return original.hasStableIds(); }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                View row = original.getView(position, convertView, parent);
                if (row instanceof CheckedTextView) {
                    CheckedTextView choice = (CheckedTextView) row;
                    // Material single-choice rows draw the radio at drawableStart,
                    // not as a CheckedTextView checkmark.
                    choice.setTextColor(foreground);
                    choice.setCompoundDrawableTintList(tint);
                    choice.setCheckMarkTintList(tint);
                }
                return row;
            }
        });
        if (selectedIndex >= 0) list.setItemChecked(selectedIndex, true);
    }
}

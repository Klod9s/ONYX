package com.onyx.perfmonitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.view.Display;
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

    private static boolean usable(Display d) {
        return d != null && d.isValid() && (d.getDisplayId() == Display.DEFAULT_DISPLAY
                || (d.getState() == Display.STATE_ON && (d.getFlags() & Display.FLAG_PRIVATE) == 0));
    }

    static int chooseId(int choice, int hint, int[] available) {
        int wanted = choice == AUTOMATIC ? hint : choice;
        for (int id : available) if (id == wanted) return id;
        return Display.DEFAULT_DISPLAY;
    }

    static Display resolve(Context context, int hint) {
        DisplayManager dm = manager(context);
        if (dm == null) return null;
        int choice = selected;
        Display explicit = choice == AUTOMATIC ? null : dm.getDisplay(choice);
        if (choice != AUTOMATIC && (!usable(explicit) || !explicit.getName().equals(selectedName))) {
            choice = Display.DEFAULT_DISPLAY;
        }
        Display[] displays = dm.getDisplays();
        int[] ids = new int[displays.length];
        int count = 0;
        for (Display display : displays) if (usable(display)) ids[count++] = display.getDisplayId();
        return dm.getDisplay(chooseId(choice, hint, java.util.Arrays.copyOf(ids, count)));
    }

    static String label(Context c) {
        if (selected == AUTOMATIC) return "Overlay display: Automatic";
        if (selected == Display.DEFAULT_DISPLAY) return "Overlay display: Phone";
        DisplayManager dm = manager(c);
        Display d = dm == null ? null : dm.getDisplay(selected);
        return "Overlay display: " + (usable(d) && d.getName().equals(selectedName)
                ? d.getName() : "Disconnected (phone fallback)");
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
        android.widget.TextView title = new android.widget.TextView(activity);
        title.setText("Overlay display");
        title.setTextColor(android.graphics.Color.WHITE);
        title.setTextSize(20);
        title.setPadding(activity.dp(24), activity.dp(20), activity.dp(24), activity.dp(12));
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<String>(
                activity, android.R.layout.select_dialog_singlechoice, labels) {
            @Override public android.view.View getView(int position, android.view.View convertView,
                    android.view.ViewGroup parent) {
                android.view.View view = super.getView(position, convertView, parent);
                if (view instanceof android.widget.TextView) {
                    ((android.widget.TextView) view).setTextColor(android.graphics.Color.WHITE);
                }
                return view;
            }
        };
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setCustomTitle(title)
                .setSingleChoiceItems(adapter, ids.indexOf(selected), (d, which) -> {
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
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(activity.cardBg(16));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(activity.getAppAccentColor());
    }
}

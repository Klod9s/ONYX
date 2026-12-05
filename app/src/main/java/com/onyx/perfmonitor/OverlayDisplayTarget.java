package com.onyx.perfmonitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.widget.Toast;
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

    static Display resolve(Context context, Intent intent) {
        DisplayManager dm = manager(context);
        if (dm == null) return null;
        int hint = intent == null ? Display.DEFAULT_DISPLAY
                : intent.getIntExtra(EXTRA_DISPLAY_ID, Display.DEFAULT_DISPLAY);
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
        if (activity.getPrefs().getBoolean("overlay_enabled", false) || FloatingFpsService.isOverlayAttached) {
            Toast.makeText(activity, "Turn off overlay before changing its display", Toast.LENGTH_SHORT).show();
            return;
        }
        DisplayManager dm = manager(activity);
        if (dm == null) return;
        List<String> labels = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        labels.add("Automatic (display where ONYX starts)");
        ids.add(AUTOMATIC);
        labels.add("Phone display");
        ids.add(Display.DEFAULT_DISPLAY);
        for (Display d : dm.getDisplays()) {
            if (!usable(d) || d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
            labels.add(d.getName() + " (Display " + d.getDisplayId() + ")");
            ids.add(d.getDisplayId());
        }
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Overlay display")
                .setSingleChoiceItems(labels.toArray(new String[0]), ids.indexOf(selected), (d, which) -> {
                    if (activity.getPrefs().getBoolean("overlay_enabled", false) || FloatingFpsService.isOverlayAttached) {
                        d.dismiss();
                        return;
                    }
                    selected = ids.get(which);
                    Display display = selected >= 0 ? dm.getDisplay(selected) : null;
                    selectedName = display == null ? null : display.getName();
                    refresh.run();
                    d.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(activity.cardBg(16));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(activity.getAppAccentColor());
    }
}

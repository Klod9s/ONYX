package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.function.IntConsumer;

/** Transactional editor. The preview uses simulated data, never a monitoring engine. */
final class CustomOverlayEditor {
    private final MainActivity activity;
    private final int style;
    private final Runnable saved;
    private CustomOverlayLayout draft;
    private CustomOverlayView preview;
    private int selected;
    private boolean updating;
    private boolean grid = true, snap;
    private EditText name, label;
    private TextView canvasW, canvasH, scaleValue;
    private android.widget.SeekBar scaleSlider;
    private Button elementPicker, remove;
    private CheckBox bold, italic, iconLabel;
    private TextView thermalNote;
    private final android.graphics.Paint labelMeasure = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private View colorSwatch;
    private TextView colorValue;
    private boolean editorOpen;
    private LinearLayout elementControls, textControls, font;
    private static final int MUTED = 0xff919eaf;

    static void choose(MainActivity activity, Runnable saved) {
        String[] names = new String[CustomOverlayLayout.SLOT_COUNT];
        for (int i = 0; i < names.length; i++) {
            names[i] = (i + 1) + ". " + CustomOverlayStore.styleName(activity.getPrefs(),
                    CustomOverlayLayout.FIRST_STYLE + i);
        }
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Overlay Builder · choose layout")
                .setItems(names, (d, which) -> new CustomOverlayEditor(activity,
                        CustomOverlayLayout.FIRST_STYLE + which, saved).show())
                .setNegativeButton("Cancel", null), false);
    }

    private CustomOverlayEditor(MainActivity activity, int style, Runnable saved) {
        this.activity = activity;
        this.style = style;
        this.saved = saved;
        draft = CustomOverlayStore.load(activity.getPrefs(), style).copy();
    }

    private void show() {
        LinearLayout body = column();
        body.setPadding(dp(14), 0, dp(14), dp(12));
        body.setFocusableInTouchMode(true);
        section(body, "OVERLAY AREA", false);
        add(body, text("Edit layout name", 12, MUTED));
        name = input(false, 40);
        name.setText(draft.name);
        add(body, name);

        LinearLayout shell = column();
        shell.setPadding(dp(14), 0, dp(14), 0);
        add(shell, text("CANVAS PREVIEW · simulated readings", 11, MUTED));
        preview = new CustomOverlayView(activity);
        preview.setBackgroundColor(0xff0a1018);
        shell.addView(preview, new LinearLayout.LayoutParams(-1, dp(150)));

        LinearLayout gridRow = row();
        CheckBox gridBox = check("Grid", true);
        CheckBox snapBox = check("Snap 5 dp", false);
        weighted(gridRow, gridBox); weighted(gridRow, snapBox);
        add(body, gridRow);
        gridBox.setOnCheckedChangeListener((v, value) -> { grid = value; redraw(); });
        snapBox.setOnCheckedChangeListener((v, value) -> { snap = value; redraw(); });

        add(body, text("CANVAS SIZE (dp)", 11, MUTED));
        LinearLayout dimensions = row();
        canvasW = stepper(dimensions, "Width", d -> draft.resize(draft.width + d, draft.height));
        canvasH = stepper(dimensions, "Height", d -> draft.resize(draft.width, draft.height + d));
        add(body, dimensions);

        section(body, "ELEMENT ADJUSTMENTS", true);
        LinearLayout addRow = row();
        Button addElement = subtleAction("+ Add element");
        Button addIcon = subtleAction("+ Add icon");
        weighted(addRow, addElement); weighted(addRow, addIcon);
        add(shell, addRow);
        addElement.setOnClickListener(v -> chooseElement(false, true));
        addIcon.setOnClickListener(v -> chooseElement(true, true));

        LinearLayout selectRow = row();
        elementPicker = action("Select element");
        remove = action("Remove");
        elementPicker.setSingleLine(true);
        elementPicker.setEllipsize(android.text.TextUtils.TruncateAt.END);
        selectRow.addView(elementPicker, new LinearLayout.LayoutParams(0, -2, 2f));
        weighted(selectRow, remove);
        add(body, selectRow);
        elementPicker.setOnClickListener(v -> chooseElement(false, false));
        remove.setOnClickListener(v -> {
            if (!current().enabled) return;
            draft.removeElement(selected);
            selectFirstEnabled();
            syncControls();
        });
        add(body, text("Tap or drag a visible element in the preview. Use arrows for fine positioning.", 11, MUTED));

        elementControls = column();
        add(elementControls, text("POSITION", 11, MUTED));
        LinearLayout nudge = row();
        arrow(nudge, "↑", 0, -1); arrow(nudge, "↓", 0, 1);
        arrow(nudge, "←", -1, 0); arrow(nudge, "→", 1, 0);
        add(elementControls, nudge);
        LinearLayout scaleRow = row();
        scaleRow.addView(text("Element scale", 12, Color.WHITE),
                new LinearLayout.LayoutParams(0, -2, 1f));
        scaleValue = text("100%", 13, activity.getAppAccentColor());
        scaleRow.addView(scaleValue);
        add(elementControls, scaleRow);
        scaleSlider = new android.widget.SeekBar(activity);
        scaleSlider.setMin(CustomOverlayLayout.MIN_SCALE);
        scaleSlider.setMax(CustomOverlayLayout.MAX_SCALE);
        scaleSlider.setProgressTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
        scaleSlider.setThumbTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
        scaleSlider.setContentDescription("Proportional element scale");
        add(elementControls, scaleSlider);
        scaleSlider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) {
                if (!updating && fromUser) {
                    draft.scaleElement(selected, progress);
                    scaleValue.setText(current().scalePercent + "%");
                    redraw();
                }
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {}
        });

        LinearLayout colorRow = row();
        colorRow.addView(text("Custom color", 12, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1f));
        colorSwatch = new View(activity);
        colorRow.addView(colorSwatch, new LinearLayout.LayoutParams(dp(18), dp(18)));
        colorValue = text("", 12, MUTED);
        colorValue.setPadding(dp(8), 0, 0, 0);
        colorRow.addView(colorValue, new LinearLayout.LayoutParams(-2, -2));
        colorRow.setMinimumHeight(dp(36));
        colorRow.setOnClickListener(view -> chooseColor());
        colorRow.setFocusable(true);
        colorRow.setContentDescription("Change element color");
        add(elementControls, colorRow);
        thermalNote = text("Warning colors are automatic: orange for light and red for moderate or higher.", 11, MUTED);
        add(elementControls, thermalNote);

        textControls = column();
        font = row();
        bold = check("Bold", false); italic = check("Italic", false);
        weighted(font, bold); weighted(font, italic);
        add(textControls, font);
        bold.setOnCheckedChangeListener((v, value) -> {
            if (!updating) { current().bold = value; updateLabelBounds(); redraw(); }
        });
        italic.setOnCheckedChangeListener((v, value) -> {
            if (!updating) { current().italic = value; updateLabelBounds(); redraw(); }
        });
        iconLabel = check("Legacy metric icon", false);
        add(textControls, iconLabel);
        iconLabel.setOnCheckedChangeListener((button, value) -> {
            if (!updating) { current().icon = value; updateLabelBounds(); syncControls(); }
        });
        label = input(false, 40);
        label.setHint("Custom label");
        add(textControls, label);
        watch(label, value -> {
            if (!updating && CustomOverlayLayout.isLabel(selected)) {
                current().label = CustomOverlayLayout.clean(value, 40);
                updateLabelBounds();
                elementPicker.setText(draft.elementName(selected));
                redraw();
            }
        });
        add(elementControls, textControls);
        add(body, elementControls);
        add(body, text("Frame-time text and graph use the same live metric. Enable either or both. Labels have their own positions.", 11, MUTED));

        selectFirstEnabled();
        syncControls();

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.addView(body);
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        // Keep the preview visible while editing fields.
        AlertDialog dialog = activity.darkDialogBuilder().setTitle("Overlay Builder")
                .setView(shell).setNegativeButton("Cancel", null)
                .setNeutralButton("Reset", null).setPositiveButton("Save", null).create();
        editorOpen = true;
        dialog.setOnDismissListener(d -> editorOpen = false);
        new DialogStyleManager(activity).show(dialog, false);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(-1, -1);
            dialog.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                            | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                        .setTitle("Reset this layout?")
                        .setMessage("Restore the default arrangement. Changes are not saved until you press Save.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Reset", (d, w) -> {
                            String oldName = name.getText().toString();
                            draft = new CustomOverlayLayout(style - CustomOverlayLayout.FIRST_STYLE);
                            draft.name = oldName;
                            selectFirstEnabled();
                            syncControls();
                        }), true));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            body.requestFocus();
            draft.name = name.getText().toString();
            if (!draft.hasVisibleElement()) {
                Toast.makeText(activity, "Enable at least one element", Toast.LENGTH_SHORT).show();
                return;
            }
            CustomOverlayStore.save(activity.getPrefs(), style, draft);
            if (saved != null) saved.run();
            dialog.dismiss();
        });
    }

    private CustomOverlayLayout.Element current() { return draft.elements[selected]; }

    private void selectFirstEnabled() {
        if (current().enabled) return;
        for (int i = 0; i < draft.elements.length; i++) {
            if (draft.elements[i].enabled) { selected = i; return; }
        }
    }

    private void chooseElement(boolean iconsOnly, boolean adding) {
        java.util.ArrayList<Integer> ids = new java.util.ArrayList<>();
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (int i = 0; i < draft.elements.length; i++) {
            if (adding && (CustomOverlayLayout.isImportedIcon(i) || CustomOverlayLayout.isLabel(i)
                    || CustomOverlayLayout.isIcon(i) != iconsOnly || draft.elements[i].enabled)) continue;
            if (!adding && !draft.elements[i].enabled) continue;
            ids.add(i); names.add(draft.elementName(i));
        }
        if (adding && !iconsOnly && draft.freeLabelSlot() >= 0) {
            ids.add(-2); names.add("Custom label");
        }
        if (adding && iconsOnly) {
            ids.add(-1); names.add("Import image…");
        }
        if (ids.isEmpty()) {
            Toast.makeText(activity, adding ? "All available elements are already added" : "Add an element first",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle(adding ? (iconsOnly ? "Add icon" : "Add element") : "Select element")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    int id = ids.get(which);
                    if (id == -1) { importImage(); return; }
                    if (id == -2) {
                        int labelId = draft.addCustomLabel();
                        if (labelId < 0) return;
                        selected = labelId;
                        updateLabelBounds();
                        syncControls();
                        label.requestFocus();
                        label.selectAll();
                        label.post(() -> {
                            if (editorOpen && label.hasFocus()) {
                                android.view.inputmethod.InputMethodManager keyboard =
                                        activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
                                if (keyboard != null) keyboard.showSoftInput(label,
                                        android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                            }
                        });
                        return;
                    }
                    selected = id;
                    if (adding) draft.addElement(selected);
                    syncControls();
                }).setNegativeButton("Cancel", null), false);
    }

    private void importImage() {
        if (draft.freeImportSlot() < 0) {
            Toast.makeText(activity, "Up to five imported icons per layout", Toast.LENGTH_SHORT).show();
            return;
        }
        CustomOverlayLayout target = draft;
        activity.pickOverlayIcon(data -> {
            if (!editorOpen || draft != target) return;
            int id = target.importIcon(data);
            if (id < 0) return;
            selected = id;
            syncControls();
        });
    }

    private int elementColor() {
        return current().color(activity.getPrefs().getInt("overlay_accent_color", 0xff45a8f5),
                activity.getPrefs().getInt("overlay_text_color", Color.WHITE));
    }

    private void refreshColor() {
        boolean original = CustomOverlayLayout.isImportedIcon(selected) && current().customColor == null;
        GradientDrawable swatch = new GradientDrawable();
        swatch.setColor(original ? 0xff374658 : elementColor());
        swatch.setCornerRadius(dp(4));
        swatch.setStroke(dp(1), 0xff637083);
        colorSwatch.setBackground(swatch);
        colorValue.setText(original ? "Original  ›" : String.format(java.util.Locale.US,
                "#%06X  ›", elementColor() & 0xffffff));
    }

    private void chooseColor() {
        if (!current().enabled) return;
        CustomOverlayLayout.Element target = current();
        boolean imported = CustomOverlayLayout.isImportedIcon(selected);
        String[] options = imported ? new String[]{"Custom color", "Original image colors"}
                : new String[]{"Custom color", "Overlay text color", "Overlay accent color"};
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Element color").setItems(options, (d, which) -> {
                    if (which == 0) {
                        activity.showCustomColorPicker("Element color", elementColor(), color -> {
                            target.customColor = color;
                            syncControls();
                        });
                    } else {
                        target.customColor = null;
                        target.accent = !imported && which == 2;
                        syncControls();
                    }
                }).setNegativeButton("Cancel", null), false);
    }

    private void updateLabelBounds() {
        if (!CustomOverlayLayout.isLabel(selected) || current().icon) return;
        CustomOverlayLayout.Element item = current();
        labelMeasure.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT,
                (item.bold ? android.graphics.Typeface.BOLD : 0)
                        | (item.italic ? android.graphics.Typeface.ITALIC : 0)));
        labelMeasure.setTextSize(item.size);
        item.width = Math.max(1, (int) Math.ceil(labelMeasure.measureText(item.label)) + 1);
        item.height = Math.max(1, (int) Math.ceil(labelMeasure.descent() - labelMeasure.ascent()));
        draft.constrain(item);
        refreshScaleControl();
    }

    private void refreshScaleControl() {
        boolean wasUpdating = updating;
        updating = true;
        scaleSlider.setMax(draft.maxScale(current()));
        scaleSlider.setProgress(current().scalePercent);
        scaleValue.setText(current().scalePercent + "%");
        updating = wasUpdating;
    }

    private void syncControls() {
        updating = true;
        canvasW.setText(String.valueOf(draft.width)); canvasH.setText(String.valueOf(draft.height));
        CustomOverlayLayout.Element e = current();
        boolean visible = e.enabled;
        elementPicker.setText(visible ? draft.elementName(selected) : "No elements");
        elementPicker.setEnabled(visible);
        remove.setEnabled(visible);
        elementControls.setVisibility(visible ? View.VISIBLE : View.GONE);
        refreshScaleControl();
        bold.setChecked(e.bold); italic.setChecked(e.italic);
        refreshColor();
        if (!e.label.contentEquals(label.getText())) label.setText(e.label);
        iconLabel.setChecked(e.icon);
        boolean isLabel = CustomOverlayLayout.isLabel(selected);
        boolean isIcon = draft.usesIcon(selected);
        iconLabel.setVisibility(isLabel && e.icon ? View.VISIBLE : View.GONE);
        label.setVisibility(isLabel && !isIcon ? View.VISIBLE : View.GONE);
        font.setVisibility(isIcon ? View.GONE : View.VISIBLE);
        thermalNote.setVisibility(selected == CustomOverlayLayout.THERMAL_ICON ? View.VISIBLE : View.GONE);
        textControls.setVisibility(selected == CustomOverlayLayout.GRAPH
                || CustomOverlayLayout.isImportedIcon(selected)
                || selected == CustomOverlayLayout.THERMAL_ICON ? View.GONE : View.VISIBLE);
        updating = false;
        redraw();
    }

    private void redraw() {
        if (preview == null) return;
        preview.configure(draft, activity.getPrefs().getInt("overlay_accent_color", 0xff45a8f5),
                activity.getPrefs().getInt("overlay_text_color", Color.WHITE),
                activity.getPrefs().getInt("overlay_background_color", 0xff141920));
        preview.edit(grid, snap, current().enabled ? selected : -1, i -> {
            if (i != selected) {
                selected = i;
                syncControls();
            }
        });
    }

    private void arrow(LinearLayout row, String caption, int dx, int dy) {
        android.widget.ImageButton b = arrowButton(dx < 0 ? 270f : dx > 0 ? 90f : dy > 0 ? 180f : 0f);
        b.setContentDescription(dx < 0 ? "Move left" : dx > 0 ? "Move right" : dy < 0 ? "Move up" : "Move down");
        row.addView(b, new LinearLayout.LayoutParams(0, dp(36), 1f));
        IntConsumer move = step -> {
            current().x += dx * step; current().y += dy * step;
            draft.constrain(current()); syncControls();
        };
        b.setOnClickListener(v -> move.accept(1));
        b.setOnLongClickListener(v -> { move.accept(5); return true; });
    }

    private TextView stepper(LinearLayout parent, String title, IntConsumer change) {
        LinearLayout col = column();
        LinearLayout controls = row();
        TextView fieldLabel = text(title, 11, MUTED);
        fieldLabel.setPadding(dp(6), 0, 0, 0);
        controls.addView(fieldLabel, new LinearLayout.LayoutParams(-2, -2));
        android.widget.ImageButton down = arrowButton(180f), up = arrowButton(0f);
        down.setContentDescription("Decrease " + title);
        up.setContentDescription("Increase " + title);
        TextView value = text("", 13, Color.WHITE);
        value.setGravity(Gravity.CENTER);
        controls.addView(value, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout arrows = column();
        arrows.addView(up, new LinearLayout.LayoutParams(dp(28), dp(17)));
        arrows.addView(down, new LinearLayout.LayoutParams(dp(28), dp(17)));
        controls.addView(arrows, new LinearLayout.LayoutParams(-2, -2));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff19212d);
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), 0xff374658);
        controls.setBackground(bg);
        col.addView(controls, new LinearLayout.LayoutParams(-1, dp(36)));
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            parent.addView(col, lp);
        }
        else add(parent, col);
        IntConsumer apply = delta -> {
            change.accept(delta);
            draft.constrain(current());
            syncControls();
        };
        bindRepeatingArrow(down, () -> apply.accept(-1));
        bindRepeatingArrow(up, () -> apply.accept(1));
        return value;
    }

    /** A normal click is one step; a hold repeats until the touch ends or the view detaches. */
    private void bindRepeatingArrow(View button, Runnable step) {
        button.setOnClickListener(v -> step.run());
        Runnable repeat = new Runnable() {
            @Override public void run() {
                if (!button.isAttachedToWindow() || !button.isPressed() || !button.isEnabled()
                        || !button.hasWindowFocus() || !button.isShown()) return;
                step.run();
                button.postDelayed(this, 65L);
            }
        };
        button.setOnLongClickListener(v -> {
            button.removeCallbacks(repeat);
            repeat.run();
            return true;
        });
        button.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_UP
                    || action == android.view.MotionEvent.ACTION_CANCEL
                    || action == android.view.MotionEvent.ACTION_DOWN) button.removeCallbacks(repeat);
            return false; // Preserve normal clicks, ripple and accessibility.
        });
        button.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                button.removeCallbacks(repeat);
            }
        });
    }

    private android.widget.ImageButton arrowButton(float rotation) {
        android.widget.ImageButton b = new android.widget.ImageButton(activity);
        android.graphics.drawable.Drawable arrow = activity.getDrawable(R.drawable.ic_builder_triangle);
        if (arrow != null) {
            android.graphics.drawable.RotateDrawable rotated = new android.graphics.drawable.RotateDrawable();
            rotated.setDrawable(arrow.mutate());
            rotated.setFromDegrees(rotation);
            rotated.setToDegrees(rotation);
            rotated.setLevel(10000);
            b.setImageDrawable(rotated);
        }
        b.setImageTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
        b.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        b.setPadding(0, 0, 0, 0);
        b.setMinimumWidth(0);
        b.setMinimumHeight(0);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(6));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2245a8f5), null, mask));
        return b;
    }

    private void section(LinearLayout parent, String title, boolean divider) {
        if (divider) {
            View line = new View(activity);
            line.setBackgroundColor(activity.getAppAccentColor());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
            lp.topMargin = dp(8);
            lp.bottomMargin = dp(8);
            parent.addView(line, lp);
        }
        TextView heading = text(title, 12, activity.getAppAccentColor());
        heading.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        add(parent, heading);
    }

    private void watch(EditText e, java.util.function.Consumer<String> callback) {
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                callback.accept(s.toString());
            }
            @Override public void afterTextChanged(Editable e) {}
        });
    }

    private Button subtleAction(String caption) {
        Button button = action(caption);
        button.setTextColor(MUTED);
        button.setTextSize(12);
        button.setMinHeight(dp(32));
        button.setMinimumHeight(dp(32));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(6), 0, dp(6), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff141b25);
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), 0xff374658);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), bg, null));
        return button;
    }

    private Button action(String caption) {
        Button b = new Button(activity);
        b.setText(caption); b.setAllCaps(false);
        b.setTextColor(activity.getAppAccentColor());
        b.setMinHeight(dp(40)); b.setMinimumHeight(dp(40));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xff202b3a); shape.setCornerRadius(dp(8));
        shape.setStroke(dp(1), activity.getAppAccentColor());
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), shape, null));
        return b;
    }

    private EditText input(boolean number, int max) {
        EditText e = new EditText(activity);
        e.setSingleLine(true);
        e.setTextSize(13); e.setTextColor(Color.WHITE); e.setHintTextColor(MUTED);
        e.setInputType(number ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        return e;
    }

    private CheckBox check(String caption, boolean value) {
        CheckBox b = new CheckBox(activity);
        b.setText(caption); b.setTextColor(Color.WHITE); b.setTextSize(12);
        b.setButtonTintList(ColorStateList.valueOf(activity.getAppAccentColor())); b.setChecked(value);
        return b;
    }

    private TextView text(String s, int size, int color) { return activity.text(s, size, false, color); }
    private int dp(int n) { return activity.dp(n); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(activity); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l = new LinearLayout(activity); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private void add(LinearLayout parent, View view) { activity.add(parent, view, 0, 4); }
    private void weighted(LinearLayout parent, View child) { parent.addView(child, new LinearLayout.LayoutParams(0, -2, 1f)); }
}

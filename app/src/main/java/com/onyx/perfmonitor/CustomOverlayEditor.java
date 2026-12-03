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
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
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
    private TextView canvasW, canvasH, width, height, size, iconSize;
    private Button elementPicker, remove;
    private Spinner align;
    private CheckBox bold, italic, accent, iconLabel;
    private LinearLayout elementControls, textControls, font, textSizeRow, iconSizeRow;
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

        add(body, text("ELEMENTS", 11, MUTED));
        LinearLayout addRow = row();
        Button addElement = action("+ Add Element");
        Button addIcon = action("+ Add Icon");
        weighted(addRow, addElement); weighted(addRow, addIcon);
        add(shell, addRow);
        addElement.setOnClickListener(v -> chooseElement(false, true));
        addIcon.setOnClickListener(v -> chooseElement(true, true));

        LinearLayout selectRow = row();
        elementPicker = action("Select element");
        remove = action("Remove");
        selectRow.addView(elementPicker, new LinearLayout.LayoutParams(0, -2, 2f));
        weighted(selectRow, remove);
        add(body, selectRow);
        elementPicker.setOnClickListener(v -> chooseElement(false, false));
        remove.setOnClickListener(v -> {
            if (!current().enabled) return;
            current().enabled = false;
            selectFirstEnabled();
            syncControls();
        });
        add(body, text("Tap or drag a visible element in the preview. Use arrows for fine positioning.", 11, MUTED));

        elementControls = column();
        add(elementControls, text("POSITION", 11, MUTED));
        LinearLayout nudge = row();
        arrow(nudge, "←", -1, 0); arrow(nudge, "↑", 0, -1);
        arrow(nudge, "↓", 0, 1); arrow(nudge, "→", 1, 0);
        add(elementControls, nudge);
        add(elementControls, text("ELEMENT SIZE (dp)", 11, MUTED));
        LinearLayout bounds = row();
        width = stepper(bounds, "Width", d -> current().width += d);
        height = stepper(bounds, "Height", d -> current().height += d);
        add(elementControls, bounds);

        accent = check("Use overlay accent color", false);
        add(elementControls, accent);
        accent.setOnCheckedChangeListener((v, value) -> {
            if (!updating) { current().accent = value; redraw(); }
        });

        textControls = column();
        textSizeRow = column();
        size = stepper(textSizeRow, "Text size (dp)", d -> current().size += d);
        add(textControls, textSizeRow);
        iconSizeRow = column();
        iconSize = stepper(iconSizeRow, "Icon size (dp)", d -> draft.resizeIcon(selected, d));
        add(textControls, iconSizeRow);
        font = row();
        bold = check("Bold", false); italic = check("Italic", false);
        weighted(font, bold); weighted(font, italic);
        add(textControls, font);
        bold.setOnCheckedChangeListener((v, value) -> {
            if (!updating) { current().bold = value; redraw(); }
        });
        italic.setOnCheckedChangeListener((v, value) -> {
            if (!updating) { current().italic = value; redraw(); }
        });
        add(textControls, text("Text alignment", 12, MUTED));
        align = spinner(new String[]{"Left", "Center", "Right"});
        add(textControls, align);
        align.setOnItemSelectedListener(selection(i -> {
            if (!updating && current().align != i) { current().align = i; redraw(); }
        }));
        iconLabel = check("Show metric icon instead of text", false);
        add(textControls, iconLabel);
        iconLabel.setOnCheckedChangeListener((button, value) -> {
            if (!updating) { current().icon = value; syncControls(); }
        });
        label = input(false, 40);
        label.setHint("Custom label");
        add(textControls, label);
        watch(label, value -> {
            if (!updating && CustomOverlayLayout.isLabel(selected)) {
                current().label = CustomOverlayLayout.clean(value, 40);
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

    private AdapterView.OnItemSelectedListener selection(IntConsumer callback) {
        return new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                callback.accept(position);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        };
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
            if (adding && (CustomOverlayLayout.isIcon(i) != iconsOnly || draft.elements[i].enabled)) continue;
            if (!adding && !draft.elements[i].enabled) continue;
            ids.add(i); names.add(CustomOverlayLayout.NAMES[i]);
        }
        if (ids.isEmpty()) {
            Toast.makeText(activity, adding ? "All available elements are already added" : "Add an element first",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle(adding ? (iconsOnly ? "Add icon" : "Add element") : "Select element")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    selected = ids.get(which);
                    if (adding) draft.addElement(selected);
                    syncControls();
                }).setNegativeButton("Cancel", null), false);
    }

    private void syncControls() {
        updating = true;
        canvasW.setText(String.valueOf(draft.width)); canvasH.setText(String.valueOf(draft.height));
        CustomOverlayLayout.Element e = current();
        boolean visible = e.enabled;
        elementPicker.setText(visible ? CustomOverlayLayout.NAMES[selected] : "No elements");
        elementPicker.setEnabled(visible);
        remove.setEnabled(visible);
        elementControls.setVisibility(visible ? View.VISIBLE : View.GONE);
        width.setText(String.valueOf(e.width)); height.setText(String.valueOf(e.height));
        size.setText(String.valueOf(e.size));
        iconSize.setText(String.valueOf(Math.min(e.size, Math.min(e.width, e.height))));
        bold.setChecked(e.bold); italic.setChecked(e.italic); accent.setChecked(e.accent);
        if (align.getSelectedItemPosition() != e.align) align.setSelection(e.align);
        if (!e.label.contentEquals(label.getText())) label.setText(e.label);
        iconLabel.setChecked(e.icon);
        boolean isLabel = CustomOverlayLayout.isLabel(selected);
        boolean isIcon = draft.usesIcon(selected);
        iconLabel.setVisibility(isLabel ? View.VISIBLE : View.GONE);
        label.setVisibility(isLabel && !isIcon ? View.VISIBLE : View.GONE);
        textSizeRow.setVisibility(isIcon ? View.GONE : View.VISIBLE);
        font.setVisibility(isIcon ? View.GONE : View.VISIBLE);
        iconSizeRow.setVisibility(isIcon ? View.VISIBLE : View.GONE);
        textControls.setVisibility(selected == CustomOverlayLayout.GRAPH ? View.GONE : View.VISIBLE);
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
        Button b = action(caption);
        b.setContentDescription(dx < 0 ? "Move left" : dx > 0 ? "Move right" : dy < 0 ? "Move up" : "Move down");
        weighted(row, b);
        IntConsumer move = step -> {
            current().x += dx * step; current().y += dy * step;
            draft.constrain(current()); syncControls();
        };
        b.setOnClickListener(v -> move.accept(1));
        b.setOnLongClickListener(v -> { move.accept(5); return true; });
    }

    private TextView stepper(LinearLayout parent, String title, IntConsumer change) {
        LinearLayout col = column();
        add(col, text(title, 11, MUTED));
        LinearLayout controls = row();
        Button down = action("↓"), up = action("↑");
        down.setContentDescription("Decrease " + title);
        up.setContentDescription("Increase " + title);
        TextView value = text("", 13, Color.WHITE);
        value.setGravity(Gravity.CENTER);
        controls.addView(down, new LinearLayout.LayoutParams(dp(44), dp(44)));
        controls.addView(value, new LinearLayout.LayoutParams(0, -2, 1f));
        controls.addView(up, new LinearLayout.LayoutParams(dp(44), dp(44)));
        add(col, controls);
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) weighted(parent, col);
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
    private void bindRepeatingArrow(Button button, Runnable step) {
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

    private void watch(EditText e, java.util.function.Consumer<String> callback) {
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                callback.accept(s.toString());
            }
            @Override public void afterTextChanged(Editable e) {}
        });
    }

    private Spinner spinner(String[] items) {
        Spinner spinner = new Spinner(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(activity, android.R.layout.simple_spinner_item, items) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView t = (TextView) super.getView(position, convertView, parent);
                t.setTextColor(Color.WHITE);
                t.setPadding(dp(8), dp(6), dp(8), dp(6));
                return t;
            }
            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView t = (TextView) super.getDropDownView(position, convertView, parent);
                t.setTextColor(Color.WHITE); t.setBackgroundColor(0xff19212d);
                return t;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        return spinner;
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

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
    private EditText name, canvasW, canvasH, x, y, width, height, size, label;
    private Spinner elementPicker, align;
    private CheckBox enabled, bold, italic, accent, iconLabel;
    private EditText pendingNumber;
    private IntConsumer pendingChange;
    private LinearLayout textControls;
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
        canvasW = field(dimensions, "Width", v -> { draft.resize(v, draft.height); redraw(); });
        canvasH = field(dimensions, "Height", v -> { draft.resize(draft.width, v); redraw(); });
        add(body, dimensions);

        add(body, text("ELEMENT", 11, MUTED));
        elementPicker = spinner(CustomOverlayLayout.NAMES);
        add(body, elementPicker);
        enabled = check("Show element", true);
        add(body, enabled);
        enabled.setOnCheckedChangeListener((v, value) -> {
            if (!updating) { current().enabled = value; redraw(); }
        });
        add(body, text("Tap or drag an element in the preview, or select it above.", 11, MUTED));

        LinearLayout pos = row();
        x = field(pos, "X (dp)", v -> { current().x = v; updateElement(); });
        y = field(pos, "Y (dp)", v -> { current().y = v; updateElement(); });
        add(body, pos);
        LinearLayout nudge = row();
        arrow(nudge, "←", -1, 0); arrow(nudge, "↑", 0, -1);
        arrow(nudge, "↓", 0, 1); arrow(nudge, "→", 1, 0);
        add(body, nudge);
        LinearLayout bounds = row();
        width = field(bounds, "Width (dp)", v -> { current().width = v; updateElement(); });
        height = field(bounds, "Height (dp)", v -> { current().height = v; updateElement(); });
        add(body, bounds);

        accent = check("Use overlay accent color", false);
        add(body, accent);
        accent.setOnCheckedChangeListener((v, value) -> {
            if (!updating) { current().accent = value; redraw(); }
        });

        textControls = column();
        size = field(textControls, "Text size (dp)", v -> { current().size = v; updateElement(); });
        LinearLayout font = row();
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
            if (!updating) { current().icon = value; redraw(); }
        });
        label = input(false, 40);
        label.setHint("Custom label");
        add(textControls, label);
        watch(label, value -> {
            if (!updating && selected >= CustomOverlayLayout.LABEL_START) {
                current().label = CustomOverlayLayout.clean(value, 40);
                redraw();
            }
        });
        add(body, textControls);
        add(body, text("Frame-time text and graph use the same live metric. Enable either or both. Labels have their own positions.", 11, MUTED));

        elementPicker.setOnItemSelectedListener(selection(i -> {
            if (i != selected) { commitNumber(); selected = i; syncControls(); }
        }));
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
                            commitNumber();
                            String oldName = name.getText().toString();
                            draft = new CustomOverlayLayout(style - CustomOverlayLayout.FIRST_STYLE);
                            draft.name = oldName;
                            syncControls();
                        }), true));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            commitNumber();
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

    private void updateElement() {
        draft.constrain(current());
        redraw();
    }

    private void syncControls() {
        updating = true;
        if (name.getText().length() == 0) name.setText(draft.name);
        canvasW.setText(String.valueOf(draft.width)); canvasH.setText(String.valueOf(draft.height));
        CustomOverlayLayout.Element e = current();
        x.setText(String.valueOf(e.x)); y.setText(String.valueOf(e.y));
        width.setText(String.valueOf(e.width)); height.setText(String.valueOf(e.height));
        size.setText(String.valueOf(e.size)); enabled.setChecked(e.enabled);
        bold.setChecked(e.bold); italic.setChecked(e.italic); accent.setChecked(e.accent);
        align.setSelection(e.align); label.setText(e.label);
        iconLabel.setChecked(e.icon);
        boolean isLabel = selected >= CustomOverlayLayout.LABEL_START;
        iconLabel.setVisibility(isLabel ? View.VISIBLE : View.GONE);
        label.setVisibility(isLabel ? View.VISIBLE : View.GONE);
        textControls.setVisibility(selected == CustomOverlayLayout.GRAPH ? View.GONE : View.VISIBLE);
        updating = false;
        redraw();
    }

    private void redraw() {
        if (preview == null) return;
        preview.configure(draft, activity.getPrefs().getInt("overlay_accent_color", 0xff45a8f5),
                activity.getPrefs().getInt("overlay_text_color", Color.WHITE),
                activity.getPrefs().getInt("overlay_background_color", 0xff141920));
        preview.edit(grid, snap, selected, i -> {
            if (i != selected) {
                commitNumber();
                selected = i;
                elementPicker.setSelection(i);
                syncControls();
            } else {
                updating = true;
                x.setText(String.valueOf(current().x)); y.setText(String.valueOf(current().y));
                updating = false;
            }
        });
    }

    private void arrow(LinearLayout row, String caption, int dx, int dy) {
        Button b = action(caption);
        b.setContentDescription(dx < 0 ? "Move left" : dx > 0 ? "Move right" : dy < 0 ? "Move up" : "Move down");
        weighted(row, b);
        b.setOnClickListener(v -> {
            commitNumber();
            current().x += dx; current().y += dy;
            draft.constrain(current()); syncControls();
        });
        b.setOnLongClickListener(v -> {
            commitNumber();
            current().x += dx * 5; current().y += dy * 5;
            draft.constrain(current()); syncControls();
            return true;
        });
    }

    private EditText field(LinearLayout parent, String title, IntConsumer change) {
        LinearLayout col = column();
        add(col, text(title, 11, MUTED));
        EditText e = input(true, 4);
        add(col, e);
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) weighted(parent, col);
        else add(parent, col);
        // Commit completed numbers only. Resizing on the first typed digit can
        // destructively clamp the entire layout before the final number is entered.
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        e.setOnFocusChangeListener((v, focused) -> {
            if (updating) return;
            if (focused) {
                pendingNumber = e;
                pendingChange = change;
            } else if (pendingNumber == e) {
                commitNumber();
                syncControls();
            }
        });
        e.setOnEditorActionListener((v, action, event) -> {
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                commitNumber();
                e.clearFocus();
                syncControls();
                return true;
            }
            return false;
        });
        return e;
    }

    private void commitNumber() {
        EditText field = pendingNumber;
        IntConsumer change = pendingChange;
        pendingNumber = null;
        pendingChange = null;
        if (field == null || change == null) return;
        try { change.accept(Integer.parseInt(field.getText().toString())); }
        catch (NumberFormatException ignored) {}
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

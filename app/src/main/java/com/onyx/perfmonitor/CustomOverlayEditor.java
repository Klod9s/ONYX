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
    private CustomOverlayLayout draft, initialDraft;
    private boolean creating;
    private LinearLayout backgroundControls, positionControls, backgroundImageControls, elementColorRow;
    private Button backgroundType, backgroundReplace, backgroundFit, backgroundMove;
    private LinearLayout frameControls, recordingControls;
    private Button recordingIcon, recordingColorButton, idleColorButton;
    private CheckBox hideIdle, previewRecordingToggle, colorizeRecording, colorizeIdle;
    private HueControl frameHue, backgroundHue, recordingHue, idleHue;
    private boolean previewRecording, previewCharging;
    private TextView activeStatusHeading, idleStatusHeading;
    private android.widget.SeekBar recordingOpacity;
    private TextView recordingOpacityValue;
    private Button canvasFrameAction, frameMove;
    private TextView frameResizeHint;
    private boolean moveFrame;
    private CheckBox defaultOutline, statusOutline;
    private android.widget.SeekBar frameOpacity;
    private TextView frameOpacityValue;
    private TextView cropHint;
    private boolean moveBackground, eraseBackground;
    private int eraseShape = BackgroundEraseMask.SQUARE;
    private Button eraseButton;
    private CheckBox fitBackgroundToFrame;
    private LinearLayout backgroundDimensions;
    private TextView frameFitHint;
    private LinearLayout eraseTools;
    private Button eraseShapeButton;
    private TextView eraseHint;
    private LinearLayout polygonTools;
    private android.widget.SeekBar backgroundOpacity, backgroundRadius;
    private TextView backgroundOpacityValue, backgroundRadiusValue;
    private CustomOverlayHistory history;
    private Button undoButton, redoButton, zoomOut, zoomIn, fitButton, panButton;
    private float previewZoom = 1f;
    private boolean panMode;
    private final Object dragGroup = new Object();
    private CustomOverlayView preview;
    private android.graphics.Typeface previewFont = android.graphics.Typeface.DEFAULT;
    private int selected;
    private final boolean[] syncElements = new boolean[CustomOverlayLayout.COUNT];
    private Runnable cancelScreenSelection;
    private Button syncSelection, solidResize;
    private CustomOverlayLayout.GroupScale groupScale;
    private boolean resizeSolid;
    private boolean updating;
    private boolean grid = true, snap;
    private boolean showInteractionGuide = true;
    private TextView name;
    private EditText label, prefix;
    private LinearLayout elementTab, canvasTab, addElementActions;
    private LinearLayout backgroundGeometry, backgroundTypeRow;
    private TextView appearanceHeading;
    private TextView elementSegment, canvasSegment;
    private ScrollView controlsScroll;
    private LinearLayout editorControls;
    private android.widget.FrameLayout inspector;
    private BuilderWorkspace workspace;
    private android.widget.SeekBar widthSlider, heightSlider, lineLength, lineThickness;
    private LinearLayout lineControls, graphSizeControls;
    private android.widget.SeekBar graphWidthSlider, graphHeightSlider;
    private TextView graphWidthValue, graphHeightValue;
    private TextView canvasW, canvasH, scaleValue;
    private TextView touchXValue, touchYValue, backgroundWValue, backgroundHValue;
    private android.widget.SeekBar touchXSlider, touchYSlider, backgroundWSlider, backgroundHSlider;
    private android.widget.SeekBar scaleSlider;
    private Button elementPicker, remove;
    private CheckBox bold, italic, iconLabel;
    private TextView thermalNote;
    private final android.graphics.Paint labelMeasure = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private View colorSwatch;
    private LinearLayout elementOpacityControls;
    private android.widget.SeekBar elementOpacity;
    private TextView elementOpacityValue;
    private TextView colorValue;
    private boolean editorOpen, saving;
    private LinearLayout elementControls, textControls, font;
    private final int MUTED;

    static void choose(MainActivity activity, Runnable saved) {
        new CustomOverlayChooser(activity, saved).show();
    }

    static void open(MainActivity activity, int style, CustomOverlayLayout source, Runnable saved) {
        CustomOverlayEditor editor = new CustomOverlayEditor(activity, style, saved);
        if (source != null) editor.draft = source.copy();
        editor.creating = !CustomOverlayStore.isSaved(activity.getPrefs(), style) || source != null;
        editor.draft.enableIndependentInteraction();
        editor.initialDraft = editor.draft.copy();
        editor.show();
    }

    private CustomOverlayEditor(MainActivity activity, int style, Runnable saved) {
        this.activity = activity;
        this.style = style;
        this.saved = saved;
        MUTED = activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : 0xff919eaf;
        draft = CustomOverlayStore.load(activity.getPrefs(), style).copy();
    }

    private void show() {
        // Keep the same preview, focus, undo history and draft across rotations.
        workspace = new BuilderWorkspace(activity);
        LinearLayout canvas = workspace.canvas;
        inspector = workspace.inspector;
        editorControls = column();
        inspector.addView(editorControls, new android.widget.FrameLayout.LayoutParams(-1, -1));
        LinearLayout shell = workspace;
        int editorBackground = activity.isMinimalUi() ? activity.pageColor()
                : activity.isMaterialUi() ? AppUiStyle.BACKGROUND : 0xff10151e;
        shell.setBackgroundColor(editorBackground);
        shell.setPadding(dp(16), dp(8), dp(16), dp(8));
        shell.setFocusableInTouchMode(true);
        // Use a non-floating window so the background reaches the display edges.
        android.app.Dialog dialog = new android.app.Dialog(activity, R.style.Theme_MyApplication);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(shell);
        LinearLayout header = row();
        Button close = subtleAction("×");
        close.setContentDescription("Close editor");
        header.addView(close, new LinearLayout.LayoutParams(dp(40), dp(44)));
        close.setOnClickListener(view -> requestClose(dialog));
        dialog.setCancelable(false);
        dialog.setOnKeyListener((d, key, event) -> {
            if (key != android.view.KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                if (cancelScreenSelection != null) cancelScreenSelection.run();
                else requestClose(dialog);
            }
            return true;
        });
        LinearLayout heading = column();
        heading.setPadding(dp(8), 0, dp(4), 0);
        TextView title = activity.text("Overlay Builder", activity.isMaterialUi() ? 22 : 19, true, Color.WHITE);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.addView(title);
        name = text(draft.name + "  ✎", 12, MUTED);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setContentDescription("Rename layout");
        heading.addView(name);
        name.setOnClickListener(view -> rename());
        name.setFocusable(true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
        Button reset = subtleAction("⟳");
        reset.setContentDescription("Reset layout");
        header.addView(reset, new LinearLayout.LayoutParams(dp(40), dp(40)));
        Button save = subtleAction("Save");
        save.setTextColor(activity.isMinimalUi() ? AppUiStyle.minimalBg(activity) : 0xff10151e);
        save.setBackground(activity.isMinimalUi() ? AppUiStyle.solid(activity.getAppAccentColor(), dp(6)) : ripple(activity.getAppAccentColor(), 0, 24));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(dp(66), dp(40));
        saveLp.leftMargin = dp(6);
        header.addView(save, saveLp);
        add(canvas, header);

        preview = new CustomOverlayView(activity);
        preview.setRamGb(activity.getPrefs().getBoolean(OverlayProfileStore.RAM_GB, false));
        preview.setSharpGraph(activity.getPrefs().getBoolean(OverlayProfileStore.SHARP, false));
        preview.setGraphGuide(activity.getPrefs().getBoolean(OverlayPolling.GUIDE, false));
        previewFont = OverlayFonts.resolve(activity,
                activity.getPrefs().getString(OverlayProfileStore.FONT, OverlayFonts.DEFAULT));
        preview.setOverlayFont(previewFont);
        preview.setBackground(activity.isMinimalUi() ? AppUiStyle.solid(0xff222222, dp(6)) : surface(0xff0a1018, 0xff374658, 12));
        preview.setClipToOutline(true);
        canvas.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1f));
        LinearLayout tools = row();
        tools.setPadding(dp(4), dp(2), dp(4), dp(2));
        tools.setBackground(activity.isMaterialUi()
                ? surface(AppUiStyle.CONTAINER, 0, 20) : surface(0xff141b25, 0xff374658, 10));
        undoButton = toolButton("↶", "Undo layout edit");
        redoButton = toolButton("↷", "Redo layout edit");
        undoButton.setOnClickListener(view -> restore(history.undo()));
        redoButton.setOnClickListener(view -> restore(history.redo()));
        tools.addView(undoButton, new LinearLayout.LayoutParams(dp(36), dp(32)));
        tools.addView(redoButton, new LinearLayout.LayoutParams(dp(36), dp(32)));
        tools.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
        zoomOut = toolButton("−", "Zoom out preview");
        zoomIn = toolButton("+", "Zoom in preview");
        fitButton = toolButton("Fit", "Reset preview zoom");
        panButton = toolButton("Pan", "Pan preview instead of moving elements");
        if (activity.isMinimalUi()) {
            // Minimal's accent and foreground are identical, so text color alone
            // cannot indicate Pan. Reuse the selected surface from the editor tabs.
            android.graphics.drawable.StateListDrawable panBackground =
                    new android.graphics.drawable.StateListDrawable();
            panBackground.addState(new int[]{android.R.attr.state_selected},
                    AppUiStyle.minimalChoice(activity, activity.getAppAccentColor(), true, dp(6), dp(1)));
            panBackground.addState(new int[]{},
                    AppUiStyle.minimalChoice(activity, activity.getAppAccentColor(), false, dp(6), dp(1)));
            panButton.setBackground(panBackground);
            panButton.setPadding(0, 0, 0, 0);
        }
        zoomOut.setOnClickListener(view -> setZoom(previewZoom - .25f));
        zoomIn.setOnClickListener(view -> setZoom(previewZoom + .25f));
        fitButton.setOnClickListener(view -> {
            preview.resetPreviewZoom();
            setZoom(1f);
        });
        panButton.setOnClickListener(view -> {
            panMode = !panMode;
            preview.setPanMode(panMode);
            refreshTools();
        });
        tools.addView(zoomOut, new LinearLayout.LayoutParams(dp(32), dp(32)));
        tools.addView(fitButton, new LinearLayout.LayoutParams(dp(52), dp(32)));
        tools.addView(zoomIn, new LinearLayout.LayoutParams(dp(32), dp(32)));
        tools.addView(panButton, new LinearLayout.LayoutParams(dp(44), dp(32)));
        add(canvas, tools);

        LinearLayout addRow = row();
        addElementActions = addRow;
        Button addElement = subtleAction("+\u2002Add element");
        Button addIcon = subtleAction("+\u2002Add icon");
        addElement.setBackground((activity.isMaterialUi() ? ripple(AppUiStyle.accentContainer(activity.getAppAccentColor()), 0, 22)
                : ripple(0xff141b25, 0xff4a5565, 22)));
        addIcon.setBackground((activity.isMaterialUi() ? ripple(AppUiStyle.accentContainer(activity.getAppAccentColor()), 0, 22)
                : ripple(0xff141b25, 0xff4a5565, 22)));
        addElement.setTextColor(AppUiStyle.foreground(activity));
        addIcon.setTextColor(AppUiStyle.foreground(activity));
        for (Button button : new Button[]{addElement, addIcon}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            lp.setMargins(dp(3), dp(4), dp(3), dp(4));
            addRow.addView(button, lp);
        }
        addElement.setOnClickListener(view -> chooseElement(false, true));
        addIcon.setOnClickListener(view -> chooseElement(true, true));

        LinearLayout tabs = row();
        tabs.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabs.setBackground(surface(activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff17212c, 0, 24));
        elementSegment = segment("Element");
        canvasSegment = segment("Canvas");
        tabs.addView(elementSegment, new LinearLayout.LayoutParams(0, dp(34), 1f));
        tabs.addView(canvasSegment, new LinearLayout.LayoutParams(0, dp(34), 1f));
        add(editorControls, tabs);
        add(editorControls, addRow);

        LinearLayout body = column();
        body.setFocusableInTouchMode(true);
        elementTab = column();
        canvasTab = column();
        add(body, elementTab);
        add(body, canvasTab);
        elementSegment.setOnClickListener(view -> showTab(true));
        canvasSegment.setOnClickListener(view -> showTab(false));

        LinearLayout dimensions = canvasPanel("Interaction area (dp)",
                "Only this area receives taps and drags. Visual elements can extend beyond it.");
        canvasW = dimension(dimensions, "Width", true);
        canvasH = dimension(dimensions, "Height", false);
        touchXSlider = independentDimension(dimensions, "Position X", 0, 0);
        touchYSlider = independentDimension(dimensions, "Position Y", 0, 1);
        LinearLayout outlines = canvasPanel("Outline");
        guide(outlines, "Show interaction area (preview only)", showInteractionGuide, value -> {
            showInteractionGuide = value;
            preview.setShowInteractionGuide(value);
        });
        defaultOutline = guide(outlines, "Show default outline", draft.showDefaultOutline, value -> {
            if (updating) return;
            history.end();
            draft.showDefaultOutline = value;
            syncControls();
        });
        statusOutline = guide(outlines, "Recording status border", draft.recordingStatusBorder, value -> {
            if (updating) return;
            history.end();
            draft.recordingStatusBorder = value;
            syncControls();
        });
        LinearLayout frames = canvasPanel("Custom frame",
                "Import a transparent frame independently of the interaction area.");
        canvasFrameAction = illustratedAction("Import frame", R.drawable.ic_builder_image, MUTED);
        add(frames, canvasFrameAction);
        canvasFrameAction.setOnClickListener(v -> {
            if (draft.elements[CustomOverlayLayout.CUSTOM_FRAME].enabled) {
                selected = CustomOverlayLayout.CUSTOM_FRAME;
                showTab(true);
                syncControls();
            } else importFrame();
        });
        LinearLayout guides = canvasPanel("Guides");
        guide(guides, "Show grid", grid, value -> { grid = value; redraw(); });
        guide(guides, "Snap to 5 dp", snap, value -> { snap = value; redraw(); });

        LinearLayout selectRow = row();
        elementPicker = subtleAction("Select element");
        elementPicker.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_overlay_dropdown, 0);
        elementPicker.setCompoundDrawablePadding(dp(5));
        elementPicker.setTextColor(AppUiStyle.foreground(activity));
        remove = illustratedAction("Remove", R.drawable.ic_builder_trash, 0xffed8888);
        elementPicker.setSingleLine(true);
        elementPicker.setEllipsize(android.text.TextUtils.TruncateAt.END);
        elementPicker.setPadding(dp(9), 0, dp(9), 0);
        // The selection fills the available width; long labels leave Remove accessible.
        elementPicker.setGravity(Gravity.CENTER);
        selectRow.addView(elementPicker, new LinearLayout.LayoutParams(0, dp(38), 1f));
        LinearLayout.LayoutParams removeParams = new LinearLayout.LayoutParams(-2, dp(38));
        removeParams.setMarginStart(dp(8));
        selectRow.addView(remove, removeParams);
        LinearLayout selectionCard = panel(elementTab, "Selected element");
        add(selectionCard, selectRow);
        syncSelection = subtleAction("Sync move / scale");
        syncSelection.setOnClickListener(v -> chooseSyncElements());
        add(selectionCard, syncSelection);
        elementPicker.setOnClickListener(v -> chooseElement(false, false));
        remove.setOnClickListener(v -> {
            if (!current().enabled) return;
            history.end();
            draft.removeElement(selected);
            java.util.Arrays.fill(syncElements, false);
            selectFirstEnabled();
            syncControls();
        });
        elementControls = column();
        LinearLayout positionCard = panel(elementControls, "Position & size");
        positionControls = positionCard;
        LinearLayout nudge = row();
        arrow(nudge, "↑", 0, -1); arrow(nudge, "↓", 0, 1);
        arrow(nudge, "←", -1, 0); arrow(nudge, "→", 1, 0);
        add(positionCard, text("Move element", 12, MUTED));
        add(positionCard, nudge);
        scaleValue = stepper(positionCard, "Scale", delta -> {
            history.end(label);
            history.end(prefix);
            changeScale(current().scalePercent + delta);
            refreshScaleControl();
            redraw();
        });
        scaleSlider = new android.widget.SeekBar(activity);
        scaleSlider.setMin(CustomOverlayLayout.MIN_SCALE);
        scaleSlider.setMax(CustomOverlayLayout.MAX_SCALE);
        styleCanvasSlider(scaleSlider);
        scaleSlider.setContentDescription("Proportional element scale");
        positionCard.addView(scaleSlider, new LinearLayout.LayoutParams(-1, dp(30)));
        scaleSlider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) {
                if (!updating && fromUser) {
                    history.end(label);
                    history.end(prefix);
                    changeScale(progress);
                    refreshScaleControl();
                    redraw();
                }
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) { history.begin(bar); }
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) { history.end(bar); }
        });

        lineControls = column();
        lineLength = decorationSlider(lineControls, "Line length", 1, 600, true);
        lineThickness = decorationSlider(lineControls, "Line thickness", 1, 16, false);
        add(positionCard, lineControls);
        graphSizeControls = column();
        graphWidthSlider = graphDimension(graphSizeControls, "Width", true);
        graphHeightSlider = graphDimension(graphSizeControls, "Height", false);
        add(positionCard, graphSizeControls);
        backgroundGeometry = panel(elementControls, "Background geometry");
        LinearLayout appearanceCard = panel(elementControls, null);
        appearanceHeading = sectionLabel("Appearance");
        add(appearanceCard, appearanceHeading);
        LinearLayout colorRow = row();
        elementColorRow = colorRow;
        colorRow.addView(text("Color", 13, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout colorChip = row();
        colorChip.setPadding(dp(8), 0, dp(8), 0);
        colorChip.setBackground(ripple(0xff17212c, 0xff465464, 8));
        colorRow.addView(colorChip, new LinearLayout.LayoutParams(-2, dp(36)));
        colorSwatch = new View(activity);
        colorChip.addView(colorSwatch, new LinearLayout.LayoutParams(dp(16), dp(16)));
        colorValue = text("", 12, Color.WHITE);
        colorValue.setPadding(dp(8), 0, 0, 0);
        colorChip.addView(colorValue, new LinearLayout.LayoutParams(-2, -2));
        colorRow.setMinimumHeight(dp(36));
        colorChip.setOnClickListener(view -> chooseColor());
        colorRow.setOnClickListener(view -> chooseColor());
        colorRow.setFocusable(true);
        colorRow.setContentDescription("Change element color");
        add(appearanceCard, colorRow);
        elementOpacityControls = column();
        elementOpacityValue = stepper(elementOpacityControls, "Opacity", delta ->
                changeElementOpacity(Math.round(current().opacity * 100f / 255f) + delta));
        elementOpacity = new android.widget.SeekBar(activity);
        elementOpacity.setMax(100);
        styleCanvasSlider(elementOpacity);
        elementOpacity.setContentDescription("Element opacity");
        elementOpacityControls.addView(elementOpacity, new LinearLayout.LayoutParams(-1, dp(30)));
        elementOpacity.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) changeElementOpacity(progress);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) { history.begin(bar); }
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) { history.end(bar); }
        });
        add(appearanceCard, elementOpacityControls);
        thermalNote = text("Preview shows normal status. Warning colors are automatic: orange for light and red for moderate or higher.", 11, MUTED);
        add(appearanceCard, thermalNote);
        backgroundControls = column();
        fitBackgroundToFrame = guide(backgroundGeometry, "Fit background to frame", false, checked -> {
            if (updating || selected != CustomOverlayLayout.BACKGROUND || !draft.hasImportedFrame()) return;
            history.end();
            current().fitToFrame = checked;
            if (checked) {
                draft.enableIndependentInteraction();
                draft.syncBackgroundToFrame();
            }
            syncControls();
        });
        frameFitHint = text("Follows the imported frame and fills its enclosed interior. Closed transparent borders work best.", 11, MUTED);
        add(backgroundGeometry, frameFitHint);
        backgroundDimensions = column();
        backgroundWSlider = independentDimension(backgroundDimensions, "Background width", 1, 2);
        backgroundHSlider = independentDimension(backgroundDimensions, "Background height", 1, 3);
        add(backgroundGeometry, backgroundDimensions);
        solidResize = illustratedAction("Free resize", R.drawable.ic_builder_crop, MUTED);
        solidResize.setOnClickListener(v -> {
            resizeSolid = !resizeSolid;
            if (resizeSolid) { moveBackground = moveFrame = eraseBackground = panMode = false; preview.setPanMode(false); }
            refreshBackgroundMove();
        });
        add(backgroundGeometry, solidResize);
        LinearLayout typeRow = row();
        backgroundTypeRow = typeRow;
        typeRow.addView(text("Background type", 13, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1f));
        backgroundType = subtleAction("Solid color");
        typeRow.addView(backgroundType, new LinearLayout.LayoutParams(-2, dp(36)));
        backgroundType.setOnClickListener(view -> chooseBackgroundType());
        // Put the source selector before the color/image-specific appearance options.
        LinearLayout.LayoutParams typeParams = new LinearLayout.LayoutParams(-1, -2);
        typeParams.bottomMargin = dp(4);
        appearanceCard.addView(typeRow, 1, typeParams);
        backgroundOpacityValue = text("", 12, Color.WHITE);
        backgroundRadiusValue = text("", 12, Color.WHITE);
        backgroundOpacity = backgroundSlider(backgroundControls, "Opacity", 100, true, backgroundOpacityValue);
        backgroundRadius = backgroundSlider(backgroundControls, "Corner radius", 32, false, backgroundRadiusValue);
        backgroundImageControls = column();
        add(backgroundImageControls, sectionLabel("Image adjustments"));
        LinearLayout imageActions = row();
        backgroundReplace = illustratedAction("Replace image", R.drawable.ic_builder_image, MUTED);
        backgroundMove = illustratedAction("Crop & resize", R.drawable.ic_builder_crop, MUTED);
        imageActions.addView(backgroundReplace, new LinearLayout.LayoutParams(0, dp(36), 1f));
        LinearLayout.LayoutParams cropParams = new LinearLayout.LayoutParams(0, dp(36), 1f);
        cropParams.setMarginStart(dp(8));
        imageActions.addView(backgroundMove, cropParams);
        add(backgroundImageControls, imageActions);
        backgroundReplace.setOnClickListener(view -> chooseBackgroundImage());
        backgroundMove.setOnClickListener(view -> {
            moveBackground = !moveBackground;
            if (moveBackground) {
                eraseBackground = false;
                panMode = false;
                preview.setPanMode(false);
            }
            refreshBackgroundMove();
            refreshTools();
        });
        LinearLayout fitRow = row();
        fitRow.addView(text("Image fit", 13, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1f));
        backgroundFit = subtleAction("Crop to fill");
        fitRow.addView(backgroundFit, new LinearLayout.LayoutParams(-2, dp(36)));
        backgroundFit.setOnClickListener(view -> chooseImageFit());
        add(backgroundImageControls, fitRow);
        cropHint = text("Drag the image to reposition. Drag a corner handle to resize. The white frame is the overlay crop area.", 11, MUTED);
        add(backgroundImageControls, cropHint);
        Button resetCrop = illustratedAction("Reset image crop", R.drawable.ic_builder_reset, MUTED);
        resetCrop.setOnClickListener(view -> {
            history.end();
            draft.resetBackgroundCrop();
            syncControls();
        });
        add(backgroundImageControls, resetCrop);
        resetCrop.setMinHeight(dp(36));
        resetCrop.setMinimumHeight(dp(36));
        backgroundHue = new HueControl(backgroundImageControls, "Hue", CustomOverlayLayout.BACKGROUND, 0);
        add(backgroundControls, backgroundImageControls);
        add(backgroundControls, sectionLabel("Background cutouts"));
        eraseButton = illustratedAction("Erase background", R.drawable.ic_builder_crop, MUTED);
        eraseButton.setOnClickListener(v -> {
            eraseBackground = !eraseBackground;
            if (eraseBackground) {
                moveBackground = moveFrame = resizeSolid = panMode = false;
                preview.setPanMode(false);
            }
            refreshBackgroundMove();
        });
        add(backgroundControls, eraseButton);
        eraseTools = column();
        eraseHint = text("", 11, MUTED);
        add(eraseTools, eraseHint);
        eraseShapeButton = subtleAction("Square  ›");
        eraseShapeButton.setOnClickListener(v -> BuilderDetailDialog.choose(activity, "Erase shape",
                java.util.Arrays.asList(
                        backgroundChoice(BackgroundEraseMask.SQUARE, "Square", "Rectangular cutout", R.drawable.ic_builder_crop),
                        backgroundChoice(BackgroundEraseMask.CIRCLE, "Circle", "Circular or oval cutout", R.drawable.ic_builder_dot),
                        backgroundChoice(BackgroundEraseMask.DIAMOND, "Diamond", "Diamond-shaped cutout", R.drawable.ic_builder_crop),
                        backgroundChoice(BackgroundEraseMask.POLYGON, "Polygonal lasso", "Tap points around any shape, then close to erase", R.drawable.ic_builder_crop)),
                false, which -> {
                    eraseShape = which;
                    refreshEraseShape();
                }));
        add(eraseTools, eraseShapeButton);
        guide(eraseTools, "Precision magnifier", true, enabled -> preview.setEraseMagnifier(enabled));
        polygonTools = column();
        LinearLayout polygonActions = row();
        Button undoPoint = subtleAction("Undo point");
        Button cancelPolygon = subtleAction("Cancel selection");
        undoPoint.setOnClickListener(v -> preview.undoPolygonPoint());
        cancelPolygon.setOnClickListener(v -> preview.cancelPolygon());
        polygonActions.addView(undoPoint, new LinearLayout.LayoutParams(0, dp(36), 1f));
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(0, dp(36), 1f);
        cancelParams.setMarginStart(dp(8));
        polygonActions.addView(cancelPolygon, cancelParams);
        add(polygonTools, polygonActions);
        Button closePolygon = illustratedAction("Close & erase", R.drawable.ic_builder_done, activity.getAppAccentColor());
        closePolygon.setOnClickListener(v -> preview.closePolygon());
        add(polygonTools, closePolygon);
        add(eraseTools, polygonTools);
        Button resetErase = illustratedAction("Restore erased areas", R.drawable.ic_builder_reset, MUTED);
        resetErase.setOnClickListener(v -> {
            if (selected != CustomOverlayLayout.BACKGROUND) return;
            preview.setBackgroundEraser(false, eraseShape);
            history.end();
            current().eraseMask = "";
            syncControls();
        });
        add(eraseTools, resetErase);
        add(backgroundControls, eraseTools);
        add(appearanceCard, backgroundControls);
        frameControls = column();
        Button replaceFrame = illustratedAction("Replace frame", R.drawable.ic_builder_image, MUTED);
        replaceFrame.setOnClickListener(v -> importFrame());
        add(frameControls, replaceFrame);
        frameMove = illustratedAction("Move & resize", R.drawable.ic_builder_crop, MUTED);
        frameMove.setOnClickListener(v -> {
            if (moveFrame) {
                moveFrame = false;
                refreshBackgroundMove();
                return;
            }
            enterFreeFrameMode();
        });
        add(frameControls, frameMove);
        frameResizeHint = text("Drag inside the frame to move. Drag side or corner handles to resize.", 12, MUTED);
        add(frameControls, frameResizeHint);
        frameHue = new HueControl(frameControls, "Hue", CustomOverlayLayout.CUSTOM_FRAME, 0);
        frameOpacityValue = text("", 12, Color.WHITE);
        frameOpacity = frameOpacitySlider(frameOpacityValue);
        add(appearanceCard, frameControls);

        recordingControls = column();
        recordingIcon = illustratedAction("Change icon", R.drawable.ic_builder_dot, MUTED);
        recordingIcon.setOnClickListener(v -> chooseRecordingIcon());
        add(recordingControls, recordingIcon);
        activeStatusHeading = sectionLabel("Recording appearance");
        add(recordingControls, activeStatusHeading);
        colorizeRecording = guide(recordingControls, "Colorize recording icon", false, value -> {
            changeStatusColorize(true, value);
        });
        recordingHue = new HueControl(recordingControls, "Recording hue", CustomOverlayLayout.RECORDING_STATUS, 1);
        recordingColorButton = illustratedAction("Recording color", R.drawable.ic_builder_palette, Color.WHITE);
        recordingColorButton.setOnClickListener(v -> chooseRecordingColor(true));
        add(recordingControls, recordingColorButton);
        idleStatusHeading = sectionLabel("Idle appearance");
        add(recordingControls, idleStatusHeading);
        colorizeIdle = guide(recordingControls, "Colorize idle icon", false, value -> {
            changeStatusColorize(false, value);
        });
        idleHue = new HueControl(recordingControls, "Idle hue", CustomOverlayLayout.RECORDING_STATUS, 2);
        idleColorButton = illustratedAction("Idle color", R.drawable.ic_builder_palette, Color.WHITE);
        idleColorButton.setOnClickListener(v -> chooseRecordingColor(false));
        add(recordingControls, idleColorButton);
        add(recordingControls, sectionLabel("Visibility & preview"));
        hideIdle = guide(recordingControls, "Hide when idle", false, value -> {
            if (updating || !CustomOverlayLayout.isStatus(selected)) return;
            history.end();
            current().hideWhenIdle = value;
            syncControls();
        });
        previewRecordingToggle = guide(recordingControls, "Preview recording", false, value -> {
            if (updating) return;
            if (selected == CustomOverlayLayout.CHARGING_STATUS) {
                previewCharging = value;
                preview.setPreviewCharging(value);
            } else {
                previewRecording = value;
                preview.setRecordingStatus(value);
            }
        });
        add(recordingControls, sectionLabel("Icon opacity"));
        recordingOpacityValue = stepper(recordingControls, "Opacity", delta ->
                changeRecordingOpacity(Math.round(current().opacity * 100f / 255f) + delta));
        recordingOpacity = new android.widget.SeekBar(activity);
        recordingOpacity.setMax(100);
        styleCanvasSlider(recordingOpacity);
        recordingOpacity.setContentDescription("Recording status opacity");
        recordingControls.addView(recordingOpacity, new LinearLayout.LayoutParams(-1, dp(30)));
        recordingOpacity.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar seek, int progress, boolean fromUser) {
                if (fromUser) changeRecordingOpacity(progress);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar seek) { history.begin(seek); }
            @Override public void onStopTrackingTouch(android.widget.SeekBar seek) { history.end(seek); }
        });
        add(appearanceCard, recordingControls);

        textControls = column();
        font = row();
        font.addView(text("Style", 13, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1f));
        bold = formatToggle("B", "Bold"); italic = formatToggle("I", "Italic");
        font.addView(bold, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout.LayoutParams italicLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        italicLp.leftMargin = dp(6);
        font.addView(italic, italicLp);
        add(textControls, font);
        bold.setOnCheckedChangeListener((v, value) -> {
            if (!updating) { history.end(); current().bold = value; styleFormat(bold); updateLabelBounds(); redraw(); }
        });
        italic.setOnCheckedChangeListener((v, value) -> {
            if (!updating) { history.end(); current().italic = value; styleFormat(italic); updateLabelBounds(); redraw(); }
        });
        iconLabel = check("Legacy metric icon", false);
        add(textControls, iconLabel);
        iconLabel.setOnCheckedChangeListener((button, value) -> {
            if (!updating) { history.end(); current().icon = value; updateLabelBounds(); syncControls(); }
        });
        label = input(false, 40);
        label.setHint("Custom label");
        add(textControls, label);
        watch(label, value -> {
            if (!updating && CustomOverlayLayout.isTextLabel(selected)) {
                current().label = CustomOverlayLayout.clean(value, 40);
                updateLabelBounds();
                elementPicker.setText(draft.elementName(selected));
                redraw();
            }
        });
        prefix = input(false, 12);
        prefix.setHint("Optional metric prefix");
        add(textControls, prefix);
        watch(prefix, value -> {
            if (!updating && supportsPrefix(selected)) {
                current().prefix = CustomOverlayLayout.clean(value, 12);
                redraw();
            }
        });
        add(appearanceCard, textControls);
        add(elementTab, elementControls);
        selectFirstEnabled();
        history = new CustomOverlayHistory(draft, selected);
        syncControls();
        refreshTools();
        showTab(true);

        ScrollView scroll = new ScrollView(activity);
        controlsScroll = scroll;
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(body);
        editorControls.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        editorOpen = true;
        dialog.setOnDismissListener(d -> {
            editorOpen = false;
            preview.releasePreviewResources();
        });
        WindowLayout.prepareEditor(dialog.getWindow(), editorBackground, activity.isMinimalLightUi());
        WindowLayout.inset(shell);
        dialog.show();
        reset.setOnClickListener(view -> new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Reset this layout?")
                .setMessage("Restore the default arrangement. Changes are not saved until you press Save.")
                .setNegativeButton("Cancel", null).setPositiveButton("Reset", (d, w) -> {
                    history.end();
                    String oldName = draft.name;
                    draft = new CustomOverlayLayout(style - CustomOverlayLayout.FIRST_STYLE);
                    draft.initAppearance(initialDraft.accentColor, initialDraft.textColor, 0xff141920, 85);
                    draft.enableIndependentInteraction();
                    draft.name = oldName;
                    selectFirstEnabled();
                    syncControls();
                }), true));
        save.setOnClickListener(view -> {
            preview.setBackgroundEraser(false, eraseShape);
            if (!draft.hasVisibleElement()) {
                Toast.makeText(activity, "Enable at least one element", Toast.LENGTH_SHORT).show();
                return;
            }
            if (saving) return;
            saving = true;
            CustomOverlayLayout snapshot = draft.copy();
            AlertDialog progress = activity.darkDialogBuilder()
                    .setMessage("Saving layout…").setCancelable(false).create();
            new DialogStyleManager(activity).show(progress, false);
            try {
                activity.executeFileTask(() -> {
                    boolean success;
                    try {
                        CustomOverlayStore.save(activity.getPrefs(), style, snapshot);
                        success = true;
                    } catch (RuntimeException error) {
                        android.util.Log.w("OnyxOverlayBuilder", "Could not save layout", error);
                        success = false;
                    }
                    final boolean result = success;
                    activity.runOnUiThread(() -> {
                        saving = false;
                        if (!activity.isDestroyed() && progress.isShowing()) progress.dismiss();
                        if (!editorOpen || activity.isFinishing() || activity.isDestroyed()) return;
                        if (result) {
                            if (saved != null) saved.run();
                            dialog.dismiss();
                        } else Toast.makeText(activity, "Could not save layout", Toast.LENGTH_LONG).show();
                    });
                });
            } catch (java.util.concurrent.RejectedExecutionException error) {
                saving = false;
                progress.dismiss();
                Toast.makeText(activity, "Could not save layout", Toast.LENGTH_LONG).show();
            }
        });
    }

    private void requestClose(android.app.Dialog dialog) {
        if (saving) return;
        if (!creating && initialDraft.sameContent(draft)) {
            dialog.dismiss();
            return;
        }
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Discard layout changes?")
                .setMessage("Changes to this layout have not been saved.")
                .setNegativeButton("Keep editing", null)
                .setPositiveButton("Discard", (d, w) -> dialog.dismiss()), true);
    }

    private android.widget.SeekBar backgroundSlider(LinearLayout parent, String title, int max,
                                                     boolean opacity, TextView value) {
        LinearLayout header = row();
        header.addView(text(title, 12, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(value);
        add(parent, header);
        android.widget.SeekBar bar = new android.widget.SeekBar(activity);
        bar.setMax(max);
        styleCanvasSlider(bar);
        bar.setContentDescription(title);
        parent.addView(bar, new LinearLayout.LayoutParams(-1, dp(32)));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar seek, int progress, boolean fromUser) {
                if (updating || !fromUser || selected != CustomOverlayLayout.BACKGROUND) return;
                if (opacity) current().opacity = Math.round(progress * 255f / 100f);
                else current().size = progress;
                value.setText(opacity ? progress + "%" : progress + " dp");
                refreshColor();
                redraw();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar seek) { history.begin(seek); }
            @Override public void onStopTrackingTouch(android.widget.SeekBar seek) { history.end(seek); }
        });
        return bar;
    }

    private BuilderDetailDialog.Item backgroundChoice(int id, String title, String description, int icon) {
        return new BuilderDetailDialog.Item(id, "", "All", title, description, "",
                icon, activity.getAppAccentColor(), false);
    }

    private void chooseBackgroundType() {
        BuilderDetailDialog.choose(activity, "Background type", java.util.Arrays.asList(
                backgroundChoice(0, "Solid color", "Use a single background color", R.drawable.ic_builder_image),
                backgroundChoice(1, "ONYX logo", "Use the built-in ONYX background", R.drawable.ic_builder_image),
                backgroundChoice(2, "Custom image", "Import an image from your device", R.drawable.ic_builder_image)),
                false, which -> {
                    if (which == 1) {
                        useOnyxBackground();
                    } else if (which == 2) {
                        importBackground();
                    } else {
                        history.end();
                        current().imageData = "";
                        current().eraseMask = "";
                        eraseBackground = false;
                        draft.resetBackgroundCrop();
                        moveBackground = false;
                        syncControls();
                    }
                });
    }

    private void chooseBackgroundImage() {
        BuilderDetailDialog.choose(activity, "Replace image", java.util.Arrays.asList(
                backgroundChoice(1, "ONYX logo", "Use the built-in ONYX background", R.drawable.ic_builder_image),
                backgroundChoice(2, "Custom image", "Import an image from your device", R.drawable.ic_builder_image)),
                false, which -> {
                    if (which == 1) useOnyxBackground();
                    else importBackground();
                });
    }

    private void useOnyxBackground() {
        history.end();
        if (!draft.importBackground(OverlayIconImporter.BUILTIN_BACKGROUND)) return;
        draft.elements[CustomOverlayLayout.BACKGROUND].imageFit = CustomOverlayLayout.IMAGE_FIT;
        selected = CustomOverlayLayout.BACKGROUND;
        moveBackground = false;
        showTab(true);
        syncControls();
    }

    private void importBackground() {
        CustomOverlayLayout target = draft;
        activity.pickOverlayBackground(data -> {
            if (!editorOpen || draft != target) return;
            history.end();
            if (!target.importBackground(data)) return;
            selected = CustomOverlayLayout.BACKGROUND;
            moveBackground = true;
            panMode = false;
            preview.setPanMode(false);
            showTab(true);
            syncControls();
        });
    }

    private static final String[] IMAGE_FITS = {"Crop to fill", "Fit inside", "Stretch", "Free resize"};

    private void chooseImageFit() {
        BuilderDetailDialog.choose(activity, "Image fit", java.util.Arrays.asList(
                backgroundChoice(0, IMAGE_FITS[0], "Fill the overlay and crop excess", R.drawable.ic_builder_crop),
                backgroundChoice(1, IMAGE_FITS[1], "Keep the entire image visible", R.drawable.ic_builder_image),
                backgroundChoice(2, IMAGE_FITS[2], "Stretch to overlay dimensions", R.drawable.ic_builder_image),
                backgroundChoice(3, IMAGE_FITS[3], "Adjust width and height independently", R.drawable.ic_builder_crop)),
                false, which -> {
                    history.end();
                    if (which == CustomOverlayLayout.IMAGE_FREE) {
                        if (current().imageFit != which) preview.initializeFreeImageSize(current());
                        moveBackground = true;
                        panMode = false;
                        preview.setPanMode(false);
                    }
                    current().imageFit = which;
                    syncControls();
                });
    }

    private void refreshEraseShape() {
        boolean polygon = eraseShape == BackgroundEraseMask.POLYGON;
        String name = polygon ? "Polygonal lasso" : eraseShape == BackgroundEraseMask.CIRCLE ? "Circle"
                : eraseShape == BackgroundEraseMask.DIAMOND ? "Diamond" : "Square";
        eraseShapeButton.setText(name + "  ›");
        polygonTools.setVisibility(polygon ? View.VISIBLE : View.GONE);
        eraseHint.setText(polygon
                ? "Tap to place points. Hold and move to position precisely. Tap the first point or Close & erase to finish. Pan keeps your selection."
                : "Drag to size a cutout. Release to erase only the background. Use Pan to move the preview without erasing.");
        preview.setBackgroundEraser(eraseBackground, eraseShape);
    }

    private void refreshBackgroundMove() {
        if (selected != CustomOverlayLayout.BACKGROUND || !draft.hasBackgroundImage()) moveBackground = false;
        if (selected != CustomOverlayLayout.BACKGROUND || !current().enabled || draft.hasBackgroundImage()
                || draft.backgroundFollowsFrame() || eraseBackground || moveBackground) resizeSolid = false;
        solidResize.setVisibility(selected == CustomOverlayLayout.BACKGROUND && !draft.hasBackgroundImage()
                && !draft.backgroundFollowsFrame() ? View.VISIBLE : View.GONE);
        setIllustratedLabel(solidResize, resizeSolid ? "Done resizing" : "Free resize",
                resizeSolid ? R.drawable.ic_builder_done : R.drawable.ic_builder_crop,
                resizeSolid ? activity.getAppAccentColor() : MUTED);
        preview.setResizeSolid(resizeSolid);
        if (selected != CustomOverlayLayout.BACKGROUND || !current().enabled || moveBackground) eraseBackground = false;
        setIllustratedLabel(eraseButton, eraseBackground ? "Done erasing" : "Erase background",
                eraseBackground ? R.drawable.ic_builder_done : R.drawable.ic_builder_crop,
                eraseBackground ? activity.getAppAccentColor() : MUTED);
        eraseTools.setVisibility(eraseBackground ? View.VISIBLE : View.GONE);
        refreshEraseShape();
        setIllustratedLabel(backgroundMove, moveBackground ? "Done cropping" : "Crop & resize",
                moveBackground ? R.drawable.ic_builder_done : R.drawable.ic_builder_crop,
                moveBackground ? activity.getAppAccentColor() : MUTED);
        cropHint.setText(current().imageFit == CustomOverlayLayout.IMAGE_FREE
                ? "Drag the image to move it. Drag side handles to change width or height, or a corner to resize both independently."
                : "Drag the image to reposition. Drag a corner handle to resize. The white frame is the overlay crop area.");
        cropHint.setVisibility(moveBackground ? View.VISIBLE : View.GONE);
        preview.setMoveBackground(moveBackground);
        if (selected != CustomOverlayLayout.CUSTOM_FRAME || !current().enabled
                || current().imageFit != CustomOverlayLayout.IMAGE_FREE) moveFrame = false;
        setIllustratedLabel(frameMove, moveFrame ? "Done resizing" : "Move & resize",
                moveFrame ? R.drawable.ic_builder_done : R.drawable.ic_builder_crop,
                moveFrame ? activity.getAppAccentColor() : MUTED);
        frameResizeHint.setVisibility(moveFrame ? View.VISIBLE : View.GONE);
        preview.setMoveFrame(moveFrame);
        // A larger workspace makes the whole image and all four corners accessible.
        boolean expand = moveBackground || moveFrame || resizeSolid || eraseBackground;
        workspace.expandPreview(expand);
        refreshTools();
    }

    private void rename() {
        EditText edit = input(false, 40);
        edit.setText(draft.name);
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Rename layout").setView(edit)
                .setNegativeButton("Cancel", null).setPositiveButton("Apply", (dialog, which) -> {
                    String value = CustomOverlayLayout.clean(edit.getText().toString(), 40).trim();
                    history.end();
                    if (!value.isEmpty()) draft.name = value;
                    name.setText(draft.name + "  ✎");
                    redraw();
                }), false);
    }

    private GradientDrawable surface(int fill, int stroke, int radius) {
        if (activity.isMinimalUi()) {
            // Only editor chrome goes through this helper, not saved overlay colors.
            if (fill == 0xff35414c) fill = AppUiStyle.minimalLine(activity);
            else if (fill == 0xff414e60) fill = GlassStyle.mix(AppUiStyle.minimalBg(activity), activity.getAppAccentColor(), .12f);
            else if (fill != activity.getAppAccentColor() && fill != Color.WHITE && fill != Color.TRANSPARENT)
                fill = AppUiStyle.minimalSurfaceColor(activity);
            if (stroke != 0 && stroke != activity.getAppAccentColor()) stroke = AppUiStyle.minimalLine(activity);
            radius = Math.min(radius, 6);
        }
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private RippleDrawable ripple(int fill, int stroke, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(activity.isMinimalLightUi() ? 0x18000000 : 0x22ffffff),
                surface(fill, stroke, radius), null);
    }

    private TextView sectionLabel(String title) {
        TextView heading = activity.text(title, activity.isMaterialUi() ? 14 : 12, true,
                activity.isMaterialUi() ? AppUiStyle.MUTED : MUTED);
        heading.setPadding(0, dp(4), 0, dp(2));
        return heading;
    }

    private LinearLayout panel(LinearLayout parent, String title) {
        LinearLayout card = column();
        card.setPadding(dp(12), dp(10), dp(12), dp(8));
        card.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalSurface(activity, dp(6), dp(1)) : activity.isMaterialUi() ? surface(AppUiStyle.SURFACE, 0, 20)
                : surface(0xff17212c, 0xff374658, 12));
        if (title != null) add(card, sectionLabel(title));
        add(parent, card);
        return card;
    }

    private LinearLayout canvasPanel(String title) {
        return canvasPanel(title, null);
    }

    private LinearLayout canvasPanel(String title, String message) {
        LinearLayout card = column();
        card.setPadding(dp(12), dp(9), dp(12), dp(6));
        card.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalSurface(activity, dp(6), dp(1)) : activity.isMaterialUi() ? surface(AppUiStyle.SURFACE, 0, 20)
                : surface(0xff17212c, 0xff374658, 12));
        TextView heading = activity.text(title, activity.isMaterialUi() ? 14 : 12, true,
                activity.isMaterialUi() ? AppUiStyle.MUTED : MUTED);
        heading.setIncludeFontPadding(false);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.bottomMargin = dp(6);
        if (message == null) card.addView(heading, titleParams);
        else SettingsContentBuilder.addInfoRow(activity, card, heading, title, message, 6);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(5);
        params.bottomMargin = dp(5);
        canvasTab.addView(card, params);
        return card;
    }

    private TextView segment(String title) {
        TextView tab = activity.text(title, 13, true, Color.WHITE);
        tab.setGravity(Gravity.CENTER);
        tab.setFocusable(true);
        return tab;
    }

    private void showTab(boolean element) {
        boolean changed = element != (elementTab.getVisibility() == View.VISIBLE);
        elementTab.setVisibility(element ? View.VISIBLE : View.GONE);
        addElementActions.setVisibility(element ? View.VISIBLE : View.GONE);
        canvasTab.setVisibility(element ? View.GONE : View.VISIBLE);
        elementSegment.setSelected(element);
        canvasSegment.setSelected(!element);
        int selectedFill = activity.isMaterialUi() ? AppUiStyle.accentContainer(activity.getAppAccentColor()) : 0xff414e60;
        int unselectedFill = activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff17212c;
        elementSegment.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), element, dp(6), dp(1)) : ripple(element ? selectedFill : unselectedFill, 0, 20));
        canvasSegment.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), !element, dp(6), dp(1)) : ripple(element ? unselectedFill : selectedFill, 0, 20));
        elementSegment.setTextColor(element ? AppUiStyle.foreground(activity) : MUTED);
        canvasSegment.setTextColor(element ? MUTED : AppUiStyle.foreground(activity));
        if (!element && (moveBackground || moveFrame || resizeSolid || eraseBackground)) {
            moveBackground = moveFrame = resizeSolid = eraseBackground = false;
            refreshBackgroundMove();
        }
        if (changed && controlsScroll != null) controlsScroll.scrollTo(0, 0);
    }

    private CheckBox formatToggle(String caption, String description) {
        CheckBox box = check(caption, false);
        box.setButtonDrawable((android.graphics.drawable.Drawable) null);
        box.setGravity(Gravity.CENTER);
        box.setPadding(0, 0, 0, 0);
        box.setTextSize(16);
        box.setContentDescription(description);
        box.setTypeface(android.graphics.Typeface.DEFAULT, "B".equals(caption)
                ? android.graphics.Typeface.BOLD : android.graphics.Typeface.ITALIC);
        styleFormat(box);
        return box;
    }

    private void styleFormat(CheckBox box) {
        box.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), box.isChecked(), dp(6), dp(1)) : ripple(box.isChecked() ? activity.getAppAccentColor() : 0xff17212c,
                box.isChecked() ? 0 : 0xff465464, 9));
        box.setTextColor(AppUiStyle.foreground(activity));
    }

    private CheckBox guide(LinearLayout card, String title, boolean checked, java.util.function.Consumer<Boolean> change) {
        // CompoundButton keeps native click, keyboard and checked-state accessibility.
        // Draw the entire indicator as one unit, so platform Switch thumb offsets
        // cannot push the circle outside the track.
        CheckBox toggle = new CheckBox(activity) {
            @Override public CharSequence getAccessibilityClassName() {
                return android.widget.Switch.class.getName();
            }
        };
        toggle.setButtonDrawable((android.graphics.drawable.Drawable) null);
        toggle.setText(title);
        toggle.setTextSize(12);
        toggle.setTextColor(AppUiStyle.foreground(activity));
        toggle.setIncludeFontPadding(false);
        toggle.setPadding(0, 0, 0, 0);
        toggle.setMinHeight(0);
        toggle.setMinimumHeight(0);
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setBackground(new RippleDrawable(ColorStateList.valueOf(0x12ffffff),
                null, surface(Color.WHITE, 0, 6)));
        toggle.setCompoundDrawablePadding(dp(8));

        android.graphics.drawable.StateListDrawable indicator = new android.graphics.drawable.StateListDrawable();
        indicator.addState(new int[]{android.R.attr.state_checked}, guideIndicator(true));
        indicator.addState(new int[]{}, guideIndicator(false));
        toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, indicator, null);
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener((button, value) -> change.accept(value));
        card.addView(toggle, new LinearLayout.LayoutParams(-1, dp(34)));
        return toggle;
    }

    private android.graphics.drawable.Drawable guideIndicator(boolean checked) {
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint paint =
                    new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.RectF pill = new android.graphics.RectF();
            private int alpha = 255;

            @Override public int getIntrinsicWidth() { return dp(50); }
            @Override public int getIntrinsicHeight() { return dp(26); }

            @Override public void draw(android.graphics.Canvas canvas) {
                android.graphics.Rect bounds = getBounds();
                float w = bounds.width(), h = bounds.height();
                if (w <= 0 || h <= 0) return;
                // Both thumb endpoints are computed from the same pill bounds.
                float inset = Math.min(dp(4), Math.min(w, h) / 4f);
                float radius = Math.max(0, h / 2f - inset);
                float stroke = Math.max(1, dp(1));
                pill.set(bounds.left + stroke / 2f, bounds.top + stroke / 2f,
                        bounds.right - stroke / 2f, bounds.bottom - stroke / 2f);
                paint.setStyle(android.graphics.Paint.Style.FILL);
                paint.setColor(checked ? activity.getAppAccentColor() : activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : 0xff27323d);
                paint.setAlpha(alpha);
                canvas.drawRoundRect(pill, h / 2f, h / 2f, paint);
                if (!checked) {
                    paint.setStyle(android.graphics.Paint.Style.STROKE);
                    paint.setStrokeWidth(stroke);
                    paint.setColor(activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : 0xff586676);
                    paint.setAlpha(alpha);
                    canvas.drawRoundRect(pill, h / 2f, h / 2f, paint);
                }
                paint.setStyle(android.graphics.Paint.Style.FILL);
                paint.setColor(checked ? (activity.isMinimalUi() ? AppUiStyle.minimalBg(activity) : 0xff17212c) : activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : 0xff778493);
                paint.setAlpha(alpha);
                float centerX = checked ? bounds.right - h / 2f : bounds.left + h / 2f;
                canvas.drawCircle(centerX, bounds.exactCenterY(), radius, paint);
            }

            @Override public void setAlpha(int value) { alpha = value; invalidateSelf(); }
            @Override public void setColorFilter(android.graphics.ColorFilter filter) {
                paint.setColorFilter(filter);
                invalidateSelf();
            }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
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
            if (adding && (CustomOverlayLayout.isCoreMetric(i) || CustomOverlayLayout.isCoreLabel(i) || CustomOverlayLayout.isImportedIcon(i) || CustomOverlayLayout.isLabel(i)
                    || CustomOverlayLayout.isDecoration(i) || CustomOverlayLayout.isRedundantIcon(i)
                    || (i != CustomOverlayLayout.THERMAL_ICON && CustomOverlayLayout.isIcon(i) != iconsOnly)
                    || draft.elements[i].enabled)) continue;
            if (!adding && !draft.elements[i].enabled) continue;
            ids.add(i); names.add(draft.elementName(i));
        }
        if (adding && !iconsOnly) {
            ids.add(-6); names.add("Per-core CPU metrics");
        }
        if (adding && !iconsOnly && draft.freeLabelSlot() >= 0) {
            ids.add(-2); names.add("Custom label");
        }
        if (adding && !iconsOnly && draft.freeDecorationSlot() >= 0) {
            ids.add(-3); names.add("Dot");
            ids.add(-4); names.add("Horizontal line");
            ids.add(-5); names.add("Vertical line");
        }
        if (adding && iconsOnly) {
            ids.add(-1); names.add("Import image…");
        }
        if (ids.isEmpty()) {
            Toast.makeText(activity, adding ? "All available elements are already added" : "Add an element first",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        java.util.List<BuilderDetailDialog.Item> choices = new java.util.ArrayList<>();
        for (int i = 0; i < ids.size(); i++) choices.add(elementChoice(ids.get(i), names.get(i)));
        choices.sort(java.util.Comparator.comparingInt(item -> groupOrder(item.group)));
        BuilderDetailDialog.choose(activity, adding ? (iconsOnly ? "Add icon" : "Add element") : "Select element",
                choices, true, id -> {
                    history.end();
                    if (id == -1) { importImage(); return; }
                    if (id == -6) { chooseCoreMetrics(); return; }
                    if (adding && id == CustomOverlayLayout.CUSTOM_FRAME) { importFrame(); return; }
                    showTab(true);
                    if (id <= -3) {
                        int decoration = draft.addDecoration(-id - 2);
                        if (decoration >= 0) {
                            selected = decoration;
                            syncControls();
                        }
                        return;
                    }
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
                });
    }

    private void chooseCoreMetrics() {
        int count = CpuTopology.coreCount();
        LinearLayout body = column();
        body.setPadding(0, 0, 0, dp(4));
        add(body, text("Choose usage and frequency independently. Each core gets one editable label.", 13, MUTED));
        LinearLayout table = column();
        table.setPadding(dp(12), dp(8), dp(12), dp(8));
        table.setBackground(surface(activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff202a38, 0, 20));
        add(body, table);
        LinearLayout header = row();
        header.addView(text("Core", 13, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(text("Usage", 12, Color.WHITE), new LinearLayout.LayoutParams(dp(86), -2));
        header.addView(text("Frequency", 12, Color.WHITE), new LinearLayout.LayoutParams(dp(98), -2));
        add(table, header);
        LinearLayout all = row();
        all.addView(text("Select all", 12, MUTED), new LinearLayout.LayoutParams(0, -2, 1f));
        CheckBox allUsage = check("", false), allFreq = check("", false);
        allUsage.setContentDescription("Select all CPU usage");
        allFreq.setContentDescription("Select all CPU frequencies");
        all.addView(allUsage, new LinearLayout.LayoutParams(dp(86), -2));
        all.addView(allFreq, new LinearLayout.LayoutParams(dp(98), -2));
        add(table, all);
        CheckBox[] usage = new CheckBox[count], freq = new CheckBox[count];
        for (int i = 0; i < count; i++) {
            LinearLayout line = row();
            line.addView(text("Core " + i, 13, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1f));
            usage[i] = check("", draft.elements[CustomOverlayLayout.CORE_USAGE_START + i].enabled);
            freq[i] = check("", draft.elements[CustomOverlayLayout.CORE_FREQ_START + i].enabled);
            usage[i].setEnabled(!usage[i].isChecked()); freq[i].setEnabled(!freq[i].isChecked());
            usage[i].setContentDescription("Core " + i + " usage");
            freq[i].setContentDescription("Core " + i + " frequency");
            line.addView(usage[i], new LinearLayout.LayoutParams(dp(86), -2));
            line.addView(freq[i], new LinearLayout.LayoutParams(dp(98), -2));
            View divider = new View(activity);
            divider.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff374658);
            table.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
            line.setMinimumHeight(dp(44));
            table.addView(line, new LinearLayout.LayoutParams(-1, -2));
        }
        Button apply = action("Add selected");
        apply.setPadding(dp(16), 0, dp(16), 0);
        Runnable dismiss = BuilderDetailDialog.selection(activity, "Per-core CPU metrics",
                body, apply, Math.min(680, 220 + count * 48));
        final boolean[] updatingAll = {false};
        Runnable refresh = () -> {
            int selectedCount = 0, availableUsage = 0, availableFreq = 0, checkedUsage = 0, checkedFreq = 0;
            for (int i = 0; i < count; i++) {
                if (usage[i].isEnabled()) { availableUsage++; if (usage[i].isChecked()) checkedUsage++; }
                if (freq[i].isEnabled()) { availableFreq++; if (freq[i].isChecked()) checkedFreq++; }
            }
            selectedCount = checkedUsage + checkedFreq;
            updatingAll[0] = true;
            allUsage.setEnabled(availableUsage > 0); allFreq.setEnabled(availableFreq > 0);
            allUsage.setChecked(availableUsage > 0 && checkedUsage == availableUsage);
            allFreq.setChecked(availableFreq > 0 && checkedFreq == availableFreq);
            updatingAll[0] = false;
            apply.setEnabled(selectedCount > 0);
            apply.setAlpha(selectedCount > 0 ? 1f : .45f);
            apply.setText("Add selected (" + selectedCount + ")");
        };
        for (int i = 0; i < count; i++) {
            usage[i].setOnCheckedChangeListener((b, v) -> { if (!updatingAll[0]) refresh.run(); });
            freq[i].setOnCheckedChangeListener((b, v) -> { if (!updatingAll[0]) refresh.run(); });
        }
        allUsage.setOnCheckedChangeListener((b, v) -> {
            if (updatingAll[0]) return;
            updatingAll[0] = true;
            for (CheckBox box : usage) if (box.isEnabled()) box.setChecked(v);
            updatingAll[0] = false; refresh.run();
        });
        allFreq.setOnCheckedChangeListener((b, v) -> {
            if (updatingAll[0]) return;
            updatingAll[0] = true;
            for (CheckBox box : freq) if (box.isEnabled()) box.setChecked(v);
            updatingAll[0] = false; refresh.run();
        });
        apply.setOnClickListener(v -> {
            boolean[] u = new boolean[count], f = new boolean[count];
            for (int i = 0; i < count; i++) {
                u[i] = usage[i].isEnabled() && usage[i].isChecked();
                f[i] = freq[i].isEnabled() && freq[i].isChecked();
            }
            history.end();
            int first = draft.addCoreMetrics(u, f);
            if (first < 0) {
                Toast.makeText(activity, "Not enough free workspace for this batch. Move elements or select fewer cores.", Toast.LENGTH_LONG).show();
                return;
            }
            selected = first;
            java.util.Arrays.fill(syncElements, false);
            groupScale = null;
            dismiss.run();
            showTab(true);
            syncControls();
        });
        refresh.run();
    }

    private static int groupOrder(String group) {
        switch (group) {
            case "Metrics": return 0;
            case "Graphics & system": return 1;
            case "Text & background": return 2;
            case "Shapes & dividers": return 3;
            case "Metric icons": return 4;
            default: return 5;
        }
    }

    private BuilderDetailDialog.Item elementChoice(int id, String title) {
        final int blue = 0xff6caeff, amber = 0xfff6c35b, green = 0xff65d6a5,
                red = 0xfff08091, purple = 0xffb69aef;
        int[] icons = {R.drawable.ic_metric_bolt, R.drawable.ic_metric_temp, R.drawable.ic_builder_clock,
                R.drawable.ic_metric_cpu, R.drawable.ic_metric_gpu, R.drawable.ic_metric_ram,
                R.drawable.ic_builder_clock, R.drawable.ic_builder_frequency};
        int[] colors = {amber, red, amber, green, green, blue, purple, purple};
        String[] descriptions = {"Frames per second", "Battery temperature", "Time per frame",
                "Processor utilization", "Graphics utilization", "Memory utilization",
                "Processor clock speed", "Graphics clock speed"};
        if (CustomOverlayLayout.isResolution(id)) {
            boolean surface = id == CustomOverlayLayout.SURFACE_RESOLUTION;
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title,
                    surface ? "Experimental game buffer after upscaling. Requires Root, Shizuku or Wireless ADB. N/A if unverified."
                            : "Current Android pixel dimensions of the display showing the overlay",
                    (surface ? "RES " : "DISP ") + CustomOverlayLayout.previewValue(id),
                    R.drawable.ic_builder_frequency, blue, false);
        }
        if (id == CustomOverlayLayout.SESSION_DURATION)
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title,
                    "Elapsed recording time; expands to hours when needed",
                    CustomOverlayLayout.previewValue(id), R.drawable.ic_builder_clock, blue, false);
        if (id == CustomOverlayLayout.SCREEN_REFRESH_RATE)
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title,
                    "Refresh rate reported by Android for the overlay display; not game FPS",
                    CustomOverlayLayout.previewValue(id), R.drawable.ic_builder_frequency, blue, false);
        if (id == CustomOverlayLayout.NETWORK_LATENCY)
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title,
                    "Internet echo or TCP latency (Cloudflare/Google); ~ means stale, not game server ping", "24 ms",
                    R.drawable.ic_builder_clock, blue, false);
        if (id == -6 || CustomOverlayLayout.isCoreMetric(id))
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title,
                    id == -6 ? "Choose usage and frequency for each CPU core" : "Individual CPU core reading",
                    id == -6 ? "" : CustomOverlayLayout.previewValue(id), R.drawable.ic_metric_cpu, green, false);
        if (id >= 0 && id < CustomOverlayLayout.GRAPH)
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title, descriptions[id],
                    CustomOverlayLayout.PREVIEW[id], icons[id], colors[id], false);
        if (id == CustomOverlayLayout.SOC_TEMP)
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title,
                    "Dedicated SoC sensor or estimated CPU/GPU hotspot (~)", CustomOverlayLayout.previewValue(id),
                    R.drawable.ic_metric_temp, red, false);
        if (id == CustomOverlayLayout.CPU_TEMP || id == CustomOverlayLayout.GPU_TEMP)
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title, "Device thermal sensor (when available)",
                    CustomOverlayLayout.previewValue(id), R.drawable.ic_metric_temp, red, false);
        if (id == CustomOverlayLayout.CHARGING_STATUS)
            return new BuilderDetailDialog.Item(id, "Graphics & system", "System", title,
                    "Live battery charging state with optional imported icon", "Charging", R.drawable.ic_metric_bolt, green, false);
        if (id == CustomOverlayLayout.BATTERY_LEVEL)
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title,
                    "Remaining battery percentage", CustomOverlayLayout.previewValue(id),
                    R.drawable.ic_metric_bolt, green, false);
        if (id == CustomOverlayLayout.BATTERY_CURRENT)
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title,
                    "Live battery current in mA; negative discharging, positive charging", CustomOverlayLayout.previewValue(id),
                    R.drawable.ic_metric_bolt, green, false);
        if (id == CustomOverlayLayout.POWER)
            return new BuilderDetailDialog.Item(id, "Metrics", "Metrics", title,
                    "Live battery power in watts", CustomOverlayLayout.previewValue(id),
                    R.drawable.ic_metric_bolt, green, false);
        if (id == CustomOverlayLayout.GRAPH)
            return new BuilderDetailDialog.Item(id, "Graphics & system", "System", title,
                    "Live frame-time history", "", R.drawable.ic_compare_charts, red, false);
        if (id == CustomOverlayLayout.RECORDING_STATUS)
            return new BuilderDetailDialog.Item(id, "Graphics & system", "System", title,
                    "Automatic recording indicator with optional custom icon", "", R.drawable.ic_builder_dot, red, false);
        if (id == CustomOverlayLayout.THERMAL_ICON)
            return new BuilderDetailDialog.Item(id, "Graphics & system", "System", title,
                    "Automatic thermal warning", "", R.drawable.ic_metric_temp, blue, false);
        if (id == CustomOverlayLayout.CUSTOM_FRAME)
            return new BuilderDetailDialog.Item(id, "Text & background", "System", title,
                    "Independent transparent frame image", "", R.drawable.ic_builder_image, blue, false);
        if (id == CustomOverlayLayout.BACKGROUND)
            return new BuilderDetailDialog.Item(id, "Text & background", "System", title,
                    "Solid color or custom image", "", R.drawable.ic_builder_image, blue, false);
        if (id == -2 || CustomOverlayLayout.isTextLabel(id))
            return new BuilderDetailDialog.Item(id, "Text & background", "System", title,
                    "Editable text", "Aa", R.drawable.ic_builder_text, purple, false);
        if (id <= -3 || CustomOverlayLayout.isDecoration(id)) {
            int kind = id <= -3 ? -id - 2 : draft.elements[id].decoration;
            int icon = kind == CustomOverlayLayout.DOT ? R.drawable.ic_builder_dot
                    : kind == CustomOverlayLayout.VERTICAL_LINE ? R.drawable.ic_builder_vertical
                    : R.drawable.ic_builder_horizontal;
            return new BuilderDetailDialog.Item(id, "Shapes & dividers", "Lines", title,
                    "Decorative separator", "", icon, blue, false);
        }
        if (id == -1 || CustomOverlayLayout.isImportedIcon(id))
            return new BuilderDetailDialog.Item(id, "Custom icons", "Custom", title,
                    id == -1 ? "Choose an image from your device" : "Imported image",
                    "", R.drawable.ic_builder_image, purple, false);
        int index = id - CustomOverlayLayout.ICON_START;
        if (index >= 0 && index < icons.length)
            return new BuilderDetailDialog.Item(id, "Metric icons", "Icons", title,
                    descriptions[index], "", icons[index], colors[index], false);
        return new BuilderDetailDialog.Item(id, "Graphics & system", "System", title, "", "",
                R.drawable.ic_builder_image, blue, false);
    }

    private void changeRecordingOpacity(int percent) {
        if (updating || !CustomOverlayLayout.isStatus(selected)) return;
        current().opacity = Math.round(CustomOverlayLayout.clamp(percent, 0, 100) * 255f / 100f);
        syncControls();
    }

    private void chooseRecordingIcon() {
        if (!CustomOverlayLayout.isStatus(selected) || !current().enabled) return;
        CustomOverlayLayout target = draft;
        CustomOverlayLayout.Element indicator = current();
        boolean charging = selected == CustomOverlayLayout.CHARGING_STATUS;
        BuilderDetailDialog.choose(activity, charging ? "Charging status icon" : "Recording status icon", java.util.Arrays.asList(
                backgroundChoice(0, charging ? "Default text" : "Default dot", charging ? "Show battery charging state as text" : "Use the circular status indicator", R.drawable.ic_builder_dot),
                backgroundChoice(1, "Import image", "Keep original colors or adjust each state's hue and color", R.drawable.ic_builder_image)),
                false, which -> {
                    if (!editorOpen || draft != target || !CustomOverlayLayout.isStatus(selected)
                            || current() != indicator || !indicator.enabled) return;
                    if (which == 0) {
                        history.end();
                        indicator.imageData = "";
                        syncControls();
                    } else activity.pickOverlayIcon(data -> {
                        if (!editorOpen || draft != target || !CustomOverlayLayout.isStatus(selected)
                                || current() != indicator || !indicator.enabled) return;
                        if (data == null || data.isEmpty() || data.length() > CustomOverlayLayout.MAX_ICON_DATA) return;
                        history.end();
                        indicator.imageData = data;
                        indicator.recordingHue = indicator.idleHue = 0;
                        indicator.colorizeRecording = indicator.colorizeIdle = false;
                        syncControls();
                    });
                });
    }

    private void changeStatusColorize(boolean recording, boolean value) {
        if (updating || !CustomOverlayLayout.isStatus(selected) || current().imageData.isEmpty()) return;
        history.end();
        if (recording) current().colorizeRecording = value;
        else current().colorizeIdle = value;
        syncControls();
    }

    private void chooseRecordingColor(boolean recording) {
        if (!CustomOverlayLayout.isStatus(selected) || !current().enabled) return;
        CustomOverlayLayout target = draft;
        CustomOverlayLayout.Element indicator = current();
        boolean charging = selected == CustomOverlayLayout.CHARGING_STATUS;
        activity.showCustomColorPicker(recording ? (charging ? "Charging color" : "Recording color") : (charging ? "Discharging color" : "Idle color"),
                indicator.statusColor(recording), color -> {
                    if (!editorOpen || draft != target || !CustomOverlayLayout.isStatus(selected)
                            || current() != indicator || !indicator.enabled) return;
                    history.end();
                    if (recording) {
                        indicator.recordingColor = color | 0xff000000;
                        if (!indicator.imageData.isEmpty()) indicator.colorizeRecording = true;
                    } else {
                        indicator.idleColor = color | 0xff000000;
                        if (!indicator.imageData.isEmpty()) indicator.colorizeIdle = true;
                    }
                    syncControls();
                });
    }

    private void importFrame() {
        CustomOverlayLayout target = draft;
        activity.pickOverlayBackground(data -> {
            if (!editorOpen || draft != target) return;
            history.end();
            if (!target.importFrame(data)) return;
            selected = CustomOverlayLayout.CUSTOM_FRAME;
            moveBackground = false;
            showTab(true);
            syncControls();
            enterFreeFrameMode();
        });
    }

    private void enterFreeFrameMode() {
        if (selected != CustomOverlayLayout.CUSTOM_FRAME || !current().enabled) return;
        history.end();
        if (current().imageFit != CustomOverlayLayout.IMAGE_FREE) preview.initializeFreeFrameSize(current());
        current().imageFit = CustomOverlayLayout.IMAGE_FREE;
        moveFrame = true;
        moveBackground = false;
        panMode = false;
        preview.setPanMode(false);
        syncControls();
    }

    private android.widget.SeekBar frameOpacitySlider(TextView value) {
        LinearLayout row = row();
        row.addView(text("Opacity", 13, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(value);
        add(frameControls, row);
        android.widget.SeekBar bar = new android.widget.SeekBar(activity);
        bar.setMin(0);
        bar.setMax(100);
        styleCanvasSlider(bar);
        bar.setContentDescription("Frame opacity");
        frameControls.addView(bar, new LinearLayout.LayoutParams(-1, dp(34)));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar seek, int progress, boolean fromUser) {
                if (updating || !fromUser || selected != CustomOverlayLayout.CUSTOM_FRAME) return;
                CustomOverlayLayout.Element e = current();
                e.opacity = Math.round(progress * 255f / 100f);
                draft.constrain(e);
                syncControls();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar seek) { history.begin(seek); }
            @Override public void onStopTrackingTouch(android.widget.SeekBar seek) { history.end(seek); }
        });
        return bar;
    }

    private void importImage() {
        if (draft.freeImportSlot() < 0) {
            Toast.makeText(activity, "Up to five imported icons per layout", Toast.LENGTH_SHORT).show();
            return;
        }
        CustomOverlayLayout target = draft;
        activity.pickOverlayIcon(data -> {
            if (!editorOpen || draft != target) return;
            history.end();
            int id = target.importIcon(data);
            if (id < 0) return;
            selected = id;
            showTab(true);
            syncControls();
        });
    }

    private void changeScale(int percent) {
        if (draft.groupMember(syncElements, selected)) {
            if (groupScale == null || !groupScale.matches(draft, syncElements, selected))
                groupScale = new CustomOverlayLayout.GroupScale(draft, syncElements, selected);
            draft.scaleGroup(groupScale, percent);
        } else {
            groupScale = null;
            draft.scaleElement(selected, percent);
        }
    }

    private void chooseSyncElements() {
        boolean[] pending = new boolean[CustomOverlayLayout.COUNT];
        for (int i = 0; i < pending.length; i++)
            pending[i] = draft.elements[i].enabled && (syncElements[i] || i == selected);
        chooseSyncElements(pending);
    }

    private void applySyncSelection(boolean[] pending) {
        java.util.Arrays.fill(syncElements, false);
        int count = 0, first = -1;
        for (int id = 0; id < pending.length; id++) if (draft.groupMember(pending, id)) {
            syncElements[id] = true;
            count++;
            if (first < 0) first = id;
        }
        if (count > 0 && !syncElements[selected]) selected = first;
        if (count <= 1) java.util.Arrays.fill(syncElements, false);
        groupScale = null;
        history.end();
        syncControls();
    }

    private void chooseSyncElements(boolean[] pending) {
        java.util.ArrayList<Integer> ids = new java.util.ArrayList<>();
        for (int i = 0; i < draft.elements.length; i++) {
            if (!draft.elements[i].enabled || (i == CustomOverlayLayout.BACKGROUND && draft.backgroundFollowsFrame())) continue;
            ids.add(i);
        }
        if (ids.isEmpty()) return;
        LinearLayout popupBody = column();
        popupBody.setPadding(dp(10), dp(8), dp(10), dp(14));
        popupBody.setBackground(surface(activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff19212d,
                activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff465464, activity.isMaterialUi() ? 20 : 12));
        LinearLayout heading = row();
        TextView title = activity.text("Sync move / scale", 13, true, Color.WHITE);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        Button all = subtleAction("Select all");
        heading.addView(all, new LinearLayout.LayoutParams(-2, dp(32)));
        add(popupBody, heading);
        Button fromScreen = subtleAction("Select from screen  ›");
        fromScreen.setTextColor(activity.getAppAccentColor());
        add(popupBody, fromScreen);

        // Anchor below the fixed preview, not the scrolling selection button.
        // Limit the list to the actual available space so the canvas stays visible.
        android.graphics.Rect visible = new android.graphics.Rect();
        preview.getWindowVisibleDisplayFrame(visible);
        int[] location = new int[2];
        preview.getLocationOnScreen(location);
        int previewBottom = location[1] + preview.getHeight();
        boolean split = workspace.getOrientation() == LinearLayout.HORIZONTAL;
        int available = split ? inspector.getHeight() : visible.bottom - previewBottom - dp(22);
        int width = Math.max(1, Math.min(preview.getWidth(), dp(300)));
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(false);
        LinearLayout rows = column();
        scroll.addView(rows, new ScrollView.LayoutParams(-1, -2));
        popupBody.addView(scroll, new LinearLayout.LayoutParams(-1, 0));
        CheckBox[] boxes = new CheckBox[ids.size()];
        Runnable refresh = () -> {
            boolean selectedAll = true;
            for (int id : ids) selectedAll &= pending[id];
            all.setText(selectedAll ? "Deselect all" : "Select all");
            preview.setSyncPreview(pending);
        };
        for (int j = 0; j < ids.size(); j++) {
            final int id = ids.get(j);
            CheckBox box = check(draft.elementName(id), pending[id]);
            box.setTextSize(13);
            box.setMinHeight(0);
            box.setMinimumHeight(0);
            box.setSingleLine(true);
            box.setEllipsize(android.text.TextUtils.TruncateAt.END);
            boxes[j] = box;
            rows.addView(box, new LinearLayout.LayoutParams(-1, dp(36)));
            box.setOnCheckedChangeListener((button, on) -> {
                pending[id] = on;
                refresh.run();
            });
        }
        all.setOnClickListener(v -> {
            boolean selectedAll = true;
            for (int id : ids) selectedAll &= pending[id];
            for (CheckBox box : boxes) box.setChecked(!selectedAll);
            refresh.run();
        });
        LinearLayout footer = row();
        Button cancel = subtleAction("Cancel"), apply = action("Apply");
        apply.setMinHeight(dp(40));
        apply.setMinimumHeight(dp(40));
        footer.addView(cancel, new LinearLayout.LayoutParams(0, dp(40), 1f));
        LinearLayout.LayoutParams applyParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
        applyParams.setMarginStart(dp(8));
        footer.addView(apply, applyParams);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(-1, -2);
        footerParams.topMargin = dp(8);
        popupBody.addView(footer, footerParams);

        // Measure real header/footer/padding before allocating the scroll area.
        // Give the popup an explicit height; a wrap-content dropdown can be clipped
        // by the editor window near the navigation bar.
        popupBody.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int chrome = popupBody.getMeasuredHeight();
        int minimum = Math.min(dp(72), ids.size() * dp(36));
        int maxHeight = Math.max(1, visible.height() - dp(24));
        int listHeight = Math.min(Math.min(ids.size() * dp(36), dp(216)),
                Math.max(minimum, available - chrome));
        listHeight = Math.max(0, Math.min(listHeight, maxHeight - chrome));
        int popupHeight = chrome + listHeight;
        scroll.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));
        // Only overlap the bottom edge of the preview if the viewport is too short
        // for even a small scroll area and the full action row.
        int yOffset = dp(6) - Math.max(0, popupHeight - available);
        android.widget.PopupWindow popup = new android.widget.PopupWindow(popupBody,
                width, popupHeight, true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setElevation(dp(8));
        popup.setInputMethodMode(android.widget.PopupWindow.INPUT_METHOD_NOT_NEEDED);
        popup.setOnDismissListener(() -> preview.setSyncPreview(null));
        cancel.setOnClickListener(v -> popup.dismiss());
        fromScreen.setOnClickListener(v -> {
            popup.dismiss();
            selectSyncFromScreen(pending, ids);
        });
        apply.setOnClickListener(v -> {
            popup.dismiss();
            applySyncSelection(pending);
        });
        if (listHeight < minimum) {
            // Very short window: scroll the entire menu, including its actions.
            popupBody.removeView(scroll);
            scroll.removeView(rows);
            popupBody.addView(rows, popupBody.indexOfChild(footer), new LinearLayout.LayoutParams(-1, -2));
            WindowLayout.showMenu(popup, preview, dp(4));
        } else if (split) {
            WindowLayout.dismissOnResize(popup, inspector);
            popup.showAsDropDown(inspector, (inspector.getWidth() - width) / 2,
                    -(inspector.getHeight() + popupHeight) / 2, Gravity.LEFT);
        } else {
            WindowLayout.dismissOnResize(popup, preview);
            popup.showAsDropDown(preview, (preview.getWidth() - width) / 2, yOffset, Gravity.LEFT);
        }
        refresh.run();
    }

    private void selectSyncFromScreen(boolean[] pending, java.util.List<Integer> ids) {
        if (!(preview.getParent() instanceof LinearLayout) || cancelScreenSelection != null) return;
        LinearLayout shell = (LinearLayout) preview.getParent();
        int index = shell.indexOfChild(preview);
        View tools = shell.getChildAt(index + 1);
        // Hide editing actions during selection, retaining zoom/fit/pan only.
        java.util.ArrayList<View> hidden = new java.util.ArrayList<>();
        java.util.ArrayList<Integer> visibility = new java.util.ArrayList<>();
        for (int i = 0; i < shell.getChildCount(); i++) {
            View child = shell.getChildAt(i);
            if (child == preview || child == tools) continue;
            hidden.add(child); visibility.add(child.getVisibility());
            child.setVisibility(View.GONE);
        }
        for (View child : new View[]{undoButton, redoButton}) {
            hidden.add(child); visibility.add(child.getVisibility()); child.setVisibility(View.INVISIBLE);
        }
        boolean previousPan = panMode;
        panMode = false;
        preview.setPanMode(false);
        refreshTools();

        LinearLayout panel = column();
        panel.setPadding(dp(12), dp(12), dp(12), dp(12));
        panel.setBackground(surface(activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff19212d,
                activity.isMaterialUi() ? 0 : 0xff465464, 20));
        TextView countText = activity.text("", 16, true, Color.WHITE);
        add(panel, countText);
        add(panel, text("Tap elements to select or deselect. Use zoom and Pan to reach small elements. Turn Pan off to select.", 12, MUTED));
        Button all = subtleAction("Select all"), list = subtleAction("Select from list");
        LinearLayout actions = row();
        LinearLayout.LayoutParams allParams = new LinearLayout.LayoutParams(0, dp(44), 1f);
        allParams.setMarginEnd(dp(6));
        actions.addView(all, allParams);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(0, dp(44), 1f);
        listParams.setMarginStart(dp(6));
        actions.addView(list, listParams);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
        actionsParams.topMargin = dp(12);
        panel.addView(actions, actionsParams);
        Button cancel = subtleAction("Cancel"), apply = action("Apply");
        LinearLayout footer = row();
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(0, dp(44), 1f);
        cancelParams.setMarginEnd(dp(6));
        footer.addView(cancel, cancelParams);
        LinearLayout.LayoutParams applyParams = new LinearLayout.LayoutParams(0, dp(44), 1f);
        applyParams.setMarginStart(dp(6));
        footer.addView(apply, applyParams);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(-1, -2);
        footerParams.topMargin = dp(12);
        panel.addView(footer, footerParams);
        ScrollView selection = WindowLayout.scroll(panel);
        editorControls.setVisibility(View.GONE);
        inspector.addView(selection, new android.widget.FrameLayout.LayoutParams(-1, -1));

        Runnable refresh = () -> {
            int count = 0;
            for (int id : ids) if (pending[id]) count++;
            countText.setText(count + (count == 1 ? " element selected" : " elements selected"));
            all.setText(count == ids.size() ? "Deselect all" : "Select all");
            preview.setSyncPreview(pending);
        };
        Runnable finish = () -> {
            preview.setSyncScreenSelection(null);
            preview.setSyncPreview(null);
            inspector.removeView(selection);
            editorControls.setVisibility(View.VISIBLE);
            for (int i = 0; i < hidden.size(); i++) hidden.get(i).setVisibility(visibility.get(i));
            panMode = previousPan;
            preview.setPanMode(previousPan);
            cancelScreenSelection = null;
            refreshTools();
        };
        cancelScreenSelection = finish;
        cancel.setOnClickListener(v -> finish.run());
        list.setOnClickListener(v -> { finish.run(); chooseSyncElements(pending); });
        apply.setOnClickListener(v -> { finish.run(); applySyncSelection(pending); });
        all.setOnClickListener(v -> {
            boolean allSelected = true;
            for (int id : ids) allSelected &= pending[id];
            for (int id : ids) pending[id] = !allSelected;
            refresh.run();
        });
        preview.setSyncScreenSelection(id -> {
            if (!ids.contains(id)) return;
            pending[id] = !pending[id];
            refresh.run();
        });
        refresh.run();
    }

    private boolean supportsElementOpacity() {
        return selected != CustomOverlayLayout.BACKGROUND && selected != CustomOverlayLayout.CUSTOM_FRAME
                && !CustomOverlayLayout.isStatus(selected) && selected != CustomOverlayLayout.THERMAL_ICON
                && !CustomOverlayLayout.isImportedIcon(selected);
    }

    private void changeElementOpacity(int percent) {
        if (updating || !current().enabled || !supportsElementOpacity()) return;
        percent = CustomOverlayLayout.clamp(percent, 0, 100);
        current().opacity = Math.round(percent * 255f / 100f);
        boolean previous = updating;
        updating = true;
        elementOpacity.setProgress(percent);
        elementOpacityValue.setText(percent + "%");
        updating = previous;
        refreshColor();
        redraw();
    }

    private int elementColor() {
        return current().color(draft.accentColor, draft.textColor);
    }

    private void refreshColor() {
        boolean original = CustomOverlayLayout.isImportedIcon(selected) && current().customColor == null;
        GradientDrawable swatch = new GradientDrawable();
        swatch.setColor(original ? (activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : 0xff374658) : elementColor() | 0xff000000);
        swatch.setCornerRadius(dp(4));
        swatch.setStroke(dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : 0xff637083);
        colorSwatch.setBackground(swatch);
        colorValue.setText(original ? "Original  ›" : String.format(java.util.Locale.US,
                "#%06X  ›", elementColor() & 0xffffff));
    }

    private void chooseColor() {
        if (!current().enabled) return;
        CustomOverlayLayout.Element target = current();
        boolean imported = CustomOverlayLayout.isImportedIcon(selected);
        boolean background = selected == CustomOverlayLayout.BACKGROUND;
        java.util.List<BuilderDetailDialog.Item> choices = new java.util.ArrayList<>();
        choices.add(new BuilderDetailDialog.Item(0, "Color source", "All", "Custom color",
                "Choose a color or enter a hex value", "", R.drawable.ic_builder_palette,
                activity.getAppAccentColor(), false));
        if (background) {
            choices.add(colorChoice(1, "Default background color", "Restore the default dark background", 0xff141920));
        } else if (imported) {
            choices.add(new BuilderDetailDialog.Item(1, "Color source", "All", "Original image colors",
                    "Remove the color tint", "", R.drawable.ic_builder_image, 0xffb69aef, false));
        } else {
            choices.add(colorChoice(1, "Layout text color", "Use the layout's text color", draft.textColor));
            choices.add(colorChoice(2, "Layout accent color", "Use the layout's accent color", draft.accentColor));
        }
        java.util.LinkedHashMap<Integer, String> colors = existingColors();
        java.util.ArrayList<Integer> palette = new java.util.ArrayList<>(colors.keySet());
        for (int i = 0; i < palette.size(); i++) {
            int color = palette.get(i);
            choices.add(new BuilderDetailDialog.Item(100 + i, "Colors in this layout", "All",
                    String.format(java.util.Locale.US, "#%06X", color & 0xffffff),
                    colors.get(color), "", 0, color, true));
        }
        BuilderDetailDialog.choose(activity, "Element color", choices, false, which -> {
                    if (which == 0) {
                        activity.showCustomColorPicker("Element color", elementColor() | 0xff000000, color -> {
                            history.end();
                            target.customColor = color | 0xff000000;
                            syncControls();
                        });
                    } else if (which >= 100) {
                        history.end();
                        target.customColor = palette.get(which - 100);
                        syncControls();
                    } else {
                        history.end();
                        target.customColor = background ? Integer.valueOf(0xff141920) : null;
                        target.accent = !imported && !background && which == 2;
                        syncControls();
                    }
                });
    }

    private java.util.LinkedHashMap<Integer, String> existingColors() {
        java.util.LinkedHashMap<Integer, String> colors = new java.util.LinkedHashMap<>();
        for (int i = 0; i < draft.elements.length; i++) {
            CustomOverlayLayout.Element e = draft.elements[i];
            if (!e.enabled || i == CustomOverlayLayout.CUSTOM_FRAME || i == CustomOverlayLayout.THERMAL_ICON
                    || (i == CustomOverlayLayout.BACKGROUND && draft.hasBackgroundImage())
                    || (CustomOverlayLayout.isImportedIcon(i) && e.customColor == null)) continue;
            if (CustomOverlayLayout.isStatus(i)) {
                if (e.imageData.isEmpty() || e.colorizeRecording) colors.putIfAbsent(e.recordingColor | 0xff000000, "Recording status");
                if (e.imageData.isEmpty() || e.colorizeIdle) colors.putIfAbsent(e.idleColor | 0xff000000, "Idle status");
            } else {
                colors.putIfAbsent(e.color(draft.accentColor, draft.textColor) | 0xff000000, draft.elementName(i));
            }
        }
        return colors;
    }

    private BuilderDetailDialog.Item colorChoice(int id, String title, String detail, int color) {
        return new BuilderDetailDialog.Item(id, "Color source", "All", title, detail,
                String.format(java.util.Locale.US, "#%06X", color & 0xffffff), 0, color, true);
    }

    private void updateLabelBounds() {
        if (!CustomOverlayLayout.isTextLabel(selected) || current().icon) return;
        CustomOverlayLayout.Element item = current();
        int fontStyle = item.bold
                ? (item.italic ? android.graphics.Typeface.BOLD_ITALIC : android.graphics.Typeface.BOLD)
                : (item.italic ? android.graphics.Typeface.ITALIC : android.graphics.Typeface.NORMAL);
        labelMeasure.setTypeface(android.graphics.Typeface.create(previewFont, fontStyle));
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
        if (selected == CustomOverlayLayout.GRAPH) refreshGraphSizeControls();
        if (selected == CustomOverlayLayout.BACKGROUND) refreshBackgroundDimensions();
        updating = wasUpdating;
    }

    private static boolean supportsPrefix(int id) {
        return CustomOverlayLayout.isResolution(id)
                || id == CustomOverlayLayout.SESSION_DURATION || id == CustomOverlayLayout.SCREEN_REFRESH_RATE || id == CustomOverlayLayout.NETWORK_LATENCY || CustomOverlayLayout.isCoreMetric(id) || id == CustomOverlayLayout.CPU || id == CustomOverlayLayout.GPU
                || id == CustomOverlayLayout.RAM || id == CustomOverlayLayout.CPU_FREQ
                || id == CustomOverlayLayout.GPU_FREQ || id == CustomOverlayLayout.POWER
                || id == CustomOverlayLayout.BATTERY_CURRENT
                || id == CustomOverlayLayout.CPU_TEMP || id == CustomOverlayLayout.GPU_TEMP || id == CustomOverlayLayout.SOC_TEMP;
    }

    private void syncControls() {
        updating = true;
        canvasW.setText(String.valueOf(draft.width)); canvasH.setText(String.valueOf(draft.height));
        widthSlider.setProgress(draft.width);
        heightSlider.setProgress(draft.height);
        touchXSlider.setMax(CustomOverlayLayout.MAX_SIDE - draft.width);
        touchYSlider.setMax(CustomOverlayLayout.MAX_SIDE - draft.height);
        touchXSlider.setProgress(draft.touchX); touchXValue.setText(String.valueOf(draft.touchX));
        touchYSlider.setProgress(draft.touchY); touchYValue.setText(String.valueOf(draft.touchY));
        defaultOutline.setChecked(draft.showDefaultOutline);
        statusOutline.setChecked(draft.recordingStatusBorder);
        statusOutline.setEnabled(draft.showDefaultOutline);
        statusOutline.setAlpha(draft.showDefaultOutline ? 1f : .45f);
        canvasFrameAction.setText(draft.elements[CustomOverlayLayout.CUSTOM_FRAME].enabled ? "Edit frame" : "Import frame");
        CustomOverlayLayout.Element e = current();
        if (!syncElements[selected] || !draft.groupMember(syncElements, selected)) java.util.Arrays.fill(syncElements, false);
        int groupCount = 0;
        for (int i = 0; i < syncElements.length; i++) if (draft.groupMember(syncElements, i)) groupCount++;
        if (groupCount <= 1) groupScale = null;
        syncSelection.setText(groupCount > 1 ? "Sync move / scale · " + groupCount + " selected" : "Sync move / scale");
        boolean visible = e.enabled;
        boolean background = selected == CustomOverlayLayout.BACKGROUND;
        boolean frame = selected == CustomOverlayLayout.CUSTOM_FRAME;
        boolean status = CustomOverlayLayout.isStatus(selected);
        recordingControls.setVisibility(status ? View.VISIBLE : View.GONE);
        if (status) {
            boolean charge = selected == CustomOverlayLayout.CHARGING_STATUS;
            activeStatusHeading.setText(charge ? "Charging appearance" : "Recording appearance");
            idleStatusHeading.setText(charge ? "Discharging appearance" : "Idle appearance");
            colorizeRecording.setText(charge ? "Colorize charging icon" : "Colorize recording icon");
            colorizeIdle.setText(charge ? "Colorize discharging icon" : "Colorize idle icon");
            hideIdle.setText(charge ? "Hide when not charging" : "Hide when idle");
            previewRecordingToggle.setText(charge ? "Preview charging" : "Preview recording");
            setIllustratedLabel(recordingIcon, e.imageData.isEmpty() ? (charge ? "Icon: Default text  ›" : "Icon: Default dot  ›") : "Icon: Imported image  ›",
                    e.imageData.isEmpty() ? R.drawable.ic_builder_dot : R.drawable.ic_builder_image, MUTED);
            setIllustratedLabel(recordingColorButton, String.format(java.util.Locale.US, charge ? "Charging color: #%06X  ›" : "Recording color: #%06X  ›",
                    e.recordingColor & 0xffffff), R.drawable.ic_builder_palette, e.recordingColor);
            setIllustratedLabel(idleColorButton, String.format(java.util.Locale.US, charge ? "Discharging color: #%06X  ›" : "Idle color: #%06X  ›",
                    e.idleColor & 0xffffff), R.drawable.ic_builder_palette, e.idleColor);
            boolean importedStatus = !e.imageData.isEmpty();
            colorizeRecording.setVisibility(importedStatus ? View.VISIBLE : View.GONE);
            colorizeIdle.setVisibility(importedStatus ? View.VISIBLE : View.GONE);
            colorizeRecording.setChecked(e.colorizeRecording);
            colorizeIdle.setChecked(e.colorizeIdle);
            recordingHue.setVisible(importedStatus && !e.colorizeRecording);
            idleHue.setVisible(importedStatus && !e.colorizeIdle);
            recordingColorButton.setVisibility(!importedStatus || e.colorizeRecording ? View.VISIBLE : View.GONE);
            idleColorButton.setVisibility(!importedStatus || e.colorizeIdle ? View.VISIBLE : View.GONE);
            recordingHue.refresh(e.recordingHue);
            idleHue.refresh(e.idleHue);
            hideIdle.setChecked(e.hideWhenIdle);
            previewRecordingToggle.setChecked(charge ? previewCharging : previewRecording);
            int percent = Math.round(e.opacity * 100f / 255f);
            recordingOpacity.setProgress(percent); recordingOpacityValue.setText(percent + "%");
        }
        frameControls.setVisibility(frame ? View.VISIBLE : View.GONE);
        if (frame) {
            frameHue.refresh(e.imageHue);
            int percent = Math.round(e.opacity * 100f / 255f);
            frameOpacity.setProgress(percent); frameOpacityValue.setText(percent + "%");
        }
        boolean fittedBackground = background && draft.backgroundFollowsFrame();
        backgroundGeometry.setVisibility(background ? View.VISIBLE : View.GONE);
        backgroundTypeRow.setVisibility(background ? View.VISIBLE : View.GONE);
        appearanceHeading.setText(background ? "Background appearance" : frame ? "Frame appearance"
                : status ? (selected == CustomOverlayLayout.CHARGING_STATUS ? "Charging status" : "Recording status") : "Appearance");
        positionControls.setVisibility(fittedBackground ? View.GONE : View.VISIBLE);
        backgroundControls.setVisibility(background ? View.VISIBLE : View.GONE);
        fitBackgroundToFrame.setVisibility(draft.hasImportedFrame() ? View.VISIBLE : View.GONE);
        fitBackgroundToFrame.setChecked(fittedBackground);
        frameFitHint.setVisibility(fittedBackground ? View.VISIBLE : View.GONE);
        backgroundDimensions.setVisibility(fittedBackground ? View.GONE : View.VISIBLE);
        backgroundRadius.setEnabled(!fittedBackground);
        backgroundRadius.setAlpha(fittedBackground ? .45f : 1f);
        boolean imageBackground = background && draft.hasBackgroundImage();
        elementColorRow.setVisibility(imageBackground || frame || status ? View.GONE : View.VISIBLE);
        elementOpacityControls.setVisibility(supportsElementOpacity() ? View.VISIBLE : View.GONE);
        if (supportsElementOpacity()) {
            int percent = Math.round(e.opacity * 100f / 255f);
            elementOpacity.setProgress(percent);
            elementOpacityValue.setText(percent + "%");
        }
        backgroundImageControls.setVisibility(imageBackground ? View.VISIBLE : View.GONE);
        backgroundType.setText(imageBackground ? "Image  ›" : "Solid color  ›");
        if (imageBackground) {
            backgroundHue.refresh(e.imageHue);
            backgroundFit.setText(IMAGE_FITS[e.imageFit] + "  ›");
        }
        refreshBackgroundMove();
        if (background) {
            int percent = Math.round(e.opacity * 100f / 255f);
            backgroundOpacity.setProgress(percent);
            backgroundOpacityValue.setText(percent + "%");
            backgroundRadius.setProgress(e.size);
            backgroundRadiusValue.setText(e.size + " dp");
        }
        elementPicker.setText(visible ? draft.elementName(selected) : "No elements");
        elementPicker.setEnabled(visible);
        remove.setEnabled(visible);
        elementControls.setVisibility(visible ? View.VISIBLE : View.GONE);
        graphSizeControls.setVisibility(selected == CustomOverlayLayout.GRAPH ? View.VISIBLE : View.GONE);
        refreshScaleControl();
        boolean line = CustomOverlayLayout.isDecoration(selected) && e.decoration != CustomOverlayLayout.DOT;
        lineControls.setVisibility(line ? View.VISIBLE : View.GONE);
        if (line) {
            boolean vertical = e.decoration == CustomOverlayLayout.VERTICAL_LINE;
            lineLength.setProgress(vertical ? e.height : e.width);
            lineThickness.setProgress(vertical ? e.width : e.height);
        }
        bold.setChecked(e.bold); italic.setChecked(e.italic);
        styleFormat(bold); styleFormat(italic);
        refreshColor();
        if (!e.label.contentEquals(label.getText())) label.setText(e.label);
        if (!e.prefix.contentEquals(prefix.getText())) prefix.setText(e.prefix);
        prefix.setVisibility(supportsPrefix(selected) ? View.VISIBLE : View.GONE);
        iconLabel.setChecked(e.icon);
        boolean isLabel = CustomOverlayLayout.isLabel(selected);
        boolean isIcon = draft.usesIcon(selected);
        iconLabel.setVisibility(isLabel && e.icon ? View.VISIBLE : View.GONE);
        label.setVisibility(CustomOverlayLayout.isTextLabel(selected) && !isIcon ? View.VISIBLE : View.GONE);
        font.setVisibility(isIcon ? View.GONE : View.VISIBLE);
        thermalNote.setVisibility(selected == CustomOverlayLayout.THERMAL_ICON ? View.VISIBLE : View.GONE);
        textControls.setVisibility(background || frame || status || selected == CustomOverlayLayout.GRAPH
                || CustomOverlayLayout.isDecoration(selected)
                || CustomOverlayLayout.isImportedIcon(selected)
                || selected == CustomOverlayLayout.THERMAL_ICON ? View.GONE : View.VISIBLE);
        updating = false;
        redraw();
    }

    private void redraw() {
        if (preview == null) return;
        if (history != null) {
            history.record(draft, selected);
            refreshTools();
        }
        preview.configure(draft, draft.accentColor, draft.textColor, draft.backgroundColor());
        preview.setRecordingStatus(previewRecording);
        preview.setPreviewCharging(previewCharging);
        preview.setSyncElements(syncElements);
        preview.edit(grid, snap, current().enabled ? selected : -1, new CustomOverlayView.EditorListener() {
            @Override public void beginDrag() { history.begin(dragGroup); }
            @Override public void endDrag() { history.end(dragGroup); }
            @Override public void changed(int i) {
                if (i != selected) {
                    selected = i;
                    showTab(true);
                    syncControls();
                } else {
                    if (i == CustomOverlayLayout.CUSTOM_FRAME || i == CustomOverlayLayout.BACKGROUND) {
                        boolean previousUpdating = updating;
                        updating = true;
                        refreshScaleControl();
                        updating = previousUpdating;
                    }
                    history.record(draft, selected);
                    refreshTools();
                }
            }
        });
    }

    private Button toolButton(String title, String description) {
        Button button = subtleAction(title);
        button.setTextColor(AppUiStyle.foreground(activity));
        button.setContentDescription(description);
        button.setTextSize(13);
        button.setPadding(0, 0, 0, 0);
        if (activity.isMaterialUi()) {
            button.setBackgroundTintList(null);
            button.setStateListAnimator(null);
            button.setElevation(0f);
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),
                    null, surface(Color.WHITE, 0, 16)));
        } else {
            button.setBackground(ripple(0xff141b25, 0, 8));
        }
        return button;
    }

    private void setZoom(float value) {
        previewZoom = Math.max(1f, Math.min(4f, value));
        if (previewZoom == 1f) {
            preview.resetPreviewZoom();
            panMode = false;
            preview.setPanMode(false);
        } else {
            preview.setPreviewZoom(previewZoom);
        }
        refreshTools();
    }

    private void refreshTools() {
        if (history == null || undoButton == null) return;
        toolEnabled(undoButton, history.canUndo());
        toolEnabled(redoButton, history.canRedo());
        boolean resizing = moveBackground || moveFrame || resizeSolid || eraseBackground;
        toolEnabled(zoomOut, previewZoom > 1f);
        toolEnabled(zoomIn, previewZoom < 4f);
        toolEnabled(panButton, resizing || previewZoom > 1f);
        toolEnabled(fitButton, true);
        fitButton.setText(previewZoom == 1f ? "Fit" : Math.round(previewZoom * 100f) + "%");
        if (!resizing && previewZoom == 1f && panMode) {
            panMode = false;
            preview.setPanMode(false);
        }
        panButton.setTextColor(panMode ? activity.getAppAccentColor() : AppUiStyle.foreground(activity));
        panButton.setSelected(panMode);
        panButton.setContentDescription("Pan preview instead of moving elements, " + (panMode ? "on" : "off"));
    }

    private static void toolEnabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : .35f);
    }

    private void restore(CustomOverlayHistory.State state) {
        if (state == null) return;
        draft = state.layout;
        groupScale = null;
        selected = state.selected;
        java.util.Arrays.fill(syncElements, false);
        selectFirstEnabled();
        name.setText(draft.name + "  ✎");
        syncControls();
    }

    private void arrow(LinearLayout row, String caption, int dx, int dy) {
        android.widget.ImageButton b = arrowButton(dx < 0 ? 270f : dx > 0 ? 90f : dy > 0 ? 180f : 0f);
        b.setContentDescription(dx < 0 ? "Move left" : dx > 0 ? "Move right" : dy < 0 ? "Move up" : "Move down");
        b.setBackground(ripple(0xff17212c, 0xff465464, 8));
        b.setImageTintList(ColorStateList.valueOf(AppUiStyle.foreground(activity)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        row.addView(b, lp);
        IntConsumer move = step -> {
            if (syncElements[selected]) draft.moveGroup(syncElements, draft.groupPositions(true), draft.groupPositions(false), dx * step, dy * step);
            else { current().x += dx * step; current().y += dy * step; draft.constrain(current()); }
            syncControls();
        };
        bindRepeatingArrow(b, () -> move.accept(1));
    }

    private void refreshGraphSizeControls() {
        CustomOverlayLayout.Element graph = current();
        graphWidthSlider.setMax(draft.maxGraphDimension(true));
        graphHeightSlider.setMax(draft.maxGraphDimension(false));
        graphWidthSlider.setProgress(graph.width);
        graphHeightSlider.setProgress(graph.height);
        graphWidthValue.setText(String.valueOf(graph.width));
        graphHeightValue.setText(String.valueOf(graph.height));
    }

    private void changeGraphDimension(boolean horizontal, int value) {
        if (updating || selected != CustomOverlayLayout.GRAPH) return;
        history.end(label);
        history.end(prefix);
        draft.resizeGraph(horizontal, value);
        refreshScaleControl();
        redraw();
    }

    private android.widget.SeekBar graphDimension(LinearLayout parent, String title, boolean horizontal) {
        TextView value = stepper(parent, title + " (dp)", delta ->
                changeGraphDimension(horizontal, (horizontal ? current().width : current().height) + delta));
        if (horizontal) graphWidthValue = value; else graphHeightValue = value;
        android.widget.SeekBar bar = new android.widget.SeekBar(activity);
        bar.setMin(1);
        bar.setMax(CustomOverlayLayout.MAX_SIDE);
        styleCanvasSlider(bar);
        bar.setContentDescription("Frametime graph " + title);
        parent.addView(bar, new LinearLayout.LayoutParams(-1, dp(30)));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar seek, int progress, boolean fromUser) {
                if (fromUser) changeGraphDimension(horizontal, progress);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar seek) { history.begin(seek); }
            @Override public void onStopTrackingTouch(android.widget.SeekBar seek) { history.end(seek); }
        });
        return bar;
    }

    private android.widget.SeekBar decorationSlider(LinearLayout parent, String title, int min, int max, boolean length) {
        add(parent, text(title, 12, MUTED));
        android.widget.SeekBar bar = new android.widget.SeekBar(activity);
        bar.setMin(min);
        bar.setMax(max);
        bar.setProgressTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
        bar.setThumbTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
        bar.setContentDescription(title);
        parent.addView(bar, new LinearLayout.LayoutParams(-1, dp(32)));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar seek, int value, boolean fromUser) {
                if (updating || !fromUser || !CustomOverlayLayout.isDecoration(selected)) return;
                history.end(label);
                history.end(prefix);
                CustomOverlayLayout.Element element = current();
                boolean vertical = element.decoration == CustomOverlayLayout.VERTICAL_LINE;
                if (length != vertical) element.width = value; else element.height = value;
                draft.constrain(element);
                refreshScaleControl();
                redraw();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar seek) { history.begin(seek); }
            @Override public void onStopTrackingTouch(android.widget.SeekBar seek) { history.end(seek); }
        });
        return bar;
    }

    /** Shared slider/stepper with a neutral zero and the same undo grouping as scale. */
    private final class HueControl {
        final LinearLayout controls;
        final TextView value;
        final android.widget.SeekBar slider;
        final int element, property;

        HueControl(LinearLayout parent, String title, int element, int property) {
            this.element = element;
            this.property = property;
            controls = column();
            value = stepper(controls, title, delta -> change(currentHue() + delta));
            value.setContentDescription("Reset " + title + " to original colors");
            value.setTooltipText("Reset hue");
            value.setOnClickListener(v -> { history.end(); change(0); });
            slider = new android.widget.SeekBar(activity);
            slider.setMax(360);
            styleCanvasSlider(slider);
            slider.setContentDescription(title);
            controls.addView(slider, new LinearLayout.LayoutParams(-1, dp(30)));
            slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) {
                    if (fromUser) change(progress - 180);
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar bar) { history.begin(bar); }
                @Override public void onStopTrackingTouch(android.widget.SeekBar bar) { history.end(bar); }
            });
            add(parent, controls);
        }

        int currentHue() {
            CustomOverlayLayout.Element e = draft.elements[property != 0 && CustomOverlayLayout.isStatus(selected) ? selected : element];
            return property == 1 ? e.recordingHue : property == 2 ? e.idleHue : e.imageHue;
        }

        void change(int amount) {
            if (updating || (selected != element && !(property != 0 && CustomOverlayLayout.isStatus(selected)))) return;
            int hue = CustomOverlayLayout.clamp(amount, -180, 180);
            CustomOverlayLayout.Element e = current();
            if (property == 1) e.recordingHue = hue;
            else if (property == 2) e.idleHue = hue;
            else e.imageHue = hue;
            refresh(hue);
            redraw();
        }

        void refresh(int hue) {
            boolean previous = updating;
            updating = true;
            slider.setProgress(hue + 180);
            value.setText(hue + "°");
            updating = previous;
        }

        void setVisible(boolean visible) {
            controls.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private TextView stepper(LinearLayout parent, String title, IntConsumer change) {
        LinearLayout controls = row();
        TextView dimensionLabel = text(title, 12, Color.WHITE);
        dimensionLabel.setIncludeFontPadding(false);
        controls.addView(dimensionLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout step = row();
        step.setBackground(surface(0xff141e27, 0xff37434f, 8));
        Button minus = subtleAction("−"), plus = subtleAction("+");
        for (Button button : new Button[]{minus, plus}) {
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),
                    null, surface(Color.WHITE, 0, 6)));
            button.setTextColor(activity.isMinimalUi() ? AppUiStyle.foreground(activity) : 0xffa7b2be);
            button.setTextSize(15);
            button.setTypeface(android.graphics.Typeface.DEFAULT);
            button.setMinHeight(0);
            button.setMinimumHeight(0);
            button.setPadding(0, 0, 0, 0);
            button.setIncludeFontPadding(false);
            button.setGravity(Gravity.CENTER);
            button.setStateListAnimator(null);
        }
        minus.setContentDescription("Decrease " + title);
        plus.setContentDescription("Increase " + title);
        TextView value = text("", 12, Color.WHITE);
        value.setGravity(Gravity.CENTER);
        value.setIncludeFontPadding(false);
        step.addView(minus, new LinearLayout.LayoutParams(dp(28), dp(28)));
        step.addView(value, new LinearLayout.LayoutParams(dp(38), -2));
        step.addView(plus, new LinearLayout.LayoutParams(dp(28), dp(28)));
        controls.addView(step, new LinearLayout.LayoutParams(-2, dp(28)));
        parent.addView(controls, new LinearLayout.LayoutParams(-1, dp(28)));
        bindRepeatingArrow(minus, () -> change.accept(-1));
        bindRepeatingArrow(plus, () -> change.accept(1));
        return value;
    }

    private int independentValue(int property) {
        switch (property) {
            case 0: return draft.touchX;
            case 1: return draft.touchY;
            case 2: return draft.elements[CustomOverlayLayout.BACKGROUND].width;
            default: return draft.elements[CustomOverlayLayout.BACKGROUND].height;
        }
    }

    private void changeIndependentDimension(int property, int amount) {
        if (updating) return;
        if (property == 0) draft.moveInteraction(amount, draft.touchY);
        else if (property == 1) draft.moveInteraction(draft.touchX, amount);
        else {
            if (selected != CustomOverlayLayout.BACKGROUND || draft.backgroundFollowsFrame()) return;
            CustomOverlayLayout.Element e = current();
            int limit = Math.min(CustomOverlayLayout.MAX_SIDE,
                    CustomOverlayLayout.MAX_SIDE * 100 / Math.max(1, e.scalePercent));
            if (property == 2) e.width = CustomOverlayLayout.clamp(amount, 1, limit);
            else e.height = CustomOverlayLayout.clamp(amount, 1, limit);
            draft.constrain(e);
        }
        syncControls();
    }

    private android.widget.SeekBar independentDimension(LinearLayout parent, String title, int min, int property) {
        TextView value = stepper(parent, title, delta ->
                changeIndependentDimension(property, independentValue(property) + delta));
        switch (property) {
            case 0: touchXValue = value; break;
            case 1: touchYValue = value; break;
            case 2: backgroundWValue = value; break;
            default: backgroundHValue = value; break;
        }
        android.widget.SeekBar bar = new android.widget.SeekBar(activity);
        bar.setMin(min); bar.setMax(CustomOverlayLayout.MAX_SIDE);
        styleCanvasSlider(bar);
        bar.setContentDescription(title);
        parent.addView(bar, new LinearLayout.LayoutParams(-1, dp(30)));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar seek, int progress, boolean fromUser) {
                if (fromUser) changeIndependentDimension(property, progress);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar seek) { history.begin(seek); }
            @Override public void onStopTrackingTouch(android.widget.SeekBar seek) { history.end(seek); }
        });
        return bar;
    }

    private void refreshBackgroundDimensions() {
        CustomOverlayLayout.Element e = current();
        int limit = Math.min(CustomOverlayLayout.MAX_SIDE,
                CustomOverlayLayout.MAX_SIDE * 100 / Math.max(1, e.scalePercent));
        backgroundWSlider.setMax(limit); backgroundHSlider.setMax(limit);
        backgroundWSlider.setProgress(e.width); backgroundHSlider.setProgress(e.height);
        backgroundWValue.setText(String.valueOf(e.width)); backgroundHValue.setText(String.valueOf(e.height));
    }

    private TextView dimension(LinearLayout parent, String title, boolean horizontal) {
        IntConsumer resize = amount -> {
            if (horizontal) draft.resize(amount, draft.height);
            else draft.resize(draft.width, amount);
            syncControls();
        };
        TextView value = stepper(parent, title,
                delta -> resize.accept((horizontal ? draft.width : draft.height) + delta));
        android.widget.SeekBar slider = new android.widget.SeekBar(activity);
        slider.setMin(CustomOverlayLayout.MIN_SIDE);
        slider.setMax(CustomOverlayLayout.MAX_SIDE);
        styleCanvasSlider(slider);
        slider.setContentDescription("Interaction area " + title);
        if (horizontal) widthSlider = slider; else heightSlider = slider;
        LinearLayout.LayoutParams sliderParams = new LinearLayout.LayoutParams(-1, dp(30));
        sliderParams.bottomMargin = dp(horizontal ? 6 : 0);
        parent.addView(slider, sliderParams);
        slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            private CustomOverlayLayout original;
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {
                history.begin(bar);
                original = draft.copy();
            }
            @Override public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) {
                if (!updating && fromUser) {
                    // Preserve the gesture's starting interaction position while resizing.
                    history.end(label);
                    history.end(prefix);
                    if (original != null) draft = original.copy();
                    resize.accept(progress);
                }
            }
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {
                original = null;
                history.end(bar);
            }
        });
        return value;
    }

    private void styleCanvasSlider(android.widget.SeekBar slider) {
        int accent = activity.getAppAccentColor();
        GradientDrawable inactive = surface(0xff35414c, 0, 2);
        GradientDrawable active = surface(accent, 0, 2);
        android.graphics.drawable.ClipDrawable fill = new android.graphics.drawable.ClipDrawable(
                active, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable track = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{inactive, fill});
        track.setId(0, android.R.id.background);
        track.setId(1, android.R.id.progress);
        for (int i = 0; i < 2; i++) {
            track.setLayerHeight(i, dp(4));
            track.setLayerGravity(i, Gravity.FILL_HORIZONTAL | Gravity.CENTER_VERTICAL);
        }
        GradientDrawable thumb = surface(accent, 0, 8);
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setSize(dp(14), dp(14));
        slider.setProgressTintList(null);
        slider.setProgressBackgroundTintList(null);
        slider.setThumbTintList(null);
        slider.setProgressDrawable(track);
        slider.setThumb(thumb);
        slider.setThumbOffset(dp(7));
        slider.setPadding(dp(5), 0, dp(5), 0);
        slider.setSplitTrack(false);
    }

    /** A normal click is one step; a hold repeats until the touch ends or the view detaches. */
    private void bindRepeatingArrow(View button, Runnable step) {
        button.setOnClickListener(v -> {
            history.end();
            step.run();
        });
        Runnable repeat = new Runnable() {
            @Override public void run() {
                if (!button.isAttachedToWindow() || !button.isPressed() || !button.isEnabled()
                        || !button.hasWindowFocus() || !button.isShown()) {
                    history.end(button);
                    return;
                }
                step.run();
                button.postDelayed(this, 65L);
            }
        };
        button.setOnLongClickListener(v -> {
            button.removeCallbacks(repeat);
            history.begin(button);
            repeat.run();
            return true;
        });
        button.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_UP
                    || action == android.view.MotionEvent.ACTION_CANCEL
                    || action == android.view.MotionEvent.ACTION_DOWN) {
                button.removeCallbacks(repeat);
                history.end(button);
            }
            return false; // Preserve normal clicks, ripple and accessibility.
        });
        button.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                button.removeCallbacks(repeat);
                if (history != null) history.end(button);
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
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(activity.isMinimalUi() ? (activity.isMinimalLightUi() ? 0x18000000 : 0x22ffffff) : 0x2245a8f5), null, mask));
        return b;
    }

    private void section(LinearLayout parent, String title, boolean divider) {
        if (divider) {
            View line = new View(activity);
            line.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.getAppAccentColor());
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
        e.setOnFocusChangeListener((view, focused) -> {
            if (!focused && history != null) history.end(e);
        });
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (updating || history == null) {
                    callback.accept(s.toString());
                    return;
                }
                // One focused typing session is one edit; focus loss or another
                // interaction finishes it.
                history.begin(e);
                callback.accept(s.toString());
            }
            @Override public void afterTextChanged(Editable e) {}
        });
    }

    /** Inline icon and label are centered together, rather than pinning the
     * drawable to the left edge of a wide button. */
    private Button illustratedAction(String caption, int iconRes, int color) {
        Button button = subtleAction(caption);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setTextSize(12);
        button.setPadding(dp(8), 0, dp(8), 0);
        setIllustratedLabel(button, caption, iconRes, color);
        return button;
    }

    private void setIllustratedLabel(Button button, String caption, int iconRes, int color) {
        color = AppUiStyle.textColor(activity, color);
        button.setTextColor(color);
        button.setContentDescription(caption);
        android.graphics.drawable.Drawable icon = activity.getDrawable(iconRes);
        if (icon == null) {
            button.setText(caption);
            return;
        }
        icon = icon.mutate();
        icon.setTint(color);
        icon.setBounds(0, 0, dp(15), dp(15));
        android.text.SpannableString label = new android.text.SpannableString("\uFFFC\u2002" + caption);
        label.setSpan(new android.text.style.ImageSpan(icon, android.text.style.ImageSpan.ALIGN_BOTTOM) {
            @Override public void draw(android.graphics.Canvas canvas, CharSequence text,
                                       int start, int end, float x, int top, int y, int bottom,
                                       android.graphics.Paint paint) {
                android.graphics.drawable.Drawable drawable = getDrawable();
                android.graphics.Paint.FontMetrics fm = paint.getFontMetrics();
                float center = y + (fm.ascent + fm.descent) / 2f;
                canvas.save();
                canvas.translate(x, center - drawable.getBounds().height() / 2f);
                drawable.draw(canvas);
                canvas.restore();
            }
        }, 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setText(label);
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
        if (activity.isMinimalUi()) {
            button.setBackground(AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), false, dp(6), dp(1)));
            return button;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff141b25);
        bg.setCornerRadius(dp(activity.isMaterialUi() ? 20 : 8));
        if (!activity.isMaterialUi()) bg.setStroke(dp(1), 0xff374658);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), bg, null));
        return button;
    }

    private Button action(String caption) {
        Button b = new Button(activity);
        b.setText(caption); b.setAllCaps(false);
        b.setTextColor(activity.getAppAccentColor());
        b.setMinHeight(dp(40)); b.setMinimumHeight(dp(40));
        if (activity.isMinimalUi()) {
            b.setBackgroundTintList(null);
            b.setStateListAnimator(null);
            b.setElevation(0f);
            b.setBackground(AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), false, dp(6), dp(1)));
            return b;
        }
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(activity.isMaterialUi() ? AppUiStyle.accentContainer(activity.getAppAccentColor()) : 0xff202b3a);
        shape.setCornerRadius(dp(activity.isMaterialUi() ? 20 : 8));
        if (!activity.isMaterialUi()) shape.setStroke(dp(1), activity.getAppAccentColor());
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), shape, null));
        return b;
    }

    private EditText input(boolean number, int max) {
        EditText e = new EditText(activity);
        e.setSingleLine(true);
        e.setTextSize(13); e.setTextColor(AppUiStyle.foreground(activity)); e.setHintTextColor(MUTED);
        e.setInputType(number ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        if (activity.isMinimalUi()) e.setBackgroundTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
        return e;
    }

    private CheckBox check(String caption, boolean value) {
        CheckBox b = new CheckBox(activity);
        b.setText(caption); b.setTextColor(AppUiStyle.foreground(activity)); b.setTextSize(12);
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

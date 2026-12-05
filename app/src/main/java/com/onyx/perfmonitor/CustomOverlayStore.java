package com.onyx.perfmonitor;

import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

/** Five stable slots in overlay_settings. Cache parsed immutable-by-convention snapshots. */
final class CustomOverlayStore {
    private static final String PREFIX = "builder_layout_";
    private static final String[] RAW = new String[CustomOverlayLayout.SLOT_COUNT];
    private static final CustomOverlayLayout[] CACHE = new CustomOverlayLayout[CustomOverlayLayout.SLOT_COUNT];
    private static SharedPreferences owner;

    private CustomOverlayStore() {}

    static synchronized CustomOverlayLayout load(SharedPreferences prefs, int style) {
        if (!CustomOverlayLayout.isCustom(style)) return null;
        if (owner != prefs) {
            owner = prefs;
            java.util.Arrays.fill(CACHE, null);
            java.util.Arrays.fill(RAW, null);
        }
        int slot = style - CustomOverlayLayout.FIRST_STYLE;
        String raw = prefs.getString(PREFIX + slot, "");
        if (CACHE[slot] != null && raw.equals(RAW[slot])) return CACHE[slot];
        CustomOverlayLayout l = new CustomOverlayLayout(slot);
        applyInitialAppearance(prefs, l);
        boolean migrate = false;
        if (!raw.isEmpty()) {
            try {
                JSONObject j = new JSONObject(raw);
                migrate = !j.has("accentColor");
                decodeInto(j, l, slot);
            } catch (Exception ignored) {
                l = new CustomOverlayLayout(slot);
                applyInitialAppearance(prefs, l);
                migrate = false;
            }
        }
        if (migrate) {
            save(prefs, style, l);
            raw = prefs.getString(PREFIX + slot, "");
        }
        RAW[slot] = raw;
        CACHE[slot] = l;
        return l;
    }

    static synchronized void save(SharedPreferences prefs, int style, CustomOverlayLayout draft) {
        if (!CustomOverlayLayout.isCustom(style)) throw new IllegalArgumentException("Invalid layout slot");
        CustomOverlayLayout l = draft.copy();
        l.resize(l.width, l.height);
        l.name = CustomOverlayLayout.clean(l.name, 40).trim();
        int slot = style - CustomOverlayLayout.FIRST_STYLE;
        if (l.name.isEmpty()) l.name = "Layout " + (slot + 1);
        try {
            JSONObject j = encode(l);
            prefs.edit().putString(PREFIX + slot, j.toString()).apply();
        } catch (org.json.JSONException ex) {
            throw new IllegalArgumentException(ex);
        }
    }

    static JSONObject encode(CustomOverlayLayout l) throws org.json.JSONException {
        JSONObject j = new JSONObject();
        j.put("name", l.name); j.put("width", l.width); j.put("height", l.height);
        j.put("accentColor", l.accentColor); j.put("textColor", l.textColor);
        if (l.independentInteraction) {
            j.put("independentInteraction", true);
            j.put("touchX", l.touchX); j.put("touchY", l.touchY);
        }
        j.put("showDefaultOutline", l.showDefaultOutline);
        j.put("recordingStatusBorder", l.recordingStatusBorder);
        JSONArray array = new JSONArray();
        for (CustomOverlayLayout.Element e : l.elements) {
            JSONObject o = new JSONObject();
            o.put("enabled", e.enabled); o.put("bold", e.bold); o.put("italic", e.italic);
            o.put("accent", e.accent); o.put("icon", e.icon); o.put("x", e.x); o.put("y", e.y);
            o.put("width", e.width); o.put("height", e.height);
            o.put("size", e.size); o.put("align", e.align); o.put("label", e.label);
            o.put("scalePercent", e.scalePercent);
            if (!e.prefix.isEmpty()) o.put("prefix", e.prefix);
            if (e.graphRange != 50) o.put("graphRange", e.graphRange);
            if (e.opacity != 255) o.put("opacity", e.opacity);
            if (e.decoration != 0) o.put("decoration", e.decoration);
            if (e.customColor != null) o.put("customColor", e.customColor);
            if (e == l.elements[CustomOverlayLayout.CUSTOM_FRAME]) o.put("imageFit", e.imageFit);
            if (e == l.elements[CustomOverlayLayout.RECORDING_STATUS] || e == l.elements[CustomOverlayLayout.CHARGING_STATUS]) {
                o.put("recordingColor", e.recordingColor);
                o.put("idleColor", e.idleColor);
                o.put("hideWhenIdle", e.hideWhenIdle);
                if (e.recordingHue != 0) o.put("recordingHue", e.recordingHue);
                if (e.idleHue != 0) o.put("idleHue", e.idleHue);
                if (e.colorizeRecording) o.put("colorizeRecording", true);
                if (e.colorizeIdle) o.put("colorizeIdle", true);
            }
            if (e.imageHue != 0 && (e == l.elements[CustomOverlayLayout.CUSTOM_FRAME]
                    || e == l.elements[CustomOverlayLayout.BACKGROUND])) o.put("imageHue", e.imageHue);
            if (e == l.elements[CustomOverlayLayout.BACKGROUND] && e.fitToFrame) o.put("fitToFrame", true);
            if (e == l.elements[CustomOverlayLayout.BACKGROUND] && !e.eraseMask.isEmpty())
                o.put("eraseMask", e.eraseMask);
            if (!e.imageData.isEmpty()) {
                o.put("imageData", e.imageData);
                if (e == l.elements[CustomOverlayLayout.BACKGROUND]) {
                    o.put("imageFit", e.imageFit);
                    o.put("imageScale", e.imageScale);
                    if (e.imageWidthScale != 100) o.put("imageWidthScale", e.imageWidthScale);
                    if (e.imageHeightScale != 100) o.put("imageHeightScale", e.imageHeightScale);
                    o.put("imageX", e.imageX);
                    o.put("imageY", e.imageY);
                }
            }
            array.put(o);
        }
        j.put("elements", array);
        return j;
    }

    static void decodeInto(JSONObject j, CustomOverlayLayout l, int slot) throws org.json.JSONException {
        l.showDefaultOutline = j.optBoolean("showDefaultOutline", true);
        l.recordingStatusBorder = j.optBoolean("recordingStatusBorder", true);
        l.accentColor = j.optInt("accentColor", l.accentColor);
        l.textColor = j.optInt("textColor", l.textColor);
        l.name = CustomOverlayLayout.clean(j.optString("name", l.name), 40).trim();
        if (l.name.isEmpty()) l.name = "Layout " + (slot + 1);
        l.independentInteraction = j.optBoolean("independentInteraction", false);
        l.resize(j.optInt("width", l.width), j.optInt("height", l.height));
        if (l.independentInteraction) l.moveInteraction(j.optInt("touchX", 0), j.optInt("touchY", 0));
        JSONArray array = j.optJSONArray("elements");
        if (array != null) for (int i = 0; i < Math.min(array.length(), l.elements.length); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) continue;
            CustomOverlayLayout.Element e = l.elements[i];
            e.enabled = o.optBoolean("enabled", e.enabled);
            e.bold = o.optBoolean("bold", e.bold);
            e.italic = o.optBoolean("italic", e.italic);
            e.accent = o.optBoolean("accent", e.accent);
            e.icon = o.optBoolean("icon", e.icon);
            e.x = o.optInt("x", e.x); e.y = o.optInt("y", e.y);
            e.width = o.optInt("width", e.width); e.height = o.optInt("height", e.height);
            e.size = o.optInt("size", e.size); e.align = o.optInt("align", e.align);
            // Previously saved layouts used their unscaled dimensions directly.
            e.scalePercent = o.optInt("scalePercent", 100);
            e.label = o.optString("label", e.label);
            e.prefix = o.optString("prefix", "");
            e.graphRange = o.optInt("graphRange", 50);
            e.opacity = o.optInt("opacity", 255);
            if (CustomOverlayLayout.isDecoration(i)) {
                e.decoration = o.optInt("decoration", 0);
                if (e.decoration < CustomOverlayLayout.DOT || e.decoration > CustomOverlayLayout.VERTICAL_LINE)
                    e.enabled = false;
            }
            if (o.has("customColor") && !o.isNull("customColor"))
                e.customColor = o.optInt("customColor");
            if (CustomOverlayLayout.isImportedIcon(i)) {
                String image = o.optString("imageData", "");
                e.imageData = image.length() <= CustomOverlayLayout.MAX_ICON_DATA ? image : "";
                if (e.imageData.isEmpty()) e.enabled = false;
            } else if (CustomOverlayLayout.isStatus(i)) {
                String image = o.optString("imageData", "");
                e.imageData = image.length() <= CustomOverlayLayout.MAX_ICON_DATA ? image : "";
                e.recordingColor = o.optInt("recordingColor", i == CustomOverlayLayout.CHARGING_STATUS ? 0xff65d6a5 : CustomOverlayLayout.DEFAULT_RECORDING_COLOR);
                e.idleColor = o.optInt("idleColor", CustomOverlayLayout.DEFAULT_IDLE_COLOR);
                e.hideWhenIdle = o.optBoolean("hideWhenIdle", false);
                e.recordingHue = o.optInt("recordingHue", 0);
                e.idleHue = o.optInt("idleHue", 0);
                e.colorizeRecording = o.optBoolean("colorizeRecording", false);
                e.colorizeIdle = o.optBoolean("colorizeIdle", false);
            } else if (i == CustomOverlayLayout.CUSTOM_FRAME) {
                String image = o.optString("imageData", "");
                e.imageData = image.length() <= CustomOverlayLayout.MAX_BACKGROUND_DATA ? image : "";
                e.imageFit = o.optInt("imageFit", CustomOverlayLayout.IMAGE_FREE);
            } else if (i == CustomOverlayLayout.BACKGROUND) {
                String image = o.optString("imageData", "");
                e.imageData = image.length() <= CustomOverlayLayout.MAX_BACKGROUND_DATA ? image : "";
                e.imageFit = o.optInt("imageFit", CustomOverlayLayout.IMAGE_FILL);
                e.imageScale = o.optInt("imageScale", 100);
                e.imageWidthScale = o.optInt("imageWidthScale", 100);
                e.imageHeightScale = o.optInt("imageHeightScale", 100);
                e.fitToFrame = o.optBoolean("fitToFrame", false);
                String mask = o.optString("eraseMask", "");
                e.eraseMask = BackgroundEraseMask.valid(mask) ? mask : "";
                if (!e.eraseMask.isEmpty() || e.fitToFrame) l.enableIndependentInteraction();
                e.imageX = o.optInt("imageX", 500);
                e.imageY = o.optInt("imageY", 500);
            }
            if (i == CustomOverlayLayout.CUSTOM_FRAME || i == CustomOverlayLayout.BACKGROUND)
                e.imageHue = o.optInt("imageHue", 0);
            l.constrain(e);
        }
        l.resize(l.width, l.height);
        l.syncBackgroundToFrame();
    }

    static void applyInitialAppearance(SharedPreferences prefs, CustomOverlayLayout layout) {
        layout.initAppearance(prefs.getInt("overlay_accent_color", 0xff45a8f5),
                prefs.getInt("overlay_text_color", 0xffffffff),
                prefs.getInt("overlay_background_color", 0xff141920),
                prefs.getInt("overlay_opacity", 85));
    }

    static synchronized void delete(android.content.Context context, SharedPreferences prefs, int style) {
        if (!isSaved(prefs, style)) return;
        OverlayProfileStore.replaceLayoutReferences(context, style);
        SharedPreferences.Editor edit = prefs.edit();
        if (prefs.getInt("overlay_style", 0) == style) edit.putInt("overlay_style", 0);
        edit.remove(PREFIX + (style - CustomOverlayLayout.FIRST_STYLE)).apply();
    }

    static boolean isSaved(SharedPreferences prefs, int style) {
        return CustomOverlayLayout.isCustom(style)
                && prefs.contains(PREFIX + (style - CustomOverlayLayout.FIRST_STYLE));
    }

    /** Only user-created layouts are listed; unsaved slot defaults remain internal. */
    static java.util.List<Integer> savedStyles(SharedPreferences prefs) {
        java.util.List<Integer> styles = new java.util.ArrayList<>();
        for (int style = CustomOverlayLayout.FIRST_STYLE;
                style < CustomOverlayLayout.FIRST_STYLE + CustomOverlayLayout.SLOT_COUNT; style++) {
            if (isSaved(prefs, style)) styles.add(style);
        }
        return styles;
    }

    /** Import can never overwrite an existing slot, even if the free slot changed during I/O. */
    static synchronized int saveNew(SharedPreferences prefs, CustomOverlayLayout layout) {
        int style = firstFreeStyle(prefs);
        if (style >= 0) save(prefs, style, layout);
        return style;
    }

    static int firstFreeStyle(SharedPreferences prefs) {
        for (int style = CustomOverlayLayout.FIRST_STYLE;
                style < CustomOverlayLayout.FIRST_STYLE + CustomOverlayLayout.SLOT_COUNT; style++) {
            if (!isSaved(prefs, style)) return style;
        }
        return -1;
    }

    /** Old versions allowed assigning a slot before saving it. Preserve such assignments
     * when the new picker or gallery is opened, without creating unrelated default layouts. */
    static synchronized void preserveReferencedStyle(SharedPreferences prefs, int style) {
        if (CustomOverlayLayout.isCustom(style) && !isSaved(prefs, style)) {
            save(prefs, style, load(prefs, style));
        }
    }

    static void preserveReferencedLayouts(android.content.Context context, SharedPreferences prefs) {
        preserveReferencedStyle(prefs, prefs.getInt("overlay_style", 0));
        for (String pkg : OverlayProfileStore.packages(context)) {
            preserveReferencedStyle(prefs, OverlayProfileStore.resolve(context, pkg)
                    .getInt("overlay_style", 0));
        }
    }

    static String styleName(SharedPreferences prefs, int style) {
        CustomOverlayLayout l = load(prefs, style);
        return l != null ? l.name : style == 1 ? "Strip" : "Classic";
    }
}

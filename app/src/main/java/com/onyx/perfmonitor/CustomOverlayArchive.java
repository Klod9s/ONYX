package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Versioned portable layouts. No paths are extracted from archives or persisted as references. */
final class CustomOverlayArchive {
    static final int MAX_FONT = 4 * 1024 * 1024;
    static final int MAX_JSON = 2 * 1024 * 1024;
    static final int MAX_ARCHIVE = 7 * 1024 * 1024;
    private static final String FORMAT = "onyx-overlay";
    private static final int VERSION = 1;
    private CustomOverlayArchive() {}

    static final class Imported {
        final CustomOverlayLayout layout;
        final String fontName;
        final byte[] font;
        final Typeface previewFont;
        Imported(CustomOverlayLayout layout, String fontName, byte[] font, Typeface previewFont) {
            this.layout = layout; this.fontName = fontName; this.font = font; this.previewFont = previewFont;
        }
    }

    static byte[] exportLayout(Context context, CustomOverlayLayout layout, String fontId,
                               boolean includeFont) throws Exception {
        CustomOverlayLayout copy = layout.copy();
        CustomOverlayLayout.Element background = copy.elements[CustomOverlayLayout.BACKGROUND];
        if (OverlayIconImporter.isBuiltInBackground(context, background.imageData))
            background.imageData = OverlayIconImporter.BUILTIN_BACKGROUND;
        JSONObject manifest = new JSONObject();
        manifest.put("format", FORMAT);
        manifest.put("version", VERSION);
        manifest.put("layout", CustomOverlayStore.encode(copy));
        byte[] font = null;
        if (includeFont && OverlayFonts.isCustom(fontId)) {
            File file = OverlayFonts.fontFile(context, fontId);
            try (InputStream in = new FileInputStream(file)) { font = readBounded(in, MAX_FONT); }
            manifest.put("font", "embedded");
            manifest.put("fontName", OverlayFonts.label(context, fontId));
        } else {
            manifest.put("font", builtin(fontId) ? fontId : OverlayFonts.DEFAULT);
        }
        byte[] json = manifest.toString().getBytes(StandardCharsets.UTF_8);
        if (json.length > MAX_JSON) throw new IOException("Layout too large");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            writeEntry(zip, "layout.json", json);
            if (font != null) writeEntry(zip, "font.bin", font);
        }
        if (bytes.size() > MAX_ARCHIVE) throw new IOException("Archive too large");
        return bytes.toByteArray();
    }

    static Imported read(Context context, InputStream input) throws Exception {
        byte[] archive = readBounded(input, MAX_ARCHIVE);
        byte[] json = null, font = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) throw new IOException("Unexpected archive entry");
                if ("layout.json".equals(entry.getName()) && json == null) {
                    json = readBounded(zip, MAX_JSON);
                } else if ("font.bin".equals(entry.getName()) && font == null) {
                    font = readBounded(zip, MAX_FONT);
                } else throw new IOException("Unexpected or duplicate archive entry");
                zip.closeEntry();
            }
        }
        if (json == null) throw new IOException("Missing layout");
        JSONObject manifest = new JSONObject(new String(json, StandardCharsets.UTF_8));
        if (!FORMAT.equals(manifest.getString("format")) || manifest.getInt("version") != VERSION)
            throw new IOException("Unsupported layout version");
        JSONObject data = manifest.getJSONObject("layout");
        CustomOverlayLayout layout = validateLayout(data);
        String fontId = manifest.getString("font");
        if ("embedded".equals(fontId)) {
            if (font == null) throw new IOException("Missing font");
            String name = CustomOverlayLayout.clean(manifest.optString("fontName", "Imported font"), 100).trim();
            if (name.isEmpty()) name = "Imported font";
            Typeface preview = withFontFile(context, font, file -> Typeface.createFromFile(file));
            return new Imported(layout, name, font, preview);
        }
        if (!builtin(fontId) || font != null) throw new IOException("Invalid font");
        return new Imported(layout, OverlayFonts.label(fontId), null, OverlayFonts.resolve(context, fontId));
    }

    static CustomOverlayLayout validateLayout(JSONObject data) throws Exception {
        int width = data.getInt("width"), height = data.getInt("height");
        if (width < CustomOverlayLayout.MIN_SIDE || width > CustomOverlayLayout.MAX_SIDE
                || height < CustomOverlayLayout.MIN_SIDE || height > CustomOverlayLayout.MAX_SIDE)
            throw new IOException("Invalid dimensions");
        JSONArray elements = data.getJSONArray("elements");
        // New fixed slots are appended. Accept both older layout shapes.
        if (elements.length() != CustomOverlayLayout.COUNT
                && elements.length() != CustomOverlayLayout.DISPLAY_RESOLUTION
                && elements.length() != CustomOverlayLayout.SESSION_DURATION
                && elements.length() != CustomOverlayLayout.SCREEN_REFRESH_RATE
                && elements.length() != CustomOverlayLayout.BATTERY_CURRENT
                && elements.length() != CustomOverlayLayout.NETWORK_LATENCY
                && elements.length() != CustomOverlayLayout.CORE_LABEL_START
                && elements.length() != CustomOverlayLayout.CORE_USAGE_START
                && elements.length() != CustomOverlayLayout.SOC_TEMP
                && elements.length() != CustomOverlayLayout.CPU_TEMP
                && elements.length() != CustomOverlayLayout.RECORDING_STATUS
                && elements.length() != CustomOverlayLayout.CUSTOM_FRAME
                && elements.length() != CustomOverlayLayout.POWER
                && elements.length() != CustomOverlayLayout.BATTERY_LEVEL)
            throw new IOException("Invalid elements");
        for (int i = 0; i < elements.length(); i++) {
            JSONObject e = elements.getJSONObject(i);
            e.getBoolean("enabled");
            if (i == CustomOverlayLayout.BACKGROUND && e.has("eraseMask")
                    && (! (e.get("eraseMask") instanceof String)
                    || !BackgroundEraseMask.valid(e.getString("eraseMask"))))
                throw new IOException("Invalid background erase mask");
            String image = e.optString("imageData", "");
            if (image.isEmpty()) continue;
            if (i == CustomOverlayLayout.BACKGROUND && OverlayIconImporter.BUILTIN_BACKGROUND.equals(image))
                continue;
            Bitmap bitmap;
            if (i == CustomOverlayLayout.BACKGROUND || i == CustomOverlayLayout.CUSTOM_FRAME) {
                if (image.length() > CustomOverlayLayout.MAX_BACKGROUND_DATA) throw new IOException("Image too large");
                bitmap = OverlayIconImporter.decodeBackground(image);
            } else if (CustomOverlayLayout.isImportedIcon(i) || CustomOverlayLayout.isStatus(i)) {
                if (image.length() > CustomOverlayLayout.MAX_ICON_DATA) throw new IOException("Icon too large");
                bitmap = OverlayIconImporter.decode(image);
            } else throw new IOException("Unexpected image");
            if (bitmap == null) throw new IOException("Invalid image");
            bitmap.recycle();
        }
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        CustomOverlayStore.decodeInto(data, layout, 0);
        if (!layout.hasVisibleElement()) throw new IOException("Empty layout");
        return layout;
    }

    static void installFont(Context context, Imported imported) throws Exception {
        if (imported.font == null) return;
        withFontFile(context, imported.font, file ->
                OverlayFonts.importFont(context, Uri.fromFile(file), imported.fontName));
    }

    private interface FontAction<T> { T use(File file) throws Exception; }

    private static <T> T withFontFile(Context context, byte[] font, FontAction<T> action) throws Exception {
        if (font.length < 12 || font.length > MAX_FONT
                || !((font[0] == 0 && font[1] == 1 && font[2] == 0 && font[3] == 0)
                || (font[0] == 'O' && font[1] == 'T' && font[2] == 'T' && font[3] == 'O')))
            throw new IOException("Invalid TTF or OTF");
        File file = File.createTempFile("onyx-layout-", ".font", context.getCacheDir());
        try {
            try (FileOutputStream out = new FileOutputStream(file)) { out.write(font); }
            return action.use(file);
        } finally { file.delete(); }
    }

    private static boolean builtin(String id) { return Arrays.asList(OverlayFonts.IDS).contains(id); }

    private static void writeEntry(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    static byte[] readBounded(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) != -1) {
            if (count > max - out.size()) throw new IOException("Archive entry too large");
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }
}

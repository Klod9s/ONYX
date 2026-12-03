package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.util.UUID;

/** Imported fonts are private, immutable files. Resolve only when the overlay font changes. */
final class OverlayFonts {
    static final String DEFAULT = "default";
    static final String[] IDS = {DEFAULT, "sans-serif", "serif", "monospace", "sans-serif-condensed"};
    static final String[] LABELS = {"Default", "Sans serif", "Serif", "Monospace", "Condensed"};
    private OverlayFonts() {}

    static String label(String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return LABELS[i];
        return isCustom(id) ? "Custom font" : "Default";
    }

    private static boolean isCustom(String id) {
        return id != null && id.matches("custom-[0-9a-f-]{36}");
    }

    static Typeface resolve(Context context, String id) {
        if (DEFAULT.equals(id) || id == null) return Typeface.DEFAULT;
        if (isCustom(id)) {
            try { return Typeface.createFromFile(new File(new File(context.getFilesDir(), "overlay_fonts"), id)); }
            catch (RuntimeException ignored) { return Typeface.DEFAULT; }
        }
        for (String builtin : IDS) if (builtin.equals(id)) return Typeface.create(id, Typeface.NORMAL);
        return Typeface.DEFAULT;
    }

    static String importFont(Context context, Uri uri) throws IOException {
        File dir = new File(context.getFilesDir(), "overlay_fonts");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create font directory");
        String id = "custom-" + UUID.randomUUID();
        File file = new File(dir, id);
        boolean success = false;
        try {
            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(file)) {
                if (input == null) throw new IOException("Cannot open font");
                byte[] buffer = new byte[8192];
                int total = 0, read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > 4 * 1024 * 1024) throw new IOException("Font exceeds 4 MB");
                    output.write(buffer, 0, read);
                }
                if (total < 12) throw new IOException("Invalid font");
            }
            try (InputStream input = new java.io.FileInputStream(file)) {
                byte[] head = new byte[4];
                if (input.read(head) != 4 || !((head[0] == 0 && head[1] == 1 && head[2] == 0 && head[3] == 0)
                        || (head[0] == 'O' && head[1] == 'T' && head[2] == 'T' && head[3] == 'O')))
                    throw new IOException("Expected TTF or OTF");
            }
            Typeface.createFromFile(file);
            success = true;
            return id;
        } finally {
            if (!success) file.delete();
        }
    }
}

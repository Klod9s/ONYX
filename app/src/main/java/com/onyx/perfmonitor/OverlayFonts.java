package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import java.util.Comparator;
import android.content.SharedPreferences;
import android.provider.OpenableColumns;

/** Imported fonts are private, immutable files. Resolve only when the overlay font changes. */
final class OverlayFonts {
    static final String DEFAULT = "default";
    // Keep legacy IDs valid for saved profiles, layouts and full-app backups.
    static final String[] IDS = {DEFAULT, "sans-serif", "serif", "monospace", "sans-serif-condensed"};
    static final String[] LABELS = {"Default (Sans serif)", "Default (Sans serif)", "Serif", "Monospace", "Condensed"};
    static final String[] SELECTABLE_IDS = {DEFAULT, "serif", "monospace", "sans-serif-condensed"};

    static String pickerId(String id) {
        return id == null || "sans-serif".equals(id) ? DEFAULT : id;
    }
    private OverlayFonts() {}

    static String label(String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return LABELS[i];
        return isCustom(id) ? "Custom font" : LABELS[0];
    }

    private static SharedPreferences names(Context context) {
        return context.getSharedPreferences("overlay_font_library", Context.MODE_PRIVATE);
    }

    private static File directory(Context context) {
        return new File(context.getFilesDir(), "overlay_fonts");
    }

    static String label(Context context, String id) {
        if (!isCustom(id)) return label(id);
        String name = names(context).getString(id, null);
        return name != null ? name : "Custom font " + id.substring(7, 15);
    }

    static synchronized List<String> imported(Context context) {
        List<String> result = new ArrayList<>();
        File[] files = directory(context).listFiles();
        if (files != null) for (File file : files) {
            if (file.isFile() && isCustom(file.getName())) result.add(file.getName());
        }
        result.sort(Comparator.comparing((String id) -> label(context, id),
                String.CASE_INSENSITIVE_ORDER).thenComparing(id -> id));
        return result;
    }

    static boolean inUse(Context context, String id) {
        if (id.equals(OverlayProfileStore.global(context).getString(OverlayProfileStore.FONT, DEFAULT)))
            return true;
        for (String pkg : OverlayProfileStore.packages(context)) {
            if (id.equals(OverlayProfileStore.resolve(context, pkg).getString(OverlayProfileStore.FONT, DEFAULT)))
                return true;
        }
        return false;
    }

    static synchronized boolean delete(Context context, String id) {
        if (!isCustom(id) || inUse(context, id)) return false;
        if (!new File(directory(context), id).delete()) return false;
        names(context).edit().remove(id).apply();
        return true;
    }

    private static String displayName(Context context, Uri uri) {
        String name = null;
        try (android.database.Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (RuntimeException ignored) {}
        if (name == null && "file".equals(uri.getScheme())) name = uri.getLastPathSegment();
        if (name == null) return "Imported font";
        name = name.replaceFirst("(?i)\\.(ttf|otf)$", "").replaceAll("[\\p{Cntrl}]", "").trim();
        return name.isEmpty() ? "Imported font" : name.substring(0, Math.min(100, name.length()));
    }

    private static byte[] digest(File file) throws IOException {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            try (InputStream input = new java.io.FileInputStream(file)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            return digest.digest();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    static boolean isCustom(String id) {
        return id != null && id.matches("custom-[0-9a-f-]{36}");
    }

    static File fontFile(Context context, String id) {
        return isCustom(id) ? new File(directory(context), id) : null;
    }

    static Typeface resolve(Context context, String id) {
        if (DEFAULT.equals(id) || id == null) return Typeface.DEFAULT;
        if (isCustom(id)) {
            try { return Typeface.createFromFile(new File(new File(context.getFilesDir(), "overlay_fonts"), id)); }
            catch (RuntimeException ignored) { return Typeface.DEFAULT; }
        }
        // OEM/custom-ROM family aliases may all point at the customized
        // default face. Prefer explicit, readable platform font files for the
        // three distinct built-in styles; no font files are copied or modified.
        String[] files = builtinFiles(id);
        for (String name : files) {
            File file = new File("/system/fonts", name);
            if (!file.isFile() || !file.canRead()) continue;
            try {
                Typeface face = Typeface.createFromFile(file);
                android.util.Log.i("OnyxOverlayFont", "Built-in " + id + " resolved via " + name);
                return face;
            } catch (RuntimeException ignored) { }
        }
        for (String builtin : IDS) if (builtin.equals(id)) {
            Typeface face = Typeface.create(id, Typeface.NORMAL);
            android.util.Log.i("OnyxOverlayFont", "Built-in " + id + " resolved via family alias; equals default="
                    + Typeface.DEFAULT.equals(face));
            return face;
        }
        return Typeface.DEFAULT;
    }

    static String[] builtinFiles(String id) {
        if ("serif".equals(id)) return new String[]{"NotoSerif-Regular.ttf", "NotoSerif.ttf"};
        if ("monospace".equals(id)) return new String[]{"RobotoMono-Regular.ttf", "DroidSansMono.ttf", "NotoSansMono-Regular.ttf"};
        if ("sans-serif-condensed".equals(id)) return new String[]{"RobotoCondensed-Regular.ttf", "RobotoCondensed.ttf"};
        return new String[0];
    }

    static synchronized String importFont(Context context, Uri uri) throws IOException {
        return importFont(context, uri, displayName(context, uri));
    }

    static synchronized String importFont(Context context, Uri uri, String name) throws IOException {
        name = CustomOverlayLayout.clean(name, 100).trim();
        if (name.isEmpty()) name = "Imported font";
        File dir = directory(context);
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
            byte[] fingerprint = digest(file);
            for (String existing : imported(context)) {
                if (id.equals(existing)) continue;
                File other = new File(dir, existing);
                if (other.length() != file.length()) continue;
                try {
                    if (!Arrays.equals(fingerprint, digest(other))) continue;
                } catch (IOException ignored) { continue; }
                if (!names(context).contains(existing)) names(context).edit().putString(existing, name).apply();
                return existing;
            }
            names(context).edit().putString(id, name).apply();
            success = true;
            return id;
        } finally {
            if (!success) file.delete();
        }
    }
}

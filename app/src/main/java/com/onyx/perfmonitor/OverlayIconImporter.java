package com.onyx.perfmonitor;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Normalize imported raster icons once, without retaining URI permissions or external paths. */
final class OverlayIconImporter {
    private static final int MAX_SIDE = 96;
    private OverlayIconImporter() {}

    static String read(ContentResolver resolver, Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) throw new IOException("No image");
            BitmapFactory.decodeStream(input, null, bounds);
        }
        int longest = Math.max(bounds.outWidth, bounds.outHeight);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || longest > 32768)
            throw new IOException("Unsupported image dimensions");
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 1;
        while (longest / opts.inSampleSize > MAX_SIDE * 2) opts.inSampleSize *= 2;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap;
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) throw new IOException("No image");
            bitmap = BitmapFactory.decodeStream(input, null, opts);
        }
        if (bitmap == null) throw new IOException("Unsupported image");
        Bitmap normalized = bitmap;
        try {
            float factor = Math.min(1f, MAX_SIDE / (float) Math.max(bitmap.getWidth(), bitmap.getHeight()));
            if (factor < 1f) normalized = Bitmap.createScaledBitmap(bitmap,
                    Math.max(1, Math.round(bitmap.getWidth() * factor)),
                    Math.max(1, Math.round(bitmap.getHeight() * factor)), true);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!normalized.compress(Bitmap.CompressFormat.PNG, 100, bytes))
                throw new IOException("Cannot encode image");
            String data = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
            if (data.length() > CustomOverlayLayout.MAX_ICON_DATA)
                throw new IOException("Icon too large");
            return data;
        } finally {
            if (normalized != bitmap) normalized.recycle();
            bitmap.recycle();
        }
    }

    static Bitmap decode(String data) {
        if (data == null || data.isEmpty() || data.length() > CustomOverlayLayout.MAX_ICON_DATA) return null;
        try {
            byte[] bytes = Base64.decode(data, Base64.NO_WRAP);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                    || bounds.outWidth > MAX_SIDE || bounds.outHeight > MAX_SIDE) return null;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}

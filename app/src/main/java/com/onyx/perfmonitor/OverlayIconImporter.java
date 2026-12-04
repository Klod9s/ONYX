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
    static final int BACKGROUND_SIDE = 768;
    static final String BUILTIN_BACKGROUND = "onyx:background";
    private static java.lang.ref.WeakReference<Bitmap> builtInBitmap = new java.lang.ref.WeakReference<>(null);
    private static String legacyBackgroundData;
    // Only renderer callers use this cache; archive validation owns its decoded
    // images and may recycle them. Keep the strong cache explicitly byte-bounded.
    private static final android.util.LruCache<String, Bitmap> RENDER_IMAGES =
            new android.util.LruCache<String, Bitmap>(12 * 1024 * 1024) {
                @Override protected int sizeOf(String key, Bitmap bitmap) {
                    return bitmap.getAllocationByteCount() + key.length() * 2;
                }
            };

    static synchronized Bitmap renderImage(android.content.Context context, String data, boolean background) {
        if (data == null || data.isEmpty()) return null;
        if (background && isBuiltInBackground(context, data)) return decodeBackground(context, data);
        return renderImage(data, background);
    }

    static synchronized Bitmap renderImage(String data, boolean background) {
        if (data == null || data.isEmpty()
                || data.length() > (background ? CustomOverlayLayout.MAX_BACKGROUND_DATA : CustomOverlayLayout.MAX_ICON_DATA))
            return null;
        String key = (background ? "B:" : "I:") + data;
        Bitmap cached = RENDER_IMAGES.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        Bitmap decoded = background ? decodeBackground(data) : decode(data);
        if (decoded != null) RENDER_IMAGES.put(key, decoded);
        return decoded;
    }

    static synchronized void trimRenderCache() {
        RENDER_IMAGES.evictAll(); // Never recycle: attached renderers may still use these images.
    }

    /** Bundled art is trusted and is not subject to user-import downsampling. */
    static synchronized Bitmap decodeBackground(android.content.Context context, String data) {
        if (isBuiltInBackground(context, data)) {
            Bitmap cached = builtInBitmap.get();
            if (cached != null && !cached.isRecycled()) return cached;
            // The HD asset can be replaced independently, without touching saved layouts.
            Bitmap bitmap = readAsset(context, "onyx_overlay_background_hd.webp");
            if (bitmap == null) bitmap = readAsset(context, "onyx_overlay_background.webp");
            if (bitmap != null) builtInBitmap = new java.lang.ref.WeakReference<>(bitmap);
            return bitmap;
        }
        return decodeBackground(data);
    }

    static synchronized boolean isBuiltInBackground(android.content.Context context, String data) {
        return BUILTIN_BACKGROUND.equals(data) || isLegacyBackground(context, data);
    }

    private static boolean isLegacyBackground(android.content.Context context, String data) {
        if (data == null || data.length() != 4776) return false;
        if (legacyBackgroundData == null) {
            try (InputStream input = context.getAssets().open("onyx_overlay_background.webp");
                 ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
                legacyBackgroundData = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
            } catch (IOException ignored) { legacyBackgroundData = ""; }
        }
        return data.equals(legacyBackgroundData);
    }

    private static Bitmap readAsset(android.content.Context context, String name) {
        try (InputStream input = context.getAssets().open(name)) {
            return BitmapFactory.decodeStream(input);
        } catch (IOException ignored) { return null; }
    }
    private OverlayIconImporter() {}

    static String read(ContentResolver resolver, Uri uri) throws IOException {
        return read(resolver, uri, MAX_SIDE, false);
    }

    static String readBackground(ContentResolver resolver, Uri uri) throws IOException {
        return read(resolver, uri, BACKGROUND_SIDE, true);
    }

    private static String read(ContentResolver resolver, Uri uri, int maxSide, boolean background) throws IOException {
        // ImageDecoder honors image orientation on Android 9+.
        if (background && android.os.Build.VERSION.SDK_INT >= 28) {
            Bitmap bitmap = android.graphics.ImageDecoder.decodeBitmap(
                    android.graphics.ImageDecoder.createSource(resolver, uri), (decoder, info, source) -> {
                        int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                        if (w <= 0 || h <= 0 || Math.max(w, h) > 32768)
                            throw new IllegalArgumentException("Unsupported image dimensions");
                        float factor = Math.min(1f, maxSide / (float) Math.max(w, h));
                        decoder.setTargetSize(Math.max(1, Math.round(w * factor)),
                                Math.max(1, Math.round(h * factor)));
                        decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
            try {
                return encode(bitmap, true);
            } finally {
                bitmap.recycle();
            }
        }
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
        while (longest / opts.inSampleSize > maxSide * 2) opts.inSampleSize *= 2;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap;
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) throw new IOException("No image");
            bitmap = BitmapFactory.decodeStream(input, null, opts);
        }
        if (bitmap == null) throw new IOException("Unsupported image");
        Bitmap normalized = bitmap;
        try {
            float factor = Math.min(1f, maxSide / (float) Math.max(bitmap.getWidth(), bitmap.getHeight()));
            if (factor < 1f) normalized = Bitmap.createScaledBitmap(bitmap,
                    Math.max(1, Math.round(bitmap.getWidth() * factor)),
                    Math.max(1, Math.round(bitmap.getHeight() * factor)), true);
            return encode(normalized, background);
        } finally {
            if (normalized != bitmap) normalized.recycle();
            bitmap.recycle();
        }
    }

    @SuppressWarnings("deprecation")
    private static String encode(Bitmap bitmap, boolean background) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (!background) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
                throw new IOException("Cannot encode image");
            String data = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
            if (data.length() > CustomOverlayLayout.MAX_ICON_DATA) throw new IOException("Icon too large");
            return data;
        }
        // WebP retains transparency while bounding the preference/history size.
        Bitmap.CompressFormat format = android.os.Build.VERSION.SDK_INT >= 30
                ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
        for (int quality = 85; quality >= 25; quality -= 15) {
            bytes.reset();
            if (!bitmap.compress(format, quality, bytes)) throw new IOException("Cannot encode image");
            if ((bytes.size() + 2L) / 3L * 4L <= CustomOverlayLayout.MAX_BACKGROUND_DATA)
                return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
        }
        throw new IOException("Background image too large");
    }

    static Bitmap decode(String data) {
        return decode(data, MAX_SIDE, CustomOverlayLayout.MAX_ICON_DATA);
    }

    static Bitmap decodeBackground(String data) {
        return decode(data, BACKGROUND_SIDE, CustomOverlayLayout.MAX_BACKGROUND_DATA);
    }

    private static Bitmap decode(String data, int maxSide, int maxData) {
        if (data == null || data.isEmpty() || data.length() > maxData) return null;
        try {
            byte[] bytes = Base64.decode(data, Base64.NO_WRAP);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                    || bounds.outWidth > maxSide || bounds.outHeight > maxSide) return null;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}

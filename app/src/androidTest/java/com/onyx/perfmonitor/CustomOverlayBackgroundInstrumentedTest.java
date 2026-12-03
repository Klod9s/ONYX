package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.util.Base64;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class CustomOverlayBackgroundInstrumentedTest {
    private Bitmap render(String data, int opacity, int fit) {
        Bitmap result = Bitmap.createBitmap(180, 160, Bitmap.Config.ARGB_8888);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
            CustomOverlayLayout layout = new CustomOverlayLayout(0);
            for (CustomOverlayLayout.Element element : layout.elements) element.enabled = false;
            layout.resize(180, 160);
            layout.importBackground(data);
            CustomOverlayLayout.Element background = layout.elements[CustomOverlayLayout.BACKGROUND];
            background.imageFit = fit;
            background.opacity = opacity;
            CustomOverlayView view = new CustomOverlayView(context);
            view.configure(layout, Color.WHITE, Color.WHITE, Color.BLACK);
            view.layout(0, 0, 180, 160);
            view.draw(new Canvas(result));
        });
        return result;
    }

    @Test public void builtInLogoExtendsAboveAndBelowAtSavedOpacity() {
        Bitmap image = render(OverlayIconImporter.BUILTIN_BACKGROUND, 128, CustomOverlayLayout.IMAGE_FIT);
        assertEquals(128, Color.alpha(image.getPixel(90, 8)));
        assertEquals(128, Color.alpha(image.getPixel(90, 151)));
        assertTrue(Color.alpha(image.getPixel(90, 80)) <= 128);
        image.recycle();
    }

    @Test public void importedImageFitInsideStillLeavesLetterboxTransparent() {
        Bitmap source = Bitmap.createBitmap(32, 8, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.RED);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        source.compress(Bitmap.CompressFormat.PNG, 100, bytes);
        source.recycle();
        Bitmap image = render(Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP),
                255, CustomOverlayLayout.IMAGE_FIT);
        assertEquals(0, Color.alpha(image.getPixel(90, 8)));
        assertEquals(0, Color.alpha(image.getPixel(90, 151)));
        assertEquals(Color.RED, image.getPixel(90, 80));
        image.recycle();
    }
}

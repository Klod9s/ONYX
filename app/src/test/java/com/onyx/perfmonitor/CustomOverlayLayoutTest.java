package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomOverlayLayoutTest {
    @Test public void frameTimeAndGraphCanBeEnabledIndependently() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.elements[CustomOverlayLayout.FRAME].enabled = true;
        assertEquals(MetricMask.FRAME_PACING, l.maskBits());
        l.elements[CustomOverlayLayout.GRAPH].enabled = true;
        assertEquals(MetricMask.FRAME_PACING, l.maskBits());
        l.elements[CustomOverlayLayout.FRAME].enabled = false;
        assertEquals(MetricMask.FRAME_PACING, l.maskBits());
        l.elements[CustomOverlayLayout.GRAPH].enabled = false;
        assertEquals(0, l.maskBits());
    }

    @Test public void resolutionsAreIndependentAppendOnlyTextElements() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        int disp = CustomOverlayLayout.DISPLAY_RESOLUTION, res = CustomOverlayLayout.SURFACE_RESOLUTION;
        assertEquals(CustomOverlayLayout.SESSION_DURATION + 1, disp);
        assertFalse(layout.elements[disp].enabled);
        assertFalse(layout.elements[res].enabled);
        for (CustomOverlayLayout.Element e : layout.elements) e.enabled = false;
        layout.addElement(disp);
        assertFalse(layout.elements[res].enabled);
        assertEquals("DISP 1920 × 1080", layout.elements[disp].prefix + CustomOverlayLayout.previewValue(disp));
        layout.addElement(res);
        assertEquals("RES 1280 × 720", layout.elements[res].prefix + CustomOverlayLayout.previewValue(res));
        layout.elements[res].prefix = "Game ";
        assertEquals("Game ", layout.copy().elements[res].prefix);
        assertEquals(0, layout.maskBits());
    }

    @Test public void durationIsOptInAndDoesNotRequestHardwareReads() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        int id = CustomOverlayLayout.SESSION_DURATION;
        assertFalse(l.elements[id].enabled);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.addElement(id);
        assertTrue(l.copy().elements[id].enabled);
        assertEquals("Session duration", l.elementName(id));
        assertEquals("12:34", CustomOverlayLayout.previewValue(id));
        assertEquals(0, l.maskBits());
    }

    @Test public void labelsDoNotRequestHardwareReads() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.elements[CustomOverlayLayout.LABEL_START].enabled = true;
        assertEquals(0, l.maskBits());
        l.elements[CustomOverlayLayout.FPS].enabled = true;
        assertEquals(MetricMask.FPS, l.maskBits());
        l.elements[CustomOverlayLayout.CPU_FREQ].enabled = true;
        assertEquals(MetricMask.FPS | MetricMask.CPU_FREQUENCY, l.maskBits());
    }

    @Test public void draftCopyDoesNotChangeStoredElements() {
        CustomOverlayLayout saved = new CustomOverlayLayout(0);
        CustomOverlayLayout copy = saved.copy();
        copy.elements[0].x = 50;
        copy.name = "Game";
        assertEquals(0, saved.elements[0].x);
        assertEquals("Layout 1", saved.name);
    }

    @Test public void canvasHasNoRequiredInsetAndClampsElementsToBounds() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.resize(40, 24);
        CustomOverlayLayout.Element e = l.elements[0];
        e.x = -4; e.y = 80;
        l.constrain(e);
        assertEquals(0, e.x);
        assertTrue(e.y + e.scaledHeight() <= l.height + 0.0001f);
        assertTrue(e.x + e.scaledWidth() <= l.width + 0.0001f);
        assertEquals(50, e.width); // original aspect ratio is retained
        assertEquals(29, e.height);
    }
    @Test public void elementScaleTransformsBothAxesAndContentEqually() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.FPS];
        l.scaleElement(CustomOverlayLayout.FPS, 150);
        assertEquals(75f, e.scaledWidth(), 0.001f);
        assertEquals(43.5f, e.scaledHeight(), 0.001f);
        assertEquals(36f, e.size * e.scale(), 0.001f);
        assertEquals(50, e.width);
        assertEquals(150, l.copy().elements[CustomOverlayLayout.FPS].scalePercent);
        l.scaleElement(CustomOverlayLayout.FPS, 50);
        assertEquals(25f, e.scaledWidth(), 0.001f);
        assertEquals(14.5f, e.scaledHeight(), 0.001f);
        assertEquals(12f, e.size * e.scale(), 0.001f);
    }

    @Test public void scaleFitsCanvasAndPreservesGraphAspectRatio() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.GRAPH];
        l.scaleElement(CustomOverlayLayout.GRAPH, 400);
        assertEquals(100, e.scalePercent);
        l.resize(90, 40);
        assertEquals(50, e.scalePercent);
        assertEquals(90f, e.scaledWidth(), 0.001f);
        assertEquals(11f, e.scaledHeight(), 0.001f);
        assertEquals(180, e.width);
        assertEquals(22, e.height);
    }

    @Test public void iconScaleUsesSameTransformAsText() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        int id = CustomOverlayLayout.ICON_START;
        l.scaleElement(id, 200);
        CustomOverlayLayout.Element e = l.elements[id];
        assertEquals(24f, e.scaledWidth(), 0.001f);
        assertEquals(24f, e.scaledHeight(), 0.001f);
        assertEquals(24f, e.size * e.scale(), 0.001f);
    }

    @Test public void graphWidthAndHeightCanChangeIndependentlyAtCurrentScale() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.resize(240, 120);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.GRAPH];
        l.scaleElement(CustomOverlayLayout.GRAPH, 125);
        int originalHeight = e.height;
        int mask = l.maskBits();
        l.resizeGraph(true, 80);
        assertEquals(80, e.width);
        assertEquals(originalHeight, e.height);
        assertEquals(125, e.scalePercent);
        l.resizeGraph(false, 36);
        assertEquals(80, e.width);
        assertEquals(36, e.height);
        assertEquals(125, e.scalePercent);
        assertEquals(100f, e.scaledWidth(), .001f);
        assertEquals(45f, e.scaledHeight(), .001f);
        assertEquals(mask, l.maskBits());
        assertTrue(l.sameContent(l.copy()));
    }

    @Test public void graphDimensionsFitCanvasWithoutReducingScale() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.resize(240, 120);
        l.scaleElement(CustomOverlayLayout.GRAPH, 125);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.GRAPH];
        l.resizeGraph(true, 1000);
        assertEquals(192, e.width);
        l.resizeGraph(false, 1000);
        assertEquals(96, e.height);
        assertEquals(125, e.scalePercent);
        assertTrue(e.x + e.scaledWidth() <= l.width);
        assertTrue(e.y + e.scaledHeight() <= l.height);
        l.resizeGraph(true, -5);
        assertEquals(1, e.width);
        assertEquals(96, e.height);
        assertEquals(125, e.scalePercent);
    }

    @Test public void interactionResizeNeverShrinksVisualElementsOrBackground() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.enableIndependentInteraction();
        assertTrue(l.importFrame("frame"));
        CustomOverlayLayout.Element frame = l.elements[CustomOverlayLayout.CUSTOM_FRAME];
        CustomOverlayLayout.Element background = l.elements[CustomOverlayLayout.BACKGROUND];
        frame.width = 320; frame.height = 180;
        background.width = 300; background.height = 150;
        l.constrain(frame); l.constrain(background);
        l.resize(40, 30);
        l.moveInteraction(140, 70);
        assertEquals(320, frame.width);
        assertEquals(180, frame.height);
        assertEquals(100, frame.scalePercent);
        assertEquals(300, background.width);
        assertEquals(150, background.height);
        assertEquals(180, l.elements[CustomOverlayLayout.GRAPH].width);
        assertEquals(100, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        CustomOverlayLayout.Bounds bounds = l.visualBounds();
        assertEquals(0, bounds.left);
        assertEquals(0, bounds.top);
        assertEquals(320, bounds.width());
        assertEquals(180, bounds.height());
        assertTrue(l.needsSeparateTouch(bounds));
        assertTrue(l.sameContent(l.copy()));
    }

    @Test public void visualBoundsIncludeInteractionAndDoNotDependOnDisabledElements() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.enableIndependentInteraction();
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.resize(40, 30);
        l.moveInteraction(120, 80);
        CustomOverlayLayout.Bounds bounds = l.visualBounds();
        assertEquals(120, bounds.left);
        assertEquals(80, bounds.top);
        assertEquals(40, bounds.width());
        assertEquals(30, bounds.height());
        assertFalse(l.needsSeparateTouch(bounds));
        CustomOverlayLayout.Element fps = l.elements[CustomOverlayLayout.FPS];
        fps.enabled = true; fps.x = 20; fps.y = 30; fps.width = 50; fps.height = 20;
        bounds = l.visualBounds();
        assertEquals(20, bounds.left);
        assertEquals(30, bounds.top);
        assertEquals(160, bounds.right);
        assertEquals(110, bounds.bottom);
        assertTrue(l.needsSeparateTouch(bounds));
    }

    @Test public void independentGraphCanExtendBeyondInteractionArea() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.enableIndependentInteraction();
        l.resize(30, 30);
        l.resizeGraph(true, 250);
        l.resizeGraph(false, 75);
        assertEquals(250, l.elements[CustomOverlayLayout.GRAPH].width);
        assertEquals(75, l.elements[CustomOverlayLayout.GRAPH].height);
        assertEquals(100, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        assertEquals(30, l.width);
        assertEquals(30, l.height);
        assertTrue(l.visualBounds().width() >= 250);
    }
}

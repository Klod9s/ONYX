package com.onyx.perfmonitor;

import java.util.Objects;

/** One bounded text/fit entry per rendered element, with no Android dependencies. */
final class OverlayTextCache {
    private String prefix, value, display;
    private String fittedText;
    private Object fittedFont;
    private float size, width, height, fittedSize, descent, ascent;
    private boolean fitted;

    String display(String nextPrefix, String nextValue) {
        if (display == null || !Objects.equals(prefix, nextPrefix) || !Objects.equals(value, nextValue)) {
            prefix = nextPrefix;
            value = nextValue;
            display = nextPrefix.isEmpty() ? nextValue : nextPrefix + nextValue;
        }
        return display;
    }

    boolean needsFit(String text, Object font, float size, float width, float height) {
        return !fitted || !Objects.equals(fittedText, text) || fittedFont != font
                || this.size != size || this.width != width || this.height != height;
    }

    void fitApplied(String text, Object font, float size, float width, float height,
                    float fittedSize, float descent, float ascent) {
        fittedText = text;
        fittedFont = font;
        this.size = size;
        this.width = width;
        this.height = height;
        this.fittedSize = fittedSize;
        this.descent = descent;
        this.ascent = ascent;
        fitted = true;
    }

    float fittedSize() { return fittedSize; }
    float descent() { return descent; }
    float ascent() { return ascent; }
}

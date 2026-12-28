package com.zergatul.font.ttf;

/**
 * One layer of a color glyph, which is the outline of another glyph filled with a single color.
 *
 * @param glyphId      glyph that provides the outline. Only its own contours count, even if it has color layers too.
 * @param paletteIndex entry in every palette of the font, or {@link #FOREGROUND}
 */
record ColorLayer(int glyphId, int paletteIndex) {

    /** Stands for the color of the text, which the caller chooses. It is not an entry of any palette. */
    static final int FOREGROUND = 0xFFFF;

    /** Tells whether the layer takes the color of the text instead of one from the font. */
    boolean usesForeground() {
        return paletteIndex == FOREGROUND;
    }
}

package com.zergatul.font.ttf;

/**
 * Outline that a {@link FontFace} returns for one of its glyphs. Its coordinates are in font units with y pointing up,
 * and can be fractional. Only TrueType outlines have numbered points and components, see {@link GlyphOutline}.
 */
sealed interface FaceOutline extends Outline permits GlyphOutline, CffGlyphOutline {

    /**
     * Returns the glyph whose horizontal metrics apply to this outline. It only differs from the requested glyph if a
     * component of a TrueType glyph provides the metrics.
     */
    int metricsGlyphId();

    /** Returns the size of all arrays with points and contours in bytes, which is what makes an outline large. */
    long arrayBytes();
}

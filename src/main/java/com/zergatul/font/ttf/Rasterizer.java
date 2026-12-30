package com.zergatul.font.ttf;

/**
 * Renders unhinted outlines into coverage masks.
 *
 * <p>Only the fractional part of the glyph position affects rasterization. A mask can be reused at every
 * {@link GlyphPosition} with the same fractions. {@link GlyphKey} identifies such a mask.
 */
interface Rasterizer {

    /**
     * Largest distance in pixels from the canvas origin to the glyph origin, and from there to any part of the glyph.
     * Limiting both ensures that the offsets of a placed mask fit into {@code int}.
     */
    int MAX_DISTANCE = 1 << 30;

    /**
     * Renders an outline into a mask with offsets relative to the pixel that contains the glyph origin.
     *
     * @param scale     pixels per unit of the outline
     * @param fractionX distance of the glyph origin from the left side of its pixel, from 0 up to but not including 1
     * @param fractionY distance of the baseline from the top of its pixel, from 0 up to but not including 1
     * @throws IllegalArgumentException if an argument is out of range, or the result would be too large or too far away
     */
    CoverageMask rasterize(Outline outline, double scale, double fractionX, double fractionY);

    /** Renders and places a glyph in one call when there is no existing mask to reuse. */
    default PlacedMask rasterizeAt(Outline outline, double scale, GlyphPosition position) {
        return position.place(rasterize(outline, scale, position.fractionX(), position.fractionY()));
    }

    /**
     * Returns an object that identifies the configuration of this rasterizer in a {@link GlyphKey}. Two rasterizers
     * can only have equal ones if they render exactly the same masks.
     *
     * <p>By default, this is the rasterizer itself. This is right for immutable records, and also for classes without
     * {@code equals}, although these do not share masks with each other. Return something smaller if the rasterizer
     * holds resources that a cache should not keep. The object must not change. If settings can, the result has to be
     * another one afterward.
     */
    default Object cacheKey() {
        return this;
    }
}

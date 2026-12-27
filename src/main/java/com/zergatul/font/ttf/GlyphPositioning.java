package com.zergatul.font.ttf;

/**
 * Decides where a glyph is drawn when its ideal origin is known. {@link SubpixelPositioning} rounds the origin to a
 * grid, while {@link #UNRESTRICTED} keeps it.
 */
@FunctionalInterface
interface GlyphPositioning {

    /** Keeps arbitrary fractions, see {@link GlyphPosition#unrestricted}. */
    GlyphPositioning UNRESTRICTED = GlyphPosition::unrestricted;

    /**
     * Resolves an ideal glyph origin.
     *
     * @param x         horizontal position of the glyph origin on the canvas in pixels
     * @param baselineY vertical position of the baseline on the canvas in pixels, pointing down
     * @throws IllegalArgumentException if a coordinate is more than {@link Rasterizer#MAX_DISTANCE} away from 0
     */
    GlyphPosition resolve(double x, double baselineY);
}

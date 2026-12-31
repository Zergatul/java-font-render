package com.zergatul.font.ttf;

/**
 * Layer of a glyph that has not been rasterized, to be filled with one color. It is the same as a {@link CachedLayer}
 * apart from the mask.
 *
 * @param layer layer to draw. For a glyph without color layers, this is its own outline in the foreground color.
 * @param mask  place and key of the layer alone, regardless of its color. It can turn out to be empty.
 * @param color resolved color as {@code 0xAARRGGBB}, not multiplied by alpha, see {@link GlyphColors}
 */
record DeferredLayer(ColorLayer layer, DeferredMask mask, int color) {}

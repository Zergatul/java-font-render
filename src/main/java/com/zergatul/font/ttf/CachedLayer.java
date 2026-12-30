package com.zergatul.font.ttf;

/**
 * Layer of a glyph from a {@link GlyphCache} at a place on the canvas, to be filled with one color. It is the same as a
 * {@link LayerMask} apart from the mask. The color is resolved for every draw and is not a part of the entry.
 *
 * @param layer layer that is drawn. For a glyph without color layers, this is its own outline in the foreground color.
 * @param mask  entry for the layer alone, regardless of its color
 * @param color resolved color as {@code 0xAARRGGBB}, not multiplied by alpha, see {@link GlyphColors}
 */
record CachedLayer<T>(ColorLayer layer, CachedMask<T> mask, int color) {}

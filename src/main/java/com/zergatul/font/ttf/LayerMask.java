package com.zergatul.font.ttf;

/**
 * Rendered layer of a glyph at a place on the canvas, to be filled with one color. Compositing a pixel multiplies the
 * alpha of the color by the coverage, and then puts the result over what is already there.
 *
 * @param layer  layer that was rendered. For a glyph without color layers, this is its own outline in the foreground
 *               color.
 * @param placed coverage of the layer alone, regardless of the alpha of its color
 * @param color  resolved color as {@code 0xAARRGGBB}, not multiplied by alpha, see {@link GlyphColors}
 */
record LayerMask(ColorLayer layer, PlacedMask placed, int color) {}

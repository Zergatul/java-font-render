package com.zergatul.font.ttf;

/**
 * Entry of a {@link GlyphCache} at a place on the canvas.
 *
 * <p>To get the canvas coordinates of the top left corner, with y pointing down, add {@link CoverageMask#left()} and
 * {@link CoverageMask#top()} of the mask that the entry was created from. Both sums are whole pixels and fit into
 * {@code int}. The fractions of the position are already a part of the mask and must not be added again.
 *
 * @param x     column of the pixel that contains the glyph origin
 * @param y     row of the pixel that contains the baseline
 * @param entry what the cache returned for the glyph, never null
 */
record CachedMask<T>(int x, int y, T entry) {}

package com.zergatul.font.ttf;

import java.util.function.Supplier;

/**
 * Keeps rendered glyphs between draws in any form that the caller needs, such as the masks themselves or regions of a
 * texture. The library calculates the keys and asks for one glyph or color layer after another, see
 * {@link PlacedTextLine#draw(Rasterizer, GlyphCache, java.util.function.BiConsumer)} and, for moving text, {@link
 * TextLine#draw(double, double, GlyphPositioning, Rasterizer, GlyphCache, java.util.function.BiConsumer)}. {@link
 * CoverageMaskCache} is an implementation in memory.
 *
 * <p>Everything else is up to the caller: when entries are created and evicted, how much space they take, which
 * resources they own, and which threads can use them. The library neither keeps the cache nor its entries after a draw
 * returns.
 *
 * <p>Glyphs are requested and passed on one at a time. A cache that evicts entries during a draw therefore has to make
 * sure that the target no longer needs the earlier ones, for example because a texture region is still part of a batch
 * that has not been submitted.
 *
 * <p>Masks that the cache does not have are created during the draw. To create them on other threads instead, use
 * {@link TextLine#drawDeferred(double, double, GlyphPositioning, Rasterizer, java.util.function.BiConsumer)}.
 *
 * @param <T> what the caller keeps for a glyph. To place it, this has to include {@link CoverageMask#left()} and
 *            {@link CoverageMask#top()}, because nothing else has them once the mask is gone.
 */
@FunctionalInterface
interface GlyphCache<T> {

    /**
     * Returns the entry for a key, and creates it from the mask if there is none.
     *
     * <p>Masks without pixels, such as those of spaces, should be remembered like any others, but do not need any
     * storage. Return null for them to skip the glyph. Any other result is passed on to the target.
     *
     * @param key       identifies the mask. Equal keys always stand for the same coverage and offsets.
     * @param rasterize renders the mask. Call it only if it is needed, before this method returns and on the same
     *                  thread, and do not keep it, because it refers to the font. If it throws an exception, let this
     *                  pass and do not remember anything for the key, so that the glyph fails in the same way as
     *                  without a cache.
     * @return the entry, or null if there is nothing to draw
     */
    T getOrCreate(GlyphKey key, Supplier<CoverageMask> rasterize);
}

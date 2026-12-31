package com.zergatul.font.ttf;

import java.util.function.Supplier;

/**
 * Mask of a glyph or of a color layer at a place on the canvas that has not been rasterized. The caller looks for the
 * {@link #key} among its own masks, and creates a {@link #request} if there is none.
 *
 * <p>This object belongs to the draw that created it. It refers to the font, so only pass the request on to other
 * threads.
 */
final class DeferredMask {

    private final int x;
    private final int y;
    private final GlyphKey key;
    private final Supplier<? extends Outline> outline;
    private final Rasterizer rasterizer;

    /**
     * @param position origin of the glyph, whose fractions are already a part of the key
     * @param outline  can read the font, and is only called for a request
     */
    DeferredMask(GlyphPosition position, GlyphKey key, Supplier<? extends Outline> outline, Rasterizer rasterizer) {
        x = position.x();
        y = position.baselineY();
        this.key = key;
        this.outline = outline;
        this.rasterizer = rasterizer;
    }

    /** Returns the column of the pixel that contains the glyph origin, see {@link CachedMask#x()}. */
    int x() {
        return x;
    }

    /** Returns the row of the pixel that contains the baseline, see {@link CachedMask#y()}. */
    int y() {
        return y;
    }

    /** Returns the same key that a {@link GlyphCache} receives for this mask. */
    GlyphKey key() {
        return key;
    }

    /**
     * Returns what is needed to rasterize the mask on any thread. Call this only if the mask is missing, and on the
     * thread that draws, because it can read the outline of a color layer from the font.
     */
    GlyphRequest request() {
        return new GlyphRequest(key, outline.get(), rasterizer);
    }
}

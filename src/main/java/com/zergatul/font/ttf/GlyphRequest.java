package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Everything that is needed to rasterize one mask, for doing this later and on any thread. {@link DeferredLayer#request}
 * creates it.
 *
 * <p>A request is immutable, and several threads can use it at the same time. It refers neither to the font nor to the
 * line or a {@link LayoutCache}, so it stays valid after they are gone, and does not keep them in memory. It does keep
 * the outline of its glyph, so limit how many requests are waiting.
 */
public final class GlyphRequest {

    // It does not refer to an OutlineProvider either. Rasterizing reads nothing but the outline, which is shared with
    // the line and never changes. Threads can only share a request if they can share its Rasterizer. All of those that
    // TextOptions can select are immutable.

    private final GlyphKey key;
    private final Outline outline;
    private final Rasterizer rasterizer;

    /**
     * @param key        identifies the mask, and has the scale and the position within the pixel
     * @param outline    outline of the glyph or layer in font units, or a {@link HintedGlyph} if the key is a hinted
     *                   one
     * @param rasterizer the one that the key was created with
     */
    GlyphRequest(GlyphKey key, Outline outline, Rasterizer rasterizer) {
        this.key = Objects.requireNonNull(key, "key");
        this.outline = Objects.requireNonNull(outline, "outline");
        this.rasterizer = Objects.requireNonNull(rasterizer, "rasterizer");
    }

    /** {@return the key of the mask that this creates} It equals {@link DeferredLayer#key()}. */
    public GlyphKey key() {
        return key;
    }

    Outline outline() {
        return outline;
    }

    Rasterizer rasterizer() {
        return rasterizer;
    }

    /**
     * Creates the mask, with the same pixels as in {@link PlacedTextLine#drawTo(ColorImage, int)}. Every call does all
     * of the work again.
     *
     * @return the mask, which is {@linkplain CoverageMask#isEmpty() empty} if there is nothing to draw
     * @throws IllegalArgumentException if the glyph is larger than 8192 pixels on either axis. Another attempt fails in
     *                                  the same way.
     */
    public CoverageMask rasterize() {
        return outline instanceof HintedGlyph hinted ? rasterizer.rasterizeHinted(hinted)
                : rasterizer.rasterize(outline, key.scale(), key.fractionX(), key.fractionY());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof GlyphRequest that
                && key.equals(that.key) && outline.equals(that.outline) && rasterizer.equals(that.rasterizer);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * key.hashCode() + outline.hashCode()) + rasterizer.hashCode();
    }

    @Override
    public String toString() {
        return "GlyphRequest[key=" + key + ", outline=" + outline + ", rasterizer=" + rasterizer + "]";
    }
}

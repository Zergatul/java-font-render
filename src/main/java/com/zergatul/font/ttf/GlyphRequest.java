package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Everything that is needed to rasterize one mask, for doing this later and on any thread. {@link DeferredMask#request}
 * creates it.
 *
 * <p>A request is immutable. It refers neither to the font nor to the line, a cache or an {@link OutlineProvider}, so
 * it stays valid after they are gone. Rasterizing reads nothing but the outline, which is shared with the line and
 * never changes. Several threads can use the same request, provided that they can share the rasterizer, see
 * {@link Rasterizer}.
 */
final class GlyphRequest {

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

    GlyphKey key() {
        return key;
    }

    Outline outline() {
        return outline;
    }

    Rasterizer rasterizer() {
        return rasterizer;
    }

    /**
     * Renders the same mask as a synchronous draw. Every call invokes the rasterizer again.
     *
     * @return the mask, which is {@linkplain CoverageMask#isEmpty() empty} if there is nothing to draw
     * @throws IllegalArgumentException if the rasterizer rejects the glyph, for example because it is too large. It
     *                                  does so on every attempt.
     */
    CoverageMask rasterize() {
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

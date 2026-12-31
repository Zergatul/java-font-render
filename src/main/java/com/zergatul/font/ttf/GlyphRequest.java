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
 *
 * @param key        identifies the mask, and has the scale and the position within the pixel
 * @param outline    outline of the glyph or layer in font units, or a {@link HintedGlyph} if the key is a hinted one
 * @param rasterizer the one that the key was created with
 */
record GlyphRequest(GlyphKey key, Outline outline, Rasterizer rasterizer) {

    GlyphRequest {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(outline, "outline");
        Objects.requireNonNull(rasterizer, "rasterizer");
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
}

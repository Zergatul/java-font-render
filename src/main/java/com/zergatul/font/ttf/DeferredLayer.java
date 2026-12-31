package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Layer of a glyph that has not been rasterized, to be filled with one color. It is the same as a {@link CachedLayer}
 * apart from the mask.
 */
final class DeferredLayer {

    private final ColorLayer layer;
    private final DeferredMask mask;
    private final int color;

    /**
     * @param layer layer to draw. For a glyph without color layers, this is its own outline in the foreground color.
     * @param mask  place and key of the layer alone, regardless of its color. It can turn out to be empty.
     * @param color resolved color as {@code 0xAARRGGBB}, not multiplied by alpha, see {@link GlyphColors}
     */
    DeferredLayer(ColorLayer layer, DeferredMask mask, int color) {
        this.layer = layer;
        this.mask = mask;
        this.color = color;
    }

    ColorLayer layer() {
        return layer;
    }

    DeferredMask mask() {
        return mask;
    }

    int color() {
        return color;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DeferredLayer that
                && Objects.equals(layer, that.layer) && Objects.equals(mask, that.mask) && color == that.color;
    }

    @Override
    public int hashCode() {
        return 31 * (31 * Objects.hashCode(layer) + Objects.hashCode(mask)) + color;
    }

    @Override
    public String toString() {
        return "DeferredLayer[layer=" + layer + ", mask=" + mask + ", color=" + color + "]";
    }
}

package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Shape within a {@link DeferredGlyph} that is filled with one color. An ordinary glyph has one layer, and a color glyph
 * can have several.
 *
 * <p>Look for the mask with the {@link #key()} among those that you already have. If it is missing, create a
 * {@link #request()} and rasterize it whenever and wherever you like. To draw the mask, put its first pixel at
 * {@code (x() + mask.left(), y() + mask.top())}, and multiply the alpha of the {@link #color color} by its coverage.
 *
 * <p>Like the glyph, a layer refers to the font. Use it only within the callback of {@link TextLine#drawDeferred}.
 */
public final class DeferredLayer {

    // This is the same as a CachedLayer apart from the mask.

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

    /** Returns the color that was resolved with the {@link GlyphColors} of the draw. */
    int color() {
        return color;
    }

    /** {@return the canvas column to add to {@link CoverageMask#left()}} The mask includes any fraction of a pixel. */
    public int x() {
        return mask.x();
    }

    /** {@return the canvas row to add to {@link CoverageMask#top()}} It points down, like everything on the canvas. */
    public int y() {
        return mask.y();
    }

    /** {@return the key that identifies the mask of this layer} It does not depend on the color. */
    public GlyphKey key() {
        return mask.key();
    }

    /**
     * Selects the color to fill the layer with. Most layers have the color of the text, while those of color glyphs can
     * have a fixed one from the {@linkplain TextOptions#withPalette palette} of the font.
     *
     * @param textColor color of the text as {@code 0xAARRGGBB}, not multiplied by alpha
     * @return the same color, or that of the font in the same format if the layer has its own
     */
    public int color(int textColor) {
        return layer.usesForeground() ? textColor : color;
    }

    /**
     * Returns what is needed to rasterize the mask on any thread. Call this only if the mask is missing, and within the
     * callback, because it can read an outline from the font.
     *
     * @return a request that neither refers to the font nor to the line
     */
    public GlyphRequest request() {
        return mask.request();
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

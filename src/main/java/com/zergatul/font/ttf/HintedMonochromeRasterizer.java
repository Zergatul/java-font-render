package com.zergatul.font.ttf;

import java.util.Objects;
import java.util.Optional;

/**
 * Draws hinted glyphs with one bit per pixel and the drop-out control of their font, see {@link MonochromeRasterizer}.
 * Everything that is not hinted, including all color layers, is left to another rasterizer. Both share their masks.
 */
record HintedMonochromeRasterizer(Rasterizer unhinted) implements Rasterizer {

    private enum Key { MONOCHROME }

    HintedMonochromeRasterizer {
        Objects.requireNonNull(unhinted, "unhinted");
    }

    @Override
    public CoverageMask rasterize(Outline outline, double scale, double fractionX, double fractionY) {
        return unhinted.rasterize(outline, scale, fractionX, fractionY);
    }

    @Override
    public Object cacheKey() {
        return unhinted.cacheKey();
    }

    @Override
    public CoverageMask rasterizeHinted(HintedGlyph glyph) {
        return MonochromeRasterizer.rasterizeWithDropOutControl(glyph);
    }

    /** Drop-out control can fill pixels outside of the outline, also if this has no area. */
    @Override
    public Optional<OutlineBounds> hintedBounds(HintedGlyph glyph) {
        return MonochromeRasterizer.boundsWithDropOutControl(glyph);
    }

    /** The other rasterizer does not matter for hinted glyphs. */
    @Override
    public Object hintedCacheKey() {
        return Key.MONOCHROME;
    }
}

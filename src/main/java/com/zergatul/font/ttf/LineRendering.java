package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * How a line is drawn unless the caller of an internal method selects something else. It has no effect on the layout.
 *
 * <p>A line keeps this instead of its {@link TextOptions}, which also refer to fallback fonts that it may not use.
 *
 * @param positioning positions that glyphs can have within a pixel
 * @param rasterizer  has to be suitable for several threads
 * @param palettes    colors for the layers of color glyphs, which no key or mask depends on
 */
record LineRendering(GlyphPositioning positioning, Rasterizer rasterizer, FacePalettes palettes) {

    static final LineRendering DEFAULT =
            new LineRendering(new SubpixelPositioning(4, 1), new ReferenceSupersamplingRasterizer(8));

    LineRendering {
        Objects.requireNonNull(positioning, "positioning");
        Objects.requireNonNull(rasterizer, "rasterizer");
        Objects.requireNonNull(palettes, "palettes");
    }

    /** Uses the first palette of every font. */
    LineRendering(GlyphPositioning positioning, Rasterizer rasterizer) {
        this(positioning, rasterizer, FacePalettes.NONE);
    }

    /** Returns the colors for drawing a line whose foreground is only known later. */
    GlyphColors colors() {
        return new GlyphColors(0, palettes);
    }
}

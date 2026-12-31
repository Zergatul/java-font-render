package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * How a line is drawn unless the caller of an internal method selects something else. It has no effect on the layout.
 *
 * <p>A line keeps this instead of its {@link TextOptions}, which also refer to fallback fonts that it may not use.
 *
 * @param positioning positions that glyphs can have within a pixel
 * @param rasterizer  has to be suitable for several threads
 */
record LineRendering(GlyphPositioning positioning, Rasterizer rasterizer) {

    static final LineRendering DEFAULT =
            new LineRendering(new SubpixelPositioning(4, 1), new ReferenceSupersamplingRasterizer(8));

    LineRendering {
        Objects.requireNonNull(positioning, "positioning");
        Objects.requireNonNull(rasterizer, "rasterizer");
    }
}

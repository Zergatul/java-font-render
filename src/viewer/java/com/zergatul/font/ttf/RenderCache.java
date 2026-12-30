package com.zergatul.font.ttf;

import java.util.Set;

/**
 * Masks that the viewer keeps between renders, so that changing the text, the colors or the overlays does not
 * rasterize the same glyphs again. Single glyphs and lines share them. Only the rendering thread uses this object, so
 * nothing is synchronized.
 */
final class RenderCache {

    /** Enough for thousands of glyphs at common sizes. The largest masks are not kept at all. */
    static final long MAX_BYTES = 64L << 20;

    private final CoverageMaskCache masks = new CoverageMaskCache(MAX_BYTES);
    private Set<FontFace.Key> fonts = Set.of();

    /**
     * Returns the masks for the next render, and drops those of fonts that are no longer open. The masks of other
     * sizes, positions and axis values stay until there is not enough space.
     *
     * @param fonts all open fonts, even if this render does not use them
     */
    CoverageMaskCache forFonts(Set<FontFace.Key> fonts) {
        if (!this.fonts.equals(fonts)) {
            masks.removeIf(key -> !fonts.contains(key.face()));
            this.fonts = fonts;
        }
        return masks;
    }
}

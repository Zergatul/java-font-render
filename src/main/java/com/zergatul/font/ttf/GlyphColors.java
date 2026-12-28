package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Colors for drawing glyphs.
 *
 * <p>Like all colors here, the foreground is {@code 0xAARRGGBB} in sRGB, with components that are not multiplied by
 * alpha. An opaque color needs {@code 0xFF} in the highest byte.
 *
 * @param foreground color of the text. It fills glyphs without color layers, and layers that ask for it.
 * @param palettes   palette for the remaining layers
 */
record GlyphColors(int foreground, PaletteSelection palettes) {

    GlyphColors {
        Objects.requireNonNull(palettes, "palettes");
    }

    /** Uses the default palette of every font. */
    GlyphColors(int foreground) {
        this(foreground, PaletteSelection.DEFAULT);
    }
}

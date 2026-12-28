package com.zergatul.font.ttf;

/**
 * Chooses the palette for each font. A palette index means nothing in another font, so lines with several fonts need a
 * separate choice for each of them. For example, {@code face -> face == emoji ? 1 : 0} leaves all others at their
 * default.
 */
@FunctionalInterface
interface PaletteSelection {

    /** Uses the first palette of every font, which is its default. */
    PaletteSelection DEFAULT = _ -> 0;

    /**
     * Returns the index of the palette for a face, less than {@link CpalTable#paletteCount()}. It is only asked about
     * faces with color glyphs, possibly for each layer, and should always return the same index for the same face.
     */
    int paletteIndex(FontFace face);
}

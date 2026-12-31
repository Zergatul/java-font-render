package com.zergatul.font.ttf;

/**
 * Whether the TrueType instructions of a font adjust its glyphs to whole pixels, see {@link TextOptions#withHinting}.
 * This gives sharper text at small sizes, whose shapes and widths differ more from the design of the font.
 */
public enum Hinting {

    /** Glyphs keep the shape and advance width of the font at every size, and are antialiased. */
    NONE,

    /** Hinted glyphs are antialiased with the number of {@linkplain TextOptions#withSamples samples}. */
    ANTIALIASED,

    /**
     * Every pixel of a hinted glyph is either filled or not. If the font asks for it, thin parts between the centers of
     * two pixels are kept with drop-out control, which can also fill pixels next to the outline.
     *
     * <p>Glyphs that cannot be hinted and layers of color glyphs are still antialiased. To avoid this too, select a
     * single {@linkplain TextOptions#withSamples sample}.
     */
    MONOCHROME
}

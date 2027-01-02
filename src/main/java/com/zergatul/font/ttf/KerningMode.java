package com.zergatul.font.ttf;

/**
 * Controls which pairs receive kerning adjustments. See {@link TextOptions#withKerning(KerningMode)}.
 */
public enum KerningMode {

    /** No kerning. */
    NONE,

    /** The kerning in {@code GPOS}, or else in {@code kern} if the font has none there. */
    AUTO,

    /**
     * Uses the same source as {@link #AUTO} and skips kerning pairs that include or cross a Unicode decimal digit.
     * The original text determines which glyphs represent digits, including substituted forms and ligatures.
     * Single-glyph adjustments and positioning requested by other active features still apply.
     *
     * <p>Combine with {@link FigureSpacing#TABULAR} for counters. A stable width also requires equal digit advances
     * and a fixed number format.
     */
    EXCEPT_DIGITS
}

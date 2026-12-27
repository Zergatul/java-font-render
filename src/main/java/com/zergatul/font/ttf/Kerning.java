package com.zergatul.font.ttf;

/** Source of the adjustments between neighboring glyphs of a line. */
enum Kerning {

    /** Glyphs follow each other at their advance widths alone. */
    NONE,

    /**
     * Pairs from the legacy {@code kern} table, see {@link FontFace#legacyKerning}. A font without usable ones is laid
     * out as with {@link #NONE}, even if it has kerning in {@code GPOS}, which is not supported yet.
     */
    LEGACY
}

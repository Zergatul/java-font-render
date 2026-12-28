package com.zergatul.font.ttf;

/**
 * Source of the adjustments between neighboring glyphs of a line. Each font of a line always uses a single source, and
 * different ones are never added up.
 */
enum Kerning {

    /** Glyphs follow each other at their advance widths alone. */
    NONE,

    /**
     * {@link #GPOS} if the font has any supported kerning there for the script and language, or else {@link #LEGACY}.
     * The choice does not depend on the text, so a pair missing from {@code GPOS} is never looked up elsewhere.
     */
    AUTO,

    /**
     * Pair adjustments of the {@code kern} feature in {@code GPOS}, see {@link FontFace#gposKerning}. A font without
     * usable ones is laid out as with {@link #NONE}.
     */
    GPOS,

    /**
     * Pairs from the legacy {@code kern} table, see {@link FontFace#legacyKerning}. A font without usable ones is laid
     * out as with {@link #NONE}, even if it has kerning in {@code GPOS}.
     */
    LEGACY
}

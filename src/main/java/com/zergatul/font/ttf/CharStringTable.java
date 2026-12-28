package com.zergatul.font.ttf;

/**
 * What a {@code CFF} and a {@code CFF2} table have in common. Everything is in the units of the charstrings, and
 * {@link CffGlyphOutline} converts it to font units.
 */
sealed interface CharStringTable permits CffTable, Cff2Table {

    int numGlyphs();

    /**
     * Returns the complete transformation from the units of a charstring to text space, where 1 is the size of an em.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    CffMatrix fontMatrix(int glyphId);

    /**
     * Interprets the charstring of a glyph. A problem with it does not affect any others.
     *
     * @return the outline in units of the charstring. The {@linkplain #fontMatrix matrix} is not applied.
     * @throws FontFormatException       if the charstring or anything that it uses is malformed or not supported
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    CharStringOutline outline(int glyphId) throws FontFormatException;
}

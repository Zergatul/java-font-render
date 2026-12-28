package com.zergatul.font.ttf;

/**
 * Supplies outlines that the library cannot read itself, such as those of CFF2, see {@link FontFace#withOutlines}.
 * Nothing else is taken from it, so characters, metrics and layout still come from the tables of the font.
 *
 * <p>A face keeps its provider and asks it again for every request, without caching the results. The provider must
 * therefore always return the same outline for a glyph. If the face is used by several threads, so is the provider.
 */
@FunctionalInterface
interface OutlineProvider {

    /**
     * Returns the outline of a glyph in font units of the face, with y pointing up. A glyph that draws nothing has an
     * outline without contours.
     *
     * @param glyphId glyph of the face, which has already been checked to exist. It has to be the
     *                {@link GlyphOutline#metricsGlyphId()} of the result as well.
     * @throws FontFormatException if the glyph is malformed
     */
    GlyphOutline outline(int glyphId) throws FontFormatException;
}

package com.zergatul.font.ttf;

/**
 * Supplies outlines instead of the {@code CFF} or {@code CFF2} table of a font, see {@link FontFace#withOutlines}.
 * Nothing else is taken from it, so characters, metrics and layout still come from the tables of the font.
 *
 * <p>A face keeps its provider and asks it again for every request, without caching the results. The layout of a
 * {@link TextLine} asks once for each different glyph that remains after substitutions. All of its occurrences in this
 * line share the result, while the next line asks again. Only an {@link OutlineCache} of the application keeps results
 * for longer. A failure ends the layout and is not remembered in any case.
 *
 * <p>The provider must therefore always return an equivalent outline for a glyph, and must not depend on the number or
 * the order of requests. Masks in a {@link GlyphCache} rely on this as well. It can return the same object several
 * times. Lines and caches keep the outlines, so the arrays in them must not be changed afterward. If the face is used
 * by several threads, so is the provider.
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

package com.zergatul.font.ttf;

/**
 * Glyph description from the {@code glyf} table.
 */
sealed interface Glyph permits Glyph.Empty, Glyph.Composite, SimpleGlyph {

    /** Glyph without any data, such as a space. It has no declared bounds. */
    record Empty() implements Glyph {}

    /**
     * Glyph assembled from other glyphs. Its components are not supported yet and have not been read or validated,
     * so it must not be treated as a glyph without an outline.
     */
    record Composite(GlyphBounds bounds) implements Glyph {}
}

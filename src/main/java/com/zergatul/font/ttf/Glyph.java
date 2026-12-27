package com.zergatul.font.ttf;

/**
 * Glyph description from the {@code glyf} table.
 */
sealed interface Glyph permits Glyph.Empty, SimpleGlyph, CompositeGlyph {

    /** Glyph without any data, such as a space. It has no declared bounds. */
    record Empty() implements Glyph {}
}

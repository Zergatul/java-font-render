package com.zergatul.font.ttf;

/**
 * Glyph for a character with a variation selector in a certain font.
 *
 * @param glyphId glyph to show. If the sequence is not supported, this is the glyph of the character alone, or 0
 *                (.notdef) if the font does not have it either. It is never 0 for a supported sequence.
 */
record VariationGlyph(Variation.Support support, int glyphId) {

    /** Tells whether the font lists the sequence and has a glyph for it. */
    boolean isSupported() {
        return support != Variation.Support.UNSUPPORTED;
    }
}

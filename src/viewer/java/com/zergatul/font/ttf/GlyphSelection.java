package com.zergatul.font.ttf;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * Glyph chosen by the user.
 *
 * @param codePoint character that was requested or that maps to the glyph, or empty if there is none
 * @param variation variation selector that was requested after the character, or empty if there is none
 */
record GlyphSelection(int glyphId, OptionalInt codePoint, Optional<Variation> variation) {

    /** Selects a glyph without a variation selector. */
    GlyphSelection(int glyphId, OptionalInt codePoint) {
        this(glyphId, codePoint, Optional.empty());
    }

    /** Tells whether .notdef stands in for a character that the font does not have. */
    boolean isMissing() {
        return glyphId == 0 && codePoint.isPresent();
    }

    /** Tells whether color layers of the glyph are not used because of the variation selector. */
    boolean isText() {
        return variation.isPresent() && variation.get().isText();
    }
}

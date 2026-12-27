package com.zergatul.font.ttf;

import java.util.OptionalInt;

/**
 * Glyph chosen by the user.
 *
 * @param codePoint character that was requested or that maps to the glyph, or empty if there is none
 */
record GlyphSelection(int glyphId, OptionalInt codePoint) {

    /** Tells whether .notdef stands in for a character that the font does not have. */
    boolean isMissing() {
        return glyphId == 0 && codePoint.isPresent();
    }
}

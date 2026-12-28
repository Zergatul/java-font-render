package com.zergatul.font.ttf;

import java.util.List;

/**
 * Glyph of a line after substitutions, before its outline is read.
 *
 * @param characters characters that the glyph stands for, in the order of the text. There is at least one, and more for
 *                   a ligature. They are not always next to each other, because lookups can skip marks in between. Each
 *                   one has the glyph from before the substitutions.
 */
record SubstitutedGlyph(int glyphId, List<ResolvedGlyph> characters) {

    /** Creates the glyph of a character without any substitution. */
    static SubstitutedGlyph of(ResolvedGlyph character) {
        return new SubstitutedGlyph(character.glyphId(), List.of(character));
    }
}

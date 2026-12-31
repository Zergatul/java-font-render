package com.zergatul.font.ttf;

import java.util.List;

/**
 * Glyph of a line after substitutions, before its outline is read.
 *
 * @param characters characters that the glyph stands for, in the order of the text. There is at least one, and more for
 *                   a ligature. They are not always next to each other, because lookups can skip marks in between. Each
 *                   one has the glyph from before the substitutions. All of them belong to the same segment.
 * @param isExpanded whether other glyphs stand for any of these characters as well, because a glyph was replaced by
 *                   several ones. Those can still have been combined with different characters afterwards.
 * @param ligaturePart relation to a ligature in the same run, which decides whether marks belong together
 */
record SubstitutedGlyph(
        int glyphId, List<ResolvedGlyph> characters, boolean isExpanded, LigaturePart ligaturePart) {

    SubstitutedGlyph {
        characters = List.copyOf(characters);
    }

    /** Creates a glyph that has its characters for itself. */
    SubstitutedGlyph(int glyphId, List<ResolvedGlyph> characters) {
        this(glyphId, characters, false, LigaturePart.NONE);
    }

    /** Creates the glyph of a character without any substitution. */
    static SubstitutedGlyph of(ResolvedGlyph character) {
        return new SubstitutedGlyph(character.glyphId(), List.of(character));
    }

    /** Returns the segment that all characters belong to, see {@link ResolvedGlyph#segmentIndex()}. */
    int segmentIndex() {
        return characters.getFirst().segmentIndex();
    }
}

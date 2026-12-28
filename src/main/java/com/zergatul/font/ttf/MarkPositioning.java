package com.zergatul.font.ttf;

/**
 * Source of the positions of combining marks, such as accents. It is independent of {@link Kerning} and
 * {@link Substitutions}. Each font of a line uses its own data, and a mark is never attached to a glyph of another run.
 */
enum MarkPositioning {

    /** Marks follow the glyph before them like any others, at their own advance widths. */
    NONE,

    /**
     * Marks are attached to their base glyph by the anchors of the {@code mark} feature in {@code GPOS}, see
     * {@link MarkAttachment}. All marks of a font with such anchors have no width, even those that are not attached.
     * A font without usable ones is laid out as with {@link #NONE}, see {@link FontFace#gposMarks}.
     */
    GPOS
}

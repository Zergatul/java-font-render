package com.zergatul.font.ttf;

/**
 * Relation of a glyph to a ligature. Marks between the characters of a ligature stay behind it, and belong to the
 * component that they followed. This matters even though they are next to each other afterwards.
 *
 * @param ligature  number of the ligature in the run, or 0 if there is none
 * @param component number of the component that the glyph belongs to, from 1, or 0 for the ligature itself
 */
record LigaturePart(int ligature, int component) {

    /** Stands for glyphs without any relation, including marks that simply follow a ligature. */
    static final LigaturePart NONE = new LigaturePart(0, 0);

    /**
     * Tells whether a mark can be attached to an earlier one. They have to belong to the same component, unless one of
     * them is a ligature itself. HarfBuzz has the same rules.
     */
    boolean canStackOn(LigaturePart earlier) {
        if (ligature == earlier.ligature) {
            return component == earlier.component;
        }
        return isLigature() || earlier.isLigature();
    }

    private boolean isLigature() {
        return ligature != 0 && component == 0;
    }
}

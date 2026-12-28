package com.zergatul.font.ttf;

/**
 * Relation of a glyph to a ligature. Marks between the characters of a ligature stay behind it, and belong to the
 * component that they followed. This decides where they are attached to the ligature, and which of them belong together
 * even though all of them are next to each other afterwards.
 *
 * @param ligature    number of the ligature in the run, or 0 if there is none
 * @param component   number of the component that the glyph belongs to, from 1, or 0 for the ligature itself
 * @param isLaterPart whether the glyph is one of several that a single one was expanded into, but not the first one.
 *                    A mark behind it can still belong to a ligature that includes the first one. The parts of an
 *                    expanded ligature do not count.
 */
record LigaturePart(int ligature, int component, boolean isLaterPart) {

    /** Stands for glyphs without any relation, including marks that simply follow a ligature. */
    static final LigaturePart NONE = new LigaturePart(0, 0);

    /** Creates the relation of a glyph that is not a later part of an expansion. */
    LigaturePart(int ligature, int component) {
        this(ligature, component, false);
    }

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

    /**
     * Returns the component of an earlier glyph that a mark belongs to, or 0 if it only follows this glyph. In that
     * case, it is supposed to be attached to the last component. The number can exceed what the font knows about the
     * ligature. HarfBuzz has the same rules.
     */
    int componentOf(LigaturePart earlier) {
        return ligature != 0 && ligature == earlier.ligature ? component : 0;
    }

    private boolean isLigature() {
        return ligature != 0 && component == 0;
    }
}

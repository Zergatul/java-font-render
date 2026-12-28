package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * How a mark is attached to its base glyph, to a component of a ligature, or to another mark with
 * {@link MarkPositioning#GPOS_STACKED}. The mark is moved so that both anchors are at the same place. If later lookups
 * move the mark again, or the other glyph up or down, the anchors are apart by exactly this distance. Several marks can
 * be attached to the same glyph, and do not take each other into account.
 *
 * <p>Marks that are attached to each other form a chain. It leads to a base glyph, or to a mark that is not attached.
 * The glyph with the given index is a mark if {@link TextLine.LineGlyph#isZeroWidthMark()} is true for it.
 *
 * @param base       index in the line of the glyph that the mark is attached to, which always comes earlier in the same
 *                   run
 * @param anchors    where the glyphs meet
 * @param xPlacement distance from the pen position of the mark to its origin due to the attachment alone, usually to
 *                   the left. It makes up for all advances since the other glyph, and includes the placement of the
 *                   latter.
 * @param yPlacement distance from the baseline to the origin due to the attachment alone, positive up. It includes the
 *                   placement of the other glyph before the attachment.
 */
record MarkAttachment(int base, Anchors anchors, int xPlacement, int yPlacement) {

    /**
     * Point in font units, relative to the origin of its glyph and with y pointing up.
     *
     * <p>Contour points for hinted outlines (format 2) and corrections for certain sizes (format 3) are not used, only
     * the coordinates that every format has. Those of other instances of a variable font include their variations
     * (also format 3), see {@link GposVariations}.
     */
    record Anchor(double preciseX, double preciseY) {

        /** Coordinate in whole font units, as in a static font. */
        int x() {
            return (int) Math.round(preciseX);
        }

        int y() {
            return (int) Math.round(preciseY);
        }

        /** Reads the anchor from a reader positioned at its start, to which its offsets are relative. */
        static Anchor read(FontReader table, GposVariations variations) throws FontFormatException {
            int format = table.readUInt16();
            int x = table.readInt16();
            int y = table.readInt16();
            switch (format) {
                case 1 -> {}
                case 2 -> table.skip(2); // index of the contour point
                case 3 -> {
                    int xOffset = table.readUInt16();
                    int yOffset = table.readUInt16();
                    return new Anchor(variations.anchor(x, table, xOffset), variations.anchor(y, table, yOffset));
                }
                default -> throw table.error(0, "unsupported anchor format " + format);
            }
            return new Anchor(x, y);
        }
    }

    /**
     * Anchors of both glyphs and the place in {@code GPOS} where they come from.
     *
     * @param base        anchor of the glyph that the mark is attached to, even if it is a mark as well
     * @param markClass   class of the mark in the subtable, which selects one of several anchors of the other glyph
     * @param lookup      index in the lookup list
     * @param subtable    index in the lookup
     * @param isExtension whether the lookup refers to its subtables through extensions
     * @param component   part of a ligature that the anchor belongs to, or empty if the lookup does not treat the other
     *                    glyph as a ligature. This can also be the case for a glyph that stands for several characters.
     */
    record Anchors(
            Anchor base, Anchor mark, int markClass, int lookup, int subtable, boolean isExtension,
            Optional<Component> component) {

        /** Creates the anchors of a mark and a glyph without components. */
        Anchors(Anchor base, Anchor mark, int markClass, int lookup, int subtable, boolean isExtension) {
            this(base, mark, markClass, lookup, subtable, isExtension, Optional.empty());
        }

        /** Round each distance once. Rounding the individual anchors first can move a mark by a whole unit. */
        int xOffset() {
            return (int) Math.round(base.preciseX() - mark.preciseX());
        }

        int yOffset() {
            return (int) Math.round(base.preciseY() - mark.preciseY());
        }
    }

    /**
     * Component of a ligature that was chosen for a mark. The numbers start at 1, in the order of the text.
     *
     * @param number     component with the anchor
     * @param count      number of components that have anchors in the subtable. It should be that of the ligature, but
     *                   the font can also have a different one.
     * @param markNumber component that the mark followed in the text, or 0 if the ligature did not skip it. In that
     *                   case, or if the subtable has fewer components, the last one is used.
     */
    record Component(int number, int count, int markNumber) {}
}

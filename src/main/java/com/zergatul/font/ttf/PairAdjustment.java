package com.zergatul.font.ttf;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * What a single subtable of the kerning does to two glyphs of a line. Several of them can apply to the same pair, and
 * a glyph can be the right one of a pair and the left one of the next. Both glyphs always come from the same font.
 *
 * <p>They are reported while a line is laid out, and only explain the result. See
 * {@link TextLine#layOut(ScaledFont, String, Kerning, String, String, java.util.function.Consumer)}.
 *
 * @param left       index of the left glyph in the line
 * @param right      index of the right glyph. It is not always the next one, because lookups can skip glyphs.
 * @param leftValue  adjustment of the left glyph, can be zero
 * @param rightValue adjustment of the right glyph, empty if the subtable has no values for it
 */
record PairAdjustment(
        int left, int right, ValueRecord leftValue, Optional<ValueRecord> rightValue, Source source) {

    /** Pass this when only the kerning is needed, so the layout can skip building explanations for each pair. */
    static final Consumer<PairAdjustment> NO_TRACE = _ -> {};

    /** Returns the same adjustment with both indices increased, to convert those of a run to those of its line. */
    PairAdjustment shift(int offset) {
        return new PairAdjustment(left + offset, right + offset, leftValue, rightValue, source);
    }

    /** Place in the font where the values come from. */
    sealed interface Source {}

    /**
     * Subtable in {@code GPOS}. No later subtable of the same lookup is used for the pair, even if all values are zero.
     *
     * @param lookup      index in the lookup list
     * @param subtable    index in the lookup
     * @param isExtension whether the lookup refers to its subtables through extensions
     * @param classes     classes that the glyphs belong to, or empty if the pair itself is listed
     */
    record GposSource(int lookup, int subtable, boolean isExtension, Optional<ClassPair> classes) implements Source {}

    /** Classes of both glyphs. Class 0 contains all glyphs that are not in any other class. */
    record ClassPair(int left, int right) {}

    /**
     * Subtable of the legacy {@code kern} table.
     *
     * @param subtable   index among all subtables, including those that are not supported
     * @param isOverride whether the value replaces those from earlier subtables instead of being added to them
     */
    record LegacySource(int subtable, boolean isOverride) implements Source {}
}
